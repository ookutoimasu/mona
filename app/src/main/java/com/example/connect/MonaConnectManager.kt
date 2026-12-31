package com.example.connect

import android.content.Context
import com.example.cast.LocalCastHttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified orchestrator for Mona Connect (Phone <-> Phone / Tablet).
 *
 * - Online whenever Mona is in foreground OR active music playback is running (zero idle battery drain).
 * - Automatically pairs devices on the same Google account (SHA-256 email room) or manual 6-digit Connect Code
 *   over Firebase Realtime Database REST + SSE.
 * - Parallel local Wi-Fi discovery & LAN RPC via NsdManager + shared LocalCastHttpServer so same-Wi-Fi control
 *   and local-only audio streaming work even without Firebase or internet.
 */
class MonaConnectManager(
    private val context: Context,
    private val localHttpServer: LocalCastHttpServer,
    private val localStateProvider: () -> MonaRemotePlaybackState,
    private val onIncomingCommand: (MonaRemoteCommand) -> Unit,
    private val onConnectedPeerState: (MonaRemotePlaybackState) -> Unit,
    private val onPeerDisconnectedUnexpectedly: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val rtdbClient = FirebaseRtdbClient()
    private val nsdTransport = MonaNsdLanTransport(context)
    private val formFactor = MonaDeviceFormFactor.detectLocal(context)

    private val _uiState = MutableStateFlow(MonaConnectUiState())
    val uiState: StateFlow<MonaConnectUiState> = _uiState.asStateFlow()

    private val cloudPeers = MutableStateFlow<List<MonaPeerDevice>>(emptyList())
    private val processedCommandIds = ConcurrentHashMap<String, Long>()

    private var config = MonaConnectConfig()
    private var isAppInForeground = true
    private var isLocalPlaybackActive = false
    private var isRunningOnline = false

    private var heartbeatJob: Job? = null
    private var commandSseJob: Job? = null
    private var devicesPollJob: Job? = null
    private var peerStateObserveJob: Job? = null
    private var volumeDebounceJob: Job? = null
    private var statePublishThrottleJob: Job? = null
    private var lastNsdSummary: String = ""
    private var lastNsdPlaying: Boolean = false

    init {
        localHttpServer.connectStateProvider = {
            localStateProvider().toJson().toString()
        }
        localHttpServer.connectCommandHandler = { bodyText ->
            val cmd = runCatching { MonaRemoteCommand.fromJson(JSONObject(bodyText)) }.getOrNull()
            if (cmd != null && config.enabled) {
                scope.launch { dispatchIncomingCommandIfFresh(cmd) }
                true
            } else {
                false
            }
        }

        scope.launch {
            nsdTransport.lanPeers.collect { mergeAndPublishPeers() }
        }
        scope.launch {
            cloudPeers.collect { mergeAndPublishPeers() }
        }
    }

    fun updateConfig(newConfig: MonaConnectConfig) {
        val oldKey = "${config.deviceId}|${config.deviceName}|${config.enabled}|${config.validatedFirebaseUrl}|${config.resolvedRoomKey}"
        config = newConfig
        val newKey = "${config.deviceId}|${config.deviceName}|${config.enabled}|${config.validatedFirebaseUrl}|${config.resolvedRoomKey}"

        _uiState.update {
            it.copy(
                deviceId = config.deviceId,
                deviceName = config.deviceName,
                isEnabled = config.enabled,
                isCloudConfigured = config.validatedFirebaseUrl != null && config.resolvedRoomKey != null,
                roomModeLabel = config.roomModeLabel,
            )
        }

        if (oldKey != newKey) {
            if (!config.enabled && _uiState.value.connectedPeer != null) {
                disconnectPeer(sendPause = false)
            }
            restartOnlineLifecycleIfNeeded(forceRestart = true)
        }
    }

    fun setAppForeground(inForeground: Boolean) {
        if (isAppInForeground == inForeground) return
        isAppInForeground = inForeground
        restartOnlineLifecycleIfNeeded(forceRestart = false)
    }

    fun setLocalPlaybackActive(active: Boolean) {
        if (isLocalPlaybackActive == active) return
        isLocalPlaybackActive = active
        restartOnlineLifecycleIfNeeded(forceRestart = false)
    }

    fun notifyLocalPlaybackStateChanged(immediate: Boolean = false) {
        if (!isRunningOnline || !config.enabled) return
        val localState = localStateProvider()

        // Update NSD TXT record only when track title or play state actually changes
        val summary = formatTrackSummary(localState.title, localState.artist)
        if (summary != lastNsdSummary || localState.isPlaying != lastNsdPlaying) {
            lastNsdSummary = summary
            lastNsdPlaying = localState.isPlaying
            if (localHttpServer.isRunning) {
                nsdTransport.registerService(
                    deviceId = config.deviceId,
                    deviceName = config.deviceName,
                    formFactor = formFactor,
                    port = localHttpServer.boundPort,
                    lanToken = localHttpServer.sessionToken,
                    isPlaying = localState.isPlaying,
                    trackSummary = summary,
                )
            }
        }

        val firebaseUrl = config.validatedFirebaseUrl ?: return
        val roomKey = config.resolvedRoomKey ?: return
        if (config.deviceId.isBlank()) return

        statePublishThrottleJob?.cancel()
        statePublishThrottleJob = scope.launch {
            if (!immediate) delay(350L)
            rtdbClient.publishPlaybackState(firebaseUrl, roomKey, config.deviceId, localState)
            publishCloudPresenceOnce()
        }
    }

    fun refreshPeers() {
        if (!config.enabled) return
        _uiState.update { it.copy(isScanning = true, errorMessage = null) }
        if (config.deviceId.isNotBlank()) {
            nsdTransport.restartDiscovery(config.deviceId)
        }
        scope.launch {
            refreshCloudPeersOnce()
            delay(800L)
            _uiState.update { it.copy(isScanning = false) }
        }
    }

    fun startActiveDiscovery() {
        if (!config.enabled) return
        _uiState.update { it.copy(isScanning = true, errorMessage = null) }
        if (!isRunningOnline) {
            restartOnlineLifecycleIfNeeded(forceRestart = false)
        } else if (config.deviceId.isNotBlank()) {
            nsdTransport.startDiscovery(config.deviceId)
        }
        devicesPollJob?.cancel()
        devicesPollJob = scope.launch {
            while (isActive) {
                refreshCloudPeersOnce()
                _uiState.update { it.copy(isScanning = false) }
                delay(5_000L)
            }
        }
    }

    fun stopActiveDiscovery() {
        devicesPollJob?.cancel()
        devicesPollJob = null
        _uiState.update { it.copy(isScanning = false) }
    }

    suspend fun connectToPeer(
        peer: MonaPeerDevice,
        initialCommand: MonaRemoteCommand?,
    ): Result<Unit> {
        _uiState.update { it.copy(connectingPeerId = peer.deviceId, errorMessage = null) }

        if (peer.isSameWifi) {
            localHttpServer.acquire(HTTP_OWNER_PEER_STREAM)
        }

        val sent = if (initialCommand != null) {
            deliverCommandToPeer(peer, initialCommand)
        } else {
            true
        }

        if (!sent) {
            localHttpServer.release(HTTP_OWNER_PEER_STREAM)
            val msg = "Could not reach ${peer.name}"
            _uiState.update { it.copy(connectingPeerId = null, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        _uiState.update {
            it.copy(
                connectedPeer = peer,
                connectingPeerId = null,
                errorMessage = null,
            )
        }
        startObservingConnectedPeer(peer)
        return Result.success(Unit)
    }

    fun sendCommandToConnectedPeer(command: MonaRemoteCommand) {
        val peer = _uiState.value.connectedPeer ?: return
        scope.launch {
            deliverCommandToPeer(peer, command)
        }
    }

    fun setRemoteVolume(volume01: Float) {
        val peer = _uiState.value.connectedPeer ?: return
        val clamped = volume01.coerceIn(0f, 1f)
        _uiState.update { it.copy(remoteVolume = clamped) }
        volumeDebounceJob?.cancel()
        volumeDebounceJob = scope.launch {
            delay(50L)
            deliverCommandToPeer(
                peer,
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = MonaCommandType.SET_VOLUME,
                    fromDeviceId = config.deviceId,
                    volume = clamped,
                )
            )
        }
    }

    fun adjustRemoteVolumeBy(delta: Float): Boolean {
        if (_uiState.value.connectedPeer == null) return false
        setRemoteVolume(_uiState.value.remoteVolume + delta)
        return true
    }

    fun disconnectPeer(sendPause: Boolean = true) {
        val peer = _uiState.value.connectedPeer
        peerStateObserveJob?.cancel()
        peerStateObserveJob = null
        volumeDebounceJob?.cancel()
        _uiState.update { it.copy(connectedPeer = null, connectingPeerId = null, errorMessage = null) }
        localHttpServer.release(HTTP_OWNER_PEER_STREAM)

        if (peer != null && sendPause) {
            scope.launch {
                deliverCommandToPeer(
                    peer,
                    MonaRemoteCommand(
                        id = UUID.randomUUID().toString(),
                        type = MonaCommandType.PAUSE,
                        fromDeviceId = config.deviceId,
                    )
                )
            }
        }
        restartOnlineLifecycleIfNeeded(forceRestart = false)
    }

    private fun startObservingConnectedPeer(peer: MonaPeerDevice) {
        peerStateObserveJob?.cancel()
        peerStateObserveJob = scope.launch {
            val firebaseUrl = config.validatedFirebaseUrl
            val roomKey = config.resolvedRoomKey

            if (firebaseUrl != null && roomKey != null && peer.isOnlineCloud) {
                // Fetch initial snapshot immediately, then follow SSE live updates
                rtdbClient.fetchPlaybackState(firebaseUrl, roomKey, peer.deviceId)?.let { state ->
                    _uiState.update { it.copy(remoteVolume = state.volume.coerceIn(0f, 1f)) }
                    onConnectedPeerState(state)
                }
                rtdbClient.observePeerState(firebaseUrl, roomKey, peer.deviceId).collect { state ->
                    _uiState.update { it.copy(remoteVolume = state.volume.coerceIn(0f, 1f)) }
                    onConnectedPeerState(state)
                }
            } else if (peer.hasDirectLanEndpoint) {
                var consecutiveFailures = 0
                while (isActive) {
                    val state = nsdTransport.fetchLanState(peer)
                    if (state != null) {
                        consecutiveFailures = 0
                        _uiState.update { it.copy(remoteVolume = state.volume.coerceIn(0f, 1f)) }
                        onConnectedPeerState(state)
                    } else {
                        consecutiveFailures++
                        if (consecutiveFailures >= 8) {
                            handleUnexpectedPeerDisconnect("Lost Wi-Fi connection to ${peer.name}")
                            break
                        }
                    }
                    delay(1_000L)
                }
            }
        }
    }

    private fun handleUnexpectedPeerDisconnect(reason: String) {
        val hadPeer = _uiState.value.connectedPeer != null
        disconnectPeer(sendPause = false)
        if (hadPeer) {
            onPeerDisconnectedUnexpectedly(reason)
        }
    }

    private suspend fun deliverCommandToPeer(
        peer: MonaPeerDevice,
        command: MonaRemoteCommand,
    ): Boolean {
        // Prefer direct LAN HTTP when on the same Wi-Fi (instant latency + works without Firebase)
        if (peer.hasDirectLanEndpoint) {
            if (nsdTransport.sendLanCommand(peer, command)) {
                return true
            }
        }
        val firebaseUrl = config.validatedFirebaseUrl
        val roomKey = config.resolvedRoomKey
        if (firebaseUrl != null && roomKey != null) {
            return rtdbClient.sendCommand(firebaseUrl, roomKey, peer.deviceId, command)
        }
        return false
    }

    private fun restartOnlineLifecycleIfNeeded(forceRestart: Boolean) {
        val shouldBeOnline = config.enabled &&
            config.deviceId.isNotBlank() &&
            (isAppInForeground || isLocalPlaybackActive || _uiState.value.connectedPeer != null)

        if (!shouldBeOnline) {
            stopOnlineEngine()
            return
        }
        if (isRunningOnline && !forceRestart) return

        stopOnlineEngine()
        startOnlineEngine()
    }

    private fun startOnlineEngine() {
        isRunningOnline = true

        // 1. Start local Wi-Fi NSD + shared HTTP endpoint for LAN peer discovery & RPC
        if (localHttpServer.acquire(HTTP_OWNER_NSD_ONLINE)) {
            val localState = localStateProvider()
            val summary = formatTrackSummary(localState.title, localState.artist)
            lastNsdSummary = summary
            lastNsdPlaying = localState.isPlaying
            nsdTransport.registerService(
                deviceId = config.deviceId,
                deviceName = config.deviceName,
                formFactor = formFactor,
                port = localHttpServer.boundPort,
                lanToken = localHttpServer.sessionToken,
                isPlaying = localState.isPlaying,
                trackSummary = summary,
            )
            nsdTransport.startDiscovery(config.deviceId)
        }

        // 2. Start Firebase RTDB heartbeat + SSE command listener if configured
        val firebaseUrl = config.validatedFirebaseUrl
        val roomKey = config.resolvedRoomKey
        if (firebaseUrl != null && roomKey != null) {
            heartbeatJob = scope.launch {
                while (isActive) {
                    publishCloudPresenceOnce()
                    rtdbClient.publishPlaybackState(firebaseUrl, roomKey, config.deviceId, localStateProvider())
                    refreshCloudPeersOnce()
                    delay(MONA_CONNECT_HEARTBEAT_MS)
                }
            }

            commandSseJob = scope.launch {
                rtdbClient.observeCommands(firebaseUrl, roomKey, config.deviceId).collect { (cmdKey, cmd) ->
                    dispatchIncomingCommandIfFresh(cmd)
                    // Consume command cleanly so it never replays on reconnect
                    scope.launch {
                        rtdbClient.deleteCommand(firebaseUrl, roomKey, config.deviceId, cmdKey)
                    }
                }
            }
        }
    }

    private fun stopOnlineEngine() {
        isRunningOnline = false
        heartbeatJob?.cancel()
        heartbeatJob = null
        commandSseJob?.cancel()
        commandSseJob = null
        devicesPollJob?.cancel()
        devicesPollJob = null
        statePublishThrottleJob?.cancel()
        statePublishThrottleJob = null
        nsdTransport.unregisterService()
        nsdTransport.stopDiscovery()
        localHttpServer.release(HTTP_OWNER_NSD_ONLINE)
    }

    private suspend fun publishCloudPresenceOnce() {
        val firebaseUrl = config.validatedFirebaseUrl ?: return
        val roomKey = config.resolvedRoomKey ?: return
        if (config.deviceId.isBlank()) return
        val state = localStateProvider()
        val peer = MonaPeerDevice(
            deviceId = config.deviceId,
            name = config.deviceName,
            type = formFactor,
            lastSeenMs = System.currentTimeMillis(),
            localHost = localHttpServer.hostIp.takeIf { localHttpServer.isRunning && it.isNotBlank() },
            localPort = if (localHttpServer.isRunning) localHttpServer.boundPort else 0,
            lanToken = localHttpServer.sessionToken.takeIf { localHttpServer.isRunning && it.isNotBlank() },
            isPlaying = state.isPlaying,
            currentTrackSummary = formatTrackSummary(state.title, state.artist),
            isOnlineCloud = true,
            isSameWifi = localHttpServer.isRunning,
        )
        rtdbClient.putDevicePresence(firebaseUrl, roomKey, config.deviceId, peer)
    }

    private suspend fun refreshCloudPeersOnce() {
        val firebaseUrl = config.validatedFirebaseUrl ?: run {
            cloudPeers.value = emptyList()
            return
        }
        val roomKey = config.resolvedRoomKey ?: run {
            cloudPeers.value = emptyList()
            return
        }
        val now = System.currentTimeMillis()
        val fetched = rtdbClient.fetchRoomDevices(firebaseUrl, roomKey)
            .filter { peer ->
                peer.deviceId != config.deviceId &&
                    (now - peer.lastSeenMs) in -30_000L..MONA_CONNECT_ONLINE_THRESHOLD_MS
            }
        cloudPeers.value = fetched
    }

    private fun mergeAndPublishPeers() {
        val byId = LinkedHashMap<String, MonaPeerDevice>()
        cloudPeers.value.forEach { peer ->
            if (peer.deviceId != config.deviceId) {
                byId[peer.deviceId] = peer
            }
        }
        nsdTransport.lanPeers.value.forEach { lan ->
            if (lan.deviceId == config.deviceId) return@forEach
            val existing = byId[lan.deviceId]
            if (existing != null) {
                byId[lan.deviceId] = existing.copy(
                    name = lan.name.ifBlank { existing.name },
                    localHost = lan.localHost ?: existing.localHost,
                    localPort = if (lan.localPort > 0) lan.localPort else existing.localPort,
                    lanToken = lan.lanToken ?: existing.lanToken,
                    isSameWifi = true,
                    isOnlineCloud = true,
                    isPlaying = existing.isPlaying || lan.isPlaying,
                    currentTrackSummary = existing.currentTrackSummary.ifBlank { lan.currentTrackSummary },
                )
            } else {
                byId[lan.deviceId] = lan
            }
        }

        val sorted = byId.values.sortedBy { it.name.lowercase(Locale.US) }
        val connectedId = _uiState.value.connectedPeer?.deviceId
        val refreshedConnected = connectedId?.let { id -> sorted.firstOrNull { it.deviceId == id } }
        _uiState.update { state ->
            state.copy(
                discoveredPeers = sorted,
                connectedPeer = refreshedConnected ?: state.connectedPeer,
            )
        }
    }

    private fun dispatchIncomingCommandIfFresh(cmd: MonaRemoteCommand) {
        if (!config.enabled) return
        if (cmd.fromDeviceId == config.deviceId) return
        val now = System.currentTimeMillis()
        // Drop stale queued commands older than 30 seconds
        if (now - cmd.createdAtMs > 30_000L) return
        if (processedCommandIds.putIfAbsent(cmd.id, now) != null) return
        // Prune old dedupe entries occasionally
        if (processedCommandIds.size > 128) {
            processedCommandIds.entries.removeIf { now - it.value > 60_000L }
        }
        onIncomingCommand(cmd)
    }

    private fun formatTrackSummary(title: String, artist: String): String {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return ""
        val cleanArtist = artist.trim()
        return if (cleanArtist.isBlank() || cleanArtist.equals("Unknown Artist", ignoreCase = true)) {
            cleanTitle
        } else {
            "$cleanTitle · $cleanArtist"
        }
    }

    fun release() {
        val firebaseUrl = config.validatedFirebaseUrl
        val roomKey = config.resolvedRoomKey
        val myId = config.deviceId
        if (firebaseUrl != null && roomKey != null && myId.isNotBlank()) {
            scope.launch {
                rtdbClient.removeDevicePresence(firebaseUrl, roomKey, myId)
            }
        }
        disconnectPeer(sendPause = false)
        stopOnlineEngine()
        localHttpServer.connectStateProvider = null
        localHttpServer.connectCommandHandler = null
        nsdTransport.release()
        scope.cancel()
    }

    companion object {
        private const val HTTP_OWNER_NSD_ONLINE = "mona_connect_nsd"
        private const val HTTP_OWNER_PEER_STREAM = "mona_connect_stream"
    }
}
