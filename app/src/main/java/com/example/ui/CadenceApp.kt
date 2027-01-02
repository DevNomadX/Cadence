package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.annotation.Keep
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.LibraryCategory
import com.example.data.PlaylistSummary
import com.example.data.StableList
import com.example.data.Track
import com.example.data.library.ScanState
import com.example.playback.PlaybackProgress
import com.example.widget.CadencePlayerWidgetProvider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.isSystemInDarkTheme
import com.example.ui.components.BlurRenderMode
import com.example.ui.components.ExpressiveArtworkFrame
import com.example.ui.components.FAST_THUMBNAIL_DECODE_PX
import com.example.ui.components.FrostedBlurBackingLayer
import com.example.ui.components.LocalBlurEffectsEnabled
import com.example.ui.components.LocalCurrentArtworkUri
import com.example.ui.theme.CadenceBorders
import com.example.ui.theme.CadenceShapes
import com.example.ui.theme.CadenceSpacing
import com.example.ui.components.NowPlayingBlurredArtworkBackdrop
import com.example.ui.components.ambientAuraBackdrop
import com.example.ui.components.resolveBlurRenderMode
import com.example.ui.components.resolveUnifiedGlassBorderColor
import com.example.ui.components.resolveUnifiedGlassSurfaceColor
import com.example.ui.icons.CadenceIcons
import com.example.ui.player.PlayerViewModel
import com.example.ui.player.UndoSnackbarEvent
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.NowPlayingScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.LocalPerformanceMode
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.opaqueOver
import com.example.ui.theme.rememberArtworkColorScheme
import com.example.ui.theme.rememberMiniPlayerArtworkColors
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Keep
@Immutable
enum class CadenceTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME("home", R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home),
    LIBRARY("library", R.string.nav_library, CadenceIcons.LibraryMusic, CadenceIcons.LibraryMusicOutlined),
    DISCOVER("discover", R.string.nav_discover, CadenceIcons.AutoAwesome, CadenceIcons.AutoAwesomeOutlined);

    companion object {
        fun fromRoute(route: String?): CadenceTab =
            entries.firstOrNull { it.route == route } ?: HOME
    }
}

@Keep
@Immutable
data class FloatingNavBarState(
    val activeTab: CadenceTab
)

private val CadenceTabSaver: Saver<CadenceTab, String> = Saver(
    save = { it.route },
    restore = { CadenceTab.fromRoute(it) }
)

@Composable
fun CadenceApp(
    viewModel: PlayerViewModel = viewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val themePrefs by viewModel.themeState.collectAsStateWithLifecycle()
    val onboardingGate by viewModel.onboardingGateState.collectAsStateWithLifecycle()
    val nowPlaying by viewModel.nowPlayingState.collectAsStateWithLifecycle()
    val hasDrillDown by viewModel.hasLibraryDrillDown.collectAsStateWithLifecycle()

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onAppResumed()
                Lifecycle.Event.ON_PAUSE -> viewModel.onAppPaused()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onAppPaused()
        }
    }

    var activeTab by rememberSaveable(stateSaver = CadenceTabSaver) { mutableStateOf(CadenceTab.HOME) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var isPlayerExpanded by rememberSaveable { mutableStateOf(false) }
    var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }
    var librarySearchFocusNonce by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }

    CadenceSnackbarObserver(
        snackbarFlow = viewModel.snackbarMessage,
        undoSnackbarFlow = viewModel.undoSnackbar,
        snackbarHostState = snackbarHostState,
        onShown = viewModel::clearSnackbar,
        onUndoShown = viewModel::clearUndoSnackbar
    )

    val audioFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importAudioFiles(uris)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addMusicFolder(treeUri)
        }
    }

    var pendingExportPlaylistId by rememberSaveable { mutableStateOf<Long?>(null) }

    val m3uImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importM3uPlaylist(uri)
        }
    }

    val m3uExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/x-mpegurl")
    ) { targetUri ->
        val playlistId = pendingExportPlaylistId
        pendingExportPlaylistId = null
        if (targetUri != null && playlistId != null) {
            viewModel.exportPlaylistAsM3u(playlistId, targetUri)
        }
    }

    LaunchedEffect(
        nowPlaying.currentTrack?.id,
        nowPlaying.currentTrack?.artworkPath,
        nowPlaying.isPlaying,
        themePrefs.palette,
        themePrefs.appearanceMode
    ) {
        val track = nowPlaying.currentTrack
        CadencePlayerWidgetProvider.updateSnapshotAndRefresh(
            context = context,
            title = track?.title,
            artist = track?.artist,
            artworkPath = track?.artworkPath,
            isPlaying = nowPlaying.isPlaying
        )
    }

    val readAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.scanDeviceMediaStore()
        } else {
            folderPickerLauncher.launch(null)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* Playback works regardless; notification shows if granted */ }

    val ensureNotificationPermissionOnce = remember(context, notificationPermissionLauncher) {
        {
            if (!askedNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                askedNotificationPermission = true
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }
    }

    val triggerDeviceScan = remember(context, viewModel, readAudioPermissionLauncher, folderPickerLauncher) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    viewModel.scanDeviceMediaStore()
                } else {
                    readAudioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
                }
            } else {
                // On Android <= 12, honor an existing grant from onboarding; otherwise use zero-permission SAF picker
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    viewModel.scanDeviceMediaStore()
                } else {
                    folderPickerLauncher.launch(null)
                }
            }
        }
    }

    // Stabilized action lambdas so screen & list composables skip recomposition cleanly
    val onOpenSettings = remember {
        {
            isPlayerExpanded = false
            showSettings = true
        }
    }
    val onCloseSettings = remember { { showSettings = false } }
    val onExpandMiniPlayer = remember { { isPlayerExpanded = true } }
    val onCollapseNowPlaying = remember { { isPlayerExpanded = false } }
    val onSelectTab = remember {
        { tab: CadenceTab ->
            isPlayerExpanded = false
            showSettings = false
            activeTab = tab
        }
    }
    val onImportFiles = remember(audioFilesLauncher) {
        { audioFilesLauncher.launch(arrayOf("audio/*")) }
    }
    val onAddFolder = remember(folderPickerLauncher) {
        { folderPickerLauncher.launch(null) }
    }
    val onTogglePlayPause = remember(viewModel, ensureNotificationPermissionOnce) {
        {
            ensureNotificationPermissionOnce()
            viewModel.togglePlayPause()
        }
    }
    val onNextTrack = remember(viewModel) { { viewModel.nextTrack() } }
    val onPreviousTrack = remember(viewModel) { { viewModel.previousTrack() } }
    val onToggleFavoriteCurrent = remember(viewModel) { { viewModel.toggleFavorite() } }
    val onAddCurrentToPlaylist = remember(viewModel) {
        { plId: Long ->
            viewModel.nowPlayingState.value.currentTrack?.let { track ->
                viewModel.addTrackToPlaylist(plId, track)
            }
            Unit
        }
    }
    val onCreatePlaylistWithCurrent = remember(viewModel) {
        { name: String ->
            viewModel.nowPlayingState.value.currentTrack?.let { track ->
                viewModel.createPlaylist(name, track.id)
            }
            Unit
        }
    }
    val onPlayNextCurrent = remember(viewModel) {
        {
            viewModel.nowPlayingState.value.currentTrack?.let(viewModel::playNext)
            Unit
        }
    }
    val onAddCurrentToQueue = remember(viewModel) {
        {
            viewModel.nowPlayingState.value.currentTrack?.let(viewModel::addToQueue)
            Unit
        }
    }
    val onSelectTrackFromLibrary = remember(viewModel, ensureNotificationPermissionOnce) {
        { track: Track, contextList: StableList<Track> ->
            ensureNotificationPermissionOnce()
            viewModel.selectTrackFromList(track, contextList)
        }
    }
    val onPlayTracksFromLibrary = remember(viewModel, ensureNotificationPermissionOnce) {
        { list: List<Track>, shuffle: Boolean ->
            ensureNotificationPermissionOnce()
            viewModel.playTracks(list, startIndex = 0, shuffle = shuffle)
        }
    }
    val onPlayPlaylistFromLibrary = remember(viewModel, ensureNotificationPermissionOnce) {
        { plId: Long, shuffle: Boolean ->
            ensureNotificationPermissionOnce()
            viewModel.playPlaylist(plId, shuffle)
        }
    }
    val onGenerateSmartPlaylist = remember(viewModel) {
        { mood: String?, seed: Boolean ->
            viewModel.generateSmartPlaylist(targetMood = mood, seedFromCurrent = seed)
        }
    }
    val onGenerateTunedSmartPlaylist = remember(viewModel) {
        { mood: String?, seed: Boolean, energy: String?, balance: Float ->
            viewModel.generateSmartPlaylist(
                targetMood = mood,
                seedFromCurrent = seed,
                energyFilter = energy,
                discoveryBalance = balance
            )
        }
    }
    val onOpenLibrarySearch = remember(viewModel) {
        {
            viewModel.closeDrillDown()
            isPlayerExpanded = false
            showSettings = false
            activeTab = CadenceTab.LIBRARY
            librarySearchFocusNonce += 1
        }
    }
    val onImportM3u = remember(m3uImportLauncher) {
        {
            m3uImportLauncher.launch(
                arrayOf(
                    "audio/x-mpegurl",
                    "audio/mpegurl",
                    "application/vnd.apple.mpegurl",
                    "application/x-mpegurl",
                    "text/plain"
                )
            )
        }
    }
    val onExportPlaylistM3u = remember(m3uExportLauncher) {
        { playlist: PlaylistSummary ->
            pendingExportPlaylistId = playlist.id
            val safeFileName = playlist.name
                .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                .trim()
                .ifBlank { "playlist" }
            m3uExportLauncher.launch("$safeFileName.m3u8")
        }
    }
    val onSaveRecapImage = remember(viewModel) { { viewModel.saveMonthlyRecapImage() } }
    val onOpenLibraryShortcut = remember(viewModel) {
        { category: LibraryCategory ->
            viewModel.setLibraryCategory(category)
            isPlayerExpanded = false
            showSettings = false
            activeTab = CadenceTab.LIBRARY
        }
    }

    BackHandler(enabled = !isPlayerExpanded && !showSettings && activeTab != CadenceTab.HOME && !(activeTab == CadenceTab.LIBRARY && hasDrillDown)) {
        activeTab = CadenceTab.HOME
    }

    CadenceTheme(
        palette = themePrefs.palette,
        appearanceMode = themePrefs.appearanceMode,
        performanceMode = themePrefs.performanceModeEnabled
    ) {
        val systemDark = isSystemInDarkTheme()
        val effectiveDark = when (themePrefs.appearanceMode) {
            AppearanceMode.SYSTEM -> systemDark
            AppearanceMode.LIGHT -> false
            AppearanceMode.DARK -> true
        }
        CompositionLocalProvider(
            LocalBlurEffectsEnabled provides themePrefs.effectiveBlurEffects,
            LocalCurrentArtworkUri provides nowPlaying.currentTrack?.artworkPath
        ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .ambientAuraBackdrop(
                    enabled = themePrefs.effectiveAmbientAura,
                    isPlaying = nowPlaying.isPlaying
                )
        ) {
            val useNavigationRail = maxWidth >= 840.dp

            CadenceScanGate(
                scanStateFlow = viewModel.scanState,
                artworkShape = themePrefs.artworkShape
            ) {
                if (!onboardingGate.isResolved) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("onboarding_gate_loading")
                    )
                    return@CadenceScanGate
                }

                if (onboardingGate.shouldShowOnboarding) {
                    OnboardingHost(
                        viewModel = viewModel,
                        themePrefs = themePrefs
                    )
                    return@CadenceScanGate
                }

                val currentTrack = nowPlaying.currentTrack
                val showFloatingDock = !useNavigationRail && !showSettings
                val showMiniPlayer = showFloatingDock && currentTrack != null

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("cadence_floating_root")
                ) {
                    val miniSharedArtworkModifier = Modifier
                    val heroSharedArtworkModifier = Modifier
                    Box(modifier = Modifier.fillMaxSize()) {
                    // Full-bleed screen content extending all the way behind the floating pills
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cadence_content_container")
                    ) {
                        if (useNavigationRail) {
                            val railBg = MaterialTheme.colorScheme.surfaceContainerLow.opaqueOver(
                                MaterialTheme.colorScheme.background,
                                0.94f
                            )
                            NavigationRail(
                                containerColor = railBg,
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .statusBarsPadding()
                                    .navigationBarsPadding()
                            ) {
                                Spacer(Modifier.height(16.dp))
                                CadenceTab.entries.forEach { tab ->
                                    val selected = !showSettings && activeTab == tab
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { onSelectTab(tab) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        },
                                        label = { Text(stringResource(tab.labelRes)) },
                                        modifier = Modifier.testTag("nav_${tab.route}")
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                NavigationRailItem(
                                    selected = showSettings,
                                    onClick = onOpenSettings,
                                    icon = {
                                        Icon(
                                            imageVector = if (showSettings) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                            contentDescription = stringResource(R.string.nav_settings)
                                        )
                                    },
                                    label = { Text(stringResource(R.string.nav_settings)) },
                                    modifier = Modifier
                                        .padding(bottom = 12.dp)
                                        .testTag("rail_settings_button")
                                )
                            }
                        }

                        val contentInsetsModifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .windowInsetsPadding(
                                WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Horizontal
                                )
                            )

                        PersistentTabHost(
                            activeTab = activeTab,
                            showSettings = showSettings,
                            modifier = contentInsetsModifier,
                            settingsContent = {
                                SettingsTabHost(
                                    viewModel = viewModel,
                                    themePrefs = themePrefs,
                                    currentTrack = currentTrack,
                                    isPlaying = nowPlaying.isPlaying,
                                    onCloseSettings = onCloseSettings,
                                    onAddFolder = onAddFolder
                                )
                            }
                        ) { tab, isTabActive ->
                            when (tab) {
                                CadenceTab.HOME -> {
                                    HomeTabHost(
                                        viewModel = viewModel,
                                        currentTrack = currentTrack,
                                        isPlaying = nowPlaying.isPlaying,
                                        artworkShape = themePrefs.artworkShape,
                                        isActiveTab = isTabActive,
                                        onExpandNowPlaying = onExpandMiniPlayer,
                                        onTogglePlayPause = onTogglePlayPause,
                                        onSelectTrack = onSelectTrackFromLibrary,
                                        onPlayTracks = onPlayTracksFromLibrary,
                                        onOpenSettings = onOpenSettings,
                                        onAddFolder = onAddFolder,
                                        onScanDevice = triggerDeviceScan,
                                        onOpenLibrarySearch = onOpenLibrarySearch,
                                        onOpenLibraryShortcut = onOpenLibraryShortcut
                                    )
                                }

                                CadenceTab.LIBRARY -> {
                                    LibraryTabHost(
                                        viewModel = viewModel,
                                        currentTrackId = currentTrack?.id,
                                        isPlaying = nowPlaying.isPlaying,
                                        artworkShape = themePrefs.artworkShape,
                                        searchFocusNonce = librarySearchFocusNonce,
                                        isActiveTab = isTabActive,
                                        onSelectTrack = onSelectTrackFromLibrary,
                                        onPlayTracks = onPlayTracksFromLibrary,
                                        onImportFiles = onImportFiles,
                                        onAddFolder = onAddFolder,
                                        onScanDevice = triggerDeviceScan,
                                        onPlayPlaylist = onPlayPlaylistFromLibrary,
                                        onOpenSettings = onOpenSettings,
                                        onImportM3u = onImportM3u,
                                        onExportPlaylistM3u = onExportPlaylistM3u
                                    )
                                }

                                CadenceTab.DISCOVER -> {
                                    DiscoverTabHost(
                                        viewModel = viewModel,
                                        currentTrackId = currentTrack?.id,
                                        currentTrackTitle = currentTrack?.title.orEmpty(),
                                        isPlaying = nowPlaying.isPlaying,
                                        artworkShape = themePrefs.artworkShape,
                                        onSelectTrackFromSection = onSelectTrackFromLibrary,
                                        onPlayTracksFromLibrary = onPlayTracksFromLibrary,
                                        onOpenSettings = onOpenSettings,
                                        onOpenSearch = onOpenLibrarySearch,
                                        onAddFolder = onAddFolder,
                                        onImportFiles = onImportFiles,
                                        onGenerateSmartPlaylist = onGenerateSmartPlaylist,
                                        onGenerateTunedSmartPlaylist = onGenerateTunedSmartPlaylist,
                                        onSaveRecapImage = onSaveRecapImage
                                    )
                                }
                            }
                        }
                    }

                    // Truly floating bottom overlay with lightweight zero-blur vertical gradient scrim
                    if (showFloatingDock) {
                        FloatingBottomDockOverlay(
                            activeTab = activeTab,
                            currentTrack = currentTrack,
                            isPlaying = nowPlaying.isPlaying,
                            artworkShape = themePrefs.artworkShape,
                            onSelectTab = onSelectTab,
                            onExpandMiniPlayer = onExpandMiniPlayer,
                            onTogglePlayPause = onTogglePlayPause,
                            onNext = onNextTrack,
                            onPrevious = onPreviousTrack,
                            progressFlow = viewModel.progressState,
                            artworkColorsEnabled = themePrefs.artworkColorsEnabled,
                            darkTheme = effectiveDark,
                            sharedArtworkModifier = miniSharedArtworkModifier,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    } else if (useNavigationRail && !showSettings && currentTrack != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .navigationBarsPadding()
                                .padding(end = 24.dp, bottom = 16.dp)
                        ) {
                            FloatingMiniPlayerPill(
                                track = currentTrack,
                                isPlaying = nowPlaying.isPlaying,
                                artworkShape = themePrefs.artworkShape,
                                onExpand = onExpandMiniPlayer,
                                onTogglePlayPause = onTogglePlayPause,
                                onNext = onNextTrack,
                                onPrevious = onPreviousTrack,
                                progressFlow = viewModel.progressState,
                                artworkColorsEnabled = themePrefs.artworkColorsEnabled,
                                darkTheme = effectiveDark,
                                sharedArtworkModifier = miniSharedArtworkModifier
                            )
                        }
                    }

                    // Expandable full-screen Now Playing sheet: composed ONLY while expanded/animating
                    ExpandableNowPlayingOverlay(
                        isExpanded = isPlayerExpanded,
                        onCollapse = onCollapseNowPlaying,
                        ambientAuraEnabled = themePrefs.effectiveAmbientAura,
                        isPlaying = nowPlaying.isPlaying,
                        artworkUri = currentTrack?.artworkPath,
                        artworkColorsEnabled = themePrefs.artworkColorsEnabled,
                        blurEffectsEnabled = themePrefs.blurEffectsEnabled,
                        darkTheme = effectiveDark
                    ) { dismissDragModifier ->
                        val playlists by viewModel.playlistsState.collectAsStateWithLifecycle()
                        NowPlayingScreen(
                            uiState = nowPlaying,
                            themePrefs = themePrefs,
                            progressFlow = viewModel.progressState,
                            sleepTimerFlow = viewModel.sleepTimerState,
                            playlists = playlists,
                            onTogglePlayPause = onTogglePlayPause,
                            onNext = viewModel::nextTrack,
                            onPrevious = viewModel::previousTrack,
                            onSeek = viewModel::seekToFraction,
                            onToggleShuffle = viewModel::toggleShuffle,
                            onCycleRepeat = viewModel::cycleRepeatMode,
                            onToggleFavorite = onToggleFavoriteCurrent,
                            onCycleSpeed = viewModel::cyclePlaybackSpeed,
                            onSelectPlaybackSpeed = viewModel::setPlaybackSpeed,
                            onMatchMood = viewModel::matchCurrentTrackMood,
                            onCollapse = onCollapseNowPlaying,
                            onOpenSettings = onOpenSettings,
                            onAddFolder = onAddFolder,
                            onScanDevice = triggerDeviceScan,
                            onSelectQueueIndex = viewModel::selectQueueIndex,
                            onMoveQueueItem = viewModel::moveQueueItem,
                            onRemoveQueueItem = viewModel::removeQueueItem,
                            onClearQueue = viewModel::clearQueue,
                            onSaveQueueAsPlaylist = viewModel::saveQueueAsPlaylist,
                            onAddCurrentToPlaylist = onAddCurrentToPlaylist,
                            onCreatePlaylistWithCurrent = onCreatePlaylistWithCurrent,
                            onPlayNextCurrent = onPlayNextCurrent,
                            onAddCurrentToQueue = onAddCurrentToQueue,
                            onStartRadio = viewModel::startSongRadio,
                            onLessLikeThis = viewModel::markLessLikeThis,
                            onSelectSleepTimer = viewModel::setSleepTimer,
                            lyricsStateFlow = viewModel.lyricsState,
                            onRequestLyrics = viewModel::loadLyricsForTrack,
                            onSeekToMs = viewModel::seekToMs,
                            onLyricsVisibilityChanged = viewModel::setLyricsSyncActive,
                            onQueryLivePositionMs = viewModel::queryLivePlaybackPositionMs,
                            dismissDragModifier = dismissDragModifier,
                            sharedArtworkModifier = heroSharedArtworkModifier
                        )
                    }

                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(
                                bottom = when {
                                    isPlayerExpanded -> 24.dp
                                    !showFloatingDock -> 16.dp
                                    showMiniPlayer -> 168.dp
                                    else -> 96.dp
                                }
                            )
                    )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun OnboardingHost(
    viewModel: PlayerViewModel,
    themePrefs: com.example.data.ThemePreferences
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val savedFolders by viewModel.savedFoldersState.collectAsStateWithLifecycle()

    val audioPermission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun checkAudioGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED

    fun checkNotificationGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

    var isAudioGranted by remember { mutableStateOf(checkAudioGranted()) }
    var isNotificationGranted by remember { mutableStateOf(checkNotificationGranted()) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAudioGranted = checkAudioGranted()
                isNotificationGranted = checkNotificationGranted()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        isAudioGranted = granted || checkAudioGranted()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        isNotificationGranted = granted || checkNotificationGranted()
    }

    val onboardingFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.addOnboardingFolder(treeUri)
        }
    }

    val onSelectPalette = remember(viewModel) { viewModel::setPalette }
    val onSelectAppearance = remember(viewModel) { viewModel::setAppearanceMode }
    val onRequestAudioPermission = remember(audioPermissionLauncher, audioPermission) {
        { audioPermissionLauncher.launch(audioPermission) }
    }
    val onRequestNotificationPermission = remember(notificationPermissionLauncher) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    val onAddFolder = remember(onboardingFolderPickerLauncher) {
        { onboardingFolderPickerLauncher.launch(null) }
    }
    val onRemoveFolder = remember(viewModel) { viewModel::removeOnboardingFolder }
    val onStartListening = remember(viewModel) {
        { scanAllFolders: Boolean ->
            viewModel.completeOnboardingAndStartScan(scanAllFolders)
        }
    }

    OnboardingScreen(
        themePrefs = themePrefs,
        savedFolders = savedFolders,
        isAudioPermissionGranted = isAudioGranted,
        isNotificationPermissionGranted = isNotificationGranted,
        onSelectPalette = onSelectPalette,
        onSelectAppearance = onSelectAppearance,
        onRequestAudioPermission = onRequestAudioPermission,
        onRequestNotificationPermission = onRequestNotificationPermission,
        onAddFolder = onAddFolder,
        onRemoveFolder = onRemoveFolder,
        onStartListening = onStartListening,
        drawAmbientBackdrop = false
    )
}

/**
 * GPU-translated expandable full-screen Now Playing sheet overlay.
 * - Composes [content] strictly while expanded or animating (`isExpanded || progress > 0f`)
 *   so minimized state consumes zero background memory on low-RAM devices.
 * - Exposes [dismissDragModifier] so callers attach swipe-down strictly to the top header and
 *   artwork area—never fighting horizontal seek-bar scrubbing.
 */
@Composable
internal fun ExpandableNowPlayingOverlay(
    isExpanded: Boolean,
    onCollapse: () -> Unit,
    ambientAuraEnabled: Boolean,
    isPlaying: Boolean,
    artworkUri: String? = null,
    artworkColorsEnabled: Boolean = false,
    blurEffectsEnabled: Boolean = false,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable (dismissDragModifier: Modifier) -> Unit
) {
    val performanceMode = LocalPerformanceMode.current
    val coroutineScope = rememberCoroutineScope()
    val expansionAnimatable = remember { Animatable(if (isExpanded) 1f else 0f) }
    val dragOffsetAnimatable = remember { Animatable(0f) }
    var isOverlayMounted by remember { mutableStateOf(isExpanded) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }
    val dismissThresholdPx = with(LocalDensity.current) { 108.dp.toPx() }

    LaunchedEffect(isExpanded, performanceMode) {
        if (isExpanded) {
            isOverlayMounted = true
            dragOffsetAnimatable.snapTo(0f)
            if (performanceMode) {
                expansionAnimatable.snapTo(1f)
            } else {
                expansionAnimatable.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        } else if (isOverlayMounted) {
            if (containerHeightPx > 0f && dragOffsetAnimatable.value > 0f) {
                val effectiveProgress =
                    (expansionAnimatable.value - (dragOffsetAnimatable.value / containerHeightPx)).coerceIn(0f, 1f)
                expansionAnimatable.snapTo(effectiveProgress)
                dragOffsetAnimatable.snapTo(0f)
            }
            if (performanceMode) {
                expansionAnimatable.snapTo(0f)
            } else {
                expansionAnimatable.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                )
            }
            isOverlayMounted = false
        }
    }

    if (!isExpanded && !isOverlayMounted) return

    // Registered inside the overlay (after PersistentTabHost) so LIFO BackHandler priority always
    // collapses Now Playing before underlying Library/Settings/Tab back handlers run.
    BackHandler(enabled = isExpanded, onBack = onCollapse)

    val dismissDragModifier = remember(onCollapse, dismissThresholdPx) {
        Modifier.pointerInput(onCollapse, dismissThresholdPx) {
            detectVerticalDragGestures(
                onVerticalDrag = { change, dragAmount ->
                    val next = (dragOffsetAnimatable.value + dragAmount).coerceAtLeast(0f)
                    if (next > 0f || dragAmount > 0f) {
                        change.consume()
                        coroutineScope.launch {
                            dragOffsetAnimatable.snapTo(next)
                        }
                    }
                },
                onDragEnd = {
                    val threshold = if (containerHeightPx > 0f) {
                        minOf(dismissThresholdPx, containerHeightPx * 0.18f)
                    } else {
                        dismissThresholdPx
                    }
                    if (dragOffsetAnimatable.value >= threshold) {
                        onCollapse()
                    } else {
                        coroutineScope.launch {
                            dragOffsetAnimatable.animateTo(
                                targetValue = 0f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium
                                )
                            )
                        }
                    }
                },
                onDragCancel = {
                    coroutineScope.launch {
                        dragOffsetAnimatable.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                        )
                    }
                }
            )
        }
    }

    val nowPlayingColorScheme = rememberArtworkColorScheme(
        artworkUri = artworkUri,
        darkTheme = darkTheme,
        enabled = artworkColorsEnabled,
        baseScheme = MaterialTheme.colorScheme
    )

    MaterialTheme(colorScheme = nowPlayingColorScheme) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size -> containerHeightPx = size.height.toFloat() }
                .graphicsLayer {
                    val h = if (containerHeightPx > 0f) containerHeightPx else size.height
                    val p = expansionAnimatable.value.coerceIn(0f, 1f)
                    translationY = ((1f - p) * h) + dragOffsetAnimatable.value
                    val scale = if (performanceMode) 1f else (0.96f + 0.04f * p)
                    scaleX = scale
                    scaleY = scale
                    alpha = (p * 1.45f).coerceIn(0f, 1f)
                }
                .background(MaterialTheme.colorScheme.background)
                .ambientAuraBackdrop(
                    enabled = ambientAuraEnabled,
                    isPlaying = isPlaying
                )
                .pointerInput(Unit) { /* Consume stray taps so tabs behind stay untouched */ }
                .testTag("now_playing_sheet_overlay")
        ) {
            NowPlayingBlurredArtworkBackdrop(
                artworkUri = artworkUri,
                blurEnabled = blurEffectsEnabled
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                        )
                    )
            ) {
                content(dismissDragModifier)
            }
        }
    }
}

/**
 * Instant zero-rebuild tab host backed by [rememberSaveableStateHolder].
 * - Lazily mounts each [CadenceTab] on first visit and keeps all visited tabs warm in memory
 *   so switching between Home, Library, and Discover never tears down or re-measures LazyLists.
 * - Toggles visibility purely in the GPU layer ([zIndex] + [graphicsLayer] alpha) and disables
 *   pointer hit-testing & accessibility semantics on inactive tabs.
 */
@Composable
internal fun PersistentTabHost(
    activeTab: CadenceTab,
    showSettings: Boolean,
    modifier: Modifier = Modifier,
    settingsContent: @Composable () -> Unit = {},
    tabContent: @Composable (tab: CadenceTab, isActive: Boolean) -> Unit
) {
    val stateHolder = rememberSaveableStateHolder()
    val visitedTabs = remember { mutableStateMapOf<CadenceTab, Boolean>() }
    if (visitedTabs[activeTab] != true) {
        visitedTabs[activeTab] = true
    }

    Box(
        modifier = modifier.testTag("persistent_tab_host")
    ) {
        CadenceTab.entries.forEach { tab ->
            if (visitedTabs[tab] == true) {
                key(tab.route) {
                    val isTabActive = !showSettings && activeTab == tab
                    val inactiveBlockModifier = if (isTabActive) {
                        Modifier
                    } else {
                        Modifier
                            .clearAndSetSemantics {}
                            .pointerInput(tab) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(if (isTabActive) 1f else 0f)
                            .graphicsLayer {
                                alpha = if (isTabActive) 1f else 0f
                            }
                            .then(inactiveBlockModifier)
                    ) {
                        stateHolder.SaveableStateProvider(key = tab.route) {
                            tabContent(tab, isTabActive)
                        }
                    }
                }
            }
        }

        if (showSettings) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(2f)
                    .background(MaterialTheme.colorScheme.background)
                    .pointerInput(Unit) { /* Consume stray taps so warm tabs behind stay untouched */ }
            ) {
                settingsContent()
            }
        }
    }
}

@Composable
private fun HomeTabHost(
    viewModel: PlayerViewModel,
    currentTrack: Track?,
    isPlaying: Boolean,
    artworkShape: ExpressiveArtworkShape,
    isActiveTab: Boolean,
    onExpandNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSelectTrack: (Track, StableList<Track>) -> Unit,
    onPlayTracks: (List<Track>, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onAddFolder: () -> Unit,
    onScanDevice: () -> Unit,
    onOpenLibrarySearch: () -> Unit,
    onOpenLibraryShortcut: (LibraryCategory) -> Unit
) {
    val homeState by viewModel.homeState.collectAsStateWithLifecycle()
    val displayName by viewModel.displayNameState.collectAsStateWithLifecycle()
    val daysSinceLastVisit by viewModel.daysSinceLastVisitState.collectAsStateWithLifecycle()
    val onToggleFavorite = remember(viewModel) { viewModel::toggleFavorite }
    val onSeek = remember(viewModel) { viewModel::seekToFraction }
    val onSkipNext = remember(viewModel) { { viewModel.nextTrack() } }
    val onSkipPrevious = remember(viewModel) { { viewModel.previousTrack() } }
    val onSetQueueSource = remember(viewModel) { viewModel::setQueueSourceLabel }
    HomeScreen(
        uiState = homeState,
        currentTrack = currentTrack,
        isPlaying = isPlaying,
        artworkShape = artworkShape,
        onExpandNowPlaying = onExpandNowPlaying,
        onTogglePlayPause = onTogglePlayPause,
        onSelectTrack = onSelectTrack,
        onPlayTracks = onPlayTracks,
        onToggleFavorite = onToggleFavorite,
        onOpenSettings = onOpenSettings,
        onAddFolder = onAddFolder,
        onScanDevice = onScanDevice,
        progressFlow = viewModel.progressState,
        onSeek = onSeek,
        onSkipNext = onSkipNext,
        onSkipPrevious = onSkipPrevious,
        onOpenSearch = onOpenLibrarySearch,
        onOpenLibraryShortcut = onOpenLibraryShortcut,
        isActiveTab = isActiveTab,
        onSetQueueSource = onSetQueueSource,
        displayName = displayName,
        daysSinceLastVisit = daysSinceLastVisit
    )
}

@Composable
private fun LibraryTabHost(
    viewModel: PlayerViewModel,
    currentTrackId: String?,
    isPlaying: Boolean,
    artworkShape: ExpressiveArtworkShape,
    searchFocusNonce: Int,
    isActiveTab: Boolean,
    onSelectTrack: (Track, StableList<Track>) -> Unit,
    onPlayTracks: (List<Track>, Boolean) -> Unit,
    onImportFiles: () -> Unit,
    onAddFolder: () -> Unit,
    onScanDevice: () -> Unit,
    onPlayPlaylist: (Long, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onImportM3u: (() -> Unit)? = null,
    onExportPlaylistM3u: ((PlaylistSummary) -> Unit)? = null
) {
    val libraryState by viewModel.libraryState.collectAsStateWithLifecycle()
    val onToggleFavorite = remember(viewModel) { viewModel::toggleFavorite }
    val onSearchChange = remember(viewModel) { viewModel::updateSearchQuery }
    val onCategoryChange = remember(viewModel) { viewModel::setLibraryCategory }
    val onSortChange = remember(viewModel) { viewModel::setSortOrder }
    val onOpenDrillDown = remember(viewModel) { viewModel::openDrillDown }
    val onCloseDrillDown = remember(viewModel) { viewModel::closeDrillDown }
    val onRescanFolders = remember(viewModel) { viewModel::rescanSavedFolders }
    val onPlayNext = remember(viewModel) { viewModel::playNext }
    val onAddToQueue = remember(viewModel) { viewModel::addToQueue }
    val onAddTrackToPlaylist = remember(viewModel) { viewModel::addTrackToPlaylist }
    val onRemoveTrackFromPlaylist = remember(viewModel) { viewModel::removeTrackFromPlaylist }
    val onCreatePlaylist = remember(viewModel) { viewModel::createPlaylist }
    val onRenamePlaylist = remember(viewModel) { viewModel::renamePlaylist }
    val onDeletePlaylist = remember(viewModel) { viewModel::deletePlaylist }
    val onRemoveTrack = remember(viewModel) { viewModel::removeTrack }
    val onStartRadio = remember(viewModel) { viewModel::startSongRadio }
    val onLessLikeThis = remember(viewModel) { viewModel::markLessLikeThis }
    val onSetQueueSource = remember(viewModel) { viewModel::setQueueSourceLabel }

    LibraryScreen(
        uiState = libraryState,
        currentTrackId = currentTrackId,
        isPlaying = isPlaying,
        artworkShape = artworkShape,
        onSelectTrack = onSelectTrack,
        onPlayTracks = onPlayTracks,
        onToggleFavorite = onToggleFavorite,
        onSearchChange = onSearchChange,
        onCategoryChange = onCategoryChange,
        onSortChange = onSortChange,
        onOpenDrillDown = onOpenDrillDown,
        onCloseDrillDown = onCloseDrillDown,
        onImportFiles = onImportFiles,
        onAddFolder = onAddFolder,
        onScanDevice = onScanDevice,
        onRescanFolders = onRescanFolders,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onAddTrackToPlaylist = onAddTrackToPlaylist,
        onRemoveTrackFromPlaylist = onRemoveTrackFromPlaylist,
        onCreatePlaylist = onCreatePlaylist,
        onRenamePlaylist = onRenamePlaylist,
        onDeletePlaylist = onDeletePlaylist,
        onPlayPlaylist = onPlayPlaylist,
        onRemoveTrack = onRemoveTrack,
        onOpenSettings = onOpenSettings,
        onImportM3u = onImportM3u,
        onExportPlaylistM3u = onExportPlaylistM3u,
        onStartRadio = onStartRadio,
        onLessLikeThis = onLessLikeThis,
        scanStateFlow = viewModel.scanState,
        searchFocusNonce = searchFocusNonce,
        isActiveTab = isActiveTab,
        onSetQueueSource = onSetQueueSource
    )
}

@Composable
private fun DiscoverTabHost(
    viewModel: PlayerViewModel,
    currentTrackId: String?,
    currentTrackTitle: String,
    isPlaying: Boolean,
    artworkShape: ExpressiveArtworkShape,
    onSelectTrackFromSection: (Track, StableList<Track>) -> Unit,
    onPlayTracksFromLibrary: (List<Track>, Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit,
    onAddFolder: () -> Unit,
    onImportFiles: () -> Unit,
    onGenerateSmartPlaylist: (String?, Boolean) -> Unit,
    onGenerateTunedSmartPlaylist: (String?, Boolean, String?, Float) -> Unit,
    onSaveRecapImage: (() -> Unit)? = null
) {
    val discoverState by viewModel.discoverState.collectAsStateWithLifecycle()
    val isSavingRecap by viewModel.isSavingRecapState.collectAsStateWithLifecycle()
    val onPlaySection = remember(onPlayTracksFromLibrary) {
        { tracks: StableList<Track> -> onPlayTracksFromLibrary(tracks, false) }
    }
    val onRefreshDiscover = remember(viewModel) { viewModel::refreshDiscoverFeed }
    val onRefreshRoutineMix = remember(viewModel) {
        { mix: com.example.data.intelligence.RoutineMix -> viewModel.refreshRoutineMix(mix.type.id) }
    }
    val onSaveMixAsPlaylist = remember(viewModel) { viewModel::saveSmartPlaylist }
    val onUpdateTuneConfig = remember(viewModel) { viewModel::updateDiscoverTuneConfig }
    val onResetTuneConfig = remember(viewModel) { viewModel::resetDiscoverTuneConfig }
    val onSaveRecapForPeriod = remember(viewModel) { viewModel::saveRecapImage }
    val onStartRadio = remember(viewModel) { viewModel::startSongRadio }
    val onLessLikeThis = remember(viewModel) { viewModel::markLessLikeThis }
    val onPlayNext = remember(viewModel) { viewModel::playNext }
    val onAddToQueue = remember(viewModel) { viewModel::addToQueue }
    val onSetQueueSource = remember(viewModel) { viewModel::setQueueSourceLabel }

    DiscoverScreen(
        uiState = discoverState,
        currentTrackId = currentTrackId,
        isPlaying = isPlaying,
        artworkShape = artworkShape,
        onSelectTrackFromSection = onSelectTrackFromSection,
        onPlaySection = onPlaySection,
        onRefreshDiscover = onRefreshDiscover,
        onOpenSettings = onOpenSettings,
        onAddFolder = onAddFolder,
        onImportFiles = onImportFiles,
        onSaveMixAsPlaylist = onSaveMixAsPlaylist,
        smartPlaylistFlow = viewModel.smartPlaylistState,
        currentTrackTitle = currentTrackTitle,
        onGenerateSmartPlaylist = onGenerateSmartPlaylist,
        onUpdateTuneConfig = onUpdateTuneConfig,
        onResetTuneConfig = onResetTuneConfig,
        onGenerateTunedSmartPlaylist = onGenerateTunedSmartPlaylist,
        onOpenSearch = onOpenSearch,
        onSaveRecapImage = onSaveRecapImage,
        onSaveRecapForPeriod = onSaveRecapForPeriod,
        isSavingRecap = isSavingRecap,
        onStartRadio = onStartRadio,
        onLessLikeThis = onLessLikeThis,
        onPlayNext = onPlayNext,
        onAddToQueue = onAddToQueue,
        onRefreshRoutineMix = onRefreshRoutineMix,
        onSetQueueSource = onSetQueueSource
    )
}

@Composable
private fun SettingsTabHost(
    viewModel: PlayerViewModel,
    themePrefs: com.example.data.ThemePreferences,
    currentTrack: Track?,
    isPlaying: Boolean,
    onCloseSettings: () -> Unit,
    onAddFolder: () -> Unit
) {
    val audioSettings by viewModel.audioSettingsState.collectAsStateWithLifecycle()
    val savedFolders by viewModel.savedFoldersState.collectAsStateWithLifecycle()
    val minDurationSec by viewModel.minTrackDurationSecState.collectAsStateWithLifecycle()
    val scanAllFolders by viewModel.scanAllFoldersState.collectAsStateWithLifecycle()
    val discoveryBalance by viewModel.discoveryBalanceState.collectAsStateWithLifecycle()
    val suppressedTracks by viewModel.suppressedTracksState.collectAsStateWithLifecycle()
    val pauseListeningHistory by viewModel.pauseListeningHistoryState.collectAsStateWithLifecycle()
    val displayName by viewModel.displayNameState.collectAsStateWithLifecycle()
    SettingsScreen(
        themePrefs = themePrefs,
        audioSettings = audioSettings,
        savedFolders = savedFolders,
        minTrackDurationSec = minDurationSec,
        currentTrack = currentTrack,
        isPlaying = isPlaying,
        onBack = onCloseSettings,
        onSelectPalette = viewModel::setPalette,
        onSelectAppearance = viewModel::setAppearanceMode,
        onSelectArtworkShape = viewModel::setArtworkShape,
        onToggleWavyScrubber = viewModel::setWavyScrubberEnabled,
        onToggleAmbientAura = viewModel::setAmbientAuraEnabled,
        onTogglePerformanceMode = viewModel::setPerformanceModeEnabled,
        onToggleArtworkColors = viewModel::setArtworkColorsEnabled,
        onToggleBlurEffects = viewModel::setBlurEffectsEnabled,
        onAddFolder = onAddFolder,
        onRemoveFolder = viewModel::removeSavedFolder,
        onRescanFolders = viewModel::rescanSavedFolders,
        onSelectMinTrackDurationSec = viewModel::setMinTrackDurationSec,
        onToggleGaplessPlayback = viewModel::setGaplessPlaybackEnabled,
        onChangeCrossfadeSec = viewModel::setCrossfadeDurationSec,
        onTogglePauseOnHeadphoneDisconnect = viewModel::setPauseOnHeadphoneDisconnect,
        onSelectAudioFocusBehavior = viewModel::setAudioFocusBehavior,
        onToggleAcousticEnhance = viewModel::setAcousticEnhanceEnabled,
        scanAllFolders = scanAllFolders,
        onToggleScanAllFolders = viewModel::setScanAllFoldersEnabled,
        discoveryBalance = discoveryBalance,
        onChangeDiscoveryBalance = viewModel::setDiscoveryBalance,
        suppressedTracks = suppressedTracks,
        onRestoreSuppressedTrack = viewModel::restoreSuppressedTrack,
        pauseListeningHistory = pauseListeningHistory,
        onTogglePauseListeningHistory = viewModel::setPauseListeningHistoryEnabled,
        onRefreshMixesNow = viewModel::refreshDiscoverMixesFromSettings,
        onResetListeningHistory = viewModel::resetListeningHistory,
        displayName = displayName,
        onChangeDisplayName = viewModel::setDisplayName
    )
}

/**
 * Truly floating bottom overlay combining a lightweight zero-blur vertical gradient scrim
 * with the floating mini-player pill (consistently visible across Home, Library, and Discover
 * whenever a track is loaded) and the expanding floating navigation dock.
 */
@Composable
internal fun FloatingBottomDockOverlay(
    activeTab: CadenceTab,
    currentTrack: Track?,
    isPlaying: Boolean,
    artworkShape: ExpressiveArtworkShape,
    onSelectTab: (CadenceTab) -> Unit,
    onExpandMiniPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit = {},
    progressFlow: StateFlow<PlaybackProgress>? = null,
    artworkColorsEnabled: Boolean = false,
    darkTheme: Boolean = false,
    sharedArtworkModifier: Modifier = Modifier,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val bg = MaterialTheme.colorScheme.background
    val scrimBrush = remember(bg) {
        Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                bg.copy(alpha = 0.92f),
                bg
            )
        )
    }
    val navState = remember(activeTab) { FloatingNavBarState(activeTab) }
    val showMiniPlayer = currentTrack != null

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(scrimBrush)
            .navigationBarsPadding()
            .padding(top = 28.dp, bottom = 10.dp)
            .testTag("floating_bottom_overlay")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = CadenceSpacing.screenHorizontal),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (performanceMode) {
                if (currentTrack != null) {
                    FloatingMiniPlayerPill(
                        track = currentTrack,
                        isPlaying = isPlaying,
                        artworkShape = artworkShape,
                        onExpand = onExpandMiniPlayer,
                        onTogglePlayPause = onTogglePlayPause,
                        onNext = onNext,
                        onPrevious = onPrevious,
                        progressFlow = progressFlow,
                        artworkColorsEnabled = artworkColorsEnabled,
                        darkTheme = darkTheme,
                        sharedArtworkModifier = sharedArtworkModifier
                    )
                }
            } else {
                AnimatedVisibility(
                    visible = showMiniPlayer,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut()
                ) {
                    if (currentTrack != null) {
                        FloatingMiniPlayerPill(
                            track = currentTrack,
                            isPlaying = isPlaying,
                            artworkShape = artworkShape,
                            onExpand = onExpandMiniPlayer,
                            onTogglePlayPause = onTogglePlayPause,
                            onNext = onNext,
                            onPrevious = onPrevious,
                            progressFlow = progressFlow,
                            artworkColorsEnabled = artworkColorsEnabled,
                            darkTheme = darkTheme,
                            sharedArtworkModifier = sharedArtworkModifier
                        )
                    }
                }
            }

            FloatingExpressiveNavDock(
                navState = navState,
                onSelectTab = onSelectTab
            )
        }
    }
}

private enum class MiniPlayerDragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL
}

@Composable
internal fun FloatingMiniPlayerPill(
    track: Track,
    isPlaying: Boolean,
    artworkShape: ExpressiveArtworkShape,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit = {},
    progressFlow: StateFlow<PlaybackProgress>? = null,
    artworkColorsEnabled: Boolean = false,
    darkTheme: Boolean = false,
    sharedArtworkModifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val horizontalDragOffset = remember { Animatable(0f) }

    val density = LocalDensity.current
    val horizontalSkipThresholdPx = with(density) { 52.dp.toPx() }
    val maxDragFeedbackPx = with(density) { 64.dp.toPx() }
    val verticalExpandThresholdPx = with(density) { 36.dp.toPx() }

    val latestOnExpand by rememberUpdatedState(onExpand)
    val latestOnNext by rememberUpdatedState(onNext)
    val latestOnPrevious by rememberUpdatedState(onPrevious)
    val latestPerfMode by rememberUpdatedState(performanceMode)

    val bg = MaterialTheme.colorScheme.background
    val baseScheme = MaterialTheme.colorScheme
    val miniColors = rememberMiniPlayerArtworkColors(
        artworkUri = track.artworkPath,
        darkTheme = darkTheme,
        enabled = artworkColorsEnabled,
        baseScheme = baseScheme
    )
    val blurMode = resolveBlurRenderMode(
        blurEnabled = LocalBlurEffectsEnabled.current,
        performanceMode = performanceMode
    )
    val targetPillBg = resolveUnifiedGlassSurfaceColor(
        surfaceContainerHigh = if (miniColors.isTinted) miniColors.containerTint else baseScheme.surfaceContainerHigh,
        primary = if (miniColors.isTinted) miniColors.accentWash else baseScheme.primary,
        background = bg,
        mode = blurMode
    )
    val targetPillBorder = if (miniColors.isTinted) {
        miniColors.borderColor.opaqueOver(bg, 0.85f)
    } else {
        resolveUnifiedGlassBorderColor(baseScheme)
    }
    val pillBg = if (performanceMode || !artworkColorsEnabled) {
        targetPillBg
    } else {
        animateColorAsState(
            targetValue = targetPillBg,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "mini_player_tint_bg"
        ).value
    }
    val pillBorder = if (performanceMode || !artworkColorsEnabled) {
        targetPillBorder
    } else {
        animateColorAsState(
            targetValue = targetPillBorder,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "mini_player_tint_border"
        ).value
    }
    val resolvedProgressColor = if (performanceMode || !artworkColorsEnabled) {
        miniColors.progressColor
    } else {
        animateColorAsState(
            targetValue = miniColors.progressColor,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "mini_player_progress_color"
        ).value
    }

    Surface(
        onClick = onExpand,
        shape = CircleShape,
        color = pillBg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(CadenceBorders.width, pillBorder),
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp)
            .testTag("mini_player_pill")
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Dedicated gesture target covering artwork & track metadata so 48dp buttons remain unobstructed
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .graphicsLayer {
                            translationX = horizontalDragOffset.value
                        }
                        .pointerInput(
                            horizontalSkipThresholdPx,
                            maxDragFeedbackPx,
                            verticalExpandThresholdPx
                        ) {
                            var axis = MiniPlayerDragAxis.NONE
                            var totalX = 0f
                            var totalY = 0f
                            var hapticFired = false

                            detectDragGestures(
                                onDragStart = {
                                    axis = MiniPlayerDragAxis.NONE
                                    totalX = 0f
                                    totalY = 0f
                                    hapticFired = false
                                },
                                onDrag = { change, dragAmount ->
                                    totalX += dragAmount.x
                                    totalY += dragAmount.y
                                    if (axis == MiniPlayerDragAxis.NONE && (abs(totalX) > 6f || abs(totalY) > 6f)) {
                                        axis = if (abs(totalX) >= abs(totalY)) {
                                            MiniPlayerDragAxis.HORIZONTAL
                                        } else {
                                            MiniPlayerDragAxis.VERTICAL
                                        }
                                    }

                                    when (axis) {
                                        MiniPlayerDragAxis.HORIZONTAL -> {
                                            change.consume()
                                            val visualOffset = (totalX * 0.65f)
                                                .coerceIn(-maxDragFeedbackPx, maxDragFeedbackPx)
                                            coroutineScope.launch {
                                                horizontalDragOffset.snapTo(visualOffset)
                                            }
                                            if (!hapticFired && abs(totalX) >= horizontalSkipThresholdPx) {
                                                hapticFired = true
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            }
                                        }

                                        MiniPlayerDragAxis.VERTICAL -> {
                                            if (totalY < 0f) {
                                                change.consume()
                                                if (!hapticFired && -totalY >= verticalExpandThresholdPx) {
                                                    hapticFired = true
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                }
                                            }
                                        }

                                        MiniPlayerDragAxis.NONE -> Unit
                                    }
                                },
                                onDragEnd = {
                                    when (axis) {
                                        MiniPlayerDragAxis.HORIZONTAL -> {
                                            if (totalX <= -horizontalSkipThresholdPx) {
                                                latestOnNext()
                                            } else if (totalX >= horizontalSkipThresholdPx) {
                                                latestOnPrevious()
                                            }
                                            coroutineScope.launch {
                                                if (latestPerfMode) {
                                                    horizontalDragOffset.snapTo(0f)
                                                } else {
                                                    horizontalDragOffset.animateTo(
                                                        targetValue = 0f,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioMediumBouncy,
                                                            stiffness = Spring.StiffnessMedium
                                                        )
                                                    )
                                                }
                                            }
                                        }

                                        MiniPlayerDragAxis.VERTICAL -> {
                                            if (-totalY >= verticalExpandThresholdPx) {
                                                latestOnExpand()
                                            }
                                        }

                                        MiniPlayerDragAxis.NONE -> Unit
                                    }
                                },
                                onDragCancel = {
                                    coroutineScope.launch {
                                        if (latestPerfMode) {
                                            horizontalDragOffset.snapTo(0f)
                                        } else {
                                            horizontalDragOffset.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = Spring.StiffnessMedium
                                                )
                                            )
                                        }
                                    }
                                }
                            )
                        }
                        .testTag("mini_player_gesture_body"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExpressiveArtworkFrame(
                        track = track,
                        artworkShape = artworkShape,
                        isPlaying = isPlaying,
                        animateScale = false,
                        decodeSizePx = FAST_THUMBNAIL_DECODE_PX,
                        shapeOverride = CadenceShapes.thumbnail,
                        showHairlineBorder = true,
                        modifier = Modifier
                            .size(44.dp)
                            .then(sharedArtworkModifier)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = miniColors.titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = miniColors.subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                FilledIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("mini_play_pause_button"),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = miniColors.playButtonContainer,
                        contentColor = miniColors.playButtonContent
                    )
                ) {
                    Icon(
                        imageVector = if (isPlaying) CadenceIcons.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(
                            if (isPlaying) R.string.action_pause else R.string.action_play
                        ),
                        modifier = Modifier.size(22.dp)
                    )
                }
                IconButton(
                    onClick = onNext,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("mini_next_button")
                ) {
                    Icon(
                        imageVector = CadenceIcons.SkipNext,
                        contentDescription = stringResource(R.string.action_next),
                        tint = miniColors.subtitleColor
                    )
                }
            }

            if (progressFlow != null) {
                MiniPlayerProgressIndicator(
                    progressFlow = progressFlow,
                    fallbackDurationMs = track.durationMs,
                    activeColor = resolvedProgressColor,
                    trackColor = miniColors.progressTrackColor,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp)
                        .height(2.dp)
                )
            }
        }
    }
}

/**
 * Isolated draw-phase 2.dp hairline progress bar flush along the bottom edge of [FloatingMiniPlayerPill].
 * Collects [progressFlow] strictly inside this tiny leaf and reads state inside Canvas draw phase,
 * guaranteeing 0 recompositions of [FloatingMiniPlayerPill], [FloatingBottomDockOverlay], or [FloatingExpressiveNavDock].
 */
@Composable
private fun MiniPlayerProgressIndicator(
    progressFlow: StateFlow<PlaybackProgress>,
    fallbackDurationMs: Long,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
    modifier: Modifier = Modifier
) {
    val progressState = progressFlow.collectAsStateWithLifecycle()
    val currentProgress = progressState.value
    val semanticsDur = currentProgress.durationMs.takeIf { it > 0L } ?: fallbackDurationMs.coerceAtLeast(1L)
    val semanticsFraction = (currentProgress.positionMs.coerceIn(0L, semanticsDur).toFloat() / semanticsDur.toFloat()).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(semanticsFraction, 0f..1f)
            }
            .testTag("mini_player_progress_bar")
    ) {
        val progress = progressState.value
        val dur = progress.durationMs.takeIf { it > 0L } ?: fallbackDurationMs.coerceAtLeast(1L)
        val fraction = (progress.positionMs.coerceIn(0L, dur).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        val y = size.height / 2f
        drawLine(
            color = trackColor,
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = size.height,
            cap = StrokeCap.Butt
        )
        val fillEnd = size.width * fraction
        if (fillEnd > 0f) {
            drawLine(
                color = activeColor,
                start = Offset(0f, y),
                end = Offset(fillEnd, y),
                strokeWidth = size.height,
                cap = StrokeCap.Round
            )
        }
    }
}

private val NavPillExpandSpringSpec = spring<IntSize>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow
)

private val NavPillColorSpringSpec = spring<Color>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow
)

/**
 * Google Photos-inspired expanding floating bottom navigation dock:
 * - Isolated with [@Immutable] [FloatingNavBarState] and stable tab callbacks so heavy screen
 *   recompositions never stall tab transitions.
 * - Uses a single unified spring spec inside [AnimatedVisibility] (zero competing nested
 *   `animateContentSize` modifiers) and pre-blended [Color.opaqueOver] colors with
 *   [animateColorAsState] and 0dp shadow elevation for stutter-free 60fps pill transitions.
 */
@Composable
internal fun FloatingExpressiveNavDock(
    activeTab: CadenceTab,
    onSelectTab: (CadenceTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val navState = remember(activeTab) { FloatingNavBarState(activeTab) }
    FloatingExpressiveNavDock(
        navState = navState,
        onSelectTab = onSelectTab,
        modifier = modifier
    )
}

@Composable
internal fun FloatingExpressiveNavDock(
    navState: FloatingNavBarState,
    onSelectTab: (CadenceTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    val blurMode = resolveBlurRenderMode(
        blurEnabled = LocalBlurEffectsEnabled.current,
        performanceMode = performanceMode
    )
    val colorScheme = MaterialTheme.colorScheme
    val bg = colorScheme.background
    val dockBg = resolveUnifiedGlassSurfaceColor(
        surfaceContainerHigh = colorScheme.surfaceContainerHigh,
        primary = colorScheme.primary,
        background = bg,
        mode = blurMode
    )
    val dockBorder = resolveUnifiedGlassBorderColor(colorScheme)
    val activePillBg = colorScheme.primaryContainer.opaqueOver(dockBg, 1f)
    val inactivePillBg = colorScheme.surfaceContainer.opaqueOver(dockBg, 0.82f)
    val activeContentColor = colorScheme.onPrimaryContainer
    val inactiveContentColor = colorScheme.onSurfaceVariant

    Surface(
        shape = CircleShape,
        color = dockBg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(CadenceBorders.width, dockBorder),
        modifier = modifier
            .wrapContentWidth()
            .testTag("floating_nav_dock")
    ) {
        Box {
            Row(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CadenceTab.entries.forEach { tab ->
                    val selected = tab == navState.activeTab
                    val onPickTab = remember(tab, onSelectTab) { { onSelectTab(tab) } }
                    FloatingNavTabPill(
                        tab = tab,
                        selected = selected,
                        activePillBg = activePillBg,
                        inactivePillBg = inactivePillBg,
                        activeContentColor = activeContentColor,
                        inactiveContentColor = inactiveContentColor,
                        onClick = onPickTab
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingNavTabPill(
    tab: CadenceTab,
    selected: Boolean,
    activePillBg: Color,
    inactivePillBg: Color,
    activeContentColor: Color,
    inactiveContentColor: Color,
    onClick: () -> Unit
) {
    val performanceMode = LocalPerformanceMode.current
    val tabLabel = stringResource(tab.labelRes)

    val containerColor = if (performanceMode) {
        if (selected) activePillBg else inactivePillBg
    } else {
        animateColorAsState(
            targetValue = if (selected) activePillBg else inactivePillBg,
            animationSpec = NavPillColorSpringSpec,
            label = "nav_pill_bg_${tab.route}"
        ).value
    }

    val contentColor = if (performanceMode) {
        if (selected) activeContentColor else inactiveContentColor
    } else {
        animateColorAsState(
            targetValue = if (selected) activeContentColor else inactiveContentColor,
            animationSpec = NavPillColorSpringSpec,
            label = "nav_pill_fg_${tab.route}"
        ).value
    }

    Row(
        modifier = Modifier
            .height(50.dp)
            .widthIn(min = 50.dp)
            .clip(CircleShape)
            .background(color = containerColor, shape = CircleShape)
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick
            )
            .semantics(mergeDescendants = true) {
                if (!selected) {
                    contentDescription = tabLabel
                }
            }
            .padding(horizontal = 14.dp)
            .testTag("nav_${tab.route}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(22.dp)
        )
        if (performanceMode) {
            if (selected) {
                Text(
                    text = tabLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .padding(start = 8.dp, end = 4.dp)
                        .testTag("nav_label_${tab.route}")
                )
            }
        } else {
            AnimatedVisibility(
                visible = selected,
                enter = fadeIn(
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                ) + expandHorizontally(
                    animationSpec = NavPillExpandSpringSpec,
                    expandFrom = Alignment.Start
                ),
                exit = fadeOut(
                    animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing)
                ) + shrinkHorizontally(
                    animationSpec = NavPillExpandSpringSpec,
                    shrinkTowards = Alignment.Start
                )
            ) {
                Text(
                    text = tabLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier
                        .padding(start = 8.dp, end = 4.dp)
                        .testTag("nav_label_${tab.route}")
                )
            }
        }
    }
}

@Composable
private fun CadenceSnackbarObserver(
    snackbarFlow: StateFlow<String?>,
    undoSnackbarFlow: StateFlow<UndoSnackbarEvent?>,
    snackbarHostState: SnackbarHostState,
    onShown: () -> Unit,
    onUndoShown: () -> Unit
) {
    val message by snackbarFlow.collectAsStateWithLifecycle()
    val undoEvent by undoSnackbarFlow.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            onShown()
        }
    }
    LaunchedEffect(undoEvent?.id) {
        undoEvent?.let { event ->
            val result = snackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = event.actionLabel,
                duration = SnackbarDuration.Short
            )
            onUndoShown()
            if (result == SnackbarResult.ActionPerformed) {
                event.onUndo()
            }
        }
    }
}

/**
 * Isolated scanning gate so progress ticks never recompose [CadenceApp] or the [Scaffold].
 * While a folder/device scan is active, detaches the live Library/NowPlaying tree completely
 * and renders [FullScreenScanningView] until the Room batch inserts finish cleanly.
 */
@Composable
private fun CadenceScanGate(
    scanStateFlow: StateFlow<ScanState>,
    artworkShape: ExpressiveArtworkShape,
    content: @Composable () -> Unit
) {
    val isScanningFlow = remember(scanStateFlow) {
        scanStateFlow.map { it.isScanning }.distinctUntilChanged()
    }
    val isScanning by isScanningFlow.collectAsStateWithLifecycle(initialValue = scanStateFlow.value.isScanning)
    var dismissedToBackground by remember { mutableStateOf(false) }
    LaunchedEffect(isScanning) {
        if (!isScanning) dismissedToBackground = false
    }
    val showFullScreenScan = isScanning && !dismissedToBackground
    val performanceMode = LocalPerformanceMode.current

    if (performanceMode) {
        if (showFullScreenScan) {
            FullScreenScanningHost(
                scanStateFlow = scanStateFlow,
                artworkShape = artworkShape,
                onContinueInBackground = { dismissedToBackground = true }
            )
        } else {
            content()
        }
    } else {
        AnimatedContent(
            targetState = showFullScreenScan,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "cadence_scan_gate"
        ) { scanning ->
            if (scanning) {
                FullScreenScanningHost(
                    scanStateFlow = scanStateFlow,
                    artworkShape = artworkShape,
                    onContinueInBackground = { dismissedToBackground = true }
                )
            } else {
                content()
            }
        }
    }
}

@Composable
private fun FullScreenScanningHost(
    scanStateFlow: StateFlow<ScanState>,
    artworkShape: ExpressiveArtworkShape,
    onContinueInBackground: (() -> Unit)? = null
) {
    val scanState by scanStateFlow.collectAsStateWithLifecycle()
    FullScreenScanningView(
        scanState = scanState,
        artworkShape = artworkShape,
        onContinueInBackground = onContinueInBackground
    )
}

@Composable
internal fun FullScreenScanningView(
    scanState: ScanState,
    artworkShape: ExpressiveArtworkShape,
    onContinueInBackground: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val performanceMode = LocalPerformanceMode.current
    BackHandler(enabled = true) {
        onContinueInBackground?.invoke()
    }

    val pulseScale = if (performanceMode) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "scan_emblem_pulse")
        transition.animateFloat(
            initialValue = 0.96f,
            targetValue = 1.04f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = AnimRepeatMode.Reverse
            ),
            label = "scan_scale"
        ).value
    }

    val counterText = when {
        scanState.totalCount > 0 ->
            "${scanState.scannedCount} / ${scanState.totalCount} files · ${scanState.addedCount} added"
        scanState.scannedCount > 0 ->
            "${scanState.scannedCount} scanned · ${scanState.addedCount} added"
        else -> stringResource(R.string.scanning_discovering)
    }

    val detailText = when {
        scanState.currentFileName.isNotBlank() -> scanState.currentFileName
        scanState.statusLabel.isNotBlank() -> scanState.statusLabel
        else -> stringResource(R.string.scanning_library_subtitle)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp)
            .testTag("full_screen_scanning_view"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 380.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                shape = artworkShape.toComposeShape(),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .size(116.dp)
                    .let { if (pulseScale != 1f) it.scale(pulseScale) else it }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (scanState.currentFolderName.isNotBlank()) {
                            CadenceIcons.FolderOpen
                        } else {
                            CadenceIcons.LibraryMusic
                        },
                        contentDescription = null,
                        modifier = Modifier.size(48.dp)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Text(
                text = stringResource(R.string.scanning_library_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )

            if (scanState.currentFolderName.isNotBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.testTag("scanning_folder_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = CadenceIcons.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = scanState.currentFolderName,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(4.dp))

            val progress = scanState.progressFraction
            ExpressiveWavyScanProgressIndicator(
                progress = progress,
                performanceMode = performanceMode,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .testTag("scanning_progress_bar")
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = counterText,
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("scanning_counter_text")
                )
                if (progress != null) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {}
                            .testTag("scanning_percent_badge")
                    ) {
                        Text(
                            text = "${(progress.coerceIn(0f, 1f) * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            Text(
                text = detailText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scanning_detail_text")
            )

            if (onContinueInBackground != null) {
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = onContinueInBackground,
                    shape = CircleShape,
                    modifier = Modifier
                        .height(CadenceSpacing.minTouchTarget)
                        .testTag("scanning_background_button")
                ) {
                    Text(
                        text = stringResource(R.string.scanning_continue_background),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/**
 * Material 3 Expressive animated sinusoidal wavy progress indicator for startup & folder scans.
 * Draws the `primary` travelling sine wave over the `surfaceContainerHighest` track directly in
 * the Canvas draw phase so frame ticks never trigger Compose relayout or recomposition.
 */
@Composable
internal fun ExpressiveWavyScanProgressIndicator(
    progress: Float?,
    performanceMode: Boolean,
    modifier: Modifier = Modifier
) {
    val waveColor = MaterialTheme.colorScheme.primary
    val waveHaloColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.20f)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    val animatedProgress by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "scan_wavy_progress"
    )

    val phaseState = if (performanceMode) {
        remember { mutableFloatStateOf(0f) }
    } else {
        val transition = rememberInfiniteTransition(label = "scan_wavy_phase")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_150, easing = LinearEasing),
                repeatMode = AnimRepeatMode.Restart
            ),
            label = "scan_wave_phase_rad"
        )
    }

    val indeterminateSweepState = if (progress == null && !performanceMode) {
        val transition = rememberInfiniteTransition(label = "scan_wavy_indeterminate")
        transition.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_450, easing = FastOutSlowInEasing),
                repeatMode = AnimRepeatMode.Restart
            ),
            label = "scan_wave_indeterminate_head"
        )
    } else {
        null
    }

    val wavePath = remember { Path() }

    Canvas(
        modifier = modifier.semantics {
            progressBarRangeInfo = if (progress != null) {
                ProgressBarRangeInfo(progress.coerceIn(0f, 1f), 0f..1f)
            } else {
                ProgressBarRangeInfo.Indeterminate
            }
        }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val strokePx = 4.dp.toPx()
        val padX = strokePx * 0.6f
        val usableW = (w - padX * 2f).coerceAtLeast(1f)
        val centerY = h * 0.5f
        val amplitude = ((h - strokePx * 2f) * 0.36f).coerceIn(2.dp.toPx(), 4.5.dp.toPx())
        val wavelength = 24.dp.toPx().coerceAtLeast(12f)
        val gapPx = 5.dp.toPx()
        val phase = phaseState.value

        val segStart: Float
        val segEnd: Float
        if (progress != null) {
            segStart = padX
            segEnd = padX + (usableW * animatedProgress)
        } else {
            val headFrac = indeterminateSweepState?.value ?: 0.3f
            val tailFrac = (headFrac + 0.38f).coerceAtMost(1f)
            segStart = padX + (usableW * headFrac.coerceAtLeast(0f))
            segEnd = padX + (usableW * tailFrac.coerceAtLeast(0f))
        }

        // Draw unplayed flat track segments cleanly around the active wave segment
        if (progress != null) {
            val trackStart = (segEnd + gapPx).coerceAtLeast(padX)
            if (trackStart < w - padX) {
                drawLine(
                    color = trackColor,
                    start = Offset(trackStart, centerY),
                    end = Offset(w - padX, centerY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
            }
        } else {
            drawLine(
                color = trackColor,
                start = Offset(padX, centerY),
                end = Offset(w - padX, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        // Draw active animated sinusoidal wave segment
        val activeSpan = segEnd - segStart
        if (activeSpan > 2f) {
            wavePath.reset()
            val stepPx = 2.dp.toPx().coerceAtLeast(2f)
            var x = segStart
            var first = true
            while (x <= segEnd) {
                // Smooth edge taper so wave endpoints join cleanly without harsh vertical jumps
                val distFromEdge = minOf(x - segStart, segEnd - x)
                val taper = (distFromEdge / (6.dp.toPx())).coerceIn(0f, 1f)
                val angle = ((x - padX) / wavelength) * (2.0 * PI).toFloat() - phase
                val y = centerY + (sin(angle.toDouble()).toFloat() * amplitude * taper)
                if (first) {
                    wavePath.moveTo(x, y)
                    first = false
                } else {
                    wavePath.lineTo(x, y)
                }
                if (x == segEnd) break
                x = (x + stepPx).coerceAtMost(segEnd)
            }

            if (!performanceMode) {
                drawPath(
                    path = wavePath,
                    color = waveHaloColor,
                    style = Stroke(width = strokePx * 1.9f, cap = StrokeCap.Round)
                )
            }
            drawPath(
                path = wavePath,
                color = waveColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
    }
}
