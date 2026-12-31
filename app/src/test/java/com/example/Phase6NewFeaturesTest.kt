package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.TrackFeedbackDao
import com.example.data.db.TrackFeedbackEntity
import com.example.data.intelligence.MixFlowSequencer
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.RecommendationReasonBuilder
import com.example.data.intelligence.SessionCoCompletionAnalyzer
import com.example.data.intelligence.SongRadioBuilder
import com.example.data.intelligence.TempoSimilarity
import com.example.data.intelligence.TrackFeedbackDecay
import com.example.data.intelligence.TrackFeedbackRecord
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase6NewFeaturesTest {

    private val nowMs = 1_760_000_000_000L
    private val oneDayMs = 86_400_000L

    private fun track(
        id: String,
        title: String = id,
        artist: String = "Artist $id",
        genre: String = "Indie",
        language: String = "English",
        bpm: Int = 0,
        estimatedBpm: Int = 0,
        bpmConfidence: Float = if (estimatedBpm > 0) 0.9f else 0f,
        loudness: Float = -1f,
        brightness: Float = -1f,
        playCount: Int = 0,
        completedPlayCount: Int = 0,
        isFavorite: Boolean = false,
        lastPlayedAt: Long = 0L
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album $id",
        genre = genre,
        language = language,
        durationMs = 200_000L,
        localUriString = "content://cadence/$id",
        bpm = bpm,
        estimatedBpm = estimatedBpm,
        bpmConfidence = bpmConfidence,
        loudness = loudness,
        brightness = brightness,
        playCount = playCount,
        completedPlayCount = completedPlayCount,
        isFavorite = isFavorite,
        lastPlayedAt = lastPlayedAt
    )

    @Test
    fun `tempo similarity handles exact half double and unknown BPM`() {
        val exact = TempoSimilarity.compare(120, 122)
        assertFalse(exact.isHalfOrDouble)
        assertTrue(exact.similarity > 0.95f)
        assertEquals(2, exact.effectiveDeltaBpm)

        val doubleTime = TempoSimilarity.compare(70, 140)
        assertTrue(doubleTime.isHalfOrDouble)
        assertEquals(0, doubleTime.effectiveDeltaBpm)
        assertTrue(doubleTime.similarity > 0.85f)

        val halfTime = TempoSimilarity.compare(140, 72)
        assertTrue(halfTime.isHalfOrDouble)
        assertEquals(4, halfTime.effectiveDeltaBpm)
        assertTrue(halfTime.similarity > 0.80f)

        val unknown = TempoSimilarity.compare(0, 120)
        assertEquals(-1, unknown.effectiveDeltaBpm)
        assertEquals(0f, unknown.similarity, 0.0001f)
    }

    @Test
    fun `song radio combines audio features metadata and session co-completions while suppressing less like this`() {
        val seed = track(
            id = "seed",
            artist = "Anchor Band",
            genre = "Synthwave",
            language = "English",
            bpm = 120,
            loudness = 0.75f,
            brightness = 0.70f
        )
        val closeMatch = track(
            id = "close",
            artist = "Mirror Band",
            genre = "Synthwave",
            language = "English",
            bpm = 122,
            loudness = 0.72f,
            brightness = 0.68f
        )
        val halfTimeMatch = track(
            id = "halftime",
            artist = "Slow Pulse",
            genre = "Ambient",
            language = "Japanese",
            estimatedBpm = 60,
            loudness = 0.70f,
            brightness = 0.66f
        )
        val sessionBuddy = track(
            id = "buddy",
            artist = "Late Night Duo",
            genre = "Jazz",
            language = "Bengali",
            bpm = 90,
            loudness = 0.55f,
            brightness = 0.45f
        )
        val suppressedMatch = track(
            id = "suppressed",
            artist = "Anchor Band",
            genre = "Synthwave",
            language = "English",
            bpm = 120,
            loudness = 0.75f,
            brightness = 0.70f
        )
        val distant = track(
            id = "distant",
            artist = "Noise Act",
            genre = "Metal",
            language = "German",
            bpm = 185,
            loudness = 0.15f,
            brightness = 0.10f
        )

        val events = listOf(
            PlayEventRecord(trackId = "seed", startedAt = nowMs - 2 * oneDayMs, heardMs = 200_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED, source = "player"),
            PlayEventRecord(trackId = "buddy", startedAt = nowMs - 2 * oneDayMs + 210_000L, heardMs = 200_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED, source = "player"),
            PlayEventRecord(trackId = "seed", startedAt = nowMs - oneDayMs, heardMs = 200_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED, source = "player"),
            PlayEventRecord(trackId = "buddy", startedAt = nowMs - oneDayMs + 220_000L, heardMs = 200_000L, durationMs = 200_000L, outcome = PlayEventRecord.OUTCOME_COMPLETED, source = "player")
        )
        val coCounts = SessionCoCompletionAnalyzer.computeCoCompletionCounts("seed", events)
        assertEquals(2, coCounts["buddy"])

        val feedback = listOf(
            TrackFeedbackRecord(trackId = "suppressed", createdAtMs = nowMs - oneDayMs)
        )

        val result = SongRadioBuilder.buildRadio(
            seedTrack = seed,
            libraryTracks = listOf(seed, distant, suppressedMatch, sessionBuddy, halfTimeMatch, closeMatch),
            playEvents = events,
            feedback = feedback,
            nowMs = nowMs,
            maxTracks = 3
        )

        val ids = result.tracks.map { it.id }
        assertFalse("Seed track must not appear in its own radio queue", "seed" in ids)
        assertFalse("Freshly flagged Less like this track must be suppressed", "suppressed" in ids)
        assertTrue("close match should appear in top radio picks", "close" in ids)
        assertTrue("session co-completed track should appear in top radio picks", "buddy" in ids)
        assertTrue("half-time match should appear in top radio picks", "halftime" in ids)
        assertFalse("distant track should rank below top 3", "distant" in ids)
        assertEquals("Often played together", result.reasonsByTrackId["buddy"])
        assertTrue(result.reasonsByTrackId["halftime"]?.contains("Half/double tempo") == true)
    }

    @Test
    fun `mix flow sequencer smooths energy tempo transitions spaces same artist and preserves exact permutation`() {
        val tracks = listOf(
            track("a1", artist = "Artist A", bpm = 80, loudness = 0.25f, brightness = 0.30f),
            track("a2", artist = "Artist A", bpm = 84, loudness = 0.28f, brightness = 0.32f),
            track("b1", artist = "Artist B", bpm = 82, loudness = 0.26f, brightness = 0.31f),
            track("c1", artist = "Artist C", bpm = 128, loudness = 0.78f, brightness = 0.72f),
            track("d1", artist = "Artist D", bpm = 104, loudness = 0.52f, brightness = 0.50f),
            track("e1", artist = "Artist E", bpm = 132, loudness = 0.80f, brightness = 0.75f)
        )

        val ordered = MixFlowSequencer.orderSmoothly(tracks, preferArtistSpacing = true)
        assertEquals(tracks.map { it.id }.toSet(), ordered.map { it.id }.toSet())
        assertEquals(tracks.size, ordered.size)

        // Same-artist tracks (Artist A) must not end up back-to-back
        for (i in 0 until ordered.lastIndex) {
            assertFalse(
                "Adjacent tracks should not share Artist A at index $i",
                ordered[i].artist == ordered[i + 1].artist
            )
        }

        // Smooth ordering should have strictly lower energy jumps than an alternating extreme list
        val jagged = listOf(tracks[0], tracks[5], tracks[1], tracks[3], tracks[2], tracks[4])
        fun totalJump(list: List<Track>): Float =
            list.zipWithNext().sumOf { (x, y) -> abs(MixFlowSequencer.energyProxy(x) - MixFlowSequencer.energyProxy(y)).toDouble() }.toFloat()

        assertTrue(
            "Smoothly ordered mix should have smaller total energy jump than jagged order",
            totalJump(ordered) < totalJump(jagged)
        )
    }

    @Test
    fun `recommendation reason builder stays strictly truthful when metadata is missing`() {
        val unknownSeed = track("s", artist = "Alpha", genre = "Audio", language = "Unknown", bpm = 0, loudness = -1f, brightness = -1f)
        val unknownCand = track("c", artist = "Beta", genre = "Audio", language = "Unknown", bpm = 0, loudness = -1f, brightness = -1f)

        val reason = RecommendationReasonBuilder.buildReason(unknownCand, seedTrack = unknownSeed, coCompletionCount = 0, nowMs = nowMs)
        assertFalse("Must not claim BPM when unknown", reason.contains("BPM", ignoreCase = true))
        assertFalse("Must not claim loudness when unmeasured", reason.contains("loud", ignoreCase = true))
        assertFalse("Must not claim brightness when unmeasured", reason.contains("bright", ignoreCase = true))
        assertFalse("Must not claim session co-play without events", reason.contains("session", ignoreCase = true))
        assertFalse("Must not claim played together without events", reason.contains("together", ignoreCase = true))

        val tempoReason = RecommendationReasonBuilder.buildReason(
            track("m", artist = "Beta", genre = "Rock", language = "Japanese", bpm = 120, loudness = 0.6f, brightness = -1f),
            seedTrack = track("ms", artist = "Alpha", genre = "Pop", language = "Korean", bpm = 121, loudness = 0.61f, brightness = -1f),
            nowMs = nowMs
        )
        assertEquals("Similar tempo · 120 BPM", tempoReason)

        val toneReason = RecommendationReasonBuilder.buildReason(
            track("t", artist = "Beta", genre = "Rock", language = "Japanese", bpm = 0, loudness = 0.62f, brightness = 0.50f),
            seedTrack = track("ts", artist = "Alpha", genre = "Pop", language = "Korean", bpm = 0, loudness = 0.60f, brightness = 0.52f),
            nowMs = nowMs
        )
        assertEquals("Similar loudness & tone", toneReason)

        val unplayedFav = RecommendationReasonBuilder.buildReason(
            track("f", isFavorite = true, playCount = 0, bpm = 0),
            seedTrack = null,
            nowMs = nowMs
        )
        assertEquals("Saved favorite", unplayedFav)
    }

    @Test
    fun `track feedback decay fades smoothly with 30-day half-life and softly affects artist and genre`() {
        assertEquals(1.0f, TrackFeedbackDecay.decayWeight(nowMs, nowMs), 0.001f)
        assertEquals(0.5f, TrackFeedbackDecay.decayWeight(nowMs - 30L * oneDayMs, nowMs), 0.01f)
        assertEquals(0.25f, TrackFeedbackDecay.decayWeight(nowMs - 60L * oneDayMs, nowMs), 0.01f)
        assertTrue(TrackFeedbackDecay.decayWeight(nowMs - 180L * oneDayMs, nowMs) < 0.02f)

        val flagged = track("flag", artist = "Same Artist", genre = "Dream Pop")
        val sameArtist = track("sa", artist = "Same Artist", genre = "Rock")
        val sameGenre = track("sg", artist = "Other Artist", genre = "Dream Pop")
        val unrelated = track("u", artist = "Third Artist", genre = "Classical")
        val byId = listOf(flagged, sameArtist, sameGenre, unrelated).associateBy { it.id }

        val freshMap = TrackFeedbackDecay.buildDirectPenaltyMap(
            listOf(TrackFeedbackRecord("flag", createdAtMs = nowMs)),
            nowMs
        )
        assertTrue(TrackFeedbackDecay.isActivelySuppressed("flag", freshMap))
        assertFalse(TrackFeedbackDecay.isActivelySuppressed("sa", freshMap))
        assertEquals(1.0f, TrackFeedbackDecay.softPenaltyForTrack(flagged, freshMap, byId), 0.01f)
        assertEquals(0.28f, TrackFeedbackDecay.softPenaltyForTrack(sameArtist, freshMap, byId), 0.01f)
        assertEquals(0.10f, TrackFeedbackDecay.softPenaltyForTrack(sameGenre, freshMap, byId), 0.01f)
        assertEquals(0.0f, TrackFeedbackDecay.softPenaltyForTrack(unrelated, freshMap, byId), 0.001f)

        val oldMap = TrackFeedbackDecay.buildDirectPenaltyMap(
            listOf(TrackFeedbackRecord("flag", createdAtMs = nowMs - 75L * oneDayMs)),
            nowMs
        )
        assertFalse("After 75 days feedback fades below direct suppression threshold", TrackFeedbackDecay.isActivelySuppressed("flag", oldMap))
    }

    @Test
    fun `MIGRATION_8_9 preserves data and track_feedback supports insert undo and pruning`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "phase6_migration_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        try {
            // Seed exact v1 schema matching Room definitions, advance to v8 via real migrations
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tracks` (
                        `id` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL,
                        `album` TEXT NOT NULL, `genre` TEXT NOT NULL, `durationMs` INTEGER NOT NULL,
                        `bpm` INTEGER NOT NULL, `artworkResId` INTEGER, `artworkPath` TEXT,
                        `localUriString` TEXT, `folderName` TEXT NOT NULL, `folderPath` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL, `bitrateKbps` INTEGER NOT NULL, `sampleRateHz` INTEGER NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL, `dateAdded` INTEGER NOT NULL, `playCount` INTEGER NOT NULL,
                        `lastPlayedAt` INTEGER NOT NULL, `isFavorite` INTEGER NOT NULL, `synthProfileName` TEXT,
                        `suggestedPaletteId` TEXT NOT NULL, `isUserImported` INTEGER NOT NULL, `dedupeKey` TEXT NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                listOf("title", "artist", "album", "folderPath", "genre", "dedupeKey", "dateAdded", "playCount", "lastPlayedAt")
                    .forEach { col ->
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_$col` ON `tracks` (`$col`)")
                    }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playlist_tracks` (
                        `playlistId` INTEGER NOT NULL, `trackId` TEXT NOT NULL,
                        `position` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`playlistId`, `position`),
                        FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`trackId`) REFERENCES `tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlistId` ON `playlist_tracks` (`playlistId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackId` ON `playlist_tracks` (`trackId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `queue_items` (`position` INTEGER NOT NULL, `trackId` TEXT NOT NULL, PRIMARY KEY(`position`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_queue_items_trackId` ON `queue_items` (`trackId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `saved_folders` (`treeUri` TEXT NOT NULL, `displayName` TEXT NOT NULL, `lastScannedAt` INTEGER NOT NULL, PRIMARY KEY(`treeUri`))"
                )
                db.execSQL(
                    """
                    INSERT INTO `tracks` VALUES (
                        't-v8', 'Keep Song', 'Artist', 'Album', 'Indie', 200000, 110, NULL, NULL,
                        'content://t', 'music', '/music', 'audio/mpeg', 320, 44100, 1000,
                        1700000000, 4, 1700000000, 1, NULL, 'matcha', 1, 'keep song|artist|100'
                    )
                    """.trimIndent()
                )
                db.version = 1
            }

            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbFile.name)
                    .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                            listOf(
                                CadenceDatabase.MIGRATION_1_2,
                                CadenceDatabase.MIGRATION_2_3,
                                CadenceDatabase.MIGRATION_3_4,
                                CadenceDatabase.MIGRATION_4_5,
                                CadenceDatabase.MIGRATION_5_6,
                                CadenceDatabase.MIGRATION_6_7,
                                CadenceDatabase.MIGRATION_7_8
                            ).filter { it.startVersion >= oldVersion && it.endVersion <= newVersion }
                                .forEach { it.migrate(db) }
                        }
                    })
                    .build()
            )
            helper.use {
                val v8Db = it.writableDatabase
                assertEquals(8, v8Db.version)
                v8Db.execSQL(
                    "INSERT INTO play_events (trackId, startedAt, heardMs, durationMs, outcome, source) VALUES ('t-v8', 1750000000000, 195000, 200000, 'completed', 'player')"
                )
            }

            val roomDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbFile.name)
                .addMigrations(CadenceDatabase.MIGRATION_8_9)
                .allowMainThreadQueries()
                .build()
            try {
                assertNotNull(roomDb.trackDao().getTrackById("t-v8"))
                assertEquals(1, roomDb.playEventDao().getEventCount())

                val dao = roomDb.trackFeedbackDao()
                dao.upsertFeedback(TrackFeedbackEntity("t-fresh", TrackFeedbackDao.KIND_LESS_LIKE_THIS, nowMs))
                dao.upsertFeedback(TrackFeedbackEntity("t-old", TrackFeedbackDao.KIND_LESS_LIKE_THIS, nowMs - 200L * oneDayMs))
                assertEquals(2, dao.observeAllFeedback().first().size)

                // Undo removes immediately
                dao.deleteFeedback("t-fresh")
                assertEquals(listOf("t-old"), dao.getAllFeedbackOnce().map { it.trackId })

                // Prune removes feedback older than retention window
                dao.pruneOlderThan(nowMs - TrackFeedbackDao.RETENTION_MS)
                assertTrue(dao.getAllFeedbackOnce().isEmpty())
            } finally {
                roomDb.close()
            }
        } finally {
            File(dbFile.path).delete()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }
}
