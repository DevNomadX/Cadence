package com.example

import androidx.compose.ui.graphics.Color
import com.example.data.lyrics.EmbeddedLyricsExtractor
import com.example.data.lyrics.LyricsParser
import com.example.data.lyrics.OfflineLyricsLoader
import com.example.ui.components.buildWordSyncedAnnotatedString
import com.example.ui.components.findActiveLyricLineIndex
import com.example.ui.components.isRtlText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class LyricsEngineTest {

    @Test
    fun `parses Arabic Enhanced LRC word-by-word timestamps without leaking raw tags or vocal prefixes`() {
        val raw = """
            [ti:رياح الحياة]
            [00:03.72] v1: <00:03.729>يا<00:04.525> تهبي <00:04.812>رياح<00:05.244> الحياة<>
            [00:07.10] bg: <00:07.150>آه <00:07.900>يا ليلي<00:08.600>
        """.trimIndent()

        val parsed = LyricsParser.parse(raw, trackId = "ar-1", sourceOrigin = "Embedded")

        assertTrue(parsed.isSynced)
        assertTrue(parsed.isWordSynced)
        assertEquals("Word-synced • Embedded", parsed.sourceLabel)
        assertEquals(2, parsed.lines.size)

        val line0 = parsed.lines[0]
        assertEquals(3_720L, line0.timestampMs)
        assertEquals("v1", line0.vocalAgent)
        assertFalse(line0.isBackgroundVocal)
        assertEquals("يا تهبي رياح الحياة", line0.text)
        assertFalse(line0.text.contains("<"))
        assertFalse(line0.text.contains(">"))
        assertFalse(line0.text.contains("v1:"))

        assertEquals(4, line0.words.size)
        assertEquals(3_729L, line0.words[0].startTimeMs)
        assertEquals(4_525L, line0.words[0].endTimeMs)
        assertEquals(4_525L, line0.words[1].startTimeMs)
        assertEquals(4_812L, line0.words[1].endTimeMs)
        assertEquals(4_812L, line0.words[2].startTimeMs)
        assertEquals(5_244L, line0.words[2].endTimeMs)
        assertEquals(5_244L, line0.words[3].startTimeMs)
        // Exact spacing preservation when joined into a single AnnotatedString
        assertEquals("يا تهبي رياح الحياة", line0.words.joinToString("") { it.text })

        val line1 = parsed.lines[1]
        assertEquals(7_100L, line1.timestampMs)
        assertTrue(line1.isBackgroundVocal)
        assertEquals("bg", line1.vocalAgent)
        assertEquals("آه يا ليلي", line1.text)
        assertEquals(2, line1.words.size)
        assertEquals(7_150L, line1.words[0].startTimeMs)
        assertEquals(7_900L, line1.words[1].startTimeMs)
        assertEquals(8_600L, line1.words[1].endTimeMs)
    }

    @Test
    fun `applies global offset tag to both line and word timestamps with zero floor`() {
        val raw = """
            [offset:-500]
            [00:00.30] <00:00.350>Early <00:00.900>bird
            [00:05.00] <00:05.100>Second <00:05.600>line
        """.trimIndent()

        val parsed = LyricsParser.parse(raw, trackId = "off-1", sourceOrigin = ".elrc")
        assertEquals(2, parsed.lines.size)
        assertEquals(0L, parsed.lines[0].timestampMs)
        assertEquals(0L, parsed.lines[0].words[0].startTimeMs)
        assertEquals(400L, parsed.lines[0].words[1].startTimeMs)

        assertEquals(4_500L, parsed.lines[1].timestampMs)
        assertEquals(4_600L, parsed.lines[1].words[0].startTimeMs)
        assertEquals(5_100L, parsed.lines[1].words[1].startTimeMs)
    }

    @Test
    fun `expands multi-timestamp lines and parses bracketed background vocals and hh mm ss`() {
        val raw = """
            [00:10.00][01:02.50] <00:10.100>Shine <00:10.600>bright
            [00:20.00] [bg: <00:20.050>ooh <00:20.500>yeah<>]
            [01:05:12.345] Long mix line
        """.trimIndent()

        val parsed = LyricsParser.parse(raw, trackId = "multi-1", sourceOrigin = ".lrc")
        assertEquals(4, parsed.lines.size)

        // Sorted chronologically: 10s, 20s, 62.5s, 3912.345s
        assertEquals(10_000L, parsed.lines[0].timestampMs)
        assertEquals(10_100L, parsed.lines[0].words[0].startTimeMs)

        assertEquals(20_000L, parsed.lines[1].timestampMs)
        assertTrue(parsed.lines[1].isBackgroundVocal)
        assertEquals("ooh yeah", parsed.lines[1].text)
        assertEquals(2, parsed.lines[1].words.size)

        assertEquals(62_500L, parsed.lines[2].timestampMs)
        // Shifted by +52_500ms from first timestamp
        assertEquals(62_600L, parsed.lines[2].words[0].startTimeMs)
        assertEquals(63_100L, parsed.lines[2].words[1].startTimeMs)

        assertEquals(3_912_345L, parsed.lines[3].timestampMs)
        assertEquals("Long mix line", parsed.lines[3].text)
    }

    @Test
    fun `sanitizes malformed inline angle tags and preserves plain lyric paragraphs`() {
        val rawPlain = """
            v1: First verse line <>
            Second verse line <00:>

            Third line after blank break
        """.trimIndent()

        val parsed = LyricsParser.parse(rawPlain, trackId = "plain-1", sourceOrigin = "Embedded")
        assertFalse(parsed.isSynced)
        assertFalse(parsed.isWordSynced)
        assertEquals("Embedded", parsed.sourceLabel)
        assertEquals(4, parsed.lines.size)
        assertEquals("First verse line", parsed.lines[0].text)
        assertEquals("Second verse line", parsed.lines[1].text)
        assertEquals("", parsed.lines[2].text)
        assertEquals("Third line after blank break", parsed.lines[3].text)
    }

    @Test
    fun `extracts FLAC Vorbis Comment lyrics even after a 600KB PICTURE block`() {
        val lyrics = "[00:03.72] v1: <00:03.729>يا<00:04.525> تهبي <00:04.812>رياح<00:05.244> الحياة<>"
        val flacBytes = buildFlacWithLargePictureAndVorbisLyrics(
            pictureSizeBytes = 600 * 1024,
            commentKey = "LYRICS",
            commentValue = lyrics
        )

        val extracted = EmbeddedLyricsExtractor.extractFromBytes(flacBytes)
        assertNotNull(extracted)
        assertEquals(lyrics, extracted!!.rawText)
        val parsed = LyricsParser.parse(extracted.rawText!!, "flac-1", extracted.sourceOrigin)
        assertTrue(parsed.isWordSynced)
        assertEquals("يا تهبي رياح الحياة", parsed.lines.first().text)
    }

    @Test
    fun `extracts Ogg Opus and Ogg Vorbis multi-comment lyrics`() {
        val opusLyrics = "[00:01.00] <00:01.050>Opus <00:01.500>synced<>"
        val opusBytes = buildOggFile(
            headPacket = "OpusHead".toByteArray(Charsets.US_ASCII) + ByteArray(11),
            tagsPacket = "OpusTags".toByteArray(Charsets.US_ASCII) + buildVorbisCommentPayload("UNSYNCEDLYRICS", opusLyrics)
        )
        val opusExtracted = EmbeddedLyricsExtractor.extractFromBytes(opusBytes)
        assertNotNull(opusExtracted)
        assertEquals(opusLyrics, opusExtracted!!.rawText)

        val vorbisLyrics = "[00:02.00] Vorbis line"
        val vorbisBytes = buildOggFile(
            headPacket = byteArrayOf(0x01) + "vorbis".toByteArray(Charsets.US_ASCII) + ByteArray(23),
            tagsPacket = byteArrayOf(0x03) + "vorbis".toByteArray(Charsets.US_ASCII) +
                buildVorbisCommentPayload("LYRICS", vorbisLyrics)
        )
        val vorbisExtracted = EmbeddedLyricsExtractor.extractFromBytes(vorbisBytes)
        assertNotNull(vorbisExtracted)
        assertEquals(vorbisLyrics, vorbisExtracted!!.rawText)
    }

    @Test
    fun `extracts ID3v2_3 USLT UTF-16LE Arabic lyrics placed after a 600KB APIC frame`() {
        val arabicLyrics = "[00:03.72] <00:03.729>يا<00:04.525> تهبي"
        val apicFrame = buildId3v23Frame("APIC", ByteArray(600 * 1024) { 0x42 })
        val usltPayload = ByteArrayOutputStream().apply {
            write(1) // UTF-16 with BOM
            write("ara".toByteArray(Charsets.US_ASCII))
            // Empty UTF-16LE BOM description + double null terminator
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00))
            // Lyrics body UTF-16LE with BOM
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte()))
            write(arabicLyrics.toByteArray(Charsets.UTF_16LE))
        }.toByteArray()
        val usltFrame = buildId3v23Frame("USLT", usltPayload)
        val mp3Bytes = buildId3v2Tag(majorVersion = 3, frames = apicFrame + usltFrame)

        val extracted = EmbeddedLyricsExtractor.extractFromBytes(mp3Bytes)
        assertNotNull(extracted)
        assertEquals(arabicLyrics, extracted!!.rawText)
    }

    @Test
    fun `extracts ID3v2_4 USLT with extended header and ID3v2_3 TXXX LYRICS frame`() {
        val lyrics = "[00:05.00] Extended header UTF-8 line"
        val usltPayload = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("xxx".toByteArray(Charsets.US_ASCII))
            write(0) // empty description terminator
            write(lyrics.toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val usltFrame = buildId3v24Frame("USLT", usltPayload)
        val extHeader = byteArrayOf(0x00, 0x00, 0x00, 0x06, 0x01, 0x00) // synchsafe size = 6
        val v24Bytes = buildId3v2Tag(
            majorVersion = 4,
            flags = 0x40, // extended header flag
            frames = extHeader + usltFrame
        )
        val v24Result = EmbeddedLyricsExtractor.extractFromBytes(v24Bytes)
        assertNotNull(v24Result)
        assertEquals(lyrics, v24Result!!.rawText)

        // TXXX with description "LYRICS"
        val txxxLyrics = "[00:08.50] From TXXX frame"
        val txxxPayload = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("LYRICS".toByteArray(Charsets.UTF_8))
            write(0)
            write(txxxLyrics.toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val txxxBytes = buildId3v2Tag(majorVersion = 3, frames = buildId3v23Frame("TXXX", txxxPayload))
        val txxxResult = EmbeddedLyricsExtractor.extractFromBytes(txxxBytes)
        assertNotNull(txxxResult)
        assertEquals(txxxLyrics, txxxResult!!.rawText)
    }

    @Test
    fun `extracts ID3v2 SYLT millisecond synchronized lyrics frame`() {
        val syltPayload = ByteArrayOutputStream().apply {
            write(3) // UTF-8
            write("eng".toByteArray(Charsets.US_ASCII))
            write(2) // millisecond timestamps
            write(1) // lyrics content type
            write(0) // empty description null terminator
            // Line 1 at 1500 ms
            write("Hello world".toByteArray(Charsets.UTF_8))
            write(0)
            writeUInt32BE(1_500L)
            // Line 2 at 4200 ms
            write("Second synced line".toByteArray(Charsets.UTF_8))
            write(0)
            writeUInt32BE(4_200L)
        }.toByteArray()
        val mp3Bytes = buildId3v2Tag(majorVersion = 3, frames = buildId3v23Frame("SYLT", syltPayload))

        val extracted = EmbeddedLyricsExtractor.extractFromBytes(mp3Bytes)
        assertNotNull(extracted)
        val lines = extracted!!.syncedLines
        assertNotNull(lines)
        assertEquals(2, lines!!.size)
        assertEquals(1_500L, lines[0].timestampMs)
        assertEquals("Hello world", lines[0].text)
        assertEquals(4_200L, lines[1].timestampMs)
        assertEquals("Second synced line", lines[1].text)
    }

    @Test
    fun `extracts MP4 M4A lyrics when moov atom is placed after a 600KB mdat box`() {
        val lyrics = "[00:03.72] <00:03.729>M4A <00:04.200>end-of-file moov<>"
        val mp4Bytes = buildMp4WithMoovAfterLargeMdat(
            mdatPayloadSize = 600 * 1024,
            lyricsUtf8 = lyrics
        )

        val extracted = EmbeddedLyricsExtractor.extractFromBytes(mp4Bytes)
        assertNotNull(extracted)
        assertEquals(lyrics, extracted!!.rawText)
    }

    @Test
    fun `extracts WAV RIFF embedded id3 chunk`() {
        val lyrics = "[00:02.50] Lossless WAV lyrics"
        val usltPayload = ByteArrayOutputStream().apply {
            write(3)
            write("eng".toByteArray(Charsets.US_ASCII))
            write(0)
            write(lyrics.toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val id3Tag = buildId3v2Tag(majorVersion = 3, frames = buildId3v23Frame("USLT", usltPayload))

        val body = ByteArrayOutputStream().apply {
            write("WAVE".toByteArray(Charsets.US_ASCII))
            write("id3 ".toByteArray(Charsets.US_ASCII))
            writeUInt32LE(id3Tag.size.toLong())
            write(id3Tag)
            if (id3Tag.size % 2 == 1) write(0)
        }.toByteArray()
        val wavBytes = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(Charsets.US_ASCII))
            writeUInt32LE(body.size.toLong())
            write(body)
        }.toByteArray()

        val extracted = EmbeddedLyricsExtractor.extractFromBytes(wavBytes)
        assertNotNull(extracted)
        assertEquals(lyrics, extracted!!.rawText)
    }

    @Test
    fun `decodes BOM-prefixed sidecar encodings and builds word-synced AnnotatedString`() {
        val text = "يا تهبي رياح الحياة"
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        val utf16LeBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val utf16BeBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)

        assertEquals(text, OfflineLyricsLoader.decodeTextWithBom(utf8Bom))
        assertEquals(text, OfflineLyricsLoader.decodeTextWithBom(utf16LeBom))
        assertEquals(text, OfflineLyricsLoader.decodeTextWithBom(utf16BeBom))

        val parsed = LyricsParser.parse(
            "[00:03.72] v1: <00:03.729>يا<00:04.525> تهبي <00:04.812>رياح<00:05.244> الحياة<>",
            trackId = "ui-span-1"
        )
        val line = parsed.lines.first()
        val annotated = buildWordSyncedAnnotatedString(
            line = line,
            positionMs = 4_650L,
            sungColor = Color.Green,
            upcomingColor = Color.Gray
        )
        assertEquals("يا تهبي رياح الحياة", annotated.text)
        assertEquals(4, annotated.spanStyles.size)
        // First word (3729..4525) is fully sung at 4650ms
        assertEquals(Color.Green, annotated.spanStyles[0].item.color)
        // Fourth word (5244..) is still upcoming at 4650ms
        assertEquals(Color.Gray, annotated.spanStyles[3].item.color)
        assertEquals(0, findActiveLyricLineIndex(parsed.lines, 4_650L))
    }

    @Test
    fun `line endTimeMs defaults cleanly and active index tracks 0ms to 4000ms to 8000ms and backward seeks`() {
        val rawLrc = """
            [00:00.00] First standard line
            [00:04.00] Second standard line
            [00:08.00] Final standard line
        """.trimIndent()

        val parsed = LyricsParser.parse(rawLrc, trackId = "std-sync-1", sourceOrigin = ".lrc")
        assertTrue(parsed.isSynced)
        assertFalse(parsed.isWordSynced)
        assertEquals(3, parsed.lines.size)

        // End times default to next line's startTimeMs and Long.MAX_VALUE on final line (never 0L)
        assertEquals(0L, parsed.lines[0].startTimeMs)
        assertEquals(4_000L, parsed.lines[0].endTimeMs)
        assertEquals(4_000L, parsed.lines[1].startTimeMs)
        assertEquals(8_000L, parsed.lines[1].endTimeMs)
        assertEquals(8_000L, parsed.lines[2].startTimeMs)
        assertEquals(Long.MAX_VALUE, parsed.lines[2].endTimeMs)

        // Progressive advancement 0ms -> 4000ms -> 8000ms
        assertEquals(0, findActiveLyricLineIndex(parsed.lines, 0L))
        assertEquals(0, findActiveLyricLineIndex(parsed.lines, 3_999L))
        assertEquals(1, findActiveLyricLineIndex(parsed.lines, 4_000L))
        assertEquals(1, findActiveLyricLineIndex(parsed.lines, 7_999L))
        assertEquals(2, findActiveLyricLineIndex(parsed.lines, 8_000L))
        assertEquals(2, findActiveLyricLineIndex(parsed.lines, 45_000L))

        // Backward seek snaps accurately back to earlier line
        assertEquals(0, findActiveLyricLineIndex(parsed.lines, 1_200L))
    }

    @Test
    fun `word-synced ELRC span colors progress across every LyricWord timestamp including final word`() {
        val rawElrc = """
            [00:00.00] <00:00.200>Hello <00:01.000>offline <00:02.000>world<>
            [00:04.00] <00:04.100>Music <00:05.000>flows <00:06.000>freely<>
            [00:08.00] <00:08.100>Final <00:08.900>chorus<>
        """.trimIndent()

        val parsed = LyricsParser.parse(rawElrc, trackId = "elrc-sync-1", sourceOrigin = ".elrc")
        assertTrue(parsed.isSynced)
        assertTrue(parsed.isWordSynced)
        assertEquals(Long.MAX_VALUE, parsed.lines.last().endTimeMs)
        assertTrue((parsed.lines.last().words.last().endTimeMs ?: 0L) > 8_900L)

        // Line 0 progression across individual words
        val line0 = parsed.lines[0]
        val atStart = buildWordSyncedAnnotatedString(line0, 0L, Color.Green, Color.Gray)
        assertEquals(Color.Gray, atStart.spanStyles[0].item.color)
        assertEquals(Color.Gray, atStart.spanStyles[1].item.color)
        assertEquals(Color.Gray, atStart.spanStyles[2].item.color)

        val midSecondWord = buildWordSyncedAnnotatedString(line0, 1_500L, Color.Green, Color.Gray)
        assertEquals(Color.Green, midSecondWord.spanStyles[0].item.color)
        assertTrue(midSecondWord.spanStyles[1].item.color != Color.Gray)
        assertTrue(midSecondWord.spanStyles[1].item.color != Color.Green)
        assertEquals(Color.Gray, midSecondWord.spanStyles[2].item.color)

        val endLine0 = buildWordSyncedAnnotatedString(line0, 4_000L, Color.Green, Color.Gray)
        assertEquals(Color.Green, endLine0.spanStyles[0].item.color)
        assertEquals(Color.Green, endLine0.spanStyles[1].item.color)
        assertEquals(Color.Green, endLine0.spanStyles[2].item.color)

        // Line transitions 0ms -> 4000ms -> 8000ms
        assertEquals(0, findActiveLyricLineIndex(parsed.lines, 0L))
        assertEquals(1, findActiveLyricLineIndex(parsed.lines, 4_000L))
        assertEquals(2, findActiveLyricLineIndex(parsed.lines, 8_000L))

        // Final word of the final line reaches full sungColor cleanly
        val finalLineIlluminated = buildWordSyncedAnnotatedString(
            parsed.lines[2],
            12_000L,
            Color.Green,
            Color.Gray
        )
        assertEquals(Color.Green, finalLineIlluminated.spanStyles.last().item.color)
    }

    @Test
    fun `detects RTL vs LTR lyric lines accurately for TransformOrigin pivot alignment`() {
        assertTrue(isRtlText("يا تهبي رياح الحياة"))
        assertTrue(isRtlText("♪ 123 آه يا ليلي"))
        assertTrue(isRtlText("در شب تاریک"))
        assertFalse(isRtlText("Hello offline world"))
        assertFalse(isRtlText("♪ 123 Hello"))
        assertFalse(isRtlText("আমার সোনার বাংলা"))
    }

    // --- Synthetic Binary Container Builders ---

    private fun buildFlacWithLargePictureAndVorbisLyrics(
        pictureSizeBytes: Int,
        commentKey: String,
        commentValue: String
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))

        // Block 0: STREAMINFO (type 0, non-last, 34 bytes)
        out.write(0x00)
        out.writeUInt24BE(34)
        out.write(ByteArray(34))

        // Block 1: PICTURE (type 6, non-last, 600KB dummy artwork)
        out.write(0x06)
        out.writeUInt24BE(pictureSizeBytes)
        out.write(ByteArray(pictureSizeBytes))

        // Block 2: VORBIS_COMMENT (type 4 | 0x80 last block flag)
        val vorbisPayload = buildVorbisCommentPayload(commentKey, commentValue)
        out.write(0x80 or 0x04)
        out.writeUInt24BE(vorbisPayload.size)
        out.write(vorbisPayload)
        return out.toByteArray()
    }

    private fun buildVorbisCommentPayload(key: String, value: String): ByteArray {
        val vendor = "CadenceTest".toByteArray(Charsets.UTF_8)
        val comment = "$key=$value".toByteArray(Charsets.UTF_8)
        return ByteArrayOutputStream().apply {
            writeUInt32LE(vendor.size.toLong())
            write(vendor)
            writeUInt32LE(1L) // 1 user comment
            writeUInt32LE(comment.size.toLong())
            write(comment)
        }.toByteArray()
    }

    private fun buildOggFile(headPacket: ByteArray, tagsPacket: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(buildOggPage(pageSeq = 0, payload = headPacket))
        out.write(buildOggPage(pageSeq = 1, payload = tagsPacket))
        return out.toByteArray()
    }

    private fun buildOggPage(pageSeq: Int, payload: ByteArray): ByteArray {
        val segments = ArrayList<Int>()
        var remaining = payload.size
        while (remaining >= 255) {
            segments += 255
            remaining -= 255
        }
        segments += remaining

        return ByteArrayOutputStream().apply {
            write("OggS".toByteArray(Charsets.US_ASCII))
            write(0) // version
            write(if (pageSeq == 0) 2 else 0) // BOS on first page
            write(ByteArray(8)) // granule pos
            writeUInt32LE(1L) // serial
            writeUInt32LE(pageSeq.toLong())
            writeUInt32LE(0L) // CRC placeholder
            write(segments.size)
            for (s in segments) write(s)
            write(payload)
        }.toByteArray()
    }

    private fun buildId3v2Tag(
        majorVersion: Int,
        flags: Int = 0,
        frames: ByteArray
    ): ByteArray {
        return ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.US_ASCII))
            write(majorVersion)
            write(0)
            write(flags)
            writeSynchsafe32(frames.size)
            write(frames)
        }.toByteArray()
    }

    private fun buildId3v23Frame(id: String, payload: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            write(id.toByteArray(Charsets.ISO_8859_1))
            writeUInt32BE(payload.size.toLong())
            write(0)
            write(0)
            write(payload)
        }.toByteArray()
    }

    private fun buildId3v24Frame(id: String, payload: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            write(id.toByteArray(Charsets.ISO_8859_1))
            writeSynchsafe32(payload.size)
            write(0)
            write(0)
            write(payload)
        }.toByteArray()
    }

    private fun buildMp4WithMoovAfterLargeMdat(
        mdatPayloadSize: Int,
        lyricsUtf8: String
    ): ByteArray {
        val ftyp = mp4Box("ftyp", "M4A ".toByteArray(Charsets.US_ASCII) + ByteArray(8))
        val mdat = mp4Box("mdat", ByteArray(mdatPayloadSize))

        val dataPayload = ByteArrayOutputStream().apply {
            writeUInt32BE(1L) // UTF-8 data type
            writeUInt32BE(0L) // locale
            write(lyricsUtf8.toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val dataAtom = mp4Box("data", dataPayload)
        val lyrTag = byteArrayOf(0xA9.toByte(), 'l'.code.toByte(), 'y'.code.toByte(), 'r'.code.toByte())
        val lyrAtom = mp4BoxRaw(lyrTag, dataAtom)
        val ilst = mp4Box("ilst", lyrAtom)
        // FullBox meta has 4-byte version/flags prefix before child boxes
        val meta = mp4Box("meta", ByteArray(4) + ilst)
        val udta = mp4Box("udta", meta)
        val moov = mp4Box("moov", udta)

        return ftyp + mdat + moov
    }

    private fun mp4Box(type: String, content: ByteArray): ByteArray =
        mp4BoxRaw(type.toByteArray(Charsets.ISO_8859_1), content)

    private fun mp4BoxRaw(typeBytes: ByteArray, content: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            writeUInt32BE((8 + content.size).toLong())
            write(typeBytes)
            write(content)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeUInt24BE(v: Int) {
        write((v ushr 16) and 0xFF)
        write((v ushr 8) and 0xFF)
        write(v and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt32BE(v: Long) {
        write(((v ushr 24) and 0xFFL).toInt())
        write(((v ushr 16) and 0xFFL).toInt())
        write(((v ushr 8) and 0xFFL).toInt())
        write((v and 0xFFL).toInt())
    }

    private fun ByteArrayOutputStream.writeUInt32LE(v: Long) {
        write((v and 0xFFL).toInt())
        write(((v ushr 8) and 0xFFL).toInt())
        write(((v ushr 16) and 0xFFL).toInt())
        write(((v ushr 24) and 0xFFL).toInt())
    }

    private fun ByteArrayOutputStream.writeSynchsafe32(v: Int) {
        write((v ushr 21) and 0x7F)
        write((v ushr 14) and 0x7F)
        write((v ushr 7) and 0x7F)
        write(v and 0x7F)
    }
}
