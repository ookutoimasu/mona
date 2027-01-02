package com.example.playback

import android.content.Context
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.data.drive.GoogleDriveAuthManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Dual-ExoPlayer audio engine implementing AIMP-style smooth fade on pause/resume/skip
 * and equal-power crossfade between adjacent tracks while sharing a single Android audio focus
 * handle so overlapping players never steal focus from each other.
 */
@OptIn(UnstableApi::class)
class CrossfadeAudioEngine(
    private val context: Context,
    private val onActivePlayerChanged: (Player) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @Volatile
    var smoothFadeEnabled: Boolean = true
        private set

    @Volatile
    var crossfadeSeconds: Int = 0
        private set

    @Volatile
    var restartTrackOnPrevious: Boolean = false
        private set

    private val media3AudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    private val driveAuthManager: GoogleDriveAuthManager = GoogleDriveAuthManager.getInstance(context)
    private val authenticatedMediaSourceFactory: DefaultMediaSourceFactory = createAuthenticatedMediaSourceFactory()

    private val playerA: ExoPlayer = createRawPlayer()
    private val playerB: ExoPlayer = createRawPlayer()

    private val wrappedA: SmoothFadePlayer = SmoothFadePlayer(playerA)
    private val wrappedB: SmoothFadePlayer = SmoothFadePlayer(playerB)

    private var activeRaw: ExoPlayer = playerA
    private var standbyRaw: ExoPlayer = playerB

    val activePlayer: Player
        get() = if (activeRaw === playerA) wrappedA else wrappedB

    private var fadeJob: Job? = null
    private var crossfadeJob: Job? = null
    private var monitorJob: Job? = null
    private var isCrossfading = false
    private var duckedByTransientFocus = false
    private var pausedByTransientFocus = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                pausedByTransientFocus = false
                duckedByTransientFocus = false
                cancelTransitions()
                activeRaw.pause()
                standbyRaw.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (activeRaw.isPlaying) {
                    pausedByTransientFocus = true
                    cancelTransitions()
                    activeRaw.pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                duckedByTransientFocus = true
                if (!isCrossfading) {
                    activeRaw.volume = 0.25f
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (duckedByTransientFocus) {
                    duckedByTransientFocus = false
                    if (!isCrossfading) activeRaw.volume = 1f
                }
                if (pausedByTransientFocus) {
                    pausedByTransientFocus = false
                    activePlayer.play()
                }
            }
        }
    }

    private val focusRequest: AudioFocusRequest? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val attrs = PlatformAudioAttributes.Builder()
            .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
            .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
    } else {
        null
    }

    init {
        startCrossfadeMonitor()
    }

    private fun createAuthenticatedMediaSourceFactory(): DefaultMediaSourceFactory {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(25_000)
        val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)
        val resolvingFactory = ResolvingDataSource.Factory(upstreamFactory) { dataSpec ->
            val host = dataSpec.uri.host.orEmpty()
            if (host.equals("www.googleapis.com", ignoreCase = true) &&
                dataSpec.uri.path.orEmpty().startsWith("/drive/v3/files/")
            ) {
                val token = driveAuthManager.getValidAccessTokenBlocking()
                if (!token.isNullOrBlank()) {
                    dataSpec.withAdditionalHeaders(mapOf("Authorization" to "Bearer $token"))
                } else {
                    dataSpec
                }
            } else {
                dataSpec
            }
        }
        return DefaultMediaSourceFactory(resolvingFactory)
    }

    private fun createRawPlayer(): ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(authenticatedMediaSourceFactory)
        .setAudioAttributes(media3AudioAttributes, /* handleAudioFocus = */ false)
        .setHandleAudioBecomingNoisy(true)
        .build()

    fun updateSettings(
        smoothFade: Boolean,
        crossfadeSec: Int,
        restartOnPrevious: Boolean = this.restartTrackOnPrevious,
    ) {
        smoothFadeEnabled = smoothFade
        crossfadeSeconds = crossfadeSec.coerceIn(0, 5)
        restartTrackOnPrevious = restartOnPrevious
        if (crossfadeSeconds == 0 && isCrossfading) {
            cancelCrossfadeAndRestoreActive()
        }
    }

    private fun requestFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
            audioManager.requestAudioFocus(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusChangeListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest)
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusChangeListener)
        }
    }

    private fun targetFullVolume(): Float = if (duckedByTransientFocus) 0.25f else 1f

    private fun cancelTransitions() {
        fadeJob?.cancel()
        fadeJob = null
        if (isCrossfading) {
            cancelCrossfadeAndRestoreActive()
        }
    }

    private fun cancelCrossfadeAndRestoreActive() {
        crossfadeJob?.cancel()
        crossfadeJob = null
        isCrossfading = false
        standbyRaw.pause()
        standbyRaw.stop()
        standbyRaw.clearMediaItems()
        standbyRaw.volume = 1f
        activeRaw.volume = targetFullVolume()
    }

    private fun startCrossfadeMonitor() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive) {
                val cfSec = crossfadeSeconds
                val current = activeRaw
                if (cfSec > 0 && !isCrossfading && current.isPlaying && current.playbackState == Player.STATE_READY) {
                    val duration = current.duration
                    val position = current.currentPosition
                    val crossfadeMs = cfSec * 1000L
                    if (duration > crossfadeMs + 1_500L && position >= 0L) {
                        val remaining = duration - position
                        val nextIdx = current.nextMediaItemIndex
                        if (remaining in 200L..crossfadeMs && nextIdx != C.INDEX_UNSET && nextIdx != current.currentMediaItemIndex) {
                            beginCrossfade(
                                outgoing = current,
                                incoming = standbyRaw,
                                nextIndex = nextIdx,
                                durationMs = remaining.coerceIn(700L, crossfadeMs),
                            )
                        }
                    }
                }
                delay(180L)
            }
        }
    }

    private fun beginCrossfade(
        outgoing: ExoPlayer,
        incoming: ExoPlayer,
        nextIndex: Int,
        durationMs: Long,
    ) {
        if (isCrossfading) return
        val count = outgoing.mediaItemCount
        if (nextIndex !in 0 until count) return

        val items = ArrayList<MediaItem>(count)
        for (i in 0 until count) {
            items.add(outgoing.getMediaItemAt(i))
        }

        isCrossfading = true
        fadeJob?.cancel()

        incoming.stop()
        incoming.clearMediaItems()
        incoming.shuffleModeEnabled = outgoing.shuffleModeEnabled
        incoming.repeatMode = outgoing.repeatMode
        incoming.setMediaItems(items, nextIndex, 0L)
        incoming.volume = 0f
        incoming.prepare()
        incoming.play()

        crossfadeJob = scope.launch {
            // Brief warm-up so incoming decoder outputs audio before ramping up
            var waited = 0L
            while (incoming.playbackState == Player.STATE_BUFFERING && waited < 350L) {
                delay(25L)
                waited += 25L
            }

            val stepMs = 24L
            val steps = (durationMs / stepMs).toInt().coerceAtLeast(10)
            for (step in 1..steps) {
                val t = step.toFloat() / steps.toFloat()
                val fullVol = targetFullVolume()
                // Equal-power crossfade curve prevents perceived volume dip in the middle
                outgoing.volume = (cos(t * PI * 0.5).toFloat() * fullVol).coerceIn(0f, 1f)
                incoming.volume = (sin(t * PI * 0.5).toFloat() * fullVol).coerceIn(0f, 1f)
                delay(stepMs)
            }

            outgoing.pause()
            outgoing.stop()
            outgoing.clearMediaItems()
            outgoing.volume = 1f
            incoming.volume = targetFullVolume()

            // Swap active and standby roles and seamlessly re-bind MediaSession
            val previousActive = activeRaw
            activeRaw = incoming
            standbyRaw = previousActive
            isCrossfading = false
            onActivePlayerChanged(activePlayer)
        }
    }

    private inner class SmoothFadePlayer(private val delegate: ExoPlayer) : ForwardingPlayer(delegate) {

        override fun play() {
            if (delegate !== activeRaw) {
                super.play()
                return
            }
            if (!requestFocus()) return
            cancelTransitions()
            if (!smoothFadeEnabled) {
                delegate.volume = targetFullVolume()
                super.play()
                return
            }
            val startVol = if (delegate.isPlaying) delegate.volume else 0f
            delegate.volume = startVol
            super.play()
            fadeJob = scope.launch {
                rampVolume(delegate, startVol, targetFullVolume(), 220L)
            }
        }

        override fun pause() {
            if (delegate !== activeRaw) {
                super.pause()
                return
            }
            cancelTransitions()
            if (!smoothFadeEnabled || !delegate.isPlaying) {
                super.pause()
                delegate.volume = targetFullVolume()
                return
            }
            val startVol = delegate.volume
            if (startVol <= 0.02f) {
                super.pause()
                delegate.volume = targetFullVolume()
                return
            }
            fadeJob = scope.launch {
                rampVolume(delegate, startVol, 0f, 150L)
                delegate.pause()
                delegate.volume = targetFullVolume()
            }
        }

        override fun seekToNext() {
            smoothSkip { super.seekToNext() }
        }

        override fun seekToNextMediaItem() {
            smoothSkip { super.seekToNextMediaItem() }
        }

        override fun seekToPrevious() {
            val action = TrackSkipPolicy.decidePreviousAction(
                positionMs = delegate.currentPosition.coerceAtLeast(0L),
                currentIndex = delegate.currentMediaItemIndex,
                queueSize = delegate.mediaItemCount,
                hasPreviousMediaItem = delegate.hasPreviousMediaItem(),
                repeatAll = delegate.repeatMode == Player.REPEAT_MODE_ALL,
                forcePrevious = false,
                restartTrackOnPrevious = restartTrackOnPrevious,
            )
            when (action) {
                TrackSkipPolicy.PreviousAction.GO_TO_PREVIOUS -> {
                    smoothSkip {
                        if (delegate.hasPreviousMediaItem()) {
                            super.seekToPreviousMediaItem()
                        } else if (delegate.currentMediaItemIndex > 0) {
                            super.seekTo(delegate.currentMediaItemIndex - 1, 0L)
                        }
                    }
                }
                TrackSkipPolicy.PreviousAction.WRAP_TO_LAST -> {
                    if (delegate.mediaItemCount > 0) {
                        smoothSkip { super.seekTo(delegate.mediaItemCount - 1, 0L) }
                    }
                }
                TrackSkipPolicy.PreviousAction.RESTART_CURRENT -> {
                    super.seekTo(0L)
                }
            }
        }

        override fun seekToPreviousMediaItem() {
            smoothSkip { super.seekToPreviousMediaItem() }
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (delegate === activeRaw && mediaItemIndex != delegate.currentMediaItemIndex && delegate.isPlaying && smoothFadeEnabled) {
                smoothSkip { super.seekTo(mediaItemIndex, positionMs) }
            } else {
                if (isCrossfading && delegate === activeRaw) {
                    cancelCrossfadeAndRestoreActive()
                }
                super.seekTo(mediaItemIndex, positionMs)
            }
        }

        override fun setMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long) {
            if (delegate === activeRaw) {
                cancelTransitions()
                delegate.volume = targetFullVolume()
            }
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
        }

        private fun smoothSkip(performSeek: () -> Unit) {
            if (delegate !== activeRaw) {
                performSeek()
                return
            }
            cancelTransitions()
            if (!smoothFadeEnabled || !delegate.isPlaying) {
                delegate.volume = targetFullVolume()
                performSeek()
                return
            }
            // Execute track seek synchronously so Media3 MediaController and UI state advance
            // immediately and rapid consecutive skips never cancel or drop track changes.
            delegate.volume = 0.02f
            performSeek()
            fadeJob = scope.launch {
                rampVolume(delegate, 0.02f, targetFullVolume(), 180L)
            }
        }
    }

    private suspend fun rampVolume(player: ExoPlayer, from: Float, to: Float, durationMs: Long) {
        val stepMs = 16L
        val steps = (durationMs / stepMs).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val fraction = i.toFloat() / steps.toFloat()
            player.volume = (from + (to - from) * fraction).coerceIn(0f, 1f)
            delay(stepMs)
        }
        player.volume = to.coerceIn(0f, 1f)
    }

    fun release() {
        monitorJob?.cancel()
        cancelTransitions()
        abandonFocus()
        playerA.release()
        playerB.release()
        scope.cancel()
    }
}
