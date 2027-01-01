package com.example

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistTrackEntity
import com.example.data.db.TrackEntity
import com.example.data.library.AnalysisConditionChecker
import com.example.data.library.AudioAnalysisResult
import com.example.data.library.AudioAnalysisRunner
import com.example.data.library.LibraryRepository
import com.example.playback.CadencePlaybackService
import com.example.widget.CadencePlayerWidgetProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReleaseBugFixesRegressionTest {

    private lateinit var context: Context
    private lateinit var db: CadenceDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CadenceDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun trackEntity(id: String): TrackEntity = TrackEntity(
        id = id,
        title = "Track $id",
        artist = "Artist",
        album = "Album",
        genre = "Indie",
        durationMs = 180_000L,
        bpm = 0,
        artworkResId = null,
        artworkPath = null,
        localUriString = "content://media/external/audio/media/$id",
        folderName = "Music",
        folderPath = "/storage/emulated/0/Music",
        mimeType = "audio/mpeg",
        codec = "MP3",
        bitrateKbps = 320,
        sampleRateHz = 44_100,
        bitDepth = 16,
        fileSizeBytes = 7_000_000L,
        dateAdded = 1_700_000_000L,
        playCount = 0,
        completedPlayCount = 0,
        skipCount = 0,
        lastPlayedAt = 0L,
        isFavorite = false,
        synthProfileName = null,
        suggestedPaletteId = "berry",
        isUserImported = true,
        dedupeKey = "key_$id",
        analysisVersion = 0
    )

    @Test
    fun removeTrackFromPlaylist_preservesAddedAtAndCompactsPositionsAtomically() = runTest {
        val repo = LibraryRepository(context, PreferencesRepository(context), injectedDatabase = db)
        val trackDao = db.trackDao()
        val playlistDao = db.playlistDao()
        trackDao.upsertTracksAtomic(listOf(trackEntity("1"), trackEntity("2"), trackEntity("3")))

        val plId = playlistDao.insertPlaylist(PlaylistEntity(name = "Roadtrip", createdAt = 100L, updatedAt = 100L))
        playlistDao.insertPlaylistTracks(
            listOf(
                PlaylistTrackEntity(plId, "1", position = 0, addedAt = 1_000L),
                PlaylistTrackEntity(plId, "2", position = 1, addedAt = 2_000L),
                PlaylistTrackEntity(plId, "3", position = 2, addedAt = 3_000L)
            )
        )

        repo.removeTrackFromPlaylist(plId, "2")

        val remaining = playlistDao.getPlaylistTrackEntitiesOrdered(plId)
        assertEquals(listOf("1", "3"), remaining.map { it.trackId })
        assertEquals(listOf(0, 1), remaining.map { it.position })
        assertEquals(listOf(1_000L, 3_000L), remaining.map { it.addedAt })
    }

    @Test
    fun audioAnalysisRunner_skipsStampingOnSecurityException_andStampsCorruptNull() = runTest {
        val trackDao = db.trackDao()
        trackDao.upsertTracksAtomic(
            listOf(trackEntity("perm_denied"), trackEntity("corrupt"), trackEntity("good"))
        )

        val runner = AudioAnalysisRunner(
            trackDao = trackDao,
            decoder = { entity ->
                when (entity.id) {
                    "perm_denied" -> throw SecurityException("Permission temporarily revoked")
                    "corrupt" -> null
                    else -> AudioAnalysisResult(
                        estimatedBpm = 120,
                        bpmConfidence = 0.85f,
                        loudness = 0.6f,
                        brightness = 0.5f
                    )
                }
            },
            conditionChecker = AnalysisConditionChecker { null },
            currentAnalysisVersion = Track.CURRENT_ANALYSIS_VERSION,
            interBatchDelayMs = 0L
        )

        val summary = runner.runPendingAnalysis(batchSize = 10, maxBatches = 1)
        assertEquals(1, summary.analyzedCount)
        assertEquals(1, summary.skippedBadFileCount)

        val permTrack = trackDao.getTrackById("perm_denied")!!
        val corruptTrack = trackDao.getTrackById("corrupt")!!
        val goodTrack = trackDao.getTrackById("good")!!

        assertEquals(0, permTrack.analysisVersion)
        assertEquals(Track.CURRENT_ANALYSIS_VERSION, corruptTrack.analysisVersion)
        assertEquals(Track.CURRENT_ANALYSIS_VERSION, goodTrack.analysisVersion)
        assertEquals(120, goodTrack.estimatedBpm)
    }

    @Test
    fun playbackService_coldWidgetActionWithEmptyQueue_returnsNotStickyWithoutCrashing() {
        val prefsRepo = PreferencesRepository(context)
        val libRepo = LibraryRepository(context, prefsRepo, injectedDatabase = db)
        val controller = Robolectric.buildService(CadencePlaybackService::class.java).create()
        val service = controller.get()
        service.setRepositoriesForTesting(prefsRepo, libRepo)
        try {
            val intent = Intent(context, CadencePlaybackService::class.java).apply {
                action = CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE
            }
            val startMode = service.onStartCommand(intent, 0, 7)
            assertEquals(Service.START_NOT_STICKY, startMode)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun playbackService_coldWidgetPlayWithSavedQueue_restoresQueueAndResumes() = runTest {
        val prefsRepo = PreferencesRepository(context)
        val libRepo = LibraryRepository(context, prefsRepo, injectedDatabase = db)
        db.trackDao().upsertTracksAtomic(listOf(trackEntity("10"), trackEntity("20")))
        libRepo.saveQueueTrackIds(listOf("20", "10"))
        prefsRepo.savePlaybackPosition("10", 12_345L)

        val controller = Robolectric.buildService(CadencePlaybackService::class.java).create()
        val service = controller.get()
        service.setRepositoriesForTesting(prefsRepo, libRepo)
        try {
            val intent = Intent(context, CadencePlaybackService::class.java).apply {
                action = CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE
            }
            val startMode = service.onStartCommand(intent, 0, 9)
            assertEquals(Service.START_NOT_STICKY, startMode)

            val player = service.playerForTesting!!
            val deadline = System.currentTimeMillis() + 3_000L
            while (player.mediaItemCount == 0 && System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(25L)
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()

            assertEquals(2, player.mediaItemCount)
            assertEquals("20", player.getMediaItemAt(0).mediaId)
            assertEquals("10", player.getMediaItemAt(1).mediaId)
            assertEquals(1, player.currentMediaItemIndex)
            assertTrue("Widget Play must resume playback after restoring saved queue", player.playWhenReady)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun widgetReceiver_doesNotExposeCustomPlaybackActionsInManifest() {
        val intent = Intent(CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE)
        val receivers = context.packageManager.queryBroadcastReceivers(intent, PackageManager.MATCH_ALL)
        val matchesWidget = receivers.any {
            it.activityInfo.name == CadencePlayerWidgetProvider::class.java.name
        }
        assertFalse("Exported widget provider must not advertise internal playback actions", matchesWidget)

        val actionReceiverName = com.example.widget.CadenceWidgetActionReceiver::class.java.name
        val matchesActionReceiverImplicit = receivers.any {
            it.activityInfo.name == actionReceiverName
        }
        assertFalse("Action receiver must not advertise implicit playback actions", matchesActionReceiverImplicit)

        val explicitIntent = Intent(context, com.example.widget.CadenceWidgetActionReceiver::class.java).apply {
            action = CadencePlayerWidgetProvider.ACTION_TOGGLE_PLAY_PAUSE
        }
        val explicitMatches = context.packageManager.queryBroadcastReceivers(explicitIntent, PackageManager.MATCH_ALL)
        val actionReceiverInfo = explicitMatches.firstOrNull {
            it.activityInfo.name == actionReceiverName
        }?.activityInfo
        assertNotNull("Dedicated action receiver must resolve explicit intents", actionReceiverInfo)
        assertFalse("Dedicated action receiver must be non-exported", actionReceiverInfo!!.exported)
    }
}
