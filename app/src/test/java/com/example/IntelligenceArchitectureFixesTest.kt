package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.StableList
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.TrackEntity
import com.example.data.intelligence.DiscoverTuneConfig
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.RawPlaybackEvent
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.RecommendationSnapshotRepository
import com.example.data.intelligence.SmartMoodTag
import com.example.data.intelligence.TrackFeedbackRecord
import com.example.data.library.LibraryRepository
import com.example.data.recap.ListeningRecapRenderer
import com.example.data.recap.RecapPeriod
import com.example.playback.CadencePlaybackService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IntelligenceArchitectureFixesTest {

    private lateinit var app: Application
    private lateinit var db: CadenceDatabase
    private lateinit var prefsRepo: PreferencesRepository
    private lateinit var libraryRepo: LibraryRepository
    private lateinit var snapshotRepo: RecommendationSnapshotRepository
    private lateinit var engine: MusicIntelligenceEngine

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(app, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = PreferencesRepository(app)
        runBlocking { prefsRepo.clearAllForTesting() }
        libraryRepo = LibraryRepository(
            context = app,
            preferencesRepository = prefsRepo,
            injectedDatabase = db
        )
        snapshotRepo = RecommendationSnapshotRepository(
            snapshotDao = db.recommendationSnapshotDao(),
            trackDao = db.trackDao()
        )
        engine = MusicIntelligenceEngine()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun trackEntity(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist $id",
        genre: String = "Indie",
        playCount: Int = 0,
        completedPlayCount: Int = 0,
        skipCount: Int = 0,
        lastPlayedAt: Long = 0L,
        affinityScore: Float = 0f,
        isFavorite: Boolean = false,
        mimeType: String = "audio/mpeg",
        bitrateKbps: Int = 192
    ) = TrackEntity(
        id = id,
        title = title,
        artist = artist,
        album = "Album $id",
        genre = genre,
        durationMs = 200_000L,
        bpm = 110,
        artworkResId = null,
        artworkPath = null,
        localUriString = "file:///$id.mp3",
        folderName = "Music",
        folderPath = "/music",
        mimeType = mimeType,
        bitrateKbps = bitrateKbps,
        sampleRateHz = 44_100,
        fileSizeBytes = 4_000_000L,
        dateAdded = 1_700_000_000L,
        playCount = playCount,
        completedPlayCount = completedPlayCount,
        skipCount = skipCount,
        lastPlayedAt = lastPlayedAt,
        affinityScore = affinityScore,
        isFavorite = isFavorite,
        suggestedPaletteId = "cobalt",
        isUserImported = true,
        dedupeKey = "dedupe_$id"
    )

    private fun track(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist $id",
        genre: String = "Indie",
        codec: String = "MP3",
        mimeType: String = "audio/mpeg",
        bitrateKbps: Int = 192,
        sampleRateHz: Int = 44_100,
        isFavorite: Boolean = false,
        playCount: Int = 0,
        completedPlayCount: Int = 0,
        lastPlayedAt: Long = 0L
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album $id",
        genre = genre,
        durationMs = 200_000L,
        bpm = 112,
        localUriString = "file:///$id.mp3",
        folderPath = "/music",
        codec = codec,
        mimeType = mimeType,
        bitrateKbps = bitrateKbps,
        sampleRateHz = sampleRateHz,
        isFavorite = isFavorite,
        playCount = playCount,
        completedPlayCount = completedPlayCount,
        lastPlayedAt = lastPlayedAt,
        moodTags = StableList(listOf(SmartMoodTag.SOULFUL))
    )

    @Test
    fun `pauseListeningHistory gates all four history telemetry sinks but keeps position checkpoint active`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        db.trackDao().upsertTracks(listOf(trackEntity("t1")))
        val sink = CadencePlaybackService.createDefaultTelemetrySink(prefsRepo, libraryRepo)

        prefsRepo.setPauseListeningHistoryEnabled(true)

        sink.onPlayStarted("t1", nowMs)
        sink.onPlaybackEvent(
            RawPlaybackEvent(
                trackId = "t1",
                activePlayDurationMs = 190_000L,
                trackDurationMs = 200_000L,
                wasScrubJump = false,
                wasUserSkip = false,
                timestampMs = nowMs
            )
        )
        sink.onListeningTimeAdded(60_000L)
        sink.onPlayEventLogged(
            PlayEventRecord(
                trackId = "t1",
                startedAt = nowMs,
                heardMs = 190_000L,
                durationMs = 200_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            )
        )
        sink.onPositionCheckpoint("t1", 73_500L)

        val storedTrack = db.trackDao().getAllTracksOnce().single { it.id == "t1" }
        assertEquals(0, storedTrack.playCount)
        assertEquals(0, storedTrack.completedPlayCount)
        assertEquals(0, storedTrack.skipCount)
        assertEquals(0L, storedTrack.lastPlayedAt)
        assertEquals(0f, storedTrack.affinityScore, 0.0001f)
        assertEquals(0L, prefsRepo.totalListeningMsFlow.first())
        assertTrue(db.playEventDao().getEventsSince(0L).isEmpty())

        val playbackPrefs = prefsRepo.playbackPreferencesFlow.first()
        assertEquals("t1", playbackPrefs.lastTrackId)
        assertEquals(73_500L, playbackPrefs.lastPositionMs)
    }

    @Test
    fun `resetListeningHistory clears play_events, totalListeningMs, and per-track counters while preserving favorites and playlists`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        db.trackDao().upsertTracks(
            listOf(
                trackEntity(
                    id = "fav1",
                    playCount = 12,
                    completedPlayCount = 9,
                    skipCount = 2,
                    lastPlayedAt = nowMs - 10_000L,
                    affinityScore = 0.88f,
                    isFavorite = true
                ),
                trackEntity(
                    id = "norm1",
                    playCount = 5,
                    completedPlayCount = 3,
                    skipCount = 1,
                    lastPlayedAt = nowMs - 20_000L,
                    affinityScore = 0.42f,
                    isFavorite = false
                )
            )
        )
        val playlistId = libraryRepo.createPlaylist("Roadtrip", listOf("fav1", "norm1"))
        prefsRepo.addListeningTimeMs(125_000L)
        libraryRepo.recordPlayEvent(
            PlayEventRecord(
                trackId = "fav1",
                startedAt = nowMs - 10_000L,
                heardMs = 125_000L,
                durationMs = 200_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            )
        )

        val deletedEvents = libraryRepo.resetListeningHistory()
        prefsRepo.resetListeningTimeMs()

        assertEquals(1, deletedEvents)
        assertTrue(db.playEventDao().getEventsSince(0L).isEmpty())
        assertEquals(0L, prefsRepo.totalListeningMsFlow.first())

        val tracksAfter = db.trackDao().getAllTracksOnce().associateBy { it.id }
        val favAfter = tracksAfter.getValue("fav1")
        assertEquals(0, favAfter.playCount)
        assertEquals(0, favAfter.completedPlayCount)
        assertEquals(0, favAfter.skipCount)
        assertEquals(0L, favAfter.lastPlayedAt)
        assertEquals(0f, favAfter.affinityScore, 0.0001f)
        assertTrue("Favorites must survive history reset", favAfter.isFavorite)

        val normAfter = tracksAfter.getValue("norm1")
        assertEquals(0, normAfter.playCount)
        assertEquals(0, normAfter.completedPlayCount)
        assertEquals(0, normAfter.skipCount)
        assertEquals(0L, normAfter.lastPlayedAt)
        assertEquals(0f, normAfter.affinityScore, 0.0001f)
        assertFalse(normAfter.isFavorite)

        val playlists = db.playlistDao().observePlaylistsWithCounts().first()
        assertEquals(1, playlists.size)
        assertEquals(playlistId, playlists.single().id)
        assertEquals(2, playlists.single().trackCount)
    }

    @Test
    fun `track_feedback suppression is applied before locking in Discover, Smart Mix, and Daily Picks`() = runBlocking {
        val nowMs = 1_800_000_000_000L
        val suppressedId = "sup_1"
        val entities = (1..12).map { i ->
            val id = if (i == 1) suppressedId else "t_$i"
            trackEntity(
                id = id,
                title = "Song $id",
                artist = "Artist $i",
                genre = if (i <= 6) "Indie" else "Electronic",
                isFavorite = i <= 4,
                playCount = 10 - (i % 5),
                completedPlayCount = 8 - (i % 4),
                lastPlayedAt = nowMs - i * 86_400_000L
            )
        }
        db.trackDao().upsertTracks(entities)
        val tracks = entities.map { it.toDomain() }
        val feedback = listOf(TrackFeedbackRecord(trackId = suppressedId, createdAtMs = nowMs - 1_000L))

        // 1. Discover feed excludes suppressed track before building sections
        val feed = engine.generateDiscoverFeed(
            libraryTracks = tracks,
            nowMs = nowMs,
            feedback = feedback
        )
        val allDiscoverIds = feed.sections.flatMap { section -> section.tracks.map { it.id } } +
            feed.moodPlaylists.flatMap { playlist -> playlist.tracks.map { it.id } } +
            feed.routineMixes.flatMap { mix -> mix.tracks.map { it.id } }
        assertFalse("Suppressed track must never appear in Discover feed", suppressedId in allDiscoverIds)

        // 2. Smart Mix snapshot keeps full target size and excludes suppressed track
        val (smartMix, _) = snapshotRepo.createLockedTunedSession(
            sessionId = "smart_test_1",
            contextKey = "tuned",
            eligibleTracks = tracks,
            tuneConfig = DiscoverTuneConfig(),
            nowMs = nowMs,
            feedback = feedback,
            engine = engine
        )
        assertEquals(RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE, smartMix.size)
        assertFalse("Suppressed track must never appear in Smart Mix", smartMix.any { it.id == suppressedId })

        // 3. Daily Picks locks full size without suppressed track
        val daily = snapshotRepo.ensureDailyPicksLocked(
            dateKey = "2026-12-31",
            eligibleTracks = tracks,
            epochDay = 20_818L,
            nowMs = nowMs,
            feedback = feedback,
            engine = engine
        )
        assertEquals(RecommendationCore.DAILY_PICKS_MAX_SIZE, daily.size)
        assertFalse("Suppressed track must never appear in Daily Picks", daily.any { it.id == suppressedId })

        // 4. If an already-locked Daily Picks track becomes suppressed, snapshot regenerates full-sized without it
        val newlySuppressedId = daily.first().id
        val updatedFeedback = feedback + TrackFeedbackRecord(trackId = newlySuppressedId, createdAtMs = nowMs)
        val regeneratedDaily = snapshotRepo.ensureDailyPicksLocked(
            dateKey = "2026-12-31",
            eligibleTracks = tracks,
            epochDay = 20_818L,
            nowMs = nowMs,
            feedback = updatedFeedback,
            engine = engine
        )
        assertEquals(RecommendationCore.DAILY_PICKS_MAX_SIZE, regeneratedDaily.size)
        assertFalse(regeneratedDaily.any { it.id == suppressedId })
        assertFalse(regeneratedDaily.any { it.id == newlySuppressedId })

        // 5. refreshNonce creates a fresh Daily Picks snapshot key
        val refreshedDaily = snapshotRepo.ensureDailyPicksLocked(
            dateKey = "2026-12-31",
            eligibleTracks = tracks,
            epochDay = 20_818L,
            nowMs = nowMs,
            feedback = updatedFeedback,
            refreshNonce = 1,
            engine = engine
        )
        assertEquals(RecommendationCore.DAILY_PICKS_MAX_SIZE, refreshedDaily.size)
        assertTrue(db.recommendationSnapshotDao().hasDailyPicksSnapshot("2026-12-31:r1"))
    }

    @Test
    fun `recap and insights share Hi-Fi definition, excluded genres, and window-scoped Hi-Fi percentage`() {
        val nowMs = 1_800_000_000_000L
        val day = RecommendationCore.ONE_DAY_MS

        val t320Audio = track(
            id = "hi320",
            artist = "Unknown Artist",
            genre = "Audio",
            codec = "MP3",
            bitrateKbps = 320,
            playCount = 3,
            completedPlayCount = 3
        )
        val tFlacUnknownGenre = track(
            id = "flac1",
            artist = "Mira",
            genre = "Unknown Genre",
            codec = "FLAC",
            mimeType = "audio/flac",
            bitrateKbps = 900,
            playCount = 2,
            completedPlayCount = 2
        )
        val tLossyPop = track(
            id = "pop1",
            artist = "Leo",
            genre = "Pop",
            codec = "MP3",
            bitrateKbps = 128,
            playCount = 1,
            completedPlayCount = 1
        )
        val tOutsideWindowFlac = track(
            id = "oldFlac",
            artist = "Ancient",
            genre = "Jazz",
            codec = "FLAC",
            mimeType = "audio/flac",
            bitrateKbps = 1000,
            playCount = 10,
            completedPlayCount = 10
        )
        val library = listOf(t320Audio, tFlacUnknownGenre, tLossyPop, tOutsideWindowFlac)

        val events = listOf(
            // 7-day window: only t320Audio (Hi-Fi via 320kbps) and tLossyPop (non-Hi-Fi) -> 1/2 = 50%
            PlayEventRecord(
                trackId = "hi320",
                startedAt = nowMs - 1L * day,
                heardMs = 180_000L,
                durationMs = 200_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            ),
            PlayEventRecord(
                trackId = "pop1",
                startedAt = nowMs - 2L * day,
                heardMs = 180_000L,
                durationMs = 200_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            ),
            // 30-day window adds tFlacUnknownGenre -> 2/3 = 66%
            PlayEventRecord(
                trackId = "flac1",
                startedAt = nowMs - 14L * day,
                heardMs = 180_000L,
                durationMs = 200_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            ),
            // Outside 30-day window (must NOT inflate recap Hi-Fi % or top genre)
            PlayEventRecord(
                trackId = "oldFlac",
                startedAt = nowMs - 45L * day,
                heardMs = 600_000L,
                durationMs = 200_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            )
        )

        val insights = engine.buildListeningInsights(library, totalListeningMs = 540_000L)
        assertEquals(3, insights.hiFiTrackCount) // 320kbps MP3 + 2 FLACs
        assertEquals("Jazz", insights.topGenre) // Audio & Unknown Genre excluded

        val weekly = ListeningRecapRenderer.buildPeriodRecap(RecapPeriod.WEEKLY, events, library, nowMs)
        assertEquals(50, weekly.hiFiPercentage)
        assertEquals("Pop", weekly.topGenre) // "Audio" excluded
        assertEquals("Leo", weekly.topArtist) // "Unknown Artist" excluded

        val monthly = engine.buildPeriodRecap(RecapPeriod.MONTHLY, events, library, nowMs)
        assertEquals(67, monthly.hiFiPercentage)
        assertEquals("Pop", monthly.topGenre) // "Audio" and "Unknown Genre" excluded
        assertEquals(monthly, ListeningRecapRenderer.buildPeriodRecap(RecapPeriod.MONTHLY, events, library, nowMs))
    }
}
