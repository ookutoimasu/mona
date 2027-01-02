package com.example.ui.components

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.data.db.TrackEntity
import com.example.data.drive.GoogleDriveShareManager
import com.example.playback.AudioOutputKind
import java.io.File
import java.util.Locale

/**
 * Outlined Connect / Devices silhouette (screen left + vertical speaker tower with two circles right).
 * Used for default Phone Speaker (icon-only, no label) and Wired Connection / PC.
 */
val MonaDevicesConnectIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaDevicesConnect",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        // Left screen outline (open on right side next to speaker tower)
        path(
            stroke = stroke,
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(9.4f, 15.8f)
            horizontalLineTo(4.2f)
            curveTo(3.26f, 15.8f, 2.5f, 15.04f, 2.5f, 14.1f)
            verticalLineTo(6.4f)
            curveTo(2.5f, 5.46f, 3.26f, 4.7f, 4.2f, 4.7f)
            horizontalLineTo(9.4f)
        }
        // Horizontal screen stand underneath left screen
        path(
            stroke = stroke,
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(4.6f, 19.0f)
            horizontalLineTo(9.2f)
        }
        // Right vertical speaker tower rounded rect
        path(
            stroke = stroke,
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(13.6f, 4.5f)
            horizontalLineTo(19.6f)
            curveTo(20.65f, 4.5f, 21.5f, 5.35f, 21.5f, 6.4f)
            verticalLineTo(17.6f)
            curveTo(21.5f, 18.65f, 20.65f, 19.5f, 19.6f, 19.5f)
            horizontalLineTo(13.6f)
            curveTo(12.55f, 19.5f, 11.7f, 18.65f, 11.7f, 17.6f)
            verticalLineTo(6.4f)
            curveTo(11.7f, 5.35f, 12.55f, 4.5f, 13.6f, 4.5f)
            close()
        }
        // Top tweeter dot inside speaker tower
        path(fill = stroke) {
            moveTo(16.6f, 7.65f)
            arcTo(1.1f, 1.1f, 0f, true, true, 16.59f, 7.65f)
            close()
        }
        // Bottom woofer circle outline inside speaker tower
        path(
            stroke = stroke,
            strokeLineWidth = 1.65f,
        ) {
            moveTo(16.6f, 12.3f)
            arcTo(2.3f, 2.3f, 0f, true, true, 16.59f, 12.3f)
            close()
        }
    }.build()
}

/**
 * Outlined Bluetooth Headphones silhouette (arched headband + two rounded earcups).
 */
val MonaHeadphonesIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaHeadphones",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        // Top headband arch
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(3.6f, 14.5f)
            verticalLineTo(12.0f)
            curveTo(3.6f, 7.36f, 7.36f, 3.6f, 12.0f, 3.6f)
            curveTo(16.64f, 3.6f, 20.4f, 7.36f, 20.4f, 12.0f)
            verticalLineTo(14.5f)
        }
        // Left rounded earcup
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(5.6f, 12.8f)
            horizontalLineTo(6.4f)
            curveTo(7.45f, 12.8f, 8.3f, 13.65f, 8.3f, 14.7f)
            verticalLineTo(17.7f)
            curveTo(8.3f, 18.75f, 7.45f, 19.6f, 6.4f, 19.6f)
            horizontalLineTo(5.6f)
            curveTo(4.5f, 19.6f, 3.6f, 18.7f, 3.6f, 17.6f)
            verticalLineTo(14.8f)
            curveTo(3.6f, 13.7f, 4.5f, 12.8f, 5.6f, 12.8f)
            close()
        }
        // Right rounded earcup
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(17.6f, 12.8f)
            horizontalLineTo(18.4f)
            curveTo(19.5f, 12.8f, 20.4f, 13.7f, 20.4f, 14.8f)
            verticalLineTo(17.6f)
            curveTo(20.4f, 18.7f, 19.5f, 19.6f, 18.4f, 19.6f)
            horizontalLineTo(17.6f)
            curveTo(16.55f, 19.6f, 15.7f, 18.75f, 15.7f, 17.7f)
            verticalLineTo(14.7f)
            curveTo(15.7f, 13.65f, 16.55f, 12.8f, 17.6f, 12.8f)
            close()
        }
    }.build()
}

/**
 * Outlined Widescreen TV silhouette (wide rounded rectangle + slim horizontal stand below).
 */
val MonaTvIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaTv",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        // Widescreen bezel
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4.5f, 4.8f)
            horizontalLineTo(19.5f)
            curveTo(20.6f, 4.8f, 21.5f, 5.7f, 21.5f, 6.8f)
            verticalLineTo(14.6f)
            curveTo(21.5f, 15.7f, 20.6f, 16.6f, 19.5f, 16.6f)
            horizontalLineTo(4.5f)
            curveTo(3.4f, 16.6f, 2.5f, 15.7f, 2.5f, 14.6f)
            verticalLineTo(6.8f)
            curveTo(2.5f, 5.7f, 3.4f, 4.8f, 4.5f, 4.8f)
            close()
        }
        // Clean horizontal TV stand line
        path(
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(8.2f, 19.8f)
            horizontalLineTo(15.8f)
        }
    }.build()
}

/**
 * Outlined Wi-Fi Speaker silhouette for Cast/DLNA speakers in DevicesSheet.
 */
val MonaSpeakerIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaSpeaker",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        path(
            stroke = stroke,
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(7.5f, 3.0f)
            horizontalLineTo(16.5f)
            curveTo(17.6f, 3.0f, 18.5f, 3.9f, 18.5f, 5.0f)
            verticalLineTo(19.0f)
            curveTo(18.5f, 20.1f, 17.6f, 21.0f, 16.5f, 21.0f)
            horizontalLineTo(7.5f)
            curveTo(6.4f, 21.0f, 5.5f, 20.1f, 5.5f, 19.0f)
            verticalLineTo(5.0f)
            curveTo(5.5f, 3.9f, 6.4f, 3.0f, 7.5f, 3.0f)
            close()
        }
        path(fill = stroke) {
            moveTo(12.0f, 6.5f)
            arcTo(1.2f, 1.2f, 0f, true, true, 11.99f, 6.5f)
            close()
        }
        path(
            stroke = stroke,
            strokeLineWidth = 1.75f,
        ) {
            moveTo(12.0f, 11.8f)
            arcTo(3.1f, 3.1f, 0f, true, true, 11.99f, 11.8f)
            close()
        }
    }.build()
}

/**
 * Outlined Smartphone silhouette (vertical rounded rectangle + subtle bottom dot).
 */
val MonaSmartphoneIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaSmartphone",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        path(
            stroke = stroke,
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(8.5f, 2.8f)
            horizontalLineTo(15.5f)
            curveTo(16.6f, 2.8f, 17.5f, 3.7f, 17.5f, 4.8f)
            verticalLineTo(19.2f)
            curveTo(17.5f, 20.3f, 16.6f, 21.2f, 15.5f, 21.2f)
            horizontalLineTo(8.5f)
            curveTo(7.4f, 21.2f, 6.5f, 20.3f, 6.5f, 19.2f)
            verticalLineTo(4.8f)
            curveTo(6.5f, 3.7f, 7.4f, 2.8f, 8.5f, 2.8f)
            close()
        }
        path(fill = stroke) {
            moveTo(12.0f, 17.2f)
            arcTo(0.95f, 0.95f, 0f, true, true, 11.99f, 17.2f)
            close()
        }
    }.build()
}

/**
 * Small crisp Bluetooth rune badge for Mini-Player second line ("ᛒ earphones").
 */
val MonaBluetoothBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaBluetoothBadge",
        defaultWidth = 16.dp,
        defaultHeight = 16.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        path(
            stroke = stroke,
            strokeLineWidth = 2.1f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(6.5f, 7.2f)
            lineTo(17.2f, 16.6f)
            lineTo(11.8f, 21.2f)
            verticalLineTo(2.8f)
            lineTo(17.2f, 7.4f)
            lineTo(6.5f, 16.8f)
        }
    }.build()
}

/**
 * Small crisp Cast screen+waves badge for Mini-Player second line ("[cast] 65\" Crystal UHD").
 */
val MonaCastBadgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MonaCastBadge",
        defaultWidth = 16.dp,
        defaultHeight = 16.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        val stroke = SolidColor(Color.Black)
        // Outer TV frame open at bottom-left for cast arcs
        path(
            stroke = stroke,
            strokeLineWidth = 2.0f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(2.5f, 8.2f)
            verticalLineTo(6.2f)
            curveTo(2.5f, 5.0f, 3.5f, 4.0f, 4.7f, 4.0f)
            horizontalLineTo(19.3f)
            curveTo(20.5f, 4.0f, 21.5f, 5.0f, 21.5f, 6.2f)
            verticalLineTo(17.8f)
            curveTo(21.5f, 19.0f, 20.5f, 20.0f, 19.3f, 20.0f)
            horizontalLineTo(13.8f)
        }
        // Cast wave arcs in bottom-left
        path(
            stroke = stroke,
            strokeLineWidth = 2.0f,
            strokeLineCap = StrokeCap.Round,
        ) {
            moveTo(2.5f, 12.2f)
            curveTo(6.8f, 12.2f, 10.3f, 15.7f, 10.3f, 20.0f)
            moveTo(2.5f, 16.0f)
            curveTo(4.7f, 16.0f, 6.5f, 17.8f, 6.5f, 20.0f)
        }
        path(fill = stroke) {
            moveTo(3.5f, 19.0f)
            arcTo(1.2f, 1.2f, 0f, true, true, 3.49f, 19.0f)
            close()
        }
    }.build()
}

/**
 * Primary output device icon matching exact Spotify-style shapes rendered strictly in monochrome.
 */
fun AudioOutputKind.toIcon(): ImageVector = when (this) {
    AudioOutputKind.PHONE_SPEAKER -> MonaDevicesConnectIcon
    AudioOutputKind.WIRED -> MonaDevicesConnectIcon
    AudioOutputKind.BLUETOOTH -> MonaHeadphonesIcon
    AudioOutputKind.TV_CAST -> MonaTvIcon
    AudioOutputKind.OTHER_PHONE -> MonaSmartphoneIcon
}

/**
 * Compact inline badge icon placed next to the device name on line 2 of the Mini-Player.
 */
fun AudioOutputKind.toInlineBadgeIcon(): ImageVector = when (this) {
    AudioOutputKind.BLUETOOTH -> MonaBluetoothBadgeIcon
    AudioOutputKind.TV_CAST -> MonaCastBadgeIcon
    AudioOutputKind.WIRED -> MonaDevicesConnectIcon
    AudioOutputKind.OTHER_PHONE -> MonaSmartphoneIcon
    AudioOutputKind.PHONE_SPEAKER -> MonaDevicesConnectIcon
}

fun shareTrackIntent(context: Context, track: TrackEntity) {
    val shareText = buildString {
        append(track.title)
        if (track.artist.isNotBlank()) {
            append(" — ")
            append(track.artist)
        }
        if (track.album.isNotBlank() && !track.album.equals("Unknown Album", ignoreCase = true)) {
            append(" (")
            append(track.album)
            append(")")
        }
    }
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, track.title)
        putExtra(Intent.EXTRA_TEXT, shareText)
    }
    val chooser = Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(chooser) }
}

/**
 * Shares an actual local or cached audio file via [FileProvider] (`ACTION_SEND`).
 * Copies `content://` SAF URIs into `cacheDir/share_tmp/` so recipient apps can always read the file.
 * Returns true if the system share sheet was launched, false if no readable audio file exists.
 */
fun shareLocalTrackFileIntent(context: Context, track: TrackEntity): Boolean {
    val authority = "${context.packageName}.fileprovider"
    val mimeType = audioMimeTypeForTrack(track)
    val shareFile: File? = resolveShareableAudioFile(context, track)
    if (shareFile == null || !shareFile.exists() || shareFile.length() <= 0L) {
        return false
    }

    val contentUri = runCatching {
        FileProvider.getUriForFile(context, authority, shareFile)
    }.getOrNull() ?: return false

    val subject = buildString {
        if (track.artist.isNotBlank() && !track.artist.equals("Unknown Artist", ignoreCase = true)) {
            append(track.artist)
            append(" — ")
        }
        append(track.title.ifBlank { track.fileName })
    }

    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, contentUri)
        putExtra(Intent.EXTRA_SUBJECT, subject)
        clipData = ClipData.newRawUri(subject, contentUri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(sendIntent, "Share audio file")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return runCatching {
        context.startActivity(chooser)
        true
    }.getOrDefault(false)
}

private fun resolveShareableAudioFile(context: Context, track: TrackEntity): File? {
    // 1. Prefer offline downloaded / cached file if present
    val cached = track.localCachePath?.takeIf { it.isNotBlank() }?.let(::File)
    if (cached != null && cached.exists() && cached.isFile && cached.length() > 0L) {
        return copyIntoShareTempIfNeeded(context, cached, track)
    }

    // 2. Direct file:// or filesystem path
    val uriStr = track.sourceUri.trim()
    if (uriStr.startsWith("file://", ignoreCase = true)) {
        val rawPath = runCatching { Uri.parse(uriStr).path }.getOrNull()
        val f = rawPath?.let(::File)
        if (f != null && f.exists() && f.isFile && f.length() > 0L) {
            return copyIntoShareTempIfNeeded(context, f, track)
        }
    } else if (uriStr.startsWith("/")) {
        val f = File(uriStr)
        if (f.exists() && f.isFile && f.length() > 0L) {
            return copyIntoShareTempIfNeeded(context, f, track)
        }
    }

    // 3. Local content:// SAF URI -> stage into cacheDir/share_tmp/
    if (uriStr.startsWith("content://", ignoreCase = true)) {
        val parsedUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return null
        val shareDir = File(context.cacheDir, "share_tmp").apply { mkdirs() }
        pruneStaleShareFiles(shareDir)
        val safeName = buildFriendlyShareFileName(track)
        val outFile = File(shareDir, safeName)
        return runCatching {
            context.contentResolver.openInputStream(parsedUri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            outFile.takeIf { it.exists() && it.length() > 0L }
        }.getOrNull()
    }

    return null
}

private fun copyIntoShareTempIfNeeded(context: Context, sourceFile: File, track: TrackEntity): File {
    val shareDir = File(context.cacheDir, "share_tmp").apply { mkdirs() }
    pruneStaleShareFiles(shareDir)
    val safeName = buildFriendlyShareFileName(track)
    val dest = File(shareDir, safeName)
    return runCatching {
        if (sourceFile.canonicalPath != dest.canonicalPath) {
            sourceFile.copyTo(dest, overwrite = true)
        }
        dest
    }.getOrDefault(sourceFile)
}

private fun buildFriendlyShareFileName(track: TrackEntity): String {
    val ext = track.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        .takeIf { it.isNotBlank() && it.length <= 5 }
        ?: when (track.format.uppercase(Locale.ROOT)) {
            "FLAC" -> "flac"
            "M4A" -> "m4a"
            "AAC" -> "aac"
            "OPUS" -> "opus"
            "OGG" -> "ogg"
            "WAV" -> "wav"
            "WEBM" -> "webm"
            "MKA" -> "mka"
            else -> "mp3"
        }
    val base = buildString {
        if (track.artist.isNotBlank() && !track.artist.equals("Unknown Artist", ignoreCase = true)) {
            append(track.artist.trim())
            append(" - ")
        }
        append(track.title.ifBlank { track.fileName.substringBeforeLast('.') }.trim())
    }
    return GoogleDriveShareManager.sanitizeFileName("$base.$ext")
}

private fun pruneStaleShareFiles(dir: File) {
    val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
    dir.listFiles()?.forEach { f ->
        if (f.isFile && f.lastModified() < cutoff) {
            runCatching { f.delete() }
        }
    }
}

private fun audioMimeTypeForTrack(track: TrackEntity): String = when (track.format.uppercase(Locale.ROOT)) {
    "FLAC" -> "audio/flac"
    "M4A" -> "audio/mp4"
    "AAC" -> "audio/aac"
    "OPUS" -> "audio/opus"
    "OGG" -> "audio/ogg"
    "WAV" -> "audio/wav"
    "WEBM" -> "audio/webm"
    "MKA" -> "audio/x-matroska"
    "MP3" -> "audio/mpeg"
    else -> "audio/*"
}
