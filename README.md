# Bluerics

[![Latest Release](https://img.shields.io/github/v/release/h9wrd/Bluerics?label=APK%20Release)](https://github.com/h9wrd/Bluerics/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-3DDC84.svg)](#)

**Bluerics** is an open-source Android app (Kotlin + Jetpack Compose) that adds real-time **Bluetooth Lyrics (AVRCP)** support to third-party music apps like **Spotify**, **YouTube Music**, **Apple Music**, **TIDAL**, **SoundCloud**, **Poweramp**, and more — **without requiring root**.

> Download the latest installable APK from the [GitHub Releases](https://github.com/h9wrd/Bluerics/releases/latest) page.

---

## How It Works

Standard Bluetooth **AVRCP** (*Audio/Video Remote Control Profile*) does not define a separate protocol channel for synchronized lyrics; instead, car stereos and Bluetooth displays read track metadata (`TITLE`, `ARTIST`, `ALBUM`, `DURATION`, `MEDIA_ID`, and Cover Art) from Android's active `MediaSession`.

Bluerics bridges any third-party music player to Bluetooth AVRCP in three stages:

```text
[Spotify / YT Music / etc.]
        │  MediaSessionManager (Notification Access)
        ▼
[BluericsEngine] ──► Lyrics Waterfall: lrc.red → LRCLIB → KuGou (with offline cache)
        │  100ms interpolated timeline + configurable Bluetooth A2DP latency offset
        ▼
[AvrcpLyricsBroadcaster]
  • Proxy MediaSession + MediaStyle notification (Android 11–15 / One UI Media Player)
  • Looping digital-silence AudioTrack (no audio focus stolen → Spotify never pauses)
  • Pushes live lyric line to AVRCP TITLE, keeps Song/Artist in ARTIST/ALBUM (or dual-line mode)
  • Cycles MEDIA_ID & activeQueueItemId so AVRCP 1.3–1.6 car stereos refresh immediately
  • Forwards steering-wheel Play / Pause / Next / Prev / Seek commands back to your music app
        │
        ▼
[Car Head Unit / Bluetooth Display / Smartwatch]
```

## Features

- **Broad Music App Support:** Works out-of-the-box with Spotify, YouTube Music (including ReVanced), Apple Music, TIDAL, Deezer, Amazon Music, SoundCloud, Poweramp, Musicolet, Symfonium, Plexamp, and any Android `MediaSession` player (global or per-app allowlist).
- **Multi-Provider Synced Lyrics Waterfall:**
  - **[lrc.red](https://lrc.red)** — High-precision line & word-synced Enhanced LRC (`.lrc`) and TTML (`.ttml`) with automatic inline tag stripping for clean car displays.
  - **[LRCLIB](https://lrclib.net)** — Open-source community LRC database (`/api/get` + `/api/search` fallback).
  - **[KuGou](https://www.kugou.com)** — Extensive CJK & international catalog with binary `.krc` (XOR + Zlib + bilingual translation) decoding and `.lrc` fallback.
- **Smart Track Matching:** Automatically strips YouTube Music `"- Topic"` suffixes, Spotify remaster tags, and ranks candidates by title, artist, and duration closeness.
- **4 Car Display Layouts:**
  1. `Title = Lyric | Artist = Song - Artist | Album = Album` *(Classic Car BT Lyrics)*
  2. `Title = Lyric | Artist = Artist | Album = Song`
  3. `Title = Current Lyric | Artist = Next Lyric | Album = Song - Artist` *(Two-Line Scrolling)*
  4. `Title = Lyric | Artist = Artist | Album = Album`
- **Bluetooth Latency & Hardware Tuning:** Per-track and global sync offset (`-5000ms` to `+5000ms`), max character trimming for narrow car LCDs, optional `com.android.music.metachanged` legacy broadcasts, and built-in **AVRCP Simulator / Demo** for instant testing.
- **Offline Cache:** Caches fetched synced lyrics locally on-device for tunnels and commutes.

## Setup on Your Phone

1. Install the APK from [Releases](https://github.com/h9wrd/Bluerics/releases/latest).
2. Open **Bluerics** and tap **Notification Access** to enable *Bluerics Music Listener*.
   - *Android 13+ sideload note:* If the toggle is greyed out ("Restricted setting"), open **App Info → `⋮` (top right) → Allow restricted settings**, then return and enable it.
3. Grant **Notifications** (Android 13+) and optional **BT Name** (`BLUETOOTH_CONNECT`, Android 12+).
4. Connect to your car stereo or Bluetooth audio device and play music on Spotify, YouTube Music, etc.
   - To test without Bluetooth connected, tap the **BT Only** chip on the main card to switch to **Always On**, or tap **Run Built-in AVRCP Demo**.
5. Adjust `-100ms` / `+100ms` if your car stereo's Bluetooth A2DP audio lags behind the display.

## Building from Source

Requires **JDK 17** and **Android SDK 35**.

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build debug APK
./gradlew assembleDebug

# Build signed release APK (optional signing env vars: BLUERICS_KEYSTORE_PATH,
# BLUERICS_KEYSTORE_PASSWORD, BLUERICS_KEY_ALIAS, BLUERICS_KEY_PASSWORD)
./gradlew assembleRelease
```

## Lyrics Provider Credits

- Synchronized ELRC/TTML lyrics powered by **[lrc.red](https://lrc.red)**
- Open-source synchronized LRC lyrics powered by **[LRCLIB](https://lrclib.net)**
- KRC/LRC lyrics lookup via **[KuGou](https://www.kugou.com)**

## License

Released under the [MIT License](LICENSE).
