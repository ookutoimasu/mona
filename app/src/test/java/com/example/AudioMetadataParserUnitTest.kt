package com.example

import com.example.data.importer.AudioMetadataParser
import com.example.data.importer.Mp4AtomMetadataParser
import com.example.data.importer.Mp4RangePlan
import com.example.data.importer.OggAudioCodec
import com.example.data.importer.OggWavMetadataParser
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioMetadataParserUnitTest {

    @Test
    fun m4a_moov_at_head_extracts_all_tags_duration_lyrics_and_cover() {
        val fakeJpeg = ByteArray(64) { (it + 1).toByte() }
        val moov = buildSampleMoovAtom(
            timescale = 44_100,
            durationUnits = 44_100L * 141L, // 141s = 141_000ms
            title = "What A Wonderful World",
            artist = "Louis Armstrong",
            album = "Wonderful World",
            year = "1967-10-18",
            trackNum = 3,
            lyrics = "[00:08.50]I see trees of green",
            cover = fakeJpeg,
        )
        val ftyp = box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A isom".toByteArray(Charsets.ISO_8859_1))
        val mdat = box("mdat", ByteArray(128))
        val file = concat(ftyp, moov, mdat)

        val plan = Mp4AtomMetadataParser.inspectAndParsePrefix(file, file.size.toLong())
        assertTrue("Expected Parsed plan, got $plan", plan is Mp4RangePlan.Parsed)
        val tags = (plan as Mp4RangePlan.Parsed).tags
        assertEquals("What A Wonderful World", tags.title)
        assertEquals("Louis Armstrong", tags.artist)
        assertEquals("Wonderful World", tags.album)
        assertEquals(1967, tags.year)
        assertEquals(3, tags.trackNumber)
        assertEquals(141_000L, tags.durationMs)
        assertEquals("[00:08.50]I see trees of green", tags.lyrics)
        assertArrayEquals(fakeJpeg, tags.coverBytes)
    }

    @Test
    fun m4a_mdat_before_moov_plans_exact_range_and_tail_parser_succeeds() {
        val moov = buildSampleMoovAtom(
            timescale = 48_000,
            durationUnits = 48_000L * 200L,
            title = "Nightcall",
            artist = "Kavinsky",
            album = "OutRun",
            year = "2013",
            trackNum = 1,
            lyrics = "I'm giving you a night call",
            cover = null,
        )
        val ftyp = box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A isom".toByteArray(Charsets.ISO_8859_1))
        val simulatedMdatSize = 2_000_000L
        val mdatHeader = largeBoxHeader("mdat", simulatedMdatSize)
        val prefix = concat(ftyp, mdatHeader, ByteArray(1024))
        val totalFileSize = ftyp.size.toLong() + simulatedMdatSize + moov.size.toLong()

        val plan = Mp4AtomMetadataParser.inspectAndParsePrefix(prefix, totalFileSize)
        assertTrue("Expected FetchExactRange after mdat, got $plan", plan is Mp4RangePlan.FetchExactRange)
        val range = plan as Mp4RangePlan.FetchExactRange
        assertEquals(ftyp.size.toLong() + simulatedMdatSize, range.startByte)
        assertEquals(totalFileSize - 1L, range.endByte)

        // Verify tail scanning finds moov even with arbitrary mdat garbage in front
        val tailSlice = concat(ByteArray(333) { 0x5A }, moov)
        val parsedTail = Mp4AtomMetadataParser.parseFromTailBytes(tailSlice)
        assertEquals("Nightcall", parsedTail.title)
        assertEquals("Kavinsky", parsedTail.artist)
        assertEquals(200_000L, parsedTail.durationMs)
    }

    @Test
    fun m4a_oversized_moov_beyond_prefix_requests_exact_moov_range() {
        val ftyp = box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A isom".toByteArray(Charsets.ISO_8859_1))
        val moovTotalSize = 1_500_000L
        val moovHdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(moovTotalSize.toInt())
            .put("moov".toByteArray(Charsets.ISO_8859_1))
            .array()
        val prefix = concat(ftyp, moovHdr, ByteArray(4096))
        val plan = Mp4AtomMetadataParser.inspectAndParsePrefix(prefix, 5_000_000L)
        assertTrue("Expected FetchExactRange, got $plan", plan is Mp4RangePlan.FetchExactRange)
        val range = plan as Mp4RangePlan.FetchExactRange
        assertEquals(ftyp.size.toLong(), range.startByte)
        assertEquals(ftyp.size.toLong() + moovTotalSize - 1L, range.endByte)
    }

    @Test
    fun filename_fallback_strips_leading_4_digit_track_number_only() {
        val (artist1, title1) = AudioMetadataParser.parseFileNameMetadata(
            "0001 - Louis Armstrong - What A Wonderful World.m4a",
        )
        assertEquals("Louis Armstrong", artist1)
        assertEquals("What A Wonderful World", title1)

        val (artist2, title2) = AudioMetadataParser.parseFileNameMetadata(
            "21 Savage - Bank Account.m4a",
        )
        assertEquals("21 Savage", artist2)
        assertEquals("Bank Account", title2)

        assertTrue(AudioMetadataParser.isNumericOnlyArtist("0001"))
        assertTrue(!AudioMetadataParser.isNumericOnlyArtist("21 Savage"))
    }

    @Test
    fun ogg_opus_parses_comments_and_granule_duration() {
        val opusHead = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray(Charsets.US_ASCII))
            .put(1) // version
            .put(2) // channels
            .putShort(312) // preSkip
            .putInt(48_000)
            .putShort(0)
            .put(0)
            .array()

        val opusTags = buildOpusTagsPacket(
            listOf(
                "TITLE=Instant Crush",
                "ARTIST=Daft Punk",
                "ALBUM=Random Access Memories",
                "DATE=2013",
                "TRACKNUMBER=5/13",
                "LYRICS=I didn't want to be the one to forget",
            ),
        )

        val page0 = buildOggPage(headerType = 0x02, granule = 0L, payload = opusHead)
        val page1 = buildOggPage(headerType = 0x00, granule = 0L, payload = opusTags)
        val tailGranule = 312L + 48_000L * 337L // 337 seconds
        val pageEnd = buildOggPage(headerType = 0x04, granule = tailGranule, payload = ByteArray(16))

        val prefixRes = OggWavMetadataParser.parseOggPrefix(concat(page0, page1))
        assertEquals(OggAudioCodec.OPUS, prefixRes.codec)
        assertTrue(prefixRes.needsTailDuration)
        assertEquals("Instant Crush", prefixRes.tags.title)
        assertEquals("Daft Punk", prefixRes.tags.artist)
        assertEquals("Random Access Memories", prefixRes.tags.album)
        assertEquals(2013, prefixRes.tags.year)
        assertEquals(5, prefixRes.tags.trackNumber)
        assertEquals("I didn't want to be the one to forget", prefixRes.tags.lyrics)

        val tailDur = OggWavMetadataParser.computeOggDurationFromTail(
            tailBytes = concat(ByteArray(25) { 0x11 }, pageEnd),
            codec = prefixRes.codec,
            sampleRate = prefixRes.sampleRate,
            preSkip = prefixRes.preSkip,
        )
        assertEquals(337_000L, tailDur)
    }

    @Test
    fun wav_parses_fmt_data_duration_and_list_info_tags() {
        val fmtPayload = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(1) // PCM
            .putShort(2) // stereo
            .putInt(44_100) // sampleRate
            .putInt(176_400) // byteRate = 44100 * 2 * 2
            .putShort(4) // blockAlign
            .putShort(16) // bitsPerSample
            .array()
        val fmtChunk = riffChunk("fmt ", fmtPayload)
        val infoPayload = concat(
            "INFO".toByteArray(Charsets.US_ASCII),
            riffChunk("INAM", "Take Five\u0000".toByteArray(Charsets.UTF_8)),
            riffChunk("IART", "Dave Brubeck\u0000".toByteArray(Charsets.UTF_8)),
            riffChunk("IPRD", "Time Out\u0000".toByteArray(Charsets.UTF_8)),
            riffChunk("ICRD", "1959\u0000".toByteArray(Charsets.UTF_8)),
        )
        val listChunk = riffChunk("LIST", infoPayload)
        // data chunk claiming 176_400 * 324 bytes (324 seconds)
        val dataHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .put("data".toByteArray(Charsets.US_ASCII))
            .putInt(176_400 * 324)
            .array()
        val body = concat("WAVE".toByteArray(Charsets.US_ASCII), fmtChunk, listChunk, dataHeader, ByteArray(32))
        val wav = riffChunk("RIFF", body)

        val tags = OggWavMetadataParser.parseWavBytes(wav, AudioMetadataParser::parseId3v2Bytes)
        assertEquals("Take Five", tags.title)
        assertEquals("Dave Brubeck", tags.artist)
        assertEquals("Time Out", tags.album)
        assertEquals(1959, tags.year)
        assertEquals(324_000L, tags.durationMs)
    }

    // --- Helpers ---

    private fun buildSampleMoovAtom(
        timescale: Int,
        durationUnits: Long,
        title: String,
        artist: String,
        album: String,
        year: String,
        trackNum: Int,
        lyrics: String,
        cover: ByteArray?,
    ): ByteArray {
        val mvhdPayload = ByteBuffer.allocate(24).order(ByteOrder.BIG_ENDIAN)
            .putInt(0) // version 0 + flags
            .putInt(0) // creation
            .putInt(0) // modification
            .putInt(timescale)
            .putInt(durationUnits.toInt())
            .putInt(0)
            .array()
        val mvhd = box("mvhd", mvhdPayload)

        val items = mutableListOf<ByteArray>()
        items.add(ilstTextItem("\u00A9nam", title))
        items.add(ilstTextItem("\u00A9ART", artist))
        items.add(ilstTextItem("\u00A9alb", album))
        items.add(ilstTextItem("\u00A9day", year))
        items.add(ilstTextItem("\u00A9lyr", lyrics))
        val trknPayload = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putShort(0).putShort(trackNum.toShort()).putShort(12).putShort(0).array()
        items.add(box("trkn", dataAtom(0, trknPayload)))
        if (cover != null) {
            items.add(box("covr", dataAtom(13, cover)))
        }

        val ilst = box("ilst", concat(*items.toTypedArray()))
        val meta = box("meta", concat(ByteArray(4), ilst)) // 4-byte version+flags!
        val udta = box("udta", meta)
        return box("moov", concat(mvhd, udta))
    }

    private fun ilstTextItem(type: String, value: String): ByteArray =
        box(type, dataAtom(1, value.toByteArray(Charsets.UTF_8)))

    private fun dataAtom(dataType: Int, value: ByteArray): ByteArray {
        val hdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
            .putInt(dataType)
            .putInt(0) // locale
            .array()
        return box("data", concat(hdr, value))
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val size = 8 + payload.size
        val out = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(size)
        out.put(type.toByteArray(Charsets.ISO_8859_1), 0, 4)
        out.put(payload)
        return out.array()
    }

    private fun largeBoxHeader(type: String, totalSize: Long): ByteArray =
        ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
            .putInt(1)
            .put(type.toByteArray(Charsets.ISO_8859_1), 0, 4)
            .putLong(totalSize)
            .array()

    private fun buildOpusTagsPacket(comments: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("OpusTags".toByteArray(Charsets.US_ASCII))
        val vendor = "MonaTest".toByteArray(Charsets.UTF_8)
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(vendor.size).array())
        out.write(vendor)
        out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(comments.size).array())
        for (c in comments) {
            val cb = c.toByteArray(Charsets.UTF_8)
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(cb.size).array())
            out.write(cb)
        }
        return out.toByteArray()
    }

    private fun buildOggPage(headerType: Int, granule: Long, payload: ByteArray): ByteArray {
        val segs = mutableListOf<Byte>()
        var rem = payload.size
        while (rem >= 255) {
            segs.add(255.toByte())
            rem -= 255
        }
        segs.add(rem.toByte())
        val out = ByteBuffer.allocate(27 + segs.size + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        out.put("OggS".toByteArray(Charsets.US_ASCII))
        out.put(0) // version
        out.put(headerType.toByte())
        out.putLong(granule)
        out.putInt(1) // serial
        out.putInt(0) // page seq
        out.putInt(0) // crc
        out.put(segs.size.toByte())
        segs.forEach { out.put(it) }
        out.put(payload)
        return out.array()
    }

    private fun riffChunk(id: String, payload: ByteArray): ByteArray {
        val pad = payload.size and 1
        val out = ByteBuffer.allocate(8 + payload.size + pad).order(ByteOrder.LITTLE_ENDIAN)
        out.put(id.toByteArray(Charsets.US_ASCII), 0, 4)
        out.putInt(payload.size)
        out.put(payload)
        if (pad == 1) out.put(0)
        return out.array()
    }

    private fun concat(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }
}
