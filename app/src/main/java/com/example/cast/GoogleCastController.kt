package com.example.cast

import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.example.data.db.TrackEntity
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Google Cast SDK + AndroidX MediaRouter controller for 1-click casting to Chromecast,
 * Google TV, Android TV, and Google Cast speakers via the Default Media Receiver.
 */
class GoogleCastController(
    private val context: Context,
    private val onStatusUpdate: (RemotePlaybackStatus) -> Unit,
    private val onTrackEnded: () -> Unit,
    private val onSessionEndedExternally: () -> Unit,
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val mediaRouter: MediaRouter? = runCatching { MediaRouter.getInstance(context) }.getOrNull()
    private val routeSelector: MediaRouteSelector = MediaRouteSelector.Builder()
        .addControlCategory(CastMediaControlIntent.categoryForCast(MonaCastOptionsProvider.CAST_RECEIVER_APP_ID))
        .build()

    @Volatile
    private var castContext: CastContext? = null

    @Volatile
    private var activeSession: CastSession? = null

    @Volatile
    private var pendingConnectDeferred: CompletableDeferred<CastSession?>? = null

    @Volatile
    private var trackEndDispatched = false

    @Volatile
    private var isExpectingDisconnect = false

    private var tickerJob: Job? = null
    private var isCallbackRegistered = false

    private val remoteMediaCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            runCatching {
                val client = activeSession?.remoteMediaClient ?: return
                val status = client.mediaStatus
                val playerState = status?.playerState ?: MediaStatus.PLAYER_STATE_UNKNOWN
                val idleReason = status?.idleReason ?: MediaStatus.IDLE_REASON_NONE

                val isPlaying = playerState == MediaStatus.PLAYER_STATE_PLAYING
                val isBuffering = playerState == MediaStatus.PLAYER_STATE_BUFFERING ||
                    playerState == MediaStatus.PLAYER_STATE_LOADING
                val durationMs = client.mediaInfo?.streamDuration?.takeIf { it > 0L } ?: 0L
                val positionMs = client.approximateStreamPosition.coerceAtLeast(0L)
                val volume = (activeSession?.volume ?: 0.5).toFloat().coerceIn(0f, 1f)

                val finished = playerState == MediaStatus.PLAYER_STATE_IDLE &&
                    idleReason == MediaStatus.IDLE_REASON_FINISHED

                if (finished && !trackEndDispatched) {
                    trackEndDispatched = true
                    onStatusUpdate(
                        RemotePlaybackStatus(
                            isPlaying = false,
                            isBuffering = false,
                            positionMs = durationMs,
                            durationMs = durationMs,
                            volume = volume,
                            trackEnded = true,
                        ),
                    )
                    onTrackEnded()
                } else {
                    onStatusUpdate(
                        RemotePlaybackStatus(
                            isPlaying = isPlaying,
                            isBuffering = isBuffering,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            volume = volume,
                            trackEnded = false,
                        ),
                    )
                }
            }
        }
    }

    private val sessionManagerListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = Unit

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            runCatching {
                attachSession(session)
                pendingConnectDeferred?.complete(session)
                pendingConnectDeferred = null
            }
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            runCatching {
                pendingConnectDeferred?.complete(null)
                pendingConnectDeferred = null
            }
        }

        override fun onSessionEnding(session: CastSession) = Unit

        override fun onSessionEnded(session: CastSession, error: Int) {
            runCatching {
                val wasExternal = !isExpectingDisconnect && activeSession != null
                detachSession()
                pendingConnectDeferred?.complete(null)
                pendingConnectDeferred = null
                if (wasExternal) {
                    onSessionEndedExternally()
                }
            }
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            runCatching { attachSession(session) }
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) = Unit

        override fun onSessionSuspended(session: CastSession, reason: Int) = Unit
    }

    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
            publishDiscoveredRoutes()
        }

        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) {
            publishDiscoveredRoutes()
        }

        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
            publishDiscoveredRoutes()
        }
    }

    init {
        initCastContextSafely()
    }

    private fun initCastContextSafely() {
        runCatching {
            val task = CastContext.getSharedInstance(context, ContextCompat.getMainExecutor(context))
            task.addOnSuccessListener { ctx ->
                castContext = ctx
                runCatching {
                    ctx.sessionManager.addSessionManagerListener(sessionManagerListener, CastSession::class.java)
                    ctx.sessionManager.currentCastSession?.let { attachSession(it) }
                }
            }
        }
    }

    fun startDiscovery() {
        val router = mediaRouter ?: return
        scope.launch {
            runCatching {
                if (isCallbackRegistered) {
                    router.removeCallback(routeCallback)
                }
                router.addCallback(
                    routeSelector,
                    routeCallback,
                    MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN,
                )
                isCallbackRegistered = true
                publishDiscoveredRoutes()
            }
        }
    }

    fun stopDiscovery() {
        val router = mediaRouter ?: return
        scope.launch {
            runCatching {
                if (isCallbackRegistered) {
                    router.removeCallback(routeCallback)
                    isCallbackRegistered = false
                }
            }
        }
    }

    private fun publishDiscoveredRoutes() {
        val router = mediaRouter ?: return
        val castRoutes = router.routes
            .filter { route ->
                !route.isDefault &&
                    !route.isBluetooth &&
                    route.matchesSelector(routeSelector) &&
                    route.isEnabled
            }
            .map { route ->
                val lower = "${route.name} ${route.description.orEmpty()}".lowercase(Locale.US)
                val formFactor = when {
                    route.deviceType == MediaRouter.RouteInfo.DEVICE_TYPE_SPEAKER ||
                        lower.contains("speaker") ||
                        lower.contains("mini") ||
                        lower.contains("nest audio") ||
                        lower.contains("home") && !lower.contains("tv") -> CastDeviceFormFactor.SPEAKER
                    else -> CastDeviceFormFactor.TV
                }
                CastDevice(
                    id = "cast_${route.id}",
                    name = route.name.ifBlank { "Google Cast" },
                    protocol = CastProtocol.GOOGLE_CAST,
                    formFactor = formFactor,
                    routeId = route.id,
                )
            }
            .sortedBy { it.name.lowercase(Locale.US) }

        _devices.value = castRoutes
    }

    suspend fun connectAndLoad(
        device: CastDevice,
        track: TrackEntity,
        audioUrl: String,
        artUrl: String?,
        mimeType: String,
        positionMs: Long,
        autoPlay: Boolean,
    ): Result<Unit> = withContext(Dispatchers.Main.immediate) {
        try {
            val router = mediaRouter ?: return@withContext Result.failure(IllegalStateException("MediaRouter unavailable"))
            val targetRoute = router.routes.firstOrNull { it.id == device.routeId }
                ?: return@withContext Result.failure(IllegalStateException("${device.name} is no longer available"))

            isExpectingDisconnect = false
            val current = activeSession
            val session: CastSession? = if (current != null && current.isConnected && router.selectedRoute.id == targetRoute.id) {
                current
            } else {
                val deferred = CompletableDeferred<CastSession?>()
                pendingConnectDeferred?.cancel()
                pendingConnectDeferred = deferred
                router.selectRoute(targetRoute)
                withTimeoutOrNull(14_000L) { deferred.await() }
            }

            if (session == null || !session.isConnected) {
                return@withContext Result.failure(IllegalStateException("Could not connect to ${device.name}"))
            }

            loadMedia(track, audioUrl, artUrl, mimeType, positionMs, autoPlay)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun loadMedia(
        track: TrackEntity,
        audioUrl: String,
        artUrl: String?,
        mimeType: String,
        positionMs: Long,
        autoPlay: Boolean,
    ): Result<Unit> = withContext(Dispatchers.Main.immediate) {
        try {
            val client = activeSession?.remoteMediaClient
                ?: return@withContext Result.failure(IllegalStateException("No active Cast session"))

            trackEndDispatched = false
            val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(MediaMetadata.KEY_TITLE, track.title)
                putString(MediaMetadata.KEY_ARTIST, track.artist)
                if (track.album.isNotBlank()) {
                    putString(MediaMetadata.KEY_ALBUM_TITLE, track.album)
                }
                if (!artUrl.isNullOrBlank()) {
                    addImage(WebImage(Uri.parse(artUrl)))
                }
            }

            val mediaInfo = MediaInfo.Builder(audioUrl)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(mimeType)
                .setMetadata(metadata)
                .apply {
                    if (track.durationMs > 0L) setStreamDuration(track.durationMs)
                }
                .build()

            val loadRequest = MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(autoPlay)
                .setCurrentTime(positionMs.coerceAtLeast(0L))
                .build()

            client.load(loadRequest)
            val volume = (activeSession?.volume ?: 0.5).toFloat().coerceIn(0f, 1f)
            onStatusUpdate(
                RemotePlaybackStatus(
                    isPlaying = autoPlay,
                    isBuffering = autoPlay,
                    positionMs = positionMs.coerceAtLeast(0L),
                    durationMs = track.durationMs,
                    volume = volume,
                ),
            )
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun play() {
        scope.launch { runCatching { activeSession?.remoteMediaClient?.play() } }
    }

    fun pause() {
        scope.launch { runCatching { activeSession?.remoteMediaClient?.pause() } }
    }

    fun seekTo(positionMs: Long) {
        scope.launch {
            runCatching {
                val opts = MediaSeekOptions.Builder()
                    .setPosition(positionMs.coerceAtLeast(0L))
                    .build()
                activeSession?.remoteMediaClient?.seek(opts)
            }
        }
    }

    fun setVolume(volume01: Float) {
        scope.launch {
            runCatching {
                activeSession?.volume = volume01.coerceIn(0f, 1f).toDouble()
            }
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.Main.immediate) {
        isExpectingDisconnect = true
        runCatching { activeSession?.remoteMediaClient?.stop() }
        runCatching { castContext?.sessionManager?.endCurrentSession(true) }
        runCatching { mediaRouter?.unselect(MediaRouter.UNSELECT_REASON_STOPPED) }
        detachSession()
        isExpectingDisconnect = false
    }

    private fun attachSession(session: CastSession) {
        detachSession()
        activeSession = session
        session.remoteMediaClient?.registerCallback(remoteMediaCallback)
        startPositionTicker()
    }

    private fun detachSession() {
        tickerJob?.cancel()
        tickerJob = null
        runCatching { activeSession?.remoteMediaClient?.unregisterCallback(remoteMediaCallback) }
        activeSession = null
        trackEndDispatched = false
    }

    private fun startPositionTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive && activeSession != null) {
                runCatching {
                    val client = activeSession?.remoteMediaClient
                    if (client != null && client.isPlaying) {
                        val pos = client.approximateStreamPosition.coerceAtLeast(0L)
                        val dur = client.mediaInfo?.streamDuration?.takeIf { it > 0L } ?: 0L
                        val vol = (activeSession?.volume ?: 0.5).toFloat().coerceIn(0f, 1f)
                        onStatusUpdate(
                            RemotePlaybackStatus(
                                isPlaying = true,
                                isBuffering = false,
                                positionMs = pos,
                                durationMs = dur,
                                volume = vol,
                            ),
                        )
                    }
                }
                delay(500L)
            }
        }
    }

    fun release() {
        stopDiscovery()
        detachSession()
        runCatching {
            castContext?.sessionManager?.removeSessionManagerListener(sessionManagerListener, CastSession::class.java)
        }
        scope.cancel()
    }
}
