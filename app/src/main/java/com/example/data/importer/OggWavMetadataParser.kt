package com.example.data.importer

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

enum class OggAudioCodec {
    UNKNOWN,
    OPUS,
    VORBIS,
}

data class OggPrefixParseResult(
    val tags: ParsedAudioTags,
    val codec: OggAudioCodec = OggAudioCodec.UNKNOWN,
    val sampleRate: Int = 0,
    val preSkip: Int = 0,
    val needsTailDuration: Boolean = false,
)

/**
 * Pure-Kotlin binary metadata parser for Ogg Opus/Vorbis (.opus, .ogg, .oga) and RIFF/WAVE (.wav).
 * Extracts Vorbis Comments (TITLE, ARTIST, ALBUMARTIST, ALBUM, DATE, TRACKNUMBER, LYRICS/UNSYNCEDLYRICS),
 * base64 METADATA_BLOCK_PICTURE (FLAC Picture block), OggS granule duration, and WAV fmt/data/LIST-INFO/id3.
 */
object OggWavMetadataParser {

    const val OGG_TAIL_RANGE_BYTES: Long = 64L * 1024L // 64 KB tail for final OggS granule position
    private const val MAX_PACKET_BYTES = 4 * 1024 * 1024 // 4 MB cap (handles high-res METADATA_BLOCK_PICTURE)
    private const val MAX_PICTURE_BYTES = 4 * 1024 * 1024
    private val YEAR_REGEX = Regex("\\d{4}")

    /**
     * Parses Ogg Opus / Ogg Vorbis headers & Vorbis Comments from a byte slice (e.g. 512 KB HTTP Range prefix).
     */
    fun parseOggPrefix(bytes: ByteArray): OggPrefixParseResult {
        if (bytes.size < 28 || !isOggMagic(bytes, 0)) {
            return OggPrefixParseResult(ParsedAudioTags())
        }

        var codec = OggAudioCodec.UNKNOWN
        var sampleRate = 0
        var preSkip = 0
        var commentTags = ParsedAudioTags()
        var maxGranule = -1L
        var sawEos = false

        val packets = mutableListOf<ByteArray>()
        val packetBuf = ByteArrayOutputStream()
        var pos = 0

        while (pos + 27 <= bytes.size && isOggMagic(bytes, pos)) {
            val headerType = bytes[pos + 5].toInt() and 0xFF
            if ((headerType and 0x04) != 0) sawEos = true

            val granule = readInt64LE(bytes, pos + 6)
            if (granule > maxGranule) {
                maxGranule = granule
            }

            val numSegments = bytes[pos + 26].toInt() and 0xFF
            val tableStart = pos + 27
            val bodyStart = tableStart + numSegments
            if (bodyStart > bytes.size) break

            var bodyCursor = bodyStart
            var pageCorrupt = false
            for (i in 0 until numSegments) {
                val segLen = bytes[tableStart + i].toInt() and 0xFF
                if (bodyCursor + segLen > bytes.size) {
                    pageCorrupt = true
                    break
                }
                if (packets.size < 2 && packetBuf.size() + segLen <= MAX_PACKET_BYTES) {
                    packetBuf.write(bytes, bodyCursor, segLen)
                }
                bodyCursor += segLen

                if (segLen < 255) {
                    if (packets.size < 2) {
                        val completed = packetBuf.toByteArray()
                        packetBuf.reset()
                        packets.add(completed)
                        if (packets.size == 1) {
                            val idInfo = parseOggIdentificationPacket(completed)
                            codec = idInfo.first
                            sampleRate = idInfo.second
                            preSkip = idInfo.third
                        } else if (packets.size == 2) {
                            commentTags = parseOggCommentPacket(completed)
                        }
                    } else {
                        packetBuf.reset()
                    }
                }
            }
            if (pageCorrupt) break
            pos = bodyCursor
        }

        val durationMs = if (sawEos && maxGranule > 0L) {
            computeOggDurationMs(codec, sampleRate, preSkip, maxGranule)
        } else {
            0L
        }

        return OggPrefixParseResult(
            tags = commentTags.copy(durationMs = durationMs),
            codec = codec,
            sampleRate = sampleRate,
            preSkip = preSkip,
            needsTailDuration = !sawEos && codec != OggAudioCodec.UNKNOWN && sampleRate > 0,
        )
    }

    /**
     * Scans a tail byte slice (e.g. `Range: bytes=-65536`) for the final `OggS` page granule position
     * and computes exact duration in milliseconds.
     */
    fun computeOggDurationFromTail(
        tailBytes: ByteArray,
        codec: OggAudioCodec,
        sampleRate: Int,
        preSkip: Int,
    ): Long {
        if (tailBytes.size < 27 || codec == OggAudioCodec.UNKNOWN || sampleRate <= 0) return 0L
        var lastGranule = -1L
        var i = 0
        val limit = tailBytes.size - 27
        while (i <= limit) {
            if (isOggMagic(tailBytes, i) && tailBytes[i + 4].toInt() == 0) {
                val granule = readInt64LE(tailBytes, i + 6)
                if (granule > lastGranule) {
                    lastGranule = granule
                }
                val numSegs = tailBytes[i + 26].toInt() and 0xFF
                val tableStart = i + 27
                if (tableStart + numSegs <= tailBytes.size) {
                    var bodyLen = 0
                    for (s in 0 until numSegs) {
                        bodyLen += tailBytes[tableStart + s].toInt() and 0xFF
                    }
                    val nextPage = tableStart + numSegs + bodyLen
                    if (nextPage > i && nextPage <= tailBytes.size) {
                        i = nextPage
                        continue
                    }
                }
            }
            i++
        }
        return if (lastGranule > 0L) computeOggDurationMs(codec, sampleRate, preSkip, lastGranule) else 0L
    }

    /**
     * Parses a local Android SAF `.opus` / `.ogg` / `.oga` URI using a seekable [FileChannel]
     * (prefix for comments + embedded cover, tail 64 KB for final granule duration).
     */
    fun parseLocalOggUri(context: Context, uri: Uri): ParsedAudioTags {
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                    val fileSize = channel.size()
                    if (fileSize < 28L) return@use ParsedAudioTags()
                    val prefixLen = minOf(fileSize, 512L * 1024L).toInt()
                    val prefixBytes = ByteArray(prefixLen)
                    val got = readChannelAt(channel, 0L, ByteBuffer.wrap(prefixBytes))
                    val effectivePrefix = if (got == prefixLen) prefixBytes else prefixBytes.copyOf(got.coerceAtLeast(0))
                    val result = parseOggPrefix(effectivePrefix)
                    if (!result.needsTailDuration || fileSize <= prefixLen) {
                        return@use result.tags
                    }
                    val tailSize = minOf(fileSize, OGG_TAIL_RANGE_BYTES).toInt()
                    val tailBytes = ByteArray(tailSize)
                    val tailGot = readChannelAt(channel, fileSize - tailSize, ByteBuffer.wrap(tailBytes))
                    val effectiveTail = if (tailGot == tailSize) tailBytes else tailBytes.copyOf(tailGot.coerceAtLeast(0))
                    val tailDuration = computeOggDurationFromTail(
                        tailBytes = effectiveTail,
                        codec = result.codec,
                        sampleRate = result.sampleRate,
                        preSkip = result.preSkip,
                    )
                    if (tailDuration > 0L) result.tags.copy(durationMs = tailDuration) else result.tags
                }
            }
        }.getOrNull() ?: ParsedAudioTags()
    }

    /**
     * Parses RIFF/WAVE header bytes: `fmt ` + `data` for exact duration, `LIST/INFO` metadata tags,
     * and optional embedded `id3 ` / `ID3 ` chunk (delegated to [id3Parser]).
     */
    fun parseWavBytes(
        bytes: ByteArray,
        id3Parser: (ByteArray) -> ParsedAudioTags,
    ): ParsedAudioTags {
        if (bytes.size < 12) return ParsedAudioTags()
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE"
        ) {
            return ParsedAudioTags()
        }

        var byteRate = 0L
        var dataSize = 0L
        var infoTags = ParsedAudioTags()
        var id3Tags = ParsedAudioTags()

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = readUInt32LE(bytes, pos + 4)
            val payloadStart = pos + 8
            val availableEnd = minOf(bytes.size.toLong(), payloadStart.toLong() + chunkSize).toInt()

            when (chunkId) {
                "fmt " -> {
                    if (availableEnd - payloadStart >= 12) {
                        byteRate = readUInt32LE(bytes, payloadStart + 8)
                    }
                }
                "data" -> {
                    dataSize = chunkSize
                }
                "LIST" -> {
                    if (availableEnd - payloadStart >= 4 &&
                        String(bytes, payloadStart, 4, Charsets.US_ASCII) == "INFO"
                    ) {
                        infoTags = mergeTags(infoTags, parseRiffInfoList(bytes, payloadStart + 4, availableEnd))
                    }
                }
                "id3 ", "ID3 " -> {
                    val len = availableEnd - payloadStart
                    if (len > 10 && len <= MAX_PICTURE_BYTES) {
                        val slice = bytes.copyOfRange(payloadStart, availableEnd)
                        id3Tags = mergeTags(id3Tags, id3Parser(slice))
                    }
                }
            }

            val paddedSize = chunkSize + (chunkSize and 1L)
            val nextPos = payloadStart.toLong() + paddedSize
            if (nextPos <= pos.toLong() || nextPos >= bytes.size.toLong()) break
            pos = nextPos.toInt()
        }

        val durationMs = if (byteRate > 0L && dataSize > 0L) {
            (dataSize * 1000L) / byteRate
        } else {
            0L
        }

        return mergeTags(id3Tags, infoTags).copy(
            durationMs = if (durationMs > 0L) durationMs else maxOf(id3Tags.durationMs, infoTags.durationMs),
        )
    }

    /**
     * Parses a local Android SAF `.wav` URI using a seekable [FileChannel] so chunks placed AFTER
     * the PCM `data` chunk (such as trailing `LIST/INFO` and `id3 `) are also read cleanly.
     */
    fun parseLocalWavUri(
        context: Context,
        uri: Uri,
        id3Parser: (ByteArray) -> ParsedAudioTags,
    ): ParsedAudioTags {
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                    val fileSize = channel.size()
                    if (fileSize < 12L) return@use ParsedAudioTags()
                    val head = ByteArray(12)
                    if (readChannelAt(channel, 0L, ByteBuffer.wrap(head)) < 12) return@use ParsedAudioTags()
                    if (String(head, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                        String(head, 8, 4, Charsets.US_ASCII) != "WAVE"
                    ) {
                        return@use ParsedAudioTags()
                    }

                    var byteRate = 0L
                    var dataSize = 0L
                    var infoTags = ParsedAudioTags()
                    var id3Tags = ParsedAudioTags()
                    val hdr = ByteArray(8)
                    var pos = 12L

                    while (pos + 8L <= fileSize) {
                        if (readChannelAt(channel, pos, ByteBuffer.wrap(hdr)) < 8) break
                        val chunkId = String(hdr, 0, 4, Charsets.US_ASCII)
                        val chunkSize = readUInt32LE(hdr, 4)
                        val payloadStart = pos + 8L

                        when (chunkId) {
                            "fmt " -> {
                                val readLen = minOf(chunkSize, 32L).toInt()
                                if (readLen >= 12) {
                                    val buf = ByteArray(readLen)
                                    if (readChannelAt(channel, payloadStart, ByteBuffer.wrap(buf)) >= 12) {
                                        byteRate = readUInt32LE(buf, 8)
                                    }
                                }
                            }
                            "data" -> {
                                dataSize = chunkSize
                            }
                            "LIST" -> {
                                if (chunkSize in 8L..256L * 1024L) {
                                    val buf = ByteArray(chunkSize.toInt())
                                    val got = readChannelAt(channel, payloadStart, ByteBuffer.wrap(buf))
                                    if (got >= 8 && String(buf, 0, 4, Charsets.US_ASCII) == "INFO") {
                                        infoTags = mergeTags(infoTags, parseRiffInfoList(buf, 4, got))
                                    }
                                }
                            }
                            "id3 ", "ID3 " -> {
                                if (chunkSize in 10L..MAX_PICTURE_BYTES.toLong()) {
                                    val buf = ByteArray(chunkSize.toInt())
                                    val got = readChannelAt(channel, payloadStart, ByteBuffer.wrap(buf))
                                    if (got > 10) {
                                        val effective = if (got == buf.size) buf else buf.copyOf(got)
                                        id3Tags = mergeTags(id3Tags, id3Parser(effective))
                                    }
                                }
                            }
                        }

                        val padded = chunkSize + (chunkSize and 1L)
                        val next = payloadStart + padded
                        if (next <= pos) break
                        pos = next
                    }

                    val durationMs = if (byteRate > 0L && dataSize > 0L) {
                        (dataSize * 1000L) / byteRate
                    } else {
                        0L
                    }
                    mergeTags(id3Tags, infoTags).copy(durationMs = durationMs)
                }
            }
        }.getOrNull() ?: ParsedAudioTags()
    }

    /**
     * Parses a binary FLAC METADATA_BLOCK_PICTURE payload (used by both FLAC PICTURE blocks and
     * Ogg Vorbis/Opus base64 `METADATA_BLOCK_PICTURE` comments).
     */
    fun extractFlacPictureBytes(data: ByteArray): ByteArray? {
        if (data.size < 32) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        if (buf.remaining() < 8) return null
        buf.int // picture type
        val mimeLen = buf.int
        if (mimeLen < 0 || mimeLen > buf.remaining()) return null
        buf.position(buf.position() + mimeLen)
        if (buf.remaining() < 4) return null
        val descLen = buf.int
        if (descLen < 0 || descLen > buf.remaining()) return null
        buf.position(buf.position() + descLen)
        if (buf.remaining() < 20) return null
        buf.position(buf.position() + 16) // width, height, depth, indexed colors
        val dataLen = buf.int
        if (dataLen <= 32 || dataLen > buf.remaining() || dataLen > MAX_PICTURE_BYTES) return null
        val img = ByteArray(dataLen)
        buf.get(img)
        return img
    }

    private fun parseOggIdentificationPacket(packet: ByteArray): Triple<OggAudioCodec, Int, Int> {
        // OpusHead: "OpusHead" (8) + version(1) + channels(1) + preSkip(2 LE) + inputSampleRate(4 LE)
        if (packet.size >= 16 && String(packet, 0, 8, Charsets.US_ASCII) == "OpusHead") {
            val preSkip = (packet[10].toInt() and 0xFF) or ((packet[11].toInt() and 0xFF) shl 8)
            return Triple(OggAudioCodec.OPUS, 48_000, preSkip)
        }
        // Vorbis ID header: 0x01 + "vorbis" (6) + version(4) + channels(1) + sampleRate(4 LE)
        if (packet.size >= 16 && packet[0] == 1.toByte() &&
            String(packet, 1, 6, Charsets.US_ASCII) == "vorbis"
        ) {
            val sampleRate = readUInt32LE(packet, 12).toInt().coerceAtLeast(0)
            return Triple(OggAudioCodec.VORBIS, sampleRate, 0)
        }
        return Triple(OggAudioCodec.UNKNOWN, 0, 0)
    }

    private fun parseOggCommentPacket(packet: ByteArray): ParsedAudioTags {
        val commentOffset = when {
            packet.size >= 16 && String(packet, 0, 8, Charsets.US_ASCII) == "OpusTags" -> 8
            packet.size >= 15 && packet[0] == 3.toByte() &&
                String(packet, 1, 6, Charsets.US_ASCII) == "vorbis" -> 7
            else -> return ParsedAudioTags()
        }

        val buf = ByteBuffer.wrap(packet, commentOffset, packet.size - commentOffset)
            .order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 4) return ParsedAudioTags()
        val vendorLen = buf.int
        if (vendorLen < 0 || vendorLen > buf.remaining()) return ParsedAudioTags()
        buf.position(buf.position() + vendorLen)
        if (buf.remaining() < 4) return ParsedAudioTags()

        val count = buf.int.coerceIn(0, 512)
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

        repeat(count) {
            if (buf.remaining() < 4) return@repeat
            val entryLen = buf.int
            if (entryLen <= 0 || entryLen > buf.remaining() || entryLen > MAX_PACKET_BYTES) return@repeat
            val entryBytes = ByteArray(entryLen)
            buf.get(entryBytes)
            val eqIdx = entryBytes.indexOf('='.code.toByte())
            if (eqIdx <= 0 || eqIdx >= entryBytes.lastIndex) return@repeat
            val key = String(entryBytes, 0, eqIdx, Charsets.US_ASCII).uppercase()
            val value = String(entryBytes, eqIdx + 1, entryBytes.size - eqIdx - 1, Charsets.UTF_8).trim()
            if (value.isBlank()) return@repeat

            when (key) {
                "TITLE" -> if (title == null) title = value
                "ARTIST" -> if (artist == null) artist = value
                "ALBUM" -> if (album == null) album = value
                "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist == null) albumArtist = value
                "TRACKNUMBER" -> {
                    if (trackNumber == null) {
                        trackNumber = value.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
                    }
                    if (trackTotal == null && value.contains('/')) {
                        trackTotal = value.substringAfter('/').trim().toIntOrNull()?.takeIf { it in 1..99 }
                    }
                }
                "TRACKTOTAL", "TOTALTRACKS" -> if (trackTotal == null) {
                    trackTotal = value.trim().toIntOrNull()?.takeIf { it in 1..99 }
                }
                "DATE", "YEAR" -> if (year == null) {
                    year = YEAR_REGEX.find(value)?.value?.toIntOrNull()
                }
                "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS" -> if (lyrics == null) {
                    lyrics = value
                }
                "METADATA_BLOCK_PICTURE" -> if (coverBytes == null) {
                    val decoded = runCatching { Base64.decode(value, Base64.DEFAULT) }.getOrNull()
                    if (decoded != null) {
                        coverBytes = extractFlacPictureBytes(decoded)
                    }
                }
                "MONA_ID", "MONAID" -> if (monaId == null) {
                    monaId = value
                }
            }
        }

        val resolvedArtist = artist ?: albumArtist
        return ParsedAudioTags(
            title = title,
            artist = resolvedArtist,
            album = album,
            albumArtist = albumArtist ?: resolvedArtist,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            year = year,
            lyrics = lyrics,
            coverBytes = coverBytes,
            monaId = monaId,
        )
    }

    private fun parseRiffInfoList(bytes: ByteArray, start: Int, end: Int): ParsedAudioTags {
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var year: Int? = null
        var trackNumber: Int? = null
        var trackTotal: Int? = null

        var pos = start
        while (pos + 8 <= end) {
            val tagId = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = readUInt32LE(bytes, pos + 4).toInt()
            val valueStart = pos + 8
            if (size < 0 || valueStart + size > end) break
            val value = String(bytes, valueStart, size, Charsets.UTF_8)
                .trim('\u0000', ' ', '\t', '\r', '\n')
                .takeIf { it.isNotBlank() }

            if (value != null) {
                when (tagId) {
                    "INAM" -> if (title == null) title = value
                    "IART" -> if (artist == null) artist = value
                    "IPRD" -> if (album == null) album = value
                    "ICRD" -> if (year == null) year = YEAR_REGEX.find(value)?.value?.toIntOrNull()
                    "ITRK", "IPRT" -> {
                        if (trackNumber == null) {
                            trackNumber = value.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
                        }
                        if (trackTotal == null && value.contains('/')) {
                            trackTotal = value.substringAfter('/').trim().toIntOrNull()?.takeIf { it in 1..99 }
                        }
                    }
                }
            }

            val padded = size + (size and 1)
            val next = valueStart + padded
            if (next <= pos) break
            pos = next
        }

        return ParsedAudioTags(
            title = title,
            artist = artist,
            album = album,
            albumArtist = artist,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            year = year,
        )
    }

    private fun computeOggDurationMs(
        codec: OggAudioCodec,
        sampleRate: Int,
        preSkip: Int,
        granulePosition: Long,
    ): Long {
        if (granulePosition <= 0L || sampleRate <= 0) return 0L
        val samples = when (codec) {
            OggAudioCodec.OPUS -> (granulePosition - preSkip.toLong()).coerceAtLeast(0L)
            OggAudioCodec.VORBIS -> granulePosition
            OggAudioCodec.UNKNOWN -> return 0L
        }
        val durationMs = (samples * 1000L) / sampleRate.toLong()
        return if (durationMs in 1L..86_400_000L) durationMs else 0L
    }

    private fun mergeTags(primary: ParsedAudioTags, fallback: ParsedAudioTags): ParsedAudioTags =
        ParsedAudioTags(
            title = primary.title ?: fallback.title,
            artist = primary.artist ?: fallback.artist,
            album = primary.album ?: fallback.album,
            albumArtist = primary.albumArtist ?: fallback.albumArtist,
            trackNumber = primary.trackNumber ?: fallback.trackNumber,
            trackTotal = primary.trackTotal ?: fallback.trackTotal,
            year = primary.year ?: fallback.year,
            durationMs = if (primary.durationMs > 0L) primary.durationMs else fallback.durationMs,
            bitrateKbps = if (primary.bitrateKbps > 0) primary.bitrateKbps else fallback.bitrateKbps,
            lyrics = primary.lyrics ?: fallback.lyrics,
            coverBytes = primary.coverBytes ?: fallback.coverBytes,
            monaId = primary.monaId ?: fallback.monaId,
        )

    private fun isOggMagic(bytes: ByteArray, offset: Int): Boolean =
        offset + 4 <= bytes.size &&
            bytes[offset] == 'O'.code.toByte() &&
            bytes[offset + 1] == 'g'.code.toByte() &&
            bytes[offset + 2] == 'g'.code.toByte() &&
            bytes[offset + 3] == 'S'.code.toByte()

    private fun readChannelAt(channel: FileChannel, position: Long, buffer: ByteBuffer): Int {
        var total = 0
        var pos = position
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, pos)
            if (n <= 0) break
            total += n
            pos += n
        }
        return total
    }

    private fun readUInt32LE(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFFL) or
            ((b[o + 1].toLong() and 0xFFL) shl 8) or
            ((b[o + 2].toLong() and 0xFFL) shl 16) or
            ((b[o + 3].toLong() and 0xFFL) shl 24)

    private fun readInt64LE(b: ByteArray, o: Int): Long =
        (b[o].toLong() and 0xFFL) or
            ((b[o + 1].toLong() and 0xFFL) shl 8) or
            ((b[o + 2].toLong() and 0xFFL) shl 16) or
            ((b[o + 3].toLong() and 0xFFL) shl 24) or
            ((b[o + 4].toLong() and 0xFFL) shl 32) or
            ((b[o + 5].toLong() and 0xFFL) shl 40) or
            ((b[o + 6].toLong() and 0xFFL) shl 48) or
            ((b[o + 7].toLong() and 0xFFL) shl 56)
}
