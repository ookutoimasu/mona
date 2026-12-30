<div align="center">

# Mona

**Monochrome Optical Liquid Glass music player for Android**

Personal offline-first replacement for music streaming apps with Google Drive library sync, synced lyrics, AIMP-style crossfade, 1-click TV casting, and cross-device remote control.

[![Platform](https://img.shields.io/badge/Platform-Android-111111?style=flat-square&logo=android&logoColor=white)](https://github.com/ookutoimasu/mona/releases/latest)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack_Compose-111111?style=flat-square&logo=kotlin&logoColor=white)](https://github.com/ookutoimasu/mona)
[![Latest Release](https://img.shields.io/github/v/release/ookutoimasu/mona?style=flat-square&color=111111&label=Release)](https://github.com/ookutoimasu/mona/releases/latest)

</div>

---

## Features

- **Monochrome Liquid Glass UI** — **White** and **Black (OLED)** themes built with real-time backdrop blur (`Haze`), spring-driven interactions, **`Onest`** typography, and an optional **Monochrome covers** toggle.
- **Google Drive Sync & Offline Mode** — 2-click OAuth 2.0 (PKCE) sign-in, fast metadata indexing via HTTP Range (`ID3v2` / `FLAC` / `M4A`), bidirectional playlist/favorites/pin sync (`_app/library.json`), direct streaming in `ExoPlayer`, and Spotify-style offline downloads.
- **Local Library Import** — Zero-permission Storage Access Framework (SAF) import for individual `MP3` / `FLAC` / `M4A` / `OGG` / `WAV` files or full folders.
- **AIMP-Style Audio Engine** — Built on `Media3 ExoPlayer` + `MediaSessionService` with smooth volume fade on pause/skip, dual-player gapless **crossfade** (`Off / 1s / 2s / 3s / 5s`), lockscreen/headset controls, and directional cover-swipe animations.
- **Synced Lyrics (Offline-First)** — Embedded tags (`USLT` / `SYLT` / `FLAC` / `©lyr`), local/Drive `.lrc` files, and automatic lookup via **LRCLIB API** with offline Room caching, live 1-line preview under the cover, inline player card, and smooth fullscreen lyrics with tap-to-seek.
- **Spotify-Inspired One-Handed UX** — `Home` quick-access grid & carousels, unified `Search`, `Your Library` with pinning, half-to-full expandable context sheets, custom playlist covers (`PickVisualMedia`), `Edit playlist` drag-and-drop, `Add to this playlist` with bottom search, and swipe gestures in `Queue` (right to like, left to remove).
- **1-Click Casting & Mona Connect** — Unified device picker for **Google Cast** and **Samsung/LG UPnP DLNA** TVs (with an embedded local HTTP Range server and automatic cover art streaming), plus **Mona Connect** (`Phone ↔ Phone / Tablet`) via Firebase Realtime Database REST+SSE and local Wi-Fi NSD discovery.
- **Built-in Updates** — Zero-permission update checker and APK downloader via **GitHub Releases API** + Android `DownloadManager`.

---

## Tech Stack

| Layer | Technology |
|---|---|
| Language & UI | Kotlin, Jetpack Compose, Material 3, `Onest` |
| Glass & Blur | Haze (`hazeSource` + real-time backdrop blur) |
| Audio Engine | Media3 ExoPlayer, `MediaSessionService`, dual-player `ForwardingPlayer` |
| Local Storage | Room (SQLite), DataStore Preferences, Android Keystore (`AES-GCM`) |
| Networking & Cloud | OkHttp, Google Drive API v3 (OAuth 2.0 PKCE), LRCLIB API |
| Casting & Connect | Google Cast SDK, `MediaRouter`, pure-Kotlin UPnP/DLNA, `NsdManager`, Firebase RTDB REST+SSE |
| Updates | GitHub Releases API, Android `DownloadManager` |

---

## Download & Install

1. Open the [**Releases**](https://github.com/ookutoimasu/mona/releases/latest) page.
2. Download the latest `Mona-*.apk` file.
3. Install it on your Android device (Android 8.0+ recommended).
4. Future updates can be checked and downloaded directly inside **`Settings → About & Updates`**.

---

## Screenshots

> Add your phone screenshots here (e.g. create a `screenshots/` folder and upload 3–4 images).

<!--
<p align="center">
  <img src="screenshots/home.png" width="22%" />
  <img src="screenshots/player.png" width="22%" />
  <img src="screenshots/lyrics.png" width="22%" />
  <img src="screenshots/queue.png" width="22%" />
</p>
-->

---

## License

Personal project by [@ookutoimasu](https://github.com/ookutoimasu).
