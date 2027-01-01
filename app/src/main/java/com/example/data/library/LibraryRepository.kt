package com.example.data.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.data.LanguageShelfItem
import com.example.data.LibrarySortOrder
import com.example.data.PlaylistSummary
import com.example.data.PreferencesRepository
import com.example.data.SavedFolderItem
import com.example.data.Track
import com.example.data.TrackGroup
import com.example.data.db.CadenceDatabase
import com.example.data.db.LanguageCategory
import com.example.data.db.PlayEventDao
import com.example.data.db.PlaylistEntity
import com.example.data.db.PlaylistTrackEntity
import com.example.data.db.TrackFeedbackDao
import com.example.data.intelligence.ListeningHistoryProfile
import com.example.data.intelligence.PlayEventHistoryAnalyzer
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.PlaybackSignal
import com.example.data.intelligence.RawPlaybackEvent
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.RecommendationSnapshotRepository
import com.example.data.intelligence.SignalProcessor
import com.example.data.intelligence.SignalType
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.data.intelligence.TrackFeedbackRecord
import com.example.data.language.SongLanguageDetector
import com.example.data.toStableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Single source of truth for the local music library, playlists, saved folders, and persisted queue.
 */
class LibraryRepository(
    context: Context,
    private val preferencesRepository: PreferencesRepository,
    private val injectedDatabase: CadenceDatabase? = null
) {
    private val appContext = context.applicationContext
    private val database by lazy { injectedDatabase ?: CadenceDatabase.getInstance(appContext) }
    private val trackDao by lazy { database.trackDao() }
    private val playlistDao by lazy { database.playlistDao() }
    private val queueDao by lazy { database.queueDao() }
    private val folderDao by lazy { database.folderDao() }
    private val recommendationSnapshotDao by lazy { database.recommendationSnapshotDao() }
    private val playEventDao by lazy { database.playEventDao() }
    private val trackFeedbackDao by lazy { database.trackFeedbackDao() }
    private val artworkCache = ArtworkCacheManager(appContext)

    val recommendationSnapshots: RecommendationSnapshotRepository by lazy {
        RecommendationSnapshotRepository(
            snapshotDao = recommendationSnapshotDao,
            trackDao = trackDao
        )
    }

    val scanner: LocalLibraryScanner by lazy {
        LocalLibraryScanner(
            context = appContext,
            trackDao = trackDao,
            folderDao = folderDao,
            artworkCache = artworkCache,
            minDurationSecProvider = { preferencesRepository.getMinTrackDurationSec() }
        )
    }

    val scanState: StateFlow<ScanState> get() = scanner.scanState

    val audioAnalysisRunner: AudioAnalysisRunner by lazy {
        AudioAnalysisRunner(
            trackDao = trackDao,
            decoder = MediaCodecAudioAnalyzer(appContext),
            conditionChecker = AndroidAnalysisConditionChecker(
                context = appContext,
                isScanningProvider = { scanner.scanState.value.isScanning }
            )
        )
    }

    val allTracksFlow: Flow<List<Track>> by lazy {
        trackDao.observeAllTracks()
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(Dispatchers.Default)
    }

    val languagesFlow: Flow<List<LanguageCategory>> by lazy {
        trackDao.observeLanguagesWithCounts()
            .flowOn(Dispatchers.Default)
    }

    fun observeTracksByLanguage(language: String): Flow<List<Track>> =
        trackDao.observeTracksByLanguage(language)
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(Dispatchers.Default)

    val playEventsFlow: Flow<List<PlayEventRecord>> by lazy {
        playEventDao.observeAllEvents()
            .map { entities -> entities.map { PlayEventRecord.fromEntity(it) } }
            .flowOn(Dispatchers.Default)
    }

    val totalHeardMsFlow: Flow<Long> by lazy {
        playEventDao.observeTotalHeardMs()
            .flowOn(Dispatchers.IO)
    }

    val trackFeedbackFlow: Flow<List<TrackFeedbackRecord>> by lazy {
        trackFeedbackDao.observeAllFeedback()
            .map { rows -> rows.map { TrackFeedbackRecord.fromEntity(it) } }
            .flowOn(Dispatchers.Default)
    }

    val playlistsFlow: Flow<List<PlaylistSummary>> by lazy {
        combine(
            playlistDao.observePlaylistsWithCounts(),
            allTracksFlow
        ) { rows, tracks ->
            val trackMap = tracks.associateBy { it.id }
            rows.map { row ->
                PlaylistSummary(
                    id = row.id,
                    name = row.name,
                    trackCount = row.trackCount,
                    coverTrack = row.firstTrackId?.let { trackMap[it] },
                    updatedAt = row.updatedAt
                )
            }
        }.flowOn(Dispatchers.Default)
    }

    val savedFoldersFlow: Flow<List<SavedFolderItem>> by lazy {
        folderDao.observeSavedFolders()
            .map { rows ->
                rows.map { SavedFolderItem(it.treeUri, it.displayName, it.lastScannedAt) }
            }
            .flowOn(Dispatchers.Default)
    }

    suspend fun ensureInitialized() = withContext(Dispatchers.IO) {
        // Purge any pre-seeded demo/curated tracks and legacy synthesized WAV files
        trackDao.deleteLegacyCuratedTracks()
        runCatching {
            val legacySynthDir = File(appContext.cacheDir, "cadence_synth")
            if (legacySynthDir.exists()) legacySynthDir.deleteRecursively()
        }

        if (!preferencesRepository.isLegacyMigrationDone()) {
            val prefs = preferencesRepository.preferencesFlow.first()
            if (prefs.legacyImportedTrackUris.isNotEmpty()) {
                scanner.importAudioFiles(
                    uris = prefs.legacyImportedTrackUris.map { Uri.parse(it) },
                    minDurationSec = prefs.minTrackDurationSec
                )
            }
            prefs.legacyFavoriteTrackIds
                .filterNot { it.startsWith("curated_") }
                .forEach { favId -> trackDao.setFavorite(favId, true) }
            preferencesRepository.markLegacyMigrationDone()
        }
    }

    suspend fun getSavedFoldersOnce() = withContext(Dispatchers.IO) {
        folderDao.getSavedFoldersOnce()
    }

    suspend fun runBackgroundEnrichment(): Int = scanner.runStage2BackgroundEnrichment()

    suspend fun backfillMissingLanguages(): Int = scanner.backfillMissingLanguages()

    suspend fun runBackgroundAudioAnalysis(
        batchSize: Int = AudioAnalysisRunner.DEFAULT_BATCH_SIZE,
        maxBatches: Int = Int.MAX_VALUE
    ): AudioAnalysisBatchSummary = audioAnalysisRunner.runPendingAnalysis(
        batchSize = batchSize,
        maxBatches = maxBatches
    )

    fun observePendingAudioAnalysisCount(): Flow<Int> =
        trackDao.observePendingAudioAnalysisCount(Track.CURRENT_ANALYSIS_VERSION)
            .flowOn(Dispatchers.IO)

    /**
     * Re-evaluates a track's language once embedded or sidecar `.lrc` lyrics are loaded,
     * persisting the refined language into Room if it upgrades the current classification.
     */
    suspend fun refineTrackLanguageFromLyrics(
        track: Track,
        lyricsText: String,
        embeddedLanguageTag: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (lyricsText.isBlank() && embeddedLanguageTag.isNullOrBlank()) return@withContext null
        val detected = SongLanguageDetector.detect(
            title = track.title,
            artist = track.artist,
            album = track.album,
            lyricsText = lyricsText,
            embeddedLanguageTag = embeddedLanguageTag,
            genre = track.genre,
            folderName = track.folderName
        )
        val current = trackDao.getTrackById(track.id)?.language ?: track.language
        if (current.isNullOrBlank() || SongLanguageDetector.shouldUpgradeLanguage(current, detected)) {
            trackDao.updateTrackLanguage(track.id, detected)
            detected
        } else {
            null
        }
    }

    private data class CachedHistoryProfile(
        val builtAtMs: Long,
        val profile: ListeningHistoryProfile?
    )

    private val historyProfileMutex = Mutex()
    private val historyProfileGeneration = AtomicLong(0L)
    val historyResetEpoch = AtomicLong(0L)

    @Volatile
    private var cachedHistoryProfile: CachedHistoryProfile? = null

    internal fun invalidateHistoryProfileCache() {
        historyProfileGeneration.incrementAndGet()
        cachedHistoryProfile = null
    }

    suspend fun pruneAllFolderTracksIfNoScope(): Int = withContext(Dispatchers.IO) {
        val toRemove = trackDao.getAllTracksOnce()
            .filter { it.isUserImported && it.folderPath != "imported" }
            .map { it.id }
        if (toRemove.isNotEmpty()) {
            trackDao.syncFolderTracks(upserts = emptyList(), deleteIds = toRemove)
            invalidateHistoryProfileCache()
        }
        toRemove.size
    }

    private suspend fun recalculateAndCacheAffinity(trackId: String) {
        val updated = trackDao.getTrackById(trackId) ?: return
        val domainTrack = updated.toDomain()
        val nowMs = System.currentTimeMillis()
        val historyProfile = loadHistoryProfileIfSufficient(nowMs)
        val score = withContext(Dispatchers.Default) {
            RecommendationCore.computeAffinityBreakdown(
                track = domainTrack,
                nowMs = nowMs,
                historyProfile = historyProfile
            ).score
        }
        trackDao.updateAffinityScore(trackId, score)
    }

    internal suspend fun loadHistoryProfileIfSufficient(nowMs: Long): ListeningHistoryProfile? {
        val fastCached = cachedHistoryProfile
        if (fastCached != null && nowMs - fastCached.builtAtMs in 0L..HISTORY_PROFILE_CACHE_TTL_MS) {
            return fastCached.profile
        }
        return historyProfileMutex.withLock {
            val cached = cachedHistoryProfile
            if (cached != null && nowMs - cached.builtAtMs in 0L..HISTORY_PROFILE_CACHE_TTL_MS) {
                return@withLock cached.profile
            }
            val startGeneration = historyProfileGeneration.get()
            val events = playEventDao.getEventsSince(nowMs - PlayEventDao.RETENTION_MS)
            val built: ListeningHistoryProfile? = if (events.size < PlayEventHistoryAnalyzer.MIN_EVENTS_FOR_DECAY) {
                null
            } else {
                val maskMap = trackDao.getAllTracksOnce().associate { entity ->
                    val t = entity.toDomain()
                    t.id to TrackFeatureMatrix.encodeCategoryBitmask(t)
                }
                val records = events.map { PlayEventRecord.fromEntity(it) }
                withContext(Dispatchers.Default) {
                    PlayEventHistoryAnalyzer.buildProfile(
                        events = records,
                        trackCategoryMaskById = maskMap,
                        nowMs = nowMs
                    )
                }
            }
            if (historyProfileGeneration.get() == startGeneration) {
                cachedHistoryProfile = CachedHistoryProfile(builtAtMs = nowMs, profile = built)
            }
            built
        }
    }

    suspend fun recordPlayEvent(
        event: PlayEventRecord,
        nowMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        if (event.trackId.isBlank()) return@withContext
        val cutoffMs = nowMs - PlayEventDao.RETENTION_MS
        playEventDao.insertAndPrune(
            event = event.toEntity(),
            cutoffMs = cutoffMs,
            maxRows = PlayEventDao.MAX_ROWS
        )
        invalidateHistoryProfileCache()
        recalculateAndCacheAffinity(event.trackId)
    }

    suspend fun prunePlayEvents(nowMs: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val cutoffMs = nowMs - PlayEventDao.RETENTION_MS
        playEventDao.pruneToRetention(
            cutoffMs = cutoffMs,
            maxRows = PlayEventDao.MAX_ROWS
        )
        invalidateHistoryProfileCache()
    }

    suspend fun clearPlayEvents(): Int = withContext(Dispatchers.IO) {
        val deleted = playEventDao.clearAllEvents()
        invalidateHistoryProfileCache()
        deleted
    }

    suspend fun resetListeningHistory(): Int = withContext(Dispatchers.IO) {
        // Bump reset epoch first so queued playback telemetry actions from before reset are dropped.
        historyResetEpoch.incrementAndGet()
        invalidateHistoryProfileCache()
        val deleted = playEventDao.clearAllEvents()
        trackDao.resetListeningCounters()
        historyProfileMutex.withLock {
            invalidateHistoryProfileCache()
        }
        deleted
    }

    suspend fun getRecentPlayEventsOnce(nowMs: Long = System.currentTimeMillis()): List<PlayEventRecord> =
        withContext(Dispatchers.IO) {
            playEventDao.getEventsSince(nowMs - PlayEventDao.RETENTION_MS)
                .map { PlayEventRecord.fromEntity(it) }
        }

    suspend fun markLessLikeThis(
        trackId: String,
        nowMs: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        if (trackId.isBlank()) return@withContext
        trackFeedbackDao.upsertFeedback(
            TrackFeedbackRecord(
                trackId = trackId,
                kind = TrackFeedbackDao.KIND_LESS_LIKE_THIS,
                createdAtMs = nowMs
            ).toEntity()
        )
    }

    suspend fun undoLessLikeThis(trackId: String) = withContext(Dispatchers.IO) {
        if (trackId.isBlank()) return@withContext
        trackFeedbackDao.deleteFeedback(trackId)
    }

    suspend fun pruneTrackFeedback(nowMs: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        trackFeedbackDao.pruneOlderThan(nowMs - TrackFeedbackDao.RETENTION_MS)
    }

    suspend fun removeSavedFolder(treeUri: String) = withContext(Dispatchers.IO) {
        folderDao.deleteFolder(treeUri)
        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    suspend fun getAllTracksOnce(): List<Track> = withContext(Dispatchers.IO) {
        trackDao.getAllTracksOnce().map { it.toDomain() }
    }

    /**
     * Normalizes a [RawPlaybackEvent] via [SignalProcessor] strictly on [Dispatchers.IO],
     * updates Room telemetry counters & cached [RecommendationCore] affinity, and returns
     * the emitted [PlaybackSignal] (or `null` when filtered as noise).
     */
    suspend fun processPlaybackEvent(event: RawPlaybackEvent): PlaybackSignal? = withContext(Dispatchers.IO) {
        val signal = SignalProcessor.process(event) ?: return@withContext null
        when (signal.type) {
            SignalType.COMPLETION_BOOST -> {
                trackDao.recordCompletedPlay(signal.trackId, signal.timestampMs)
            }
            SignalType.EARLY_SKIP_PENALTY -> {
                trackDao.recordSkip(signal.trackId)
            }
            SignalType.MANUAL_FAVORITE_BOOST -> {
                trackDao.setFavorite(signal.trackId, true)
            }
        }
        recalculateAndCacheAffinity(signal.trackId)
        signal
    }

    suspend fun toggleFavorite(trackId: String): Boolean = withContext(Dispatchers.IO) {
        val current = trackDao.getTrackById(trackId) ?: return@withContext false
        val newValue = !current.isFavorite
        trackDao.setFavorite(trackId, newValue)
        recalculateAndCacheAffinity(trackId)
        newValue
    }

    suspend fun recordTrackPlay(trackId: String, timestampMs: Long = System.currentTimeMillis()) =
        withContext(Dispatchers.IO) {
            trackDao.recordPlay(trackId, timestampMs)
            recalculateAndCacheAffinity(trackId)
        }

    suspend fun recordTrackCompletion(trackId: String) = withContext(Dispatchers.IO) {
        val entity = trackDao.getTrackById(trackId)
        val nowMs = System.currentTimeMillis()
        val dur = entity?.durationMs?.coerceAtLeast(SignalProcessor.MIN_ACTIVE_PLAY_MS)
            ?: (SignalProcessor.MIN_ACTIVE_PLAY_MS * 2L)
        val processed = processPlaybackEvent(
            RawPlaybackEvent(
                trackId = trackId,
                activePlayDurationMs = dur,
                trackDurationMs = dur,
                timestampMs = nowMs
            )
        )
        if (processed == null) {
            trackDao.recordCompletedPlay(trackId, nowMs)
            recalculateAndCacheAffinity(trackId)
        }
    }

    suspend fun recordTrackSkip(trackId: String) = withContext(Dispatchers.IO) {
        val entity = trackDao.getTrackById(trackId)
        val nowMs = System.currentTimeMillis()
        val dur = entity?.durationMs?.takeIf { it >= 30_000L } ?: 180_000L
        val activeMs = SignalProcessor.MIN_ACTIVE_PLAY_MS
        val processed = processPlaybackEvent(
            RawPlaybackEvent(
                trackId = trackId,
                activePlayDurationMs = activeMs,
                trackDurationMs = dur,
                wasUserSkip = true,
                timestampMs = nowMs
            )
        )
        if (processed == null) {
            trackDao.recordSkip(trackId)
            recalculateAndCacheAffinity(trackId)
        }
    }

    suspend fun removeTrack(trackId: String) = withContext(Dispatchers.IO) {
        trackDao.deleteTrackById(trackId)
    }

    // --- Playlists ---

    fun observePlaylistTracks(playlistId: Long): Flow<List<Track>> =
        playlistDao.observePlaylistTracks(playlistId)
            .map { entities -> entities.map { it.toDomain() } }
            .flowOn(Dispatchers.Default)

    suspend fun getPlaylistTracksOnce(playlistId: Long): List<Track> = withContext(Dispatchers.IO) {
        playlistDao.getPlaylistTracksOnce(playlistId).map { it.toDomain() }
    }

    suspend fun createPlaylist(name: String, initialTrackIds: List<String> = emptyList()): Long =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim().ifBlank { "Untitled Playlist" }
            val now = System.currentTimeMillis()
            val id = playlistDao.insertPlaylist(
                PlaylistEntity(name = trimmed, createdAt = now, updatedAt = now)
            )
            if (initialTrackIds.isNotEmpty()) {
                playlistDao.replacePlaylistTracks(id, initialTrackIds)
            }
            id
        }

    suspend fun renamePlaylist(playlistId: Long, newName: String) = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            playlistDao.renamePlaylist(playlistId, trimmed, System.currentTimeMillis())
        }
    }

    suspend fun deletePlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun addTrackToPlaylist(playlistId: Long, trackId: String): Boolean =
        withContext(Dispatchers.IO) {
            if (playlistDao.containsTrack(playlistId, trackId)) {
                return@withContext false
            }
            val nextPos = playlistDao.getMaxPosition(playlistId) + 1
            val now = System.currentTimeMillis()
            playlistDao.insertPlaylistTrack(
                PlaylistTrackEntity(
                    playlistId = playlistId,
                    trackId = trackId,
                    position = nextPos,
                    addedAt = now
                )
            )
            playlistDao.touchPlaylist(playlistId, now)
            true
        }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: String) =
        withContext(Dispatchers.IO) {
            playlistDao.removeTrackAndCompact(playlistId, trackId)
        }

    // --- Queue Persistence ---

    suspend fun saveQueueTrackIds(trackIds: List<String>) = withContext(Dispatchers.IO) {
        queueDao.replaceQueue(trackIds)
    }

    suspend fun loadSavedQueueTrackIds(): List<String> = withContext(Dispatchers.IO) {
        queueDao.getQueueTrackIdsOnce()
    }

    // --- Library Grouping & Sorting Helpers ---

    companion object {
        private const val HISTORY_PROFILE_CACHE_TTL_MS = 60_000L

        fun sortTracks(tracks: List<Track>, order: LibrarySortOrder): List<Track> = when (order) {
            LibrarySortOrder.TITLE_ASC -> tracks.sortedBy { it.title.lowercase() }
            LibrarySortOrder.ARTIST_ASC -> tracks.sortedWith(
                compareBy<Track> { it.artist.lowercase() }.thenBy { it.title.lowercase() }
            )
            LibrarySortOrder.DATE_ADDED_DESC -> tracks.sortedByDescending { it.dateAdded }
            LibrarySortOrder.DURATION_DESC -> tracks.sortedByDescending { it.durationMs }
            LibrarySortOrder.MOST_PLAYED -> tracks.sortedWith(
                compareByDescending<Track> { it.playCount }.thenByDescending { it.lastPlayedAt }
            )
        }

        fun groupAlbums(tracks: List<Track>): List<TrackGroup> =
            tracks.groupBy { it.album.ifBlank { "Unknown Album" } }
                .entries
                .map { (album, list) ->
                    TrackGroup(
                        key = album,
                        title = album,
                        subtitle = list.firstOrNull()?.artist ?: "Various Artists",
                        trackCount = list.size,
                        totalDurationMs = list.sumOf { it.durationMs },
                        coverTrack = list.firstOrNull { it.artworkResId != null || it.artworkPath != null }
                            ?: list.firstOrNull()
                    )
                }
                .sortedBy { it.title.lowercase() }

        fun groupArtists(tracks: List<Track>): List<TrackGroup> =
            tracks.groupBy { it.artist.ifBlank { "Unknown Artist" } }
                .entries
                .map { (artist, list) ->
                    val albumCount = list.map { it.album }.distinct().size
                    TrackGroup(
                        key = artist,
                        title = artist,
                        subtitle = "$albumCount album${if (albumCount == 1) "" else "s"}",
                        trackCount = list.size,
                        totalDurationMs = list.sumOf { it.durationMs },
                        coverTrack = list.firstOrNull { it.artworkResId != null || it.artworkPath != null }
                            ?: list.firstOrNull()
                    )
                }
                .sortedBy { it.title.lowercase() }

        fun groupFolders(tracks: List<Track>): List<TrackGroup> =
            tracks.groupBy { it.folderPath.ifBlank { it.folderName } }
                .entries
                .map { (path, list) ->
                    val name = list.firstOrNull()?.folderName?.ifBlank { path.substringAfterLast('/') } ?: path
                    TrackGroup(
                        key = path,
                        title = name,
                        subtitle = path,
                        trackCount = list.size,
                        totalDurationMs = list.sumOf { it.durationMs },
                        coverTrack = list.firstOrNull { it.artworkResId != null || it.artworkPath != null }
                            ?: list.firstOrNull()
                    )
                }
                .sortedBy { it.title.lowercase() }

        fun groupGenres(tracks: List<Track>): List<TrackGroup> =
            tracks.filter { it.genre.isNotBlank() }
                .groupBy { it.genre.trim() }
                .entries
                .map { (genre, list) ->
                    TrackGroup(
                        key = genre,
                        title = genre,
                        subtitle = "${list.size} track${if (list.size == 1) "" else "s"}",
                        trackCount = list.size,
                        totalDurationMs = list.sumOf { it.durationMs },
                        coverTrack = list.firstOrNull { it.artworkResId != null || it.artworkPath != null }
                            ?: list.firstOrNull()
                    )
                }
                .sortedBy { it.title.lowercase() }

        fun groupLanguages(tracks: List<Track>): List<LanguageShelfItem> =
            tracks.filter { !it.language.isNullOrBlank() }
                .groupBy { it.language!!.trim() }
                .entries
                .map { (lang, list) ->
                    val artCandidates = list
                        .filter { it.artworkResId != null || !it.artworkPath.isNullOrBlank() }
                        .distinctBy { it.artworkPath ?: it.artworkResId?.toString() ?: it.id }
                        .take(4)
                    val sampleTracks = if (artCandidates.isNotEmpty()) {
                        artCandidates
                    } else {
                        list.take(4)
                    }
                    LanguageShelfItem(
                        language = lang,
                        trackCount = list.size,
                        totalDurationMs = list.sumOf { it.durationMs },
                        sampleTracks = sampleTracks.toStableList(),
                        sampleArtworkUri = artCandidates.firstOrNull()?.artworkPath
                    )
                }
                .sortedWith(
                    compareBy<LanguageShelfItem> {
                        it.language.equals(SongLanguageDetector.LANGUAGE_UNKNOWN, ignoreCase = true)
                    }
                        .thenByDescending { it.trackCount }
                        .thenBy { it.language.lowercase() }
                )
    }
}
