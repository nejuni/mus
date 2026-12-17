# mus - Minimal Music Library & Player

Dependency-free Android music player (pure Java, no external libraries) for ultra-low RAM and fast startup, keeping the clean dark `mus` theme and custom stroke icons.

## Features
- **Library (`ALBUMS`, `ARTISTS`, `SONGS`, `PLAYLISTS`)**:
  - SAF folder tree scanning with live tag & artwork extraction, plus `.lrc` sidecar detection.
  - Tap the active tab to scroll back to the top.
  - Multi-select on Albums and Songs for batch Play, Add to Queues, Add to Playlist, and M3U export.
  - Full local SQLite playlists: create, rename, delete, reorder tracks, Play / Play Next / Add to Queue, and `.m3u` import/export.
- **Unified Queue / Now Playing Player**:
  - Switch seamlessly between the **Queue** list (drag to reorder, remove, clear upcoming, save as playlist) and **Synced Lyrics** (`ID3` `SYLT`/`USLT`/`TXXX`, FLAC/OGG/Opus `LYRICS`, M4A `©lyr`, WAV, and `.lrc` sidecars with line focus, smooth auto-scroll, gap indicators, and tap-to-seek).
  - Scrubbable SeekBar with elapsed / remaining-or-total duration toggle, **Shuffle**, **Repeat (Off / All / One)**, **Play/Pause**, **Previous**, **Next**, and **Stop**.
  - **Sleep Timer** presets + *End of current song* + custom duration with optional **30-second gradual fade-out**.
  - **Player Volume Bar** at the bottom synced live with device media volume.
  - Persists queue, active song, and playback position across restarts; pauses cleanly on headphone disconnect.

## Build with GitHub
1. Upload this repository to GitHub (keep `.github/workflows/build.yml`).
2. Open **Actions** -> "Build APK" builds the release APK (`mus-apk`).
3. Package `com.nejuni.mus`, app name `mus`, minSdk 26, targetSdk 36.
