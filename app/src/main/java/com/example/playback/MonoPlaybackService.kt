package com.example.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.example.MainActivity
import com.example.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Foreground Media3 playback service supporting background MP3/FLAC/M4A/OGG/WAV playback,
 * AIMP-style smooth fade & dual-ExoPlayer crossfade, lock-screen artwork, BT/headset controls,
 * and remote TV Cast/DLNA MediaSession forwarding.
 */
@OptIn(UnstableApi::class)
class MonoPlaybackService : MediaSessionService() {

    private var audioEngine: CrossfadeAudioEngine? = null
    private var forwardingPlayer: RemoteForwardingPlayer? = null
    private var mediaSession: MediaSession? = null

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_SET_AUDIO_TRANSITIONS, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_REMOTE_CAST_STATE, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            return when (customCommand.customAction) {
                CMD_SET_AUDIO_TRANSITIONS -> {
                    val smoothFade = args.getBoolean(ARG_SMOOTH_FADE, true)
                    val crossfadeSec = args.getInt(ARG_CROSSFADE_SECONDS, 0)
                    val restartOnPrev = args.getBoolean(ARG_RESTART_TRACK_ON_PREVIOUS, false)
                    audioEngine?.updateSettings(smoothFade, crossfadeSec, restartOnPrev)
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_SET_REMOTE_CAST_STATE -> {
                    val active = args.getBoolean(ARG_REMOTE_ACTIVE, false)
                    val isPlaying = args.getBoolean(ARG_REMOTE_PLAYING, false)
                    val isBuffering = args.getBoolean(ARG_REMOTE_BUFFERING, false)
                    val positionMs = args.getLong(ARG_REMOTE_POSITION_MS, 0L)
                    val volumePct = args.getInt(ARG_REMOTE_VOLUME_PCT, 50)
                    val syncIndex = args.getInt(ARG_REMOTE_SYNC_INDEX, -1)
                    forwardingPlayer?.updateRemoteState(
                        active = active,
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        positionMs = positionMs,
                        volumePercent = volumePct,
                        syncIndex = syncIndex,
                    )
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                else -> super.onCustomCommand(session, controller, customCommand, args)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this)
                .setChannelId(NOTIFICATION_CHANNEL_ID)
                .setChannelName(R.string.notification_channel_name)
                .build(),
        )

        val engine = CrossfadeAudioEngine(
            context = this,
            onActivePlayerChanged = { newPlayer ->
                val wrapper = RemoteForwardingPlayer(newPlayer)
                forwardingPlayer = wrapper
                mediaSession?.player = wrapper
            },
        )
        audioEngine = engine
        val wrapper = RemoteForwardingPlayer(engine.activePlayer)
        forwardingPlayer = wrapper

        val sessionActivityIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        mediaSession = MediaSession.Builder(this, wrapper)
            .setSessionActivity(pendingIntent)
            .setCallback(sessionCallback)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val remoteActive = forwardingPlayer?.isRemoteActive == true
        if (!remoteActive &&
            (player == null || !player.playWhenReady || player.mediaItemCount == 0 || player.playbackState == Player.STATE_ENDED)
        ) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        forwardingPlayer = null
        audioEngine?.release()
        audioEngine = null
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "mona_playback_channel"
        const val CMD_SET_AUDIO_TRANSITIONS = "com.example.mono.SET_AUDIO_TRANSITIONS"
        const val ARG_SMOOTH_FADE = "smooth_fade"
        const val ARG_CROSSFADE_SECONDS = "crossfade_seconds"
        const val ARG_RESTART_TRACK_ON_PREVIOUS = "restart_track_on_previous"

        const val CMD_SET_REMOTE_CAST_STATE = "com.example.mono.SET_REMOTE_CAST_STATE"
        const val ARG_REMOTE_ACTIVE = "remote_active"
        const val ARG_REMOTE_PLAYING = "remote_playing"
        const val ARG_REMOTE_BUFFERING = "remote_buffering"
        const val ARG_REMOTE_POSITION_MS = "remote_position_ms"
        const val ARG_REMOTE_VOLUME_PCT = "remote_volume_pct"
        const val ARG_REMOTE_SYNC_INDEX = "remote_sync_index"
    }
}
