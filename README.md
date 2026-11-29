# Cadence

**An offline-first, Material 3 Expressive local music player for Android.**

[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android API](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3DDC84.svg)](https://developer.android.com)
[![Offline First](https://img.shields.io/badge/Network-Zero%20Internet%20Permission-2E7D32.svg)](app/src/main/AndroidManifest.xml)

Cadence is crafted for private, high-fidelity local music listening with zero internet access, zero telemetry, and smooth performance even on 4 GB RAM Android devices.

---

## Core Features

- **100% Offline & Privacy-First:** `android.permission.INTERNET` is explicitly stripped at manifest merge time (`tools:node="remove"`) with `usesCleartextTraffic="false"`. No accounts, no ads, no analytics, and no background network calls.
- **Material 3 Expressive Design System:**
  - **10 Expressive Color Palettes** (Dynamic System Material You + 9 curated dual-accent & tonal palettes across Light and Dark modes) with **4 custom artwork shapes** (`Scallop`, `Squircle`, `Clover`, `Arch`).
  - **Edge-to-Edge Shared Ambient Gradients** behind a collapsing-pill floating bottom navigation bar and floating Mini-Player.
  - **Split-Row Hero Now Playing Card** on Home and an expanded **Now Playing** sheet featuring an animated wavy progress scrubber with a smooth-breathing, edgeless thumb bloom during active playback.
- **3-Step First-Launch Onboarding:** Introduces Cadence's offline-first architecture, lets you preview palettes live, and sets up audio/notification permissions and folder scoping cleanly.
- **On-Device Music Intelligence (`RecommendationCore`):** Deterministic, 100% local scoring engine powering **Daily Picks**, **For This Moment** time-of-day routine mixes (with distinct mood/tempo weighting and cross-card lead-track diversity), **Mood Playlists**, and **Listening Insights** — persisted per-day in Room.
- **Gapless Media3 Playback Engine:** Built on AndroidX Media3 (`ExoPlayer` + `MediaSessionService`) with gapless transitions, crossfade, **Acoustic Enhance**, playback speed, sleep timer, synchronized `.lrc` & embedded lyrics support, headphone-disconnect auto-pause, and configurable Audio Focus policies (`Duck`, `Pause`, `Ignore`).
- **Folder-Scoped Local Scanning:** Scan all device music folders or restrict scanning strictly to user-picked folders with atomic Room database commits and short-clip filtering.
- **Low-RAM & R8 Optimized:** Pre-composited opaque tonal surfaces (`Color.opaqueOver`), zero `Modifier.blur()`, `@Immutable` state containers, isolated playback progress `StateFlow`, `Precision.INEXACT` Coil thumbnail decoding, and full R8 code & resource shrinking.

---

## Tech Stack

| Layer | Technology |
| --- | --- |
| Language | Kotlin |
| UI & Design | Jetpack Compose, Material 3, Custom Canvas & Shapes |
| Audio Playback | AndroidX Media3 (`ExoPlayer`, `MediaSessionService`) |
| Persistence | AndroidX Room (with KSP) & DataStore Preferences |
| Image Loading | Coil Compose (local content URI & embedded artwork decoding) |
| Testing | JUnit 4, Kotlin Coroutines Test, Compose UI Test, Robolectric |

---

## Installation

### GitHub Releases
1. Open the [**Releases**](https://github.com/devnomadx/cadence/releases) page.
2. Download the latest `Cadence-v*.apk` (and optional `.sha256` checksum file).
3. Verify the checksum if desired and install the APK on your Android device (Android 7.0 / API 24+).

### Automatic Updates via Obtainium
You can track and install Cadence updates automatically using [**Obtainium**](https://github.com/ImranR98/Obtainium):

1. Open **Obtainium** → tap **Add App**.
2. Paste the repository URL:
   ```text
   https://github.com/devnomadx/cadence
   ```
3. Keep the source set to **GitHub** (APK asset matching `Cadence-v*.apk`).
4. Tap **Add** — Obtainium will verify and install new tagged releases directly from GitHub Releases.

---

## Building from Source

### Prerequisites
- **JDK 21** (Temurin or OpenJDK 21 — required for Android SDK 36 Robolectric tests)
- **Android SDK** with Platform 36 (`compileSdk = 36`, minor API level 1)
- **Gradle 9.3.1** (or Gradle wrapper if generated locally)

### Run Unit & Robolectric Tests
```bash
gradle :app:testDebugUnitTest
```
*(Or `./gradlew :app:testDebugUnitTest` if using the Gradle wrapper.)*

### Build Release APK
Release builds enable R8 minification (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`). Configure signing via environment variables (matching `app/build.gradle.kts`, `keyAlias = "upload"`):

```bash
export KEYSTORE_PATH=/path/to/your-release.jks
export STORE_PASSWORD="your-keystore-password"
export KEY_PASSWORD="your-key-password"

gradle :app:assembleRelease
```

The signed release APK is output to:
```text
app/build/outputs/apk/release/app-release.apk
```

### GitHub Actions Release Signing Secrets
The auto-release workflow (`.github/workflows/release.yml`) triggers on version tags (`v*`) and reads the following optional repository secrets:
- `SIGNING_KEY` — Base64-encoded JKS keystore containing the `upload` key alias
- `KEYSTORE_PASSWORD` (or `STORE_PASSWORD`) — Keystore password
- `KEY_PASSWORD` — Key password

If `SIGNING_KEY` is not yet configured, the workflow falls back cleanly to an ephemeral keystore so CI tag builds still succeed.

---

## License

Cadence is free, open-source software licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](LICENSE) for full terms.
