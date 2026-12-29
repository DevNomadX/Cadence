package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.Track
import com.example.data.lyrics.OfflineLyricsLoader
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class OfflineLyricsCacheInvalidationTest {

    private lateinit var context: Context
    private lateinit var tempDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        OfflineLyricsLoader.clearCache()
        tempDir = kotlin.io.path.createTempDirectory(prefix = "cadence_lyrics_test_").toFile()
    }

    @After
    fun tearDown() {
        OfflineLyricsLoader.clearCache()
        tempDir.deleteRecursively()
    }

    private fun createTrack(audioFile: File, id: String = "track-1"): Track = Track(
        id = id,
        title = "Cache Test Song",
        artist = "Tester",
        album = "Test Album",
        genre = "Indie",
        durationMs = 180_000L,
        localUriString = audioFile.toURI().toString(),
        fileSizeBytes = audioFile.length(),
        dateAdded = 1_700_000_000L
    )

    @Test
    fun `editing lrc file with unchanged audio file returns updated lyrics`() = runBlocking {
        val audioFile = File(tempDir, "song.mp3").apply { writeBytes(ByteArray(64) { 1 }) }
        val lrcFile = File(tempDir, "song.lrc").apply {
            writeText("[00:01.00]First version line")
            setLastModified(1_700_000_100_000L)
        }
        val track = createTrack(audioFile)

        val initial = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertNotNull(initial)
        assertEquals("First version line", initial!!.lines.first().text)

        // Edit .lrc in-place while audio file bytes & timestamp remain unchanged
        lrcFile.writeText("[00:01.00]Updated second line")
        lrcFile.setLastModified(1_700_000_200_000L)

        val refreshed = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertNotNull(refreshed)
        assertEquals("Updated second line", refreshed!!.lines.first().text)
        assertEquals("Updated second line", OfflineLyricsLoader.peekCachedLyrics(track)?.lines?.first()?.text)
    }

    @Test
    fun `editing lrc file with identical length and timestamp still invalidates cache`() = runBlocking {
        val audioFile = File(tempDir, "same_ts.mp3").apply { writeBytes(ByteArray(64) { 2 }) }
        val fixedTs = 1_700_000_500_000L
        val lrcFile = File(tempDir, "same_ts.lrc").apply {
            writeText("[00:01.00]Alpha")
            setLastModified(fixedTs)
        }
        val track = createTrack(audioFile, id = "track-same-ts")

        val initial = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertEquals("Alpha", initial?.lines?.first()?.text)

        // Same byte length AND same timestamp simulates coarse 1s filesystem edits
        lrcFile.writeText("[00:01.00]Omega")
        lrcFile.setLastModified(fixedTs)

        val refreshed = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertEquals("Omega", refreshed?.lines?.first()?.text)
    }

    @Test
    fun `creating elrc overrides cached lrc and deleting sidecars clears cached result`() = runBlocking {
        val audioFile = File(tempDir, "override.mp3").apply { writeBytes(ByteArray(64) { 3 }) }
        val lrcFile = File(tempDir, "override.lrc").apply {
            writeText("[00:01.00]Plain synced line")
        }
        val track = createTrack(audioFile, id = "track-override")

        val fromLrc = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertNotNull(fromLrc)
        assertTrue(!fromLrc!!.isWordSynced)

        val elrcFile = File(tempDir, "override.elrc").apply {
            writeText("[00:01.00]<00:01.00>Word <00:01.50>synced")
        }
        val fromElrc = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertNotNull(fromElrc)
        assertTrue(fromElrc!!.isWordSynced)
        assertTrue(fromElrc.lines.first().text.contains("Word"))

        // Remove both sidecars and confirm stale lyrics are not served
        elrcFile.delete()
        lrcFile.delete()
        val afterDelete = OfflineLyricsLoader.loadLyricsForTrack(context, track)
        assertNull(afterDelete)
        assertNull(OfflineLyricsLoader.peekCachedLyrics(track))
    }

    @Test
    fun `invalidateTrack evicts only specified track from caches`() = runBlocking {
        val audioA = File(tempDir, "a.mp3").apply { writeBytes(ByteArray(64) { 4 }) }
        val audioB = File(tempDir, "b.mp3").apply { writeBytes(ByteArray(64) { 5 }) }
        File(tempDir, "a.lrc").writeText("[00:01.00]Track A line")
        File(tempDir, "b.lrc").writeText("[00:01.00]Track B line")
        val trackA = createTrack(audioA, id = "track-a")
        val trackB = createTrack(audioB, id = "track-b")

        OfflineLyricsLoader.loadLyricsForTrack(context, trackA)
        OfflineLyricsLoader.loadLyricsForTrack(context, trackB)

        OfflineLyricsLoader.invalidateTrack("track-a")
        assertNull(OfflineLyricsLoader.peekCachedLyrics(trackA))
        assertEquals("Track B line", OfflineLyricsLoader.peekCachedLyrics(trackB)?.lines?.first()?.text)
    }
}
