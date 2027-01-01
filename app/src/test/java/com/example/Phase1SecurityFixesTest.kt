package com.example

import com.example.data.lyrics.LyricsParser
import com.example.ui.player.PlayerViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class Phase1SecurityFixesTest {

    // ─── C-2: Bounded M3U import ───────────────────────────────────────────

    @Test
    fun `readBoundedUtf8 accepts M3U content up to MAX_M3U_BYTES`() {
        val payload = "#EXTM3U\n/storage/emulated/0/Music/song.flac\n"
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val actual = PlayerViewModel.readBoundedUtf8(ByteArrayInputStream(bytes))
        assertEquals(payload, actual)
    }

    @Test
    fun `readBoundedUtf8 accepts exact byte limit boundary`() {
        val limit = 128
        val bytes = ByteArray(limit) { 'A'.code.toByte() }
        val actual = PlayerViewModel.readBoundedUtf8(ByteArrayInputStream(bytes), maxBytes = limit)
        assertEquals(limit, actual.length)
    }

    @Test
    fun `readBoundedUtf8 rejects oversized M3U stream without reading unbounded input`() {
        val maxBytes = PlayerViewModel.MAX_M3U_BYTES
        var bytesRead = 0
        val infiniteStream = object : InputStream() {
            override fun read(): Int {
                bytesRead += 1
                return 'x'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill('x'.code.toByte(), off, off + len)
                bytesRead += len
                return len
            }
        }

        try {
            PlayerViewModel.readBoundedUtf8(infiniteStream, maxBytes = maxBytes)
            fail("Expected M3uFileTooLargeException for stream exceeding $maxBytes bytes")
        } catch (_: PlayerViewModel.Companion.M3uFileTooLargeException) {
            assertTrue(
                "Reader should stop promptly after crossing maxBytes (read=$bytesRead)",
                bytesRead <= maxBytes + 16 * 1024
            )
        }
    }

    // ─── C-3: ELRC/LRC parser quadratic amplification guard ────────────────

    @Test
    fun `LyricsParser caps repeated timestamps per line at MAX_TIMESTAMPS_PER_LINE`() {
        val timestamps = (0 until 200).joinToString("") { idx ->
            val sec = idx % 60
            val min = idx / 60
            "[%02d:%02d.00]".format(min, sec)
        }
        val words = (0 until 20).joinToString(" ") { w ->
            "<00:00.%03d>w%d".format((w * 40).coerceAtMost(999), w)
        }
        val crafted = "$timestamps $words"

        val parsed = LyricsParser.parse(crafted, trackId = "crafted-ts")

        assertTrue(parsed.isSynced)
        assertEquals(LyricsParser.MAX_TIMESTAMPS_PER_LINE, parsed.lines.size)
        val totalWords = parsed.lines.sumOf { it.words.size }
        assertTrue(
            "Expected total words <= ${LyricsParser.MAX_TOTAL_WORDS}, got $totalWords",
            totalWords <= LyricsParser.MAX_TOTAL_WORDS
        )
    }

    @Test
    fun `LyricsParser enforces MAX_TOTAL_WORDS across crafted ELRC payload`() {
        val lineCount = 600
        val wordsPerLine = 50
        val payload = buildString {
            for (lineIdx in 0 until lineCount) {
                val min = lineIdx / 60
                val sec = lineIdx % 60
                append("[%02d:%02d.00] ".format(min, sec))
                for (w in 0 until wordsPerLine) {
                    append("<%02d:%02d.%03d>w%d ".format(min, sec, (w * 15).coerceAtMost(999), w))
                }
                append('\n')
            }
        }

        val parsed = LyricsParser.parse(payload, trackId = "crafted-words")

        assertTrue(parsed.isSynced)
        assertEquals(lineCount, parsed.lines.size)
        val totalWords = parsed.lines.sumOf { it.words.size }
        assertEquals(LyricsParser.MAX_TOTAL_WORDS, totalWords)
        assertTrue("Lines past word cap must preserve plain text", parsed.lines.last().text.isNotBlank())
    }
}
