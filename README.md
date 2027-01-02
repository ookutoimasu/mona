<p align="center">
  <img src="docs/assets/mona-icon.svg" alt="Mona Icon" width="96" height="96" />
</p>

<h1 align="center">Mona</h1>

<p align="center">
  monochrome spotify-like music player
</p>

<p align="center">
  <a href="https://github.com/ookutoimasu/mona/releases/latest">
    <img src="https://img.shields.io/badge/release-v0.9.3-111318?style=flat-square&labelColor=272A30" alt="Release v0.9.3" />
  </a>
  <img src="https://img.shields.io/badge/platform-Android%207.0%2B%20(API%2024%2B)-111318?style=flat-square&labelColor=272A30" alt="Android 7.0+" />
  <img src="https://img.shields.io/badge/kotlin-Jetpack%20Compose-111318?style=flat-square&labelColor=272A30" alt="Kotlin & Jetpack Compose" />
  <img src="https://img.shields.io/badge/license-MIT-111318?style=flat-square&labelColor=272A30" alt="MIT License" />
</p>

<p align="center">
  <a href="https://github.com/ookutoimasu/mona/releases/latest"><strong>Download Mona_v0.9.3.apk</strong></a>
</p>

---

## Screenshots

<p align="center">
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/01-home.jpg" alt="Home" width="195" /><br /><sub>Home</sub></td>
      <td align="center"><img src="docs/screenshots/02-player.jpg" alt="Player" width="195" /><br /><sub>Player</sub></td>
      <td align="center"><img src="docs/screenshots/03-vinyl-mode.jpg" alt="Vinyl Mode" width="195" /><br /><sub>Vinyl Mode</sub></td>
      <td align="center"><img src="docs/screenshots/07-playlist.jpg" alt="Playlist" width="195" /><br /><sub>Playlist</sub></td>
    </tr>
  </table>
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/04-album.jpg" alt="Album Detail" width="195" /><br /><sub>Album</sub></td>
      <td align="center"><img src="docs/screenshots/05-artist.jpg" alt="Artist Detail" width="195" /><br /><sub>Artist</sub></td>
      <td align="center"><img src="docs/screenshots/06-devices-jam.jpg" alt="Devices and Mona Jam" width="195" /><br /><sub>Devices &amp; Mona Jam</sub></td>
    </tr>
  </table>
</p>

---

## Features

- **Monochrome Optical Liquid Glass UI** — Pure Studio `White` and True OLED `Black` (`#000000`) themes with `Haze` backdrop blur, hairline borders, unified `Onest` typography (`tnum` tabular numerals), and a GPU-accelerated `Circular Reveal` theme transition.
- **Vinyl Mode & Turntable Physics** — Toggleable spinning graphite vinyl disc with concentric grooves, fixed diagonal specular highlights, optional `Monochrome covers`, tap-to-play/pause, swipe-to-skip, and synchronized analog brake/spin-up audio physics powered by ExoPlayer.
- **Smooth Audio & Visual Transitions** — AIMP-inspired cover crossfades and dual-player audio crossfade/smooth fade, plus tactile continuous drag-and-drop reordering in `Queue` and `Edit playlist`.
- **Google Drive Cloud Library** — OAuth 2.0 PKCE sign-in, parallel HTTP Range metadata & artwork indexing across `.mp3`, `.m4a`, `.mp4`, `.aac`, `.flac`, `.opus`, `.ogg`, `.oga`, `.wav`, `.webm`, and `.mka`, Spotify-style offline downloads, auto-imported `_app/playlists/*.json`, real artist portraits from `_app/artists/` (with lazy Deezer fallback), and playlist/album sharing via `mona://share` + server-side `files.copy`.
- **Synced Lyrics** — Embedded lyrics (`©lyr` / `USLT`), local `.lrc` import, `LRCLIB` lookup, offline caching, 1-line synced preview in the player, and fullscreen lyrics view.
- **Smart Multi-Artist Indexing** — Splits collaborative tags (`FEDUK, OG Buda`, `feat.`, `ft.`, `;`, ` / `) while protecting compound band names (`Tyler, The Creator`, `Earth, Wind & Fire`, `Simon & Garfunkel`, `Florence + The Machine`).
- **TV Casting (Cast & Samsung DLNA)** — Built-in `LocalCastHttpServer` with accurate MIME/DLNA `protocolInfo`, automatic cover art transmission, Google Cast, and Samsung UPnP/DLNA support.
- **Mona Connect & Mona Jam** — Cross-device remote playback control via Firebase RTDB + local Wi-Fi NSD, plus collaborative **Mona Jam** rooms (`mona://jam?code=...`) with shared queue and optional synced listening.
- **Compact Output Switcher & In-App Updates** — Native Android 14+ System Output Switcher / compact glass fallback pop-up on Android 11–13, silent GitHub Releases update checker, and conditional `Last crash report` viewer in `Settings`.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3, `Haze` backdrop blur, `Onest` font
- **Media & Playback:** Media3 ExoPlayer, `MediaSessionService`, dual-player crossfade engine
- **Storage & Sync:** Room (non-destructive migrations), DataStore Preferences, OkHttp, Android Keystore (AES-GCM)
- **Casting & Connectivity:** Google Cast SDK, custom UPnP/DLNA + SSDP controller, `NsdManager`, Firebase RTDB REST
- **Diagnostics & Updates:** `UncaughtExceptionHandler` local crash store, GitHub Releases API + `DownloadManager`

---

## Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt               # Edge-to-edge host, deep links, theme reveal root
├── MonaApplication.kt            # Application entry & crash reporter initialization
├── cast/                         # Google Cast, Samsung UPnP/DLNA, LocalCastHttpServer
├── connect/                      # Mona Connect (Firebase RTDB + local Wi-Fi NSD)
├── data/
│   ├── artists/                  # Drive _app/artists/ sync & lazy Deezer portraits
│   ├── db/                       # Room database, entities, migrations
│   ├── drive/                    # OAuth PKCE, Drive API, sync, shares, offline cache
│   ├── importer/                 # MP4/M4A, Ogg/Opus, WAV, ID3v2/FLAC metadata parsers
│   ├── lyrics/                   # Embedded tags, .lrc, LRCLIB & cache repository
│   ├── metadata/                 # Shared multi-artist parser
│   ├── prefs/                    # DataStore user preferences
│   └── repo/                     # Unified library repository
├── diagnostics/                  # Local Last crash report store
├── jam/                          # Mona Jam room manager & models
├── playback/                     # PlaybackController, crossfade, Output Switcher
├── ui/
│   ├── components/               # Floating chrome, custom icons, reorderable list
│   ├── designsystem/             # Optical Liquid Glass primitives & popovers
│   ├── player/                   # Fullscreen player, Vinyl disc, sheets, Jam UI
│   ├── screens/                  # Home, Search, Library, Detail, Settings, Drive
│   └── theme/                    # Color tokens, Onest type, Motion, Circular Reveal
└── update/                       # GitHub Releases updater
```

---

## Building Your Library

Use the bundled portable CLI in [`tools/mona-loader`](tools/mona-loader) (works standalone in any terminal or via AI coding agents like Antigravity, Claude Code, Codex, and Cursor) to download, tag, fetch lyrics/artist portraits, import Spotify/Exportify CSV playlists, or organize local audio files from **Suno**, **Udio**, **AudioCraft**, or manual downloads straight into your `Google Drive / Music` folder.

---

## Installation

1. Download **`Mona_v0.9.3.apk`** from the [latest release](https://github.com/ookutoimasu/mona/releases/latest).
2. Allow installing unknown apps when prompted by Android and install the APK.
3. *(Optional)* Connect your Google Drive in **Settings → Google Drive** to stream and sync your cloud library.

Future updates can be checked directly inside **Settings → About & Updates → Check for updates**.

---

## Building from Source

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

Requires JDK 17+ and Android SDK matching `compileSdk` in `app/build.gradle.kts`.

---

## License

Released under the [MIT License](LICENSE).
