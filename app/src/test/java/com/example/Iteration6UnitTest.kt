package com.example

import com.example.data.drive.GoogleDriveShareManager
import com.example.data.importer.AudioMetadataParser
import com.example.data.importer.Mp4AtomMetadataParser
import com.example.data.metadata.parseTrackArtists
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Iteration6UnitTest {

    @Test
    fun artistParser_splitsCommaAndDeduplicatesCaseInsensitively() {
        assertEquals(
            listOf("FEDUK", "OG Buda"),
            parseTrackArtists("FEDUK, OG Buda"),
        )
        assertEquals(
            listOf("OG Buda", "FEDUK"),
            parseTrackArtists("OG Buda, og buda, FEDUK"),
        )
    }

    @Test
    fun artistParser_preservesCompoundWhitelistedNames() {
        assertEquals(
            listOf("Tyler, The Creator", "Kali Uchis"),
            parseTrackArtists("Tyler, The Creator, Kali Uchis"),
        )
        assertEquals(
            listOf("Earth, Wind & Fire"),
            parseTrackArtists("Earth, Wind & Fire"),
        )
        assertEquals(
            listOf("Simon & Garfunkel"),
            parseTrackArtists("Simon & Garfunkel"),
        )
        assertEquals(
            listOf("Florence + The Machine", "Dizzee Rascal"),
            parseTrackArtists("Florence + The Machine, Dizzee Rascal"),
        )
        assertEquals(
            listOf("Hall & Oates"),
            parseTrackArtists("Hall & Oates"),
        )
        assertEquals(
            listOf("Blood, Sweat & Tears"),
            parseTrackArtists("Blood, Sweat & Tears"),
        )
        assertEquals(
            listOf("Crosby, Stills & Nash"),
            parseTrackArtists("Crosby, Stills & Nash"),
        )
    }

    @Test
    fun artistParser_handlesFeatBracketsDelimitersAndAmpersand() {
        assertEquals(
            listOf("Kanye West", "Kid Cudi", "Pusha T"),
            parseTrackArtists("Kanye West (feat. Kid Cudi, Pusha T)"),
        )
        assertEquals(
            listOf("LSP", "Pharaoh"),
            parseTrackArtists("LSP [ft. Pharaoh]"),
        )
        assertEquals(
            listOf("Artist A", "Artist B", "Artist C"),
            parseTrackArtists("Artist A; Artist B / Artist C"),
        )
        assertEquals(
            listOf("Artist X", "Artist Y", "Artist Z"),
            parseTrackArtists("Artist X × Artist Y + Artist Z"),
        )
        assertEquals(
            listOf("Chase & Status"),
            parseTrackArtists("Chase & Status"),
        )
        assertEquals(
            listOf("Unknown Artist"),
            parseTrackArtists("   "),
        )
    }

    @Test
    fun mp4Parser_extractsMonaIdFreeformAtomAndCoreTags() {
        val monaUuid = "7e9c1b22-4a81-4f3b-9a05-88c1b2d3e4f5"

        val titleAtom = mp4Box(
            "\u00A9nam",
            mp4DataBox(1, "Night Drive".toByteArray(Charsets.UTF_8)),
        )
        val artistAtom = mp4Box(
            "\u00A9ART",
            mp4DataBox(1, "FEDUK, OG Buda".toByteArray(Charsets.UTF_8)),
        )
        val meanAtom = mp4Box("mean", ByteArray(4) + "com.mona".toByteArray(Charsets.UTF_8))
        val nameAtom = mp4Box("name", ByteArray(4) + "id".toByteArray(Charsets.UTF_8))
        val dataAtom = mp4DataBox(1, monaUuid.toByteArray(Charsets.UTF_8))
        val freeformAtom = mp4Box("----", meanAtom + nameAtom + dataAtom)

        val ilst = mp4Box("ilst", titleAtom + artistAtom + freeformAtom)
        val meta = mp4Box("meta", ByteArray(4) + ilst)
        val udta = mp4Box("udta", meta)
        val moov = mp4Box("moov", udta)
        val ftyp = mp4Box("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1) + ByteArray(8))

        val parsed = Mp4AtomMetadataParser.parseBuffer(ftyp + moov)
        assertEquals("Night Drive", parsed.title)
        assertEquals("FEDUK, OG Buda", parsed.artist)
        assertEquals(monaUuid, parsed.monaId)
    }

    @Test
    fun id3Parser_extractsTxxxMonaId() {
        val monaUuid = "a1b2c3d4-e5f6-4789-8012-3456789abcde"
        val txxxPayload = ByteArrayOutputStream().apply {
            write(0x03) // UTF-8
            write("MONA_ID".toByteArray(Charsets.UTF_8))
            write(0x00)
            write(monaUuid.toByteArray(Charsets.UTF_8))
        }.toByteArray()

        val frameHeader = ByteBuffer.allocate(10).order(ByteOrder.BIG_ENDIAN).apply {
            put("TXXX".toByteArray(Charsets.ISO_8859_1))
            putInt(txxxPayload.size)
            putShort(0)
        }.array()

        val body = frameHeader + txxxPayload
        val tagSize = body.size
        val id3Header = byteArrayOf(
            'I'.code.toByte(),
            'D'.code.toByte(),
            '3'.code.toByte(),
            3, // ID3v2.3
            0,
            0,
            ((tagSize shr 21) and 0x7F).toByte(),
            ((tagSize shr 14) and 0x7F).toByte(),
            ((tagSize shr 7) and 0x7F).toByte(),
            (tagSize and 0x7F).toByte(),
        )

        val parsed = AudioMetadataParser.parseId3v2Bytes(id3Header + body)
        assertEquals(monaUuid, parsed.monaId)
    }

    @Test
    fun shareManager_parsesDeepLinksWebLinksAndRejectsInvalidIds() {
        val validId = "1A2b3C4d5E6f7G8h9I0jKlMnOp"
        assertEquals(
            validId,
            GoogleDriveShareManager.parseShareManifestId("mona://share?manifest=$validId"),
        )
        assertEquals(
            validId,
            GoogleDriveShareManager.parseShareManifestId("https://ookutoimasu.github.io/mona/share?id=$validId"),
        )
        assertEquals(
            validId,
            GoogleDriveShareManager.parseShareManifestId(
                "Shared Playlist: Late Night\nOpen in Mona: mona://share?manifest=$validId\nWeb link: https://ookutoimasu.github.io/mona/share?id=$validId",
            ),
        )
        assertNull(GoogleDriveShareManager.parseShareManifestId("mona://share?manifest=../../etc/passwd"))
        assertNull(GoogleDriveShareManager.parseShareManifestId("https://example.com/share?id=short"))
        assertNull(GoogleDriveShareManager.parseShareManifestId(""))
    }

    @Test
    fun shareManager_sanitizesPathSegmentsAndFileNames() {
        assertEquals(
            "Unknown Artist",
            GoogleDriveShareManager.sanitizePathSegment("../..", "Unknown Artist"),
        )
        assertEquals(
            "01 - Track_Name.m4a",
            GoogleDriveShareManager.sanitizeFileName("01 - Track/Name.m4a"),
        )
    }

    private fun mp4Box(type: String, payload: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        require(typeBytes.size == 4)
        return ByteBuffer.allocate(8 + payload.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(8 + payload.size)
            .put(typeBytes)
            .put(payload)
            .array()
    }

    private fun mp4DataBox(dataType: Int, value: ByteArray): ByteArray {
        val payload = ByteBuffer.allocate(8 + value.size)
            .order(ByteOrder.BIG_ENDIAN)
            .putInt(dataType)
            .putInt(0)
            .put(value)
            .array()
        return mp4Box("data", payload)
    }
}
