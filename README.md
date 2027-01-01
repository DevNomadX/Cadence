<p align="center">
  <img src="docs/assets/banner.svg" alt="Cadence — Your music. Your mood. Your rhythm." width="100%" />
</p>

<p align="center">
  <strong>Your music. Your mood. Your rhythm.</strong><br />
  Cadence is an expressive, offline-first Android music player built around your local music library, album artwork, and a listening experience that feels personal.
</p>

<p align="center">
  <a href="https://github.com/DevNomadX/Cadence/releases/latest"><img src="https://img.shields.io/github/v/release/DevNomadX/Cadence?display_name=tag&color=E35D3C&label=Release" alt="Latest Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-4F5D75" alt="License: GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84?logo=android&logoColor=white" alt="Android 7.0+ (API 24)" />
  <img src="https://img.shields.io/badge/Kotlin-Compose%20%7C%20M3-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin & Jetpack Compose" />
  <a href="app/src/main/AndroidManifest.xml"><img src="https://img.shields.io/badge/Network-Zero%20Internet%20Permission-2E7D32" alt="Zero Internet Permission" /></a>
</p>

<p align="center">
  <a href="https://github.com/DevNomadX/Cadence/releases/latest"><strong>Download Latest Release</strong></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/DevNomadX/Cadence/releases">All Releases</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/DevNomadX/Cadence">Source Code</a>
  &nbsp;·&nbsp;
  <a href="https://github.com/DevNomadX/Cadence/issues">Report an Issue</a>
</p>

---

## Download

Grab the latest signed APK directly from GitHub Releases—no app store or account required.

- **[Download Latest Release](https://github.com/DevNomadX/Cadence/releases/latest)** — Signed release APK (`Cadence-<tag>-release.apk`) and matching `.sha256` checksum
- **[View All Releases](https://github.com/DevNomadX/Cadence/releases)** — Release history and changelogs
- **[Browse Source Code](https://github.com/DevNomadX/Cadence)** — Full GPL-3.0 Kotlin & Jetpack Compose source

> **Automatic Updates with Obtainium:** Paste `https://github.com/DevNomadX/Cadence` into [Obtainium](https://github.com/ImranR98/Obtainium) using the **GitHub** source to track and install new signed releases automatically.

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/setup.svg" alt="Cadence Setup and Onboarding preview" width="210" />
  <img src="docs/screenshots/home.svg" alt="Cadence Home screen preview" width="210" />
  <img src="docs/screenshots/now-playing.svg" alt="Cadence Now Playing screen preview" width="210" />
</p>

<p align="center">
  <img src="docs/screenshots/discover.svg" alt="Cadence Discover and Daily Picks preview" width="210" />
  <img src="docs/screenshots/library.svg" alt="Cadence Local Library preview" width="210" />
  <img src="docs/screenshots/themes.svg" alt="Cadence Themes and Material 3 Expressive palettes preview" width="210" />
</p>

<p align="center">
  <sub><em>Setup · Home · Now Playing · Discover · Library · Themes — UI preview graphics, actual device screenshots coming soon.</em></sub>
</p>

> **Screenshot Refresh Needed for `v1.5.1`:** Capture updated device screenshots and drop them into [`docs/screenshots/`](docs/screenshots/README.md) to showcase the latest features:
> - **Refresh `discover.png`** (replacing `discover.svg`) — show the new **Weekly / Monthly Listening Recap** card alongside For This Moment and Mood Playlists.
> - **Add `settings-discovery.png`** — **Discovery & Intelligence** settings section (Discovery Balance slider, Suppressed Tracks count, Pause Listening History, Refresh Mixes Now, and Reset Listening History).
> - **Add `lyrics-blur.png`** — **Lyrics sheet** on Android 12+ displaying the hardware-blurred artwork backdrop behind synchronized lyrics.
> - **Add `recap-preview.png`** *(optional)* — unified **Listening Recap** preview bottom sheet with Weekly/Monthly stats and **Save Recap Image**.

---

## Features

### Listening Experience
- **Gapless local playback** powered by AndroidX Media3 (`ExoPlayer` & `MediaSessionService`) with lock-screen and notification controls.
- **Expressive Now Playing view** with shaped album artwork, an animated wavy progress scrubber, and a floating mini-player with swipe gestures.
- **Full queue management** — reorder upcoming tracks, play next, add to queue, or save the active queue as a playlist.
- **Headphone disconnect auto-pause** and an in-app **Audio Output** route sheet.

### Your Music Library
- **Editorial library hub** with dedicated views for Songs, Albums, Artists, Folders, Genres, Playlists, Favorites, Recently Played, Recently Added, and Most Played.
- **Folder-scoped scanning** — index all device music folders or restrict scanning strictly to folders you choose, with short-clip duration filtering.
- **Fast local search, sorting & filters** — sort by Title A–Z, Artist, Date Added, Duration, or Most Played, and filter by local mood tags.

### Personal Discovery (100% On-Device)
- **Unified offline intelligence (`MusicIntelligenceEngine`)** — single on-device orchestration engine powering Discover feeds, Smart Mixes, Song Radio, Daily Picks, Listening Insights, and Recaps with no cloud services or ML runtimes.
- **Weekly & Monthly Listening Recap** — view real time-windowed **Last 7 days** and **Last 30 days** recaps directly on the **Discover** page, aligned with Listening Insights on Hi-Fi (`Track.isHiFi`), excluded genres/artists, and window-scoped Hi-Fi %. Tap the card to open the unified in-app preview sheet and export a shareable `1080×1350` PNG to `Pictures/Cadence`.
- **Daily Picks & Routine Mixes** — deterministic daily picks (Home) and time-of-day mixes (*For This Moment*) shaped by your local library, listening history profile, and *"Less like this"* feedback applied before snapshot locking.
- **Mood Playlists, Smart Mix & Song Radio** — browse *Late Night*, *Acoustic*, *Soulful*, *Upbeat*, and *Lossless Hi-Fi* mixes, start Song Radio from any track, or tune a Smart Mix around a seed track using the shared `TrackSimilarityScorer`.
- **Discovery & Intelligence Settings** — full local control from **Settings → Discovery & Intelligence**:
  - **Discovery Balance:** Persisted slider tuning mixes between *Familiar* favorites and *Fresh* tracks (shared between Settings and the Smart Mix sheet).
  - **Suppressed Tracks (*"Less like this"*):** Shows the active count of suppressed tracks with a one-tap **Restore** management sheet (30-day decay expiration).
  - **Pause Listening History:** Stops recording new playback events, play counts, and listening time while keeping resume-playback position checkpoints active.
  - **Refresh Mixes Now:** Rotates both **Discover** mixes and **Home Daily Picks** immediately.
  - **Reset Listening History:** Permanently clears `play_events`, total listening time, and per-track playback/affinity counters after confirmation while keeping playlists, favorites, and music files untouched.

### Audio & Customization
- **Hi-Res, Lossless & Hi-Fi badges** — automatically identifies lossless formats (`FLAC`, `WAV`, `ALAC`, `AIFF`, `APE`, `DSD`, `PCM`, `WV`, `TTA`), high-resolution audio (`>= 24-bit` or `> 48 kHz`), and high-bitrate (`>= 320 kbps`) files.
- **Playback tuning** — **Acoustic Enhance** (32-bit float PCM audio sink with dynamics/EQ processing), playback speed control, crossfade duration, sleep timer (`5 min`, `15 min`, `30 min`, or `End of track`), and configurable Audio Focus behavior (`Duck`, `Pause`, or `Mix`).
- **10 Material 3 Expressive themes** — System dynamic wallpaper colors (Android 12+) plus *Berry Velvet*, *Matcha Grove*, *Cobalt Pulse*, *Citrus Pop*, *Arctic Cyan*, *Peach Blossom*, *Wisteria Mist*, *Spearmint Fizz*, and *Obsidian Mono* across Light, Dark, and Auto modes.
- **4 custom artwork shapes & low-RAM polish** — choose `Scallop`, `Squircle`, `Clover`, or `Arch`, toggle Blur Effects, the Ambient Aura backdrop, or wavy scrubber, and enable *Reduce Animations* / Performance Mode for smooth performance on 4 GB RAM devices.

### Lyrics
- **Local `.lrc` / `.elrc` synchronization** — automatically loads sidecar lyrics files matching your audio tracks with timed line and word highlighting.
- **Embedded lyrics tags** — reads embedded lyrics directly from audio files (ID3v2 `USLT`/`SYLT`, Vorbis `LYRICS`/`UNSYNCEDLYRICS`, and MP4 `©lyr`).
- **Blurred artwork backdrop** — renders hardware `Modifier.blur` (`RenderEffect`, `32.dp`) track artwork behind the Lyrics sheet on Android 12+ with a theme-aware readability scrim, gracefully falling back to translucent tinted surfaces on Android 7–11 and disabling blur completely in Performance Mode.

---

## Privacy First

Cadence is built so your music collection never leaves your phone.

- **Zero internet permission:** `android.permission.INTERNET` is explicitly removed at manifest merge time (`tools:node="remove"`) in [`AndroidManifest.xml`](app/src/main/AndroidManifest.xml), and cleartext traffic is disabled (`android:usesCleartextTraffic="false"`).
- **100% offline-first:** Playback, library scanning, lyrics lookup, and music recommendations run entirely on-device using local storage.
- **No accounts, no ads, no telemetry:** No sign-in walls, no third-party analytics SDKs, and no cloud sync dependencies.

---

## Installation

### Install from GitHub Releases
1. Open the **[latest GitHub release](https://github.com/DevNomadX/Cadence/releases/latest)**.
2. Download the release APK (`Cadence-<tag>-release.apk`) and, optionally, the matching `.sha256` checksum file.
3. Open the downloaded `.apk` file on your Android device (Android 7.0 / API 24 or higher).
4. If prompted by Android, allow installing apps from your browser or file manager.
5. Tap **Install** and launch **Cadence**.

### Build from Source

**Prerequisites:**
- **JDK 21** (Temurin or OpenJDK 21)
- **Android SDK** with Platform 36 (`compileSdk = 36`, minor API level 1)

```bash
git clone https://github.com/DevNomadX/Cadence.git
cd Cadence
```

**Run unit tests:**
```bash
./gradlew testDebugUnitTest
```

**Build the Debug APK:**
```bash
./gradlew assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

**Build a signed Release APK** (R8 minification and resource shrinking enabled; `app/build.gradle.kts` reads `KEYSTORE_PATH`, `STORE_PASSWORD`, and `KEY_PASSWORD` for key alias `upload`):
```bash
KEYSTORE_PATH=/path/to/your-keystore.jks \
STORE_PASSWORD="your-store-password" \
KEY_PASSWORD="your-key-password" \
./gradlew assembleRelease
```
Output: `app/build/outputs/apk/release/app-release.apk`

---

## Project Information

| | |
| --- | --- |
| **Version** | `1.5.1` |
| **Minimum Android** | Android 7.0 Nougat (API 24) |
| **Target / Compile SDK** | Android API 36 |
| **Language & UI** | Kotlin, Jetpack Compose, Material 3 |
| **Core Architecture** | AndroidX Media3 (`ExoPlayer` & `MediaSessionService`), Room (KSP), DataStore Preferences, Coil |
| **License** | [GNU General Public License v3.0](LICENSE) |
| **Repository** | [github.com/DevNomadX/Cadence](https://github.com/DevNomadX/Cadence) |
| **Latest Release** | [github.com/DevNomadX/Cadence/releases/latest](https://github.com/DevNomadX/Cadence/releases/latest) |

---

## Contributing

Contributions and feedback are always welcome:

- **Bug reports & device testing:** Found an issue on your Android version or audio hardware? Open an issue on [GitHub Issues](https://github.com/DevNomadX/Cadence/issues).
- **Feature ideas & UI feedback:** Share suggestions for playback controls, library workflows, or Material 3 Expressive refinements via [Issues](https://github.com/DevNomadX/Cadence/issues).
- **Code contributions:** Fork the repository, create a focused branch, run `./gradlew testDebugUnitTest`, and open a [Pull Request](https://github.com/DevNomadX/Cadence/pulls).

If Cadence makes offline listening more enjoyable for you, consider giving the repository a star on GitHub.

---

## License & Acknowledgments

Cadence is free, open-source software licensed under the **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**.

Built with open-source libraries from the Android ecosystem, including **Jetpack Compose**, **Material 3**, **AndroidX Media3**, **Room**, **DataStore**, **Coil**, and **Kotlin Coroutines**.
