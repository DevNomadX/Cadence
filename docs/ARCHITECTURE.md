# Cadence — Architectural & Codebase Breakdown

> **Analysis Basis:** Grounded strictly in the `app/src/main` Kotlin/Compose codebase (80 source files), `app/build.gradle.kts`, `gradle/libs.versions.toml`, `AndroidManifest.xml`, `proguard-rules.pro`, `app/schemas/`, and `res/values/strings.xml`. Partially wired scaffolding and code-level ambiguities are tagged `[Partial]` or `[Inferred]`.

---

## 1. Executive Summary & Tech Stack Overview

**Cadence** (`com.aistudio.cadence.m3expk`, `v1.5.1` target release; `app/build.gradle.kts` currently declares `versionCode = 3` / `versionName = "1.5.0"`) is a strictly **offline-first, privacy-focused Android local music player** built with **Jetpack Compose** and **Media3/ExoPlayer**, styled around a **Material 3 Expressive** aesthetic (custom geometric artwork shapes, wavy scrubbers, dynamic/curated color palettes, and editorial typography).

Instead of relying on cloud backends, analytics, or bundled ML runtimes, Cadence removes the `INTERNET` permission at manifest-merge time and implements local discovery, routine mixes, audio-format inspection, word-synced ELRC lyrics parsing, and song language categorization in pure Kotlin. It also heavily targets **budget and low-RAM Android devices** via R8 shrinking in both build types, a custom icon object replacing `material-icons-extended`, Structure-of-Arrays (SoA) scoring math, alpha-free color pre-blending, and an automatic/manual Performance Mode.

### Architectural Pattern
- **Single-Activity MVVM with manual DI:** `MainActivity` hosts `CadenceApp.kt`, backed by a single `PlayerViewModel` (`AndroidViewModel`) exposing immutable `StateFlow` streams collected via `collectAsStateWithLifecycle()`.
- **Manual repositories (no Hilt/Dagger):** `PreferencesRepository`, `LibraryRepository`, and `RecommendationSnapshotRepository` sit directly between `PlayerViewModel` and Room/DataStore.
- **Custom state-based navigation (no Navigation Compose):** Persistent tab state is preserved with `PersistentTabHost` and `rememberSaveableStateHolder`, while overlays, sub-views, and drill-downs unwind through LIFO `BackHandler` chains.
- **Background media engine:** `CadencePlaybackService` (`MediaSessionService`) wraps `ExoPlayer`, decoupled from the UI through `PlaybackController` and a split `PlaybackState` / `PlaybackProgress` model to prevent 60 FPS scrubber updates from recomposing full screens.

### Tech Stack & Build Configuration

| Layer | Technology / Version | Notes |
| --- | --- | --- |
| **Package / Namespace** | `com.aistudio.cadence.m3expk` / `com.example` | `v1.5.1` target release (`build.gradle.kts` currently `versionCode = 3`, `versionName = "1.5.0"`) |
| **SDK & JVM** | `minSdk 24`, `targetSdk 36`, `compileSdk 36` (`minorApiLevel = 1`), Java 11 | `enableOnBackInvokedCallback="true"`, `supportsRtl="true"` |
| **Build Toolchain** | AGP `9.1.1`, Kotlin Compose `2.4.21`, KSP `2.3.5` | `secrets 2.0.1`, `google-services 4.5.0` (`MissingGoogleServicesStrategy.WARN`) |
| **UI** | Jetpack Compose BOM `2024.09.00` (Material 3) | Uses `material-icons-core` only; **no** `material-icons-extended` |
| **Playback** | AndroidX Media3 `1.6.1` (`exoplayer`, `session`, `common`) | 32-bit float PCM renderer + `DynamicsProcessing` / `Equalizer` |
| **Persistence** | Room `2.7.0` (KSP), DataStore Preferences `1.1.7` | Database schema v9 (`exportSchema = true`, schemas in `app/schemas/`) |
| **Media & Storage** | Coil `2.7.0`, DocumentFile `1.0.1` | Custom `512px` disk artwork cache + SAF fallback |
| **Core / Async** | AppCompat `1.7.0`, Activity Compose `1.10.1`, Core KTX `1.18.0`, Lifecycle `2.8.7`, Coroutines `1.10.2` | Structured concurrency across IO/Default/Main |
| **Testing** | JUnit `4.13.2`, Robolectric `4.16.1` (`NATIVE` graphicsMode) | Local JVM tests without emulator |
| **Minification & Compiler** | `isMinifyEnabled = true`, `isShrinkResources = true`, `isCrunchPngs = false` | Enabled in **both** `release` and `debug` (`debug` sets `isDebuggable = false`); Compose compiler disables `includeSourceInformation` and `includeTraceMarkers` |

### Strict Offline Manifest Posture (`AndroidManifest.xml`)
- **Removed permission:** `<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />`
- **Cleartext disabled:** `usesCleartextTraffic="false"`
- **Declared permissions:** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, `READ_MEDIA_AUDIO`, and `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`).
- **Backup & widget hardening:** `backup_rules.xml` and `data_extraction_rules.xml` exclude `cadence_widget_prefs.xml` and `files/cadence_artwork` from cloud backup and device transfer. Exported `CadencePlayerWidgetProvider` only accepts `APPWIDGET_UPDATE` via `<intent-filter>` (playback buttons use explicit `PendingIntent`s).

---

## 2. Complete UI/UX Breakdown

### Navigation & App Shell (`CadenceApp.kt`)
Cadence organizes the UI into **3 persistent tabs** (`CadenceTab`: `HOME`, `LIBRARY`, `DISCOVER`), **2 full-screen overlays** (`NowPlayingScreen`, `SettingsScreen` with nested sub-screens), a **3-step onboarding wizard** (`OnboardingScreen`), and a **blocking scan gate** (`CadenceScanGate` → `FullScreenScanningView`).

- **`FloatingBottomDockOverlay`:** Zero-blur vertical gradient scrim (`Transparent → background@0.92f → background`) anchoring two stacked floating components:
  1. **`FloatingMiniPlayerPill`** (`CircleShape`, max width `460.dp`): Dedicated drag gesture body (`MiniPlayerDragAxis`: horizontal drag `>= 52.dp` skips prev/next with haptic feedback & spring snap-back; upward drag `>= 36.dp` expands `NowPlayingScreen`). Houses a `48.dp` `FilledIconButton` play/pause, `48.dp` next button, and an isolated draw-phase `MiniPlayerProgressIndicator` (`2.dp` hairline `Canvas` bar, zero recompositions). In Performance Mode, `AnimatedVisibility` transitions are bypassed.
  2. **`FloatingExpressiveNavDock`**: Expanding floating pill dock driven by `@Immutable FloatingNavBarState`, a single unified spring spec inside `AnimatedVisibility`, `50.dp` pill height, and `0.dp` shadow elevation.
- **`CadenceScanGate` (`FullScreenScanningView`):** Detaches the live `Library`/`NowPlaying` composable tree during active scans to prevent concurrent layout/GC contention, swallows back presses (`BackHandler(enabled = true) {}`), and renders a pulsing shaped folder emblem, folder badge, `ExpressiveWavyScanProgressIndicator` (sinusoidal `Canvas` wave), `scanned / total · added` counter, percentage badge, and active filename.
- **`CadenceSnackbarObserver`:** Isolated leaf composable collecting `snackbarFlow` so snackbar updates do not recompose the shell.

---

### Screen-by-Screen Audit (All 12 Screen Files)

#### 1. Onboarding — `OnboardingScreen.kt` + `OnboardingStepComponents.kt`
Centered wizard (`maxWidth = 560.dp`) over `ambientAuraBackdrop` with a `BackHandler` stepping backwards through stages:
- **Step 1 (`OnboardingWelcomeStep`):** 12-lobe `ScallopedCircleShape` emblem, editorial headline/subtitle, and 3 hairline-separated feature rows (Privacy, Hi-Fi, Offline Mixes).
- **Step 2 (`OnboardingAppearanceStep`):** `OnboardingAppearanceSegmentedRow` (`System` / `Light` / `Dark`) plus a 2-column grid of all 10 live `OnboardingPaletteCard` swatches (showing live wallpaper colors on API 31+ for `DYNAMIC`).
- **Step 3 (`OnboardingLibrarySetupStep`):** Audio permission card (`READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE`), optional notification permission row (API 33+ `POST_NOTIFICATIONS`), and folder scope card (`Scan All Folders` vs `Pick Specific Folders` with removable `FlowRow` chips and SAF picker).

#### 2. Home — `HomeScreen.kt` + `HomeHeroSection.kt`
Scrollable editorial dashboard (`maxWidth = 720.dp`):
- **Header:** `formatHighlightedHomeGreeting()` (5 time-of-day buckets across 24 hours with the final word accented in `primary`), deterministic session-seeded subtitle (`formatHomeSubtitle()`), and `44.dp` Search and Settings circular buttons.
- **`HomeJumpBackInHeroCard`:** `28.dp` rounded split-row card using `primaryContainer.opaqueOver(surfaceContainer, 0.72f)`, optional `HI-FI` pill (when `isLosslessFormat || isHiRes`), title/artist, `80.dp` shaped artwork, isolated draw-phase `HomeHeroWavyProgressBar` (tap & drag seek), 1-second distinct `HomeHeroTimestampsRow`, and a `48.dp` squircle (`15.dp` radius) play/pause button.
- **Daily Picks (`home_daily_picks_shelf`):** Horizontal `LazyRow` of `136.dp` `HomeDailyPickTile` items (refreshed automatically by date; no manual refresh button).
- **Your Library 2×2 Bento Grid (`home_shortcuts_grid`):** `88.dp` tiles featuring distinct `44.dp` geometric badges: `ScallopedCircleShape` (Liked Songs), `SoftCloverShape` (Most Played), `SuperellipseSquircleShape` (Recently Added), and `CircleShape` (Shuffle All). Plays immediately if non-empty, otherwise jumps to the corresponding Library view.
- **Recently Played (`home_recent_shelf`):** Borderless `140.dp` `HomeGalleryRecentTile` cards (`RoundedCornerShape(24.dp)`).
- **Made for Your Mood (`home_mood_section`):** Conditional `232×144.dp` tonal gradient `HomeMoodCard` items with `drawBehind` decorative corner circles.

#### 3. Library — `LibraryScreen.kt` + `LibraryEditorialHub.kt`
Multi-level local catalog (`maxWidth = 720.dp`) with LIFO `BackHandler` stack (`drill-down → sub-view → main hub`):
- **Pinned Chrome:** `LibraryScrolledHeaderDivider` (visible past scroll offset `8px`), `IsolatedScanProgressBanner`, and `LibraryPersistentSearchBar` (local `rawSearchQuery` with `150ms` debounced ViewModel dispatch for 60 FPS typing, instant in-memory filtering via `derivedStateOf`). Auto-dismisses the keyboard on scroll and resets scroll to top on query/category/drill-down changes.
- **Main Hub (`OVERVIEW` / `SONGS`):**
  - `LibraryBentoHubGrid`: Favorites, Playlists, Albums, Artists, Folders, Recently Played, plus a full-width **Languages** card surfacing the top 3 language names. When searching, swaps to `LibrarySearchCollectionsStrip` (`LazyRow` of matching Playlists, Languages, Albums, and Artists chips).
  - `LibraryMoodFilterRow`: `FilterChip` bar (`All`, `Late Night`, `Acoustic`, `Soulful`, `Upbeat`, `Lossless`) persisted by String ID for R8 safety.
  - `LibrarySongsActionBar`: Track count pill, Shuffle, `+` Create Playlist, and Sort dropdown.
  - `LibraryTrackRow`: `48.dp` shaped artwork, live `AudioPulseBars`, compact `HI-FI` badge for `track.isHiFi`, favorite toggle, and overflow menu button.
- **Sub-Views (`FAVORITES`, `PLAYLISTS`, `ALBUMS`, `ARTISTS`, `FOLDERS`, `RECENT`, `MOST_PLAYED`, `GENRES`, `LANGUAGES`):** Rendered under `LibrarySubViewTopBar` with back button, contextual trailing action (`+` Playlist / Add Folder), and sort dropdown on `FAVORITES`. `LANGUAGES` uses `LanguageCollectionRow`, which composes a **dynamic 2×2 artwork collage** (`128px` decode) when ≥2 tracks have art, a single cover for 1, or a globe icon for 0.
- **Drill-Downs (`LibraryDrillDown`: `Album`, `Artist`, `Folder`, `Genre`, `Language`, `Playlist`):** `DrillDownPinnedHeader` (track count, total duration, Rename/Delete for `Playlist`), Play All / Shuffle All buttons, and track list.
- **Modals:** `ImportSourcesSheetContent`, `TrackActionsSheetContent`, `AddToPlaylistSheetContent`, `PlaylistNameDialog` (create/rename), and `TrackDetailsDialog`.

#### 4. Discover — `DiscoverScreen.kt` + `DiscoverEditorialSections.kt` + `DiscoverRecapComponents.kt`
Editorial offline recommendations screen (`maxWidth = 720.dp`):
- **Header:** `Discover` title with `44.dp` Search and Settings circular buttons.
- **Listening Recap (`DiscoverRecapHighlightCard`):** Prominent **Weekly** (*Last 7 days*) / **Monthly** (*Last 30 days*) recap card with segmented pill toggle computed from `play_events` via `MusicIntelligenceEngine.buildPeriodRecap(...)`. Tapping the card (or the Listening Insights sheet CTA) opens the unified `ListeningRecapPreviewSheet` with **Save Recap Image** (`1080×1350` PNG saved to `Pictures/Cadence`). *(Home stays playback-focused with no recap card.)*
- **For This Moment (`DiscoverForThisMomentShelf`):** `312.dp` `RoutineMix` cards showing `ACTIVE NOW` pill vs time-window label, shaped icon badge, clickable track count `>` (inspects mix inside Tune Mix), `76.dp` artwork, and equal-width Play Mix / Tune Mix pills.
- **Mood Playlists (`DiscoverMoodPlaylistsEditorialShelf`):** `132×132.dp` expressive tonal square tiles + `See All` pill opening the Smart Mix Tuner.
- **Made for You (`DiscoverMadeForYouSection`):** Featured Daily Mix card (`104.dp` art, top-artist subtitle, Tune pill with active-filter badge + Reset `×` button, overflow menu for Play All / Save / Refresh).
- **Smart Mix (`DiscoverSmartMixEditorialSection`):** `250.dp` wide compact mix cards (`56.dp` art, 3-tag mood/genre line computed via `deriveThreeMoodTags`, inline Play button) plus Tune & Play All header pills.
- **Listening Insights (`DiscoverListeningInsightsSection`):** 2×2 Bento grid computed via `MusicIntelligenceEngine.buildListeningInsights(...)` (Top Mood/Genre, Top Artist/Completed Plays, Listening Time/Track Count, Hi-Fi Library % / ratio) with an expand chevron launching `ListeningInsightsDetailSheetContent`.
- **Secondary Carousels (`DiscoverCarouselSection`):** `FORGOTTEN_FAVORITES`, `REDISCOVER`, `CONTINUE_THE_VIBE` (scored via shared `TrackSimilarityScorer` + same-session co-completions), and `EXPLORE_YOUR_LIBRARY` (`152.dp` `DiscoverSongCard` items with monospace cue text, Play All, and Save Playlist).
- **Smart Mix Tuner (`SmartPlaylistSheetContent`):** Mood filter, energy filter, persisted `discoveryBalance` slider (only persisted on explicit change, never overwritten by preview or `resetDiscoverTuneConfig()`), seed-from-current toggle, regenerate, Play, and Save actions. `activeTuneSessionIdFlow` is cleared prior to generating a fresh session.

#### 5. Now Playing — `NowPlayingScreen.kt`
Adaptive 3-layout responsive playback overlay selected via `BoxWithConstraints`:
- **Wide (`>= 640.dp`):** 2-column split (left artwork capped at `320.dp`, right scrollable controls).
- **Ultra-short portrait (`< 560.dp`):** Single scrollable vertical stack (`176.dp` artwork).
- **Standard portrait:** Full-height column (`min(maxWidth, maxHeight, 260.dp)` artwork).

Swipe-down dismiss drag is restricted strictly to `NowPlayingDragHandle`, `NowPlayingTopBar`, and the artwork container (never interfering with the seek bar).
- **`NowPlayingTopBar`:** `42.dp` glassmorphic bar (alpha `0.65`, zero blur): Minimize chevron, Status pill (`AudioPulseBars` + `NOW PLAYING` / `PAUSED` / `LOADING` / `IDLE`), Audio Output button (invokes system route switcher via `AudioOutputMonitor`, else falls back to `AudioOutputSheetContent`), and Queue button.
- **`TrackIdentityBlock`:** Animated title transition, Favorite button (`1.15f` spring bounce), Overflow menu (`TrackActionsSheetContent`, including playback speed `0.75x..2.0x`), and `ExpandableAudioQualityBadge`.
- **`ScrubberSection`:** `WavyExpressiveSlider` paired with 1-second distinct `ElapsedTimeText` / `DurationTimeText` (`JetBrains Mono`, tabular numerals).
- **`ExpressiveTransportCluster`:** Shuffle (`44.dp` circle), Previous (`58×64.dp` asymmetric D-shape), `MorphingPlayPauseButton` (`76.dp` circle ↔ `24.dp` squircle), Next (`58×64.dp` asymmetric D-shape), Repeat (`44.dp` circle).
- **`UtilityPillStrip`:**
  - **Lyrics:** Opens `LyricsSheetContent` backed by `LyricsBlurredArtworkBackdrop` (`BlurSurface.kt`)—hardware `RenderEffect` `Modifier.blur(32.dp)` artwork with a theme-aware readability scrim on Android 12+ (`RENDER_EFFECT_BLUR`), soft tinted wash fallback on Android 7–11 (`TINT_FALLBACK`), and zero overdraw when Blur Effects are OFF or Performance Mode is ON. Modal sheet container alpha uses `resolveSheetContainerColor` (`0.78f` on Android 12+ vs `0.90f` on Android 7–11 tint fallback). Passes `isSheetExpanded` to gate initial snap vs smooth scroll, `onQueryLivePositionMs` for 40–50 ms polling, and `setLyricsSyncActive(true)` for 48 ms controller polling.
  - **Timer:** Opens `SleepTimerSheetContent` (Off, End of Track, presets).
  - **Match Mood:** Switches the app theme palette to `currentTrack.suggestedPalette`.
- **Additional Sheets & Dialogs:** Queue (reorder, remove, clear, save as playlist), Audio Output, Track Actions, Add to Playlist, `PlaylistNameDialog`, and `TrackDetailsDialog`.

#### 6. Settings, Appearance & About — `SettingsScreen.kt` + `SettingsSubScreens.kt` + `AboutSubScreen.kt`
Centered layout (`maxWidth = 680.dp`) with a pinned `TopAppBar` and live in-place **Settings Search** (`SettingsSearchField`) that filters every section/row by keyword:
- **Appearance & Theme** summary Bento card (palette, mode, and shape pills) → **`AppearanceThemeSubScreen`**: `ExpressiveLivePreviewCard`, `AppearanceSegmentedRow`, 10 `PaletteSwatchCard`s, and 4 `ArtworkShapeOptionCard`s.
- **Discovery & Intelligence:**
  - **Discovery Balance:** Persisted `discoveryBalance` slider (`0f..1f`, default `0.5f`, snapped in `0.05f` steps) synced with the Smart Mix sheet.
  - **Suppressed Tracks:** Shows active count from `track_feedback` (combined with `currentEpochDayFlow` so 30-day suppressions expire naturally); tapping opens `SuppressedTracksSheet` with one-tap **Restore** (`deleteByTrackId()`).
  - **Pause Listening History:** Persisted boolean toggle gating all four history mutation sinks inside `CadencePlaybackService.createDefaultTelemetrySink`.
  - **Refresh Mixes Now:** Increments `discoverRefreshNonceFlow`, rotating both **Discover** mixes and **Home Daily Picks** with a confirmation snackbar.
  - **Reset Listening History:** Destructive action with confirmation dialog calling `LibraryRepository.resetListeningHistory()` and `PreferencesRepository.resetListeningTimeMs()` (clears `play_events`, `totalListeningMs`, and per-track playback/affinity counters; keeps favorites, playlists, and library metadata intact).
- **Audio & Playback:** Gapless toggle, Acoustic Enhance toggle, Crossfade row (`CrossfadePickerSheet`: slider `0..12s` with quick presets `0, 3, 6, 9, 12s`), Pause on Headphone Disconnect toggle, Audio Focus Behavior row (`AudioFocusPickerSheet`).
- **Library & Storage:** Scanned Folders row (`ScannedFoldersManagerSheet`: list/remove/add), Scan All Folders toggle, Add Music + Rescan buttons, Short Clip Filter pills (`Off`, `< 15s`, `< 30s`, `< 60s`).
- **Interface & Performance:** Reduce Animations / Performance Mode toggle (shows `AUTO` badge when `isAutoPerformanceMode`), Blur Effects toggle, Wavy Scrubber toggle (disabled in Performance Mode), Ambient Aura toggle (disabled in Performance Mode).
- **About (`AboutSubScreen`):** 12-lobe emblem, `v${BuildConfig.VERSION_NAME}` pill, tagline, Privacy/Offline row, Engine row, GitHub source link (`https://github.com/devnomadx/cadence`), and `AboutThirdPartyCreditsDialog` (GPLv3 notice + 6 Apache 2.0 credits).

> **Documentation Screenshot Slots (`docs/screenshots/`):** Capture or refresh `discover.png` (Weekly/Monthly Recap card), `settings-discovery.png` (Discovery & Intelligence section), `lyrics-blur.png` (Android 12+ blurred Lyrics sheet), and optional `recap-preview.png` (Recap preview & save sheet). See [`docs/screenshots/README.md`](screenshots/README.md).

---

### Empty, Loading & Error States Matrix

| Screen | Loading State | Empty State | Error / No-Match State |
| --- | --- | --- | --- |
| **Home** | Blank `home_loading_placeholder` | `HomeEmptyCard` (`Scan Folder` + `Scan Device` CTAs) | Falls back cleanly when shelves have no items |
| **Library** | `CadenceScanGate` (full-screen blocking wave) or `IsolatedScanProgressBanner` | `LibraryEmptyCard` (`Scan Folder` + `Import Audio`); empty sub-view/drill-down copy | No search match (`Clear Search` CTA); 0 mood-filter hits (`Show All Moods` CTA) |
| **Discover** | Loading placeholder | `DiscoverEmptyCard` (`Scan Folder` + `Import Files` CTAs) | `DiscoverErrorCard` with `Retry` CTA |
| **Now Playing** | Status pill shows `LOADING` | `EmptyNowPlayingContent` (`Scan Folder` + `Scan Device` CTAs) | Playback error auto-skip loop guard inside `PlaybackController` |
| **Settings** | Immediate (local DataStore) | N/A | Empty search results card with `Clear` button |

---

## 3. Core Features Breakdown

### Library Scanning, Enrichment & Live Watching
- **Two-stage scanner (`LocalLibraryScanner.kt`, Mutex-guarded on `Dispatchers.IO`):**
  - **Stage 1 (Fast Indexing):** Direct filesystem walk across 15 audio extensions (skipping hidden/trashed paths) → `MediaScannerConnection.scanFile` (3s timeout) → batched `MediaStore.Audio.Media` SQL query (`>= 10_000L` ms floor) → `MediaMetadataRetriever` fallback → SAF `DocumentFile` / `DocumentsContract` cursor fallback → atomic `syncFolderTracks`. Reads embedded BPM tags via `EmbeddedBpmExtractor`. Pruning removes out-of-scope tracks when selected folders change while preserving readable ad-hoc imported tracks.
  - **Stage 2 (`AudioMetadataEnricher.kt` + `AudioAnalysisRunner.kt` / `MediaCodecAudioAnalyzer.kt`):** Runs in batches of 12 with `yield()` to keep UI responsive. Captures `sampleRateHz`, `bitDepth`, `codec`, `bitrateKbps`, embedded BPM, dominant `artworkColorArgb`, `SmartMoodTag`s, and offline language detection/`backfillMissingLanguages()`. `AudioAnalysisRunner` runs bounded offline PCM signal analysis via `MediaCodec` (skipping `analysisVersion` stamps on `SecurityException` so tracks retry once permissions return).
- **Folder scoping (`FolderScopeMatcher.kt`) & live watcher (`SelectedFoldersWatcher.kt`):** Combines `FileObserver` (depth `≤ 4`, up to `128` directories) and `ContentObserver` debounced at `1000ms` to detect newly added or removed local audio files automatically.

### Playback, Queue, Sleep Timer & Audio Output
- **`CadencePlaybackService.kt`:** `MediaSessionService` hosting `ExoPlayer` with a custom `FloatOutputRenderersFactory` (32-bit float PCM), `WAKE_MODE_LOCAL`, `setHandleAudioBecomingNoisy`, and `AudioEffectSessionBroadcaster`. On cold-start widget actions (`ACTION_TOGGLE_PLAY_PAUSE`, `ACTION_NEXT`, `ACTION_PREVIOUS`) with an empty player queue, it posts a minimal foreground notification immediately, restores the saved Room queue and playback preferences on `Dispatchers.IO`, executes the widget action (or cleanly stops itself if the saved queue is empty), and dismisses the placeholder notification.
- **Audio focus & routing (`AudioOutputMonitor.kt`):** Explicit `AudioManager` focus handling (`DUCK @ 0.22f`, `PAUSE`, `IGNORE`). Route queries run on a shared single-thread daemon executor (`audioRouteExecutor`). Output route switching invokes the system media output switcher when supported, otherwise opens `AudioOutputSheetContent` `[Partial]`.
- **Acoustic Enhance (`AcousticAudioEnhancer.kt`):** API 28+ `DynamicsProcessing` (5-band pre-EQ + limiter) with a legacy `Equalizer` fallback on older Android versions.
- **Gapless & Crossfade (`0..12s`):** Range enforced via `.coerceIn(0, 12)` in `PreferencesRepository.kt` (presets `0, 3, 6, 9, 12s`). Non-gapless playback inserts a `600ms` pause when `crossfadeDurationSec == 0`. Crossfade uses a **transient secondary `ExoPlayer`** (`crossfadePlayer`) to overlap outgoing and incoming tracks, with a secondary error listener (`failedCrossfadeMediaItemIndex`) that falls back cleanly to normal transition on decode failure.
- **Playback state & telemetry (`PlaybackTelemetryTracker.kt`, `CadencePlaybackService.kt`, `PlaybackController.kt`):** Splits `PlaybackState` from `PlaybackProgress`. Polls position every `48ms` while the Lyrics sheet is open (`setLyricsSyncActive(true)`) and `250ms` otherwise. Service-owned telemetry writes durable `play_events` records on a dedicated `telemetryIoScope` (drained cleanly on `onDestroy()`), tracks active listening time via `SystemClock.elapsedRealtime()` (delta capped at `1s`), checkpoints position every `5s`, emits completion and early-skip signals, and prevents infinite error-skip loops.
- **Queue, Repeat, Shuffle, Speed & Sleep Timer:** Full queue reorder/remove/clear/save-as-playlist, Shuffle & Repeat modes, playback speed (`0.75x..2.0x` inside Track Actions), and Sleep Timer (Off, End of Track, timed presets).

### Metadata & Artwork Pipeline
- **`ArtworkCacheManager.kt`:** Persists resized `512px` `RGB_565` JPEG (`q86`) artwork on disk and extracts a `64px` color sample for dominant track colors.
- **`MediaItemMapper.kt`:** Caps inline Binder artwork at `128_000L` bytes (`320px` `RGB_565` JPEG `q80`) to avoid `TransactionTooLargeException` across `MediaSession` IPC boundaries.

### Library Organization, Search, Sort & Filter
- **`LibrarySearchEngine.kt`:** Uses `Normalizer.Form.NFD` diacritic stripping, separator normalization, and multi-token out-of-order tiered scoring across title, artist, album, genre, language, filename, and folder path.
- **Sorting & Filtering:** Supports sorting tracks/favorites, filtering by mood (`All`, `Late Night`, `Acoustic`, `Soulful`, `Upbeat`, `Lossless`), and browsing across Playlists, Albums, Artists, Folders, Genres, Languages, Favorites, Recently Played, and Most Played.

### Database Schema, Migrations & Preferences
- **Room Database (`CadenceDatabase.kt`, `CadenceEntities.kt`, `CadenceDaos.kt`):**
  - Schema version **9** (`exportSchema = true`, exported JSON schemas in `app/schemas/com.example.data.db.CadenceDatabase/`).
  - Explicit non-destructive migrations (`MIGRATION_1_2` through `MIGRATION_8_9`) covering language metadata (`5 → 6`), durable `play_events` telemetry (`6 → 7`), audio analysis columns on `tracks` (`7 → 8`), and `track_feedback` (`8 → 9`).
  - Playlist track removal runs inside `@Transaction removeTrackAndCompact` preserving original `addedAt` timestamps and updating `playlists.updatedAt`.
  - Service-owned telemetry uses `CadencePlaybackService.createDefaultTelemetrySink(...)`: when `pauseListeningHistory` is enabled, `onPlayStarted`, `onPlaybackEvent`, `onListeningTimeAdded`, and `onPlayEventLogged` return immediately, while `onPositionCheckpoint` remains active for resume-playback.
  - **11 tables (unchanged in v1.5.1):** `tracks`, `playlists`, `playlist_tracks`, `queue_items`, `saved_folders`, `daily_picks_snapshots`, `daily_picks_snapshot_items`, `session_snapshots`, `session_snapshot_items`, `play_events`, and `track_feedback`.
- **Preferences (`PreferencesRepository.kt`):** DataStore Preferences storing theme palette, appearance mode, artwork shape, gapless, Acoustic Enhance, crossfade (`0..12s`), headphone disconnect pause, audio focus policy, scan-all-folders flag, short-clip filter threshold, Performance Mode, Blur Effects, wavy scrubber, ambient aura, `discoveryBalance` (clamped `0f..1f`, default `0.5f`), `pauseListeningHistory`, `discoverRefreshNonce`, and `totalListeningMs` (cleared by `resetListeningTimeMs()`). `safeDataFlow.catch` only swallows `IOException`/`CorruptionException` and rethrows unexpected errors.
- **Playlist Import/Export & Recap Rendering:** `M3uPlaylistCodec.kt` handles offline M3U import/export; `ListeningRecapRenderer.kt` handles `1080×1350` bitmap/PNG rendering (delegating `buildPeriodRecap` to `MusicIntelligenceEngine`; legacy `buildRecap` is `@Deprecated`).

---

## 4. Standout & Special Features

### 1. Word-Synced ELRC Lyrics Engine, Multi-Format Extractor & RTL Polish
Split across `LyricsModelsAndParser.kt`, `EmbeddedLyricsExtractor.kt`, `OfflineLyricsLoader.kt`, and `LyricsSheetContent.kt`:
- **Precedence ladder:**
  - Word-synced: `sidecar > embedded > media3`
  - Line-synced: `sidecar > embedded > media3`
  - Plain text: `embedded > sidecar > media3`
- **Sidecars (`.elrc` / `.lrc`):** `512 KB` cap, BOM-aware UTF-8/UTF-16 decoding, supporting both direct filesystem and SAF `DocumentsContract` sibling lookup.
- **Seekable binary container extractor (`EmbeddedLyricsExtractor.kt`):**
  - **FLAC:** Parses `VORBIS_COMMENT` while skipping `PICTURE` blocks.
  - **Ogg Vorbis / Opus:** `1.5 MB` cap.
  - **MP3 (ID3v2.2 / v2.3 / v2.4):** Parses `USLT`/`ULT`, binary `SYLT`, `TXXX`, and `TLAN`/`TLA` with UTF-16 BOM handling and strict UTF-8 mojibake guard.
  - **MP4 / M4A / ALAC:** Navigates `moov → udta → meta → ilst` for `©lyr`, `----`, and `LANGUAGE`.
  - **WAV / AIFF:** Reads embedded `id3 ` chunks.
- **Zero-jank sheet rendering & dual LRU caching:**
  - `lyricsCache` (64 entries, keyed with `fileLastModifiedMs`) and `fastMemoryCache` (64 entries, **omits `fileLastModifiedMs`** for instant zero-I/O sheet-open peeks via `PlayerViewModel.loadLyricsForTrack` → `peekCachedLyrics(track)`). `media3FallbackMap` keeps 16 entries.
  - `LyricsSheetContent` starts with `autoScrollEnabled = true`, disables auto-scroll only on genuine user drag, snaps immediately to the active line while opening (`isSheetExpanded` gate) before enabling smooth viewport centering, uses tight `top = 12.dp, bottom = 96.dp` padding, and aligns RTL line-scale pivots to the reading start edge so Arabic/Persian/Urdu lyrics do not clip.

### 2. Audio Quality Badges
- Compact `HI-FI` indicators surface on `HomeJumpBackInHeroCard` (gated on `isLosslessFormat || isHiRes`) and `LibraryTrackRow` (gated on `track.isHiFi`).
- `ExpandableAudioQualityBadge` on `NowPlayingScreen` expands codec, sample rate, bit depth, and bitrate metadata sourced from Stage 2 `MediaExtractor` enrichment.

### 3. Offline Song Language Detection & Categorization
- **`SongLanguageDetector.kt`:** Pure-Kotlin, zero-ML classifier combining Unicode block analysis, embedded language metadata tags (`TLAN`/`TLA`/`LANGUAGE`), and lightweight stop-word scoring so scanning remains fast on low-end devices.
- **Closed-loop lyrics refinement:** When `PlayerViewModel.loadLyricsForTrack()` loads lyrics for a track, it feeds the full lyrics text and `embeddedLanguageTag` back into `libraryRepo.refineTrackLanguageFromLyrics(...)` on `Dispatchers.IO`.
- **Dynamic visual grouping:** The Library Languages sub-view renders `LanguageCollectionRow` with a **2×2 artwork collage** (`128px` decode) when ≥2 tracks have art, falling back to a single cover or globe icon.

### 4. Low-End Hardware & Performance Engineering
- **Icon diet (`CadenceIcons.kt`):** ~48 lazily cached custom `ImageVector` definitions replace `material-icons-extended`, stripping ~45 MB of unused icon bytecode.
- **Pre-blended opaque surfaces (`Theme.kt`):** `Color.opaqueOver()` pre-blends translucent tones against opaque backgrounds to eliminate alpha overdraw.
- **Adaptive animation gating:** `LocalPerformanceMode` skips `360ms` theme color animations and `FloatingMiniPlayerPill` transitions whenever `performanceMode || isLowRamDevice || ANIMATOR_DURATION_SCALE == 0f`.
- **Shape caching (`ExpressiveShapes.kt`):** Precomputed unit vertex arrays inside a bounded `SizeOutlineCache` (size `6`), halving vertex stride when `minDim <= 160f`.
- **Async local fonts (`Type.kt`):** Bundled `.ttf` files loaded with `FontLoadingStrategy.Async`: `Bricolage Grotesque` (Display/Headline/TitleLarge), `Plus Jakarta Sans` (Body/TitleMedium/Label), and `JetBrains Mono` (specs/durations with `tnum` tabular numerals).
- **Split playback flows & isolated leaf composables:** Separate `PlaybackProgress` flow, draw-phase `Canvas` scrubbers (`HomeHeroWavyProgressBar`, `MiniPlayerProgressIndicator`), `IsolatedScanProgressBanner`, and `CadenceSnackbarObserver` keep recomposition scope minimal.

### 5. Expressive Visual System
- **10 `ExpressivePalette` themes** (`Color.kt`, full Light & Dark M3 schemes each): `DYNAMIC` (API 31+ wallpaper colors, neutral fallback below), `BERRY` *(default)*, `MATCHA` *(`LEGACY_FALLBACK`)*, `COBALT`, `CITRUS`, `ARCTIC_CYAN`, `PEACH_BLOSSOM`, `WISTERIA_MIST`, `SPEARMINT_FIZZ`, `OBSIDIAN_MONO`.
- **4 `ExpressiveArtworkShape` masks** (`ExpressiveShapes.kt`): `SCALLOP` (10 lobes), `SQUIRCLE` (`exp = 3.2`), `CLOVER` (4 petals), `ARCH`—plus `ScallopedCookieShape`, `FourPointStarShape`, and `ScallopedCircleShape` (12 lobes for Onboarding/About).

---

## 5. Deep Dive: How the Offline AI / Intelligence Engine Works

> **Important Grounding Note:** Cadence ships **zero bundled ML models, TensorFlow Lite binaries, ONNX files, or cloud LLM calls**. The entire intelligence stack (`RecommendationCore.kt`, `LocalMoodAndAffinityEngine.kt`, `SignalProcessor.kt`, `DiscoverFeedGenerator.kt`, `LocalIntelligenceCache.kt`, `RecommendationSnapshotRepository.kt`, `MusicIntelligenceEngine.kt`) is a deterministic, pure-Kotlin heuristic & signal-scoring engine designed for O(N log N) speed and low GC pressure.

### Signal Processing & Real-Time Feedback (`SignalProcessor.kt`)
- Playback events shorter than `5s` are ignored to avoid scroll/skip noise.
- Behavioral weights:
  - **Early skip** (`< min(25%, 45s)` after `≥ 5s`): **`-0.22f`**
  - **Completion** (`> 80%` listened): **`+0.18f`**
  - **Favorite toggle**: **`+0.35f`**
- Events are written to a bounded **64-entry ring buffer** in `LibraryRepository`.

### Data Layout & Scoring Engine (`RecommendationCore.kt`)
- **Structure-of-Arrays (`TrackFeatureMatrix`):** Extracts track features into parallel primitive arrays rather than allocating wrapper objects per track.
- **Primitive sorting:** Sorts candidate indices (`IntArray`) via deterministic O(N log N) merge sort with an insertion-sort cutoff at `<= 16`.
- **Composite affinity score (clamped `0f..1f`):**
  $$\text{affinity} = \text{BASE\_PRIOR\_SCORE}\,(0.44) + \text{completion/favorite}\,(+0.18) - \text{skipPenalty} + \text{boundedSignalDelta} + \text{logRecency} + \text{timeOfDayWeight}$$
  - Logarithmic recency applies a **24-hour cooldown** after recent playback and a **21-day forgotten-gem lift** for neglected tracks.
- **Mix diversity pipeline:**
  - **Bucket split:** **`60%` high-affinity / `25%` forgotten gems (`≥ 21d`) / `15%` under-played (`≤ 1 play`)**.
  - **Waterfall artist cap:** `maxPerArtist = 2` (relaxes automatically only if the track pool is too small).
  - **Adjacent spacing:** `spaceAdjacentArtistsInPlace` spreads identical artists apart across a **window of 4**.
- **Feed Outputs (`DiscoverFeedGenerator.kt`, `LocalMoodAndAffinityEngine.kt`):**
  - **5 Routine Mixes:** `WEEKEND_ENERGY`, `AFTERNOON_MOMENTUM`, `EVENING_UNWIND`, `LATE_NIGHT_WIND_DOWN`, `MORNING_FOCUS` (active mix first + 3 complements chosen with 7-priority cross-card diversity).
  - **4–5 Mood Playlists**, **Daily Picks** (max 6, keyed by `epochDay`), and **Session/Tune Mixes** (max 10).

### Unified Orchestration Facade (`MusicIntelligenceEngine.kt`)
In `v1.5.1`, `MusicIntelligenceEngine` serves as the **single orchestration entry point** across every recommendation, radio, insight, and recap flow:
- `generateDiscoverFeed(...)` — forwards `feedback` and `playEvents` so direct suppression and soft artist/genre penalties apply **before** anchor selection, mixes, and carousels.
- `buildSmartMixSession(...)` — used by `RecommendationSnapshotRepository.createLockedTunedSession` / `PlayerViewModel.generateSmartPlaylist` with pre-lock suppression and `historyProfile`.
- `buildSongRadio(...)` — used by `PlayerViewModel.startSongRadio`, delegating scoring to the shared `TrackSimilarityScorer`.
- `buildDailyPicks(...)` — used by `RecommendationSnapshotRepository.ensureDailyPicksLocked` (keyed as `"$dateKey:r$refreshNonce"` when refreshed via **Refresh Mixes Now**).
- `buildListeningInsights(...)` — single source of truth for library-wide `ListeningInsights`.
- `buildPeriodRecap(...)` & `formatRecapDuration(...)` — time-windowed Weekly (7-day) and Monthly (30-day) `play_events` aggregation, sharing `RecommendationCore.isHiFiTrack` (`Track.isHiFi`), `isEligibleInsightGenre` (excluding `"Audio"`, `"Unknown Genre"`), and `isEligibleInsightArtist` (`"Unknown Artist"`). Hi-Fi % is computed strictly over unique tracks **played inside the selected window** using `roundToInt()`.
- `generateOfflineRecommendationJson(...)` — delegates affinity/recency/skip math to `RecommendationCore.computeAffinityBreakdown(...)` so there is only one scoring specification alongside the RFC 8259 JSON contract `[Partial]`.

### Caching, Shared Similarity & Immutable Snapshots
- **`TrackSimilarityScorer` (`SongRadioAndMixFlow.kt`):** Shared helper combining `TempoSimilarity`, loudness, brightness, genre, Jaccard mood tags, optional cosine `moodVectorSimilarity`, artist, concrete language, same-session co-completions (`SessionCoCompletionAnalyzer`), and fading feedback penalties. Used by both `SongRadioBuilder` and `DiscoverFeedGenerator.buildContinueTheVibe`.
- **`TrackIntelligenceCache` (`LocalIntelligenceCache.kt`):** Computes an **FNV-1a 64-bit fingerprint** over the track library state and caches results inside a time-bucketed `ConcurrentHashMap` (capped at **8 buckets**).
- **`RecommendationSnapshotRepository.kt`:** Stores Daily Picks and Session Mixes as immutable Room snapshots (`daily_picks_snapshots`, `session_snapshots`) and joins them against live `tracks` on read. Active `suppressedTrackIds` are filtered **before** locking, and previously locked snapshots containing newly suppressed tracks (or short snapshots) are deleted and regenerated full-sized.
- **Listening history & feedback (`PlayEventHistory.kt`, `SongRadioAndMixFlow.kt`):** Aggregates durable `play_events` into a cached `ListeningHistoryProfile` (60s TTL in `LibraryRepository`, invalidated on writes/reset/pruning). `TrackFeedbackDecay` computes 30-day half-life direct suppression and soft artist/genre penalties (`buildSoftPenaltyMap`, `filterUnsuppressed`).
- **Recap rendering (`ListeningRecapRenderer.kt`):** Focused on `1080×1350` bitmap rendering and MediaStore/file export; `buildPeriodRecap` delegates directly to `MusicIntelligenceEngine`, and legacy `buildRecap` is `@Deprecated`.

### Intelligence Engine Data Flow

```mermaid
flowchart TD
    A[Local Audio Files<br/>MediaStore / SAF / FS] --> B[LocalLibraryScanner +<br/>AudioMetadataEnricher]
    B --> C[(Room DB v9<br/>11 tables incl. play_events & track_feedback)]
    D[CadencePlaybackService +<br/>createDefaultTelemetrySink] -->|Gated by pauseListeningHistory<br/>position checkpoint always ON| E[SignalProcessor<br/>skip -0.22 · complete +0.18 · fav +0.35]
    E --> F[Durable play_events +<br/>64-Entry Ring Buffer & 60s Profile Cache]
    C --> MIE[MusicIntelligenceEngine<br/>Single Orchestration Facade]
    F --> MIE
    MIE --> G[TrackFeatureMatrix &<br/>TrackIntelligenceCache FNV-1a]
    G --> I[RecommendationCore +<br/>TrackFeedbackDecay + TrackSimilarityScorer]
    I -->|Pre-lock suppression & historyProfile| L[(Room Snapshots<br/>daily_picks :rN · session_snapshots)]
    L -->|Joined w/ live tracks| M[Home Daily Picks · Discover ·<br/>Smart Mix · Song Radio]
    MIE --> R[ListeningInsights &<br/>Weekly/Monthly buildPeriodRecap]
    R --> PNG[ListeningRecapRenderer<br/>1080×1350 PNG Export]
```

---

## 6. Notable Codebase Strengths & Observations

### Engineering Strengths
1. **Uncompromising offline & APK-size discipline:** Removing `INTERNET` at manifest merge time, enabling R8 shrinking on both `debug` and `release`, disabling Compose source/trace metadata, and replacing `material-icons-extended` with custom `CadenceIcons.kt` meaningfully cut binary size and attack surface.
2. **Real-world budget-device engineering:** `CadenceScanGate` detaches heavy trees during scans, `PlaybackProgress` isolates high-frequency updates from screen layouts, `Color.opaqueOver()` kills alpha overdraw, `TrackFeatureMatrix` avoids object-churn GC pauses, and `LocalPerformanceMode` auto-activates on low-RAM devices or disabled animator scales.
3. **Format-deep local lyrics pipeline:** Combining seekable container parsers (FLAC/Ogg/ID3v2.2–2.4/MP4/WAV/AIFF), BOM/mojibake guards, dual LRU caches (including instant zero-I/O sheet-open peeks), RTL pivot-aligned scaling, and closed-loop lyrics-to-language refinement is unusually thorough for an offline player.
4. **Thoughtful Media3 lifecycle & Binder hardening:** `FloatOutputRenderersFactory`, explicit audio focus handling, auto-skip error loop guards, `128 KB` Binder artwork cap in `MediaItemMapper`, and `512px` `RGB_565` disk caching directly address common Android media service crash vectors.
5. **Cohesive M3 Expressive identity:** Ten curated Light/Dark palettes, precomputed bounded-cache geometric artwork masks, bundled async typography with tabular numerals, and gesture-driven floating dock ergonomics give the app a cohesive visual language without third-party UI kits.

### Technical Debt, Subtle Bugs & Edge Cases

#### Functional / Behavioral Observations
- **Stale lyrics risk in `FastCacheKey` (`OfflineLyricsLoader.kt`):** `FastCacheKey` omits `fileLastModifiedMs`, so an in-place `.lrc`/`.elrc` sidecar edit where the audio file size stays unchanged can serve cached stale lyrics on `peekCachedLyrics` until LRU eviction or process restart.
- **`LibraryScreen` empty-state fallback (`LibraryScreen.kt`):** Under specific main-hub conditions, `LibraryScreen` may fall back to `uiState.allTracks` when `displayedTracks` is empty `[Inferred]`.
- **Transient crossfade player audio effects:** The secondary `crossfadePlayer` used during overlapping crossfade transitions does not attach its own `AcousticEnhanceEngine` / `AudioEffectSessionBroadcaster` session.

#### Accessibility, Localization & Code Hygiene
- **Hardcoded UI strings:** `HomeScreen` (`formatHomeSubtitle`, `HomeMoodDisplay`) and parts of `LibraryScreen`, `DiscoverScreen`, and `SettingsScreen` contain hardcoded English literals instead of `strings.xml` entries, hindering localization.
- **Incomplete open-source credits (`AboutSubScreen.kt`) `[Partial]`:** `AboutThirdPartyCreditsDialog` omits attributions for `DocumentFile`, `AppCompat`, and the bundled font families (`Bricolage Grotesque`, `Plus Jakarta Sans`, `JetBrains Mono`).
- **Historical Room schemas:** `app/schemas/com.example.data.db.CadenceDatabase/` contains checked-in schemas for versions `6`, `7`, and `9` (`1–5.json` and `8.json` are absent).
- **Large source files:** Several screen and engine files remain large (e.g., `CadenceApp.kt`, `LibraryScreen.kt`, `DiscoverEditorialSections.kt`, `RecommendationCore.kt`, `PlayerViewModel.kt`, `HomeScreen.kt`, `NowPlayingScreen.kt`, `LocalLibraryScanner.kt`, `SettingsScreen.kt`) and could be decomposed further in future refactors.
