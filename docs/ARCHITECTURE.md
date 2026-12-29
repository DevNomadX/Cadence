# Cadence — Architectural & Codebase Breakdown

> **Analysis Basis:** Grounded strictly in the `app/src/main` Kotlin/Compose codebase (54 source files), `app/build.gradle.kts`, `gradle/libs.versions.toml`, `AndroidManifest.xml`, `proguard-rules.pro`, and `res/values/strings.xml`. Partially wired scaffolding and code-level ambiguities are tagged `[Partial]` or `[Inferred]`.

---

## 1. Executive Summary & Tech Stack Overview

**Cadence** (`com.aistudio.cadence.m3expk`, `v1.0.1` / `versionCode = 2`) is a strictly **offline-first, privacy-focused Android local music player** built with **Jetpack Compose** and **Media3/ExoPlayer**, styled around a **Material 3 Expressive** aesthetic (custom geometric artwork shapes, wavy scrubbers, dynamic/curated color palettes, and editorial typography).

Instead of relying on cloud backends, analytics, or bundled ML runtimes, Cadence removes the `INTERNET` permission at manifest-merge time and implements local discovery, routine mixes, audio-format inspection, word-synced ELRC lyrics parsing, and song language categorization in pure Kotlin. It also heavily targets **budget and low-RAM Android devices** via R8 shrinking in both build types, a custom icon object replacing `material-icons-extended`, Structure-of-Arrays (SoA) scoring math, alpha-free color pre-blending, and an automatic/manual Performance Mode.

### Architectural Pattern
- **Single-Activity MVVM with manual DI:** `MainActivity` hosts `CadenceApp.kt`, backed by a single `PlayerViewModel` (`AndroidViewModel`) exposing immutable `StateFlow` streams collected via `collectAsStateWithLifecycle()`.
- **Manual repositories (no Hilt/Dagger):** `PreferencesRepository`, `LibraryRepository`, and `RecommendationSnapshotRepository` sit directly between `PlayerViewModel` and Room/DataStore.
- **Custom state-based navigation (no Navigation Compose):** Persistent tab state is preserved with `PersistentTabHost` and `rememberSaveableStateHolder`, while overlays, sub-views, and drill-downs unwind through LIFO `BackHandler` chains.
- **Background media engine:** `CadencePlaybackService` (`MediaSessionService`) wraps `ExoPlayer`, decoupled from the UI through `PlaybackController` and a split `PlaybackState` / `PlaybackProgress` model to prevent 60 FPS scrubber updates from recomposing full screens.

### Tech Stack & Build Configuration

| Layer | Technology / Version | Notes |
| --- | --- | --- |
| **Package / Namespace** | `com.aistudio.cadence.m3expk` / `com.example` | `versionCode = 2`, `versionName = "1.0.1"` |
| **SDK & JVM** | `minSdk 24`, `targetSdk 36`, `compileSdk 36` (`minorApiLevel = 1`), Java 11 | `enableOnBackInvokedCallback="true"`, `supportsRtl="true"` |
| **Build Toolchain** | AGP `9.1.1`, Kotlin Compose `2.4.21`, KSP `2.3.5` | `secrets 2.0.1`, `google-services 4.5.0` (`MissingGoogleServicesStrategy.WARN`) |
| **UI** | Jetpack Compose BOM `2024.09.00` (Material 3) | Uses `material-icons-core` only; **no** `material-icons-extended` |
| **Playback** | AndroidX Media3 `1.6.1` (`exoplayer`, `session`, `common`) | 32-bit float PCM renderer + `DynamicsProcessing` / `Equalizer` |
| **Persistence** | Room `2.7.0` (KSP), DataStore Preferences `1.1.7` | Database schema v6 (`exportSchema = false`) |
| **Media & Storage** | Coil `2.7.0`, DocumentFile `1.0.1` | Custom `512px` disk artwork cache + SAF fallback |
| **Core / Async** | AppCompat `1.7.0`, Activity Compose `1.10.1`, Core KTX `1.18.0`, Lifecycle `2.8.7`, Coroutines `1.10.2` | Structured concurrency across IO/Default/Main |
| **Testing** | JUnit `4.13.2`, Robolectric `4.16.1` (`NATIVE` graphicsMode) | Local JVM tests without emulator |
| **Minification & Compiler** | `isMinifyEnabled = true`, `isShrinkResources = true`, `isCrunchPngs = false` | Enabled in **both** `release` and `debug` (`debug` sets `isDebuggable = false`); Compose compiler disables `includeSourceInformation` and `includeTraceMarkers` |

### Strict Offline Manifest Posture (`AndroidManifest.xml`)
- **Removed permission:** `<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />`
- **Cleartext disabled:** `usesCleartextTraffic="false"`
- **Declared permissions:** `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, `READ_MEDIA_AUDIO`, and `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`).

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

#### 4. Discover — `DiscoverScreen.kt` + `DiscoverEditorialSections.kt`
Editorial offline recommendations screen (`maxWidth = 720.dp`):
- **Header:** `Discover` title with `44.dp` Search and Settings circular buttons.
- **For This Moment (`DiscoverForThisMomentShelf`):** `312.dp` `RoutineMix` cards showing `ACTIVE NOW` pill vs time-window label, shaped icon badge, clickable track count `>` (inspects mix inside Tune Mix), `76.dp` artwork, and equal-width Play Mix / Tune Mix pills.
- **Mood Playlists (`DiscoverMoodPlaylistsEditorialShelf`):** `132×132.dp` expressive tonal square tiles + `See All` pill opening the Smart Mix Tuner.
- **Made for You (`DiscoverMadeForYouSection`):** Featured Daily Mix card (`104.dp` art, top-artist subtitle, Tune pill with active-filter badge + Reset `×` button, overflow menu for Play All / Save / Refresh).
- **Smart Mix (`DiscoverSmartMixEditorialSection`):** `250.dp` wide compact mix cards (`56.dp` art, 3-tag mood/genre line computed via `deriveThreeMoodTags`, inline Play button) plus Tune & Play All header pills.
- **Listening Insights (`DiscoverListeningInsightsSection`):** 2×2 Bento grid computed from local library/history (Top Mood/Genre, Top Artist/Completed Plays, Listening Time/Track Count, Hi-Fi Library % / ratio) with an expand chevron launching `ListeningInsightsDetailSheetContent`.
- **Secondary Carousels (`DiscoverCarouselSection`):** `FORGOTTEN_FAVORITES`, `REDISCOVER`, `CONTINUE_THE_VIBE`, and `EXPLORE_YOUR_LIBRARY` (`152.dp` `DiscoverSongCard` items with monospace cue text, Play All, and Save Playlist).
- **Smart Mix Tuner (`SmartPlaylistSheetContent`):** Mood filter, energy filter, discovery balance slider, seed-from-current toggle, regenerate, Play, and Save actions.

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
  - **Lyrics:** Opens `LyricsSheetContent` (passing `isSheetExpanded` to gate initial snap vs smooth scroll, `onQueryLivePositionMs` for 40–50 ms polling, and `setLyricsSyncActive(true)` for 48 ms controller polling).
  - **Timer:** Opens `SleepTimerSheetContent` (Off, End of Track, presets).
  - **Match Mood:** Switches the app theme palette to `currentTrack.suggestedPalette`.
- **Additional Sheets & Dialogs:** Queue (reorder, remove, clear, save as playlist), Audio Output, Track Actions, Add to Playlist, `PlaylistNameDialog`, and `TrackDetailsDialog`.

#### 6. Settings, Appearance & About — `SettingsScreen.kt` + `SettingsSubScreens.kt` + `AboutSubScreen.kt`
Centered layout (`maxWidth = 680.dp`) with a pinned `TopAppBar` and live in-place **Settings Search** (`SettingsSearchField`) that filters every section/row by keyword:
- **Appearance & Theme** summary Bento card (palette, mode, and shape pills) → **`AppearanceThemeSubScreen`**: `ExpressiveLivePreviewCard`, `AppearanceSegmentedRow`, 10 `PaletteSwatchCard`s, and 4 `ArtworkShapeOptionCard`s.
- **Audio & Playback:** Gapless toggle, Acoustic Enhance toggle, Crossfade row (`CrossfadePickerSheet`: slider `0..12s` with quick presets `0, 3, 6, 9, 12s`), Pause on Headphone Disconnect toggle, Audio Focus Behavior row (`AudioFocusPickerSheet`).
- **Library & Storage:** Scanned Folders row (`ScannedFoldersManagerSheet`: list/remove/add), Scan All Folders toggle, Add Music + Rescan buttons, Short Clip Filter pills (`Off`, `< 15s`, `< 30s`, `< 60s`).
- **Interface & Performance:** Reduce Animations / Performance Mode toggle (shows `AUTO` badge when `isAutoPerformanceMode`), Wavy Scrubber toggle (disabled in Performance Mode), Ambient Aura toggle (disabled in Performance Mode).
- **About (`AboutSubScreen`):** 12-lobe emblem, `v${BuildConfig.VERSION_NAME}` pill, tagline, Privacy/Offline row, Engine row, GitHub source link (`https://github.com/devnomadx/cadence`), and `AboutThirdPartyCreditsDialog` (GPLv3 notice + 6 Apache 2.0 credits).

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
  - **Stage 1 (Fast Indexing):** Direct filesystem walk across 15 audio extensions (skipping hidden/trashed paths) → `MediaScannerConnection.scanFile` (3s timeout) → batched `MediaStore.Audio.Media` SQL query (`>= 10_000L` ms floor) → `MediaMetadataRetriever` fallback → SAF `DocumentFile` / `DocumentsContract` cursor fallback → atomic `syncFolderTracks`.
  - **Stage 2 (`AudioMetadataEnricher.kt`):** Runs in batches of 12 with `yield()` to keep UI responsive. Uses `MediaExtractor` to capture `sampleRateHz`, `bitDepth`, `codec`, and `bitrateKbps`; computes dominant `artworkColorArgb`; assigns `SmartMoodTag`s; runs offline language detection and `backfillMissingLanguages()`.
- **Folder scoping (`FolderScopeMatcher.kt`) & live watcher (`SelectedFoldersWatcher.kt`):** Combines `FileObserver` (depth `≤ 4`, up to `128` directories) and `ContentObserver` debounced at `1000ms` to detect newly added or removed local audio files automatically.

### Playback, Queue, Sleep Timer & Audio Output
- **`CadencePlaybackService.kt`:** `MediaSessionService` hosting `ExoPlayer` with a custom `FloatOutputRenderersFactory` (32-bit float PCM), `WAKE_MODE_LOCAL`, `setHandleAudioBecomingNoisy`, and `AudioEffectSessionBroadcaster`.
- **Audio focus & routing (`AudioOutputMonitor.kt`):** Explicit `AudioManager` focus handling (`DUCK @ 0.22f`, `PAUSE`, `IGNORE`). Output route switching invokes the system media output switcher when supported, otherwise opens `AudioOutputSheetContent` `[Partial]`.
- **Acoustic Enhance (`AcousticAudioEnhancer.kt`):** API 28+ `DynamicsProcessing` (5-band pre-EQ + limiter) with a legacy `Equalizer` fallback on older Android versions.
- **Gapless & Crossfade (`0..12s`):** Range enforced via `.coerceIn(0, 12)` in `PreferencesRepository.kt` (presets `0, 3, 6, 9, 12s`). Non-gapless playback inserts a `600ms` pause when `crossfadeDurationSec == 0`. Crossfade itself is implemented as a **single-player volume-ramp fade-out/fade-in** rather than dual-player overlapping audio.
- **Playback state & telemetry (`PlaybackController.kt`):** Splits `PlaybackState` from `PlaybackProgress`. Polls position every `48ms` while the Lyrics sheet is open (`setLyricsSyncActive(true)`) and `250ms` otherwise. Tracks active listening time via `SystemClock.elapsedRealtime()` (delta capped at `1s`), checkpoints position every `5s`, emits completion (`> 80%`) and early-skip (`< min(25%, 45s)` after `≥ 5s`) signals, and prevents infinite error-skip loops.
- **Queue, Repeat, Shuffle, Speed & Sleep Timer:** Full queue reorder/remove/clear/save-as-playlist, Shuffle & Repeat modes, playback speed (`0.75x..2.0x` inside Track Actions), and Sleep Timer (Off, End of Track, timed presets).

### Metadata & Artwork Pipeline
- **`ArtworkCacheManager.kt`:** Persists resized `512px` `RGB_565` JPEG (`q86`) artwork on disk and extracts a `64px` color sample for dominant track colors.
- **`MediaItemMapper.kt`:** Caps inline Binder artwork at `128_000L` bytes (`320px` `RGB_565` JPEG `q80`) to avoid `TransactionTooLargeException` across `MediaSession` IPC boundaries.

### Library Organization, Search, Sort & Filter
- **`LibrarySearchEngine.kt`:** Uses `Normalizer.Form.NFD` diacritic stripping, separator normalization, and multi-token out-of-order tiered scoring across title, artist, album, genre, language, filename, and folder path.
- **Sorting & Filtering:** Supports sorting tracks/favorites, filtering by mood (`All`, `Late Night`, `Acoustic`, `Soulful`, `Upbeat`, `Lossless`), and browsing across Playlists, Albums, Artists, Folders, Genres, Languages, Favorites, Recently Played, and Most Played.

### Database Schema, Migrations & Preferences
- **Room Database (`CadenceDatabase.kt`, `CadenceEntities.kt`, `CadenceDaos.kt`):**
  - Schema version **6** (`exportSchema = false`, `fallbackToDestructiveMigration(dropAllTables = true)` safety net).
  - Explicit non-destructive migrations (including language column addition in `MIGRATION_5_6` and earlier schema bumps).
  - **6 tables:** `tracks`, `playlists`, `playlist_tracks`, `saved_folders`, `daily_picks_snapshots`, and `session_snapshots`.
- **Preferences (`PreferencesRepository.kt`):** DataStore Preferences storing theme palette, appearance mode, artwork shape, gapless, Acoustic Enhance, crossfade (`0..12s`), headphone disconnect pause, audio focus policy, scan-all-folders flag, short-clip filter threshold, Performance Mode, wavy scrubber, and ambient aura toggles.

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

### Caching, Immutable Snapshots & Future LLM Contract
- **`TrackIntelligenceCache` (`LocalIntelligenceCache.kt`):** Computes an **FNV-1a 64-bit fingerprint** over the track library state and caches results inside a time-bucketed `ConcurrentHashMap` (capped at **8 buckets**).
- **`RecommendationSnapshotRepository.kt`:** Stores Daily Picks and Session Mixes as immutable Room snapshots (`daily_picks_snapshots`, `session_snapshots`) and joins them against live `tracks` on read, so deleted files disappear cleanly without rewriting historical snapshots.
- **Future LLM scaffolding (`MusicIntelligenceEngine.kt`) `[Partial]`:** Contains a `SYSTEM_PROMPT`, RFC 8259 JSON output schema contract, and hallucination-safe `parseOutputJson(..., validTrackIds)` validator ready for a future on-device LLM drop-in, though no LLM runtime is currently invoked.

### Intelligence Engine Data Flow

```mermaid
flowchart TD
    A[Local Audio Files<br/>MediaStore / SAF / FS] --> B[LocalLibraryScanner +<br/>AudioMetadataEnricher]
    B --> C[(Room DB v6<br/>tracks table)]
    D[PlaybackController<br/>48ms / 250ms polling] --> E[SignalProcessor<br/>skip -0.22 · complete +0.18 · fav +0.35]
    E --> F[64-Entry Ring Buffer<br/>in LibraryRepository]
    C --> G[TrackFeatureMatrix<br/>Structure-of-Arrays]
    F --> G
    G --> H[TrackIntelligenceCache<br/>FNV-1a 64-bit · max 8 buckets]
    H --> I[RecommendationCore<br/>Affinity 0..1 · MergeSort IntArray]
    I --> J[60/25/15 Bucket Split<br/>Artist Cap 2 · Window-4 Spacing]
    J --> K[DiscoverFeedGenerator +<br/>LocalMoodAndAffinityEngine]
    K --> L[(Room Snapshots<br/>daily_picks · session_snapshots)]
    L -->|Joined w/ live tracks| M[Home Daily Picks &<br/>Discover Editorial Shelves]
    K -->|Optional contract| N[MusicIntelligenceEngine<br/>SYSTEM_PROMPT / JSON validator - Partial]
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

#### Functional / Behavioral Issues
- **Energy filter wiped in Smart Mix sheet (`DiscoverScreen.kt:350–384`):** `onSelectMood`, `onChangeDiscoveryBalance`, `onToggleSeedFromCurrent`, and `onRegenerate` all pass `energyFilter = null`, silently clearing any energy filter inherited from a Routine Mix card on the user's first interaction.
- **Hardcoded `90 BPM` default on scanned tracks (`LocalLibraryScanner.kt`):** Both the MediaStore path and `extractSafTrackStage1` hardcode `bpm = 90` without parsing embedded BPM tags. As a result, `deriveThreeMoodTags()` (`DiscoverEditorialSections.kt:1148`) and BPM-dependent scoring in `RecommendationCore` operate on a flat `90 BPM` baseline for real device libraries.
- **Stale lyrics risk in `FastCacheKey` (`OfflineLyricsLoader.kt:59–65`):** `FastCacheKey` omits `fileLastModifiedMs`, so an in-place `.lrc`/`.elrc` sidecar edit where the audio file size stays unchanged can serve cached stale lyrics on `peekCachedLyrics` until LRU eviction or process restart.
- **`LibraryScreen` empty-state fallback (`LibraryScreen.kt:311–319`):** Under specific main-hub conditions, `LibraryScreen` silently falls back to `uiState.allTracks` when `displayedTracks` is empty, which could mask an intended empty filter result `[Inferred]`.
- **Single-player crossfade:** Crossfade (`0..12s`) ramps volume down/up on a single `ExoPlayer` instance rather than crossfading two overlapping players, so tracks never overlap acoustically.
- **Hi-Fi metric labeling discrepancy (`DiscoverEditorialSections.kt:1576`):** `DiscoverListeningInsightsSection` labels `hiFiTrackCount / totalTrackCount` as `"lossless"`, whereas `Track.isHiFi` also counts lossy `bitrateKbps >= 320` files `[Inferred]`.

#### Accessibility, Localization & Code Hygiene
- **Sub-`48.dp` touch targets:** Several secondary interactive controls fall below Material's `48.dp` minimum: `HomeHeaderCircleButton` (`44.dp`), `DiscoverHeaderCircleButton` (`44.dp`), `LibrarySubViewTopBar` back/action buttons (`44.dp`), `DrillDownPinnedHeader` back (`44.dp`), `GlassHeaderCircleButton` (`42.dp`), `LibraryTrackRow` favorite (`36×48.dp`) and overflow (`34×48.dp`), `DiscoverMoodPlaylistsEditorialShelf` `See All` (`34.dp`), `DiscoverSongCard` / `DiscoverSmartMixEditorialSection` play buttons (`38.dp`), `ExpressiveMiniActionPill` (`40.dp`), and `NowPlayingScreen` Shuffle/Repeat (`44.dp`).
- **Hardcoded UI strings:** `HomeScreen` (`formatHomeSubtitle`, `HomeMoodDisplay`) and parts of `LibraryScreen`, `DiscoverScreen`, and `SettingsScreen` contain hardcoded English literals instead of `strings.xml` entries, hindering localization.
- **Unused helper:** `resolveHomeHeroFormatBadge()` (`HomeHeroSection.kt:122–132`) appears unused; `HomeJumpBackInHeroCard` directly displays `badge_hifi_short` (`HI-FI`).
- **Incomplete open-source credits (`AboutSubScreen.kt:81–88`) `[Partial]`:** `AboutThirdPartyCreditsDialog` omits attributions for `DocumentFile`, `AppCompat`, and the bundled font families (`Bricolage Grotesque`, `Plus Jakarta Sans`, `JetBrains Mono`).
- **Monolithic screen & engine files:** Nine files exceed `1,300` lines, led by `CadenceApp.kt` (2,138), `LibraryScreen.kt` (2,134), `DiscoverEditorialSections.kt` (1,796), `RecommendationCore.kt` (1,784), `PlayerViewModel.kt` (1,671), `HomeScreen.kt` (1,515), `NowPlayingScreen.kt` (1,472), `LocalLibraryScanner.kt` (1,356), and `SettingsScreen.kt` (1,343)—prime candidates for modular decomposition into feature packages.
- **Schema export disabled:** `CadenceDatabase` sets `exportSchema = false` alongside `fallbackToDestructiveMigration(dropAllTables = true)`, meaning Room migration regressions lack checked-in JSON schema verification artifacts.
