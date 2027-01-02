package com.example.playback

/**
 * Bidirectional guard preventing stale Media3 `isPlaying` callbacks during
 * Smooth Fade-out / Fade-in or async MediaController IPC from snapping the
 * Play/Pause UI button and artwork scale backward on rapid taps.
 */
class PlayPauseStateGuard(
    private val windowMs: Long = 500L,
) {
    @Volatile
    var pendingState: Boolean? = null
        private set

    @Volatile
    var expiresAtMs: Long = 0L
        private set

    fun recordUserIntent(targetPlaying: Boolean, nowMs: Long) {
        pendingState = targetPlaying
        expiresAtMs = nowMs + windowMs
    }

    fun clear() {
        pendingState = null
        expiresAtMs = 0L
    }

    fun resolveIsPlaying(actualPlaying: Boolean, nowMs: Long): Boolean {
        val pending = pendingState ?: return actualPlaying
        if (actualPlaying == pending) {
            clear()
            return actualPlaying
        }
        return if (nowMs < expiresAtMs) {
            pending
        } else {
            clear()
            actualPlaying
        }
    }
}
