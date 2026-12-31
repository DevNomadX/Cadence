# Changelog

All notable changes to **Cadence** are documented in this file.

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
