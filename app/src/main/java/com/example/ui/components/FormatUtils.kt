package com.example.ui.components

import com.example.data.db.TrackEntity
import java.util.Locale

data class LrcLine(
    val timeMs: Long,
    val text: String,
)

fun formatTimecode(ms: Long): String {
    val safeSeconds = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val hours = safeSeconds / 3600
    val minutes = (safeSeconds % 3600) / 60
    val seconds = safeSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatTotalDurationLabel(totalMs: Long): String {
    val totalMinutes = (totalMs / 60_000L).toInt()
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return when {
        hours > 0 && mins > 0 -> "$hours hr $mins min"
        hours > 0 -> "$hours hr"
        totalMinutes > 0 -> "$totalMinutes min"
        totalMs > 0 -> "< 1 min"
        else -> "0 min"
    }
}

fun formatTrackFormatSummary(track: TrackEntity): String {
    val parts = mutableListOf<String>()
    parts.add(track.format)
    if (track.bitrateKbps > 0) {
        parts.add("${track.bitrateKbps} kbps")
    }
    return parts.joinToString(" · ")
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}

fun formatSongCount(count: Int): String = if (count == 1) "1 song" else "$count songs"

fun formatSleepRemaining(ms: Long): String {
    val totalSec = ((ms + 999L) / 1000L).toInt().coerceAtLeast(0)
    val mins = totalSec / 60
    val secs = totalSec % 60
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

private val LRC_TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
private val LRC_OFFSET_REGEX = Regex("""^\[offset:\s*([+-]?\d+)\s*]$""", RegexOption.IGNORE_CASE)
private val LRC_META_TAG_REGEX = Regex("""^\[(ar|ti|al|by|length|re|ve|au|offset):.*]$""", RegexOption.IGNORE_CASE)

fun isSyncedLrc(raw: String?): Boolean {
    if (raw.isNullOrBlank()) return false
    return LRC_TIMESTAMP_REGEX.containsMatchIn(raw)
}

fun parseLrcLines(raw: String?): List<LrcLine> {
    if (raw.isNullOrBlank()) return emptyList()
    var globalOffsetMs = 0L
    val lines = raw.lineSequence().toList()

    for (line in lines) {
        val offsetMatch = LRC_OFFSET_REGEX.matchEntire(line.trim())
        if (offsetMatch != null) {
            globalOffsetMs = offsetMatch.groupValues[1].toLongOrNull() ?: 0L
            break
        }
    }

    val parsed = mutableListOf<LrcLine>()
    for (rawLine in lines) {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) continue
        if (LRC_META_TAG_REGEX.matches(trimmed)) continue

        val timestampMatches = LRC_TIMESTAMP_REGEX.findAll(trimmed).toList()
        if (timestampMatches.isEmpty()) continue

        val cleanText = LRC_TIMESTAMP_REGEX.replace(trimmed, "").trim()
        if (cleanText.isEmpty()) continue

        for (match in timestampMatches) {
            val min = match.groupValues[1].toLongOrNull() ?: 0L
            val sec = match.groupValues[2].toLongOrNull() ?: 0L
            val fracStr = match.groupValues[3]
            val millis = when (fracStr.length) {
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                3 -> fracStr.toLongOrNull() ?: 0L
                else -> 0L
            }
            val rawMs = min * 60_000L + sec * 1000L + millis
            // Per LRC standard, positive offset shifts timestamps earlier
            val adjustedMs = (rawMs - globalOffsetMs).coerceAtLeast(0L)
            parsed.add(LrcLine(timeMs = adjustedMs, text = cleanText))
        }
    }
    return parsed.sortedBy { it.timeMs }
}
