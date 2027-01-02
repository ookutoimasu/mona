package com.example.playback

import android.content.ComponentName
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.example.cast.CastDevice
import com.example.cast.CastUiState
import com.example.cast.RemotePlaybackStatus
import com.example.cast.UnifiedCastManager
import com.example.connect.MonaCommandType
import com.example.connect.MonaConnectConfig
import com.example.connect.MonaConnectManager
import com.example.connect.MonaConnectUiState
import com.example.connect.MonaPeerDevice
import com.example.connect.MonaQueueItemPayload
import com.example.connect.MonaRemoteCommand
import com.example.connect.MonaRemotePlaybackState
import com.example.data.db.TrackEntity
import java.util.UUID
import kotlin.math.roundToInt
import com.google.common.util.concurrent.ListenableFuture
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

enum class RepeatModeOption(val code: Int) {
    OFF(0),
    ALL(1),
    ONE(2);

    fun next(): RepeatModeOption = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }

    fun toMedia3(): Int = when (this) {
        OFF -> Player.REPEAT_MODE_OFF
        ALL -> Player.REPEAT_MODE_ALL
        ONE -> Player.REPEAT_MODE_ONE
    }

    companion object {
        fun fromCode(code: Int): RepeatModeOption = entries.firstOrNull { it.code == code } ?: OFF
        fun fromMedia3(mode: Int): RepeatModeOption = when (mode) {
            Player.REPEAT_MODE_ALL -> ALL
            Player.REPEAT_MODE_ONE -> ONE
            else -> OFF
        }
    }
}

enum class PlaybackContextType(val headerLabel: String) {
    ALBUM("Playing from Album"),
    PLAYLIST("Playing from Playlist"),
    SEARCH("Playing from Search"),
    PLAY_QUEUE("Playing from Play Queue"),
}

enum class AudioOutputKind {
    PHONE_SPEAKER,
    WIRED,
    BLUETOOTH,
    TV_CAST,
    OTHER_PHONE,
}

data class AudioOutputInfo(
    val kind: AudioOutputKind = AudioOutputKind.PHONE_SPEAKER,
    val label: String = "Phone Speaker",
) {
    val isExternalDevice: Boolean
        get() = kind != AudioOutputKind.PHONE_SPEAKER

    val showLabel: Boolean
        get() = kind != AudioOutputKind.PHONE_SPEAKER
}

enum class SleepTimerOption(val minutes: Int?) {
    OFF(null),
    MIN_15(15),
    MIN_30(30),
    MIN_45(45),
    MIN_60(60),
    END_OF_TRACK(0),
}

data class SleepTimerState(
    val option: SleepTimerOption = SleepTimerOption.OFF,
    val remainingMs: Long = 0L,
) {
    val isActive: Boolean
        get() = option != SleepTimerOption.OFF
}

/**
 * Serializable snapshot of playback state for seamless Phone <-> TV handoff.
 */
data class PlaybackSnapshot(
    val currentTrackId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val queueTrackIds: List<String> = emptyList(),
    val currentIndex: Int = -1,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeOption = RepeatModeOption.OFF,
    val contextType: PlaybackContextType = PlaybackContextType.PLAY_QUEUE,
    val contextName: String = "",
    val volume: Float = 1f,
)

/**
 * Pure mathematical curves for the optional local Vinyl Mode turntable brake & spin-up audio effect.
 */
object VinylAudioCurve {
    const val BRAKE_DURATION_MS: Long = 240L
    const val BRAKE_FADE_MS: Long = 80L
    const val BRAKE_START_SPEED: Float = 1.0f
    const val BRAKE_END_SPEED: Float = 0.25f

    const val SPIN_UP_DURATION_MS: Long = 200L
    const val SPIN_UP_START_SPEED: Float = 0.45f
    const val SPIN_UP_END_SPEED: Float = 1.0f

    /**
     * Returns (speedAndPitch, volume) at [elapsedMs] within [0..BRAKE_DURATION_MS].
     * Speed & pitch ramp smoothly 1.0f -> 0.25f across 240ms; volume fades 1.0f -> 0.0f across the last 80ms.
     */
    fun brakeSample(elapsedMs: Long): Pair<Float, Float> {
        val clamped = elapsedMs.coerceIn(0L, BRAKE_DURATION_MS)
        val t = clamped.toFloat() / BRAKE_DURATION_MS.toFloat()
        // Smooth ease-out deceleration mimicking heavy platter friction
        val eased = 1f - (1f - t) * (1f - t)
        val speedPitch = (BRAKE_START_SPEED + (BRAKE_END_SPEED - BRAKE_START_SPEED) * eased)
            .coerceIn(BRAKE_END_SPEED, BRAKE_START_SPEED)

        val fadeStartMs = BRAKE_DURATION_MS - BRAKE_FADE_MS
        val volume = if (clamped <= fadeStartMs) {
            1.0f
        } else {
            val fadeT = (clamped - fadeStartMs).toFloat() / BRAKE_FADE_MS.toFloat()
            (1.0f - fadeT).coerceIn(0.0f, 1.0f)
        }
        return speedPitch to volume
    }

    /**
     * Returns speed & pitch at [elapsedMs] within [0..SPIN_UP_DURATION_MS], ramping 0.45f -> 1.0f.
     */
    fun spinUpSample(elapsedMs: Long): Float {
        val clamped = elapsedMs.coerceIn(0L, SPIN_UP_DURATION_MS)
        val t = clamped.toFloat() / SPIN_UP_DURATION_MS.toFloat()
        val eased = 1f - (1f - t) * (1f - t)
        return (SPIN_UP_START_SPEED + (SPIN_UP_END_SPEED - SPIN_UP_START_SPEED) * eased)
            .coerceIn(SPIN_UP_START_SPEED, SPIN_UP_END_SPEED)
    }

    /**
     * Normalizes brake speed [0.25f..1.0f] into platter visual angular speed [0.0f..1.0f].
     */
    fun normalizedPlatterSpeed(audioSpeed: Float): Float {
        val span = (BRAKE_START_SPEED - BRAKE_END_SPEED).coerceAtLeast(0.01f)
        return ((audioSpeed - BRAKE_END_SPEED) / span).coerceIn(0f, 1f)
    }
}

/**
 * Pure decision helper for previous-track navigation (swipe right vs |< button).
 */
object TrackSkipPolicy {
    const val RESTART_THRESHOLD_MS: Long = 3_500L

    enum class PreviousAction {
        RESTART_CURRENT,
        GO_TO_PREVIOUS,
        WRAP_TO_LAST,
    }

    fun decidePreviousAction(
        positionMs: Long,
        currentIndex: Int,
        queueSize: Int,
        hasPreviousMediaItem: Boolean,
        repeatAll: Boolean,
        forcePrevious: Boolean,
        restartTrackOnPrevious: Boolean = false,
    ): PreviousAction {
        if (!forcePrevious && restartTrackOnPrevious && positionMs > RESTART_THRESHOLD_MS) {
            return PreviousAction.RESTART_CURRENT
        }
        if (hasPreviousMediaItem || currentIndex > 0) {
            return PreviousAction.GO_TO_PREVIOUS
        }
        if (repeatAll && queueSize > 1) {
            return PreviousAction.WRAP_TO_LAST
        }
        return PreviousAction.RESTART_CURRENT
    }
}

data class PlaybackUiState(
    val currentTrack: TrackEntity? = null,
    val queue: List<TrackEntity> = emptyList(),
    val queueItemIds: List<String> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatModeOption = RepeatModeOption.OFF,
    val audioOutput: AudioOutputInfo = AudioOutputInfo(),
    val contextType: PlaybackContextType = PlaybackContextType.PLAY_QUEUE,
    val contextName: String = "",
    val sleepTimer: SleepTimerState = SleepTimerState(),
    val vinylMotorSpeed: Float = 0f,
    val isVinylBraking: Boolean = false,
) {
    val activeAudioOutput: String
        get() = audioOutput.label

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    fun toSnapshot(): PlaybackSnapshot = PlaybackSnapshot(
        currentTrackId = currentTrack?.id,
        positionMs = positionMs,
        durationMs = durationMs,
        isPlaying = isPlaying,
        queueTrackIds = queue.map { it.id },
        currentIndex = currentIndex,
        shuffleEnabled = shuffleEnabled,
        repeatMode = repeatMode,
        contextType = contextType,
        contextName = contextName,
    )
}

/**
 * Isolated playback controller wrapping Media3 MediaController <-> MonoPlaybackService
 * AND UnifiedCastManager (Google Cast + Samsung UPnP/DLNA) for seamless 1-click Phone <-> TV handoff.
 */
class PlaybackController(
    private val context: Context,
    private val onTrackStarted: (String) -> Unit = {},
    private val onDurationDiscovered: (trackId: String, durationMs: Long) -> Unit = { _, _ -> },
    private val onCheckpoint: (trackId: String?, positionMs: Long) -> Unit = { _, _ -> },
    private val onModesChanged: (shuffle: Boolean, repeatCode: Int) -> Unit = { _, _ -> },
    private val onSleepTimerEnded: () -> Unit = {},
    private val onMessage: (String) -> Unit = {},
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scopeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        onMessage(throwable.message ?: "Playback error")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + scopeExceptionHandler)

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post { runCatching { block() } }
        }
    }
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var positionTickerJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var pendingCommands = mutableListOf<(MediaController) -> Unit>()
    private var lastCheckpointAt = 0L
    private var lastTransitionTrackId: String? = null

    private var desiredSmoothFade: Boolean = true
    private var desiredCrossfadeSeconds: Int = 0
    private var desiredRestartTrackOnPrevious: Boolean = false

    private val trackRegistry = mutableMapOf<String, TrackEntity>()

    @Volatile
    private var isRemoteCasting: Boolean = false

    @Volatile
    private var isRemotePeerConnected: Boolean = false

    @Volatile
    private var vinylModeEnabled: Boolean = false

    @Volatile
    private var isJamSessionActive: Boolean = false

    @Volatile
    private var isVinylBrakingActive: Boolean = false

    private val playPauseGuard = PlayPauseStateGuard(windowMs = 500L)

    @Volatile
    private var seekGraceUntilMs: Long = 0L

    @Volatile
    private var seekGraceTargetMs: Long = 0L

    private var vinylRampJob: Job? = null

    private val isAnyRemoteActive: Boolean
        get() = isRemoteCasting || isRemotePeerConnected

    private val shouldUseVinylAudioPhysics: Boolean
        get() = vinylModeEnabled && !isAnyRemoteActive && !isJamSessionActive

    private var remotePeerTickerJob: Job? = null
    private var lastConnectStatePublishAt = 0L

    private val castManager = UnifiedCastManager(
        context = context,
        trackLookup = { id -> trackRegistry[id] },
        onRemoteStatusChanged = ::handleRemoteStatusUpdate,
        onRemoteTrackEnded = ::handleRemoteTrackEnded,
        onRemoteDisconnectedUnexpectedly = ::handleUnexpectedRemoteDisconnect,
    )

    private val connectManager = MonaConnectManager(
        context = context,
        localHttpServer = castManager.httpServer,
        localStateProvider = ::buildLocalConnectState,
        onIncomingCommand = ::handleIncomingConnectCommand,
        onConnectedPeerState = ::handleConnectedPeerStateUpdate,
        onPeerDisconnectedUnexpectedly = ::handleUnexpectedPeerDisconnect,
    )

    val castState: StateFlow<CastUiState> = castManager.castState
    val connectState: StateFlow<MonaConnectUiState> = connectManager.uiState

    private val _state = MutableStateFlow(
        PlaybackUiState(audioOutput = detectAudioOutput()),
    )
    val state: StateFlow<PlaybackUiState> = _state.asStateFlow()

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioOutput()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioOutput()
        }
    }

    private val remoteBridgeListener = object : RemoteCastBridge.Listener {
        override fun onRemotePlay() {
            if (isAnyRemoteActive && !_state.value.isPlaying) {
                togglePlayPause()
            }
        }

        override fun onRemotePause() {
            if (isAnyRemoteActive && _state.value.isPlaying) {
                togglePlayPause()
            }
        }

        override fun onRemoteSeekTo(positionMs: Long) {
            if (isAnyRemoteActive) seekToMs(positionMs)
        }

        override fun onRemoteSkipNext() {
            if (isAnyRemoteActive) skipNext()
        }

        override fun onRemoteSkipPrevious() {
            if (isAnyRemoteActive) skipPrevious()
        }

        override fun onRemoteSetVolume(volume01: Float) {
            when {
                isRemoteCasting -> setTvVolume(volume01)
                isRemotePeerConnected -> setPeerVolume(volume01)
            }
        }

        override fun onRemoteAdjustVolume(delta: Float) {
            when {
                isRemoteCasting -> castManager.adjustVolumeBy(delta)
                isRemotePeerConnected -> connectManager.adjustRemoteVolumeBy(delta)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isAnyRemoteActive) return
            syncStateFromPlayer()
            connectManager.setLocalPlaybackActive(isPlaying)
            connectManager.notifyLocalPlaybackStateChanged(immediate = true)
            if (isPlaying) {
                startPositionTicker()
            } else {
                stopPositionTicker()
                saveCheckpointNow()
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (isAnyRemoteActive) return
            syncStateFromPlayer()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (isAnyRemoteActive) return
            val previousId = lastTransitionTrackId
            val newId = mediaItem?.mediaId
            lastTransitionTrackId = newId

            // Sleep Timer: End of track triggers smooth pause on auto-transition
            if (_state.value.sleepTimer.option == SleepTimerOption.END_OF_TRACK &&
                previousId != null &&
                newId != null &&
                previousId != newId &&
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
            ) {
                clearSleepTimer()
                mediaController?.pause()
                onSleepTimerEnded()
            }

            syncStateFromPlayer()
            connectManager.notifyLocalPlaybackStateChanged(immediate = true)
            if (newId != null) {
                onTrackStarted(newId)
                saveCheckpointNow()
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            if (isRemoteCasting) {
                syncQueueOnlyFromPlayer()
            } else if (!isRemotePeerConnected) {
                syncStateFromPlayer()
            }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (isRemoteCasting) {
                _state.update { it.copy(shuffleEnabled = shuffleModeEnabled) }
            } else if (!isRemotePeerConnected) {
                syncStateFromPlayer()
                connectManager.notifyLocalPlaybackStateChanged()
            }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            if (isRemoteCasting) {
                _state.update { it.copy(repeatMode = RepeatModeOption.fromMedia3(repeatMode)) }
            } else if (!isRemotePeerConnected) {
                syncStateFromPlayer()
                connectManager.notifyLocalPlaybackStateChanged()
            }
        }
    }

    init {
        RemoteCastBridge.listener = remoteBridgeListener
        runCatching {
            audioManager?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
        }
        connectToService()
    }

    private fun connectToService() {
        val token = SessionToken(context, ComponentName(context, MonoPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching {
                    val controller = future.get()
                    mediaController = controller
                    controller.addListener(playerListener)
                    pushTransitionConfig(controller)
                    val queued = pendingCommands.toList()
                    pendingCommands.clear()
                    queued.forEach { it.invoke(controller) }
                    syncStateFromPlayer()
                    if (controller.isPlaying && !isRemoteCasting) startPositionTicker()
                }
            },
            ContextCompat.getMainExecutor(context),
        )
    }

    private fun withController(block: (MediaController) -> Unit) {
        val controller = mediaController
        if (controller != null) {
            block(controller)
        } else {
            pendingCommands.add(block)
        }
    }

    // -------------------------------------------------------------------------
    // TV Cast / UPnP-DLNA Discovery & Seamless Phone <-> TV Handoff
    // -------------------------------------------------------------------------

    fun startCastDiscovery() {
        castManager.startDiscovery()
        connectManager.startActiveDiscovery()
    }

    fun stopCastDiscovery() {
        castManager.stopDiscovery()
        connectManager.stopActiveDiscovery()
    }

    fun refreshCastDiscovery() {
        castManager.refreshDiscovery()
        connectManager.refreshPeers()
    }

    fun updateMonaConnectConfig(config: MonaConnectConfig) {
        connectManager.updateConfig(config)
    }

    fun setAppForeground(inForeground: Boolean) {
        connectManager.setAppForeground(inForeground)
    }

    fun connectToMonaPeer(peer: MonaPeerDevice) {
        scope.launch {
            // Tear down active TV cast if switching from TV -> Phone
            if (isRemoteCasting) {
                isRemoteCasting = false
                castManager.disconnect()
            }

            val snapshot = _state.value
            val currentPos = snapshot.positionMs.coerceAtLeast(0L)
            val wasPlaying = snapshot.isPlaying

            if (!isAnyRemoteActive) {
                mediaController?.pause()
                stopPositionTicker()
                connectManager.setLocalPlaybackActive(false)
            }

            // Acquire LAN server before building local stream URLs when on the same Wi-Fi
            if (peer.isSameWifi) {
                castManager.httpServer.acquire("mona_connect_stream")
            }

            val initialCommand = if (snapshot.queue.isNotEmpty() && snapshot.currentIndex in snapshot.queue.indices) {
                buildLoadQueueCommand(
                    tracks = snapshot.queue,
                    startIndex = snapshot.currentIndex,
                    positionMs = currentPos,
                    shouldPlay = wasPlaying,
                    shuffleEnabled = snapshot.shuffleEnabled,
                    repeatMode = snapshot.repeatMode.code,
                    contextType = snapshot.contextType,
                    contextName = snapshot.contextName,
                    includeLanUrls = peer.isSameWifi,
                )
            } else {
                null
            }

            val result = connectManager.connectToPeer(peer, initialCommand)
            if (result.isSuccess) {
                isRemotePeerConnected = true
                _state.update {
                    it.copy(
                        isPlaying = if (initialCommand != null) wasPlaying else it.isPlaying,
                        isBuffering = initialCommand != null && wasPlaying,
                        positionMs = if (initialCommand != null) currentPos else it.positionMs,
                        audioOutput = AudioOutputInfo(AudioOutputKind.OTHER_PHONE, peer.name),
                    )
                }
                startRemotePeerPositionTicker()
                pushRemoteCastStateToService(
                    active = true,
                    isPlaying = _state.value.isPlaying,
                    isBuffering = _state.value.isBuffering,
                    positionMs = _state.value.positionMs,
                    volumePct = (connectManager.uiState.value.remoteVolume * 100f).toInt(),
                    syncIndex = snapshot.currentIndex,
                )
                onMessage("Connected to ${peer.name}")
            } else {
                if (!isAnyRemoteActive && wasPlaying) {
                    mediaController?.play()
                }
                val err = result.exceptionOrNull()?.message ?: "Could not connect to ${peer.name}"
                onMessage(err)
            }
        }
    }

    fun disconnectFromMonaPeer(resumeLocal: Boolean = true) {
        if (!isRemotePeerConnected && connectManager.uiState.value.connectedPeer == null) return
        scope.launch {
            val snapshot = _state.value
            val resumePos = snapshot.positionMs.coerceAtLeast(0L)
            val wasPlaying = snapshot.isPlaying
            val activeTrack = snapshot.currentTrack

            isRemotePeerConnected = false
            stopRemotePeerPositionTicker()
            connectManager.disconnectPeer(sendPause = true)

            pushRemoteCastStateToService(
                active = false,
                isPlaying = false,
                isBuffering = false,
                positionMs = resumePos,
                volumePct = 50,
            )

            val localOutput = detectAudioOutput()
            _state.update {
                it.copy(
                    audioOutput = localOutput,
                    isBuffering = false,
                )
            }

            withController { controller ->
                val resolvedLocalTrack = activeTrack?.let { findLocalTrackMatch(it.id, it.driveFileId) }
                if (resolvedLocalTrack != null) {
                    var targetIdx = -1
                    for (i in 0 until controller.mediaItemCount) {
                        if (controller.getMediaItemAt(i).mediaId == resolvedLocalTrack.id) {
                            targetIdx = i
                            break
                        }
                    }
                    if (targetIdx >= 0) {
                        controller.seekTo(targetIdx, resumePos)
                        if (resumeLocal && wasPlaying) controller.play()
                    } else {
                        controller.setMediaItems(listOf(resolvedLocalTrack.toMediaItem()), 0, resumePos)
                        controller.prepare()
                        if (resumeLocal && wasPlaying) controller.play()
                    }
                } else if (snapshot.currentIndex in 0 until controller.mediaItemCount) {
                    controller.seekTo(snapshot.currentIndex, resumePos)
                    if (resumeLocal && wasPlaying) controller.play()
                }
                syncStateFromPlayer()
            }
            onMessage("Returned playback to this phone")
        }
    }

    fun setPeerVolume(volume01: Float) {
        if (!isRemotePeerConnected) return
        connectManager.setRemoteVolume(volume01)
        pushRemoteCastStateToService(
            active = true,
            isPlaying = _state.value.isPlaying,
            isBuffering = _state.value.isBuffering,
            positionMs = _state.value.positionMs,
            volumePct = (volume01.coerceIn(0f, 1f) * 100f).toInt(),
        )
    }

    fun connectToCastDevice(device: CastDevice) {
        scope.launch(Dispatchers.Main.immediate) {
            try {
                if (isRemotePeerConnected) {
                    isRemotePeerConnected = false
                    stopRemotePeerPositionTicker()
                    connectManager.disconnectPeer(sendPause = true)
                }

                val snapshot = _state.value
                val currentTrack = snapshot.currentTrack
                val currentPos = snapshot.positionMs.coerceAtLeast(0L)
                val wasPlaying = snapshot.isPlaying

                // Cancel any active vinyl audio brake/spin-up ramp and pause local ExoPlayer on Main thread
                cancelVinylAudioRampAndReset(mediaController)
                if (!isAnyRemoteActive) {
                    runCatching { mediaController?.pause() }
                    stopPositionTicker()
                }

                val result = castManager.connectAndLoad(
                    device = device,
                    track = currentTrack,
                    positionMs = currentPos,
                    autoPlay = wasPlaying,
                )

                if (result.isSuccess) {
                    isRemoteCasting = true
                    _state.update {
                        it.copy(
                            isPlaying = wasPlaying && currentTrack != null,
                            isBuffering = wasPlaying && currentTrack != null,
                            positionMs = currentPos,
                            audioOutput = AudioOutputInfo(AudioOutputKind.TV_CAST, device.name),
                        )
                    }
                    pushRemoteCastStateToService(
                        active = true,
                        isPlaying = wasPlaying && currentTrack != null,
                        isBuffering = wasPlaying && currentTrack != null,
                        positionMs = currentPos,
                        volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
                        syncIndex = snapshot.currentIndex,
                    )
                    onMessage("Connected to ${device.name}")
                } else {
                    // Restore local playback cleanly if TV connection failed while playing
                    if (!isAnyRemoteActive && wasPlaying) {
                        runCatching { mediaController?.play() }
                    }
                    val err = result.exceptionOrNull()?.message ?: "Could not connect to ${device.name}"
                    onMessage(err)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                isRemoteCasting = false
                onMessage(t.message ?: "Could not connect to ${device.name}")
            }
        }
    }

    fun disconnectFromCastDevice(resumeLocal: Boolean = true) {
        if (isRemotePeerConnected) {
            disconnectFromMonaPeer(resumeLocal = resumeLocal)
            return
        }
        if (!isRemoteCasting && !castManager.castState.value.isCasting) return
        scope.launch {
            val snapshot = _state.value
            val resumePos = snapshot.positionMs.coerceAtLeast(0L)
            val resumeIdx = snapshot.currentIndex
            val wasPlaying = snapshot.isPlaying

            isRemoteCasting = false
            castManager.disconnect()
            pushRemoteCastStateToService(
                active = false,
                isPlaying = false,
                isBuffering = false,
                positionMs = resumePos,
                volumePct = 50,
                syncIndex = resumeIdx,
            )

            val localOutput = detectAudioOutput()
            _state.update {
                it.copy(
                    audioOutput = localOutput,
                    isBuffering = false,
                )
            }

            withController { controller ->
                if (resumeIdx in 0 until controller.mediaItemCount) {
                    controller.seekTo(resumeIdx, resumePos)
                    if (resumeLocal && wasPlaying) {
                        controller.play()
                    }
                }
                syncStateFromPlayer()
            }
            onMessage("Returned playback to this phone")
        }
    }

    fun setTvVolume(volume01: Float) {
        if (isRemotePeerConnected) {
            setPeerVolume(volume01)
            return
        }
        if (!isRemoteCasting) return
        castManager.setVolume(volume01)
        pushRemoteCastStateToService(
            active = true,
            isPlaying = _state.value.isPlaying,
            isBuffering = _state.value.isBuffering,
            positionMs = _state.value.positionMs,
            volumePct = (volume01.coerceIn(0f, 1f) * 100f).toInt(),
        )
    }

    fun handleHardwareVolumeKey(direction: Int): Boolean {
        val delta = if (direction >= 0) 0.06f else -0.06f
        if (isRemotePeerConnected) {
            val handled = connectManager.adjustRemoteVolumeBy(delta)
            if (handled) {
                pushRemoteCastStateToService(
                    active = true,
                    isPlaying = _state.value.isPlaying,
                    isBuffering = _state.value.isBuffering,
                    positionMs = _state.value.positionMs,
                    volumePct = (connectManager.uiState.value.remoteVolume * 100f).toInt(),
                )
            }
            return handled
        }
        if (!isRemoteCasting) return false
        val handled = castManager.adjustVolumeBy(delta)
        if (handled) {
            pushRemoteCastStateToService(
                active = true,
                isPlaying = _state.value.isPlaying,
                isBuffering = _state.value.isBuffering,
                positionMs = _state.value.positionMs,
                volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
            )
        }
        return handled
    }

    private fun buildLoadQueueCommand(
        tracks: List<TrackEntity>,
        startIndex: Int,
        positionMs: Long,
        shouldPlay: Boolean,
        shuffleEnabled: Boolean,
        repeatMode: Int,
        contextType: PlaybackContextType,
        contextName: String,
        includeLanUrls: Boolean,
    ): MonaRemoteCommand {
        val cappedTracks = tracks.take(80)
        val safeStart = startIndex.coerceIn(0, (cappedTracks.size - 1).coerceAtLeast(0))
        val payloads = cappedTracks.map { track ->
            val streamUrl = if (includeLanUrls && track.driveFileId.isNullOrBlank()) {
                castManager.httpServer.audioUrl(track)
            } else {
                null
            }
            val artUrl = if (includeLanUrls) {
                castManager.httpServer.artworkUrl(track)
            } else {
                null
            }
            MonaQueueItemPayload(
                id = track.id,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                driveFileId = track.driveFileId,
                localStreamUrl = streamUrl,
                artUrl = artUrl,
            )
        }
        return MonaRemoteCommand(
            id = UUID.randomUUID().toString(),
            type = MonaCommandType.LOAD_QUEUE,
            fromDeviceId = connectManager.uiState.value.deviceId,
            positionMs = positionMs.coerceAtLeast(0L),
            index = safeStart,
            shouldPlay = shouldPlay,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
            queueItems = payloads,
            contextType = contextType.name,
            contextName = contextName,
        )
    }

    private fun buildLocalConnectState(): MonaRemotePlaybackState {
        val current = _state.value
        val track = current.currentTrack
        val includeArt = castManager.httpServer.isRunning
        val queuePayloads = current.queue.take(60).map { item ->
            MonaQueueItemPayload(
                id = item.id,
                title = item.title,
                artist = item.artist,
                album = item.album,
                durationMs = item.durationMs,
                driveFileId = item.driveFileId,
                artUrl = if (includeArt) castManager.httpServer.artworkUrl(item) else null,
            )
        }
        return MonaRemotePlaybackState(
            deviceId = connectManager.uiState.value.deviceId,
            deviceName = connectManager.uiState.value.deviceName,
            trackId = track?.id.orEmpty(),
            title = track?.title.orEmpty(),
            artist = track?.artist.orEmpty(),
            album = track?.album.orEmpty(),
            driveFileId = track?.driveFileId,
            artUrl = if (includeArt && track != null) castManager.httpServer.artworkUrl(track) else null,
            positionMs = current.positionMs.coerceAtLeast(0L),
            durationMs = current.durationMs.coerceAtLeast(0L),
            isPlaying = current.isPlaying,
            isBuffering = current.isBuffering,
            shuffleEnabled = current.shuffleEnabled,
            repeatMode = current.repeatMode.code,
            volume = currentLocalVolume01(),
            currentIndex = current.currentIndex,
            queueItems = queuePayloads,
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    private fun handleIncomingConnectCommand(cmd: MonaRemoteCommand) {
        when (cmd.type) {
            MonaCommandType.LOAD_QUEUE -> {
                if (isRemoteCasting) {
                    isRemoteCasting = false
                    scope.launch { castManager.disconnect() }
                }
                if (isRemotePeerConnected) {
                    isRemotePeerConnected = false
                    stopRemotePeerPositionTicker()
                    connectManager.disconnectPeer(sendPause = false)
                }
                val resolvedTracks = cmd.queueItems.mapNotNull { item ->
                    val matched = findLocalTrackMatch(item.id, item.driveFileId)
                    when {
                        matched != null -> matched
                        !item.localStreamUrl.isNullOrBlank() -> TrackEntity(
                            id = item.id,
                            title = item.title,
                            artist = item.artist,
                            album = item.album,
                            durationMs = item.durationMs,
                            sourceUri = item.localStreamUrl,
                            coverPath = item.artUrl,
                            driveFileId = item.driveFileId,
                        )
                        else -> null
                    }
                }
                if (resolvedTracks.isEmpty()) {
                    onMessage("No playable tracks found for incoming Mona Connect queue")
                    return
                }
                resolvedTracks.forEach { trackRegistry[it.id] = it }
                val safeIndex = cmd.index.coerceIn(0, resolvedTracks.lastIndex)
                val ctxType = runCatching { PlaybackContextType.valueOf(cmd.contextType) }
                    .getOrDefault(PlaybackContextType.PLAY_QUEUE)
                _state.update {
                    it.copy(
                        contextType = ctxType,
                        contextName = cmd.contextName,
                    )
                }
                withController { controller ->
                    controller.shuffleModeEnabled = cmd.shuffleEnabled
                    controller.repeatMode = RepeatModeOption.fromCode(cmd.repeatMode).toMedia3()
                    onModesChanged(cmd.shuffleEnabled, cmd.repeatMode)
                    controller.setMediaItems(
                        resolvedTracks.map { it.toMediaItem() },
                        safeIndex,
                        cmd.positionMs.coerceAtLeast(0L),
                    )
                    controller.prepare()
                    if (cmd.shouldPlay) {
                        controller.play()
                    } else {
                        controller.pause()
                    }
                    lastTransitionTrackId = resolvedTracks[safeIndex].id
                    onTrackStarted(resolvedTracks[safeIndex].id)
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.PLAY -> {
                withController { controller ->
                    if (controller.playbackState == Player.STATE_ENDED && controller.mediaItemCount > 0) {
                        controller.seekTo(0, 0L)
                    }
                    controller.play()
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.PAUSE -> {
                withController { controller ->
                    controller.pause()
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.SEEK -> {
                withController { controller ->
                    controller.seekTo(cmd.positionMs.coerceAtLeast(0L))
                    _state.update { it.copy(positionMs = cmd.positionMs.coerceAtLeast(0L)) }
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.NEXT -> {
                withController { controller ->
                    if (controller.hasNextMediaItem()) {
                        controller.seekToNextMediaItem()
                        if (!controller.isPlaying) controller.play()
                    } else if (controller.mediaItemCount > 0) {
                        controller.seekTo(0, 0L)
                    }
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.PREV -> {
                withController { controller ->
                    val action = TrackSkipPolicy.decidePreviousAction(
                        positionMs = controller.currentPosition.coerceAtLeast(0L),
                        currentIndex = controller.currentMediaItemIndex,
                        queueSize = controller.mediaItemCount,
                        hasPreviousMediaItem = controller.hasPreviousMediaItem(),
                        repeatAll = controller.repeatMode == Player.REPEAT_MODE_ALL,
                        forcePrevious = false,
                        restartTrackOnPrevious = desiredRestartTrackOnPrevious,
                    )
                    when (action) {
                        TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS -> {
                            if (controller.hasPreviousMediaItem()) {
                                controller.seekToPreviousMediaItem()
                            } else if (controller.currentMediaItemIndex > 0) {
                                controller.seekTo(controller.currentMediaItemIndex - 1, 0L)
                            }
                            if (!controller.isPlaying) controller.play()
                        }
                        TrackSkipPolicy.PreviousAction.WRAP_TO_LAST -> {
                            if (controller.mediaItemCount > 0) {
                                controller.seekTo(controller.mediaItemCount - 1, 0L)
                                if (!controller.isPlaying) controller.play()
                            }
                        }
                        TrackSkipPolicy.PreviousAction.RESTART_CURRENT -> {
                            controller.seekTo(0L)
                        }
                    }
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.JUMP_TO_INDEX -> {
                withController { controller ->
                    if (cmd.index in 0 until controller.mediaItemCount) {
                        controller.seekTo(cmd.index, 0L)
                        controller.play()
                        syncStateFromPlayer()
                        connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                    }
                }
            }
            MonaCommandType.SET_SHUFFLE -> {
                withController { controller ->
                    controller.shuffleModeEnabled = cmd.shuffleEnabled
                    onModesChanged(cmd.shuffleEnabled, RepeatModeOption.fromMedia3(controller.repeatMode).code)
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.SET_REPEAT -> {
                val mode = RepeatModeOption.fromCode(cmd.repeatMode)
                withController { controller ->
                    controller.repeatMode = mode.toMedia3()
                    onModesChanged(controller.shuffleModeEnabled, mode.code)
                    syncStateFromPlayer()
                    connectManager.notifyLocalPlaybackStateChanged(immediate = true)
                }
            }
            MonaCommandType.SET_VOLUME -> {
                applyLocalVolume01(cmd.volume)
                connectManager.notifyLocalPlaybackStateChanged(immediate = true)
            }
        }
    }

    private fun handleConnectedPeerStateUpdate(remote: MonaRemotePlaybackState) {
        if (!isRemotePeerConnected) return
        val peerName = connectManager.uiState.value.connectedPeer?.name
            ?: remote.deviceName.ifBlank { _state.value.audioOutput.label }

        val mappedQueue = if (remote.queueItems.isNotEmpty()) {
            remote.queueItems.map { item ->
                findLocalTrackMatch(item.id, item.driveFileId) ?: TrackEntity(
                    id = item.id,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    durationMs = item.durationMs,
                    sourceUri = item.localStreamUrl.orEmpty(),
                    coverPath = item.artUrl,
                    driveFileId = item.driveFileId,
                )
            }
        } else {
            _state.value.queue
        }

        val currentTrack = when {
            remote.trackId.isNotBlank() || !remote.driveFileId.isNullOrBlank() -> {
                findLocalTrackMatch(remote.trackId, remote.driveFileId)
                    ?: mappedQueue.getOrNull(remote.currentIndex)
                    ?: if (remote.title.isNotBlank()) {
                        TrackEntity(
                            id = remote.trackId.ifBlank { "remote_${remote.title.hashCode()}" },
                            title = remote.title,
                            artist = remote.artist.ifBlank { "Unknown Artist" },
                            album = remote.album,
                            durationMs = remote.durationMs,
                            sourceUri = "",
                            coverPath = remote.artUrl,
                            driveFileId = remote.driveFileId,
                        )
                    } else {
                        _state.value.currentTrack
                    }
            }
            else -> _state.value.currentTrack
        }

        val resolvedDuration = remote.durationMs.takeIf { it > 0L }
            ?: currentTrack?.durationMs
            ?: _state.value.durationMs

        val elapsedSinceUpdate = if (remote.isPlaying && remote.updatedAtMs > 0L) {
            (System.currentTimeMillis() - remote.updatedAtMs).coerceIn(0L, 4_000L)
        } else {
            0L
        }
        val estimatedPos = (remote.positionMs + elapsedSinceUpdate).let { pos ->
            if (resolvedDuration > 0L) pos.coerceIn(0L, resolvedDuration) else pos.coerceAtLeast(0L)
        }

        _state.update { current ->
            current.copy(
                currentTrack = currentTrack,
                queue = mappedQueue,
                currentIndex = if (remote.currentIndex >= 0) remote.currentIndex else current.currentIndex,
                isPlaying = remote.isPlaying,
                isBuffering = remote.isBuffering,
                positionMs = estimatedPos,
                durationMs = resolvedDuration,
                shuffleEnabled = remote.shuffleEnabled,
                repeatMode = RepeatModeOption.fromCode(remote.repeatMode),
                audioOutput = AudioOutputInfo(AudioOutputKind.OTHER_PHONE, peerName),
            )
        }

        pushRemoteCastStateToService(
            active = true,
            isPlaying = remote.isPlaying,
            isBuffering = remote.isBuffering,
            positionMs = estimatedPos,
            volumePct = (remote.volume * 100f).toInt(),
            syncIndex = remote.currentIndex,
        )
    }

    private fun handleUnexpectedPeerDisconnect(reason: String) {
        if (!isRemotePeerConnected) return
        val resumePos = _state.value.positionMs.coerceAtLeast(0L)
        isRemotePeerConnected = false
        stopRemotePeerPositionTicker()
        pushRemoteCastStateToService(
            active = false,
            isPlaying = false,
            isBuffering = false,
            positionMs = resumePos,
            volumePct = 50,
        )
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                audioOutput = detectAudioOutput(),
            )
        }
        onMessage(reason)
    }

    private fun startRemotePeerPositionTicker() {
        stopRemotePeerPositionTicker()
        remotePeerTickerJob = scope.launch {
            while (isActive && isRemotePeerConnected) {
                delay(500L)
                val current = _state.value
                if (current.isPlaying && !current.isBuffering) {
                    val nextPos = (current.positionMs + 500L).let { p ->
                        if (current.durationMs > 0L) p.coerceAtMost(current.durationMs) else p
                    }
                    _state.update { it.copy(positionMs = nextPos) }
                }
            }
        }
    }

    private fun stopRemotePeerPositionTicker() {
        remotePeerTickerJob?.cancel()
        remotePeerTickerJob = null
    }

    private fun findLocalTrackMatch(trackId: String?, driveFileId: String?): TrackEntity? {
        if (!driveFileId.isNullOrBlank()) {
            trackRegistry.values.firstOrNull { it.driveFileId == driveFileId }?.let { return it }
        }
        if (!trackId.isNullOrBlank()) {
            trackRegistry[trackId]?.let { return it }
        }
        return null
    }

    private fun currentLocalVolume01(): Float {
        val am = audioManager ?: return 1f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return cur.toFloat() / max.toFloat()
    }

    private fun applyLocalVolume01(volume01: Float) {
        val am = audioManager ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (volume01.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
    }

    private fun handleRemoteStatusUpdate(status: RemotePlaybackStatus) {
        if (!isRemoteCasting) return
        val activeDeviceName = castManager.castState.value.connectedDevice?.name ?: _state.value.audioOutput.label
        val resolvedDuration = status.durationMs.takeIf { it > 0L }
            ?: _state.value.currentTrack?.durationMs
            ?: _state.value.durationMs

        _state.update { current ->
            current.copy(
                isPlaying = status.isPlaying,
                isBuffering = status.isBuffering,
                positionMs = status.positionMs.coerceAtLeast(0L),
                durationMs = resolvedDuration,
                audioOutput = AudioOutputInfo(AudioOutputKind.TV_CAST, activeDeviceName),
            )
        }

        pushRemoteCastStateToService(
            active = true,
            isPlaying = status.isPlaying,
            isBuffering = status.isBuffering,
            positionMs = status.positionMs,
            volumePct = (status.volume * 100f).toInt(),
        )

        val now = System.currentTimeMillis()
        if (now - lastCheckpointAt > 4_000L) {
            lastCheckpointAt = now
            onCheckpoint(_state.value.currentTrack?.id, status.positionMs)
        }
    }

    private fun handleRemoteTrackEnded() {
        if (!isRemoteCasting) return
        scope.launch {
            val current = _state.value
            if (current.sleepTimer.option == SleepTimerOption.END_OF_TRACK) {
                clearSleepTimer()
                castManager.pause()
                _state.update { it.copy(isPlaying = false) }
                onSleepTimerEnded()
                return@launch
            }

            if (current.repeatMode == RepeatModeOption.ONE && current.currentTrack != null) {
                loadRemoteTrackAtIndex(current.currentIndex, startPositionMs = 0L, autoPlay = true)
                return@launch
            }

            val nextIndex = resolveNextQueueIndex(current)
            if (nextIndex != null) {
                loadRemoteTrackAtIndex(nextIndex, startPositionMs = 0L, autoPlay = true)
            } else {
                _state.update { it.copy(isPlaying = false, isBuffering = false) }
                pushRemoteCastStateToService(
                    active = true,
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = current.durationMs,
                    volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
                )
            }
        }
    }

    private fun handleUnexpectedRemoteDisconnect(reason: String) {
        if (!isRemoteCasting) return
        val resumePos = _state.value.positionMs.coerceAtLeast(0L)
        val resumeIdx = _state.value.currentIndex
        isRemoteCasting = false
        pushRemoteCastStateToService(
            active = false,
            isPlaying = false,
            isBuffering = false,
            positionMs = resumePos,
            volumePct = 50,
            syncIndex = resumeIdx,
        )
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                audioOutput = detectAudioOutput(),
            )
        }
        onMessage(reason)
    }

    private fun resolveNextQueueIndex(state: PlaybackUiState): Int? {
        val size = state.queue.size
        if (size == 0) return null
        if (state.shuffleEnabled && size > 1) {
            val candidates = (0 until size).filter { it != state.currentIndex }
            return candidates[Random.nextInt(candidates.size)]
        }
        val next = state.currentIndex + 1
        return when {
            next < size -> next
            state.repeatMode == RepeatModeOption.ALL -> 0
            else -> null
        }
    }

    private fun loadRemoteTrackAtIndex(index: Int, startPositionMs: Long, autoPlay: Boolean) {
        val track = _state.value.queue.getOrNull(index) ?: return
        lastTransitionTrackId = track.id
        _state.update {
            it.copy(
                currentIndex = index,
                currentTrack = track,
                positionMs = startPositionMs,
                durationMs = track.durationMs,
                isPlaying = autoPlay,
                isBuffering = autoPlay,
            )
        }
        pushRemoteCastStateToService(
            active = true,
            isPlaying = autoPlay,
            isBuffering = autoPlay,
            positionMs = startPositionMs,
            volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
            syncIndex = index,
        )
        onTrackStarted(track.id)
        saveCheckpointNow()

        scope.launch {
            val res = castManager.loadTrack(track, startPositionMs, autoPlay)
            if (res.isFailure) {
                onMessage(res.exceptionOrNull()?.message ?: "Failed to load track on TV")
            }
        }
    }

    private fun pushRemoteCastStateToService(
        active: Boolean,
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        volumePct: Int,
        syncIndex: Int = -1,
    ) {
        val args = Bundle().apply {
            putBoolean(MonoPlaybackService.ARG_REMOTE_ACTIVE, active)
            putBoolean(MonoPlaybackService.ARG_REMOTE_PLAYING, isPlaying)
            putBoolean(MonoPlaybackService.ARG_REMOTE_BUFFERING, isBuffering)
            putLong(MonoPlaybackService.ARG_REMOTE_POSITION_MS, positionMs)
            putInt(MonoPlaybackService.ARG_REMOTE_VOLUME_PCT, volumePct.coerceIn(0, 100))
            putInt(MonoPlaybackService.ARG_REMOTE_SYNC_INDEX, syncIndex)
        }
        runOnMain {
            val controller = mediaController ?: return@runOnMain
            runCatching {
                controller.sendCustomCommand(
                    SessionCommand(MonoPlaybackService.CMD_SET_REMOTE_CAST_STATE, Bundle.EMPTY),
                    args,
                )
            }
        }
    }

    // -------------------------------------------------------------------------
    // Playback Controls (transparently route to Local ExoPlayer or Active TV)
    // -------------------------------------------------------------------------

    fun applyTransitionSettings(
        smoothFadeEnabled: Boolean,
        crossfadeSeconds: Int,
        restartTrackOnPrevious: Boolean = desiredRestartTrackOnPrevious,
    ) {
        desiredSmoothFade = smoothFadeEnabled
        desiredCrossfadeSeconds = crossfadeSeconds.coerceIn(0, 5)
        desiredRestartTrackOnPrevious = restartTrackOnPrevious
        mediaController?.let { pushTransitionConfig(it) }
    }

    private fun pushTransitionConfig(controller: MediaController) {
        val args = Bundle().apply {
            putBoolean(MonoPlaybackService.ARG_SMOOTH_FADE, desiredSmoothFade)
            putInt(MonoPlaybackService.ARG_CROSSFADE_SECONDS, desiredCrossfadeSeconds)
            putBoolean(MonoPlaybackService.ARG_RESTART_TRACK_ON_PREVIOUS, desiredRestartTrackOnPrevious)
        }
        controller.sendCustomCommand(
            SessionCommand(MonoPlaybackService.CMD_SET_AUDIO_TRANSITIONS, Bundle.EMPTY),
            args,
        )
    }

    fun updateTrackCatalog(tracks: List<TrackEntity>) {
        tracks.forEach { trackRegistry[it.id] = it }
        _state.update { current ->
            val updatedQueue = current.queue.map { old -> trackRegistry[old.id] ?: old }
            val updatedCurrent = current.currentTrack?.let { trackRegistry[it.id] ?: it }
            current.copy(currentTrack = updatedCurrent, queue = updatedQueue)
        }
    }

    fun restoreSessionIfIdle(
        tracks: List<TrackEntity>,
        lastTrackId: String?,
        lastPositionMs: Long,
        shuffleEnabled: Boolean,
        repeatCode: Int,
    ) {
        tracks.forEach { trackRegistry[it.id] = it }
        if (tracks.isEmpty()) return

        withController { controller ->
            controller.shuffleModeEnabled = shuffleEnabled
            controller.repeatMode = RepeatModeOption.fromCode(repeatCode).toMedia3()
            if (controller.mediaItemCount == 0 && lastTrackId != null) {
                val startIdx = tracks.indexOfFirst { it.id == lastTrackId }
                if (startIdx >= 0) {
                    val mediaItems = tracks.map { it.toMediaItem() }
                    controller.setMediaItems(mediaItems, startIdx, lastPositionMs.coerceAtLeast(0L))
                    controller.prepare()
                    lastTransitionTrackId = tracks[startIdx].id
                    syncStateFromPlayer()
                }
            }
        }
    }

    fun playTracks(
        tracks: List<TrackEntity>,
        startIndex: Int = 0,
        startPositionMs: Long = 0L,
        shuffle: Boolean? = null,
        contextType: PlaybackContextType = PlaybackContextType.PLAY_QUEUE,
        contextName: String = "",
    ) {
        if (tracks.isEmpty()) return
        tracks.forEach { trackRegistry[it.id] = it }
        val safeIndex = startIndex.coerceIn(0, tracks.lastIndex)

        _state.update {
            it.copy(
                contextType = contextType,
                contextName = contextName,
            )
        }

        withController { controller ->
            cancelVinylAudioRampAndReset(controller)
            if (shuffle != null) {
                controller.shuffleModeEnabled = shuffle
                onModesChanged(shuffle, RepeatModeOption.fromMedia3(controller.repeatMode).code)
            }
            val mediaItems = tracks.map { it.toMediaItem() }
            controller.setMediaItems(mediaItems, safeIndex, startPositionMs.coerceAtLeast(0L))
            controller.prepare()

            if (isRemotePeerConnected) {
                val peer = connectManager.uiState.value.connectedPeer
                val cmd = buildLoadQueueCommand(
                    tracks = tracks,
                    startIndex = safeIndex,
                    positionMs = startPositionMs.coerceAtLeast(0L),
                    shouldPlay = true,
                    shuffleEnabled = controller.shuffleModeEnabled,
                    repeatMode = RepeatModeOption.fromMedia3(controller.repeatMode).code,
                    contextType = contextType,
                    contextName = contextName,
                    includeLanUrls = peer?.isSameWifi == true,
                )
                connectManager.sendCommandToConnectedPeer(cmd)
                _state.update {
                    it.copy(
                        queue = tracks,
                        currentIndex = safeIndex,
                        currentTrack = tracks[safeIndex],
                        positionMs = startPositionMs.coerceAtLeast(0L),
                        durationMs = tracks[safeIndex].durationMs,
                        isPlaying = true,
                        isBuffering = true,
                        shuffleEnabled = controller.shuffleModeEnabled,
                        vinylMotorSpeed = 1f,
                        isVinylBraking = false,
                    )
                }
            } else if (isRemoteCasting) {
                _state.update {
                    it.copy(
                        queue = tracks,
                        currentIndex = safeIndex,
                        currentTrack = tracks[safeIndex],
                        shuffleEnabled = controller.shuffleModeEnabled,
                        vinylMotorSpeed = 1f,
                        isVinylBraking = false,
                    )
                }
                loadRemoteTrackAtIndex(safeIndex, startPositionMs.coerceAtLeast(0L), autoPlay = true)
            } else {
                playPauseGuard.clear()
                seekGraceUntilMs = 0L
                controller.play()
                lastTransitionTrackId = tracks[safeIndex].id
                onTrackStarted(tracks[safeIndex].id)
                syncStateFromPlayer()
                connectManager.notifyLocalPlaybackStateChanged(immediate = true)
            }
        }
    }

    fun setVinylMode(enabled: Boolean) {
        vinylModeEnabled = enabled
        if (!enabled) {
            cancelVinylAudioRampAndReset(mediaController)
        }
    }

    fun setJamSessionActive(active: Boolean) {
        isJamSessionActive = active
        if (active) {
            cancelVinylAudioRampAndReset(mediaController)
        }
    }

    private fun cancelVinylAudioRampAndReset(controller: MediaController?) {
        val hadActiveRamp = vinylRampJob != null || isVinylBrakingActive
        vinylRampJob?.cancel()
        vinylRampJob = null
        isVinylBrakingActive = false
        if (hadActiveRamp && controller != null) {
            runOnMain {
                runCatching {
                    controller.playbackParameters = PlaybackParameters(1.0f, 1.0f)
                    controller.volume = 1.0f
                }
            }
        }
        if (hadActiveRamp) {
            _state.update { current ->
                current.copy(
                    isVinylBraking = false,
                    vinylMotorSpeed = if (current.isPlaying) 1f else 0f,
                )
            }
        }
    }

    fun togglePlayPause() {
        if (isRemotePeerConnected) {
            val current = _state.value
            val nextPlay = !current.isPlaying
            connectManager.sendCommandToConnectedPeer(
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = if (nextPlay) MonaCommandType.PLAY else MonaCommandType.PAUSE,
                    fromDeviceId = connectManager.uiState.value.deviceId,
                )
            )
            _state.update { it.copy(isPlaying = nextPlay, isBuffering = false, vinylMotorSpeed = if (nextPlay) 1f else 0f) }
            pushRemoteCastStateToService(
                active = true,
                isPlaying = nextPlay,
                isBuffering = false,
                positionMs = current.positionMs,
                volumePct = (connectManager.uiState.value.remoteVolume * 100f).toInt(),
            )
            return
        }
        if (isRemoteCasting) {
            val current = _state.value
            if (current.isPlaying) {
                castManager.pause()
                _state.update { it.copy(isPlaying = false, isBuffering = false, vinylMotorSpeed = 0f) }
                pushRemoteCastStateToService(
                    active = true,
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = current.positionMs,
                    volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
                )
            } else {
                castManager.play()
                _state.update { it.copy(isPlaying = true, vinylMotorSpeed = 1f) }
                pushRemoteCastStateToService(
                    active = true,
                    isPlaying = true,
                    isBuffering = false,
                    positionMs = current.positionMs,
                    volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
                )
            }
            return
        }

        withController { controller ->
            // Rapid double-tap while vinyl is braking: cancel brake, reset pitch/volume, and stay playing
            if (isVinylBrakingActive) {
                cancelVinylAudioRampAndReset(controller)
                if (!controller.isPlaying) {
                    controller.play()
                }
                _state.update { it.copy(isPlaying = true, isVinylBraking = false, vinylMotorSpeed = 1f) }
                return@withController
            }

            // Rapid double-tap while vinyl is spinning up: cancel spin-up, reset cleanly, and pause
            if (vinylRampJob?.isActive == true) {
                cancelVinylAudioRampAndReset(controller)
                if (controller.isPlaying) {
                    controller.pause()
                }
                _state.update { it.copy(isPlaying = false, isVinylBraking = false, vinylMotorSpeed = 0f) }
                return@withController
            }

            val nowMs = System.currentTimeMillis()
            val effectivelyPlaying = playPauseGuard.resolveIsPlaying(controller.isPlaying, nowMs)

            if (effectivelyPlaying) {
                if (shouldUseVinylAudioPhysics) {
                    playPauseGuard.clear()
                    startVinylBrakeAndPause(controller)
                } else {
                    cancelVinylAudioRampAndReset(controller)
                    playPauseGuard.recordUserIntent(targetPlaying = false, nowMs = nowMs)
                    _state.update { it.copy(isPlaying = false, vinylMotorSpeed = 0f) }
                    controller.pause()
                }
            } else {
                if (controller.playbackState == Player.STATE_ENDED && controller.mediaItemCount > 0) {
                    controller.seekTo(0, 0L)
                }
                if (shouldUseVinylAudioPhysics) {
                    playPauseGuard.clear()
                    startVinylSpinUpAndPlay(controller)
                } else {
                    cancelVinylAudioRampAndReset(controller)
                    playPauseGuard.recordUserIntent(targetPlaying = true, nowMs = nowMs)
                    _state.update { it.copy(isPlaying = true, vinylMotorSpeed = 1f) }
                    controller.play()
                }
            }
        }
    }

    private fun startVinylBrakeAndPause(controller: MediaController) {
        vinylRampJob?.cancel()
        isVinylBrakingActive = true
        _state.update { it.copy(isPlaying = false, isVinylBraking = true, vinylMotorSpeed = 1f) }
        vinylRampJob = scope.launch {
            try {
                val startMs = System.currentTimeMillis()
                val stepMs = 16L
                while (isActive) {
                    val elapsed = System.currentTimeMillis() - startMs
                    val (speedPitch, volume) = VinylAudioCurve.brakeSample(elapsed)
                    controller.playbackParameters = PlaybackParameters(speedPitch, speedPitch)
                    controller.volume = volume
                    _state.update {
                        it.copy(
                            isPlaying = false,
                            isVinylBraking = true,
                            vinylMotorSpeed = VinylAudioCurve.normalizedPlatterSpeed(speedPitch),
                        )
                    }
                    if (elapsed >= VinylAudioCurve.BRAKE_DURATION_MS) break
                    delay(stepMs)
                }
                controller.pause()
            } finally {
                isVinylBrakingActive = false
                runCatching {
                    controller.playbackParameters = PlaybackParameters(1.0f, 1.0f)
                    controller.volume = 1.0f
                }
                _state.update {
                    it.copy(
                        isVinylBraking = false,
                        vinylMotorSpeed = if (controller.isPlaying) 1f else 0f,
                    )
                }
                vinylRampJob = null
            }
        }
    }

    private fun startVinylSpinUpAndPlay(controller: MediaController) {
        vinylRampJob?.cancel()
        isVinylBrakingActive = false
        controller.volume = 1.0f
        controller.playbackParameters = PlaybackParameters(
            VinylAudioCurve.SPIN_UP_START_SPEED,
            VinylAudioCurve.SPIN_UP_START_SPEED,
        )
        controller.play()
        _state.update {
            it.copy(
                isPlaying = true,
                isVinylBraking = false,
                vinylMotorSpeed = VinylAudioCurve.normalizedPlatterSpeed(VinylAudioCurve.SPIN_UP_START_SPEED),
            )
        }
        vinylRampJob = scope.launch {
            try {
                val startMs = System.currentTimeMillis()
                val stepMs = 16L
                while (isActive) {
                    val elapsed = System.currentTimeMillis() - startMs
                    val speedPitch = VinylAudioCurve.spinUpSample(elapsed)
                    controller.playbackParameters = PlaybackParameters(speedPitch, speedPitch)
                    _state.update {
                        it.copy(
                            isPlaying = true,
                            isVinylBraking = false,
                            vinylMotorSpeed = VinylAudioCurve.normalizedPlatterSpeed(speedPitch),
                        )
                    }
                    if (elapsed >= VinylAudioCurve.SPIN_UP_DURATION_MS) break
                    delay(stepMs)
                }
            } finally {
                runCatching {
                    controller.playbackParameters = PlaybackParameters(1.0f, 1.0f)
                    controller.volume = 1.0f
                }
                _state.update {
                    it.copy(
                        isVinylBraking = false,
                        vinylMotorSpeed = if (controller.isPlaying) 1f else 0f,
                    )
                }
                vinylRampJob = null
            }
        }
    }

    fun skipNext() {
        if (isRemotePeerConnected) {
            connectManager.sendCommandToConnectedPeer(
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = MonaCommandType.NEXT,
                    fromDeviceId = connectManager.uiState.value.deviceId,
                )
            )
            return
        }
        if (isRemoteCasting) {
            val current = _state.value
            val nextIdx = resolveNextQueueIndex(current) ?: if (current.queue.isNotEmpty()) 0 else return
            loadRemoteTrackAtIndex(nextIdx, startPositionMs = 0L, autoPlay = true)
            return
        }

        withController { controller ->
            playPauseGuard.clear()
            seekGraceUntilMs = 0L
            cancelVinylAudioRampAndReset(controller)
            if (controller.hasNextMediaItem()) {
                controller.seekToNextMediaItem()
                if (!controller.isPlaying) controller.play()
            } else if (controller.mediaItemCount > 0) {
                controller.seekTo(0, 0L)
                if (!controller.isPlaying) controller.play()
            }
            syncStateFromPlayer()
        }
    }

    fun skipPrevious(forcePrevious: Boolean = false) {
        if (isRemotePeerConnected) {
            connectManager.sendCommandToConnectedPeer(
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = MonaCommandType.PREV,
                    fromDeviceId = connectManager.uiState.value.deviceId,
                )
            )
            return
        }
        if (isRemoteCasting) {
            val current = _state.value
            val action = TrackSkipPolicy.decidePreviousAction(
                positionMs = current.positionMs,
                currentIndex = current.currentIndex,
                queueSize = current.queue.size,
                hasPreviousMediaItem = current.currentIndex > 0,
                repeatAll = current.repeatMode == RepeatModeOption.ALL,
                forcePrevious = forcePrevious,
                restartTrackOnPrevious = desiredRestartTrackOnPrevious,
            )
            when (action) {
                TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS -> {
                    val prevIdx = (current.currentIndex - 1).coerceAtLeast(0)
                    loadRemoteTrackAtIndex(prevIdx, startPositionMs = 0L, autoPlay = true)
                }
                TrackSkipPolicy.PreviousAction.WRAP_TO_LAST -> {
                    loadRemoteTrackAtIndex(current.queue.lastIndex, startPositionMs = 0L, autoPlay = true)
                }
                TrackSkipPolicy.PreviousAction.RESTART_CURRENT -> seekToMs(0L)
            }
            return
        }

        withController { controller ->
            playPauseGuard.clear()
            seekGraceUntilMs = 0L
            cancelVinylAudioRampAndReset(controller)
            val action = TrackSkipPolicy.decidePreviousAction(
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                currentIndex = controller.currentMediaItemIndex,
                queueSize = controller.mediaItemCount,
                hasPreviousMediaItem = controller.hasPreviousMediaItem(),
                repeatAll = controller.repeatMode == Player.REPEAT_MODE_ALL,
                forcePrevious = forcePrevious,
                restartTrackOnPrevious = desiredRestartTrackOnPrevious,
            )
            when (action) {
                TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS -> {
                    if (controller.hasPreviousMediaItem()) {
                        controller.seekToPreviousMediaItem()
                    } else if (controller.currentMediaItemIndex > 0) {
                        controller.seekTo(controller.currentMediaItemIndex - 1, 0L)
                    }
                    if (!controller.isPlaying) controller.play()
                }
                TrackSkipPolicy.PreviousAction.WRAP_TO_LAST -> {
                    if (controller.mediaItemCount > 0) {
                        controller.seekTo(controller.mediaItemCount - 1, 0L)
                        if (!controller.isPlaying) controller.play()
                    }
                }
                TrackSkipPolicy.PreviousAction.RESTART_CURRENT -> {
                    controller.seekTo(0L)
                }
            }
            syncStateFromPlayer()
        }
    }

    fun seekToMs(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        if (isRemotePeerConnected) {
            connectManager.sendCommandToConnectedPeer(
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = MonaCommandType.SEEK,
                    fromDeviceId = connectManager.uiState.value.deviceId,
                    positionMs = target,
                )
            )
            _state.update { it.copy(positionMs = target) }
            pushRemoteCastStateToService(
                active = true,
                isPlaying = _state.value.isPlaying,
                isBuffering = false,
                positionMs = target,
                volumePct = (connectManager.uiState.value.remoteVolume * 100f).toInt(),
            )
            saveCheckpointNow()
            return
        }
        if (isRemoteCasting) {
            castManager.seekTo(target)
            _state.update { it.copy(positionMs = target) }
            pushRemoteCastStateToService(
                active = true,
                isPlaying = _state.value.isPlaying,
                isBuffering = false,
                positionMs = target,
                volumePct = (castManager.castState.value.tvVolume * 100f).toInt(),
            )
            saveCheckpointNow()
            return
        }

        withController { controller ->
            cancelVinylAudioRampAndReset(controller)
            seekGraceTargetMs = target
            seekGraceUntilMs = System.currentTimeMillis() + 360L
            controller.seekTo(target)
            _state.update { it.copy(positionMs = target) }
            saveCheckpointNow()
            connectManager.notifyLocalPlaybackStateChanged()
        }
    }

    fun seekToFraction(fraction: Float) {
        val duration = _state.value.durationMs
        if (duration <= 0L) return
        seekToMs((duration * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun toggleShuffle() {
        if (isRemotePeerConnected) {
            val next = !_state.value.shuffleEnabled
            _state.update { it.copy(shuffleEnabled = next) }
            connectManager.sendCommandToConnectedPeer(
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = MonaCommandType.SET_SHUFFLE,
                    fromDeviceId = connectManager.uiState.value.deviceId,
                    shuffleEnabled = next,
                )
            )
            return
        }
        withController { controller ->
            val next = !controller.shuffleModeEnabled
            controller.shuffleModeEnabled = next
            onModesChanged(next, RepeatModeOption.fromMedia3(controller.repeatMode).code)
            if (isRemoteCasting) {
                _state.update { it.copy(shuffleEnabled = next) }
            } else {
                syncStateFromPlayer()
                connectManager.notifyLocalPlaybackStateChanged()
            }
        }
    }

    fun cycleRepeatMode() {
        if (isRemotePeerConnected) {
            val next = _state.value.repeatMode.next()
            _state.update { it.copy(repeatMode = next) }
            connectManager.sendCommandToConnectedPeer(
                MonaRemoteCommand(
                    id = UUID.randomUUID().toString(),
                    type = MonaCommandType.SET_REPEAT,
                    fromDeviceId = connectManager.uiState.value.deviceId,
                    repeatMode = next.code,
                )
            )
            return
        }
        withController { controller ->
            val next = RepeatModeOption.fromMedia3(controller.repeatMode).next()
            controller.repeatMode = next.toMedia3()
            onModesChanged(controller.shuffleModeEnabled, next.code)
            if (isRemoteCasting) {
                _state.update { it.copy(repeatMode = next) }
            } else {
                syncStateFromPlayer()
                connectManager.notifyLocalPlaybackStateChanged()
            }
        }
    }

    fun playNext(track: TrackEntity) {
        trackRegistry[track.id] = track
        withController { controller ->
            if (controller.mediaItemCount == 0) {
                playTracks(listOf(track), 0)
            } else {
                val baseIdx = if (isRemoteCasting) _state.value.currentIndex else controller.currentMediaItemIndex
                val insertIndex = (baseIdx + 1).coerceIn(0, controller.mediaItemCount)
                controller.addMediaItem(insertIndex, track.toMediaItem())
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun playTracksNext(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        tracks.forEach { trackRegistry[it.id] = it }
        withController { controller ->
            if (controller.mediaItemCount == 0) {
                playTracks(tracks, 0)
            } else {
                val baseIdx = if (isRemoteCasting) _state.value.currentIndex else controller.currentMediaItemIndex
                val insertIndex = (baseIdx + 1).coerceIn(0, controller.mediaItemCount)
                controller.addMediaItems(insertIndex, tracks.map { it.toMediaItem() })
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun addToQueue(track: TrackEntity) {
        trackRegistry[track.id] = track
        withController { controller ->
            if (controller.mediaItemCount == 0) {
                playTracks(listOf(track), 0)
            } else {
                controller.addMediaItem(track.toMediaItem())
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun jumpToQueueIndex(index: Int) {
        if (isRemotePeerConnected) {
            if (index in _state.value.queue.indices) {
                connectManager.sendCommandToConnectedPeer(
                    MonaRemoteCommand(
                        id = UUID.randomUUID().toString(),
                        type = MonaCommandType.JUMP_TO_INDEX,
                        fromDeviceId = connectManager.uiState.value.deviceId,
                        index = index,
                    )
                )
            }
            return
        }
        if (isRemoteCasting) {
            if (index in _state.value.queue.indices) {
                _state.update {
                    it.copy(
                        contextType = PlaybackContextType.PLAY_QUEUE,
                        contextName = "",
                    )
                }
                loadRemoteTrackAtIndex(index, startPositionMs = 0L, autoPlay = true)
            }
            return
        }

        withController { controller ->
            cancelVinylAudioRampAndReset(controller)
            if (index in 0 until controller.mediaItemCount) {
                _state.update {
                    it.copy(
                        contextType = PlaybackContextType.PLAY_QUEUE,
                        contextName = "",
                    )
                }
                controller.seekTo(index, 0L)
                controller.play()
                syncStateFromPlayer()
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        withController { controller ->
            val count = controller.mediaItemCount
            if (fromIndex in 0 until count && toIndex in 0 until count && fromIndex != toIndex) {
                controller.moveMediaItem(fromIndex, toIndex)
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun removeQueueItem(index: Int) {
        withController { controller ->
            if (index in 0 until controller.mediaItemCount) {
                controller.removeMediaItem(index)
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun removeQueueItems(indices: Set<Int>) {
        if (indices.isEmpty()) return
        withController { controller ->
            val protectedIdx = if (isRemoteCasting) _state.value.currentIndex else controller.currentMediaItemIndex
            indices.sortedDescending().forEach { idx ->
                if (idx in 0 until controller.mediaItemCount && idx != protectedIdx) {
                    controller.removeMediaItem(idx)
                }
            }
            if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
        }
    }

    fun clearUpcomingQueue() {
        withController { controller ->
            val currentIdx = if (isRemoteCasting) _state.value.currentIndex else controller.currentMediaItemIndex
            if (currentIdx >= 0 && currentIdx + 1 < controller.mediaItemCount) {
                controller.removeMediaItems(currentIdx + 1, controller.mediaItemCount)
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun clearAllAndStop() {
        clearSleepTimer()
        if (isRemotePeerConnected) {
            disconnectFromMonaPeer(resumeLocal = false)
        }
        if (isRemoteCasting) {
            disconnectFromCastDevice(resumeLocal = false)
        }
        withController { controller ->
            controller.stop()
            controller.clearMediaItems()
            syncStateFromPlayer()
        }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null

        when (option) {
            SleepTimerOption.OFF -> {
                _state.update { it.copy(sleepTimer = SleepTimerState(SleepTimerOption.OFF, 0L)) }
            }
            SleepTimerOption.END_OF_TRACK -> {
                _state.update { it.copy(sleepTimer = SleepTimerState(SleepTimerOption.END_OF_TRACK, 0L)) }
            }
            else -> {
                val durationMs = (option.minutes ?: 0) * 60_000L
                val endTime = System.currentTimeMillis() + durationMs
                _state.update { it.copy(sleepTimer = SleepTimerState(option, durationMs)) }
                sleepTimerJob = scope.launch {
                    while (isActive) {
                        val remaining = (endTime - System.currentTimeMillis()).coerceAtLeast(0L)
                        if (remaining <= 0L) {
                            _state.update { it.copy(sleepTimer = SleepTimerState(SleepTimerOption.OFF, 0L)) }
                            if (isRemotePeerConnected) {
                                connectManager.sendCommandToConnectedPeer(
                                    MonaRemoteCommand(
                                        id = UUID.randomUUID().toString(),
                                        type = MonaCommandType.PAUSE,
                                        fromDeviceId = connectManager.uiState.value.deviceId,
                                    )
                                )
                                _state.update { it.copy(isPlaying = false) }
                            } else if (isRemoteCasting) {
                                castManager.pause()
                                _state.update { it.copy(isPlaying = false) }
                            } else {
                                mediaController?.pause()
                            }
                            onSleepTimerEnded()
                            break
                        }
                        _state.update {
                            it.copy(sleepTimer = SleepTimerState(option, remaining))
                        }
                        delay(1_000L)
                    }
                }
            }
        }
    }

    fun clearSleepTimer() = setSleepTimer(SleepTimerOption.OFF)

    fun addTracksToQueue(tracks: List<TrackEntity>) {
        if (tracks.isEmpty()) return
        tracks.forEach { trackRegistry[it.id] = it }
        withController { controller ->
            if (controller.mediaItemCount == 0) {
                playTracks(tracks, 0)
            } else {
                controller.addMediaItems(tracks.map { it.toMediaItem() })
                if (isRemoteCasting) syncQueueOnlyFromPlayer() else syncStateFromPlayer()
            }
        }
    }

    fun refreshAudioOutput() {
        if (isAnyRemoteActive) return
        _state.update { it.copy(audioOutput = detectAudioOutput()) }
    }

    fun currentLocalAudioOutput(): AudioOutputInfo = detectAudioOutput()

    private fun syncQueueOnlyFromPlayer() {
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        val queueTracks = ArrayList<TrackEntity>(count)
        val queueIds = ArrayList<String>(count)
        for (i in 0 until count) {
            val item = controller.getMediaItemAt(i)
            val resolved = trackRegistry[item.mediaId] ?: item.toFallbackTrack()
            queueTracks.add(resolved)
            val uid = item.mediaMetadata.extras?.getString(EXTRA_QUEUE_ITEM_UID)
                ?: "${resolved.id}_$i"
            queueIds.add(uid)
        }
        val activeId = _state.value.currentTrack?.id
        val resolvedIdx = queueTracks.indexOfFirst { it.id == activeId }.takeIf { it >= 0 }
            ?: _state.value.currentIndex.coerceIn(-1, queueTracks.lastIndex)
        _state.update {
            it.copy(
                queue = queueTracks,
                queueItemIds = queueIds,
                currentIndex = resolvedIdx,
                currentTrack = queueTracks.getOrNull(resolvedIdx) ?: it.currentTrack,
            )
        }
    }

    private fun syncStateFromPlayer() {
        if (isAnyRemoteActive) return
        val controller = mediaController ?: return
        val count = controller.mediaItemCount
        val queueTracks = ArrayList<TrackEntity>(count)
        val queueIds = ArrayList<String>(count)
        for (i in 0 until count) {
            val item = controller.getMediaItemAt(i)
            val resolved = trackRegistry[item.mediaId] ?: item.toFallbackTrack()
            queueTracks.add(resolved)
            val uid = item.mediaMetadata.extras?.getString(EXTRA_QUEUE_ITEM_UID)
                ?: "${resolved.id}_$i"
            queueIds.add(uid)
        }
        val index = controller.currentMediaItemIndex
        var activeTrack = queueTracks.getOrNull(index)
        val controllerDuration = controller.duration.takeIf { it > 0L && it != C.TIME_UNSET }
        if (activeTrack != null && controllerDuration != null && activeTrack.durationMs <= 0L) {
            val updatedTrack = activeTrack.copy(durationMs = controllerDuration)
            trackRegistry[activeTrack.id] = updatedTrack
            activeTrack = updatedTrack
            onDurationDiscovered(activeTrack.id, controllerDuration)
        }
        val rawDuration = controllerDuration ?: activeTrack?.durationMs ?: 0L
        val rawPosition = controller.currentPosition.coerceAtLeast(0L)
        val now = System.currentTimeMillis()
        val guardedPlaying = playPauseGuard.resolveIsPlaying(controller.isPlaying, now)
        val effectivePosition = if (now < seekGraceUntilMs && kotlin.math.abs(rawPosition - seekGraceTargetMs) > 1_200L) {
            seekGraceTargetMs
        } else {
            rawPosition
        }

        _state.update {
            val effectivePlaying = if (isVinylBrakingActive) false else guardedPlaying
            val effectiveMotorSpeed = if (vinylRampJob?.isActive == true) {
                it.vinylMotorSpeed
            } else {
                if (effectivePlaying) 1f else 0f
            }
            it.copy(
                currentTrack = activeTrack,
                queue = queueTracks,
                queueItemIds = queueIds,
                currentIndex = index,
                isPlaying = effectivePlaying,
                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                positionMs = effectivePosition,
                durationMs = rawDuration,
                shuffleEnabled = controller.shuffleModeEnabled,
                repeatMode = RepeatModeOption.fromMedia3(controller.repeatMode),
                audioOutput = detectAudioOutput(),
                vinylMotorSpeed = effectiveMotorSpeed,
                isVinylBraking = isVinylBrakingActive,
            )
        }
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive && !isAnyRemoteActive) {
                val controller = mediaController
                if (controller != null) {
                    val now = System.currentTimeMillis()
                    val rawPos = controller.currentPosition.coerceAtLeast(0L)
                    val pos = if (now < seekGraceUntilMs && kotlin.math.abs(rawPos - seekGraceTargetMs) > 1_200L) {
                        seekGraceTargetMs
                    } else {
                        rawPos
                    }
                    val dur = controller.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.update { it.copy(positionMs = pos, durationMs = dur) }
                    if (now - lastCheckpointAt > 4_000L) {
                        lastCheckpointAt = now
                        onCheckpoint(_state.value.currentTrack?.id, pos)
                    }
                    if (now - lastConnectStatePublishAt > 5_000L) {
                        lastConnectStatePublishAt = now
                        connectManager.notifyLocalPlaybackStateChanged()
                    }
                }
                delay(250L)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    private fun saveCheckpointNow() {
        val current = _state.value
        onCheckpoint(current.currentTrack?.id, current.positionMs)
    }

    private fun detectAudioOutput(): AudioOutputInfo {
        val am = audioManager ?: return AudioOutputInfo()
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val btDevice = outputs.firstOrNull { device ->
            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET || device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }
        if (btDevice != null) {
            val btName = btDevice.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "Bluetooth Audio"
            return AudioOutputInfo(AudioOutputKind.BLUETOOTH, btName)
        }

        val wiredDevice = outputs.firstOrNull { device ->
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                device.type == AudioDeviceInfo.TYPE_AUX_LINE
        }
        if (wiredDevice != null) {
            return AudioOutputInfo(AudioOutputKind.WIRED, "Wired Connection")
        }

        val tvDevice = outputs.firstOrNull { device ->
            device.type == AudioDeviceInfo.TYPE_HDMI ||
                device.type == AudioDeviceInfo.TYPE_HDMI_ARC ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && device.type == AudioDeviceInfo.TYPE_HDMI_EARC)
        }
        if (tvDevice != null) {
            val tvName = tvDevice.productName?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: "External TV"
            return AudioOutputInfo(AudioOutputKind.TV_CAST, tvName)
        }

        return AudioOutputInfo(AudioOutputKind.PHONE_SPEAKER, "Phone Speaker")
    }

    private fun TrackEntity.toMediaItem(): MediaItem {
        val extras = Bundle().apply {
            putString(EXTRA_QUEUE_ITEM_UID, UUID.randomUUID().toString())
        }
        val metaBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setExtras(extras)

        coverPath?.takeIf { it.isNotBlank() }?.let { path ->
            if (path.startsWith("http://") || path.startsWith("https://")) {
                metaBuilder.setArtworkUri(Uri.parse(path))
            } else {
                val file = File(path)
                if (file.exists()) {
                    metaBuilder.setArtworkUri(Uri.fromFile(file))
                }
            }
        }

        return MediaItem.Builder()
            .setMediaId(id)
            .setUri(Uri.parse(playableUri))
            .setMediaMetadata(metaBuilder.build())
            .build()
    }

    private companion object {
        const val EXTRA_QUEUE_ITEM_UID = "mona_queue_item_uid"
    }

    private fun MediaItem.toFallbackTrack(): TrackEntity = TrackEntity(
        id = mediaId.ifBlank { localConfiguration?.uri?.toString().orEmpty() },
        title = mediaMetadata.title?.toString() ?: "Audio Track",
        artist = mediaMetadata.artist?.toString() ?: "Unknown Artist",
        album = mediaMetadata.albumTitle?.toString() ?: "Unknown Album",
        sourceUri = localConfiguration?.uri?.toString().orEmpty(),
    )

    fun playLocalDirect() {
        withController { controller ->
            cancelVinylAudioRampAndReset(controller)
            controller.play()
        }
    }

    fun pauseLocalDirect() {
        withController { controller ->
            cancelVinylAudioRampAndReset(controller)
            controller.pause()
        }
    }

    fun release() {
        cancelVinylAudioRampAndReset(mediaController)
        RemoteCastBridge.listener = null
        runCatching { audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback) }
        stopRemotePeerPositionTicker()
        connectManager.release()
        castManager.release()
        sleepTimerJob?.cancel()
        stopPositionTicker()
        saveCheckpointNow()
        mediaController?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        controllerFuture = null
        scope.cancel()
    }
}
