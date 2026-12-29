package com.example

import com.example.data.Track
import com.example.data.intelligence.DiscoverTuneConfig
import com.example.data.intelligence.LocalMoodAndAffinityEngine
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.SmartMoodTag
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.data.library.EmbeddedBpmExtractor
import com.example.ui.screens.deriveThreeMoodTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class EmbeddedBpmAndUnknownBpmTest {

    @Test
    fun `parseBpmValue parses valid strings and rejects invalid or out-of-range values`() {
        assertEquals(128, EmbeddedBpmExtractor.parseBpmValue("128"))
        assertEquals(128, EmbeddedBpmExtractor.parseBpmValue("128.4"))
        assertEquals(129, EmbeddedBpmExtractor.parseBpmValue("128.6"))
        assertEquals(120, EmbeddedBpmExtractor.parseBpmValue("120 BPM"))
        assertEquals(90, EmbeddedBpmExtractor.parseBpmValue("  \uFEFF90\u0000 "))
        assertEquals(0, EmbeddedBpmExtractor.parseBpmValue("0"))
        assertEquals(0, EmbeddedBpmExtractor.parseBpmValue("12"))
        assertEquals(0, EmbeddedBpmExtractor.parseBpmValue("450"))
        assertEquals(0, EmbeddedBpmExtractor.parseBpmValue(""))
        assertEquals(0, EmbeddedBpmExtractor.parseBpmValue(null))
        assertEquals(0, EmbeddedBpmExtractor.parseBpmValue("unknown"))
    }

    @Test
    fun `extractFromBytes reads ID3v2_3 TBPM ASCII and UTF-16LE`() {
        val asciiTag = buildId3v2(
            majorVersion = 3,
            frames = listOf(buildId3v23Frame("TBPM", byteArrayOf(0x00) + "124.2".toByteArray(Charsets.ISO_8859_1)))
        )
        assertEquals(124, EmbeddedBpmExtractor.extractFromBytes(asciiTag))

        val utf16Payload = ByteArrayOutputStream().apply {
            write(0x01) // UTF-16 with BOM
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) // LE BOM
            write("136".toByteArray(Charsets.UTF_16LE))
        }.toByteArray()
        val utf16Tag = buildId3v2(
            majorVersion = 3,
            frames = listOf(buildId3v23Frame("TBPM", utf16Payload))
        )
        assertEquals(136, EmbeddedBpmExtractor.extractFromBytes(utf16Tag))
    }

    @Test
    fun `extractFromBytes reads ID3v2_4 TXXX BPM and ID3v2_2 TBP`() {
        val txxxPayload = byteArrayOf(0x03) + "BPM\u0000134".toByteArray(Charsets.UTF_8)
        val v24 = buildId3v2(
            majorVersion = 4,
            frames = listOf(buildId3v24Frame("TXXX", txxxPayload))
        )
        assertEquals(134, EmbeddedBpmExtractor.extractFromBytes(v24))

        val v22Frame = ByteArrayOutputStream().apply {
            write("TBP".toByteArray(Charsets.ISO_8859_1))
            val payload = byteArrayOf(0x00) + "112".toByteArray(Charsets.ISO_8859_1)
            write((payload.size shr 16) and 0xFF)
            write((payload.size shr 8) and 0xFF)
            write(payload.size and 0xFF)
            write(payload)
        }.toByteArray()
        val v22 = buildId3v2(majorVersion = 2, frames = listOf(v22Frame))
        assertEquals(112, EmbeddedBpmExtractor.extractFromBytes(v22))
    }

    @Test
    fun `extractFromBytes reads FLAC Vorbis BPM while skipping PICTURE block`() {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))

        // Block 1: PICTURE (type 6, not last)
        val picData = ByteArray(128) { 0x42 }
        out.write(0x06)
        writeUInt24BE(out, picData.size)
        out.write(picData)

        // Block 2: VORBIS_COMMENT (type 4, last = 0x84)
        val vorbis = buildVorbisCommentBlock("Cadence", listOf("TITLE=Test", "BPM=142"))
        out.write(0x84)
        writeUInt24BE(out, vorbis.size)
        out.write(vorbis)

        assertEquals(142, EmbeddedBpmExtractor.extractFromBytes(out.toByteArray()))
    }

    @Test
    fun `extractFromBytes reads MP4 tmpo atom and WAV embedded id3 chunk`() {
        val tmpoDataContent = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x00, 0x00, 0x00, 0x15)) // type = integer
            write(byteArrayOf(0x00, 0x00, 0x00, 0x00)) // locale
            write(byteArrayOf(0x00, 118.toByte())) // 118 BPM
        }.toByteArray()
        val tmpo = buildMp4Box("tmpo", buildMp4Box("data", tmpoDataContent))
        val ilst = buildMp4Box("ilst", tmpo)
        val meta = buildMp4Box("meta", ByteArray(4) + ilst)
        val udta = buildMp4Box("udta", meta)
        val moov = buildMp4Box("moov", udta)
        val ftyp = buildMp4Box("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1) + ByteArray(8))
        assertEquals(118, EmbeddedBpmExtractor.extractFromBytes(ftyp + moov))

        val id3Payload = buildId3v2(
            majorVersion = 3,
            frames = listOf(buildId3v23Frame("TBPM", byteArrayOf(0x00) + "95".toByteArray(Charsets.ISO_8859_1)))
        )
        val wavOut = ByteArrayOutputStream()
        val riffBodySize = 4 + 8 + id3Payload.size + (id3Payload.size and 1)
        wavOut.write("RIFF".toByteArray(Charsets.ISO_8859_1))
        writeUInt32LE(wavOut, riffBodySize)
        wavOut.write("WAVE".toByteArray(Charsets.ISO_8859_1))
        wavOut.write("id3 ".toByteArray(Charsets.ISO_8859_1))
        writeUInt32LE(wavOut, id3Payload.size)
        wavOut.write(id3Payload)
        if ((id3Payload.size and 1) == 1) wavOut.write(0)
        assertEquals(95, EmbeddedBpmExtractor.extractFromBytes(wavOut.toByteArray()))
    }

    @Test
    fun `extractFromBytes returns 0 when no BPM tag is present`() {
        val noBpmTag = buildId3v2(
            majorVersion = 3,
            frames = listOf(buildId3v23Frame("TIT2", byteArrayOf(0x00) + "No Tempo".toByteArray(Charsets.ISO_8859_1)))
        )
        assertEquals(0, EmbeddedBpmExtractor.extractFromBytes(noBpmTag))
        assertEquals(0, EmbeddedBpmExtractor.extractFromBytes(ByteArray(32)))
    }

    @Test
    fun `Track defaults to unknown BPM 0 and scoring keeps it unknown`() {
        val unknownTrack = Track(
            id = "u1",
            title = "Untitled",
            artist = "Artist",
            album = "Album",
            genre = "",
            durationMs = 180_000L
        )
        assertEquals(0, unknownTrack.bpm)

        val matrix = TrackFeatureMatrix.fromTracks(listOf(unknownTrack))
        assertEquals(0, matrix.bpmValues[0])

        val unknownScores = LocalMoodAndAffinityEngine.computeMoodAffinityScores(
            title = "Untitled",
            album = "Album",
            genre = "",
            bpm = 0
        )
        assertTrue(unknownScores.values.all { it == 0f })

        val measured90Scores = LocalMoodAndAffinityEngine.computeMoodAffinityScores(
            title = "Untitled",
            album = "Album",
            genre = "",
            bpm = 90
        )
        assertEquals(0.36f, measured90Scores[SmartMoodTag.LATE_NIGHT] ?: 0f, 0.001f)

        val output = RecommendationCore.buildTunedSmartMixOutput(
            orderedTracks = listOf(unknownTrack),
            scoresByTrackId = mapOf("u1" to 0.7f),
            tuneConfig = DiscoverTuneConfig(),
            timeOfDay = TimeOfDayCategory.AFTERNOON
        )
        assertEquals(0, output.tempoDescriptors.dominantBpmRange.min)
        assertEquals(0, output.tempoDescriptors.dominantBpmRange.max)
        assertTrue(output.tempoDescriptors.tempoInferred)
        assertEquals("curated_flow", output.tempoDescriptors.descriptor)
        assertEquals("unknown", output.recommendedTracks.first().tempoDescriptor)
        assertFalse(output.recommendedTracks.first().reason.contains("BPM"))

        val neutralTags = deriveThreeMoodTags(listOf(unknownTrack), fallbackMood = null)
        assertEquals("Curated · Mix · Vibes", neutralTags)
    }

    private fun buildId3v2(majorVersion: Int, frames: List<ByteArray>): ByteArray {
        val body = ByteArrayOutputStream().apply {
            frames.forEach { write(it) }
        }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(majorVersion)
        out.write(0)
        out.write(0)
        writeSynchsafe32(out, body.size)
        out.write(body)
        return out.toByteArray()
    }

    private fun buildId3v23Frame(id: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(payload.size).array())
        out.write(byteArrayOf(0, 0))
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildId3v24Frame(id: String, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1))
        writeSynchsafe32(out, payload.size)
        out.write(byteArrayOf(0, 0))
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildVorbisCommentBlock(vendor: String, comments: List<String>): ByteArray {
        val out = ByteArrayOutputStream()
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        writeUInt32LE(out, vendorBytes.size)
        out.write(vendorBytes)
        writeUInt32LE(out, comments.size)
        for (c in comments) {
            val cb = c.toByteArray(Charsets.UTF_8)
            writeUInt32LE(out, cb.size)
            out.write(cb)
        }
        return out.toByteArray()
    }

    private fun buildMp4Box(type: String, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(8 + content.size).array())
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(content)
        return out.toByteArray()
    }

    private fun writeSynchsafe32(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 21) and 0x7F)
        out.write((value shr 14) and 0x7F)
        out.write((value shr 7) and 0x7F)
        out.write(value and 0x7F)
    }

    private fun writeUInt24BE(out: ByteArrayOutputStream, value: Int) {
        out.write((value shr 16) and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeUInt32LE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value shr 8) and 0xFF)
        out.write((value shr 16) and 0xFF)
        out.write((value shr 24) and 0xFF)
    }
}
