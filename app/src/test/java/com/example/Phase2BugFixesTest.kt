package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.StableList
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.TrackEntity
import com.example.data.intelligence.DiscoverCategory
import com.example.data.intelligence.LocalMoodAndAffinityEngine
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.RecommendationSnapshotRepository
import com.example.data.intelligence.SmartMoodTag
import com.example.data.intelligence.UnicodeWordMatcher
import com.example.playback.PlaybackTelemetryTracker
import com.example.playback.TelemetryAction
import com.example.playback.TransitionReason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2BugFixesTest {

    private lateinit var app: Application
    private lateinit var db: CadenceDatabase
    private lateinit var snapshotRepo: RecommendationSnapshotRepository
    private lateinit var prefsRepo: PreferencesRepository

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        snapshotRepo = RecommendationSnapshotRepository(
            snapshotDao = db.recommendationSnapshotDao(),
            trackDao = db.trackDao()
        )
        prefsRepo = PreferencesRepository(app)
        runBlocking { prefsRepo.clearAllForTesting() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun track(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist $id",
        album: String = "Album $id",
        genre: String = "Indie",
        bpm: Int = 100,
        durationMs: Long = 200_000L,
        isFavorite: Boolean = false,
        playCount: Int = 0,
        completedPlayCount: Int = 0,
        skipCount: Int = 0,
        lastPlayedAt: Long = 0L,
        mimeType: String = "audio/mpeg",
        bitrateKbps: Int = 256
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        genre = genre,
        bpm = bpm,
        durationMs = durationMs,
        isFavorite = isFavorite,
        playCount = playCount,
        completedPlayCount = completedPlayCount,
        skipCount = skipCount,
        lastPlayedAt = lastPlayedAt,
        moodTags = StableList(),
        mimeType = mimeType,
        bitrateKbps = bitrateKbps
    )

    private fun trackEntity(id: String, title: String = "Song $id", artist: String = "Artist $id"): TrackEntity =
        TrackEntity(
            id = id,
            title = title,
            artist = artist,
            album = "Album $id",
            genre = "Indie",
            durationMs = 180_000L,
            bpm = 100,
            artworkResId = null,
            artworkPath = null,
            localUriString = "file:///$id.mp3",
            folderName = "Music",
            folderPath = "/music",
            mimeType = "audio/mpeg",
            bitrateKbps = 256,
            sampleRateHz = 44_100,
            fileSizeBytes = 3_000_000L,
            dateAdded = 1_700_000_000L,
            playCount = 0,
            lastPlayedAt = 0L,
            isFavorite = false,
            suggestedPaletteId = "cobalt",
            isUserImported = true,
            dedupeKey = "dedupe_$id"
        )

    @Test
    fun `item 1 largest-remainder rounding gives 6 Daily Picks a 4-1-1 split and breaks ties to under-played`() {
        val (fav, forgotten, under) = RecommendationCore.computeBucketQuotas(
            targetSize = 6,
            favRatio = 0.60f,
            forgottenRatio = 0.25f
        )
        assertEquals(4, fav)
        assertEquals(1, forgotten)
        assertEquals(1, under)

        val nowMs = 1_800_000_000_000L
        val oldMs = nowMs - 40L * 24L * 60L * 60L * 1000L
        val library = buildList {
            for (i in 1..6) {
                add(track("fav_$i", isFavorite = true, playCount = 5, completedPlayCount = 5, lastPlayedAt = nowMs - 86_400_000L))
            }
            for (i in 1..4) {
                add(track("old_$i", isFavorite = false, playCount = 4, completedPlayCount = 4, lastPlayedAt = oldMs))
            }
            for (i in 1..4) {
                add(track("new_$i", isFavorite = false, playCount = 0, completedPlayCount = 0, lastPlayedAt = 0L))
            }
        }
        val result = RecommendationCore.generateDailyPicks(
            tracks = library,
            nowMs = nowMs,
            targetSize = 6,
            epochDay = 100L
        )
        assertEquals(6, result.trackIds.size)
        assertEquals(4, result.favoritesCount)
        assertEquals(1, result.forgottenGemsCount)
        assertEquals(1, result.underPlayedCount)
    }

    @Test
    fun `item 2 newly liked songs with 0-1 plays are included in favorites bucket`() {
        val nowMs = 1_800_000_000_000L
        val library = buildList {
            add(track("liked_zero", isFavorite = true, playCount = 0, completedPlayCount = 0, lastPlayedAt = 0L))
            add(track("liked_one", isFavorite = true, playCount = 1, completedPlayCount = 1, lastPlayedAt = nowMs - 3_600_000L))
            for (i in 1..6) {
                add(track("unplayed_$i", isFavorite = false, playCount = 0, completedPlayCount = 0, lastPlayedAt = 0L))
            }
            for (i in 1..4) {
                add(track("old_$i", isFavorite = false, playCount = 5, completedPlayCount = 5, lastPlayedAt = nowMs - 45L * 86_400_000L))
            }
        }
        val result = RecommendationCore.generateDailyPicks(
            tracks = library,
            nowMs = nowMs,
            targetSize = 6,
            epochDay = 42L
        )
        assertTrue("Newly liked 0-play track should enter favorites bucket", "liked_zero" in result.trackIds)
        assertTrue("Newly liked 1-play track should enter favorites bucket", "liked_one" in result.trackIds)
        assertTrue("Favorites bucket count should be >= 2", result.favoritesCount >= 2)
    }

    @Test
    fun `item 3 Similar Vibe feed exposes distinct anchorTrackId for different current songs`() {
        val engine = MusicIntelligenceEngine()
        val library = listOf(
            track("a1", title = "Dawn Echo", artist = "Aria", genre = "Ambient", bpm = 76),
            track("a2", title = "Glass Drift", artist = "Bram", genre = "Ambient", bpm = 78),
            track("b1", title = "Turbo Pulse", artist = "Cora", genre = "Electronic", bpm = 132),
            track("b2", title = "Neon Sprint", artist = "Dax", genre = "Electronic", bpm = 134),
            track("c1", title = "Quiet Pine", artist = "Ema", genre = "Ambient", bpm = 74),
            track("c2", title = "Solar Rush", artist = "Finn", genre = "Electronic", bpm = 130)
        )
        val feedA = engine.generateDiscoverFeed(libraryTracks = library, currentTrackId = "a1")
        val feedB = engine.generateDiscoverFeed(libraryTracks = library, currentTrackId = "b1")
        assertEquals("a1", feedA.anchorTrackId)
        assertEquals("b1", feedB.anchorTrackId)
        assertNotEquals(feedA.anchorTrackId, feedB.anchorTrackId)
        assertEquals("Dawn Echo", feedA.anchorTrackTitle)
        assertEquals("Turbo Pulse", feedB.anchorTrackTitle)
    }

    @Test
    fun `item 4 buildTrackCuesForLockedSection builds cues from locked tracks not stale fresh feed`() {
        val engine = MusicIntelligenceEngine()
        val nowMs = 1_800_000_000_000L
        val lockedTrack = track(
            id = "locked_1",
            title = "Velvet Rain",
            artist = "Mina",
            genre = "Lo-Fi",
            bpm = 84,
            playCount = 5,
            completedPlayCount = 4,
            lastPlayedAt = nowMs - 86_400_000L
        )
        val otherFreshTrack = track(
            id = "fresh_only",
            title = "Other Song",
            artist = "Zed",
            genre = "Rock",
            bpm = 140,
            playCount = 0
        )
        val cues = engine.buildTrackCuesForLockedSection(
            category = DiscoverCategory.MADE_FOR_YOU,
            lockedTracks = listOf(lockedTrack),
            libraryTracks = listOf(lockedTrack, otherFreshTrack),
            nowMs = nowMs
        )
        assertEquals(setOf("locked_1"), cues.keys)
        assertEquals("4 full listens", cues["locked_1"])
    }

    @Test
    fun `item 5 discover refresh nonce persists across PreferencesRepository instances`() = runBlocking {
        prefsRepo.setDiscoverRefreshNonce(7)
        assertEquals(7, PreferencesRepository.readStartupDiscoverRefreshNonce(app))
        val freshInstance = PreferencesRepository(app)
        assertEquals(7, freshInstance.discoverRefreshNonceFlow.first())
    }

    @Test
    fun `item 6 pruneOldSnapshots removes snapshots older than 7 days and keeps recent ones`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        val eightDaysAgo = nowMs - 8L * 24L * 60L * 60L * 1000L
        val twoDaysAgo = nowMs - 2L * 24L * 60L * 60L * 1000L

        db.trackDao().upsertTracks(listOf(trackEntity("t1"), trackEntity("t2")))
        val dao = db.recommendationSnapshotDao()

        dao.lockDailyPicksIfAbsent("2026-12-01", listOf("t1"), createdAtMs = eightDaysAgo)
        dao.lockDailyPicksIfAbsent("2026-12-28", listOf("t2"), createdAtMs = twoDaysAgo)
        dao.lockSessionIfAbsent("sess_old", "made_for_you", listOf("t1"), createdAtMs = eightDaysAgo)
        dao.lockSessionIfAbsent("sess_recent", "made_for_you", listOf("t2"), createdAtMs = twoDaysAgo)

        snapshotRepo.pruneOldSnapshots(nowMs = nowMs)

        assertFalse(dao.hasDailyPicksSnapshot("2026-12-01"))
        assertTrue(dao.hasDailyPicksSnapshot("2026-12-28"))
        assertFalse(dao.hasSessionSnapshot("sess_old"))
        assertTrue(dao.hasSessionSnapshot("sess_recent"))
    }

    @Test
    fun `item 7 short snapshots regenerate when library grows but full snapshot with deleted file does not`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        // Start with 3 tracks -> short daily picks snapshot of size 3
        val initial = listOf(trackEntity("t1"), trackEntity("t2"), trackEntity("t3"))
        db.trackDao().upsertTracks(initial)
        val initialDomain = initial.map { it.toDomain() }

        val firstPicks = snapshotRepo.ensureDailyPicksLocked("2026-12-30", initialDomain, epochDay = 1L, nowMs = nowMs)
        assertEquals(3, firstPicks.size)

        // Library grows to 6 tracks -> short snapshot regenerates to 6
        val grown = initial + listOf(trackEntity("t4"), trackEntity("t5"), trackEntity("t6"))
        db.trackDao().upsertTracks(grown)
        val grownDomain = grown.map { it.toDomain() }

        val regenerated = snapshotRepo.ensureDailyPicksLocked("2026-12-30", grownDomain, epochDay = 1L, nowMs = nowMs)
        assertEquals(6, regenerated.size)

        // Delete t6 from library (rawIds still has 6) and add t7 -> full snapshot must NOT regenerate
        db.trackDao().deleteTrackById("t6")
        db.trackDao().upsertTracks(listOf(trackEntity("t7")))
        val afterDeleteAndAdd = db.trackDao().getAllTracksOnce().map { it.toDomain() }
        val stable = snapshotRepo.ensureDailyPicksLocked("2026-12-30", afterDeleteAndAdd, epochDay = 1L, nowMs = nowMs)
        assertEquals(5, stable.size)
        assertFalse("Full snapshot with deleted file must not regenerate to include t7", stable.any { it.id == "t7" })

        // Session snapshot short -> grows -> regenerates
        val s1 = snapshotRepo.ensureSessionLocked("s_grow", "test", listOf("t1", "t2"), nowMs = nowMs)
        assertEquals(2, s1.size)
        val s2 = snapshotRepo.ensureSessionLocked("s_grow", "test", listOf("t1", "t2", "t3", "t4"), nowMs = nowMs)
        assertEquals(4, s2.size)
    }

    @Test
    fun `item 8 UnicodeWordMatcher rejects substring false positives and matches whole English and Bengali words`() {
        assertFalse(UnicodeWordMatcher.containsWholeTerm("deep meditation guide", "edit"))
        assertFalse(UnicodeWordMatcher.containsWholeTerm("hollow knight theme", "night"))
        assertFalse(UnicodeWordMatcher.containsWholeTerm("midnight train home", "rain"))
        assertFalse(UnicodeWordMatcher.containsWholeTerm("শান্ত রাতের গান", "রাত"))
        assertFalse(UnicodeWordMatcher.containsWholeTerm("প্রথম বৃষ্টি", "বৃষ্ট"))

        assertTrue(UnicodeWordMatcher.containsWholeTerm("radio edit", "edit"))
        assertTrue(UnicodeWordMatcher.containsWholeTerm("late night jazz", "night"))
        assertTrue(UnicodeWordMatcher.containsWholeTerm("soft rain", "rain"))
        assertTrue(UnicodeWordMatcher.containsWholeTerm("midnight after hours mix", "after hours"))
        assertTrue(UnicodeWordMatcher.containsWholeTerm("chill lo-fi beats", "lo-fi"))
        assertTrue(UnicodeWordMatcher.containsWholeTerm("শান্ত রাত গান", "রাত"))
        assertTrue(UnicodeWordMatcher.containsWholeTerm("হালকা বৃষ্টি ধারা", "বৃষ্টি"))

        val meditationTrack = track(id = "med", title = "Deep Meditation", genre = "Wellness")
        val detectedMoods = LocalMoodAndAffinityEngine.classifyTrackMoods(meditationTrack)
        assertFalse(SmartMoodTag.UPBEAT in detectedMoods)
    }

    @Test
    fun `item 9 routine lead fallback avoids heavily skipped tracks and stays within artist limits`() {
        val nowMs = 1_800_000_000_000L
        val library = listOf(
            track("skip_heavy", artist = "Skipper", genre = "Indie", bpm = 120, playCount = 8, completedPlayCount = 0, skipCount = 7, lastPlayedAt = nowMs - 86_400_000L),
            track("good_1", artist = "Alpha", genre = "Indie", bpm = 122, playCount = 5, completedPlayCount = 5, skipCount = 0, lastPlayedAt = nowMs - 86_400_000L),
            track("good_2", artist = "Beta", genre = "Indie", bpm = 124, playCount = 4, completedPlayCount = 4, skipCount = 0, lastPlayedAt = nowMs - 2L * 86_400_000L),
            track("good_3", artist = "Gamma", genre = "Indie", bpm = 118, playCount = 3, completedPlayCount = 3, skipCount = 0, lastPlayedAt = nowMs - 3L * 86_400_000L),
            track("good_4", artist = "Delta", genre = "Indie", bpm = 126, playCount = 3, completedPlayCount = 3, skipCount = 0, lastPlayedAt = nowMs - 4L * 86_400_000L)
        )
        val mixes = RecommendationCore.buildRoutineMixes(
            tracks = library,
            nowMs = nowMs,
            localHourOfDay = 14,
            dayOfWeek = 6
        )
        assertTrue(mixes.isNotEmpty())
        for (mix in mixes) {
            if (mix.tracks.isNotEmpty()) {
                assertNotEquals("skip_heavy", mix.tracks.first().id)
            }
            val maxArtistCount = mix.tracks.groupingBy { it.artist }.eachCount().values.maxOrNull() ?: 0
            assertTrue("Routine mix ${mix.type} exceeded per-artist cap", maxArtistCount <= LocalMoodAndAffinityEngine.MAX_SONGS_PER_ARTIST)
        }
    }

    @Test
    fun `item 10 listening time uses real active deltas without scrub inflation or catalog fallback`() {
        val sample = track("s1", durationMs = 240_000L, playCount = 10, completedPlayCount = 10)
        val insightsNoTelemetry = RecommendationCore.computeListeningInsights(listOf(sample))
        assertEquals(0L, insightsNoTelemetry.totalListeningMs)

        val insightsMeasured = RecommendationCore.computeListeningInsights(listOf(sample), totalListeningMs = 15_500L)
        assertEquals(15_500L, insightsMeasured.totalListeningMs)

        var elapsed = 1_000L
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { elapsed },
            wallTimeMs = { 1_800_000_000_000L }
        )
        tracker.onIsPlayingChanged(true, "s1", 240_000L, 0L)
        elapsed += 2_000L
        val seekActions = tracker.onSeek("s1", isSameTrack = true, positionMs = 180_000L, isUserSeek = true)
        elapsed += 3_000L
        val pauseActions = tracker.onIsPlayingChanged(false, "s1", 240_000L, 183_000L)

        val totalDeltaMs = (seekActions + pauseActions)
            .filterIsInstance<TelemetryAction.ListeningTimeDelta>()
            .sumOf { it.deltaMs }
        assertEquals(5_000L, totalDeltaMs)
    }

    @Test
    fun `item 11 listening insights strings say Hi-Fi instead of lossless`() {
        val title = app.getString(R.string.insight_lossless_hifi)
        val ratio = app.getString(R.string.insight_lossless_ratio, 3, 10)
        assertEquals("Hi-Fi", title)
        assertEquals("3/10 Hi-Fi", ratio)
        assertFalse(title.lowercase().contains("lossless"))
        assertFalse(ratio.lowercase().contains("lossless"))
    }
}
