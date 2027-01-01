package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.Track
import com.example.data.db.TrackFeedbackDao
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.PlayEventHistoryAnalyzer
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.TrackFeedbackRecord
import com.example.data.intelligence.TrackIntelligenceCache
import com.example.data.library.ArtworkCacheManager
import com.example.data.library.EmbeddedBpmExtractor
import com.example.data.lyrics.LyricsParser
import com.example.data.recap.ListeningRecapRenderer
import com.example.data.recap.RecapPeriod
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
class Phase3LowRamAndEdgeCasesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    // ─── M-1: ArtworkCacheManager.calculateInSampleSize & pruneCache ────────

    @Test
    fun calculateInSampleSize_downsamplesExtremeNonSquareAspectRatios() {
        val manager = ArtworkCacheManager(context)
        // Very wide panoramic image: 8000 x 400 with maxDim = 512
        val wideSample = manager.calculateInSampleSize(width = 8000, height = 400, maxDim = 512)
        assertTrue("Expected wide image to downsample aggressively, got $wideSample", wideSample >= 8)

        // Very tall strip image: 400 x 8000 with maxDim = 512
        val tallSample = manager.calculateInSampleSize(width = 400, height = 8000, maxDim = 512)
        assertTrue("Expected tall image to downsample aggressively, got $tallSample", tallSample >= 8)

        // Invalid dimensions fall back cleanly to 1
        assertEquals(1, manager.calculateInSampleSize(width = 0, height = 500, maxDim = 512))
        assertEquals(1, manager.calculateInSampleSize(width = 500, height = 500, maxDim = 0))
    }

    @Test
    fun pruneCache_deletesOrphansAndRetainsReferencedArtwork() = runTest {
        val manager = ArtworkCacheManager(context)
        val dir = File(context.filesDir, "cadence_artwork").apply { mkdirs() }
        val kept = File(dir, "kept.jpg").apply { writeBytes(ByteArray(32) { 1 }) }
        val orphan = File(dir, "orphan.jpg").apply { writeBytes(ByteArray(32) { 2 }) }
        val staleTmp = File(dir, "old.tmp").apply {
            writeBytes(ByteArray(16) { 3 })
            setLastModified(System.currentTimeMillis() - 60 * 60 * 1000L)
        }

        val deleted = manager.pruneCache(referencedPaths = setOf(kept.absolutePath))
        assertTrue(deleted >= 2)
        assertTrue(kept.exists())
        assertFalse(orphan.exists())
        assertFalse(staleTmp.exists())
        kept.delete()
    }

    // ─── M-4: findMp4Atom & applyOffset overflow guards ─────────────────────

    @Test
    fun findMp4Atom_rejectsOverflowingExtendedSizeAndTooSmallSize() {
        // 64-bit extended size (size32 == 1) with extSize = Long.MAX_VALUE
        val overflowAtom = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1)
            put("moov".toByteArray(Charsets.ISO_8859_1))
            putLong(Long.MAX_VALUE)
        }.array()
        assertNull(EmbeddedBpmExtractor.findMp4AtomBoundsForTest(overflowAtom, 0L, overflowAtom.size.toLong(), "moov"))

        // 64-bit extended size smaller than headerSize (16)
        val tinyExtAtom = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(1)
            put("moov".toByteArray(Charsets.ISO_8859_1))
            putLong(8L)
        }.array()
        assertNull(EmbeddedBpmExtractor.findMp4AtomBoundsForTest(tinyExtAtom, 0L, tinyExtAtom.size.toLong(), "moov"))

        // Standard 32-bit size smaller than 8 bytes
        val tinyAtom = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(4)
            put("moov".toByteArray(Charsets.ISO_8859_1))
        }.array()
        assertNull(EmbeddedBpmExtractor.findMp4AtomBoundsForTest(tinyAtom, 0L, tinyAtom.size.toLong(), "moov"))

        // Valid atom still parses cleanly
        val validAtom = ByteBuffer.allocate(20).order(ByteOrder.BIG_ENDIAN).apply {
            putInt(20)
            put("moov".toByteArray(Charsets.ISO_8859_1))
            put(ByteArray(12))
        }.array()
        assertEquals(8L to 20L, EmbeddedBpmExtractor.findMp4AtomBoundsForTest(validAtom, 0L, validAtom.size.toLong(), "moov"))
    }

    @Test
    fun applyOffset_clampsAndPreventsLongOverflow() {
        assertEquals(610_000L, LyricsParser.applyOffset(10_000L, 9_999_999_999L))
        assertEquals(0L, LyricsParser.applyOffset(10_000L, -9_999_999_999L))
        assertEquals(100_000L, LyricsParser.applyOffset(700_000L, -9_999_999_999L))
        assertEquals(Long.MAX_VALUE, LyricsParser.applyOffset(Long.MAX_VALUE - 10L, 1_000L))
    }

    // ─── M-9: PlayEventHistory invalid/future timestamps & Recap early skips ─

    @Test
    fun playEventHistory_dropsZeroAndFutureTimestamps() {
        val nowMs = 1_700_000_000_000L
        val valid = PlayEventRecord(
            trackId = "t1",
            startedAt = nowMs - 60_000L,
            heardMs = 120_000L,
            durationMs = 180_000L,
            outcome = PlayEventRecord.OUTCOME_COMPLETED,
            source = PlayEventRecord.SOURCE_PLAYER
        )
        val zeroTs = valid.copy(startedAt = 0L, heardMs = 999_000L)
        val futureTs = valid.copy(startedAt = nowMs + 86_400_000L, heardMs = 999_000L)
        val negativeTs = valid.copy(startedAt = -1_000L, heardMs = 999_000L)

        val profile = PlayEventHistoryAnalyzer.buildProfile(
            events = listOf(valid, zeroTs, futureTs, negativeTs),
            trackCategoryMaskById = emptyMap(),
            nowMs = nowMs
        )
        assertEquals(1, profile.eventCount)
        assertEquals(120_000L, profile.totalHeardMs)
    }

    @Test
    fun buildPeriodRecap_excludesEarlySkipsFromRankingAndHiFiPercent() {
        val nowMs = 1_700_000_000_000L
        val normalTrack = sampleTrack("normal", artist = "Indie Artist", genre = "Rock", codec = "MP3", bitrateKbps = 192)
        val skippedHiFiTrack = sampleTrack("skipped_hifi", artist = "Skip Artist", genre = "Jazz", codec = "FLAC", bitrateKbps = 1000, bitDepth = 24, sampleRateHz = 96000)

        val events = listOf(
            PlayEventRecord("normal", nowMs - 60_000L, heardMs = 180_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED, source = PlayEventRecord.SOURCE_PLAYER),
            // 5 early skips of a Hi-Fi track should NOT dominate ranking, topArtist, or hiFiPercentage
            PlayEventRecord("skipped_hifi", nowMs - 50_000L, heardMs = 2_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_EARLY_SKIP, source = PlayEventRecord.SOURCE_PLAYER),
            PlayEventRecord("skipped_hifi", nowMs - 40_000L, heardMs = 2_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_EARLY_SKIP, source = PlayEventRecord.SOURCE_PLAYER),
            PlayEventRecord("skipped_hifi", nowMs - 30_000L, heardMs = 2_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_EARLY_SKIP, source = PlayEventRecord.SOURCE_PLAYER)
        )

        val recap = MusicIntelligenceEngine().buildPeriodRecap(
            period = RecapPeriod.WEEKLY,
            playEvents = events,
            tracks = listOf(normalTrack, skippedHiFiTrack),
            nowMs = nowMs
        )
        assertEquals("Indie Artist", recap.topArtist)
        assertEquals("Rock", recap.topGenre)
        assertEquals("Normal", recap.topTrackTitle)
        assertEquals(0, recap.hiFiPercentage)
        assertEquals(186_000L, recap.totalListeningMs)
    }

    @Test
    fun buildPeriodRecap_zeroHeardMsDoesNotWinTopArtistViaOneSecondFloor() {
        val nowMs = 1_700_000_000_000L
        val zeroHeard = sampleTrack("z", artist = "Zero Artist", genre = "Ambient")
        val events = listOf(
            PlayEventRecord("z", nowMs - 10_000L, heardMs = 0L, durationMs = 180_000L, outcome = PlayEventRecord.OUTCOME_PARTIAL, source = PlayEventRecord.SOURCE_PLAYER)
        )
        val recap = ListeningRecapRenderer.buildPeriodRecap(RecapPeriod.WEEKLY, events, listOf(zeroHeard), nowMs)
        assertEquals("Various", recap.topArtist)
        assertEquals("Local library", recap.topGenre)
    }

    // ─── M-10: TrackIntelligenceCache fingerprint fields ────────────────────

    @Test
    fun computeTrackFingerprint_changesWhenArtistAlbumOrFolderChanges() {
        val base = sampleTrack("fp1", artist = "Artist A", album = "Album A", folderName = "Music")
        val baseFp = TrackIntelligenceCache.computeTrackFingerprint(base)
        assertNotEquals(baseFp, TrackIntelligenceCache.computeTrackFingerprint(base.copy(artist = "Artist B")))
        assertNotEquals(baseFp, TrackIntelligenceCache.computeTrackFingerprint(base.copy(album = "Album B")))
        assertNotEquals(baseFp, TrackIntelligenceCache.computeTrackFingerprint(base.copy(folderName = "Downloads")))
        // Case/whitespace normalization matches identically
        assertEquals(baseFp, TrackIntelligenceCache.computeTrackFingerprint(base.copy(artist = "  artist a  ")))
    }

    // ─── M-11: DiscoverFeedGenerator Rediscover honors feedback penalties ───

    @Test
    fun discoverRediscover_demotesTracksWithSoftFeedbackPenalty() {
        val nowMs = 1_700_000_000_000L
        val tracks = (1..8).map { i ->
            sampleTrack("r$i", artist = if (i <= 2) "Penalized" else "Fresh $i", playCount = 0)
        }
        val feedback = listOf(
            TrackFeedbackRecord(trackId = "r1", kind = TrackFeedbackDao.KIND_LESS_LIKE_THIS, createdAtMs = nowMs - 1_000L)
        )
        val feed = MusicIntelligenceEngine().generateDiscoverFeed(
            libraryTracks = tracks,
            nowMs = nowMs,
            feedback = feedback
        )
        val rediscover = feed.sections.firstOrNull { it.category.name == "REDISCOVER" }
        assertTrue(rediscover == null || rediscover.tracks.none { it.id == "r1" })
    }

    // ─── M-12: PreferencesRepository NaN speed & sync fallback ──────────────

    @Test
    fun setPlaybackSpeed_sanitizesNonFiniteAndClampsRange() = runTest {
        val prefs = PreferencesRepository(context)
        prefs.clearAllForTesting()

        prefs.setPlaybackSpeed(Float.NaN)
        assertEquals(1.0f, prefs.playbackPreferencesFlow.first().playbackSpeed, 0.0001f)

        prefs.setPlaybackSpeed(Float.POSITIVE_INFINITY)
        assertEquals(1.0f, prefs.playbackPreferencesFlow.first().playbackSpeed, 0.0001f)

        prefs.setPlaybackSpeed(Float.NEGATIVE_INFINITY)
        assertEquals(1.0f, prefs.playbackPreferencesFlow.first().playbackSpeed, 0.0001f)

        prefs.setPlaybackSpeed(5.0f)
        assertEquals(2.0f, prefs.playbackPreferencesFlow.first().playbackSpeed, 0.0001f)

        prefs.setPlaybackSpeed(0.1f)
        assertEquals(0.5f, prefs.playbackPreferencesFlow.first().playbackSpeed, 0.0001f)
    }

    @Test
    fun isPauseListeningHistoryEnabled_fallsBackToSyncSharedPreferences() = runTest {
        val prefs = PreferencesRepository(context)
        prefs.clearAllForTesting()

        // Write only to sync prefs (simulating DataStore empty/unavailable default)
        context.applicationContext
            .getSharedPreferences("cadence_theme_sync_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("pause_listening_history", true)
            .commit()

        assertTrue(prefs.isPauseListeningHistoryEnabled())
    }

    private fun sampleTrack(
        id: String,
        artist: String = "Artist",
        album: String = "Album",
        genre: String = "Pop",
        folderName: String = "Music",
        codec: String = "MP3",
        bitrateKbps: Int = 256,
        bitDepth: Int = 16,
        sampleRateHz: Int = 44100,
        playCount: Int = 1
    ) = Track(
        id = id,
        title = if (id == "normal") "Normal" else "Track $id",
        artist = artist,
        album = album,
        genre = genre,
        durationMs = 200_000L,
        folderName = folderName,
        codec = codec,
        bitrateKbps = bitrateKbps,
        bitDepth = bitDepth,
        sampleRateHz = sampleRateHz,
        playCount = playCount,
        localUriString = "content://media/external/audio/media/$id"
    )
}
