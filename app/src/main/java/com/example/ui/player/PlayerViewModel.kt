package com.example.ui.player

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.R
import com.example.data.AudioFocusBehavior
import com.example.data.AudioSettings
import com.example.data.LanguageShelfItem
import com.example.data.LibraryCategory
import com.example.data.LibrarySortOrder
import com.example.data.PlaylistSummary
import com.example.data.PreferencesRepository
import com.example.data.RepeatMode
import com.example.data.SavedFolderItem
import com.example.data.SleepTimerOption
import com.example.data.StableList
import com.example.data.ThemePreferences
import com.example.data.Track
import com.example.data.TrackGroup
import com.example.data.UserProfile
import com.example.data.intelligence.DiscoverCategory
import com.example.data.intelligence.DiscoverSection
import com.example.data.intelligence.DiscoverTuneConfig
import com.example.data.intelligence.ListeningInsights
import com.example.data.intelligence.LocalMoodAndAffinityEngine
import com.example.data.intelligence.MixFlowSequencer
import com.example.data.intelligence.MoodSmartPlaylist
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.MusicIntelligenceOutput
import com.example.data.intelligence.PlayEventHistoryAnalyzer
import com.example.data.intelligence.PlayEventRecord
import com.example.data.intelligence.PlaybackSignal
import com.example.data.intelligence.RawPlaybackEvent
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.RecommendationSnapshotRepository
import com.example.data.intelligence.RoutineMix
import com.example.data.intelligence.SignalType
import com.example.data.intelligence.SongRadioBuilder
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.data.intelligence.TrackFeedbackDecay
import com.example.data.intelligence.TrackFeedbackRecord
import com.example.data.intelligence.currentLocalDayOfWeek
import com.example.data.intelligence.currentLocalEpochDay
import com.example.data.recap.ListeningRecapRenderer
import com.example.data.recap.MonthlyListeningRecap
import com.example.data.recap.RecapPeriod
import com.example.data.library.FolderScopeMatcher
import com.example.data.library.LibraryRepository
import com.example.data.library.LibrarySearchEngine
import com.example.data.library.ScanState
import com.example.data.library.SelectedFoldersWatcher
import com.example.data.lyrics.LyricsUiState
import com.example.data.lyrics.OfflineLyricsLoader
import com.example.data.toStableList
import com.example.data.toStableMap
import com.example.playback.PlaybackController
import com.example.playback.PlaybackProgress
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import com.example.ui.theme.toAppCompatNightMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

@Immutable
data class SleepTimerState(
    val option: SleepTimerOption = SleepTimerOption.OFF,
    val remainingMs: Long? = null
)

@Immutable
data class UndoSnackbarEvent(
    val id: Long,
    val message: String,
    val actionLabel: String,
    val onUndo: () -> Unit
)

@Keep
@Immutable
data class OnboardingGateState(
    val isResolved: Boolean = false,
    val shouldShowOnboarding: Boolean = false
)

@Immutable
data class NowPlayingUiState(
    val currentTrack: Track? = null,
    val queueTracks: StableList<Track> = StableList(),
    val currentQueueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val isInitialLibraryLoaded: Boolean = true,
    val queueSourceLabel: String = ""
)

@Immutable
sealed interface LibraryDrillDown {
    @Immutable
    data class Album(val albumName: String) : LibraryDrillDown

    @Immutable
    data class Artist(val artistName: String) : LibraryDrillDown

    @Immutable
    data class Folder(val folderPath: String, val folderName: String) : LibraryDrillDown

    @Immutable
    data class Genre(val genreName: String) : LibraryDrillDown

    @Keep
    @Immutable
    data class Language(val languageName: String) : LibraryDrillDown

    @Immutable
    data class Playlist(val playlistId: Long, val playlistName: String) : LibraryDrillDown
}

@Keep
@Immutable
data class SmartPlaylistUiState(
    val selectedMood: String? = null,
    val energyFilter: String? = null,
    val discoveryBalance: Float = 0.5f,
    val seedFromCurrent: Boolean = false,
    val isGenerating: Boolean = false,
    val output: MusicIntelligenceOutput? = null,
    val activeSessionId: String? = null
)

@Keep
@Immutable
data class HomeUiState(
    val allTracks: StableList<Track> = StableList(),
    val dailyPicks: StableList<Track> = StableList(),
    val recentlyPlayed: StableList<Track> = StableList(),
    val recentlyAdded: StableList<Track> = StableList(),
    val likedTracks: StableList<Track> = StableList(),
    val mostPlayedTracks: StableList<Track> = StableList(),
    val moodCollections: StableList<MoodSmartPlaylist> = StableList(),
    val isInitialLibraryLoaded: Boolean = true
)

@Keep
@Immutable
data class DiscoverUiState(
    val allTracks: StableList<Track> = StableList(),
    val routineMixes: StableList<RoutineMix> = StableList(),
    val sections: StableList<DiscoverSection> = StableList(),
    val moodPlaylists: StableList<MoodSmartPlaylist> = StableList(),
    val anchorTrackTitle: String? = null,
    val insights: ListeningInsights = ListeningInsights(),
    val weeklyRecap: MonthlyListeningRecap = MonthlyListeningRecap(
        monthLabel = RecapPeriod.WEEKLY.label,
        totalListeningFormatted = "< 1m",
        completedPlays = 0,
        topArtist = "Various",
        topGenre = "Local library",
        topMood = "Balanced",
        hiFiPercentage = 0,
        topTracks = emptyList(),
        period = RecapPeriod.WEEKLY
    ),
    val monthlyRecap: MonthlyListeningRecap = MonthlyListeningRecap(
        monthLabel = RecapPeriod.MONTHLY.label,
        totalListeningFormatted = "< 1m",
        completedPlays = 0,
        topArtist = "Various",
        topGenre = "Local library",
        topMood = "Balanced",
        hiFiPercentage = 0,
        topTracks = emptyList(),
        period = RecapPeriod.MONTHLY
    ),
    val tuneConfig: DiscoverTuneConfig = DiscoverTuneConfig(),
    val isInitialLibraryLoaded: Boolean = true,
    val refreshCount: Int = 0,
    val errorMessage: String? = null
)

@Immutable
data class LibraryUiState(
    val allTracks: StableList<Track> = StableList(),
    val displayedTracks: StableList<Track> = StableList(),
    val albums: StableList<TrackGroup> = StableList(),
    val artists: StableList<TrackGroup> = StableList(),
    val folders: StableList<TrackGroup> = StableList(),
    val genres: StableList<TrackGroup> = StableList(),
    val languages: StableList<LanguageShelfItem> = StableList(),
    val playlists: StableList<PlaylistSummary> = StableList(),
    val savedFolderCount: Int = 0,
    val category: LibraryCategory = LibraryCategory.OVERVIEW,
    val sortOrder: LibrarySortOrder = LibrarySortOrder.DATE_ADDED_DESC,
    val searchQuery: String = "",
    val drillDown: LibraryDrillDown? = null,
    val drillDownTracks: StableList<Track> = StableList(),
    val isInitialLibraryLoaded: Boolean = true
)

class PlayerViewModel private constructor(
    application: Application,
    private val preferencesRepo: PreferencesRepository,
    private val libraryRepo: LibraryRepository,
    private val connectPlaybackController: Boolean,
    private val runStartupSync: Boolean
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        preferencesRepo = (application as? com.example.CadenceApplication)?.preferencesRepository
            ?: PreferencesRepository(application)
    )

    private constructor(
        application: Application,
        preferencesRepo: PreferencesRepository
    ) : this(
        application = application,
        preferencesRepo = preferencesRepo,
        libraryRepo = (application as? com.example.CadenceApplication)?.libraryRepository
            ?: LibraryRepository(application, preferencesRepo),
        connectPlaybackController = true,
        runStartupSync = true
    )

    private val intelligenceEngine = MusicIntelligenceEngine()
    private val tuneSessionCounter = AtomicLong(0L)

    private val sleepTimerFlow = MutableStateFlow(SleepTimerState())
    private val queueSourceOverrideFlow = MutableStateFlow<String?>(null)
    val sleepTimerState: StateFlow<SleepTimerState> = sleepTimerFlow.asStateFlow()

    val scanState: StateFlow<ScanState> get() = libraryRepo.scanState

    private val initialDiscoveryBalance = PreferencesRepository.readStartupDiscoveryBalance(application)
    private val _smartPlaylistState = MutableStateFlow(
        SmartPlaylistUiState(discoveryBalance = initialDiscoveryBalance)
    )
    val smartPlaylistState: StateFlow<SmartPlaylistUiState> = _smartPlaylistState.asStateFlow()

    private val discoverRefreshNonceFlow = MutableStateFlow(
        PreferencesRepository.readStartupDiscoverRefreshNonce(application)
    )
    private val routineRefreshNoncesFlow = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val discoverTuneConfigFlow = MutableStateFlow(
        DiscoverTuneConfig(discoveryBalance = initialDiscoveryBalance)
    )
    private val _isSavingRecap = MutableStateFlow(false)
    val isSavingRecapState: StateFlow<Boolean> = _isSavingRecap.asStateFlow()
    private val activeTuneSessionIdFlow = MutableStateFlow<String?>(null)
    private val currentEpochDayFlow = MutableStateFlow(currentLocalEpochDay())
    private val currentDateKeyFlow = MutableStateFlow(RecommendationSnapshotRepository.formatDateKey())
    private val currentTimeContextSlotFlow = MutableStateFlow(computeTimeContextSlot())

    private val categoryFlow = MutableStateFlow(LibraryCategory.OVERVIEW)
    private val searchQueryFlow = MutableStateFlow("")
    private val drillDownFlow = MutableStateFlow<LibraryDrillDown?>(null)
    val hasLibraryDrillDown: StateFlow<Boolean> = combine(
        drillDownFlow,
        categoryFlow
    ) { drill, cat ->
        drill != null || (cat != LibraryCategory.OVERVIEW && cat != LibraryCategory.SONGS)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)

    private val activePlaylistTracksFlow = MutableStateFlow<List<Track>>(emptyList())
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _undoSnackbar = MutableStateFlow<UndoSnackbarEvent?>(null)
    val undoSnackbar: StateFlow<UndoSnackbarEvent?> = _undoSnackbar.asStateFlow()

    val playlistsState: StateFlow<StableList<PlaylistSummary>> = libraryRepo.playlistsFlow
        .map { it.toStableList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), StableList())

    val savedFoldersState: StateFlow<StableList<SavedFolderItem>> = libraryRepo.savedFoldersFlow
        .map { it.toStableList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), StableList())

    val scanAllFoldersState: StateFlow<Boolean> = preferencesRepo.scanAllFoldersFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)

    val discoveryBalanceState: StateFlow<Float> = preferencesRepo.discoveryBalanceFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), initialDiscoveryBalance)

    val pauseListeningHistoryState: StateFlow<Boolean> = preferencesRepo.pauseListeningHistoryFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            PreferencesRepository.readStartupPauseListeningHistory(application)
        )

    val displayNameState: StateFlow<String> = preferencesRepo.displayNameFlow
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            PreferencesRepository.readStartupDisplayName(application)
        )

    private val _daysSinceLastVisitState: MutableStateFlow<Int> = MutableStateFlow(
        run {
            val todayEpochDay = com.example.ui.screens.currentLocalEpochDay()
            val previousVisitDay = PreferencesRepository.readStartupLastHomeVisitEpochDay(application)
            if (previousVisitDay in 0L until todayEpochDay) {
                (todayEpochDay - previousVisitDay).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                0
            }
        }
    )
    val daysSinceLastVisitState: StateFlow<Int> = _daysSinceLastVisitState.asStateFlow()

    init {
        if (runStartupSync) {
            val todayEpochDay = com.example.ui.screens.currentLocalEpochDay()
            viewModelScope.launch {
                preferencesRepo.recordHomeVisitEpochDay(todayEpochDay)
            }
        }
    }

    val suppressedTracksState: StateFlow<StableList<Track>> = combine(
        libraryRepo.trackFeedbackFlow,
        libraryRepo.allTracksFlow,
        currentEpochDayFlow
    ) { feedback, allTracks, _ ->
        if (feedback.isEmpty() || allTracks.isEmpty()) {
            return@combine StableList()
        }
        val nowMs = System.currentTimeMillis()
        val penalties = TrackFeedbackDecay.buildDirectPenaltyMap(feedback, nowMs)
        val suppressedIds = penalties.keys
            .filter { TrackFeedbackDecay.isActivelySuppressed(it, penalties) }
            .toSet()
        if (suppressedIds.isEmpty()) {
            StableList()
        } else {
            val latestByTrack = feedback.associateBy { it.trackId }
            allTracks
                .filter { it.id in suppressedIds }
                .sortedByDescending { latestByTrack[it.id]?.createdAtMs ?: 0L }
                .toStableList()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), StableList())

    val audioSettingsState: StateFlow<AudioSettings> = preferencesRepo.audioSettingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), AudioSettings())

    val minTrackDurationSecState: StateFlow<Int> = preferencesRepo.playbackPreferencesFlow
        .map { it.minTrackDurationSec }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            PreferencesRepository.DEFAULT_MIN_TRACK_DURATION_SEC
        )

    private var sleepTimerJob: Job? = null
    private var playlistObserveJob: Job? = null
    private var lyricsLoadJob: Job? = null
    private var backgroundEnrichmentJob: Job? = null
    private var audioAnalysisJob: Job? = null
    private var startupSyncCompleted: Boolean = false

    private val selectedFoldersWatcher = SelectedFoldersWatcher(
        context = application,
        scope = viewModelScope,
        onFolderChangeDetected = {
            syncSelectedFoldersInBackground()
        }
    )

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    private val playbackController: PlaybackController = PlaybackController(
        context = application,
        scope = viewModelScope,
        onQueueChanged = { ids ->
            viewModelScope.launch(Dispatchers.IO) {
                libraryRepo.saveQueueTrackIds(ids)
            }
        },
        onPlaybackError = { message ->
            showSnackbar(message)
        },
        onTrackNaturallyEnded = {
            if (sleepTimerFlow.value.option == SleepTimerOption.END_OF_TRACK) {
                playbackController.pause()
                sleepTimerFlow.value = SleepTimerState(SleepTimerOption.OFF, null)
                showSnackbar("Paused at end of track")
            }
        }
    )

    private val initialThemeSnapshot: ThemePreferences =
        PreferencesRepository.readStartupThemeSnapshot(application)

    val themeState: StateFlow<ThemePreferences> = preferencesRepo.themePreferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = initialThemeSnapshot
        )

    private val initialUserProfileSnapshot: UserProfile =
        PreferencesRepository.readStartupUserProfileSnapshot(application)

    val userProfileState: StateFlow<UserProfile> = preferencesRepo.userProfileFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = initialUserProfileSnapshot
        )

    private val _onboardingGateState = MutableStateFlow(
        if (initialUserProfileSnapshot.hasCompletedOnboarding) {
            OnboardingGateState(isResolved = true, shouldShowOnboarding = false)
        } else {
            OnboardingGateState(isResolved = false, shouldShowOnboarding = false)
        }
    )
    val onboardingGateState: StateFlow<OnboardingGateState> = _onboardingGateState.asStateFlow()

    val progressState: StateFlow<PlaybackProgress> = playbackController.progressState

    private data class NowPlayingPrefsSlice(
        val shuffleEnabled: Boolean,
        val repeatMode: RepeatMode,
        val playbackSpeed: Float,
        val lastTrackId: String?,
        val minTrackDurationSec: Int
    )

    private val nowPlayingPrefsFlow = preferencesRepo.playbackPreferencesFlow
        .map { prefs ->
            NowPlayingPrefsSlice(
                shuffleEnabled = prefs.shuffleEnabled,
                repeatMode = prefs.repeatMode,
                playbackSpeed = prefs.playbackSpeed,
                lastTrackId = prefs.lastTrackId,
                minTrackDurationSec = prefs.minTrackDurationSec
            )
        }
        .distinctUntilChanged()

    private val libraryPrefsFlow = preferencesRepo.playbackPreferencesFlow
        .map { prefs -> prefs.sortOrder to prefs.minTrackDurationSec }
        .distinctUntilChanged()

    private val queueSourceLabelFlow = combine(
        preferencesRepo.queueSourceLabelFlow,
        queueSourceOverrideFlow
    ) { persisted, override -> override ?: persisted }
        .distinctUntilChanged()

    val nowPlayingState: StateFlow<NowPlayingUiState> = combine(
        libraryRepo.allTracksFlow,
        playbackController.playbackState,
        nowPlayingPrefsFlow,
        queueSourceLabelFlow
    ) { allTracks, playback, prefs, queueSourceLabel ->
        val minDurMs = prefs.minTrackDurationSec * 1000L
        val eligibleTracks = if (minDurMs > 0L) allTracks.filter { it.durationMs >= minDurMs } else allTracks
        val trackMap = allTracks.associateBy { it.id }

        val queue = playback.queueTrackIds.mapNotNull { trackMap[it] }.ifEmpty { eligibleTracks }
        val currentTrack = playback.currentTrackId?.let { trackMap[it] }
            ?: prefs.lastTrackId?.let { trackMap[it] }
            ?: queue.firstOrNull()
        val currentIdx = if (currentTrack == null) {
            0
        } else if (playback.queueTrackIds.isNotEmpty()) {
            playback.currentQueueIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        } else {
            queue.indexOfFirst { it.id == currentTrack.id }.coerceAtLeast(0)
        }

        NowPlayingUiState(
            currentTrack = currentTrack,
            queueTracks = queue.toStableList(),
            currentQueueIndex = currentIdx,
            isPlaying = playback.isPlaying && currentTrack != null,
            isPreparing = playback.isPreparing,
            playbackSpeed = if (playback.isConnected) playback.playbackSpeed else prefs.playbackSpeed,
            shuffleEnabled = if (playback.isConnected) playback.shuffleEnabled else prefs.shuffleEnabled,
            repeatMode = if (playback.isConnected) playback.repeatMode else prefs.repeatMode,
            isInitialLibraryLoaded = true,
            queueSourceLabel = queueSourceLabel
        )
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = NowPlayingUiState(
                isInitialLibraryLoaded = false,
                queueSourceLabel = PreferencesRepository.readStartupQueueSourceLabel(application)
            )
        )

    private data class FilterInputs(
        val category: LibraryCategory,
        val sortOrder: LibrarySortOrder,
        val minTrackDurationSec: Int,
        val searchQuery: String,
        val drillDown: LibraryDrillDown?,
        val playlistTracks: List<Track>
    )

    private val filterInputsFlow = combine(
        categoryFlow,
        libraryPrefsFlow,
        searchQueryFlow,
        drillDownFlow,
        activePlaylistTracksFlow
    ) { cat, (sortOrder, minTrackDurationSec), query, drill, plTracks ->
        FilterInputs(cat, sortOrder, minTrackDurationSec, query, drill, plTracks)
    }.distinctUntilChanged()

    private val eligibleTracksWithIndexFlow = combine(
        libraryRepo.allTracksFlow,
        preferencesRepo.playbackPreferencesFlow.map { it.minTrackDurationSec }.distinctUntilChanged()
    ) { rawTracks, minDurSec ->
        val minDurMs = minDurSec * 1000L
        val eligible = if (minDurMs > 0L) {
            rawTracks.filter { it.durationMs >= minDurMs }
        } else {
            rawTracks
        }
        eligible to LibrarySearchEngine.buildIndex(eligible)
    }.flowOn(Dispatchers.Default)

    val libraryState: StateFlow<LibraryUiState> = combine(
        eligibleTracksWithIndexFlow,
        libraryRepo.playlistsFlow,
        libraryRepo.savedFoldersFlow,
        filterInputsFlow
    ) { (allTracks, indexedTracks), playlists, savedFolders, inputs ->
        val q = inputs.searchQuery.trim()
        val rankedSearchMatches = if (q.isEmpty()) {
            null
        } else {
            LibrarySearchEngine.searchIndexed(indexedTracks, q)
        }
        val matchingTracks = rankedSearchMatches ?: allTracks

        val displayed = when {
            // When actively searching, preserve relevance order (exact/prefix title matches first)
            rankedSearchMatches != null -> when (inputs.category) {
                LibraryCategory.FAVORITES -> rankedSearchMatches.filter { it.isFavorite }
                LibraryCategory.RECENT -> rankedSearchMatches.filter { it.lastPlayedAt > 0L }
                LibraryCategory.MOST_PLAYED -> rankedSearchMatches.filter { it.playCount > 0 }
                else -> rankedSearchMatches
            }
            inputs.category == LibraryCategory.SONGS ->
                LibraryRepository.sortTracks(allTracks, inputs.sortOrder)
            inputs.category == LibraryCategory.FAVORITES ->
                LibraryRepository.sortTracks(allTracks.filter { it.isFavorite }, inputs.sortOrder)
            inputs.category == LibraryCategory.RECENT ->
                allTracks.filter { it.lastPlayedAt > 0L }.sortedByDescending { it.lastPlayedAt }
            inputs.category == LibraryCategory.MOST_PLAYED ->
                allTracks.filter { it.playCount > 0 }
                    .sortedWith(compareByDescending<Track> { it.playCount }.thenByDescending { it.lastPlayedAt })
            else -> LibraryRepository.sortTracks(allTracks, inputs.sortOrder)
        }

        val drillTracks = when (val drill = inputs.drillDown) {
            null -> emptyList()
            is LibraryDrillDown.Album -> LibraryRepository.sortTracks(
                allTracks.filter { it.album.ifBlank { "Unknown Album" } == drill.albumName },
                inputs.sortOrder
            )
            is LibraryDrillDown.Artist -> LibraryRepository.sortTracks(
                allTracks.filter { it.artist.ifBlank { "Unknown Artist" } == drill.artistName },
                inputs.sortOrder
            )
            is LibraryDrillDown.Folder -> LibraryRepository.sortTracks(
                allTracks.filter { it.folderPath.ifBlank { it.folderName } == drill.folderPath },
                inputs.sortOrder
            )
            is LibraryDrillDown.Genre -> LibraryRepository.sortTracks(
                allTracks.filter { it.genre.trim() == drill.genreName },
                inputs.sortOrder
            )
            is LibraryDrillDown.Language -> LibraryRepository.sortTracks(
                allTracks.filter { it.language?.trim() == drill.languageName },
                inputs.sortOrder
            )
            is LibraryDrillDown.Playlist -> inputs.playlistTracks
        }

        val filteredPlaylists = LibrarySearchEngine.filterPlaylists(playlists, q)

        LibraryUiState(
            allTracks = allTracks.toStableList(),
            displayedTracks = displayed.toStableList(),
            albums = LibraryRepository.groupAlbums(matchingTracks).toStableList(),
            artists = LibraryRepository.groupArtists(matchingTracks).toStableList(),
            folders = LibraryRepository.groupFolders(matchingTracks).toStableList(),
            genres = LibraryRepository.groupGenres(matchingTracks).toStableList(),
            languages = LibraryRepository.groupLanguages(matchingTracks).toStableList(),
            playlists = filteredPlaylists.toStableList(),
            savedFolderCount = savedFolders.size,
            category = inputs.category,
            sortOrder = inputs.sortOrder,
            searchQuery = inputs.searchQuery,
            drillDown = inputs.drillDown,
            drillDownTracks = drillTracks.toStableList(),
            isInitialLibraryLoaded = true
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = LibraryUiState(isInitialLibraryLoaded = false)
        )

    private val currentTrackIdForDiscoverFlow = playbackController.playbackState
        .map { it.currentTrackId }
        .distinctUntilChanged()

    private val minDurationForDiscoverFlow = preferencesRepo.playbackPreferencesFlow
        .map { it.minTrackDurationSec }
        .distinctUntilChanged()

    private data class HomeContextTrigger(
        val nonce: Int,
        val feedback: List<TrackFeedbackRecord>,
        val playEvents: List<PlayEventRecord>,
        val discoveryBalance: Float
    )

    private val homeContextTriggerFlow = combine(
        discoverRefreshNonceFlow,
        libraryRepo.trackFeedbackFlow,
        libraryRepo.playEventsFlow,
        discoveryBalanceState
    ) { nonce, feedback, playEvents, discoveryBalance ->
        HomeContextTrigger(
            nonce = nonce,
            feedback = feedback,
            playEvents = playEvents,
            discoveryBalance = discoveryBalance
        )
    }.distinctUntilChanged()

    val homeState: StateFlow<HomeUiState> = combine(
        libraryRepo.allTracksFlow,
        minDurationForDiscoverFlow,
        currentEpochDayFlow,
        currentDateKeyFlow,
        homeContextTriggerFlow
    ) { rawTracks, minDurSec, epochDay, dateKey, homeCtx ->
        val minDurMs = minDurSec.coerceAtLeast(0) * 1000L
        val eligible = (if (minDurMs > 0L) {
            rawTracks.filter { it.durationMs >= minDurMs }
        } else {
            rawTracks
        })
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }

        val nowMs = System.currentTimeMillis()
        val maskById = HashMap<String, Int>(eligible.size * 2)
        for (t in eligible) {
            maskById[t.id] = TrackFeatureMatrix.encodeCategoryBitmask(t)
        }
        val historyProfile = PlayEventHistoryAnalyzer.buildProfile(
            events = homeCtx.playEvents,
            trackCategoryMaskById = maskById,
            nowMs = nowMs
        )

        // Lock Daily Picks per calendar day + refresh nonce + discovery balance via MusicIntelligenceEngine
        val dailyPicks = libraryRepo.recommendationSnapshots.ensureDailyPicksLocked(
            dateKey = dateKey,
            eligibleTracks = eligible,
            epochDay = epochDay,
            nowMs = nowMs,
            historyProfile = historyProfile,
            feedback = homeCtx.feedback,
            refreshNonce = homeCtx.nonce,
            discoveryBalance = homeCtx.discoveryBalance,
            engine = intelligenceEngine
        ).toStableList()

        val recentlyPlayed = eligible
            .filter { it.lastPlayedAt > 0L }
            .sortedByDescending { it.lastPlayedAt }
            .take(10)

        val recentlyAdded = eligible
            .sortedByDescending { it.dateAdded }
            .take(14)

        val likedTracks = eligible
            .filter { it.isFavorite }
            .sortedByDescending { it.dateAdded }

        val mostPlayedTracks = eligible
            .filter { it.playCount > 0 }
            .sortedWith(
                compareByDescending<Track> { it.playCount }
                    .thenByDescending { it.completedPlayCount }
                    .thenByDescending { it.lastPlayedAt }
            )

        val eligibleIds = eligible.mapTo(HashSet(eligible.size * 2)) { it.id }
        val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(homeCtx.feedback, nowMs)
        val suppressedIds = directPenalties.keys
            .filter { TrackFeedbackDecay.isActivelySuppressed(it, directPenalties) }
            .toSet()
        val homeBalanceKey = com.example.data.intelligence.RecommendationSnapshotRepository
            .discoveryBalanceKey(homeCtx.discoveryBalance)
        val homeBalanceSuffix = if (homeBalanceKey.isEmpty()) "" else ":$homeBalanceKey"
        val rawMoodCollections = intelligenceEngine.buildMoodPlaylists(
            tracks = eligible,
            nowMs = nowMs,
            maxTracksPerMood = RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE,
            historyProfile = historyProfile,
            feedback = homeCtx.feedback,
            discoveryBalance = homeCtx.discoveryBalance
        )
        val lockedMoodCollections = rawMoodCollections.mapNotNull { moodPl ->
            val lockedTracks = libraryRepo.recommendationSnapshots.ensureSessionLocked(
                sessionId = "mood:${moodPl.collectionId}:$dateKey:r${homeCtx.nonce}$homeBalanceSuffix",
                contextKey = "mood_${moodPl.collectionId}",
                candidateTrackIds = moodPl.tracks.map { it.id },
                eligibleTrackIds = eligibleIds,
                suppressedTrackIds = suppressedIds,
                nowMs = nowMs
            )
            if (lockedTracks.size < RecommendationCore.MIN_MOOD_COLLECTION_TRACKS) null
            else moodPl.copy(tracks = lockedTracks.toStableList())
        }.toStableList()

        HomeUiState(
            allTracks = eligible.toStableList(),
            dailyPicks = dailyPicks,
            recentlyPlayed = recentlyPlayed.toStableList(),
            recentlyAdded = recentlyAdded.toStableList(),
            likedTracks = likedTracks.toStableList(),
            mostPlayedTracks = mostPlayedTracks.toStableList(),
            moodCollections = lockedMoodCollections,
            isInitialLibraryLoaded = true
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = HomeUiState(isInitialLibraryLoaded = false)
        )

    private data class DiscoverContextTrigger(
        val nonce: Int,
        val dateKey: String,
        val activeTuneSessionId: String?,
        val routineRefreshNonces: Map<String, Int>
    )

    private val discoverContextTriggerFlow = combine(
        discoverRefreshNonceFlow,
        currentDateKeyFlow,
        currentTimeContextSlotFlow,
        activeTuneSessionIdFlow,
        routineRefreshNoncesFlow
    ) { nonce, dateKey, _, activeTuneSessionId, routineNonces ->
        DiscoverContextTrigger(
            nonce = nonce,
            dateKey = dateKey,
            activeTuneSessionId = activeTuneSessionId,
            routineRefreshNonces = routineNonces
        )
    }.distinctUntilChanged()

    private data class DiscoverFilterAndHistory(
        val minDurSec: Int,
        val legacyTotalListeningMs: Long,
        val playEvents: List<PlayEventRecord>,
        val historyHeardMs: Long,
        val feedback: List<TrackFeedbackRecord>
    )

    private val discoverFilterAndListeningFlow = combine(
        minDurationForDiscoverFlow,
        preferencesRepo.totalListeningMsFlow,
        libraryRepo.playEventsFlow,
        libraryRepo.totalHeardMsFlow,
        libraryRepo.trackFeedbackFlow
    ) { minDurSec, totalListeningMs, playEvents, historyHeardMs, feedback ->
        DiscoverFilterAndHistory(
            minDurSec = minDurSec,
            legacyTotalListeningMs = totalListeningMs,
            playEvents = playEvents,
            historyHeardMs = historyHeardMs,
            feedback = feedback
        )
    }.distinctUntilChanged()

    val discoverState: StateFlow<DiscoverUiState> = combine(
        libraryRepo.allTracksFlow,
        currentTrackIdForDiscoverFlow,
        discoverFilterAndListeningFlow,
        discoverContextTriggerFlow,
        discoverTuneConfigFlow
    ) { rawTracks, currentTrackId, filterAndHistory, trigger, tuneConfig ->
        val minDurSec = filterAndHistory.minDurSec
        val minDurMs = minDurSec.coerceAtLeast(0) * 1000L
        val eligibleTracks = (if (minDurMs > 0L) {
            rawTracks.filter { it.durationMs >= minDurMs }
        } else {
            rawTracks
        })
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }

        val nowMs = System.currentTimeMillis()
        val maskById = HashMap<String, Int>(eligibleTracks.size * 2)
        for (t in eligibleTracks) {
            maskById[t.id] = TrackFeatureMatrix.encodeCategoryBitmask(t)
        }
        val historyProfile = PlayEventHistoryAnalyzer.buildProfile(
            events = filterAndHistory.playEvents,
            trackCategoryMaskById = maskById,
            nowMs = nowMs
        )
        val totalListeningMs = PlayEventHistoryAnalyzer.resolveEffectiveListeningMs(
            historyHeardMs = filterAndHistory.historyHeardMs,
            fallbackMeasuredMs = filterAndHistory.legacyTotalListeningMs,
            historyEventCount = historyProfile.eventCount
        )
        val eligibleIds = eligibleTracks.mapTo(HashSet(eligibleTracks.size * 2)) { it.id }
        val dateKey = trigger.dateKey
        val nonce = trigger.nonce
        val tuneSignature = "${tuneConfig.selectedMood.orEmpty()}:${tuneConfig.energyFilter.orEmpty()}:${(tuneConfig.discoveryBalance * 100).toInt()}"

        try {
            val directPenalties = TrackFeedbackDecay.buildDirectPenaltyMap(filterAndHistory.feedback, nowMs)
            val suppressedIds = directPenalties.keys
                .filter { TrackFeedbackDecay.isActivelySuppressed(it, directPenalties) }
                .toSet()
            val unsuppressedTracks = TrackFeedbackDecay.filterUnsuppressed(eligibleTracks, directPenalties)

            val feed = intelligenceEngine.generateDiscoverFeed(
                libraryTracks = eligibleTracks,
                currentTrackId = currentTrackId,
                nowMs = nowMs,
                shuffleNonce = nonce,
                maxTracksPerSection = RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE,
                tuneConfig = tuneConfig,
                totalListeningMs = totalListeningMs,
                historyProfile = historyProfile,
                feedback = filterAndHistory.feedback,
                playEvents = filterAndHistory.playEvents,
                routineRefreshNonces = trigger.routineRefreshNonces
            )

            val discoverBalanceKey = com.example.data.intelligence.RecommendationSnapshotRepository
                .discoveryBalanceKey(tuneConfig.discoveryBalance)
            val discoverBalanceSuffix = if (discoverBalanceKey.isEmpty()) "" else ":$discoverBalanceKey"

            // Lock all Context-Aware Routine Mixes in Room under distinct date + routine + balance session keys
            val lockedRoutineMixes = libraryRepo.recommendationSnapshots.ensureRoutineMixesLocked(
                dateKey = dateKey,
                routineMixes = feed.routineMixes,
                eligibleTrackIds = eligibleIds,
                suppressedTrackIds = suppressedIds,
                refreshNonce = nonce,
                discoveryBalance = tuneConfig.discoveryBalance,
                nowMs = nowMs,
                routineRefreshNonces = trigger.routineRefreshNonces
            ).map { mix ->
                mix.copy(tracks = MixFlowSequencer.orderSmoothly(mix.tracks).toStableList())
            }.filter { it.tracks.isNotEmpty() }.toStableList()

            // Lock all Mood Playlists in Room (up to 10 distinct tracks per sessionId)
            val lockedMoodPlaylists = feed.moodPlaylists.mapNotNull { moodPl ->
                val lockedTracks = libraryRepo.recommendationSnapshots.ensureSessionLocked(
                    sessionId = "mood:${moodPl.collectionId}:$dateKey:r$nonce$discoverBalanceSuffix",
                    contextKey = "mood_${moodPl.collectionId}",
                    candidateTrackIds = moodPl.tracks.map { it.id },
                    eligibleTrackIds = eligibleIds,
                    suppressedTrackIds = suppressedIds,
                    nowMs = nowMs
                )
                if (lockedTracks.size < RecommendationCore.MIN_MOOD_COLLECTION_TRACKS) {
                    null
                } else {
                    moodPl.copy(tracks = MixFlowSequencer.orderSmoothly(lockedTracks).toStableList())
                }
            }.toStableList()

            // Lock all Discover sections (Made for You, Smart Mix / Tune Mix, Rediscover, etc.) up to 10 tracks
            val lockedSections = feed.sections.map { section ->
                val sessionId = when (section.category) {
                    DiscoverCategory.MADE_FOR_YOU -> "made_for_you:$dateKey:r$nonce:$tuneSignature"
                    DiscoverCategory.SMART_MIX -> trigger.activeTuneSessionId
                        ?: "smart_mix:$dateKey:r$nonce:$tuneSignature"
                    DiscoverCategory.CONTINUE_THE_VIBE ->
                        "discover:${section.category.id}:${feed.anchorTrackId ?: "none"}:$dateKey:r$nonce$discoverBalanceSuffix"
                    else -> "discover:${section.category.id}:$dateKey:r$nonce$discoverBalanceSuffix"
                }
                val rawLocked = libraryRepo.recommendationSnapshots.ensureSessionLocked(
                    sessionId = sessionId,
                    contextKey = section.category.id,
                    candidateTrackIds = section.tracks.map { it.id },
                    eligibleTrackIds = eligibleIds,
                    suppressedTrackIds = suppressedIds,
                    nowMs = nowMs
                )
                val anchorTrack = feed.anchorTrackId?.let { id ->
                    unsuppressedTracks.firstOrNull { it.id == id } ?: eligibleTracks.firstOrNull { it.id == id }
                }
                val orderedTracks = MixFlowSequencer.orderSmoothly(
                    tracks = rawLocked,
                    anchorTrack = if (section.category == DiscoverCategory.CONTINUE_THE_VIBE) anchorTrack else null
                )
                val rebuiltCues = intelligenceEngine.buildTrackCuesForLockedSection(
                    category = section.category,
                    lockedTracks = orderedTracks,
                    libraryTracks = eligibleTracks,
                    anchorTrackId = feed.anchorTrackId,
                    nowMs = nowMs,
                    tuneConfig = tuneConfig,
                    shuffleNonce = nonce,
                    playEvents = filterAndHistory.playEvents
                )
                section.copy(
                    tracks = orderedTracks.toStableList(),
                    trackCues = rebuiltCues.toStableMap()
                )
            }.toStableList()

            val weeklyRecap = intelligenceEngine.buildPeriodRecap(
                period = RecapPeriod.WEEKLY,
                playEvents = filterAndHistory.playEvents,
                tracks = eligibleTracks,
                nowMs = nowMs
            )
            val monthlyRecap = intelligenceEngine.buildPeriodRecap(
                period = RecapPeriod.MONTHLY,
                playEvents = filterAndHistory.playEvents,
                tracks = eligibleTracks,
                nowMs = nowMs
            )

            DiscoverUiState(
                allTracks = eligibleTracks.toStableList(),
                routineMixes = lockedRoutineMixes,
                sections = lockedSections,
                moodPlaylists = lockedMoodPlaylists,
                anchorTrackTitle = feed.anchorTrackTitle,
                insights = feed.insights,
                weeklyRecap = weeklyRecap,
                monthlyRecap = monthlyRecap,
                tuneConfig = tuneConfig,
                isInitialLibraryLoaded = true,
                refreshCount = nonce,
                errorMessage = null
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) {
                Log.e("PlayerViewModel", "Failed to build Discover feed", t)
            } else {
                Log.e("PlayerViewModel", "Failed to build Discover feed: ${t.javaClass.simpleName}")
            }
            DiscoverUiState(
                allTracks = eligibleTracks.toStableList(),
                routineMixes = StableList(),
                sections = StableList(),
                moodPlaylists = StableList(),
                anchorTrackTitle = null,
                insights = intelligenceEngine.buildListeningInsights(eligibleTracks, totalListeningMs),
                weeklyRecap = intelligenceEngine.buildPeriodRecap(
                    period = RecapPeriod.WEEKLY,
                    playEvents = filterAndHistory.playEvents,
                    tracks = eligibleTracks,
                    nowMs = nowMs
                ),
                monthlyRecap = intelligenceEngine.buildPeriodRecap(
                    period = RecapPeriod.MONTHLY,
                    playEvents = filterAndHistory.playEvents,
                    tracks = eligibleTracks,
                    nowMs = nowMs
                ),
                tuneConfig = tuneConfig,
                isInitialLibraryLoaded = true,
                refreshCount = nonce,
                errorMessage = t.message?.takeIf { it.isNotBlank() } ?: "Unable to build local mixes right now."
            )
        }
    }
        .flowOn(Dispatchers.Default)
        .catch { t ->
            if (BuildConfig.DEBUG) {
                Log.e("PlayerViewModel", "Discover stream encountered an error", t)
            } else {
                Log.e("PlayerViewModel", "Discover stream encountered an error: ${t.javaClass.simpleName}")
            }
            emit(
                DiscoverUiState(
                    isInitialLibraryLoaded = true,
                    errorMessage = t.message?.takeIf { it.isNotBlank() } ?: "Unable to load Discover right now."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DiscoverUiState(isInitialLibraryLoaded = false)
        )

    init {
        viewModelScope.launch {
            preferencesRepo.discoverRefreshNonceFlow.collect { persistedNonce ->
                if (persistedNonce > discoverRefreshNonceFlow.value) {
                    discoverRefreshNonceFlow.value = persistedNonce
                }
            }
        }
        viewModelScope.launch {
            preferencesRepo.discoveryBalanceFlow.collect { persistedBalance ->
                val clamped = persistedBalance.coerceIn(0f, 1f)
                if (kotlin.math.abs(discoverTuneConfigFlow.value.discoveryBalance - clamped) > 0.001f) {
                    discoverTuneConfigFlow.value = discoverTuneConfigFlow.value.copy(discoveryBalance = clamped)
                }
                if (kotlin.math.abs(_smartPlaylistState.value.discoveryBalance - clamped) > 0.001f) {
                    _smartPlaylistState.value = _smartPlaylistState.value.copy(discoveryBalance = clamped)
                }
            }
        }
        viewModelScope.launch {
            resolveStartupOnboardingGate()
            preferencesRepo.hasCompletedOnboarding.collect { completed ->
                if (completed && _onboardingGateState.value.shouldShowOnboarding) {
                    _onboardingGateState.value = OnboardingGateState(
                        isResolved = true,
                        shouldShowOnboarding = false
                    )
                }
            }
        }
        if (connectPlaybackController) {
            playbackController.connect()
        }
        if (runStartupSync) {
            viewModelScope.launch {
                combine(
                    libraryRepo.savedFoldersFlow,
                    preferencesRepo.scanAllFoldersFlow
                ) { folders, scanAll ->
                    folders.map { item ->
                        FolderScopeMatcher.normalize(
                            rawUriOrPath = item.treeUri,
                            displayName = item.displayName
                        )
                    } to scanAll
                }.collect { (normalized, scanAll) ->
                    selectedFoldersWatcher.updateFolders(normalized, scanAll)
                }
            }
            viewModelScope.launch {
                withContext(Dispatchers.IO) {
                    libraryRepo.ensureInitialized()
                    runCatching { libraryRepo.recommendationSnapshots.pruneOldSnapshots() }
                    runCatching { libraryRepo.prunePlayEvents() }
                    runCatching { libraryRepo.pruneTrackFeedback() }
                }
                val savedFolders = libraryRepo.getSavedFoldersOnce()
                val scanAll = preferencesRepo.isScanAllFoldersEnabled()
                val existingCount = libraryRepo.getAllTracksOnce().size

                // Stage 1 fast startup scan strictly on selected folders (or all folders if explicitly enabled)
                if (savedFolders.isNotEmpty() || scanAll) {
                    val showStartupWave = existingCount == 0
                    libraryRepo.scanner.syncSelectedFolders(
                        scanAllFolders = scanAll,
                        showProgress = showStartupWave,
                        pruneOutOfScope = true
                    )
                }
                startupSyncCompleted = true
                restorePlaybackSessionIfIdle()
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching { libraryRepo.backfillMissingLanguages() }
                }
                scheduleStage2Enrichment()
            }
            viewModelScope.launch {
                var wasScanning = false
                libraryRepo.scanState
                    .map { it.isScanning }
                    .distinctUntilChanged()
                    .collect { scanning ->
                        if (scanning) {
                            wasScanning = true
                            audioAnalysisJob?.cancel()
                        } else if (wasScanning && startupSyncCompleted) {
                            wasScanning = false
                            scheduleAudioAnalysis()
                        }
                    }
            }
        }
    }

    fun onAppResumed() {
        // Auto-refresh date-seeded Daily Picks across midnight & keep Routine Mixes aligned with clock
        val nowMs = System.currentTimeMillis()
        val latestDay = currentLocalEpochDay(nowMs)
        if (currentEpochDayFlow.value != latestDay) {
            currentEpochDayFlow.value = latestDay
        }
        val latestDateKey = RecommendationSnapshotRepository.formatDateKey(nowMs)
        if (currentDateKeyFlow.value != latestDateKey) {
            currentDateKeyFlow.value = latestDateKey
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { libraryRepo.recommendationSnapshots.pruneOldSnapshots(nowMs) }
            }
        }
        val latestSlot = computeTimeContextSlot(nowMs)
        if (currentTimeContextSlotFlow.value != latestSlot) {
            currentTimeContextSlotFlow.value = latestSlot
        }
        selectedFoldersWatcher.start()
        if (startupSyncCompleted) {
            viewModelScope.launch {
                syncSelectedFoldersInBackground()
            }
            scheduleAudioAnalysis()
        }
    }

    private fun computeTimeContextSlot(nowMs: Long = System.currentTimeMillis()): Long {
        val day = currentLocalEpochDay(nowMs)
        val hour = LocalMoodAndAffinityEngine.currentLocalHour(nowMs)
        val dow = currentLocalDayOfWeek(nowMs)
        return (day shl 8) xor (dow.toLong() shl 5) xor hour.toLong()
    }

    fun onAppPaused() {
        selectedFoldersWatcher.stop()
    }

    private suspend fun syncSelectedFoldersInBackground() {
        val scanAll = preferencesRepo.isScanAllFoldersEnabled()
        val savedFolders = libraryRepo.getSavedFoldersOnce()
        if (!scanAll && savedFolders.isEmpty()) return
        val result = libraryRepo.scanner.syncSelectedFolders(
            scanAllFolders = scanAll,
            showProgress = false,
            pruneOutOfScope = true
        )
        if (result.addedCount > 0) {
            scheduleStage2Enrichment()
        }
    }

    private fun scheduleStage2Enrichment() {
        backgroundEnrichmentJob?.cancel()
        backgroundEnrichmentJob = viewModelScope.launch(Dispatchers.IO) {
            libraryRepo.runBackgroundEnrichment()
            scheduleAudioAnalysis()
        }
    }

    private fun scheduleAudioAnalysis() {
        if (libraryRepo.scanState.value.isScanning) return
        if (audioAnalysisJob?.isActive == true) return
        audioAnalysisJob = viewModelScope.launch(Dispatchers.IO) {
            runCatching { libraryRepo.runBackgroundAudioAnalysis() }
        }
    }

    private suspend fun restorePlaybackSessionIfIdle() {
        val connected = playbackController.playbackState.first { it.isConnected }
        if (connected.queueTrackIds.isNotEmpty() || playbackController.hasActiveQueue()) {
            return
        }

        val (allTracks, prefs, savedQueueIds) = withContext(Dispatchers.IO) {
            val tracks = libraryRepo.getAllTracksOnce()
            if (tracks.isEmpty()) {
                Triple(emptyList<Track>(), null, emptyList<String>())
            } else {
                Triple(
                    tracks,
                    preferencesRepo.playbackPreferencesFlow.first(),
                    libraryRepo.loadSavedQueueTrackIds()
                )
            }
        }
        if (allTracks.isEmpty() || prefs == null) {
            // Fresh empty library: stay completely idle with zero background synthesis or fake tracks
            return
        }

        val trackMap = allTracks.associateBy { it.id }
        val restoredQueue = savedQueueIds.mapNotNull { trackMap[it] }.ifEmpty { allTracks }
        val startIdx = prefs.lastTrackId?.let { id ->
            restoredQueue.indexOfFirst { it.id == id }.takeIf { it >= 0 }
        } ?: 0

        playbackController.setQueue(
            tracks = restoredQueue,
            startIndex = startIdx,
            startPositionMs = prefs.lastPositionMs,
            autoPlay = false
        )
        playbackController.setRepeatMode(prefs.repeatMode)
        playbackController.setShuffleEnabled(prefs.shuffleEnabled)
        playbackController.setPlaybackSpeed(prefs.playbackSpeed)
    }

    // --- Playback Controls ---

    fun togglePlayPause() {
        if (!playbackController.hasActiveQueue()) {
            val state = nowPlayingState.value
            if (state.queueTracks.isEmpty()) return
            viewModelScope.launch {
                playbackController.setQueue(
                    tracks = state.queueTracks,
                    startIndex = state.currentQueueIndex,
                    autoPlay = true
                )
            }
            return
        }
        playbackController.togglePlayPause()
    }

    fun setQueueSourceLabel(label: String) {
        val safeLabel = label.trim().take(PreferencesRepository.MAX_QUEUE_SOURCE_LABEL_LENGTH)
        queueSourceOverrideFlow.value = safeLabel
        viewModelScope.launch {
            preferencesRepo.setQueueSourceLabel(safeLabel)
        }
    }

    fun setDisplayName(name: String) {
        val safeName = com.example.ui.screens.sanitizeGreetingName(name)
        viewModelScope.launch {
            preferencesRepo.setDisplayName(safeName)
        }
    }

    fun playTracks(
        tracks: List<Track>,
        startIndex: Int = 0,
        shuffle: Boolean = false,
        sourceLabel: String? = null
    ) {
        if (tracks.isEmpty()) return
        if (sourceLabel != null) {
            setQueueSourceLabel(sourceLabel)
        }
        val ordered = if (shuffle) tracks.shuffled() else tracks
        val safeIdx = if (shuffle) 0 else startIndex.coerceIn(0, ordered.lastIndex)
        viewModelScope.launch {
            playbackController.setQueue(
                tracks = ordered,
                startIndex = safeIdx,
                startPositionMs = 0L,
                autoPlay = true
            )
            if (shuffle) {
                playbackController.setShuffleEnabled(true)
                preferencesRepo.setShuffleEnabled(true)
            }
        }
    }

    fun selectTrackFromList(
        track: Track,
        contextTracks: List<Track>,
        sourceLabel: String? = null
    ) {
        val list = contextTracks.ifEmpty { libraryState.value.allTracks }
        val idx = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        playTracks(list, startIndex = idx, shuffle = false, sourceLabel = sourceLabel)
    }

    fun selectQueueIndex(index: Int) {
        playbackController.playAtQueueIndex(index)
    }

    fun nextTrack() {
        // Early-skip evaluation (< min(25%, 45s) after >= 5s) is handled by CadencePlaybackService.
        playbackController.next()
    }

    internal suspend fun recordPlaybackSignalForTest(event: RawPlaybackEvent): PlaybackSignal? =
        libraryRepo.processPlaybackEvent(event)

    fun previousTrack() = playbackController.previous()

    fun seekToFraction(fraction: Float) {
        val track = nowPlayingState.value.currentTrack ?: return
        val dur = progressState.value.durationMs
            .takeIf { it > 0L } ?: track.durationMs.coerceAtLeast(1L)
        playbackController.seekTo((fraction.coerceIn(0f, 1f) * dur).toLong())
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 2.0f)
        playbackController.setPlaybackSpeed(clamped)
        viewModelScope.launch { preferencesRepo.setPlaybackSpeed(clamped) }
    }

    fun cyclePlaybackSpeed() {
        val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val current = nowPlayingState.value.playbackSpeed
        val idx = speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
        val nextSpeed = speeds[(idx + 1) % speeds.size]
        setPlaybackSpeed(nextSpeed)
    }

    // --- Offline Lyrics ---

    fun loadLyricsForTrack(track: Track) {
        val existing = _lyricsState.value
        val alreadyShowingSameTrack =
            existing is LyricsUiState.Available && existing.lyrics.trackId == track.id
        val cachedPreview = if (!alreadyShowingSameTrack) {
            OfflineLyricsLoader.peekCachedLyrics(track)?.takeIf { it.lines.isNotEmpty() }
        } else {
            null
        }

        if (cachedPreview != null) {
            _lyricsState.value = LyricsUiState.Available(cachedPreview)
        } else if (!alreadyShowingSameTrack) {
            _lyricsState.value = LyricsUiState.Loading(track.id)
        }

        lyricsLoadJob?.cancel()
        lyricsLoadJob = viewModelScope.launch {
            val loaded = OfflineLyricsLoader.loadLyricsForTrack(getApplication(), track)
            val newState = if (loaded != null && loaded.lines.isNotEmpty()) {
                LyricsUiState.Available(loaded)
            } else {
                LyricsUiState.Empty(trackId = track.id, trackTitle = track.title)
            }

            if (_lyricsState.value != newState) {
                _lyricsState.value = newState
            }

            if (loaded != null && loaded.lines.isNotEmpty() && !alreadyShowingSameTrack) {
                viewModelScope.launch(Dispatchers.IO) {
                    runCatching {
                        val lyricsBody = loaded.lines.joinToString("\n") { it.text }
                        libraryRepo.refineTrackLanguageFromLyrics(
                            track = track,
                            lyricsText = lyricsBody,
                            embeddedLanguageTag = loaded.embeddedLanguageTag
                        )
                    }
                }
            }
        }
    }

    fun seekToMs(positionMs: Long) {
        playbackController.seekTo(positionMs)
    }

    fun setLyricsSyncActive(active: Boolean) {
        playbackController.setHighFrequencyPolling(active)
    }

    fun queryLivePlaybackPositionMs(): Long = playbackController.queryLivePositionMs()

    fun toggleShuffle() {
        val next = !nowPlayingState.value.shuffleEnabled
        playbackController.setShuffleEnabled(next)
        viewModelScope.launch { preferencesRepo.setShuffleEnabled(next) }
    }

    fun cycleRepeatMode() {
        val next = nowPlayingState.value.repeatMode.next()
        playbackController.setRepeatMode(next)
        viewModelScope.launch { preferencesRepo.setRepeatMode(next) }
    }

    fun toggleFavorite(trackId: String? = nowPlayingState.value.currentTrack?.id) {
        val id = trackId ?: return
        viewModelScope.launch {
            libraryRepo.toggleFavorite(id)
        }
    }

    // --- Queue Operations ---

    fun playNext(track: Track) {
        viewModelScope.launch {
            val ok = playbackController.playNext(track)
            if (ok) {
                showSnackbar("Playing \"${track.title}\" next")
            } else {
                showSnackbar("Preparing playback service — try again")
            }
        }
    }

    fun addToQueue(track: Track) {
        viewModelScope.launch {
            val ok = playbackController.addToQueue(track)
            if (ok) {
                showSnackbar("Added \"${track.title}\" to queue")
            } else {
                showSnackbar("Preparing playback service — try again")
            }
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        playbackController.moveQueueItem(fromIndex, toIndex)
    }

    fun removeQueueItem(index: Int) {
        playbackController.removeQueueItem(index)
    }

    fun clearQueue() {
        playbackController.clearUpcomingQueue()
        showSnackbar("Cleared upcoming queue")
    }

    fun saveQueueAsPlaylist(name: String) {
        val ids = nowPlayingState.value.queueTracks.map { it.id }
        if (ids.isEmpty()) return
        viewModelScope.launch {
            libraryRepo.createPlaylist(name, ids)
            showSnackbar("Saved playlist \"$name\"")
        }
    }

    // --- Playlists ---

    fun createPlaylist(name: String, initialTrackId: String? = null) {
        viewModelScope.launch {
            val initial = listOfNotNull(initialTrackId)
            libraryRepo.createPlaylist(name, initial)
            showSnackbar("Created playlist \"${name.trim().ifBlank { "Untitled Playlist" }}\"")
        }
    }

    fun renamePlaylist(playlistId: Long, newName: String) {
        viewModelScope.launch {
            libraryRepo.renamePlaylist(playlistId, newName)
            val currentDrill = drillDownFlow.value
            if (currentDrill is LibraryDrillDown.Playlist && currentDrill.playlistId == playlistId) {
                drillDownFlow.value = LibraryDrillDown.Playlist(playlistId, newName.trim())
            }
            showSnackbar("Renamed playlist")
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            libraryRepo.deletePlaylist(playlistId)
            val currentDrill = drillDownFlow.value
            if (currentDrill is LibraryDrillDown.Playlist && currentDrill.playlistId == playlistId) {
                closeDrillDown()
            }
            showSnackbar("Deleted playlist")
        }
    }

    fun addTrackToPlaylist(playlistId: Long, track: Track) {
        viewModelScope.launch {
            val added = libraryRepo.addTrackToPlaylist(playlistId, track.id)
            showSnackbar(
                if (added) "Added \"${track.title}\" to playlist" else "Already in playlist"
            )
        }
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackId: String) {
        viewModelScope.launch {
            libraryRepo.removeTrackFromPlaylist(playlistId, trackId)
        }
    }

    fun playPlaylist(playlistId: Long, shuffle: Boolean = false) {
        viewModelScope.launch {
            val tracks = libraryRepo.getPlaylistTracksOnce(playlistId)
            if (tracks.isEmpty()) {
                showSnackbar("This playlist is empty")
            } else {
                val playlistName = playlistsState.value
                    .firstOrNull { it.id == playlistId }
                    ?.name
                    ?.takeIf { it.isNotBlank() }
                    ?: getApplication<Application>().getString(R.string.queue_source_playlist)
                playTracks(tracks, startIndex = 0, shuffle = shuffle, sourceLabel = playlistName)
            }
        }
    }

    fun importM3uPlaylist(uri: Uri) {
        viewModelScope.launch {
            val appContext = getApplication<Application>()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                        readBoundedUtf8(stream, MAX_M3U_BYTES)
                    } ?: error("Unable to read playlist file")
                    val entries = com.example.data.playlist.M3uPlaylistCodec.parseM3u(text)
                    val library = libraryState.value.allTracks
                    val matched = com.example.data.playlist.M3uPlaylistCodec.matchEntriesToLibrary(entries, library)
                    val fileName = uri.lastPathSegment
                        ?.substringAfterLast('/')
                        ?.substringBeforeLast('.')
                        ?.takeIf { it.isNotBlank() }
                        ?: "Imported M3U"
                    Triple(fileName, entries.size, matched)
                }
            }
            result.onSuccess { (playlistName, totalEntries, matchedTracks) ->
                if (matchedTracks.isEmpty()) {
                    showSnackbar("No matching library tracks found ($totalEntries entries)")
                } else {
                    libraryRepo.createPlaylist(playlistName, matchedTracks.map { it.id })
                    showSnackbar("Imported \"$playlistName\" (${matchedTracks.size}/$totalEntries tracks)")
                }
            }.onFailure { err ->
                if (err is M3uFileTooLargeException) {
                    showSnackbar("Playlist file is too large (max ${MAX_M3U_BYTES / (1024 * 1024)} MB)")
                } else {
                    showSnackbar("Could not import M3U playlist")
                }
            }
        }
    }

    fun exportPlaylistAsM3u(playlistId: Long, targetUri: Uri) {
        viewModelScope.launch {
            val appContext = getApplication<Application>()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tracks = libraryRepo.getPlaylistTracksOnce(playlistId)
                    val m3uText = com.example.data.playlist.M3uPlaylistCodec.serializeM3u(tracks)
                    appContext.contentResolver.openOutputStream(targetUri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(m3uText)
                    } ?: error("Unable to write M3U file")
                    tracks.size
                }
            }
            result.onSuccess { count ->
                showSnackbar("Exported $count track${if (count == 1) "" else "s"} to M3U")
            }.onFailure {
                showSnackbar("Could not export M3U playlist")
            }
        }
    }

    fun saveMonthlyRecapImage() {
        saveRecapImage(RecapPeriod.MONTHLY)
    }

    fun saveRecapImage(period: RecapPeriod) {
        if (_isSavingRecap.value) return
        viewModelScope.launch {
            _isSavingRecap.value = true
            try {
                val appContext = getApplication<Application>()
                val state = discoverState.value
                val recap = when (period) {
                    RecapPeriod.WEEKLY -> state.weeklyRecap
                    RecapPeriod.MONTHLY -> state.monthlyRecap
                }
                val result = ListeningRecapRenderer.saveRecapPng(appContext, recap)
                result.onSuccess {
                    showSnackbar(appContext.getString(com.example.R.string.recap_saved_toast))
                }.onFailure {
                    showSnackbar(appContext.getString(com.example.R.string.recap_save_failed))
                }
            } finally {
                _isSavingRecap.value = false
            }
        }
    }

    // --- Library Scanning & Browsing ---

    fun setLibraryCategory(category: LibraryCategory) {
        categoryFlow.value = category
        closeDrillDown()
    }

    fun setSortOrder(order: LibrarySortOrder) {
        viewModelScope.launch { preferencesRepo.setSortOrder(order) }
    }

    fun updateSearchQuery(query: String) {
        searchQueryFlow.value = query
    }

    fun openDrillDown(drillDown: LibraryDrillDown) {
        playlistObserveJob?.cancel()
        drillDownFlow.value = drillDown
        if (drillDown is LibraryDrillDown.Playlist) {
            playlistObserveJob = viewModelScope.launch {
                libraryRepo.observePlaylistTracks(drillDown.playlistId).collect { list ->
                    activePlaylistTracksFlow.value = list
                }
            }
        } else {
            activePlaylistTracksFlow.value = emptyList()
        }
    }

    fun closeDrillDown() {
        playlistObserveJob?.cancel()
        drillDownFlow.value = null
        activePlaylistTracksFlow.value = emptyList()
    }

    fun importAudioFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            if (!userProfileState.value.hasCompletedOnboarding) {
                preferencesRepo.completeOnboarding()
            }
            val minSec = preferencesRepo.getMinTrackDurationSec()
            val result = libraryRepo.scanner.importAudioFiles(uris, minSec)
            val msg = buildScanSummary(result.addedCount, result.skippedDuplicates, result.failedCount)
            showSnackbar(msg)
            if (result.firstAddedTrackId != null) {
                val all = libraryRepo.getAllTracksOnce()
                val idx = all.indexOfFirst { it.id == result.firstAddedTrackId }
                if (idx >= 0) {
                    playTracks(all, startIndex = idx, shuffle = false)
                }
            }
        }
    }

    fun addMusicFolder(treeUri: Uri) {
        viewModelScope.launch {
            if (!userProfileState.value.hasCompletedOnboarding) {
                preferencesRepo.completeOnboarding()
            }
            // Selecting an explicit music folder narrows scope strictly to selected folders
            preferencesRepo.setScanAllFoldersEnabled(false)
            val minSec = preferencesRepo.getMinTrackDurationSec()
            val result = libraryRepo.scanner.scanSafFolderTree(treeUri, minSec)
            scheduleStage2Enrichment()
            showSnackbar(buildScanSummary(result.addedCount, result.skippedDuplicates, result.failedCount, result.prunedCount))
        }
    }

    fun removeSavedFolder(treeUri: String) {
        viewModelScope.launch {
            libraryRepo.removeSavedFolder(treeUri)
            val scanAll = preferencesRepo.isScanAllFoldersEnabled()
            if (!scanAll) {
                val remaining = libraryRepo.getSavedFoldersOnce()
                if (remaining.isEmpty()) {
                    libraryRepo.pruneAllFolderTracksIfNoScope()
                } else {
                    libraryRepo.scanner.syncSelectedFolders(
                        scanAllFolders = false,
                        showProgress = false,
                        pruneOutOfScope = true
                    )
                }
            }
            showSnackbar("Removed music folder")
        }
    }

    fun setScanAllFoldersEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setScanAllFoldersEnabled(enabled)
            if (enabled) {
                val result = libraryRepo.scanner.syncSelectedFolders(
                    scanAllFolders = true,
                    showProgress = true,
                    pruneOutOfScope = false
                )
                scheduleStage2Enrichment()
                showSnackbar(buildScanSummary(result.addedCount, result.skippedDuplicates, result.failedCount, result.prunedCount))
            } else {
                val remaining = libraryRepo.getSavedFoldersOnce()
                if (remaining.isEmpty()) {
                    libraryRepo.pruneAllFolderTracksIfNoScope()
                    showSnackbar("Restricted to selected folders")
                } else {
                    val result = libraryRepo.scanner.syncSelectedFolders(
                        scanAllFolders = false,
                        showProgress = true,
                        pruneOutOfScope = true
                    )
                    scheduleStage2Enrichment()
                    showSnackbar(buildScanSummary(result.addedCount, result.skippedDuplicates, result.failedCount, result.prunedCount))
                }
            }
        }
    }

    fun rescanSavedFolders() {
        viewModelScope.launch {
            val scanAll = preferencesRepo.isScanAllFoldersEnabled()
            val savedFolders = libraryRepo.getSavedFoldersOnce()
            if (!scanAll && savedFolders.isEmpty()) {
                showSnackbar("Add a music folder first or enable All Folders")
                return@launch
            }
            val result = libraryRepo.scanner.rescanAllSavedFolders(
                scanAllFolders = scanAll,
                showProgress = true
            )
            scheduleStage2Enrichment()
            showSnackbar(buildScanSummary(result.addedCount, result.skippedDuplicates, result.failedCount, result.prunedCount))
        }
    }

    fun scanDeviceMediaStore() {
        viewModelScope.launch {
            if (!userProfileState.value.hasCompletedOnboarding) {
                preferencesRepo.completeOnboarding()
            }
            val savedFolders = libraryRepo.getSavedFoldersOnce()
            val scanAll = if (savedFolders.isEmpty()) {
                preferencesRepo.setScanAllFoldersEnabled(true)
                true
            } else {
                preferencesRepo.isScanAllFoldersEnabled()
            }
            val result = libraryRepo.scanner.scanMediaStoreAudio(scanAllFolders = scanAll)
            scheduleStage2Enrichment()
            showSnackbar(buildScanSummary(result.addedCount, result.skippedDuplicates, result.failedCount, result.prunedCount))
        }
    }

    fun removeTrack(track: Track) {
        viewModelScope.launch {
            playbackController.removeTrackById(track.id)
            libraryRepo.removeTrack(track.id)
            showSnackbar("Removed \"${track.title}\"")
        }
    }

    private fun buildScanSummary(
        added: Int,
        duplicates: Int,
        failed: Int,
        pruned: Int = 0
    ): String = when {
        added > 0 && pruned > 0 -> "Added $added · removed $pruned missing track${if (pruned == 1) "" else "s"}"
        added > 0 -> "Added $added track${if (added == 1) "" else "s"}" +
            if (duplicates > 0) " · $duplicates unchanged" else ""
        pruned > 0 -> "Removed $pruned deleted track${if (pruned == 1) "" else "s"}"
        duplicates > 0 -> "Library up to date ($duplicates already indexed)"
        failed > 0 -> "No readable audio files found"
        else -> "No new audio files found"
    }

    // --- Onboarding ---

    private suspend fun resolveStartupOnboardingGate() {
        val persistedCompleted = withContext(Dispatchers.IO) {
            preferencesRepo.hasCompletedOnboarding.first()
        }
        if (persistedCompleted) {
            _onboardingGateState.value = OnboardingGateState(
                isResolved = true,
                shouldShowOnboarding = false
            )
            return
        }
        val hasExistingLibraryData = withContext(Dispatchers.IO) {
            libraryRepo.getAllTracksOnce().isNotEmpty() ||
                libraryRepo.getSavedFoldersOnce().isNotEmpty()
        }
        if (hasExistingLibraryData) {
            withContext(Dispatchers.IO) {
                preferencesRepo.setOnboardingCompleted(true)
            }
            _onboardingGateState.value = OnboardingGateState(
                isResolved = true,
                shouldShowOnboarding = false
            )
        } else {
            _onboardingGateState.value = OnboardingGateState(
                isResolved = true,
                shouldShowOnboarding = true
            )
        }
    }

    fun setOnboardingCompleted(completed: Boolean) {
        if (completed) {
            _onboardingGateState.value = OnboardingGateState(
                isResolved = true,
                shouldShowOnboarding = false
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            preferencesRepo.setOnboardingCompleted(completed)
        }
    }

    fun completeOnboarding() {
        setOnboardingCompleted(true)
    }

    fun addOnboardingFolder(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepo.scanner.registerSafFolder(treeUri)
        }
    }

    fun removeOnboardingFolder(treeUri: String) {
        viewModelScope.launch(Dispatchers.IO) {
            libraryRepo.removeSavedFolder(treeUri)
        }
    }

    fun completeOnboardingAndStartScan(scanAllFolders: Boolean) {
        _onboardingGateState.value = OnboardingGateState(
            isResolved = true,
            shouldShowOnboarding = false
        )
        viewModelScope.launch(Dispatchers.IO) {
            preferencesRepo.setOnboardingCompleted(true)
            preferencesRepo.setScanAllFoldersEnabled(scanAllFolders)
            val savedFolders = libraryRepo.getSavedFoldersOnce()
            val shouldScan = scanAllFolders || savedFolders.isNotEmpty()
            if (shouldScan) {
                val result = runCatching {
                    if (scanAllFolders) {
                        libraryRepo.scanner.scanMediaStoreAudio(scanAllFolders = true)
                    } else {
                        libraryRepo.scanner.syncSelectedFolders(
                            scanAllFolders = false,
                            showProgress = true,
                            pruneOutOfScope = false
                        )
                    }
                }.getOrNull()
                if (result != null && result.addedCount > 0) {
                    scheduleStage2Enrichment()
                }
            }
        }
    }

    // --- Offline Local Music Intelligence & Smart Playlists ---

    fun refreshDiscoverFeed() {
        activeTuneSessionIdFlow.value = null
        routineRefreshNoncesFlow.value = emptyMap()
        val nextNonce = discoverRefreshNonceFlow.value + 1
        discoverRefreshNonceFlow.value = nextNonce
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { preferencesRepo.setDiscoverRefreshNonce(nextNonce) }
        }
    }

    fun refreshRoutineMix(routineId: String) {
        val current = routineRefreshNoncesFlow.value
        val nextCount = (current[routineId] ?: 0) + 1
        routineRefreshNoncesFlow.value = current + (routineId to nextCount)
    }

    fun refreshDiscoverMixesFromSettings() {
        refreshDiscoverFeed()
        val appContext = getApplication<Application>()
        showSnackbar(appContext.getString(com.example.R.string.settings_refresh_mixes_done))
    }

    fun setDiscoveryBalance(balance: Float) {
        val clamped = balance.coerceIn(0f, 1f)
        updateDiscoverTuneConfig(discoverTuneConfigFlow.value.copy(discoveryBalance = clamped))
    }

    fun setPauseListeningHistoryEnabled(paused: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setPauseListeningHistoryEnabled(paused)
        }
    }

    fun restoreSuppressedTrack(trackId: String) {
        viewModelScope.launch {
            libraryRepo.undoLessLikeThis(trackId)
            val title = libraryRepo.getAllTracksOnce().firstOrNull { it.id == trackId }?.title
            if (!title.isNullOrBlank()) {
                showSnackbar("Restored \"$title\" in recommendations")
            } else {
                showSnackbar("Restored track in recommendations")
            }
        }
    }

    fun resetListeningHistory() {
        viewModelScope.launch {
            libraryRepo.resetListeningHistory()
            preferencesRepo.resetListeningTimeMs()
            refreshDiscoverFeed()
            val appContext = getApplication<Application>()
            showSnackbar(appContext.getString(com.example.R.string.settings_reset_history_done))
        }
    }

    fun updateDiscoverTuneConfig(config: DiscoverTuneConfig) {
        val clamped = config.copy(discoveryBalance = config.discoveryBalance.coerceIn(0f, 1f))
        activeTuneSessionIdFlow.value = null
        discoverTuneConfigFlow.value = clamped
        _smartPlaylistState.value = _smartPlaylistState.value.copy(
            selectedMood = clamped.selectedMood,
            energyFilter = clamped.energyFilter,
            discoveryBalance = clamped.discoveryBalance
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { preferencesRepo.setDiscoveryBalance(clamped.discoveryBalance) }
        }
    }

    fun resetDiscoverTuneConfig() {
        val preservedBalance = discoverTuneConfigFlow.value.discoveryBalance
        updateDiscoverTuneConfig(DiscoverTuneConfig(discoveryBalance = preservedBalance))
    }

    fun generateSmartPlaylist(
        targetMood: String? = discoverTuneConfigFlow.value.selectedMood,
        seedFromCurrent: Boolean = _smartPlaylistState.value.seedFromCurrent,
        energyFilter: String? = discoverTuneConfigFlow.value.energyFilter,
        discoveryBalance: Float = discoverTuneConfigFlow.value.discoveryBalance,
        maxTracks: Int = RecommendationCore.SESSION_SNAPSHOT_MAX_SIZE,
        persistDiscoveryBalance: Boolean = false
    ) {
        val clampedBalance = discoveryBalance.coerceIn(0f, 1f)
        val newConfig = DiscoverTuneConfig(
            selectedMood = targetMood,
            energyFilter = energyFilter,
            discoveryBalance = clampedBalance
        )
        activeTuneSessionIdFlow.value = null
        if (persistDiscoveryBalance) {
            discoverTuneConfigFlow.value = newConfig
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { preferencesRepo.setDiscoveryBalance(clampedBalance) }
            }
        }
        _smartPlaylistState.value = _smartPlaylistState.value.copy(
            selectedMood = targetMood,
            energyFilter = energyFilter,
            discoveryBalance = clampedBalance,
            seedFromCurrent = seedFromCurrent,
            isGenerating = true
        )
        val seedId = if (seedFromCurrent) nowPlayingState.value.currentTrack?.id else null
        val sessionId = "tune_mix:${tuneSessionCounter.incrementAndGet()}:${System.currentTimeMillis()}"

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val nowMs = System.currentTimeMillis()
                val minDurMs = preferencesRepo.getMinTrackDurationSec().coerceAtLeast(0) * 1000L
                val rawTracks = libraryRepo.getAllTracksOnce()
                val playEvents = libraryRepo.getRecentPlayEventsOnce(nowMs)
                val feedback = libraryRepo.trackFeedbackFlow.first()
                val eligibleTracks = (if (minDurMs > 0L) {
                    rawTracks.filter { it.durationMs >= minDurMs }
                } else {
                    rawTracks
                })
                    .filter { it.id.isNotBlank() }
                    .distinctBy { it.id }

                val maskById = HashMap<String, Int>(eligibleTracks.size * 2)
                for (t in eligibleTracks) {
                    maskById[t.id] = TrackFeatureMatrix.encodeCategoryBitmask(t)
                }
                val historyProfile = PlayEventHistoryAnalyzer.buildProfile(
                    events = playEvents,
                    trackCategoryMaskById = maskById,
                    nowMs = nowMs
                )

                val timeOfDay = TimeOfDayCategory.fromHour(LocalMoodAndAffinityEngine.currentLocalHour(nowMs))
                val (_, output) = libraryRepo.recommendationSnapshots.createLockedTunedSession(
                    sessionId = sessionId,
                    contextKey = "tune_mix",
                    eligibleTracks = eligibleTracks,
                    tuneConfig = newConfig,
                    seedTrackId = seedId,
                    nowMs = nowMs,
                    timeOfDay = timeOfDay,
                    historyProfile = historyProfile,
                    feedback = feedback,
                    engine = intelligenceEngine
                )
                activeTuneSessionIdFlow.value = sessionId
                _smartPlaylistState.value = _smartPlaylistState.value.copy(
                    isGenerating = false,
                    output = output,
                    activeSessionId = sessionId
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (BuildConfig.DEBUG) {
                    Log.e("PlayerViewModel", "Failed to generate smart playlist", t)
                } else {
                    Log.e("PlayerViewModel", "Failed to generate smart playlist: ${t.javaClass.simpleName}")
                }
                _smartPlaylistState.value = _smartPlaylistState.value.copy(isGenerating = false)
                showSnackbar("Could not generate Smart Mix right now")
            }
        }
    }

    fun saveSmartPlaylist(name: String, trackIds: List<String>) {
        if (trackIds.isEmpty()) return
        viewModelScope.launch {
            libraryRepo.createPlaylist(name, trackIds)
            showSnackbar("Saved playlist \"$name\" (${trackIds.size} tracks)")
        }
    }

    // --- Themes, Library, Audio & Performance Settings ---

    fun setPalette(palette: ExpressivePalette) {
        viewModelScope.launch { preferencesRepo.setPalette(palette) }
    }

    fun matchCurrentTrackMood() {
        val suggested = nowPlayingState.value.currentTrack?.suggestedPalette ?: return
        setPalette(suggested)
        showSnackbar("Theme synced to ${suggested.displayName}")
    }

    fun setAppearanceMode(mode: AppearanceMode) {
        AppCompatDelegate.setDefaultNightMode(mode.toAppCompatNightMode())
        viewModelScope.launch { preferencesRepo.setAppearanceMode(mode) }
    }

    fun setArtworkShape(shape: ExpressiveArtworkShape) {
        viewModelScope.launch { preferencesRepo.setArtworkShape(shape) }
    }

    fun setWavyScrubberEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setWavyScrubberEnabled(enabled) }
    }

    fun setAmbientAuraEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setAmbientAuraEnabled(enabled) }
    }

    fun setPerformanceModeEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setPerformanceModeEnabled(enabled) }
    }

    fun setArtworkColorsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setArtworkColorsEnabled(enabled) }
    }

    fun setBlurEffectsEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setBlurEffectsEnabled(enabled) }
    }

    fun setMinTrackDurationSec(seconds: Int) {
        viewModelScope.launch { preferencesRepo.setMinTrackDurationSec(seconds) }
    }

    fun setGaplessPlaybackEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setGaplessPlaybackEnabled(enabled) }
    }

    fun setCrossfadeDurationSec(seconds: Int) {
        viewModelScope.launch { preferencesRepo.setCrossfadeDurationSec(seconds) }
    }

    fun setPauseOnHeadphoneDisconnect(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setPauseOnHeadphoneDisconnect(enabled) }
    }

    fun setAudioFocusBehavior(behavior: AudioFocusBehavior) {
        viewModelScope.launch { preferencesRepo.setAudioFocusBehavior(behavior) }
    }

    fun setAcousticEnhanceEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setAcousticEnhanceEnabled(enabled) }
    }

    // --- Sleep Timer ---

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        when (option) {
            SleepTimerOption.OFF -> {
                sleepTimerFlow.value = SleepTimerState(SleepTimerOption.OFF, null)
                showSnackbar("Sleep timer turned off")
            }

            SleepTimerOption.END_OF_TRACK -> {
                sleepTimerFlow.value = SleepTimerState(SleepTimerOption.END_OF_TRACK, null)
                showSnackbar("Playback will pause after this track")
            }

            else -> {
                val totalMs = option.durationMs ?: return
                sleepTimerFlow.value = SleepTimerState(option, totalMs)
                showSnackbar("Sleep timer set for ${option.label}")
                sleepTimerJob = viewModelScope.launch {
                    var remaining = totalMs
                    while (isActive && remaining > 0L) {
                        delay(1_000L)
                        remaining = (remaining - 1_000L).coerceAtLeast(0L)
                        sleepTimerFlow.value = SleepTimerState(option, remaining)
                    }
                    if (isActive) {
                        playbackController.pause()
                        sleepTimerFlow.value = SleepTimerState(SleepTimerOption.OFF, null)
                        showSnackbar("Sleep timer paused playback")
                    }
                }
            }
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun clearUndoSnackbar() {
        _undoSnackbar.value = null
    }

    fun startSongRadio(seedTrack: Track) {
        viewModelScope.launch {
            val (allTracks, playEvents, feedback) = withContext(Dispatchers.IO) {
                Triple(
                    libraryRepo.getAllTracksOnce(),
                    libraryRepo.getRecentPlayEventsOnce(),
                    libraryRepo.trackFeedbackFlow.first()
                )
            }
            val radio = withContext(Dispatchers.Default) {
                intelligenceEngine.buildSongRadio(
                    seedTrack = seedTrack,
                    libraryTracks = allTracks,
                    playEvents = playEvents,
                    feedback = feedback
                )
            }
            val queue = listOf(seedTrack) + radio.tracks
            val radioLabel = getApplication<Application>().getString(R.string.queue_source_song_radio)
            setQueueSourceLabel(radioLabel)
            playbackController.setQueue(
                tracks = queue,
                startIndex = 0,
                startPositionMs = 0L,
                autoPlay = true
            )
            withContext(Dispatchers.IO) {
                libraryRepo.saveQueueTrackIds(queue.map { it.id })
            }
            showSnackbar("Playing radio from \"${seedTrack.title}\"")
        }
    }

    fun markLessLikeThis(track: Track) {
        viewModelScope.launch {
            libraryRepo.markLessLikeThis(track.id)
            _undoSnackbar.value = UndoSnackbarEvent(
                id = System.nanoTime(),
                message = "We'll show less like \"${track.title}\"",
                actionLabel = "Undo",
                onUndo = { undoLessLikeThis(track) }
            )
        }
    }

    fun undoLessLikeThis(track: Track) {
        viewModelScope.launch {
            libraryRepo.undoLessLikeThis(track.id)
            showSnackbar("Restored \"${track.title}\" in recommendations")
        }
    }

    private fun showSnackbar(message: String) {
        _snackbarMessage.value = message
    }

    override fun onCleared() {
        super.onCleared()
        selectedFoldersWatcher.stop()
        backgroundEnrichmentJob?.cancel()
        audioAnalysisJob?.cancel()
        sleepTimerJob?.cancel()
        playlistObserveJob?.cancel()
        lyricsLoadJob?.cancel()
        // Release MediaController only — CadencePlaybackService continues playing in background!
        playbackController.releaseController()
    }

    companion object {
        internal const val MAX_M3U_BYTES: Int = 2 * 1024 * 1024

        internal class M3uFileTooLargeException(maxBytes: Int) :
            IllegalArgumentException("Playlist file exceeds ${maxBytes / (1024 * 1024)} MB limit")

        internal fun readBoundedUtf8(
            input: java.io.InputStream,
            maxBytes: Int = MAX_M3U_BYTES
        ): String {
            val buffer = ByteArray(8 * 1024)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                total += read
                if (total > maxBytes) {
                    throw M3uFileTooLargeException(maxBytes)
                }
                out.write(buffer, 0, read)
            }
            return out.toString(Charsets.UTF_8.name())
        }

        internal fun createForTesting(
            application: Application,
            preferencesRepo: PreferencesRepository,
            libraryRepo: LibraryRepository
        ): PlayerViewModel = PlayerViewModel(
            application = application,
            preferencesRepo = preferencesRepo,
            libraryRepo = libraryRepo,
            connectPlaybackController = false,
            runStartupSync = false
        )
    }
}
