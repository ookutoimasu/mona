package com.example.data.importer

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.Charset

/**
 * Result of inspecting the initial HTTP Range prefix (512 KB) of an MP4 / M4A file.
 */
sealed class Mp4RangePlan {
    /** Complete (or best-effort) metadata was already parsed from the prefix bytes. */
    data class Parsed(val tags: ParsedAudioTags) : Mp4RangePlan()

    /** The `moov` atom starts at [startByte] and fits within the 4 MB fetch budget. */
    data class FetchExactRange(val startByte: Long, val endByte: Long) : Mp4RangePlan()

    /** `mdat` precedes `moov` and we should read the trailing [tailBytes] of the file. */
    data class FetchTail(val tailBytes: Long) : Mp4RangePlan()

    /** File header does not match an ISO-BMFF / MP4 container (e.g. raw ADTS .aac). */
    data object NotMp4 : Mp4RangePlan()
}

/**
 * Pure-Kotlin ISO-BMFF / MP4 / M4A atom parser supporting:
 * - 32-bit `size` and 64-bit `largesize` (`size == 1`) plus `size == 0` boxes
 * - `moov -> mvhd` (v0 and v1) for exact `durationMs`
 * - `moov -> udta -> meta` (skipping 4-byte version+flags) -> `ilst` -> `data` (skipping 8-byte type+locale)
 * - Tags: ©nam, ©ART, aART, ©alb, ©day, trkn, ©lyr, covr
 * - Adaptive HTTP Range planning (512 KB prefix -> exact `moov` up to 4 MB or 512 KB tail)
 * - Seekable `FileChannel` parsing for local SAF `.m4a` / `.mp4` files
 */
object Mp4AtomMetadataParser {

    const val INITIAL_RANGE_BYTES: Long = 512L * 1024L // 512 KB
    const val TAIL_RANGE_BYTES: Long = 512L * 1024L // 512 KB
    const val MAX_MOOV_FETCH_BYTES: Long = 4L * 1024L * 1024L // 4 MB safety cap per track

    private val KNOWN_TOP_LEVEL_BOXES = setOf(
        "ftyp", "moov", "mdat", "free", "skip", "wide", "pnot",
        "pdin", "meta", "uuid", "moof", "mfra", "styp", "sidx", "mehd",
    )
    private val KNOWN_MOOV_CHILD_BOXES = setOf(
        "mvhd", "trak", "udta", "meta", "iods", "mvex", "free", "skip", "pssh", "uuid",
    )
    private val YEAR_REGEX = Regex("\\d{4}")

    private data class BoxHeader(
        val offset: Long,
        val headerSize: Int,
        val boxSize: Long, // 0 means extends to EOF
        val type: String,
    ) {
        val payloadStart: Long get() = offset + headerSize
        val boxEnd: Long get() = if (boxSize <= 0L) Long.MAX_VALUE else offset + boxSize
    }

    /**
     * Inspects the initial byte prefix (e.g. `Range: bytes=0-524287`) of a cloud MP4/M4A file.
     * Parses immediately if `moov` fits in [prefixBytes]; otherwise returns a targeted Range fetch plan.
     */
    fun inspectAndParsePrefix(prefixBytes: ByteArray, fileSizeBytes: Long): Mp4RangePlan {
        if (prefixBytes.size < 16) return Mp4RangePlan.NotMp4
        if (!looksLikeMp4Container(prefixBytes)) return Mp4RangePlan.NotMp4

        var pos = 0L
        var sawMdat = false
        var mdatEnd = -1L
        val prefixLen = prefixBytes.size.toLong()

        while (pos + 8L <= prefixLen) {
            val box = readBoxHeader(prefixBytes, pos.toInt(), prefixBytes.size, pos) ?: break
            val resolvedEnd = when {
                box.boxSize == 0L -> if (fileSizeBytes > pos) fileSizeBytes else prefixLen
                else -> box.boxEnd
            }
            val resolvedSize = (resolvedEnd - box.offset).coerceAtLeast(box.headerSize.toLong())

            when (box.type) {
                "moov" -> {
                    if (resolvedEnd <= prefixLen) {
                        val parsed = parseMoovBytes(prefixBytes, box.payloadStart.toInt(), resolvedEnd.toInt())
                        return Mp4RangePlan.Parsed(parsed)
                    }
                    if (resolvedSize <= MAX_MOOV_FETCH_BYTES) {
                        return Mp4RangePlan.FetchExactRange(
                            startByte = box.offset,
                            endByte = resolvedEnd - 1L,
                        )
                    }
                    // Oversized moov (> 4 MB): parse as much as fits in the prefix (mvhd + early tags)
                    val partial = parseMoovBytes(prefixBytes, box.payloadStart.toInt(), prefixBytes.size)
                    return Mp4RangePlan.Parsed(partial)
                }
                "mdat" -> {
                    sawMdat = true
                    mdatEnd = resolvedEnd
                }
            }

            if (resolvedEnd <= pos || resolvedEnd >= prefixLen) {
                // Next box lies beyond the prefix buffer
                break
            }
            pos = resolvedEnd
        }

        if (sawMdat) {
            if (fileSizeBytes > 0L && mdatEnd in 1L until fileSizeBytes) {
                val tailAfterMdat = fileSizeBytes - mdatEnd
                if (tailAfterMdat in 16L..MAX_MOOV_FETCH_BYTES) {
                    return Mp4RangePlan.FetchExactRange(
                        startByte = mdatEnd,
                        endByte = fileSizeBytes - 1L,
                    )
                }
            }
            return Mp4RangePlan.FetchTail(TAIL_RANGE_BYTES)
        }

        // Top-level boxes didn't reach `moov` within 512 KB (e.g. huge `free` padding)
        return Mp4RangePlan.FetchTail(TAIL_RANGE_BYTES)
    }

    /**
     * Parses a buffer returned from a targeted `FetchExactRange` call starting at `moov` (or right after `mdat`).
     */
    fun parseExactRangeBytes(bytes: ByteArray): ParsedAudioTags {
        if (bytes.size < 16) return ParsedAudioTags()
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val box = readBoxHeader(bytes, pos, bytes.size, pos.toLong()) ?: break
            val end = if (box.boxSize == 0L) bytes.size else minOf(box.boxEnd, bytes.size.toLong()).toInt()
            if (box.type == "moov") {
                return parseMoovBytes(bytes, box.payloadStart.toInt(), end)
            }
            if (end <= pos) break
            pos = end
        }
        // Fallback: locate `moov` inside the slice if an intermediate padding box wasn't aligned
        return parseFromTailBytes(bytes)
    }

    /**
     * Locates and parses a `moov` atom inside a tail slice (e.g. `Range: bytes=-524288`).
     */
    fun parseFromTailBytes(tailBytes: ByteArray): ParsedAudioTags {
        if (tailBytes.size < 16) return ParsedAudioTags()
        val moovBox = findMoovBoxInArbitrarySlice(tailBytes) ?: return ParsedAudioTags()
        val end = if (moovBox.boxSize == 0L) tailBytes.size else minOf(moovBox.boxEnd, tailBytes.size.toLong()).toInt()
        return parseMoovBytes(tailBytes, moovBox.payloadStart.toInt(), end)
    }

    /**
     * Parses a complete MP4/M4A buffer from offset 0 (useful for small streams or in-memory slices).
     */
    fun parseBuffer(bytes: ByteArray): ParsedAudioTags {
        if (bytes.size < 16) return ParsedAudioTags()
        var pos = 0
        while (pos + 8 <= bytes.size) {
            val box = readBoxHeader(bytes, pos, bytes.size, pos.toLong()) ?: break
            val end = if (box.boxSize == 0L) bytes.size else minOf(box.boxEnd, bytes.size.toLong()).toInt()
            if (box.type == "moov") {
                return parseMoovBytes(bytes, box.payloadStart.toInt(), end)
            }
            if (end <= pos) break
            pos = end
        }
        return parseFromTailBytes(bytes)
    }

    /**
     * Parses a local Android SAF `.m4a` / `.mp4` URI using a seekable [FileChannel] so `moov` at either
     * the head OR the tail of a large file is read directly without loading `mdat` into memory.
     */
    fun parseLocalUri(context: Context, uri: Uri): ParsedAudioTags {
        val channelResult = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).channel.use { channel ->
                    parseSeekableChannel(channel)
                }
            }
        }.getOrNull()
        if (channelResult != null && hasAnyUsefulData(channelResult)) {
            return channelResult
        }

        // Stream fallback if provider doesn't expose a seekable FD
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val raw = readUpTo(stream, MAX_MOOV_FETCH_BYTES.toInt())
                parseBuffer(raw)
            }
        }.getOrNull() ?: ParsedAudioTags()
    }

    private fun parseSeekableChannel(channel: FileChannel): ParsedAudioTags {
        val fileSize = channel.size()
        if (fileSize < 16L) return ParsedAudioTags()

        val headerBuf = ByteBuffer.allocate(16)
        var pos = 0L

        while (pos + 8L <= fileSize) {
            headerBuf.clear()
            headerBuf.limit(16.coerceAtMost((fileSize - pos).toInt()))
            val read = readChannelAt(channel, pos, headerBuf)
            if (read < 8) break

            val arr = headerBuf.array()
            val rawSize = readUInt32BE(arr, 0)
            val type = String(arr, 4, 4, Charsets.ISO_8859_1)
            val (headerSize, boxSize) = when (rawSize) {
                0L -> 8 to (fileSize - pos)
                1L -> {
                    if (read < 16) break
                    val large = readInt64BE(arr, 8)
                    if (large < 16L) break
                    16 to large
                }
                else -> {
                    if (rawSize < 8L) break
                    8 to rawSize
                }
            }

            if (type == "moov") {
                val payloadLen = (boxSize - headerSize).coerceAtMost(MAX_MOOV_FETCH_BYTES)
                if (payloadLen <= 0L) return ParsedAudioTags()
                val moovPayload = ByteArray(payloadLen.toInt())
                val bb = ByteBuffer.wrap(moovPayload)
                val got = readChannelAt(channel, pos + headerSize, bb)
                return if (got > 0) parseMoovBytes(moovPayload, 0, got) else ParsedAudioTags()
            }

            val nextPos = pos + boxSize
            if (nextPos <= pos) break
            pos = nextPos
        }

        return ParsedAudioTags()
    }

    private fun parseMoovBytes(raw: ByteArray, start: Int, end: Int): ParsedAudioTags {
        if (start < 0 || start >= end || end > raw.size) return ParsedAudioTags()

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

        fun parseMvhd(payloadStart: Int, payloadEnd: Int) {
            val len = payloadEnd - payloadStart
            if (len < 20) return
            val version = raw[payloadStart].toInt() and 0xFF
            val timescale: Long
            val duration: Long
            when (version) {
                0 -> {
                    timescale = readUInt32BE(raw, payloadStart + 12)
                    duration = readUInt32BE(raw, payloadStart + 16)
                }
                1 -> {
                    if (len < 32) return
                    timescale = readUInt32BE(raw, payloadStart + 20)
                    duration = readInt64BE(raw, payloadStart + 24)
                }
                else -> return
            }
            if (timescale > 0L && duration > 0L && duration != 0xFFFFFFFFL) {
                val computed = (duration * 1000L) / timescale
                if (computed in 1L..86_400_000L) { // sanity bound: <= 24h
                    durationMs = computed
                }
            }
        }

        fun walkIlst(ilstStart: Int, ilstEnd: Int) {
            var pos = ilstStart
            while (pos + 8 <= ilstEnd) {
                val itemBox = readBoxHeader(raw, pos, ilstEnd, pos.toLong()) ?: break
                val itemEnd = if (itemBox.boxSize == 0L) ilstEnd else minOf(itemBox.boxEnd, ilstEnd.toLong()).toInt()
                val itemPayloadStart = itemBox.payloadStart.toInt()
                val type = itemBox.type

                if (type == "----" && itemPayloadStart < itemEnd) {
                    val freeform = parseFreeformAtom(raw, itemPayloadStart, itemEnd)
                    if (freeform != null &&
                        freeform.first.equals("com.mona", ignoreCase = true) &&
                        freeform.second.equals("id", ignoreCase = true) &&
                        monaId == null
                    ) {
                        monaId = freeform.third
                    }
                } else if (type in ILST_TAG_TYPES && itemPayloadStart < itemEnd) {
                    val dataEntry = findDataAtom(raw, itemPayloadStart, itemEnd)
                    if (dataEntry != null) {
                        val (dataType, payload) = dataEntry
                        when (type) {
                            "\u00A9nam" -> if (title == null) {
                                title = decodeTextPayload(payload, dataType)
                            }
                            "\u00A9ART" -> if (artist == null) {
                                artist = decodeTextPayload(payload, dataType)
                            }
                            "aART" -> if (albumArtist == null) {
                                albumArtist = decodeTextPayload(payload, dataType)
                            }
                            "\u00A9alb" -> if (album == null) {
                                album = decodeTextPayload(payload, dataType)
                            }
                            "\u00A9day" -> if (year == null) {
                                val text = decodeTextPayload(payload, dataType)
                                year = text?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }
                            }
                            "\u00A9lyr" -> if (lyrics == null) {
                                lyrics = decodeTextPayload(payload, dataType)
                            }
                            "trkn" -> if (payload.size >= 4) {
                                if (trackNumber == null) {
                                    val trk = ((payload[2].toInt() and 0xFF) shl 8) or (payload[3].toInt() and 0xFF)
                                    if (trk in 1..9999) trackNumber = trk
                                }
                                if (trackTotal == null && payload.size >= 6) {
                                    val total = ((payload[4].toInt() and 0xFF) shl 8) or (payload[5].toInt() and 0xFF)
                                    if (total in 1..99) trackTotal = total
                                }
                            }
                            "covr" -> if (coverBytes == null && payload.size > 32 && payload.size <= MAX_MOOV_FETCH_BYTES) {
                                coverBytes = payload
                            }
                        }
                    }
                }

                if (itemEnd <= pos) break
                pos = itemEnd
            }
        }

        fun walkMeta(metaPayloadStart: Int, metaEnd: Int, depth: Int) {
            if (depth > 8 || metaPayloadStart >= metaEnd) return
            // Standard ISO-BMFF `meta` is a FullBox: skip 4 bytes (version + flags) before child boxes
            val fullBoxChildStart = metaPayloadStart + 4
            val childStart = when {
                fullBoxChildStart + 8 <= metaEnd && looksLikeValidChildBox(raw, fullBoxChildStart, metaEnd) -> fullBoxChildStart
                metaPayloadStart + 8 <= metaEnd && looksLikeValidChildBox(raw, metaPayloadStart, metaEnd) -> metaPayloadStart
                else -> fullBoxChildStart
            }
            var pos = childStart
            while (pos + 8 <= metaEnd) {
                val box = readBoxHeader(raw, pos, metaEnd, pos.toLong()) ?: break
                val boxEnd = if (box.boxSize == 0L) metaEnd else minOf(box.boxEnd, metaEnd.toLong()).toInt()
                if (box.type == "ilst") {
                    walkIlst(box.payloadStart.toInt(), boxEnd)
                }
                if (boxEnd <= pos) break
                pos = boxEnd
            }
        }

        fun walkContainer(containerStart: Int, containerEnd: Int, depth: Int) {
            if (depth > 8) return
            var pos = containerStart
            while (pos + 8 <= containerEnd) {
                val box = readBoxHeader(raw, pos, containerEnd, pos.toLong()) ?: break
                val boxEnd = if (box.boxSize == 0L) containerEnd else minOf(box.boxEnd, containerEnd.toLong()).toInt()
                val pStart = box.payloadStart.toInt()
                when (box.type) {
                    "mvhd" -> if (durationMs == 0L) parseMvhd(pStart, boxEnd)
                    "udta" -> walkContainer(pStart, boxEnd, depth + 1)
                    "meta" -> walkMeta(pStart, boxEnd, depth + 1)
                    "ilst" -> walkIlst(pStart, boxEnd)
                }
                if (boxEnd <= pos) break
                pos = boxEnd
            }
        }

        walkContainer(start, end, 0)

        val resolvedArtist = artist ?: albumArtist
        return ParsedAudioTags(
            title = title,
            artist = resolvedArtist,
            album = album,
            albumArtist = albumArtist ?: resolvedArtist,
            trackNumber = trackNumber,
            trackTotal = trackTotal,
            year = year,
            durationMs = durationMs,
            lyrics = lyrics,
            coverBytes = coverBytes,
            monaId = monaId,
        )
    }

    private fun parseFreeformAtom(raw: ByteArray, start: Int, end: Int): Triple<String, String, String>? {
        var mean: String? = null
        var name: String? = null
        var value: String? = null
        var pos = start
        while (pos + 8 <= end) {
            val box = readBoxHeader(raw, pos, end, pos.toLong()) ?: break
            val boxEnd = if (box.boxSize == 0L) end else minOf(box.boxEnd, end.toLong()).toInt()
            val payloadStart = box.payloadStart.toInt()
            when (box.type) {
                "mean" -> {
                    val strStart = payloadStart + 4 // 4-byte version + flags FullBox header
                    if (strStart < boxEnd) {
                        mean = String(raw, strStart, boxEnd - strStart, Charsets.UTF_8)
                            .trim('\u0000', ' ', '\t', '\r', '\n')
                    }
                }
                "name" -> {
                    val strStart = payloadStart + 4 // 4-byte version + flags FullBox header
                    if (strStart < boxEnd) {
                        name = String(raw, strStart, boxEnd - strStart, Charsets.UTF_8)
                            .trim('\u0000', ' ', '\t', '\r', '\n')
                    }
                }
                "data" -> {
                    val valueStart = payloadStart + 8 // 4-byte dataType + 4-byte locale
                    if (valueStart < boxEnd) {
                        val dataType = readUInt32BE(raw, payloadStart).toInt()
                        value = decodeTextPayload(raw.copyOfRange(valueStart, boxEnd), dataType)
                    }
                }
            }
            if (boxEnd <= pos) break
            pos = boxEnd
        }
        val m = mean ?: return null
        val n = name ?: return null
        val v = value ?: return null
        return Triple(m, n, v)
    }

    private fun findDataAtom(raw: ByteArray, start: Int, end: Int): Pair<Int, ByteArray>? {
        var pos = start
        while (pos + 8 <= end) {
            val box = readBoxHeader(raw, pos, end, pos.toLong()) ?: break
            val boxEnd = if (box.boxSize == 0L) end else minOf(box.boxEnd, end.toLong()).toInt()
            if (box.type == "data") {
                val dataHeaderStart = box.payloadStart.toInt()
                // Skip 8 bytes inside `data` box: 4 bytes dataType + 4 bytes locale
                val valueStart = dataHeaderStart + 8
                if (valueStart < boxEnd) {
                    val dataType = readUInt32BE(raw, dataHeaderStart).toInt()
                    val payload = raw.copyOfRange(valueStart, boxEnd)
                    return dataType to payload
                }
            }
            if (boxEnd <= pos) break
            pos = boxEnd
        }
        return null
    }

    private fun decodeTextPayload(bytes: ByteArray, dataType: Int): String? {
        if (bytes.isEmpty()) return null
        val charset: Charset = when (dataType) {
            2 -> Charsets.UTF_16BE
            else -> Charsets.UTF_8
        }
        return String(bytes, charset)
            .trim('\u0000', ' ', '\t', '\r', '\n')
            .takeIf { it.isNotBlank() }
    }

    private fun findMoovBoxInArbitrarySlice(slice: ByteArray): BoxHeader? {
        // Scan for ASCII 'm','o','o','v' at index i >= 4 where a valid box size precedes it
        for (i in 4..(slice.size - 12)) {
            if (slice[i] != 'm'.code.toByte() ||
                slice[i + 1] != 'o'.code.toByte() ||
                slice[i + 2] != 'o'.code.toByte() ||
                slice[i + 3] != 'v'.code.toByte()
            ) {
                continue
            }
            val boxOffset = i - 4
            val box = readBoxHeader(slice, boxOffset, slice.size, boxOffset.toLong()) ?: continue
            val childPos = box.payloadStart.toInt()
            if (childPos + 8 <= slice.size) {
                val childType = String(slice, childPos + 4, 4, Charsets.ISO_8859_1)
                if (childType in KNOWN_MOOV_CHILD_BOXES) {
                    return box
                }
            }
        }
        return null
    }

    private fun looksLikeMp4Container(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val firstBox = readBoxHeader(bytes, 0, bytes.size, 0L) ?: return false
        return firstBox.type in KNOWN_TOP_LEVEL_BOXES
    }

    private fun looksLikeValidChildBox(raw: ByteArray, pos: Int, end: Int): Boolean {
        val box = readBoxHeader(raw, pos, end, pos.toLong()) ?: return false
        return box.type.all { ch -> ch.code in 0x20..0x7E || ch == '\u00A9' } &&
            (box.boxSize == 0L || box.boxEnd <= end.toLong())
    }

    private fun readBoxHeader(raw: ByteArray, offset: Int, limit: Int, absoluteOffset: Long): BoxHeader? {
        if (offset < 0 || offset + 8 > limit) return null
        val size32 = readUInt32BE(raw, offset)
        val type = String(raw, offset + 4, 4, Charsets.ISO_8859_1)
        return when (size32) {
            0L -> BoxHeader(offset = absoluteOffset, headerSize = 8, boxSize = 0L, type = type)
            1L -> {
                if (offset + 16 > limit) return null
                val largeSize = readInt64BE(raw, offset + 8)
                if (largeSize < 16L) return null
                BoxHeader(offset = absoluteOffset, headerSize = 16, boxSize = largeSize, type = type)
            }
            else -> {
                if (size32 < 8L) return null
                BoxHeader(offset = absoluteOffset, headerSize = 8, boxSize = size32, type = type)
            }
        }
    }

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

    private fun readUpTo(stream: InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var remaining = maxBytes
        while (remaining > 0) {
            val n = stream.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun hasAnyUsefulData(tags: ParsedAudioTags): Boolean =
        !tags.title.isNullOrBlank() ||
            !tags.artist.isNullOrBlank() ||
            tags.durationMs > 0L ||
            tags.coverBytes != null ||
            !tags.lyrics.isNullOrBlank() ||
            !tags.monaId.isNullOrBlank()

    private fun readUInt32BE(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFFL) shl 24) or
            ((b[o + 1].toLong() and 0xFFL) shl 16) or
            ((b[o + 2].toLong() and 0xFFL) shl 8) or
            (b[o + 3].toLong() and 0xFFL)

    private fun readInt64BE(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFFL) shl 56) or
            ((b[o + 1].toLong() and 0xFFL) shl 48) or
            ((b[o + 2].toLong() and 0xFFL) shl 40) or
            ((b[o + 3].toLong() and 0xFFL) shl 32) or
            ((b[o + 4].toLong() and 0xFFL) shl 24) or
            ((b[o + 5].toLong() and 0xFFL) shl 16) or
            ((b[o + 6].toLong() and 0xFFL) shl 8) or
            (b[o + 7].toLong() and 0xFFL)

    private val ILST_TAG_TYPES = setOf(
        "\u00A9nam", "\u00A9ART", "aART", "\u00A9alb", "\u00A9day", "trkn", "\u00A9lyr", "covr",
    )
}
