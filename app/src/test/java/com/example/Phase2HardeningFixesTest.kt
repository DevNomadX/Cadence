package com.example

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.PreferencesRepository
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.SavedFolderEntity
import com.example.data.db.TrackEntity
import com.example.data.db.TrackFeedbackDao
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.PlayEventHistoryAnalyzer
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.TrackFeedbackRecord
import com.example.data.library.FolderScopeMatcher
import com.example.data.library.LibraryRepository
import com.example.data.library.NormalizedSelectedFolder
import com.example.playback.PlaybackController
import com.example.ui.theme.ExpressivePalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Phase2HardeningFixesTest {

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

    private fun sampleTrack(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist $id",
        genre: String = "Ambient",
        bpm: Int = 78
    ): Track = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album $id",
        genre = genre,
        durationMs = 210_000L,
        bpm = bpm,
        genreTag = genre,
        artworkResId = null,
        artworkPath = null,
        localUriString = "content://media/external/audio/media/$id",
        folderName = "Music",
        folderPath = "/storage/emulated/0/Music",
        mimeType = "audio/flac",
        codec = "FLAC",
        bitrateKbps = 950,
        sampleRateHz = 44_100,
        bitDepth = 16,
        fileSizeBytes = 25_000_000L,
        dateAdded = 1_700_000_000_000L,
        playCount = 2,
        completedPlayCount = 1,
        skipCount = 0,
        lastPlayedAt = 1_700_000_000_000L,
        isFavorite = false,
        suggestedPalette = ExpressivePalette.MATCHA,
        isUserImported = true
    )

    // ─── H-1: MusicIntelligenceEngine.buildMoodPlaylists filters suppressed tracks ─

    @Test
    fun buildMoodPlaylists_excludesSuppressedTracksBeforeLocking() {
        val nowMs = 1_710_000_000_000L
        val tracks = (1..8).map { idx ->
            sampleTrack(
                id = "m-$idx",
                title = "Calm Night $idx",
                artist = "Artist $idx",
                genre = "Ambient",
                bpm = 72 + idx
            )
        }
        val suppressedId = "m-1"
        val feedback = listOf(
            TrackFeedbackRecord(
                trackId = suppressedId,
                kind = TrackFeedbackDao.KIND_LESS_LIKE_THIS,
                createdAtMs = nowMs - 60_000L
            )
        )

        val engine = MusicIntelligenceEngine()
        val moodPlaylists = engine.buildMoodPlaylists(
            tracks = tracks,
            nowMs = nowMs,
            maxTracksPerMood = 10,
            historyProfile = null,
            feedback = feedback
        )

        assertTrue("Expected at least one mood collection", moodPlaylists.isNotEmpty())
        moodPlaylists.forEach { playlist ->
            assertFalse(
                "Suppressed track $suppressedId must never leak into mood '${playlist.mood.id}'",
                playlist.tracks.any { it.id == suppressedId }
            )
        }
    }

    // ─── H-3: Shared singletons & resetListeningHistory epoch/cache invalidation ─

    @Test
    fun cadenceApplication_exposesSingleSharedRepositoryInstances() {
        val app = context.applicationContext as Application
        if (app is CadenceApplication) {
            assertSame(app.preferencesRepository, app.preferencesRepository)
            assertSame(app.libraryRepository, app.libraryRepository)
        }
    }

    @Test
    fun resetListeningHistory_bumpsEpochClearsEventsAndInvalidatesCache() = runTest {
        val prefs = PreferencesRepository(context)
        val repo = LibraryRepository(context, prefs, injectedDatabase = db)
        val nowMs = System.currentTimeMillis()
        val track = sampleTrack("h3-1")
        db.trackDao().upsertTracksAtomic(listOf(TrackEntity.fromDomain(track)))
        val minEvents = PlayEventHistoryAnalyzer.MIN_EVENTS_FOR_DECAY
        repeat(minEvents) { idx ->
            repo.recordPlayEvent(
                PlayEventRecord(
                    trackId = track.id,
                    startedAt = nowMs - (idx + 1) * 60_000L,
                    heardMs = 180_000L,
                    durationMs = 210_000L,
                    outcome = PlayEventRecord.OUTCOME_COMPLETED,
                    source = PlayEventRecord.SOURCE_PLAYER
                ),
                nowMs = nowMs
            )
        }
        val beforeEpoch = repo.historyResetEpoch.get()
        // Populate cache before reset
        val profileBefore = repo.loadHistoryProfileIfSufficient(nowMs)
        assertTrue(profileBefore != null && profileBefore.eventCount >= minEvents)

        repo.resetListeningHistory()

        assertTrue(
            "historyResetEpoch must advance on resetListeningHistory",
            repo.historyResetEpoch.get() > beforeEpoch
        )
        assertNull(
            "Cached history profile must be cleared after resetListeningHistory",
            repo.loadHistoryProfileIfSufficient(nowMs + 1_000L)
        )
        assertEquals(0, db.playEventDao().getEventsSince(0L).size)
        assertEquals(0f, db.trackDao().getTrackById(track.id)!!.affinityScore, 0.0001f)
    }

    // ─── H-4: Metadata enrichment never overwrites affinityScore ───────────

    @Test
    fun updateEnrichedAudioMetadata_preservesResetAffinityScore() = runTest {
        val track = sampleTrack("h4-1").copy(affinityScore = 0f, playCount = 0)
        db.trackDao().upsertTracksAtomic(listOf(TrackEntity.fromDomain(track)))
        db.trackDao().updateAffinityScore(track.id, 0f)

        db.trackDao().updateEnrichedAudioMetadata(
            trackId = track.id,
            codec = "FLAC",
            bitrateKbps = 1024,
            sampleRateHz = 48_000,
            bitDepth = 24,
            artworkPath = null,
            artworkColorArgb = 0xFF112233.toInt(),
            moodTags = "calm",
            bpm = 84
        )

        val updated = db.trackDao().getTrackById(track.id)!!
        assertEquals(0f, updated.affinityScore, 0.0001f)
        assertEquals(24, updated.bitDepth)
        assertEquals(84, updated.bpm)
        assertEquals("calm", updated.moodTags)
    }

    // ─── H-5: Duplicate-track startIndex & bounded FIFO pending actions ────

    @Test
    fun resolveSafeQueueStartIndex_preservesSecondDuplicateAndSkipsDroppedItems() {
        val items = listOf("a", null, "b", "a", "c", "a")
        // Tapping index 3 ("a" second occurrence) after index 1 (null) is dropped -> mapped index 2
        assertEquals(2, PlaybackController.resolveSafeQueueStartIndex(items, startIndex = 3))
        // Tapping index 5 ("a" third occurrence) -> mapped index 4
        assertEquals(4, PlaybackController.resolveSafeQueueStartIndex(items, startIndex = 5))
        // Out-of-bounds coerces cleanly
        assertEquals(4, PlaybackController.resolveSafeQueueStartIndex(items, startIndex = 99))
    }

    @Test
    fun playbackController_pendingActionsAreFifoAndBounded() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = PlaybackController(
            context = context,
            scope = scope,
            onQueueChanged = {},
            onPlaybackError = {},
            onTrackNaturallyEnded = {}
        )
        val executed = mutableListOf<Int>()
        val total = PlaybackController.MAX_PENDING_ACTIONS + 5
        for (i in 1..total) {
            controller.enqueuePendingActionForTesting { executed += i }
        }

        val drained = controller.drainPendingActionsForTesting()
        assertEquals(PlaybackController.MAX_PENDING_ACTIONS, drained.size)
        for (action in drained) {
            action()
        }
        assertEquals((6..total).toList(), executed)
    }

    // ─── H-6: SQL LIKE wildcard escaping ───────────────────────────────────

    @Test
    fun buildMediaStoreFolderSelection_escapesWildcardsWithEscapeClause() {
        val folder = NormalizedSelectedFolder(
            rawUriOrPath = "content://com.android.externalstorage.documents/tree/primary%3AMusic%2F100%25_Hits",
            displayName = "100%_Hits",
            volumeId = "primary",
            relativePathPrefix = "Music/100%_Hits/",
            absoluteDirPath = "/storage/emulated/0/Music/100%_Hits",
            treeUriPrefix = null
        )

        val (selection, args) = FolderScopeMatcher.buildMediaStoreFolderSelection(
            selectedFolders = listOf(folder),
            scanAllFolders = false,
            sdkInt = Build.VERSION_CODES.Q
        )

        assertTrue(selection != null && selection.contains("ESCAPE '\\'"))
        assertTrue(args != null && args.contains("Music/100\\%\\_Hits/%"))
        assertTrue(args != null && args.contains("/storage/emulated/0/Music/100\\%\\_Hits/%"))
        assertEquals(
            "a\\\\b\\%c\\_d",
            FolderScopeMatcher.escapeSqlLikePattern("a\\b%c_d")
        )
    }

    // ─── H-7: updateLastScannedAt does not resurrect deleted folders ───────

    @Test
    fun folderDao_updateLastScannedAtDoesNotResurrectDeletedFolder() = runTest {
        val uriKeep = "content://tree/keep"
        val uriDeleted = "content://tree/deleted"
        db.folderDao().upsertFolder(SavedFolderEntity(uriKeep, "Keep", 10L))
        db.folderDao().upsertFolder(SavedFolderEntity(uriDeleted, "Deleted", 10L))

        db.folderDao().deleteFolder(uriDeleted)
        db.folderDao().updateLastScannedAt(uriKeep, 999L)
        db.folderDao().updateLastScannedAt(uriDeleted, 999L)

        val remaining = db.folderDao().getSavedFoldersOnce()
        assertEquals(1, remaining.size)
        assertEquals(uriKeep, remaining.first().treeUri)
        assertEquals(999L, remaining.first().lastScannedAt)
    }
}
