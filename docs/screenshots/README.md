# Cadence Screenshots

This directory holds the UI preview graphics currently displayed in the main [`README.md`](../../README.md), ready to be swapped with genuine Android device screenshots.

## Screenshot Filenames

When capturing real screenshots from Cadence on an Android device, save them into this folder using these exact base filenames:

| Current Preview | Replace With / Add | Screen to Capture |
| --- | --- | --- |
| `setup.svg` | `setup.png` | **Setup** — 3-step onboarding & offline welcome flow |
| `home.svg` | `home.png` | **Home** — Editorial greeting, Split-Row Hero Now Playing card & Daily Picks |
| `now-playing.svg` | `now-playing.png` | **Now Playing** — Shaped album artwork, Ambient Aura, wavy scrubber & transport controls |
| `discover.svg` | `discover.png` *(refresh for `v1.5.1`)* | **Discover** — **Weekly / Monthly Listening Recap card**, For This Moment routine mixes & Mood Playlists |
| `library.svg` | `library.png` | **Library** — Your Music search bar, Bento hub & local track list |
| `themes.svg` | `themes.png` | **Themes** — Appearance & Theme live preview, color palettes & artwork shapes |
| *(new slot)* | `settings-discovery.png` | **Discovery & Intelligence Settings** — Discovery Balance slider, Suppressed Tracks count, Pause Listening History, Refresh Mixes Now & Reset Listening History |
| *(new slot)* | `lyrics-blur.png` | **Blurred Lyrics Sheet** — Synchronized lyrics over the Android 12+ hardware `Modifier.blur` artwork backdrop |
| *(new slot, optional)* | `recap-preview.png` | **Listening Recap Preview Sheet** — In-app Weekly/Monthly recap preview and **Save Recap Image** action |

## Swapping in Real Device Screenshots

1. Drop your `.png` (or `.webp`) screenshots into `docs/screenshots/` using the filenames above.
2. In [`README.md`](../../README.md), update each `docs/screenshots/<name>.svg` path in the **Screenshots** gallery to `docs/screenshots/<name>.png`, add any new `v1.5.1` feature screenshots (`settings-discovery.png`, `lyrics-blur.png`, `recap-preview.png`), and remove the screenshot refresh callout.
3. Remove the temporary preview caption note under the gallery (and optionally remove the `.svg` preview files).

### Capture Tips
- Use portrait orientation (e.g., `1080×2400`) with a clean status bar and consistent theme/artwork.
- Capture `lyrics-blur.png` on Android 12+ with **Blur Effects** ON and **Performance Mode / Reduce Animations** OFF.
- Keep original aspect ratios unstretched and optimize images under ~500 KB each for fast loading on GitHub.
