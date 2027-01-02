package com.example.data.importer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.db.TrackEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.security.MessageDigest

data class ParsedAudioTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val trackTotal: Int? = null,
    val year: Int? = null,
    val durationMs: Long = 0L,
    val bitrateKbps: Int = 0,
    val lyrics: String? = null,
    val coverBytes: ByteArray? = null,
    val monaId: String? = null,
)

/**
 * Pure-Kotlin multi-format metadata/cover/lyrics parser (ID3v2, FLAC, MP4/M4A, Ogg Opus/Vorbis, WAV)
 * paired with MediaMetadataRetriever fallback for local SAF imports.
 */
object AudioMetadataParser {

    private val SUPPORTED_EXTENSIONS = setOf(
        "mp3", "m4a", "mp4", "aac", "flac", "opus", "ogg", "oga", "wav", "webm", "mka",
    )
    private val EXTRA_SUPPORTED_MIME_TYPES = setOf(
        "audio/mpeg", "audio/mp4", "audio/x-m4a", "audio/aac", "audio/flac", "audio/x-flac",
        "audio/ogg", "audio/opus", "audio/wav", "audio/x-wav", "audio/webm", "video/webm",
        "audio/x-matroska", "audio/matroska", "application/ogg",
    )
    private val LEADING_TRACK_NUMBER_REGEX = Regex("^\\d{1,4}\\s*[-._]\\s*")
    private val DIGITS_ONLY_REGEX = Regex("^\\d+$")

    fun isSupportedAudioFile(fileName: String, mimeType: String?): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in SUPPORTED_EXTENSIONS) return true
        val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase() ?: return false
        return normalizedMime.startsWith("audio/") || normalizedMime in EXTRA_SUPPORTED_MIME_TYPES
    }

    fun isNumericOnlyArtist(artist: String?): Boolean =
        artist?.trim()?.let { it.isNotEmpty() && DIGITS_ONLY_REGEX.matches(it) } == true

    fun parseToTrack(
        context: Context,
        uri: Uri,
        displayNameOverride: String? = null,
        folderName: String = "Device",
        fallbackCoverBytes: ByteArray? = null,
        siblingLyrics: String? = null,
    ): TrackEntity? {
        val (resolvedName, resolvedSize) = queryFileNameAndSize(context, uri)
        val fileName = displayNameOverride?.takeIf { it.isNotBlank() } ?: resolvedName
        val format = formatFromFileName(fileName)

        // 1. Parse native container tags (ID3v2, FLAC, MP4/M4A moov, Ogg Opus/Vorbis, RIFF/WAVE)
        val headerTags = parseLocalContainerTags(context, uri, format)

        // 2. Complement with Android MediaMetadataRetriever for duration, bitrate, and fallback tags/art
        val mmrTags = extractWithMediaMetadataRetriever(context, uri)

        val fallbackMeta = parseFileNameFallback(fileName)
        val title = firstNonBlank(headerTags.title, mmrTags.title, fallbackMeta.second) ?: fileName
        val artist = firstNonBlank(
            headerTags.artist,
            mmrTags.artist,
            headerTags.albumArtist,
            mmrTags.albumArtist,
            fallbackMeta.first,
        ) ?: "Unknown Artist"
        val album = firstNonBlank(headerTags.album, mmrTags.album, folderName) ?: "Unknown Album"
        val albumArtist = firstNonBlank(headerTags.albumArtist, mmrTags.albumArtist, artist) ?: artist
        val durationMs = when {
            headerTags.durationMs > 0L -> headerTags.durationMs
            mmrTags.durationMs > 0L -> mmrTags.durationMs
            else -> 0L
        }
        val bitrateKbps = when {
            mmrTags.bitrateKbps > 0 -> mmrTags.bitrateKbps
            headerTags.bitrateKbps > 0 -> headerTags.bitrateKbps
            durationMs > 0L && resolvedSize > 0L -> ((resolvedSize * 8L) / durationMs).toInt()
            else -> 0
        }

        val trackId = stableTrackId(uri.toString())
        val rawCover = headerTags.coverBytes ?: mmrTags.coverBytes ?: fallbackCoverBytes
        val savedCoverPath = rawCover?.let { saveCoverThumbnail(context, trackId, it) }

        val mergedLyrics = firstNonBlank(siblingLyrics, headerTags.lyrics)

        return TrackEntity(
            id = trackId,
            title = title.trim(),
            artist = artist.trim(),
            album = album.trim(),
            albumArtist = albumArtist.trim(),
            trackNumber = headerTags.trackNumber ?: mmrTags.trackNumber,
            trackTotal = (headerTags.trackTotal ?: mmrTags.trackTotal)?.takeIf { it in 2..99 } ?: 0,
            year = headerTags.year ?: mmrTags.year,
            durationMs = durationMs,
            format = format,
            bitrateKbps = bitrateKbps,
            sourceUri = uri.toString(),
            coverPath = savedCoverPath,
            folderName = folderName,
            fileName = fileName,
            fileSizeBytes = resolvedSize,
            embeddedLyrics = mergedLyrics,
            isOffline = true,
            sourceType = TrackEntity.SOURCE_LOCAL,
            downloadState = TrackEntity.DOWNLOAD_DONE,
            addedAt = System.currentTimeMillis(),
            monaId = headerTags.monaId,
        )
    }

    /**
     * Parses embedded tags/lyrics/cover from a local Android SAF URI using seekable container readers.
     */
    fun parseLocalContainerTags(context: Context, uri: Uri, format: String): ParsedAudioTags {
        return runCatching {
            when (format.uppercase()) {
                "M4A" -> Mp4AtomMetadataParser.parseLocalUri(context, uri)
                "AAC" -> {
                    val mp4 = Mp4AtomMetadataParser.parseLocalUri(context, uri)
                    if (!mp4.title.isNullOrBlank() || !mp4.artist.isNullOrBlank() || mp4.durationMs > 0L || mp4.coverBytes != null) {
                        mp4
                    } else {
                        context.contentResolver.openInputStream(uri)?.use { parseId3v2Header(it) } ?: ParsedAudioTags()
                    }
                }
                "OPUS", "OGG" -> OggWavMetadataParser.parseLocalOggUri(context, uri)
                "WAV" -> OggWavMetadataParser.parseLocalWavUri(context, uri, ::parseId3v2Bytes)
                "FLAC" -> context.contentResolver.openInputStream(uri)?.use { parseFlacHeader(it) } ?: ParsedAudioTags()
                "MP3" -> context.contentResolver.openInputStream(uri)?.use { parseId3v2Header(it) } ?: ParsedAudioTags()
                else -> ParsedAudioTags()
            }
        }.getOrNull() ?: ParsedAudioTags()
    }

    /**
     * Fast metadata & cover parser operating on an HTTP Range byte prefix (e.g. first 512 KB from Google Drive).
     */
    fun parseHeaderBytes(bytes: ByteArray, format: String): ParsedAudioTags {
        if (bytes.isEmpty()) return ParsedAudioTags()
        return runCatching {
            when (format.uppercase()) {
                "FLAC" -> parseFlacHeader(bytes.inputStream())
                "MP3" -> parseId3v2Header(bytes.inputStream())
                "M4A" -> Mp4AtomMetadataParser.parseBuffer(bytes)
                "AAC" -> {
                    val mp4 = Mp4AtomMetadataParser.parseBuffer(bytes)
                    if (!mp4.title.isNullOrBlank() || !mp4.artist.isNullOrBlank() || mp4.durationMs > 0L || mp4.coverBytes != null) {
                        mp4
                    } else {
                        parseId3v2Bytes(bytes)
                    }
                }
                "OPUS", "OGG" -> OggWavMetadataParser.parseOggPrefix(bytes).tags
                "WAV" -> OggWavMetadataParser.parseWavBytes(bytes, ::parseId3v2Bytes)
                else -> ParsedAudioTags()
            }
        }.getOrNull() ?: ParsedAudioTags()
    }

    fun parseId3v2Bytes(bytes: ByteArray): ParsedAudioTags {
        if (bytes.size < 10) return ParsedAudioTags()
        return runCatching { parseId3v2Header(bytes.inputStream()) }.getOrNull() ?: ParsedAudioTags()
    }

    fun formatFromFileName(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "flac" -> "FLAC"
        "m4a", "mp4" -> "M4A"
        "aac" -> "AAC"
        "opus" -> "OPUS"
        "ogg", "oga" -> "OGG"
        "wav" -> "WAV"
        "webm" -> "WEBM"
        "mka" -> "MKA"
        else -> "MP3"
    }

    fun parseFileNameMetadata(fileName: String): Pair<String?, String> = parseFileNameFallback(fileName)

    fun saveCoverBytes(context: Context, trackId: String, rawBytes: ByteArray): String? =
        saveCoverThumbnail(context, trackId, rawBytes)

    fun computeStableTrackId(input: String): String = stableTrackId(input)

    private fun extractWithMediaMetadataRetriever(context: Context, uri: Uri): ParsedAudioTags {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            val title = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
            val artist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            val album = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            val albumArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
            val rawTrack = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            val trackNum = rawTrack?.substringBefore('/')?.trim()?.toIntOrNull()
            val trackTotal = rawTrack?.takeIf { it.contains('/') }
                ?.substringAfter('/')?.trim()?.toIntOrNull()?.takeIf { it in 1..99 }
            val year = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                ?.take(4)?.toIntOrNull()
            val durationMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val bitrateBps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                ?.toIntOrNull() ?: 0
            val art = mmr.embeddedPicture
            ParsedAudioTags(
                title = title,
                artist = artist,
                album = album,
                albumArtist = albumArtist,
                trackNumber = trackNum,
                trackTotal = trackTotal,
                year = year,
                bitrateKbps = if (bitrateBps > 0) bitrateBps / 1000 else 0,
                durationMs = durationMs,
                coverBytes = art,
            )
        } catch (_: Throwable) {
            ParsedAudioTags()
        } finally {
            runCatching { mmr.release() }
        }
    }

    /**
     * Parses FLAC STREAMINFO, VORBIS_COMMENT (including LYRICS / UNSYNCEDLYRICS), and PICTURE blocks.
     */
    private fun parseFlacHeader(stream: InputStream): ParsedAudioTags {
        val magic = ByteArray(4)
        if (readFully(stream, magic) < 4) return ParsedAudioTags()
        if (magic[0] != 'f'.code.toByte() || magic[1] != 'L'.code.toByte() ||
            magic[2] != 'a'.code.toByte() || magic[3] != 'C'.code.toByte()
        ) {
            return ParsedAudioTags()
        }

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var trackNumber: Int? = null
        var trackTotal: Int? = null
        var year: Int? = null
        var durationMs = 0L
        var lyrics: String? = null
        var coverBytes: ByteArray? = null
        var monaId: String? = null

        var isLast = false
        val header = ByteArray(4)
        while (!isLast) {
            if (readFully(stream, header) < 4) break
            isLast = (header[0].toInt() and 0x80) != 0
            val blockType = header[0].toInt() and 0x7F
            val length = ((header[1].toInt() and 0xFF) shl 16) or
                ((header[2].toInt() and 0xFF) shl 8) or
                (header[3].toInt() and 0xFF)
            if (length <= 0 || length > 16 * 1024 * 1024) break

            when (blockType) {
                0 -> { // STREAMINFO
                    val data = ByteArray(length)
                    if (readFully(stream, data) < length) break
                    if (data.size >= 18) {
                        val sampleRate = ((data[10].toInt() and 0xFF) shl 12) or
                            ((data[11].toInt() and 0xFF) shl 4) or
                            ((data[12].toInt() and 0xF0) ushr 4)
                        val totalSamples = ((data[13].toLong() and 0x0F) shl 32) or
                            ((data[14].toLong() and 0xFF) shl 24) or
                            ((data[15].toLong() and 0xFF) shl 16) or
                            ((data[16].toLong() and 0xFF) shl 8) or
                            (data[17].toLong() and 0xFF)
                        if (sampleRate > 0 && totalSamples > 0) {
                            durationMs = (totalSamples * 1000L) / sampleRate
                        }
                    }
                }
                4 -> { // VORBIS_COMMENT
                    val data = ByteArray(length)
                    if (readFully(stream, data) < length) break
                    val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                    if (buf.remaining() >= 4) {
                        val vendorLen = buf.int
                        if (vendorLen in 0..buf.remaining()) {
                            buf.position(buf.position() + vendorLen)
                            if (buf.remaining() >= 4) {
                                val count = buf.int.coerceAtMost(512)
                                repeat(count) {
                                    if (buf.remaining() < 4) return@repeat
                                    val len = buf.int
                                    if (len <= 0 || len > buf.remaining()) return@repeat
                                    val bytes = ByteArray(len)
                                    buf.get(bytes)
                                    val entry = String(bytes, Charsets.UTF_8)
                                    val idx = entry.indexOf('=')
                                    if (idx > 0) {
                                        val key = entry.substring(0, idx).uppercase()
                                        val value = entry.substring(idx + 1).trim()
                                        when (key) {
                                            "TITLE" -> if (title == null) title = value
                                            "ARTIST" -> if (artist == null) artist = value
                                            "ALBUM" -> if (album == null) album = value
                                            "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist == null) albumArtist = value
                                            "TRACKNUMBER" -> {
                                                if (trackNumber == null) trackNumber = value.substringBefore('/').trim().toIntOrNull()
                                                if (trackTotal == null && value.contains('/')) {
                                                    trackTotal = value.substringAfter('/').trim().toIntOrNull()?.takeIf { it in 1..99 }
                                                }
                                            }
                                            "TRACKTOTAL", "TOTALTRACKS" -> if (trackTotal == null) {
                                                trackTotal = value.trim().toIntOrNull()?.takeIf { it in 1..99 }
                                            }
                                            "DATE", "YEAR" -> if (year == null) year = value.take(4).toIntOrNull()
                                            "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS" -> if (lyrics == null && value.isNotBlank()) lyrics = value
                                            "MONA_ID", "MONAID" -> if (monaId == null && value.isNotBlank()) monaId = value
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                6 -> { // PICTURE
                    if (coverBytes == null && length <= 8 * 1024 * 1024) {
                        val data = ByteArray(length)
                        if (readFully(stream, data) < length) break
                        coverBytes = extractFlacPicture(data)
                    } else {
                        skipFully(stream, length.toLong())
                    }
                }
                else -> skipFully(stream, length.toLong())
            }
        }

        return ParsedAudioTags(
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            year = year,
            durationMs = durationMs,
            lyrics = lyrics,
            coverBytes = coverBytes,
            monaId = monaId,
        )
    }

    private fun extractFlacPicture(data: ByteArray): ByteArray? {
        return try {
            val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            buf.int // picture type
            val mimeLen = buf.int
            buf.position(buf.position() + mimeLen)
            val descLen = buf.int
            buf.position(buf.position() + descLen)
            buf.position(buf.position() + 16) // width, height, depth, colors
            val imgLen = buf.int
            if (imgLen > 0 && imgLen <= buf.remaining()) {
                ByteArray(imgLen).also { buf.get(it) }
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Parses ID3v2.3 / ID3v2.4 frames including USLT embedded lyrics and APIC artwork.
     */
    private fun parseId3v2Header(stream: InputStream): ParsedAudioTags {
        val header = ByteArray(10)
        if (readFully(stream, header) < 10) return ParsedAudioTags()
        if (header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) {
            return ParsedAudioTags()
        }
        val versionMajor = header[3].toInt() and 0xFF
        if (versionMajor < 3 || versionMajor > 4) return ParsedAudioTags()

        val tagSize = syncSafeInt(header, 6)
        if (tagSize <= 0 || tagSize > 12 * 1024 * 1024) return ParsedAudioTags()
        val tagData = ByteArray(tagSize)
        val read = readFully(stream, tagData)
        if (read < 10) return ParsedAudioTags()

        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var trackNumber: Int? = null
        var trackTotal: Int? = null
        var year: Int? = null
        var lyrics: String? = null
        var coverBytes: ByteArray? = null
        var monaId: String? = null

        var pos = 0
        while (pos + 10 <= read) {
            val frameId = String(tagData, pos, 4, Charsets.ISO_8859_1)
            if (frameId[0] == '\u0000') break
            val frameSize = if (versionMajor == 4) {
                syncSafeInt(tagData, pos + 4)
            } else {
                bigEndianInt(tagData, pos + 4)
            }
            pos += 10
            if (frameSize <= 0 || pos + frameSize > read) break

            when (frameId) {
                "TIT2" -> title = decodeId3TextFrame(tagData, pos, frameSize)
                "TPE1" -> artist = decodeId3TextFrame(tagData, pos, frameSize)
                "TALB" -> album = decodeId3TextFrame(tagData, pos, frameSize)
                "TPE2" -> albumArtist = decodeId3TextFrame(tagData, pos, frameSize)
                "TRCK" -> {
                    val trckText = decodeId3TextFrame(tagData, pos, frameSize)
                    if (trckText != null) {
                        trackNumber = trckText.substringBefore('/').trim().toIntOrNull()
                        if (trckText.contains('/')) {
                            trackTotal = trckText.substringAfter('/').trim().toIntOrNull()?.takeIf { it in 1..99 }
                        }
                    }
                }
                "TYER", "TDRC" -> if (year == null) year = decodeId3TextFrame(tagData, pos, frameSize)?.take(4)?.toIntOrNull()
                "USLT" -> if (lyrics == null) lyrics = decodeUsltFrame(tagData, pos, frameSize)
                "SYLT" -> decodeSyltFrameToLrc(tagData, pos, frameSize)?.let { lyrics = it }
                "APIC" -> if (coverBytes == null) coverBytes = extractApicBytes(tagData, pos, frameSize)
                "TXXX" -> {
                    val (desc, value) = decodeTxxxFrame(tagData, pos, frameSize) ?: (null to null)
                    if (monaId == null && desc != null && desc.equals("MONA_ID", ignoreCase = true) && !value.isNullOrBlank()) {
                        monaId = value
                    }
                }
            }
            pos += frameSize
        }

        return ParsedAudioTags(
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            year = year,
            lyrics = lyrics,
            coverBytes = coverBytes,
            monaId = monaId,
        )
    }

    /**
     * Decodes ID3v2 SYLT (Synchronized Lyrics) frames into standard LRC text `[mm:ss.xxx]line`.
     */
    private fun decodeSyltFrameToLrc(data: ByteArray, offset: Int, length: Int): String? {
        if (length <= 8) return null
        val encoding = data[offset].toInt() and 0xFF
        val charset = id3Charset(encoding)
        val timeFormat = data[offset + 4].toInt() and 0xFF
        if (timeFormat != 2) return null // 2 = milliseconds
        // Skip encoding(1) + language(3) + timestamp format(1) + content type(1)
        var cursor = offset + 6
        val end = offset + length
        val isUtf16 = encoding == 1 || encoding == 2
        // Skip null-terminated content descriptor
        cursor = skipNullTerminated(data, cursor, end, isUtf16)
        if (cursor >= end) return null

        val lines = mutableListOf<String>()
        while (cursor < end) {
            val textStart = cursor
            val termEnd = findNullTerminator(data, cursor, end, isUtf16)
            if (termEnd < 0 || termEnd + 4 > end) break
            val textBytesLen = termEnd - textStart
            val nextPos = termEnd + (if (isUtf16) 2 else 1)
            if (nextPos + 4 > end) break
            val timeMs = ((data[nextPos].toLong() and 0xFF) shl 24) or
                ((data[nextPos + 1].toLong() and 0xFF) shl 16) or
                ((data[nextPos + 2].toLong() and 0xFF) shl 8) or
                (data[nextPos + 3].toLong() and 0xFF)
            cursor = nextPos + 4
            if (textBytesLen > 0) {
                val segment = String(data, textStart, textBytesLen, charset)
                    .replace("\r", "")
                    .trim()
                if (segment.isNotEmpty()) {
                    val mins = (timeMs / 60_000L).toInt()
                    val secs = ((timeMs % 60_000L) / 1000L).toInt()
                    val ms = (timeMs % 1000L).toInt()
                    lines.add(String.format(java.util.Locale.US, "[%02d:%02d.%03d]%s", mins, secs, ms, segment))
                }
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private fun skipNullTerminated(data: ByteArray, start: Int, end: Int, isUtf16: Boolean): Int {
        val pos = findNullTerminator(data, start, end, isUtf16)
        return if (pos < 0) end else pos + (if (isUtf16) 2 else 1)
    }

    private fun findNullTerminator(data: ByteArray, start: Int, end: Int, isUtf16: Boolean): Int {
        var cursor = start
        if (isUtf16) {
            while (cursor + 1 < end) {
                if (data[cursor] == 0.toByte() && data[cursor + 1] == 0.toByte()) return cursor
                cursor += 2
            }
        } else {
            while (cursor < end) {
                if (data[cursor] == 0.toByte()) return cursor
                cursor++
            }
        }
        return -1
    }



    private fun decodeId3TextFrame(data: ByteArray, offset: Int, length: Int): String? {
        if (length <= 1) return null
        val encoding = data[offset].toInt() and 0xFF
        val charset = id3Charset(encoding)
        val raw = String(data, offset + 1, length - 1, charset)
        return raw.trim('\u0000', ' ', '\r', '\n').takeIf { it.isNotBlank() }
    }

    private fun decodeTxxxFrame(data: ByteArray, offset: Int, length: Int): Pair<String, String>? {
        if (length <= 2) return null
        val encoding = data[offset].toInt() and 0xFF
        val charset = id3Charset(encoding)
        val isUtf16 = encoding == 1 || encoding == 2
        val descStart = offset + 1
        val end = offset + length
        val termPos = findNullTerminator(data, descStart, end, isUtf16)
        if (termPos < 0) return null
        val desc = String(data, descStart, termPos - descStart, charset)
            .trim('\u0000', ' ', '\r', '\n')
        val valueStart = termPos + if (isUtf16) 2 else 1
        if (valueStart >= end) return null
        val value = String(data, valueStart, end - valueStart, charset)
            .trim('\u0000', ' ', '\r', '\n')
        if (desc.isEmpty() || value.isEmpty()) return null
        return desc to value
    }

    private fun decodeUsltFrame(data: ByteArray, offset: Int, length: Int): String? {
        if (length <= 5) return null
        val encoding = data[offset].toInt() and 0xFF
        val charset = id3Charset(encoding)
        // Skip encoding (1) + language (3)
        var cursor = offset + 4
        val end = offset + length
        // Skip null-terminated content descriptor
        if (encoding == 1 || encoding == 2) {
            while (cursor + 1 < end && !(data[cursor] == 0.toByte() && data[cursor + 1] == 0.toByte())) {
                cursor += 2
            }
            cursor += 2
        } else {
            while (cursor < end && data[cursor] != 0.toByte()) {
                cursor++
            }
            cursor++
        }
        if (cursor >= end) return null
        return String(data, cursor, end - cursor, charset)
            .trim('\u0000', ' ')
            .takeIf { it.isNotBlank() }
    }

    private fun extractApicBytes(data: ByteArray, offset: Int, length: Int): ByteArray? {
        if (length <= 6) return null
        val encoding = data[offset].toInt() and 0xFF
        var cursor = offset + 1
        val end = offset + length
        // MIME type (null-terminated ISO-8859-1)
        while (cursor < end && data[cursor] != 0.toByte()) cursor++
        cursor++ // skip null
        cursor++ // skip picture type byte
        // Description (null-terminated according to encoding)
        if (encoding == 1 || encoding == 2) {
            while (cursor + 1 < end && !(data[cursor] == 0.toByte() && data[cursor + 1] == 0.toByte())) {
                cursor += 2
            }
            cursor += 2
        } else {
            while (cursor < end && data[cursor] != 0.toByte()) cursor++
            cursor++
        }
        if (cursor >= end) return null
        return data.copyOfRange(cursor, end)
    }

    private fun id3Charset(encoding: Int): Charset = when (encoding) {
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> Charsets.ISO_8859_1
    }

    private fun syncSafeInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or
            ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or
            (b[o + 3].toInt() and 0x7F)

    private fun bigEndianInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun readFully(stream: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = stream.read(buffer, total, buffer.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun skipFully(stream: InputStream, bytes: Long) {
        var remaining = bytes
        val scratch = ByteArray(4096)
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                val n = stream.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (n <= 0) break
                remaining -= n
            }
        }
    }

    private fun parseFileNameFallback(fileName: String): Pair<String?, String> {
        val base = fileName.substringBeforeLast('.').trim()
        val cleaned = base.replace(LEADING_TRACK_NUMBER_REGEX, "").trim()
        val splitIdx = cleaned.indexOf(" - ")
        return if (splitIdx > 0) {
            val artist = cleaned.substring(0, splitIdx).trim()
            val title = cleaned.substring(splitIdx + 3).trim()
            artist.takeIf { it.isNotBlank() } to title.ifBlank { cleaned }
        } else {
            null to cleaned.ifBlank { base }
        }
    }

    private fun queryFileNameAndSize(context: Context, uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "Audio Track"
        var size = 0L
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) cursor.getString(nameIdx)?.let { name = it }
                    if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
                }
            }
        }
        return name to size
    }

    private fun saveCoverThumbnail(context: Context, trackId: String, rawBytes: ByteArray): String? {
        return runCatching {
            val coversDir = File(context.filesDir, "covers").apply { mkdirs() }
            val outFile = File(coversDir, "$trackId.jpg")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim / sampleSize > 900) sampleSize *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts) ?: return null
            val bytesOut = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, bytesOut)
            bitmap.recycle()
            FileOutputStream(outFile).use { it.write(bytesOut.toByteArray()) }
            outFile.absolutePath
        }.getOrNull()
    }

    private fun stableTrackId(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun firstNonBlank(vararg values: String?): String? =
        values.firstOrNull { !it.isNullOrBlank() }?.trim()
}
