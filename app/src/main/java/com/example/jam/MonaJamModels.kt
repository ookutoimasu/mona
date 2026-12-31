package com.example.jam

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class MonaJamRole {
    NONE,
    HOST,
    GUEST,
}

enum class MonaJamGuestMode {
    REMOTE_CONTROL,
    LISTEN_ON_DEVICE,
}

data class MonaJamParticipant(
    val deviceId: String,
    val name: String,
    val isHost: Boolean = false,
    val mode: MonaJamGuestMode = MonaJamGuestMode.LISTEN_ON_DEVICE,
    val lastSeenMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("name", name)
        put("isHost", isHost)
        put("mode", mode.name)
        put("lastSeenMs", lastSeenMs)
    }

    companion object {
        fun fromJson(fallbackKey: String, obj: JSONObject?): MonaJamParticipant? {
            if (obj == null) return null
            val id = obj.optString("deviceId", "").ifBlank { fallbackKey }
            if (id.isBlank()) return null
            val name = obj.optString("name", "").ifBlank { "Mona Listener" }
            val modeRaw = obj.optString("mode", MonaJamGuestMode.LISTEN_ON_DEVICE.name)
            val mode = if (modeRaw == MonaJamGuestMode.REMOTE_CONTROL.name) {
                MonaJamGuestMode.REMOTE_CONTROL
            } else {
                MonaJamGuestMode.LISTEN_ON_DEVICE
            }
            return MonaJamParticipant(
                deviceId = id,
                name = name,
                isHost = obj.optBoolean("isHost", false),
                mode = mode,
                lastSeenMs = obj.optLong("lastSeenMs", 0L),
            )
        }
    }
}

data class MonaJamTrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val driveFileId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        if (!driveFileId.isNullOrBlank()) put("driveFileId", driveFileId)
    }

    companion object {
        fun fromJson(obj: JSONObject?): MonaJamTrackItem? {
            if (obj == null) return null
            val id = obj.optString("id", "").trim()
            val title = obj.optString("title", "").trim()
            if (id.isBlank() && title.isBlank()) return null
            return MonaJamTrackItem(
                id = id.ifBlank { "jam_${title.hashCode()}" },
                title = title.ifBlank { "Unknown Track" },
                artist = obj.optString("artist", "").ifBlank { "Unknown Artist" },
                album = obj.optString("album", ""),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                driveFileId = obj.optString("driveFileId", "").takeIf { it.isNotBlank() },
            )
        }
    }
}

data class MonaJamPlaybackState(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val driveFileId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("trackId", trackId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        if (!driveFileId.isNullOrBlank()) put("driveFileId", driveFileId)
        put("isPlaying", isPlaying)
        put("positionMs", positionMs)
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject?): MonaJamPlaybackState {
            if (obj == null) return MonaJamPlaybackState()
            return MonaJamPlaybackState(
                trackId = obj.optString("trackId", ""),
                title = obj.optString("title", ""),
                artist = obj.optString("artist", ""),
                album = obj.optString("album", ""),
                durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                driveFileId = obj.optString("driveFileId", "").takeIf { it.isNotBlank() },
                isPlaying = obj.optBoolean("isPlaying", false),
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                updatedAtMs = obj.optLong("updatedAtMs", 0L),
            )
        }
    }
}

object MonaJamCommandType {
    const val PLAY = "PLAY"
    const val PAUSE = "PAUSE"
    const val NEXT = "NEXT"
    const val PREV = "PREV"
    const val SEEK = "SEEK"
    const val ADD_TO_QUEUE = "ADD_TO_QUEUE"
}

data class MonaJamCommand(
    val id: String,
    val type: String,
    val fromDeviceId: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val positionMs: Long = 0L,
    val track: MonaJamTrackItem? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("fromDeviceId", fromDeviceId)
        put("createdAtMs", createdAtMs)
        put("positionMs", positionMs)
        if (track != null) put("track", track.toJson())
    }

    companion object {
        fun fromJson(fallbackKey: String, obj: JSONObject?): MonaJamCommand? {
            if (obj == null) return null
            val type = obj.optString("type", "").trim()
            if (type.isBlank()) return null
            return MonaJamCommand(
                id = obj.optString("id", "").ifBlank { fallbackKey },
                type = type,
                fromDeviceId = obj.optString("fromDeviceId", ""),
                createdAtMs = obj.optLong("createdAtMs", 0L),
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                track = MonaJamTrackItem.fromJson(obj.optJSONObject("track")),
            )
        }
    }
}

data class MonaJamUiState(
    val role: MonaJamRole = MonaJamRole.NONE,
    val code: String = "",
    val hostDeviceId: String = "",
    val hostName: String = "",
    val allowGuestControl: Boolean = true,
    val guestMode: MonaJamGuestMode = MonaJamGuestMode.LISTEN_ON_DEVICE,
    val participants: List<MonaJamParticipant> = emptyList(),
    val playback: MonaJamPlaybackState = MonaJamPlaybackState(),
    val queue: List<MonaJamTrackItem> = emptyList(),
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
    val pendingJoinCode: String? = null,
) {
    val isActive: Boolean
        get() = role != MonaJamRole.NONE && code.isNotBlank()

    val listenerCount: Int
        get() = if (!isActive) 0 else participants.size.coerceAtLeast(1)

    val canControlPlayback: Boolean
        get() = role == MonaJamRole.HOST || (role == MonaJamRole.GUEST && allowGuestControl)
}

/**
 * Pure protocol constants & validation/sync helpers for Mona Jam.
 * Room keys use prefix `monajam_<6digits>` (14 chars) to satisfy RTDB rule `$roomKey.length >= 11`.
 */
object MonaJamProtocol {
    const val ROOM_KEY_PREFIX: String = "monajam_"
    const val SESSION_TTL_MS: Long = 6L * 60L * 60L * 1000L
    const val PARTICIPANT_STALE_MS: Long = 90_000L
    const val DRIFT_CORRECTION_THRESHOLD_MS: Long = 500L

    private val CODE_REGEX = Regex("^\\d{6}$")
    private val SIX_DIGIT_EXTRACT = Regex("(?:^|\\D)(\\d{6})(?:\\D|$)")

    fun isValidJamCode(code: String): Boolean = CODE_REGEX.matches(code.trim())

    fun buildJamRoomKey(code: String): String {
        val clean = code.trim()
        require(isValidJamCode(clean)) { "Jam code must be exactly 6 digits" }
        return "$ROOM_KEY_PREFIX$clean"
    }

    fun buildShareLink(code: String): String = "mona://jam?code=${code.trim()}"

    fun formatCodeForDisplay(code: String): String {
        val digits = code.filter { it.isDigit() }
        return if (digits.length == 6) "${digits.substring(0, 3)} ${digits.substring(3)}" else code
    }

    /**
     * Extracts a strict 6-digit Jam code from either raw digits (with optional spaces)
     * or a `mona://jam?code=482917` deep link.
     */
    fun parseJamCodeFromInput(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        val compactDigits = trimmed.replace(" ", "").replace("-", "")
        if (isValidJamCode(compactDigits)) return compactDigits

        val codeQueryMatch = Regex("[?&]code=(\\d{6})(?:&|$)", RegexOption.IGNORE_CASE)
            .find(trimmed)
        if (codeQueryMatch != null) return codeQueryMatch.groupValues[1]

        if (trimmed.startsWith("mona://jam", ignoreCase = true)) {
            val extracted = SIX_DIGIT_EXTRACT.find(trimmed)?.groupValues?.getOrNull(1)
            if (extracted != null && isValidJamCode(extracted)) return extracted
        }
        return null
    }

    fun isSessionExpired(updatedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (updatedAtMs <= 0L) return true
        return (nowMs - updatedAtMs) > SESSION_TTL_MS
    }

    fun computeExpectedHostPositionMs(
        basePositionMs: Long,
        isPlaying: Boolean,
        updatedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        durationMs: Long = 0L,
    ): Long {
        val elapsed = if (isPlaying && updatedAtMs > 0L) {
            (nowMs - updatedAtMs).coerceIn(0L, 15_000L)
        } else {
            0L
        }
        val raw = (basePositionMs.coerceAtLeast(0L) + elapsed)
        return if (durationMs > 0L) raw.coerceIn(0L, durationMs) else raw
    }

    fun shouldCorrectDrift(expectedHostPosMs: Long, localPosMs: Long): Boolean {
        return abs(expectedHostPosMs - localPosMs) > DRIFT_CORRECTION_THRESHOLD_MS
    }

    fun publicDriveStreamUrl(driveFileId: String): String =
        "https://drive.google.com/uc?export=download&id=${driveFileId.trim()}"

    fun parseQueueArray(arr: JSONArray?): List<MonaJamTrackItem> {
        if (arr == null) return emptyList()
        val items = mutableListOf<MonaJamTrackItem>()
        for (i in 0 until arr.length()) {
            MonaJamTrackItem.fromJson(arr.optJSONObject(i))?.let { items.add(it) }
        }
        return items
    }
}
