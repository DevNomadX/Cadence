# Changelog

All notable changes to **Cadence** are documented in this file.

## [1.5.1] - 2026-12-31

### Added
- **Discovery & Intelligence Settings (`SettingsScreen` / `SettingsSubScreens`):**
  - Persisted **Discovery Balance** slider (`0f..1f`, default `0.5f`) in `PreferencesRepository`, synced with the Discover Smart Mix sheet.
  - **Suppressed Tracks** row showing the active count from `track_feedback` (expired automatically after 30 days via `currentEpochDayFlow`), opening `SuppressedTracksSheet` with one-tap **Restore**.
  - **Pause Listening History** toggle in `PreferencesRepository`.
  - **Refresh Mixes Now** action rotating both **Discover** mixes and **Home Daily Picks** with a confirmation snackbar.
  - **Reset Listening History** destructive action with a confirmation dialog that clears `play_events`, `totalListeningMs`, and per-track playback/affinity counters while preserving favorites, playlists, and library metadata.
- **Blurred Artwork Backdrop on Lyrics Sheet (`BlurSurface.kt` / `NowPlayingScreen.kt`):** Added `LyricsBlurredArtworkBackdrop` with hardware `Modifier.blur(32.dp)` (`RenderEffect`) track artwork and a theme-aware readability scrim on Android 12+ when Blur Effects are ON and Performance Mode is OFF, plus translucent tinted surface fallbacks on Android 7–11.
- **Weekly & Monthly Listening Recap on Discover (`DiscoverRecapComponents.kt`):** Added a **Listening Recap** card on the **Discover** page with a **Weekly** (*Last 7 days*) / **Monthly** (*Last 30 days*) pill toggle and a unified in-app `ListeningRecapPreviewSheet` supporting `1080×1350` PNG export to `Pictures/Cadence`.
- **Unit Test Coverage:** Added `DiscoveryBlurAndRecapTest.kt` and `IntelligenceArchitectureFixesTest.kt` covering preference persistence/clamping, blur container alpha ordering, 7-day/30-day recap filtering, `pauseListeningHistory` telemetry gating, `resetListeningHistory`, pre-lock suppression, and Recap/Insights metric parity.

### Changed
- **Unified `MusicIntelligenceEngine` Facade:** Routed Discover, Smart Mix (`buildSmartMixSession`), Song Radio (`buildSongRadio`), Home Daily Picks (`buildDailyPicks`), Listening Insights (`buildListeningInsights`), and period Recaps (`buildPeriodRecap` / `formatRecapDuration`) through `MusicIntelligenceEngine`.
- **Pre-Lock Feedback & History Threading:** Passed `track_feedback` (direct suppression + soft artist/genre penalties) and `historyProfile` into Discover, Smart Mix, Daily Picks, Mood Playlists, and Routine Mixes *before* selection and Room snapshot locking (`RecommendationSnapshotRepository`), regenerating locked snapshots if a track becomes suppressed or when `refreshNonce` increments.
- **Aligned Recap & Listening Insights Rules:** Shared `RecommendationCore.isHiFiTrack` (`Track.isHiFi`), excluded genres (`"Audio"`, `"Unknown Genre"`), and excluded artists (`"Unknown Artist"`) across Insights and Recaps. Recap Hi-Fi % is now scoped strictly to unique tracks played inside the 7-day / 30-day window (`roundToInt()`).
- **Consolidated Scoring & Helpers:** Extracted shared `TrackSimilarityScorer` (reused by `SongRadioBuilder` and `DiscoverFeedGenerator.buildContinueTheVibe`), delegated `MusicIntelligenceEngine.generateOfflineRecommendationJson` affinity scoring to `RecommendationCore.computeAffinityBreakdown`, left `ListeningRecapRenderer` strictly for image rendering (deprecating legacy `buildRecap`), and removed unused locals in `buildContinueTheVibe`.
- **Release Documentation:** Updated `README.md`, `docs/ARCHITECTURE.md`, and `docs/screenshots/README.md` with `v1.5.1` features, architecture diagram, and screenshot refresh slots.

### Fixed
- **Privacy Guarantee for Paused History (`CadencePlaybackService.kt`):** Extracted `createDefaultTelemetrySink` and guarded `onPlayStarted`, `onPlaybackEvent`, `onListeningTimeAdded`, and `onPlayEventLogged` behind `isPauseListeningHistoryEnabled()`, while keeping `onPositionCheckpoint` active for normal resume-playback.
- **Complete Listening History Reset:** `LibraryRepository.resetListeningHistory()` and `PreferencesRepository.resetListeningTimeMs()` now zero `playCount`, `completedPlayCount`, `skipCount`, `lastPlayedAt`, `affinityScore`, and legacy `totalListeningMs` alongside clearing `play_events`—without touching favorites or playlists—and refresh both Discover and Home Daily Picks.
- **Sheet Blur Container Alpha (`BlurSurface.kt`):** Fixed `resolveSheetContainerColor()` so Android 12+ `RENDER_EFFECT_BLUR` (`0.78f`) is more translucent than the Android 7–11 `TINT_FALLBACK` (`0.90f`).
- **Smart Mix State Edge Cases (`PlayerViewModel.kt` / `DiscoverScreen.kt`):** Prevented persisting `discoveryBalance` on mere Smart Mix sheet preview, cleared `activeTuneSessionIdFlow` before generating a new Smart Mix, prevented `resetDiscoverTuneConfig()` from overwriting the Settings `discoveryBalance` value, and combined `currentEpochDayFlow` into `suppressedTracksState`.
- **Deep Cuts Recency Scoring (`DiscoverFeedGenerator.kt`):** Fixed `buildDeepCutsAndGems` passing `nowMs = 0L` into `affinityBreakdown`.
- **`NewApi`, Media3 & Widget Compatibility / Lint:** Retained verified API-level guards across `CadencePlayerWidgetProvider` (`Bitmap.Config.HARDWARE` & `startForegroundService` on API 26+), `AudioOutputMonitor` (`MediaRouter2` / `MediaRoute2Info.getType()` on API 34+), `ArtworkColorScheme` / `ListeningRecapRenderer` (`HARDWARE` bitmap copies on API 26+), and `@OptIn(UnstableApi::class)` Media3 annotations in `CadencePlaybackService` and `AcousticAudioEnhancer`. Release lint passes with **0 errors**.

## [1.5.0] - 2026-12-31

### Added
- **Durable Listening History & Monthly Recap:** Cadence now stores playback history offline on your device across app updates and lets you save a shareable **Monthly Recap** image to `Pictures/Cadence`.
- **Offline Audio Analysis & Embedded BPM:** Estimates tempo (BPM), loudness, and brightness locally on-device—alongside reading embedded BPM tags—to power smarter offline mixes.
- **Song Radio & "Less like this" Feedback:** Start a song radio queue from any track and mark tracks as **Less like this** so future offline mixes and radio queues adapt to your preferences.
- **M3U Playlist Import & Export:** Import `.m3u` playlists and export your Cadence playlists as standard M3U files completely offline.

### Improved
- **Overlapping Crossfade Transitions:** Crossfade playback (`0–12s`) now overlaps outgoing and incoming tracks using a secondary player, falling back cleanly to a normal transition if the next track cannot be decoded.
- **Home Screen Widget Resume:** Tapping Play, Next, or Previous on the home screen widget after the app has been closed now restores your saved queue and resumes playback reliably.
- **Faster Listening Insights & Smoother Audio Routing:** Cached listening history profiles in memory (automatically refreshed when history changes) and moved audio route queries onto a shared background worker.
- **Reliable Playlist Editing:** Removing a song from a playlist now updates atomically, preserving the original date added for remaining songs and updating the playlist's last-modified timestamp.
- **Privacy & Backup Hygiene:** Excluded cached widget state and temporary artwork cache files from cloud backup and device transfer, and restricted the widget receiver to system update broadcasts.
- **Non-Destructive Upgrade from 1.0.1:** Migrates the database from version 6 to version 9 while keeping existing playlists, favorites, play counts, completed counts, skip counts, queue, and saved folders intact.
- **Documentation:** Updated `README.md` and `docs/ARCHITECTURE.md` to match the 1.5.0 app and version metadata.

### Fixed
- **Android 7.0/7.1 Artwork Crash:** Guarded `Bitmap.Config.HARDWARE` access behind an Android 8.0+ check so older devices no longer hit a `NoSuchFieldError` when sampling album art colors.
- **Android 11–13 Audio Route Check:** Guarded `MediaRoute2Info.getType()` behind an Android 14+ check to avoid unsupported method lookups on older Android versions.
- **Library Scanning & Folder Pruning:** Prevented readable imported tracks and temporarily omitted in-scope tracks from being pruned unexpectedly, while still removing tracks when you remove a selected folder even if the files stay on disk.
- **Audio Analysis Permission Retry:** Tracks that encounter a permission error during offline analysis are no longer marked as finished, so they retry automatically once access is restored.
- **Android 12 and Below Device Scan:** Checks whether storage permission is already granted before falling back to the folder picker.
- **Playback Stability & Error Handling:** Added secondary crossfade error fallback so unplayable upcoming tracks do not stall playback, drained pending listening history writes cleanly on service shutdown, logged suppressed notification update failures, and stopped hiding unexpected preferences errors.
- **Android Lint Compliance:** Resolved all release lint errors (`0 errors`).

### Removed
- Removed 24 leftover CI log text dumps from `public/assets/aistudio/`.
- Removed unused widget drawable resources (`widget_bg_rounded.xml` and `widget_play_circle.xml`).
