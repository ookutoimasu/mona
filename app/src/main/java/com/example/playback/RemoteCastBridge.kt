package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Process-local bridge connecting MediaSession notification / lock-screen controls in
 * [MonoPlaybackService] to the active TV casting session owned by [PlaybackController].
 */
object RemoteCastBridge {
    interface Listener {
        fun onRemotePlay()
        fun onRemotePause()
        fun onRemoteSeekTo(positionMs: Long)
        fun onRemoteSkipNext()
        fun onRemoteSkipPrevious()
        fun onRemoteSetVolume(volume01: Float)
        fun onRemoteAdjustVolume(delta: Float)
    }

    @Volatile
    var listener: Listener? = null
}

/**
 * Media3 [ForwardingPlayer] wrapper that delegates 1:1 to local ExoPlayer during phone playback,
 * and seamlessly shadows Play/Pause/Position/Volume/Next/Prev to the active TV Cast/DLNA session
 * while keeping the Mona Playback foreground notification & lock-screen controls alive and synced.
 */
@OptIn(UnstableApi::class)
class RemoteForwardingPlayer(
    player: Player,
) : ForwardingPlayer(player) {

    private val externalListeners = CopyOnWriteArraySet<Player.Listener>()

    @Volatile
    var isRemoteActive: Boolean = false
        private set

    @Volatile
    private var remotePlaying: Boolean = false

    @Volatile
    private var remoteBuffering: Boolean = false

    @Volatile
    private var remotePositionMs: Long = 0L

    @Volatile
    private var remoteVolumePercent: Int = 50

    fun updateRemoteState(
        active: Boolean,
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        volumePercent: Int,
        syncIndex: Int = -1,
    ) {
        val prevActive = isRemoteActive
        val prevPlaying = remotePlaying
        val prevBuffering = remoteBuffering
        val prevVol = remoteVolumePercent

        isRemoteActive = active
        remotePlaying = isPlaying
        remoteBuffering = isBuffering
        remotePositionMs = positionMs.coerceAtLeast(0L)
        remoteVolumePercent = volumePercent.coerceIn(0, 100)

        if (active) {
            if (wrappedPlayer.isPlaying || wrappedPlayer.playWhenReady) {
                wrappedPlayer.pause()
            }
            if (syncIndex in 0 until wrappedPlayer.mediaItemCount &&
                wrappedPlayer.currentMediaItemIndex != syncIndex
            ) {
                wrappedPlayer.seekTo(syncIndex, 0L)
            }
        }

        if (prevActive != active) {
            val info = deviceInfo
            externalListeners.forEach { l ->
                l.onDeviceInfoChanged(info)
                l.onPlaybackStateChanged(playbackState)
                l.onPlayWhenReadyChanged(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                l.onIsPlayingChanged(this.isPlaying)
            }
        } else if (active) {
            if (prevPlaying != isPlaying) {
                externalListeners.forEach { l ->
                    l.onPlayWhenReadyChanged(isPlaying, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                    l.onIsPlayingChanged(isPlaying)
                }
            }
            if (prevBuffering != isBuffering) {
                externalListeners.forEach { l ->
                    l.onPlaybackStateChanged(playbackState)
                }
            }
            if (prevVol != remoteVolumePercent) {
                externalListeners.forEach { l ->
                    l.onDeviceVolumeChanged(remoteVolumePercent, false)
                }
            }
        }
    }

    override fun addListener(listener: Player.Listener) {
        externalListeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        externalListeners.remove(listener)
        super.removeListener(listener)
    }

    override fun getPlayWhenReady(): Boolean =
        if (isRemoteActive) remotePlaying else super.getPlayWhenReady()

    override fun isPlaying(): Boolean =
        if (isRemoteActive) remotePlaying && !remoteBuffering else super.isPlaying()

    override fun getPlaybackState(): Int =
        if (isRemoteActive) {
            if (remoteBuffering) Player.STATE_BUFFERING else Player.STATE_READY
        } else {
            super.getPlaybackState()
        }

    override fun getCurrentPosition(): Long =
        if (isRemoteActive) remotePositionMs else super.getCurrentPosition()

    override fun getContentPosition(): Long =
        if (isRemoteActive) remotePositionMs else super.getContentPosition()

    override fun getDeviceInfo(): DeviceInfo =
        if (isRemoteActive) {
            DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
                .setMinVolume(0)
                .setMaxVolume(100)
                .build()
        } else {
            super.getDeviceInfo()
        }

    override fun getDeviceVolume(): Int =
        if (isRemoteActive) remoteVolumePercent else super.getDeviceVolume()

    override fun play() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemotePlay()
        } else {
            super.play()
        }
    }

    override fun pause() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemotePause()
        } else {
            super.pause()
        }
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (isRemoteActive) {
            if (playWhenReady) {
                RemoteCastBridge.listener?.onRemotePlay()
            } else {
                RemoteCastBridge.listener?.onRemotePause()
            }
        } else {
            super.setPlayWhenReady(playWhenReady)
        }
    }

    override fun seekTo(positionMs: Long) {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSeekTo(positionMs)
        } else {
            super.seekTo(positionMs)
        }
    }

    override fun seekToNext() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSkipNext()
        } else {
            super.seekToNext()
        }
    }

    override fun seekToNextMediaItem() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSkipNext()
        } else {
            super.seekToNextMediaItem()
        }
    }

    override fun seekToPrevious() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSkipPrevious()
        } else {
            super.seekToPrevious()
        }
    }

    override fun seekToPreviousMediaItem() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSkipPrevious()
        } else {
            super.seekToPreviousMediaItem()
        }
    }

    @Deprecated("Deprecated in Media3")
    override fun setDeviceVolume(volume: Int) {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSetVolume(volume.coerceIn(0, 100) / 100f)
        } else {
            @Suppress("DEPRECATION")
            super.setDeviceVolume(volume)
        }
    }

    override fun setDeviceVolume(volume: Int, flags: Int) {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteSetVolume(volume.coerceIn(0, 100) / 100f)
        } else {
            super.setDeviceVolume(volume, flags)
        }
    }

    @Deprecated("Deprecated in Media3")
    override fun increaseDeviceVolume() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteAdjustVolume(0.06f)
        } else {
            @Suppress("DEPRECATION")
            super.increaseDeviceVolume()
        }
    }

    override fun increaseDeviceVolume(flags: Int) {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteAdjustVolume(0.06f)
        } else {
            super.increaseDeviceVolume(flags)
        }
    }

    @Deprecated("Deprecated in Media3")
    override fun decreaseDeviceVolume() {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteAdjustVolume(-0.06f)
        } else {
            @Suppress("DEPRECATION")
            super.decreaseDeviceVolume()
        }
    }

    override fun decreaseDeviceVolume(flags: Int) {
        if (isRemoteActive) {
            RemoteCastBridge.listener?.onRemoteAdjustVolume(-0.06f)
        } else {
            super.decreaseDeviceVolume(flags)
        }
    }
}
