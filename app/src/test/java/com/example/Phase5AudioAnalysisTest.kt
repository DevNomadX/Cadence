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
import com.example.data.db.PlayEventEntity
import com.example.data.db.TrackEntity
import com.example.data.intelligence.PlayEventRecord
import com.example.data.library.AnalysisConditionChecker
import com.example.data.library.AnalysisPauseReason
import com.example.data.library.AudioAnalysisResult
import com.example.data.library.AudioAnalysisRunner
import com.example.data.library.AudioSampleDecoder
import com.example.data.library.AudioSignalAnalyzer
import com.example.data.library.StreamingAudioFeatureAccumulator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase5AudioAnalysisTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun clickTracks_detectAccurateBpmWithHighConfidenceAcrossTemposAndSampleRates() {
        val cases = listOf(
            72 to 44_100,
            96 to 44_100,
            120 to 44_100,
            138 to 48_000,
            165 to 22_050
        )
        for ((targetBpm, sampleRate) in cases) {
            val pcm = generateClickTrack(bpm = targetBpm, durationSec = 24, sampleRateHz = sampleRate)
            val result = AudioSignalAnalyzer.analyzeMonoSamples(pcm, sampleRate)
            assertTrue(
                "Target $targetBpm BPM @ $sampleRate Hz -> got ${result.estimatedBpm} (conf=${result.bpmConfidence})",
                abs(result.estimatedBpm - targetBpm) <= 2
            )
            assertTrue(
                "Expected high confidence for $targetBpm BPM @ $sampleRate Hz, got ${result.bpmConfidence}",
                result.bpmConfidence >= 0.55f
            )
            assertTrue("Expected measured loudness in 0..1, got ${result.loudness}", result.loudness in 0.01f..1f)
            assertTrue("Expected measured brightness in 0..1, got ${result.brightness}", result.brightness in 0f..1f)
        }
    }

    @Test
    fun silencePureToneAndWhiteNoise_doNotHallucinateBpm() {
        val sr = 22_050
        val silence = FloatArray(sr * 12)
        val silenceRes = AudioSignalAnalyzer.analyzeMonoSamples(silence, sr)
        assertEquals(0, silenceRes.estimatedBpm)
        assertEquals(0f, silenceRes.bpmConfidence, 0.0001f)
        assertEquals(0f, silenceRes.loudness, 0.0001f)

        val sine = generateSineTone(freqHz = 440.0, amplitude = 0.35, durationSec = 12, sampleRateHz = sr)
        val sineRes = AudioSignalAnalyzer.analyzeMonoSamples(sine, sr)
        assertEquals(0, sineRes.estimatedBpm)

        val rng = Random(42)
        val noise = FloatArray(sr * 12) { (rng.nextFloat() * 2f - 1f) * 0.25f }
        val noiseRes = AudioSignalAnalyzer.analyzeMonoSamples(noise, sr)
        assertTrue(
            "Expected noise BPM indeterminate or low confidence, got bpm=${noiseRes.estimatedBpm}, conf=${noiseRes.bpmConfidence}",
            noiseRes.estimatedBpm == 0 || noiseRes.bpmConfidence < Track.MIN_BPM_ESTIMATE_CONFIDENCE
        )
    }

    @Test
    fun loudnessAndBrightness_arePhysicallyOrderedAndSampleRateInvariant() {
        val quiet = generateSineTone(freqHz = 1000.0, amplitude = 0.03, durationSec = 6, sampleRateHz = 44_100)
        val loud = generateSineTone(freqHz = 1000.0, amplitude = 0.45, durationSec = 6, sampleRateHz = 44_100)
        val quietRes = AudioSignalAnalyzer.analyzeMonoSamples(quiet, 44_100)
        val loudRes = AudioSignalAnalyzer.analyzeMonoSamples(loud, 44_100)
        assertTrue("Expected loud (${loudRes.loudness}) > quiet (${quietRes.loudness})", loudRes.loudness > quietRes.loudness + 0.3f)

        val dark44 = AudioSignalAnalyzer.analyzeMonoSamples(
            generateSineTone(freqHz = 250.0, amplitude = 0.3, durationSec = 4, sampleRateHz = 44_100),
            44_100
        )
        val bright44 = AudioSignalAnalyzer.analyzeMonoSamples(
            generateSineTone(freqHz = 4000.0, amplitude = 0.3, durationSec = 4, sampleRateHz = 44_100),
            44_100
        )
        val bright48 = AudioSignalAnalyzer.analyzeMonoSamples(
            generateSineTone(freqHz = 4000.0, amplitude = 0.3, durationSec = 4, sampleRateHz = 48_000),
            48_000
        )
        assertTrue("Expected bright (${bright44.brightness}) > dark (${dark44.brightness})", bright44.brightness > dark44.brightness + 0.5f)
        assertTrue(
            "Brightness should match across 44.1 kHz (${bright44.brightness}) and 48 kHz (${bright48.brightness})",
            abs(bright44.brightness - bright48.brightness) < 0.05f
        )
    }

    @Test
    fun pcm16StereoStreaming_matchesMonoClickTrackDetection() {
        val sr = 22_050
        val mono = generateClickTrack(bpm = 128, durationSec = 16, sampleRateHz = sr)
        val bb = ByteBuffer.allocate(mono.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in mono) {
            val s = (sample * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            bb.putShort(s) // L
            bb.putShort(s) // R
        }
        val raw = bb.array()
        val acc = StreamingAudioFeatureAccumulator(sampleRateHz = sr, channelCount = 2)
        val chunkSize = 4096
        var offset = 0
        while (offset < raw.size) {
            val len = minOf(chunkSize, raw.size - offset)
            acc.pushPcm16LeBytes(raw, offset, len)
            offset += len
        }
        val res = acc.finalizeResult()
        assertTrue("Expected ~128 BPM from stereo PCM16 bytes, got ${res.estimatedBpm}", abs(res.estimatedBpm - 128) <= 2)
        assertTrue("Expected high confidence, got ${res.bpmConfidence}", res.bpmConfidence >= 0.55f)
    }

    @Test
    fun analysisWindow_centers30SecondsInMiddleOfLongSongsAndUsesFullShortSongs() {
        val (start4Min, end4Min) = AudioSignalAnalyzer.computeAnalysisWindowUs(240_000_000L)
        assertEquals(105_000_000L, start4Min)
        assertEquals(135_000_000L, end4Min)

        val (startShort, endShort) = AudioSignalAnalyzer.computeAnalysisWindowUs(15_000_000L)
        assertEquals(0L, startShort)
        assertEquals(15_000_000L, endShort)
    }

    @Test
    fun trackResolvedBpm_givesStrictPriorityToEmbeddedTagOverEstimate() {
        val tagged = Track(
            id = "t1", title = "Tagged", artist = "A", album = "Al",
            durationMs = 180_000L, bpm = 98, estimatedBpm = 140, bpmConfidence = 0.95f
        )
        assertEquals(98, tagged.resolvedBpm)

        val confidentEstimate = Track(
            id = "t2", title = "Est", artist = "A", album = "Al",
            durationMs = 180_000L, bpm = 0, estimatedBpm = 124, bpmConfidence = 0.78f
        )
        assertEquals(124, confidentEstimate.resolvedBpm)

        val lowConfidenceEstimate = Track(
            id = "t3", title = "Uncertain", artist = "A", album = "Al",
            durationMs = 180_000L, bpm = 0, estimatedBpm = 124, bpmConfidence = 0.20f
        )
        assertEquals(0, lowConfidenceEstimate.resolvedBpm)
    }

    @Test
    fun audioAnalysisRunner_batchesPausesOnScanOrLowBatterySkipsBadFilesAndResumes() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.trackDao()
            val tracks = listOf(
                makeTrackEntity("t1", lastPlayedAt = 5000L),
                makeTrackEntity("t2_bad", lastPlayedAt = 4000L),
                makeTrackEntity("t3", lastPlayedAt = 3000L),
                makeTrackEntity("t4", lastPlayedAt = 2000L)
            )
            dao.upsertTracks(tracks)

            val attemptedIds = mutableListOf<String>()
            var pauseReason: AnalysisPauseReason? = AnalysisPauseReason.SCANNING
            val decoder = AudioSampleDecoder { track ->
                attemptedIds += track.id
                if (track.id == "t2_bad") return@AudioSampleDecoder null
                AudioAnalysisResult(
                    estimatedBpm = 120,
                    bpmConfidence = 0.85f,
                    loudness = 0.65f,
                    brightness = 0.50f
                )
            }
            val runner = AudioAnalysisRunner(
                trackDao = dao,
                decoder = decoder,
                conditionChecker = AnalysisConditionChecker { pauseReason },
                currentAnalysisVersion = 1,
                interBatchDelayMs = 0L
            )

            // 1. Pauses immediately during active library scan
            val scanPaused = runner.runPendingAnalysis(batchSize = 2)
            assertEquals(AnalysisPauseReason.SCANNING, scanPaused.pausedReason)
            assertEquals(0, scanPaused.analyzedCount)
            assertTrue(attemptedIds.isEmpty())

            // 2. Pauses on low battery
            pauseReason = AnalysisPauseReason.LOW_BATTERY
            val batteryPaused = runner.runPendingAnalysis(batchSize = 2)
            assertEquals(AnalysisPauseReason.LOW_BATTERY, batteryPaused.pausedReason)
            assertTrue(attemptedIds.isEmpty())

            // 3. Resumes and runs 1 small batch (2 tracks: t1 good, t2_bad skipped)
            pauseReason = null
            val firstBatch = runner.runPendingAnalysis(batchSize = 2, maxBatches = 1)
            assertNull(firstBatch.pausedReason)
            assertEquals(1, firstBatch.analyzedCount)
            assertEquals(1, firstBatch.skippedBadFileCount)
            assertEquals(listOf("t1", "t2_bad"), attemptedIds)

            val badStored = dao.getTrackById("t2_bad")!!
            assertEquals(1, badStored.analysisVersion)
            assertEquals(0, badStored.estimatedBpm)
            assertEquals(-1f, badStored.loudness, 0.0001f)

            // 4. Resumes remaining tracks and does NOT retry t1 or t2_bad
            val rest = runner.runPendingAnalysis(batchSize = 2)
            assertNull(rest.pausedReason)
            assertEquals(2, rest.analyzedCount)
            assertEquals(0, rest.skippedBadFileCount)
            assertEquals(listOf("t1", "t2_bad", "t3", "t4"), attemptedIds)

            // 5. Subsequent pass is a no-op because all tracks are at analysisVersion == 1
            val noop = runner.runPendingAnalysis(batchSize = 2)
            assertEquals(0, noop.analyzedCount)
            assertEquals(0, noop.skippedBadFileCount)
            assertEquals(4, attemptedIds.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration7To8_addsAnalysisColumnsWithoutLosingTracksOrPlayEvents() = runBlocking {
        val dbFile = File(context.getDatabasePath("phase5_mig_7_8.db").path).apply {
            parentFile?.mkdirs()
            delete()
        }
        try {
            // Seed v1 schema matching real table/index definitions, upgrade to v7, insert play event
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
                        't-keep', 'Keep', 'Artist', 'Album', 'Jazz', 210000, 96, NULL, NULL,
                        'content://media/1', 'Music', '/Music', 'audio/flac', 900, 44100, 1000000,
                        1700000000, 5, 1700000500, 1, NULL, 'matcha', 1, 'keep|artist|105'
                    )
                    """.trimIndent()
                )
                db.version = 1
            }

            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbFile.name)
                    .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                        override fun onCreate(db: SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                            listOf(
                                CadenceDatabase.MIGRATION_1_2,
                                CadenceDatabase.MIGRATION_2_3,
                                CadenceDatabase.MIGRATION_3_4,
                                CadenceDatabase.MIGRATION_4_5,
                                CadenceDatabase.MIGRATION_5_6,
                                CadenceDatabase.MIGRATION_6_7
                            ).filter { it.startVersion >= oldVersion && it.endVersion <= newVersion }
                                .forEach { it.migrate(db) }
                        }
                    })
                    .build()
            )
            helper.use {
                val v7Db = it.writableDatabase
                assertEquals(7, v7Db.version)
                v7Db.execSQL(
                    "INSERT INTO play_events (trackId, startedAt, heardMs, durationMs, outcome, source) VALUES ('t-keep', 1750000000000, 60000, 210000, 'partial', 'player')"
                )
            }

            val roomDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbFile.name)
                .addMigrations(CadenceDatabase.MIGRATION_7_8, CadenceDatabase.MIGRATION_8_9)
                .allowMainThreadQueries()
                .build()
            try {
                val track = roomDb.trackDao().getTrackById("t-keep")
                assertNotNull(track)
                assertEquals(96, track!!.bpm)
                assertEquals(0, track.estimatedBpm)
                assertEquals(0f, track.bpmConfidence, 0.0001f)
                assertEquals(-1f, track.loudness, 0.0001f)
                assertEquals(-1f, track.brightness, 0.0001f)
                assertEquals(0, track.analysisVersion)
                assertEquals(60_000L, roomDb.playEventDao().getTotalHeardMsOnce())
            } finally {
                roomDb.close()
            }
        } finally {
            dbFile.delete()
            File("${dbFile.path}-wal").delete()
            File("${dbFile.path}-shm").delete()
        }
    }

    private fun makeTrackEntity(id: String, lastPlayedAt: Long): TrackEntity = TrackEntity(
        id = id,
        title = "Track $id",
        artist = "Artist",
        album = "Album",
        genre = "Electronic",
        durationMs = 180_000L,
        bpm = 0,
        artworkResId = null,
        artworkPath = null,
        localUriString = "file:///music/$id.mp3",
        folderName = "Music",
        folderPath = "/music",
        mimeType = "audio/mpeg",
        codec = "MP3",
        bitrateKbps = 320,
        sampleRateHz = 44_100,
        bitDepth = 0,
        fileSizeBytes = 100_000L,
        dateAdded = 1_700_000_000L,
        playCount = 0,
        lastPlayedAt = lastPlayedAt,
        isFavorite = false,
        suggestedPaletteId = "matcha",
        isUserImported = true,
        dedupeKey = "$id|artist|90"
    )

    private fun generateClickTrack(bpm: Int, durationSec: Int, sampleRateHz: Int): FloatArray {
        val totalSamples = durationSec * sampleRateHz
        val out = FloatArray(totalSamples)
        val beatInterval = sampleRateHz * 60.0 / bpm.toDouble()
        val clickLen = (sampleRateHz * 0.025).toInt().coerceAtLeast(32)
        var beatIdx = 0
        while (true) {
            val start = (beatIdx * beatInterval).toInt()
            if (start >= totalSamples) break
            val end = minOf(totalSamples, start + clickLen)
            for (i in start until end) {
                val t = (i - start).toDouble() / sampleRateHz.toDouble()
                val env = exp(-t * 140.0)
                out[i] += (0.85 * env * sin(2.0 * PI * 1200.0 * t)).toFloat()
            }
            beatIdx++
        }
        return out
    }

    private fun generateSineTone(freqHz: Double, amplitude: Double, durationSec: Int, sampleRateHz: Int): FloatArray {
        val total = durationSec * sampleRateHz
        return FloatArray(total) { i ->
            (amplitude * sin(2.0 * PI * freqHz * i / sampleRateHz.toDouble())).toFloat()
        }
    }
}
