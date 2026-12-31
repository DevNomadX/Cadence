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
import com.example.data.db.PlayEventDao
import com.example.data.db.PlayEventEntity
import com.example.data.intelligence.PlayEventHistoryAnalyzer
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.playback.PlaybackTelemetryTracker
import com.example.playback.TelemetryAction
import com.example.playback.TransitionReason
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4ListeningHistoryTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val oneDayMs = RecommendationCore.ONE_DAY_MS
    private val nowMs = 1_760_000_000_000L

    @Test
    fun migration6To7_createsPlayEventsTableWithoutLosingExistingData() = runBlocking {
        val dbFile = File(context.getDatabasePath("phase4_mig_6_7.db").path).apply {
            parentFile?.mkdirs()
            delete()
        }
        try {
            // Seed a full v6 schema via direct SQLite creation + MIGRATION_1_2..5_6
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
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)"
                )
                listOf("title", "artist", "album", "folderPath", "genre", "dedupeKey", "dateAdded", "playCount", "lastPlayedAt")
                    .forEach { col ->
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_$col` ON `tracks` (`$col`)")
                    }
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
                        't-keep', 'Keep Me', 'Artist', 'Album', 'Jazz', 210000, 96, NULL, NULL,
                        'content://media/1', 'Music', '/Music', 'audio/flac', 900, 44100, 1000000,
                        1700000000, 5, 1700000500, 1, NULL, 'matcha', 1, 'keep me|artist|105'
                    )
                    """.trimIndent()
                )
                db.version = 1
            }

            // Advance the seeded v1 database to v6 so Room specifically validates MIGRATION_6_7
            val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.name)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        listOf(
                            CadenceDatabase.MIGRATION_1_2,
                            CadenceDatabase.MIGRATION_2_3,
                            CadenceDatabase.MIGRATION_3_4,
                            CadenceDatabase.MIGRATION_4_5,
                            CadenceDatabase.MIGRATION_5_6
                        ).filter { it.startVersion >= oldVersion && it.endVersion <= newVersion }
                            .forEach { it.migrate(db) }
                    }
                })
                .build()
            val helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
            helper.use {
                val upgradedDb = it.writableDatabase
                assertEquals(6, upgradedDb.version)
            }

            val roomDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbFile.name)
                .addMigrations(
                    CadenceDatabase.MIGRATION_6_7,
                    CadenceDatabase.MIGRATION_7_8,
                    CadenceDatabase.MIGRATION_8_9
                )
                .allowMainThreadQueries()
                .build()
            try {
                val track = roomDb.trackDao().getTrackById("t-keep")
                assertNotNull(track)
                assertEquals("Keep Me", track!!.title)
                assertEquals(5, track.playCount)

                val eventId = roomDb.playEventDao().insertPlayEvent(
                    PlayEventEntity(
                        trackId = "t-keep",
                        startedAt = nowMs - 60_000L,
                        heardMs = 55_000L,
                        durationMs = 210_000L,
                        outcome = PlayEventRecord.OUTCOME_PARTIAL,
                        source = PlayEventRecord.SOURCE_PLAYER
                    )
                )
                assertTrue(eventId > 0L)
                assertEquals(55_000L, roomDb.playEventDao().getTotalHeardMsOnce())
            } finally {
                roomDb.close()
            }
        } finally {
            dbFile.delete()
            File("${dbFile.path}-wal").delete()
            File("${dbFile.path}-shm").delete()
        }
    }

    @Test
    fun playEventDao_enforces180DayRetentionAndMaxRowCap() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.playEventDao()
            val cutoffMs = nowMs - PlayEventDao.RETENTION_MS

            // Insert 1 expired row (181 days old)
            dao.insertPlayEvent(
                PlayEventEntity(
                    trackId = "old",
                    startedAt = nowMs - 181L * oneDayMs,
                    heardMs = 30_000L,
                    durationMs = 180_000L,
                    outcome = PlayEventRecord.OUTCOME_COMPLETED,
                    source = PlayEventRecord.SOURCE_PLAYER
                )
            )
            // Insert 7 valid rows within retention window
            for (i in 1..7) {
                dao.insertAndPrune(
                    event = PlayEventEntity(
                        trackId = "t_$i",
                        startedAt = nowMs - (10L - i) * oneDayMs,
                        heardMs = i * 10_000L,
                        durationMs = 180_000L,
                        outcome = PlayEventRecord.OUTCOME_COMPLETED,
                        source = PlayEventRecord.SOURCE_PLAYER
                    ),
                    cutoffMs = cutoffMs,
                    maxRows = 5
                )
            }

            val retained = dao.getEventsSince(0L)
            assertEquals(5, retained.size)
            assertEquals(listOf("t_7", "t_6", "t_5", "t_4", "t_3"), retained.map { it.trackId })
            assertEquals(250_000L, dao.getTotalHeardMsOnce())
        } finally {
            db.close()
        }
    }

    @Test
    fun telemetryTracker_emitsPlayEventExactlyOncePerSessionAndSkipsRestore() {
        var elapsed = 1_000L
        var wall = nowMs
        val tracker = PlaybackTelemetryTracker(
            elapsedRealtimeMs = { elapsed },
            wallTimeMs = { wall }
        )

        // Cold-start queue restore while paused must emit zero PlayEventLogged rows
        val restoreActions = tracker.onMediaItemTransition(
            newTrackId = "t1",
            newDurationMs = 100_000L,
            reason = TransitionReason.PLAYLIST_CHANGED,
            isPlayingNow = false
        )
        assertTrue(restoreActions.filterIsInstance<TelemetryAction.PlayEventLogged>().isEmpty())

        // Start playing from widget
        tracker.onIsPlayingChanged(true, "t1", 100_000L, 0L, source = PlayEventRecord.SOURCE_WIDGET)
        // Advance in 4s steps to respect PlaybackTelemetryTracker's 5s single-tick delta cap
        repeat(3) { step ->
            elapsed += 4_000L
            wall += 4_000L
            tracker.onTick("t1", 100_000L, (step + 1) * 4_000L)
        }
        // Pause + resume keeps the same session (no duplicate play event)
        val pauseActions = tracker.onIsPlayingChanged(false, "t1", 100_000L, 12_000L)
        assertTrue(pauseActions.filterIsInstance<TelemetryAction.PlayEventLogged>().isEmpty())
        tracker.onIsPlayingChanged(true, "t1", 100_000L, 12_000L)

        // User skips early via seek/next to t2
        val skipActions = tracker.onMediaItemTransition(
            newTrackId = "t2",
            newDurationMs = 30_000L,
            reason = TransitionReason.SEEK,
            isPlayingNow = true
        )
        val loggedSkip = skipActions.filterIsInstance<TelemetryAction.PlayEventLogged>()
        assertEquals(1, loggedSkip.size)
        assertEquals("t1", loggedSkip.first().event.trackId)
        assertEquals(PlayEventRecord.OUTCOME_EARLY_SKIP, loggedSkip.first().event.outcome)
        assertEquals(PlayEventRecord.SOURCE_WIDGET, loggedSkip.first().event.source)
        assertEquals(12_000L, loggedSkip.first().event.heardMs)

        // Play t2 past 80% in ticks, then natural end logs one "completed" event with full heardMs
        var elapsedTick = 0
        while (elapsedTick < 6) {
            elapsed += 5_000L
            wall += 5_000L
            val tickActions = tracker.onTick("t2", 30_000L, (elapsedTick + 1) * 5_000L)
            assertTrue(tickActions.filterIsInstance<TelemetryAction.PlayEventLogged>().isEmpty())
            elapsedTick++
        }
        val endActions = tracker.onPlaybackEnded("t2", 30_000L)
        val loggedEnd = endActions.filterIsInstance<TelemetryAction.PlayEventLogged>()
        assertEquals(1, loggedEnd.size)
        assertEquals("t2", loggedEnd.first().event.trackId)
        assertEquals(PlayEventRecord.OUTCOME_COMPLETED, loggedEnd.first().event.outcome)
        assertEquals(PlayEventRecord.SOURCE_SEEK, loggedEnd.first().event.source)
        assertEquals(30_000L, loggedEnd.first().event.heardMs)
        // Subsequent stop after ended must NOT emit a duplicate row
        assertTrue(tracker.onStop(30_000L).filterIsInstance<TelemetryAction.PlayEventLogged>().isEmpty())
    }

    @Test
    fun historyAnalyzer_fallsBackUntilEnoughEventsExist_thenAppliesPerEventDecayAndListeningTime() {
        val track = Track(
            id = "t_decay",
            title = "Song",
            artist = "Artist",
            album = "Album",
            genre = "Lo-Fi",
            bpm = 78,
            durationMs = 180_000L,
            playCount = 6,
            completedPlayCount = 5,
            skipCount = 1,
            lastPlayedAt = nowMs - 1L * oneDayMs
        )
        val maskMap = mapOf(track.id to TrackFeatureMatrix.encodeCategoryBitmask(track))

        // Below threshold (< 10 events): falls back to legacy rules & DataStore listening time
        val sparseEvents = List(5) { i ->
            PlayEventRecord(
                trackId = track.id,
                startedAt = nowMs - (i + 1) * oneDayMs,
                heardMs = 20_000L,
                durationMs = 180_000L,
                outcome = PlayEventRecord.OUTCOME_COMPLETED,
                source = PlayEventRecord.SOURCE_PLAYER
            )
        }
        val sparseProfile = PlayEventHistoryAnalyzer.buildProfile(sparseEvents, maskMap, nowMs)
        assertFalse(sparseProfile.hasEnoughHistoryForDecay)
        assertFalse(sparseProfile.hasEnoughHistoryForTimeHabits)
        assertNull(sparseProfile.decayStatsFor(track.id))
        assertNull(sparseProfile.timeOfDayWeightOrNull(TimeOfDayCategory.LATE_NIGHT, maskMap[track.id]!!))
        assertEquals(
            999_000L,
            PlayEventHistoryAnalyzer.resolveEffectiveListeningMs(
                historyHeardMs = sparseProfile.totalHeardMs,
                fallbackMeasuredMs = 999_000L,
                historyEventCount = sparseProfile.eventCount
            )
        )

        // Enough events (>= 10): 5 old completions (60d ago) + 1 fresh skip (1d ago) + 4 other events
        val richEvents = buildList {
            repeat(5) { i ->
                add(
                    PlayEventRecord(
                        trackId = track.id,
                        startedAt = nowMs - (60L + i) * oneDayMs,
                        heardMs = 180_000L,
                        durationMs = 180_000L,
                        outcome = PlayEventRecord.OUTCOME_COMPLETED,
                        source = PlayEventRecord.SOURCE_PLAYER
                    )
                )
            }
            add(
                PlayEventRecord(
                    trackId = track.id,
                    startedAt = nowMs - 1L * oneDayMs,
                    heardMs = 10_000L,
                    durationMs = 180_000L,
                    outcome = PlayEventRecord.OUTCOME_EARLY_SKIP,
                    source = PlayEventRecord.SOURCE_SEEK
                )
            )
            repeat(4) { i ->
                add(
                    PlayEventRecord(
                        trackId = "other_$i",
                        startedAt = nowMs - 2L * oneDayMs,
                        heardMs = 100_000L,
                        durationMs = 180_000L,
                        outcome = PlayEventRecord.OUTCOME_COMPLETED,
                        source = PlayEventRecord.SOURCE_AUTO
                    )
                )
            }
        }
        val richProfile = PlayEventHistoryAnalyzer.buildProfile(richEvents, maskMap, nowMs)
        assertTrue(richProfile.hasEnoughHistoryForDecay)
        val stats = richProfile.decayStatsFor(track.id)!!
        // 5 completions from ~60 days ago decay to ~1.2 instead of 5.0!
        assertTrue("Expected decayed completions < 1.5 but got ${stats.effectiveCompleted}", stats.effectiveCompleted < 1.5)
        assertTrue("Expected fresh skip near 1.0 but got ${stats.effectiveSkips}", stats.effectiveSkips > 0.9)

        // Listening time uses real summed heardMs (1,310,000ms) when larger than fallback
        assertEquals(1_310_000L, richProfile.totalHeardMs)
        assertEquals(
            1_310_000L,
            PlayEventHistoryAnalyzer.resolveEffectiveListeningMs(
                historyHeardMs = richProfile.totalHeardMs,
                fallbackMeasuredMs = 500_000L,
                historyEventCount = richProfile.eventCount
            )
        )
        // And never regresses a larger pre-upgrade DataStore measured total
        assertEquals(
            5_000_000L,
            PlayEventHistoryAnalyzer.resolveEffectiveListeningMs(
                historyHeardMs = richProfile.totalHeardMs,
                fallbackMeasuredMs = 5_000_000L,
                historyEventCount = richProfile.eventCount
            )
        )

        // Per-event decay lowers track score compared to treating all 5 old completions as 1 day old
        val legacyBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = track,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            historyProfile = null
        )
        val historyBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = track,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.AFTERNOON,
            historyProfile = richProfile
        )
        assertTrue(
            "Per-event decayed score (${historyBreakdown.score}) should be lower than single-timestamp score (${legacyBreakdown.score})",
            historyBreakdown.score < legacyBreakdown.score
        )
    }

    @Test
    fun historyAnalyzer_learnsTimeOfDayHabitsOverDefaultRulesWhenEnoughEventsExist() {
        val upbeatTrack = Track(
            id = "upbeat",
            title = "Night Club Runner",
            artist = "DJ",
            album = "Pulse",
            genre = "Techno",
            bpm = 132,
            durationMs = 200_000L
        )
        val calmTrack = Track(
            id = "calm",
            title = "Sleep Rain",
            artist = "Ambient",
            album = "Quiet",
            genre = "Ambient",
            bpm = 64,
            durationMs = 200_000L
        )
        val maskMap = mapOf(
            upbeatTrack.id to TrackFeatureMatrix.encodeCategoryBitmask(upbeatTrack),
            calmTrack.id to TrackFeatureMatrix.encodeCategoryBitmask(calmTrack)
        )

        // User consistently completes UPBEAT tracks at 23:00 (LATE_NIGHT) and skips CALM tracks at night,
        // while completing CALM tracks at 09:00 (MORNING)
        val cal = Calendar.getInstance()
        cal.timeInMillis = nowMs
        cal.set(Calendar.HOUR_OF_DAY, 23)
        val nightMs = cal.timeInMillis
        cal.set(Calendar.HOUR_OF_DAY, 9)
        val morningMs = cal.timeInMillis

        val events = buildList {
            repeat(8) {
                add(PlayEventRecord(upbeatTrack.id, nightMs - it * oneDayMs, 190_000L, 200_000L, PlayEventRecord.OUTCOME_COMPLETED, PlayEventRecord.SOURCE_PLAYER))
            }
            repeat(4) {
                add(PlayEventRecord(calmTrack.id, nightMs - it * oneDayMs, 10_000L, 200_000L, PlayEventRecord.OUTCOME_EARLY_SKIP, PlayEventRecord.SOURCE_SEEK))
            }
            repeat(8) {
                add(PlayEventRecord(calmTrack.id, morningMs - it * oneDayMs, 190_000L, 200_000L, PlayEventRecord.OUTCOME_COMPLETED, PlayEventRecord.SOURCE_PLAYER))
            }
            repeat(4) {
                add(PlayEventRecord(upbeatTrack.id, morningMs - it * oneDayMs, 10_000L, 200_000L, PlayEventRecord.OUTCOME_EARLY_SKIP, PlayEventRecord.SOURCE_SEEK))
            }
        }

        val profile = PlayEventHistoryAnalyzer.buildProfile(events, maskMap, nowMs + oneDayMs)
        assertTrue(profile.hasEnoughHistoryForTimeHabits)

        val nightUpbeatWeight = profile.timeOfDayWeightOrNull(TimeOfDayCategory.LATE_NIGHT, maskMap[upbeatTrack.id]!!)!!
        val nightCalmWeight = profile.timeOfDayWeightOrNull(TimeOfDayCategory.LATE_NIGHT, maskMap[calmTrack.id]!!)!!
        assertTrue(
            "Learned LATE_NIGHT weight should favor upbeat ($nightUpbeatWeight) over calm ($nightCalmWeight)",
            nightUpbeatWeight > nightCalmWeight
        )

        val defaultNightUpbeat = RecommendationCore.computeTimeOfDayWeight(maskMap[upbeatTrack.id]!!, TimeOfDayCategory.LATE_NIGHT)
        val defaultNightCalm = RecommendationCore.computeTimeOfDayWeight(maskMap[calmTrack.id]!!, TimeOfDayCategory.LATE_NIGHT)
        assertTrue(defaultNightCalm > defaultNightUpbeat)

        val upbeatNightBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = upbeatTrack,
            nowMs = nowMs + oneDayMs,
            timeOfDay = TimeOfDayCategory.LATE_NIGHT,
            historyProfile = profile
        )
        val calmNightBreakdown = RecommendationCore.computeAffinityBreakdown(
            track = calmTrack,
            nowMs = nowMs + oneDayMs,
            timeOfDay = TimeOfDayCategory.LATE_NIGHT,
            historyProfile = profile
        )
        assertTrue(
            "Learned LATE_NIGHT habit should boost upbeat (${upbeatNightBreakdown.timeOfDayBoost}) over calm (${calmNightBreakdown.timeOfDayBoost})",
            upbeatNightBreakdown.timeOfDayBoost > calmNightBreakdown.timeOfDayBoost
        )
    }
}
