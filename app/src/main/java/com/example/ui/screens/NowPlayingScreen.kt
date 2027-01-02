package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.PlaylistSummary
import com.example.data.RepeatMode
import com.example.data.SleepTimerOption
import com.example.data.StableList
import com.example.data.ThemePreferences
import com.example.data.Track
import com.example.data.formatDuration
import com.example.data.lyrics.LyricsUiState
import com.example.playback.AudioOutputMonitor
import com.example.playback.AudioOutputState
import com.example.playback.PlaybackProgress
import com.example.playback.rememberAudioOutputState
import com.example.ui.components.AddToPlaylistSheetContent
import com.example.ui.components.AudioOutputSheetContent
import com.example.ui.components.AudioPulseBars
import com.example.ui.components.ExpandableAudioQualityBadge
import com.example.ui.components.ExpressiveArtworkFrame
import com.example.ui.components.FAST_THUMBNAIL_DECODE_PX
import com.example.ui.components.LyricsSheetContent
import com.example.ui.components.MorphingPlayPauseButton
import com.example.ui.components.audioOutputIconFor
import com.example.ui.components.PlaylistNameDialog
import com.example.ui.components.QueueSheetContent
import com.example.ui.components.SwipeableHeroArtwork
import com.example.ui.components.TrackActionsSheetContent
import com.example.ui.components.TrackDetailsDialog
import com.example.ui.components.BlurRenderMode
import com.example.ui.components.LocalBlurEffectsEnabled
import com.example.ui.components.LyricsBlurredArtworkBackdrop
import com.example.ui.components.WavyExpressiveSlider
import com.example.ui.components.rememberBlurredSheetContainerColor
import com.example.ui.components.resolveBlurRenderMode
import com.example.ui.components.resolveUnifiedGlassBorderColor
import com.example.ui.components.resolveUnifiedGlassSurfaceColor
import com.example.ui.icons.CadenceIcons
import com.example.ui.player.NowPlayingUiState
import com.example.ui.player.SleepTimerState
import com.example.ui.theme.CadenceRadii
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.ensureReadableContrast
import com.example.ui.theme.opaqueOver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val DefaultLyricsFlow: StateFlow<LyricsUiState> = MutableStateFlow(LyricsUiState.Idle)
private val DefaultStatusProgressFlow: StateFlow<PlaybackProgress> = MutableStateFlow(PlaybackProgress())
private val DefaultStatusSleepTimerFlow: StateFlow<SleepTimerState> = MutableStateFlow(SleepTimerState())

internal const val STATUS_PILL_NEXT_PREVIEW_WINDOW_MS = 15_000L
internal const val STATUS_PILL_SLEEP_COUNTDOWN_WINDOW_MS = 59_999L

internal enum class StatusPillSecondaryKind {
    LOADING,
    SLEEP_TIMER_SECONDS,
    NEXT_TRACK,
    SOURCE
}

@Immutable
internal data class StatusPillSecondaryState(
    val kind: StatusPillSecondaryKind,
    val sourceText: String = "",
    val sleepSecondsRemaining: Int = 0,
    val nextTrackTitle: String = ""
)

internal fun resolveUpcomingTrackTitle(
    queueTracks: List<Track>,
    currentQueueIndex: Int,
    repeatMode: RepeatMode
): String? {
    if (queueTracks.isEmpty() || repeatMode == RepeatMode.ONE) return null
    val nextIndex = currentQueueIndex + 1
    return when {
        nextIndex in queueTracks.indices -> queueTracks[nextIndex].title
        repeatMode == RepeatMode.ALL && queueTracks.size > 1 -> queueTracks[0].title
        else -> null
    }
}

internal fun resolveStatusPillSecondaryState(
    hasTrack: Boolean,
    isPreparing: Boolean,
    sleepRemainingMs: Long?,
    positionMs: Long,
    durationMs: Long,
    nextTrackTitle: String?,
    queueSourceLabel: String,
    fallbackSourceLabel: String
): StatusPillSecondaryState {
    if (!hasTrack) {
        return StatusPillSecondaryState(
            kind = StatusPillSecondaryKind.SOURCE,
            sourceText = fallbackSourceLabel.trim()
        )
    }
    if (isPreparing) {
        return StatusPillSecondaryState(kind = StatusPillSecondaryKind.LOADING)
    }
    if (sleepRemainingMs != null && sleepRemainingMs in 1L..STATUS_PILL_SLEEP_COUNTDOWN_WINDOW_MS) {
        val seconds = ((sleepRemainingMs + 999L) / 1000L).toInt().coerceIn(1, 59)
        return StatusPillSecondaryState(
            kind = StatusPillSecondaryKind.SLEEP_TIMER_SECONDS,
            sleepSecondsRemaining = seconds
        )
    }
    val safeNextTitle = nextTrackTitle?.trim().orEmpty()
    if (safeNextTitle.isNotEmpty() && durationMs > 0L) {
        val remainingMs = durationMs - positionMs.coerceAtLeast(0L)
        if (remainingMs in 1L..STATUS_PILL_NEXT_PREVIEW_WINDOW_MS) {
            return StatusPillSecondaryState(
                kind = StatusPillSecondaryKind.NEXT_TRACK,
                nextTrackTitle = safeNextTitle
            )
        }
    }
    val resolvedSource = queueSourceLabel.trim()
        .ifEmpty { fallbackSourceLabel.trim() }
    return StatusPillSecondaryState(
        kind = StatusPillSecondaryKind.SOURCE,
        sourceText = resolvedSource
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    uiState: NowPlayingUiState,
    themePrefs: ThemePreferences,
    progressFlow: StateFlow<PlaybackProgress>,
    sleepTimerFlow: StateFlow<SleepTimerState>,
    playlists: StableList<PlaylistSummary>,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Float) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCycleSpeed: () -> Unit = {},
    onSelectPlaybackSpeed: (Float) -> Unit = {},
    onMatchMood: () -> Unit,
    onCollapse: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onAddFolder: () -> Unit = {},
    onScanDevice: () -> Unit = {},
    onSelectQueueIndex: (Int) -> Unit = {},
    onMoveQueueItem: (Int, Int) -> Unit = { _, _ -> },
    onRemoveQueueItem: (Int) -> Unit = {},
    onClearQueue: () -> Unit = {},
    onSaveQueueAsPlaylist: (String) -> Unit = {},
    onAddCurrentToPlaylist: (Long) -> Unit = {},
    onCreatePlaylistWithCurrent: (String) -> Unit = {},
    onPlayNextCurrent: () -> Unit = {},
    onAddCurrentToQueue: () -> Unit = {},
    onStartRadio: ((Track) -> Unit)? = null,
    onLessLikeThis: ((Track) -> Unit)? = null,
    onSelectSleepTimer: (SleepTimerOption) -> Unit = {},
    audioOutputStateOverride: AudioOutputState? = null,
    lyricsStateFlow: StateFlow<LyricsUiState> = DefaultLyricsFlow,
    onRequestLyrics: (Track) -> Unit = {},
    onSeekToMs: (Long) -> Unit = {},
    onLyricsVisibilityChanged: (Boolean) -> Unit = {},
    onQueryLivePositionMs: (() -> Long)? = null,
    dismissDragModifier: Modifier = Modifier,
    sharedArtworkModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val audioOutputState = audioOutputStateOverride ?: rememberAudioOutputState()

    var showQueueSheet by remember { mutableStateOf(false) }
    var showTimerSheet by remember { mutableStateOf(false) }
    var showAudioOutputSheet by remember { mutableStateOf(false) }
    var showLyricsSheet by remember { mutableStateOf(false) }
    var showSaveQueueDialog by remember { mutableStateOf(false) }
    var showTrackActions by remember { mutableStateOf(false) }
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var showTrackDetails by remember { mutableStateOf(false) }

    val openQueue = remember { { showQueueSheet = true } }
    val openTimer = remember { { showTimerSheet = true } }
    val openAudioOutput = remember(context) {
        {
            if (!AudioOutputMonitor.openSystemOutputSwitcher(context)) {
                showAudioOutputSheet = true
            }
        }
    }
    val openTrackMenu = remember { { showTrackActions = true } }

    val currentTrack = uiState.currentTrack
    val openLyrics = remember(currentTrack, onRequestLyrics) {
        {
            if (currentTrack != null) {
                onRequestLyrics(currentTrack)
                showLyricsSheet = true
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWide = maxWidth >= 840.dp
        val isUltraShortPortrait = maxHeight < 560.dp || LocalDensity.current.fontScale >= 1.3f
        val heroDecodeSizePx = if (themePrefs.performanceModeEnabled) 512 else 768

        if (currentTrack == null && !uiState.isInitialLibraryLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("initial_loading_placeholder")
            )
        } else if (currentTrack == null) {
            EmptyNowPlayingContent(
                artworkShape = themePrefs.artworkShape,
                onCollapse = onCollapse,
                onOpenSettings = onOpenSettings,
                onAddFolder = onAddFolder,
                onScanDevice = onScanDevice,
                dismissDragModifier = dismissDragModifier
            )
        } else if (isWide) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
            ) {
                NowPlayingDragHandle(modifier = dismissDragModifier)

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 32.dp, end = 32.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .then(dismissDragModifier),
                        contentAlignment = Alignment.Center
                    ) {
                        SwipeableHeroArtwork(
                            track = currentTrack,
                            artworkShape = themePrefs.artworkShape,
                            isPlaying = uiState.isPlaying,
                            decodeSizePx = heroDecodeSizePx,
                            onNext = onNext,
                            onPrevious = onPrevious,
                            sharedElementModifier = sharedArtworkModifier,
                            modifier = Modifier
                                .widthIn(max = 336.dp)
                                .fillMaxWidth(0.88f)
                                .aspectRatio(1f)
                        )
                    }

                    Column(
                        modifier = Modifier
                            .weight(1.1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val nextTrackTitle = remember(uiState.queueTracks, uiState.currentQueueIndex, uiState.repeatMode) {
                            resolveUpcomingTrackTitle(
                                queueTracks = uiState.queueTracks,
                                currentQueueIndex = uiState.currentQueueIndex,
                                repeatMode = uiState.repeatMode
                            )
                        }
                        val fallbackSourceLabel = uiState.queueSourceLabel
                            .ifBlank { currentTrack.album }
                            .ifBlank { stringResource(R.string.queue_source_default) }
                        NowPlayingTopBar(
                            hasTrack = true,
                            isPlaying = uiState.isPlaying,
                            isPreparing = uiState.isPreparing,
                            audioOutputState = audioOutputState,
                            onCollapse = onCollapse,
                            onOpenAudioOutput = openAudioOutput,
                            onOpenQueue = openQueue,
                            progressFlow = progressFlow,
                            sleepTimerFlow = sleepTimerFlow,
                            fallbackDurationMs = currentTrack.durationMs,
                            nextTrackTitle = nextTrackTitle,
                            queueSourceLabel = uiState.queueSourceLabel,
                            fallbackSourceLabel = fallbackSourceLabel,
                            modifier = dismissDragModifier
                        )
                        TrackIdentityBlock(
                            track = currentTrack,
                            onToggleFavorite = onToggleFavorite,
                            onOpenTrackMenu = openTrackMenu
                        )
                        ScrubberSection(
                            progressFlow = progressFlow,
                            fallbackDurationMs = currentTrack.durationMs,
                            isPlaying = uiState.isPlaying,
                            wavyEnabled = themePrefs.effectiveWavyScrubber,
                            onSeek = onSeek
                        )
                        ExpressiveTransportCluster(
                            uiState = uiState,
                            onTogglePlayPause = onTogglePlayPause,
                            onNext = onNext,
                            onPrevious = onPrevious,
                            onToggleShuffle = onToggleShuffle,
                            onCycleRepeat = onCycleRepeat
                        )
                        UtilityPillStrip(
                            suggestedPalette = currentTrack.suggestedPalette,
                            activePalette = themePrefs.palette,
                            sleepTimerFlow = sleepTimerFlow,
                            onOpenLyrics = openLyrics,
                            onOpenTimer = openTimer,
                            onMatchMood = onMatchMood
                        )
                    }
                }
            }
        } else if (isUltraShortPortrait) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("now_playing_portrait_container")
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    NowPlayingDragHandle(modifier = dismissDragModifier)
                    val nextTrackTitle = remember(uiState.queueTracks, uiState.currentQueueIndex, uiState.repeatMode) {
                        resolveUpcomingTrackTitle(
                            queueTracks = uiState.queueTracks,
                            currentQueueIndex = uiState.currentQueueIndex,
                            repeatMode = uiState.repeatMode
                        )
                    }
                    val fallbackSourceLabel = uiState.queueSourceLabel
                        .ifBlank { currentTrack.album }
                        .ifBlank { stringResource(R.string.queue_source_default) }
                    NowPlayingTopBar(
                        hasTrack = true,
                        isPlaying = uiState.isPlaying,
                        isPreparing = uiState.isPreparing,
                        audioOutputState = audioOutputState,
                        onCollapse = onCollapse,
                        onOpenAudioOutput = openAudioOutput,
                        onOpenQueue = openQueue,
                        progressFlow = progressFlow,
                        sleepTimerFlow = sleepTimerFlow,
                        fallbackDurationMs = currentTrack.durationMs,
                        nextTrackTitle = nextTrackTitle,
                        queueSourceLabel = uiState.queueSourceLabel,
                        fallbackSourceLabel = fallbackSourceLabel,
                        modifier = dismissDragModifier
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(dismissDragModifier),
                    contentAlignment = Alignment.Center
                ) {
                    SwipeableHeroArtwork(
                        track = currentTrack,
                        artworkShape = themePrefs.artworkShape,
                        isPlaying = uiState.isPlaying,
                        decodeSizePx = heroDecodeSizePx,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        sharedElementModifier = sharedArtworkModifier,
                        modifier = Modifier
                            .size(184.dp)
                            .aspectRatio(1f)
                    )
                }

                TrackIdentityBlock(
                    track = currentTrack,
                    onToggleFavorite = onToggleFavorite,
                    onOpenTrackMenu = openTrackMenu
                )

                ScrubberSection(
                    progressFlow = progressFlow,
                    fallbackDurationMs = currentTrack.durationMs,
                    isPlaying = uiState.isPlaying,
                    wavyEnabled = themePrefs.effectiveWavyScrubber,
                    onSeek = onSeek
                )

                ExpressiveTransportCluster(
                    uiState = uiState,
                    onTogglePlayPause = onTogglePlayPause,
                    onNext = onNext,
                    onPrevious = onPrevious,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat
                )

                UtilityPillStrip(
                    suggestedPalette = currentTrack.suggestedPalette,
                    activePalette = themePrefs.palette,
                    sleepTimerFlow = sleepTimerFlow,
                    onOpenLyrics = openLyrics,
                    onOpenTimer = openTimer,
                    onMatchMood = onMatchMood
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("now_playing_portrait_container")
                    .navigationBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Swipe-down gesture attached strictly to Drag Handle, Top Header & Artwork Area (never the seek bar)
                NowPlayingDragHandle(modifier = dismissDragModifier)

                val nextTrackTitle = remember(uiState.queueTracks, uiState.currentQueueIndex, uiState.repeatMode) {
                    resolveUpcomingTrackTitle(
                        queueTracks = uiState.queueTracks,
                        currentQueueIndex = uiState.currentQueueIndex,
                        repeatMode = uiState.repeatMode
                    )
                }
                val fallbackSourceLabel = uiState.queueSourceLabel
                    .ifBlank { currentTrack.album }
                    .ifBlank { stringResource(R.string.queue_source_default) }
                NowPlayingTopBar(
                    hasTrack = true,
                    isPlaying = uiState.isPlaying,
                    isPreparing = uiState.isPreparing,
                    audioOutputState = audioOutputState,
                    onCollapse = onCollapse,
                    onOpenAudioOutput = openAudioOutput,
                    onOpenQueue = openQueue,
                    progressFlow = progressFlow,
                    sleepTimerFlow = sleepTimerFlow,
                    fallbackDurationMs = currentTrack.durationMs,
                    nextTrackTitle = nextTrackTitle,
                    queueSourceLabel = uiState.queueSourceLabel,
                    fallbackSourceLabel = fallbackSourceLabel,
                    modifier = dismissDragModifier
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .then(dismissDragModifier),
                    contentAlignment = Alignment.Center
                ) {
                    val artworkSize = minOf(maxWidth, maxHeight, 316.dp).coerceAtLeast(0.dp)
                    SwipeableHeroArtwork(
                        track = currentTrack,
                        artworkShape = themePrefs.artworkShape,
                        isPlaying = uiState.isPlaying,
                        decodeSizePx = heroDecodeSizePx,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        sharedElementModifier = sharedArtworkModifier,
                        modifier = Modifier
                            .size(artworkSize)
                            .aspectRatio(1f)
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TrackIdentityBlock(
                        track = currentTrack,
                        onToggleFavorite = onToggleFavorite,
                        onOpenTrackMenu = openTrackMenu
                    )

                    ScrubberSection(
                        progressFlow = progressFlow,
                        fallbackDurationMs = currentTrack.durationMs,
                        isPlaying = uiState.isPlaying,
                        wavyEnabled = themePrefs.effectiveWavyScrubber,
                        onSeek = onSeek
                    )

                    ExpressiveTransportCluster(
                        uiState = uiState,
                        onTogglePlayPause = onTogglePlayPause,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        onToggleShuffle = onToggleShuffle,
                        onCycleRepeat = onCycleRepeat
                    )

                    Spacer(Modifier.height(2.dp))

                    UtilityPillStrip(
                        suggestedPalette = currentTrack.suggestedPalette,
                        activePalette = themePrefs.palette,
                        sleepTimerFlow = sleepTimerFlow,
                        onOpenLyrics = openLyrics,
                        onOpenTimer = openTimer,
                        onMatchMood = onMatchMood
                    )
                }
            }
        }
    }

    if (showQueueSheet && currentTrack != null) {
        ModalBottomSheet(
            onDismissRequest = { showQueueSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = rememberBlurredSheetContainerColor(),
            shape = CadenceShapes.sheetTop
        ) {
            QueueSheetContent(
                queueTracks = uiState.queueTracks,
                currentQueueIndex = uiState.currentQueueIndex,
                isPlaying = uiState.isPlaying,
                artworkShape = themePrefs.artworkShape,
                onSelectQueueIndex = { idx ->
                    onSelectQueueIndex(idx)
                    showQueueSheet = false
                },
                onMoveItem = onMoveQueueItem,
                onRemoveItem = onRemoveQueueItem,
                onClearQueue = onClearQueue,
                onSaveAsPlaylist = {
                    showQueueSheet = false
                    showSaveQueueDialog = true
                }
            )
        }
    }

    if (showAudioOutputSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioOutputSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = rememberBlurredSheetContainerColor(),
            shape = CadenceShapes.sheetTop
        ) {
            AudioOutputSheetContent(
                outputState = audioOutputState,
                onOpenSoundSettings = { openBluetooth ->
                    showAudioOutputSheet = false
                    AudioOutputMonitor.openSystemAudioSettings(
                        context = context,
                        openBluetooth = openBluetooth
                    )
                }
            )
        }
    }

    if (showLyricsSheet && currentTrack != null) {
        val lyricsState by lyricsStateFlow.collectAsStateWithLifecycle()
        val lyricsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val isLyricsSheetExpanded by remember(lyricsSheetState) {
            derivedStateOf { lyricsSheetState.currentValue == SheetValue.Expanded }
        }
        val blurEnabled = LocalBlurEffectsEnabled.current
        val performanceMode = LocalPerformanceMode.current
        val blurMode = resolveBlurRenderMode(blurEnabled = blurEnabled, performanceMode = performanceMode)
        val sheetBaseColor = MaterialTheme.colorScheme.surfaceContainerLow

        ModalBottomSheet(
            onDismissRequest = { showLyricsSheet = false },
            sheetState = lyricsSheetState,
            modifier = Modifier.statusBarsPadding(),
            containerColor = sheetBaseColor,
            tonalElevation = 0.dp,
            shape = CadenceShapes.sheetTop,
            dragHandle = null,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(sheetBaseColor)
            ) {
                LyricsBlurredArtworkBackdrop(
                    artworkUri = currentTrack.artworkPath,
                    blurEnabled = blurEnabled,
                    modifier = Modifier.matchParentSize()
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                        alpha = if (blurMode == BlurRenderMode.NONE) 0.40f else 0.54f
                                    )
                                )
                                .testTag("lyrics_sheet_drag_handle")
                        )
                    }
                    LyricsSheetContent(
                        track = currentTrack,
                        lyricsState = lyricsState,
                        progressFlow = progressFlow,
                        onSeekToMs = onSeekToMs,
                        isPlaying = uiState.isPlaying,
                        playbackSpeed = uiState.playbackSpeed,
                        isSheetExpanded = isLyricsSheetExpanded,
                        onVisibilityChanged = onLyricsVisibilityChanged,
                        onQueryLivePositionMs = onQueryLivePositionMs
                    )
                }
            }
        }
    }

    if (showTimerSheet) {
        val timerState by sleepTimerFlow.collectAsStateWithLifecycle()
        ModalBottomSheet(
            onDismissRequest = { showTimerSheet = false },
            containerColor = rememberBlurredSheetContainerColor(),
            shape = CadenceShapes.sheetTop
        ) {
            SleepTimerSheetContent(
                selected = timerState.option,
                onSelect = { option ->
                    onSelectSleepTimer(option)
                    showTimerSheet = false
                }
            )
        }
    }

    if (showTrackActions && currentTrack != null) {
        ModalBottomSheet(
            onDismissRequest = { showTrackActions = false },
            containerColor = rememberBlurredSheetContainerColor(),
            shape = CadenceShapes.sheetTop
        ) {
            TrackActionsSheetContent(
                track = currentTrack,
                artworkShape = themePrefs.artworkShape,
                onPlayNext = {
                    showTrackActions = false
                    onPlayNextCurrent()
                },
                onAddToQueue = {
                    showTrackActions = false
                    onAddCurrentToQueue()
                },
                onAddToPlaylist = {
                    showTrackActions = false
                    showPlaylistPicker = true
                },
                onShowDetails = {
                    showTrackActions = false
                    showTrackDetails = true
                },
                onStartRadio = onStartRadio?.let { callback ->
                    {
                        showTrackActions = false
                        callback(currentTrack)
                    }
                },
                onLessLikeThis = onLessLikeThis?.let { callback ->
                    {
                        showTrackActions = false
                        callback(currentTrack)
                    }
                },
                playbackSpeed = uiState.playbackSpeed,
                onSelectPlaybackSpeed = onSelectPlaybackSpeed
            )
        }
    }

    if (showPlaylistPicker && currentTrack != null) {
        ModalBottomSheet(
            onDismissRequest = { showPlaylistPicker = false },
            containerColor = rememberBlurredSheetContainerColor(),
            shape = CadenceShapes.sheetTop
        ) {
            AddToPlaylistSheetContent(
                playlists = playlists,
                onSelectPlaylist = { plId ->
                    onAddCurrentToPlaylist(plId)
                    showPlaylistPicker = false
                },
                onCreateNewPlaylist = {
                    showPlaylistPicker = false
                    showNewPlaylistDialog = true
                }
            )
        }
    }

    if (showSaveQueueDialog) {
        PlaylistNameDialog(
            title = stringResource(R.string.action_save_queue_playlist),
            confirmLabel = stringResource(R.string.action_save),
            onDismiss = { showSaveQueueDialog = false },
            onConfirm = { name ->
                onSaveQueueAsPlaylist(name)
                showSaveQueueDialog = false
            }
        )
    }

    if (showNewPlaylistDialog) {
        PlaylistNameDialog(
            title = stringResource(R.string.action_create_playlist),
            confirmLabel = stringResource(R.string.action_create),
            onDismiss = { showNewPlaylistDialog = false },
            onConfirm = { name ->
                onCreatePlaylistWithCurrent(name)
                showNewPlaylistDialog = false
            }
        )
    }

    if (showTrackDetails && currentTrack != null) {
        TrackDetailsDialog(
            track = currentTrack,
            onDismiss = { showTrackDetails = false }
        )
    }
}

@Composable
private fun EmptyNowPlayingContent(
    artworkShape: com.example.ui.theme.ExpressiveArtworkShape,
    onCollapse: () -> Unit,
    onOpenSettings: () -> Unit,
    onAddFolder: () -> Unit,
    onScanDevice: () -> Unit,
    dismissDragModifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isUltraShort = maxHeight < 560.dp || LocalDensity.current.fontScale >= 1.3f
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(if (isUltraShort) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (isUltraShort) Arrangement.spacedBy(16.dp) else Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                NowPlayingDragHandle(modifier = dismissDragModifier)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(dismissDragModifier),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GlassHeaderCircleButton(
                        icon = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.action_collapse_player),
                        onClick = onCollapse,
                        testTag = "collapse_now_playing_button"
                    )

                    GlassHeaderCircleButton(
                        icon = Icons.Rounded.Settings,
                        contentDescription = stringResource(R.string.action_settings),
                        onClick = onOpenSettings,
                        testTag = "settings_button"
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ExpressiveArtworkFrame(
                    track = null,
                    artworkShape = artworkShape,
                    isPlaying = false,
                    animateScale = false,
                    decodeSizePx = FAST_THUMBNAIL_DECODE_PX,
                    modifier = Modifier
                        .size(if (isUltraShort) 152.dp else 196.dp)
                        .testTag("empty_now_playing_art")
                )

                Spacer(Modifier.height(20.dp))

                Text(
                    text = stringResource(R.string.now_playing_empty_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.now_playing_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 340.dp)
                )
            }

            Column(
                modifier = Modifier.widthIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onAddFolder,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("empty_scan_folder_button")
                ) {
                    Icon(CadenceIcons.CreateNewFolder, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_scan_local_folders),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                FilledTonalButton(
                    onClick = onScanDevice,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("empty_scan_device_button")
                ) {
                    Icon(CadenceIcons.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_scan_device),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/**
 * Centered 36dp × 4dp top drag handle wired to the sheet swipe-down dismissal gesture.
 */
@Composable
private fun NowPlayingDragHandle(
    modifier: Modifier = Modifier
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("now_playing_drag_handle")
            .then(modifier)
            .padding(top = 10.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f))
                .testTag("now_playing_drag_handle_pill")
        )
    }
}

/**
 * Theme-aware 4-element glassmorphic Now Playing top header (48dp touch targets, 42dp visuals):
 * - Left group (8dp gap):
 *   1. Standalone circular minimize chevron button
 *   2. Clickable two-line status pill (waveform + playback state / source or priority message)
 * - Right group (8dp gap):
 *   3. Circular Audio Output / Bluetooth switcher
 *   4. Circular Queue button
 */
@Composable
internal fun NowPlayingTopBar(
    hasTrack: Boolean,
    isPlaying: Boolean,
    isPreparing: Boolean,
    audioOutputState: AudioOutputState,
    onCollapse: () -> Unit,
    onOpenAudioOutput: () -> Unit,
    onOpenQueue: () -> Unit,
    progressFlow: StateFlow<PlaybackProgress> = DefaultStatusProgressFlow,
    sleepTimerFlow: StateFlow<SleepTimerState> = DefaultStatusSleepTimerFlow,
    fallbackDurationMs: Long = 0L,
    nextTrackTitle: String? = null,
    queueSourceLabel: String = "",
    fallbackSourceLabel: String = "",
    modifier: Modifier = Modifier
) {
    val statusText = when {
        !hasTrack -> stringResource(R.string.status_idle)
        isPreparing -> stringResource(R.string.status_loading)
        isPlaying -> stringResource(R.string.now_playing_label)
        else -> stringResource(R.string.status_paused)
    }
    val resolvedFallbackSource = fallbackSourceLabel.ifBlank { stringResource(R.string.queue_source_default) }
    val blurMode = resolveBlurRenderMode(
        blurEnabled = LocalBlurEffectsEnabled.current,
        performanceMode = LocalPerformanceMode.current
    )
    val colorScheme = MaterialTheme.colorScheme
    val glassSurfaceColor = resolveUnifiedGlassSurfaceColor(
        surfaceContainerHigh = colorScheme.surfaceContainerHigh,
        primary = colorScheme.primary,
        background = colorScheme.background,
        mode = blurMode
    )
    val glassBorder = BorderStroke(1.dp, resolveUnifiedGlassBorderColor(colorScheme))
    val headerContentTint = colorScheme.onSurface.copy(alpha = 0.92f)
    val secondaryContentTint = colorScheme.onSurfaceVariant
    val effectiveGlassBackground = remember(glassSurfaceColor, colorScheme.background) {
        glassSurfaceColor.opaqueOver(colorScheme.background, glassSurfaceColor.alpha)
    }
    val waveformTint = remember(colorScheme.primary, effectiveGlassBackground) {
        ensureReadableContrast(
            preferred = colorScheme.primary,
            background = effectiveGlassBackground,
            minRatio = 3.0f
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .testTag("now_playing_top_header"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Group: 42dp Minimize Circle (48dp touch) + 8dp gap + clickable two-line Status Pill (48dp touch)
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassHeaderCircleButton(
                icon = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.action_collapse_player),
                onClick = onCollapse,
                testTag = "collapse_now_playing_button"
            )

            NowPlayingStatusPill(
                hasTrack = hasTrack,
                isPlaying = isPlaying,
                isPreparing = isPreparing,
                statusText = statusText,
                progressFlow = progressFlow,
                sleepTimerFlow = sleepTimerFlow,
                fallbackDurationMs = fallbackDurationMs,
                nextTrackTitle = nextTrackTitle,
                queueSourceLabel = queueSourceLabel,
                fallbackSourceLabel = resolvedFallbackSource,
                glassSurfaceColor = glassSurfaceColor,
                glassBorder = glassBorder,
                primaryTextColor = headerContentTint,
                secondaryTextColor = secondaryContentTint,
                waveformTint = waveformTint
            )
        }

        // Right Group: Audio Output Circle + 8dp gap + Queue Circle
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassHeaderCircleButton(
                icon = audioOutputIconFor(audioOutputState.activeRoute),
                contentDescription = "${stringResource(R.string.action_audio_output)}: ${audioOutputState.activeDeviceName}",
                onClick = onOpenAudioOutput,
                testTag = "audio_output_button"
            )

            if (hasTrack) {
                GlassHeaderCircleButton(
                    icon = CadenceIcons.QueueMusic,
                    contentDescription = stringResource(R.string.action_queue),
                    onClick = onOpenQueue,
                    testTag = "queue_button"
                )
            }
        }
    }
}

@Composable
private fun NowPlayingStatusPill(
    hasTrack: Boolean,
    isPlaying: Boolean,
    isPreparing: Boolean,
    statusText: String,
    progressFlow: StateFlow<PlaybackProgress>,
    sleepTimerFlow: StateFlow<SleepTimerState>,
    fallbackDurationMs: Long,
    nextTrackTitle: String?,
    queueSourceLabel: String,
    fallbackSourceLabel: String,
    glassSurfaceColor: Color,
    glassBorder: BorderStroke,
    primaryTextColor: Color,
    secondaryTextColor: Color,
    waveformTint: Color,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val glowAccent = waveformTint
    val showPlayingGlow = hasTrack && isPlaying && !isPreparing && !performanceMode
    val glowPulse = if (showPlayingGlow) {
        val transition = rememberInfiniteTransition(label = "status_pill_glow")
        transition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
                repeatMode = AnimRepeatMode.Reverse
            ),
            label = "status_pill_glow_pulse"
        ).value
    } else {
        0f
    }
    val effectiveBorder = if (showPlayingGlow) {
        BorderStroke(1.dp, glowAccent.copy(alpha = 0.30f + 0.18f * glowPulse))
    } else {
        glassBorder
    }
    val glowModifier = if (showPlayingGlow) {
        val peakAlpha = (if (isDark) 0.36f else 0.26f) * glowPulse
        Modifier.drawBehind {
            val spreadX = 14.dp.toPx()
            val spreadY = 10.dp.toPx()
            val radiusX = (size.width / 2f) + spreadX
            val radiusY = (size.height / 2f) + spreadY
            if (radiusX > 0f && radiusY > 0f) {
                withTransform({
                    scale(scaleX = radiusX / radiusY, scaleY = 1f, pivot = center)
                }) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to glowAccent.copy(alpha = peakAlpha),
                            0.48f to glowAccent.copy(alpha = peakAlpha * 0.48f),
                            0.82f to glowAccent.copy(alpha = peakAlpha * 0.14f),
                            1.0f to Color.Transparent,
                            center = center,
                            radius = radiusY
                        ),
                        radius = radiusY,
                        center = center
                    )
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("now_playing_status_pill"),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .testTag("now_playing_status_pill_visual")
                .heightIn(min = 42.dp)
                .then(glowModifier)
                .background(glassSurfaceColor, CircleShape)
                .border(effectiveBorder, CircleShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AudioPulseBars(
                isPlaying = isPlaying,
                tint = waveformTint,
                barHeight = 14.dp,
                barCount = 3,
                modifier = Modifier.testTag("now_playing_status_waveform")
            )
            Column(
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.6.sp
                    ),
                    color = primaryTextColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("now_playing_status_line1")
                )
                StatusPillSecondaryLine(
                    hasTrack = hasTrack,
                    isPreparing = isPreparing,
                    progressFlow = progressFlow,
                    sleepTimerFlow = sleepTimerFlow,
                    fallbackDurationMs = fallbackDurationMs,
                    nextTrackTitle = nextTrackTitle,
                    queueSourceLabel = queueSourceLabel,
                    fallbackSourceLabel = fallbackSourceLabel,
                    textColor = secondaryTextColor
                )
            }
        }
    }
}

/**
 * Isolated observer for [progressFlow] and [sleepTimerFlow] so 200ms progress updates
 * and 1s sleep ticks never recompose the waveform, state line, top bar, or screen.
 */
@Composable
private fun StatusPillSecondaryLine(
    hasTrack: Boolean,
    isPreparing: Boolean,
    progressFlow: StateFlow<PlaybackProgress>,
    sleepTimerFlow: StateFlow<SleepTimerState>,
    fallbackDurationMs: Long,
    nextTrackTitle: String?,
    queueSourceLabel: String,
    fallbackSourceLabel: String,
    textColor: Color
) {
    val progressState = progressFlow.collectAsStateWithLifecycle()
    val sleepTimerState = sleepTimerFlow.collectAsStateWithLifecycle()
    val secondaryState by remember(
        hasTrack,
        isPreparing,
        fallbackDurationMs,
        nextTrackTitle,
        queueSourceLabel,
        fallbackSourceLabel
    ) {
        derivedStateOf {
            val progress = progressState.value
            val durationMs = progress.durationMs.takeIf { it > 0L } ?: fallbackDurationMs
            resolveStatusPillSecondaryState(
                hasTrack = hasTrack,
                isPreparing = isPreparing,
                sleepRemainingMs = sleepTimerState.value.remainingMs,
                positionMs = progress.positionMs,
                durationMs = durationMs,
                nextTrackTitle = nextTrackTitle,
                queueSourceLabel = queueSourceLabel,
                fallbackSourceLabel = fallbackSourceLabel
            )
        }
    }

    val text = when (secondaryState.kind) {
        StatusPillSecondaryKind.LOADING -> stringResource(R.string.status_loading_source)
        StatusPillSecondaryKind.SLEEP_TIMER_SECONDS -> stringResource(
            R.string.status_sleep_timer_seconds,
            secondaryState.sleepSecondsRemaining
        )
        StatusPillSecondaryKind.NEXT_TRACK -> stringResource(
            R.string.status_next_track,
            secondaryState.nextTrackTitle
        )
        StatusPillSecondaryKind.SOURCE -> secondaryState.sourceText
    }
    val useTabular = secondaryState.kind == StatusPillSecondaryKind.SLEEP_TIMER_SECONDS

    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 11.sp,
            lineHeight = 13.sp,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = if (useTabular) "tnum" else null
        ),
        color = textColor,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("now_playing_status_line2")
    )
}

@Composable
private fun GlassHeaderCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val blurMode = resolveBlurRenderMode(
        blurEnabled = LocalBlurEffectsEnabled.current,
        performanceMode = LocalPerformanceMode.current
    )
    val colorScheme = MaterialTheme.colorScheme
    val glassFill = resolveUnifiedGlassSurfaceColor(
        surfaceContainerHigh = colorScheme.surfaceContainerHigh,
        primary = colorScheme.primary,
        background = colorScheme.background,
        mode = blurMode
    )
    val glassBorderColor = resolveUnifiedGlassBorderColor(colorScheme)
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics { this.contentDescription = contentDescription }
            .clickable(
                role = Role.Button,
                onClick = onClick
            )
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .background(glassFill, CircleShape)
                .border(
                    BorderStroke(1.dp, glassBorderColor),
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun TrackIdentityBlock(
    track: Track,
    onToggleFavorite: () -> Unit,
    onOpenTrackMenu: () -> Unit
) {
    val performanceMode = LocalPerformanceMode.current
    val audioSpec = remember(
        track.id,
        track.codec,
        track.mimeType,
        track.localUriString,
        track.bitDepth,
        track.sampleRateHz,
        track.bitrateKbps
    ) {
        track.resolveAudioQualitySpec()
    }
    var audioSpecsExpanded by remember(track.id) { mutableStateOf(false) }

    val favScale = if (performanceMode) {
        1f
    } else {
        animateFloatAsState(
            targetValue = if (track.isFavorite) 1.15f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "favorite_scale"
        ).value
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (performanceMode) {
                TrackTitleColumn(track = track, modifier = Modifier.weight(1f))
            } else {
                AnimatedContent(
                    targetState = track.id,
                    transitionSpec = {
                        (slideInVertically { it / 4 } + fadeIn()) togetherWith
                            (slideOutVertically { -it / 4 } + fadeOut())
                    },
                    modifier = Modifier.weight(1f),
                    label = "track_title_transition"
                ) { _ ->
                    TrackTitleColumn(track = track)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val favStateDesc = stringResource(
                    if (track.isFavorite) R.string.state_liked else R.string.state_not_liked
                )
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .size(48.dp)
                        .semantics { stateDescription = favStateDesc }
                        .testTag("favorite_button")
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = stringResource(R.string.action_favorite),
                        tint = if (track.isFavorite) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier
                            .size(26.dp)
                            .let { if (favScale != 1f) it.scale(favScale) else it }
                    )
                }
                IconButton(
                    onClick = onOpenTrackMenu,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("now_playing_more_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.action_more_options),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        if (audioSpec != null) {
            Spacer(Modifier.height(10.dp))
            ExpandableAudioQualityBadge(
                spec = audioSpec,
                expanded = audioSpecsExpanded,
                onToggleExpanded = { audioSpecsExpanded = !audioSpecsExpanded },
                backgroundBehind = MaterialTheme.colorScheme.background
            )
        }
    }
}

@Composable
private fun TrackTitleColumn(track: Track, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = track.title,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("now_playing_title")
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = track.artist,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontWeight = FontWeight.Medium
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("now_playing_artist")
        )
    }
}

@Composable
private fun ScrubberSection(
    progressFlow: StateFlow<PlaybackProgress>,
    fallbackDurationMs: Long,
    isPlaying: Boolean,
    wavyEnabled: Boolean,
    onSeek: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ScrubberCanvasHost(
            progressFlow = progressFlow,
            fallbackDurationMs = fallbackDurationMs,
            isPlaying = isPlaying,
            wavyEnabled = wavyEnabled,
            onSeek = onSeek
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            ElapsedTimeText(
                progressFlow = progressFlow,
                fallbackDurationMs = fallbackDurationMs
            )
            DurationTimeText(
                progressFlow = progressFlow,
                fallbackDurationMs = fallbackDurationMs
            )
        }
    }
}

@Composable
private fun ScrubberCanvasHost(
    progressFlow: StateFlow<PlaybackProgress>,
    fallbackDurationMs: Long,
    isPlaying: Boolean,
    wavyEnabled: Boolean,
    onSeek: (Float) -> Unit
) {
    val progressState = progressFlow.collectAsStateWithLifecycle()
    val progressProvider = remember(progressState, fallbackDurationMs) {
        {
            val p = progressState.value
            val dur = p.durationMs.takeIf { it > 0L } ?: fallbackDurationMs.coerceAtLeast(1L)
            (p.positionMs.coerceIn(0L, dur).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        }
    }
    WavyExpressiveSlider(
        progressProvider = progressProvider,
        isPlaying = isPlaying,
        wavyEnabled = wavyEnabled,
        onSeekFinished = onSeek
    )
}

@Composable
private fun ElapsedTimeText(
    progressFlow: StateFlow<PlaybackProgress>,
    fallbackDurationMs: Long
) {
    val elapsedSecondFlow = remember(progressFlow, fallbackDurationMs) {
        progressFlow
            .map { p ->
                val dur = p.durationMs.takeIf { it > 0L } ?: fallbackDurationMs.coerceAtLeast(1L)
                p.positionMs.coerceIn(0L, dur) / 1000L
            }
            .distinctUntilChanged()
    }
    val elapsedSec by elapsedSecondFlow.collectAsStateWithLifecycle(initialValue = 0L)
    Text(
        text = formatDuration(elapsedSec * 1000L),
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = MonoFontFamily,
            fontFeatureSettings = "tnum"
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("scrubber_elapsed_time")
    )
}

@Composable
private fun DurationTimeText(
    progressFlow: StateFlow<PlaybackProgress>,
    fallbackDurationMs: Long
) {
    val durationFlow = remember(progressFlow, fallbackDurationMs) {
        progressFlow
            .map { p -> p.durationMs.takeIf { it > 0L } ?: fallbackDurationMs.coerceAtLeast(1L) }
            .distinctUntilChanged()
    }
    val durationMs by durationFlow.collectAsStateWithLifecycle(initialValue = fallbackDurationMs.coerceAtLeast(1L))
    Text(
        text = formatDuration(durationMs),
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = MonoFontFamily,
            fontFeatureSettings = "tnum"
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("scrubber_duration_time")
    )
}

/**
 * Transport Controls Row with exact M3 Expressive shapes and responsive horizontal spacing:
 * - Default (>= 360dp screen width): 8dp spacing, 58x64dp skip buttons, 76dp play button
 * - Compact (< 360dp screen width / < 320dp available width): 4dp spacing, 52x64dp skip buttons, 64dp play button
 * - Shuffle & Repeat remain 48dp touch targets in both modes
 */
@Composable
private fun ExpressiveTransportCluster(
    uiState: NowPlayingUiState,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit
) {
    val inactiveIconBg = MaterialTheme.colorScheme.surfaceContainerHigh.opaqueOver(
        MaterialTheme.colorScheme.background,
        0.72f
    )

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCompactWidth = maxWidth < 320.dp
        val controlSpacing = if (isCompactWidth) 4.dp else 8.dp
        val skipWidth = if (isCompactWidth) 52.dp else 58.dp
        val playSize = if (isCompactWidth) 64.dp else 76.dp

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("transport_controls_row"),
            horizontalArrangement = Arrangement.spacedBy(controlSpacing, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shuffleStateDesc = stringResource(
                if (uiState.shuffleEnabled) R.string.state_on else R.string.state_off
            )
            FilledTonalIconButton(
                onClick = onToggleShuffle,
                shape = CircleShape,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { stateDescription = shuffleStateDesc }
                    .testTag("shuffle_button"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (uiState.shuffleEnabled) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        inactiveIconBg
                    },
                    contentColor = if (uiState.shuffleEnabled) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            ) {
                Icon(
                    imageVector = CadenceIcons.Shuffle,
                    contentDescription = stringResource(R.string.action_shuffle),
                    modifier = Modifier.size(20.dp)
                )
            }

            FilledTonalIconButton(
                onClick = onPrevious,
                shape = RoundedCornerShape(
                    topStart = CadenceRadii.sheetTop,
                    bottomStart = CadenceRadii.sheetTop,
                    topEnd = CadenceRadii.row,
                    bottomEnd = CadenceRadii.row
                ),
                modifier = Modifier
                    .width(skipWidth)
                    .height(64.dp)
                    .testTag("previous_button"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Icon(
                    imageVector = CadenceIcons.SkipPrevious,
                    contentDescription = stringResource(R.string.action_previous),
                    modifier = Modifier.size(28.dp)
                )
            }

            MorphingPlayPauseButton(
                isPlaying = uiState.isPlaying,
                isPreparing = uiState.isPreparing,
                onClick = onTogglePlayPause,
                size = playSize
            )

            FilledTonalIconButton(
                onClick = onNext,
                shape = RoundedCornerShape(
                    topStart = CadenceRadii.row,
                    bottomStart = CadenceRadii.row,
                    topEnd = CadenceRadii.sheetTop,
                    bottomEnd = CadenceRadii.sheetTop
                ),
                modifier = Modifier
                    .width(skipWidth)
                    .height(64.dp)
                    .testTag("next_button"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Icon(
                    imageVector = CadenceIcons.SkipNext,
                    contentDescription = stringResource(R.string.action_next),
                    modifier = Modifier.size(28.dp)
                )
            }

            val repeatActive = uiState.repeatMode != RepeatMode.OFF
            val repeatStateDesc = stringResource(
                when (uiState.repeatMode) {
                    RepeatMode.OFF -> R.string.state_repeat_off
                    RepeatMode.ALL -> R.string.state_repeat_all
                    RepeatMode.ONE -> R.string.state_repeat_one
                }
            )
            FilledTonalIconButton(
                onClick = onCycleRepeat,
                shape = CircleShape,
                modifier = Modifier
                    .size(48.dp)
                    .semantics { stateDescription = repeatStateDesc }
                    .testTag("repeat_button"),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (repeatActive) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        inactiveIconBg
                    },
                    contentColor = if (repeatActive) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            ) {
                Icon(
                    imageVector = if (uiState.repeatMode == RepeatMode.ONE) {
                        CadenceIcons.RepeatOne
                    } else {
                        CadenceIcons.Repeat
                    },
                    contentDescription = stringResource(R.string.action_repeat),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * 3-Pill bottom utility strip: Lyrics, Timer, Match Mood.
 * (Playback speed moved into Audio DSP sheet & track overflow menu.)
 */
@Composable
private fun UtilityPillStrip(
    suggestedPalette: com.example.ui.theme.ExpressivePalette,
    activePalette: com.example.ui.theme.ExpressivePalette,
    sleepTimerFlow: StateFlow<SleepTimerState>,
    onOpenLyrics: () -> Unit,
    onOpenTimer: () -> Unit,
    onMatchMood: () -> Unit
) {
    val sleepTimer by sleepTimerFlow.collectAsStateWithLifecycle()
    val hasCountdown = sleepTimer.option != SleepTimerOption.OFF &&
        sleepTimer.option != SleepTimerOption.END_OF_TRACK &&
        sleepTimer.remainingMs != null
    val timerLabel = when {
        sleepTimer.option == SleepTimerOption.OFF -> stringResource(R.string.now_playing_timer)
        sleepTimer.option == SleepTimerOption.END_OF_TRACK -> stringResource(R.string.now_playing_timer_track_end)
        sleepTimer.remainingMs != null -> formatDuration(sleepTimer.remainingMs!!)
        else -> sleepTimer.option.label
    }
    val moodMatches = activePalette == suggestedPalette

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val isCompact = maxWidth < 360.dp || LocalDensity.current.fontScale >= 1.2f
        val pillHorizontalPadding = if (isCompact) 6.dp else 10.dp
        val iconLabelGap = if (isCompact) 4.dp else 6.dp

        Row(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .testTag("utility_pill_strip"),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ExpressiveMiniActionPill(
                icon = CadenceIcons.Lyrics,
                label = stringResource(R.string.action_lyrics),
                active = false,
                onClick = onOpenLyrics,
                testTag = "lyrics_pill",
                modifier = Modifier.weight(1f),
                horizontalPadding = pillHorizontalPadding,
                iconLabelGap = iconLabelGap
            )

            ExpressiveMiniActionPill(
                icon = CadenceIcons.Bedtime,
                label = timerLabel,
                active = sleepTimer.option != SleepTimerOption.OFF,
                onClick = onOpenTimer,
                testTag = "timer_pill",
                modifier = Modifier.weight(1f),
                useTabularNumerals = hasCountdown,
                horizontalPadding = pillHorizontalPadding,
                iconLabelGap = iconLabelGap
            )

            ExpressiveMiniActionPill(
                icon = CadenceIcons.AutoAwesome,
                label = if (moodMatches) {
                    stringResource(R.string.now_playing_mood_synced)
                } else {
                    stringResource(R.string.now_playing_match_mood)
                },
                active = moodMatches,
                onClick = onMatchMood,
                testTag = "match_mood_pill",
                modifier = Modifier.weight(1f),
                horizontalPadding = pillHorizontalPadding,
                iconLabelGap = iconLabelGap
            )
        }
    }
}

@Composable
private fun ExpressiveMiniActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    useTabularNumerals: Boolean = false,
    horizontalPadding: Dp = 10.dp,
    iconLabelGap: Dp = 6.dp
) {
    val idlePillColor = MaterialTheme.colorScheme.surfaceContainerHigh.opaqueOver(
        MaterialTheme.colorScheme.background,
        0.88f
    )
    val baseLabelStyle = MaterialTheme.typography.labelMedium
    val labelStyle = if (useTabularNumerals) {
        baseLabelStyle.copy(fontFeatureSettings = "tnum")
    } else {
        baseLabelStyle
    }
    Box(
        modifier = modifier
            .height(48.dp)
            .defaultMinSize(minWidth = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = if (active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                idlePillColor
            },
            contentColor = if (active) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = horizontalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(iconLabelGap, Alignment.CenterHorizontally)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = label,
                    style = labelStyle,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SleepTimerSheetContent(
    selected: SleepTimerOption,
    onSelect: (SleepTimerOption) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.sleep_timer_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        SleepTimerOption.entries.forEach { option ->
            val isSelected = option == selected
            Surface(
                shape = CadenceShapes.cardCompact,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(CadenceShapes.cardCompact)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(option) }
                    )
                    .testTag("sleep_timer_option_${option.name.lowercase()}")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}
