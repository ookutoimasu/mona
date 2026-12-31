package com.example.cast

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import com.example.data.db.TrackEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Unified orchestrator combining LocalCastHttpServer, GoogleCastController, and UpnpDlnaController.
 *
 * - Merges Google Cast and UPnP/DLNA devices into a single sorted Wi-Fi list.
 * - Starts LocalCastHttpServer + WifiLock ONLY while a TV session is active.
 * - Shuts down HTTP server and releases WifiLock cleanly on disconnect.
 */
class UnifiedCastManager(
    private val context: Context,
    trackLookup: (String) -> TrackEntity?,
    private val onRemoteStatusChanged: (RemotePlaybackStatus) -> Unit,
    private val onRemoteTrackEnded: () -> Unit,
    private val onRemoteDisconnectedUnexpectedly: (String) -> Unit,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        _castState.update {
            it.copy(
                connectingDeviceId = null,
                errorMessage = throwable.message ?: "TV connection error",
            )
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    val httpServer: LocalCastHttpServer = LocalCastHttpServer(context, trackLookup)

    private val _castState = MutableStateFlow(CastUiState())
    val castState: StateFlow<CastUiState> = _castState.asStateFlow()

    private val _remoteStatus = MutableStateFlow(RemotePlaybackStatus())
    val remoteStatus: StateFlow<RemotePlaybackStatus> = _remoteStatus.asStateFlow()

    private var wifiLock: WifiManager.WifiLock? = null
    private var volumeDebounceJob: Job? = null

    private val googleCastController = GoogleCastController(
        context = context,
        onStatusUpdate = ::handleRemoteStatus,
        onTrackEnded = ::handleRemoteTrackEnded,
        onSessionEndedExternally = {
            handleUnexpectedDisconnect("Disconnected from TV")
        },
    )

    private val upnpDlnaController = UpnpDlnaController(
        context = context,
        onStatusUpdate = ::handleRemoteStatus,
        onTrackEnded = ::handleRemoteTrackEnded,
        onConnectionLost = { reason ->
            handleUnexpectedDisconnect(reason)
        },
    )

    init {
        scope.launch {
            combine(
                googleCastController.devices,
                upnpDlnaController.devices,
                upnpDlnaController.isScanning,
            ) { castDevs, dlnaDevs, dlnaScanning ->
                // Deduplicate devices advertising the exact same friendly name (prefer Google Cast)
                val castNames = castDevs.map { it.name.trim().lowercase(Locale.US) }.toSet()
                val uniqueDlna = dlnaDevs.filterNot { it.name.trim().lowercase(Locale.US) in castNames }
                val merged = (castDevs + uniqueDlna).sortedBy { it.name.lowercase(Locale.US) }
                merged to dlnaScanning
            }.collect { (merged, scanning) ->
                _castState.update {
                    it.copy(
                        discoveredDevices = merged,
                        isScanning = scanning,
                    )
                }
            }
        }
    }

    fun startDiscovery() {
        _castState.update { it.copy(errorMessage = null) }
        googleCastController.startDiscovery()
        upnpDlnaController.startDiscovery()
    }

    fun stopDiscovery() {
        googleCastController.stopDiscovery()
        upnpDlnaController.stopDiscovery()
    }

    fun refreshDiscovery() {
        startDiscovery()
    }

    suspend fun connectAndLoad(
        device: CastDevice,
        track: TrackEntity?,
        positionMs: Long,
        autoPlay: Boolean,
    ): Result<Unit> {
        return try {
            _castState.update { it.copy(connectingDeviceId = device.id, errorMessage = null) }

            // If already connected to another TV, tear down the old session first
            val prev = _castState.value.connectedDevice
            if (prev != null && prev.id != device.id) {
                runCatching {
                    when (prev.protocol) {
                        CastProtocol.GOOGLE_CAST -> googleCastController.disconnect()
                        CastProtocol.UPNP_DLNA -> upnpDlnaController.disconnect()
                    }
                }
            }

            if (!httpServer.acquire(HTTP_OWNER_TV_CAST)) {
                val msg = "Connect your phone to Wi-Fi to cast to ${device.name}"
                _castState.update { it.copy(connectingDeviceId = null, errorMessage = msg) }
                return Result.failure(IllegalStateException(msg))
            }
            acquireWifiLock()

            val result = if (track != null) {
                val audioUrl = httpServer.audioUrl(track)
                    ?: return failConnect(device, "Unable to build local media stream URL")
                val artUrl = httpServer.artworkUrl(track)
                val mime = LocalCastHttpServer.resolveMimeType(track)

                when (device.protocol) {
                    CastProtocol.GOOGLE_CAST -> googleCastController.connectAndLoad(
                        device = device,
                        track = track,
                        audioUrl = audioUrl,
                        artUrl = artUrl,
                        mimeType = mime,
                        positionMs = positionMs,
                        autoPlay = autoPlay,
                    )
                    CastProtocol.UPNP_DLNA -> upnpDlnaController.loadAndPlay(
                        device = device,
                        track = track,
                        audioUrl = audioUrl,
                        artUrl = artUrl,
                        mimeType = mime,
                        positionMs = positionMs,
                        autoPlay = autoPlay,
                    )
                }
            } else {
                // No track queued yet — connect and stay ready until user presses Play
                when (device.protocol) {
                    CastProtocol.UPNP_DLNA -> Result.success(Unit)
                    CastProtocol.GOOGLE_CAST -> Result.failure(IllegalStateException("Select a track to cast to ${device.name}"))
                }
            }

            if (result.isSuccess) {
                _castState.update {
                    it.copy(
                        connectedDevice = device,
                        connectingDeviceId = null,
                        errorMessage = null,
                    )
                }
                Result.success(Unit)
            } else {
                val reason = result.exceptionOrNull()?.message ?: "Failed to connect to ${device.name}"
                failConnect(device, reason)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            failConnect(device, t.message ?: "Failed to connect to ${device.name}")
        }
    }

    private fun failConnect(device: CastDevice, message: String): Result<Unit> {
        if (_castState.value.connectedDevice == null) {
            httpServer.release(HTTP_OWNER_TV_CAST)
            releaseWifiLock()
        }
        _castState.update {
            it.copy(
                connectingDeviceId = null,
                errorMessage = message,
            )
        }
        return Result.failure(IllegalStateException(message))
    }

    suspend fun loadTrack(
        track: TrackEntity,
        positionMs: Long = 0L,
        autoPlay: Boolean = true,
    ): Result<Unit> {
        val device = _castState.value.connectedDevice
            ?: return Result.failure(IllegalStateException("Not connected to a TV"))
        if (!httpServer.isRunning && !httpServer.acquire(HTTP_OWNER_TV_CAST)) {
            return Result.failure(IllegalStateException("Local streaming server stopped"))
        }
        val audioUrl = httpServer.audioUrl(track)
            ?: return Result.failure(IllegalStateException("Unable to build media URL"))
        val artUrl = httpServer.artworkUrl(track)
        val mime = LocalCastHttpServer.resolveMimeType(track)

        return when (device.protocol) {
            CastProtocol.GOOGLE_CAST -> googleCastController.loadMedia(
                track = track,
                audioUrl = audioUrl,
                artUrl = artUrl,
                mimeType = mime,
                positionMs = positionMs,
                autoPlay = autoPlay,
            )
            CastProtocol.UPNP_DLNA -> upnpDlnaController.loadAndPlay(
                device = device,
                track = track,
                audioUrl = audioUrl,
                artUrl = artUrl,
                mimeType = mime,
                positionMs = positionMs,
                autoPlay = autoPlay,
            )
        }
    }

    fun play() {
        val device = _castState.value.connectedDevice ?: return
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastController.play()
                CastProtocol.UPNP_DLNA -> upnpDlnaController.play()
            }
        }
    }

    fun pause() {
        val device = _castState.value.connectedDevice ?: return
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastController.pause()
                CastProtocol.UPNP_DLNA -> upnpDlnaController.pause()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val device = _castState.value.connectedDevice ?: return
        scope.launch {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastController.seekTo(positionMs)
                CastProtocol.UPNP_DLNA -> upnpDlnaController.seekTo(positionMs)
            }
        }
    }

    fun setVolume(volume01: Float) {
        val device = _castState.value.connectedDevice ?: return
        val clamped = volume01.coerceIn(0f, 1f)
        _castState.update { it.copy(tvVolume = clamped) }
        volumeDebounceJob?.cancel()
        volumeDebounceJob = scope.launch {
            delay(50L)
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastController.setVolume(clamped)
                CastProtocol.UPNP_DLNA -> upnpDlnaController.setVolume(clamped)
            }
        }
    }

    fun adjustVolumeBy(delta: Float): Boolean {
        if (_castState.value.connectedDevice == null) return false
        setVolume(_castState.value.tvVolume + delta)
        return true
    }

    suspend fun disconnect() {
        val device = _castState.value.connectedDevice
        _castState.update { it.copy(connectedDevice = null, connectingDeviceId = null, errorMessage = null) }
        if (device != null) {
            when (device.protocol) {
                CastProtocol.GOOGLE_CAST -> googleCastController.disconnect()
                CastProtocol.UPNP_DLNA -> upnpDlnaController.disconnect()
            }
        }
        httpServer.release(HTTP_OWNER_TV_CAST)
        releaseWifiLock()
    }

    private fun handleRemoteStatus(status: RemotePlaybackStatus) {
        scope.launch(Dispatchers.Main.immediate) {
            runCatching {
                _remoteStatus.value = status
                _castState.update { it.copy(tvVolume = status.volume.coerceIn(0f, 1f)) }
                onRemoteStatusChanged(status)
            }
        }
    }

    private fun handleRemoteTrackEnded() {
        scope.launch(Dispatchers.Main.immediate) {
            runCatching { onRemoteTrackEnded() }
        }
    }

    private fun handleUnexpectedDisconnect(reason: String) {
        scope.launch(Dispatchers.Main.immediate) {
            runCatching {
                val hadDevice = _castState.value.connectedDevice != null
                _castState.update {
                    it.copy(
                        connectedDevice = null,
                        connectingDeviceId = null,
                        errorMessage = if (hadDevice) reason else it.errorMessage,
                    )
                }
                httpServer.release(HTTP_OWNER_TV_CAST)
                releaseWifiLock()
                if (hadDevice) {
                    onRemoteDisconnectedUnexpectedly(reason)
                }
            }
        }
    }

    private fun acquireWifiLock() {
        runCatching {
            val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wifiManager?.createWifiLock(mode, "mona_cast_wifi_lock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld == false) {
                wifiLock?.acquire()
            }
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        }
    }

    fun release() {
        volumeDebounceJob?.cancel()
        stopDiscovery()
        googleCastController.release()
        upnpDlnaController.release()
        httpServer.release(HTTP_OWNER_TV_CAST)
        releaseWifiLock()
        scope.cancel()
    }

    companion object {
        private const val HTTP_OWNER_TV_CAST = "tv_cast"
    }
}
