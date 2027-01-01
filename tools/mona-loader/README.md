# Mona Loader

Portable CLI library builder for **Mona** — works with any local folder or Google Drive Desktop `Music` folder on Windows, macOS, and Linux, and pairs cleanly with AI coding agents (Antigravity, Claude Code, Codex, Cursor).

## Library Layout

```text
<MUSIC_DIR>/
├── _app/
│   ├── catalog.json          # Unified track catalog (MNA-0001, ISRC, paths)
│   ├── artists/              # Real artist portraits (index.json + <slug>.jpg)
│   ├── playlists/            # Ordered playlists auto-imported by Mona (*.json)
│   └── not_found.md          # Clickable YouTube search links for missed tracks
└── <Artist>/
    └── <Year> - <Album>/
        ├── 01 - Track.m4a    # Faststart M4A (moov at byte 0), cover, lyrics, MNA-ID
        └── 02 - Track.m4a
```

## Setup

1. Install Python 3.10+ and **`ffmpeg`** on your `PATH`.
2. Install Python dependencies:
   ```bash
   pip install -r requirements.txt
   ```
3. Point Mona Loader at your Google Drive `Music` folder (or pass `--music-dir` per command):
   ```bash
   # Windows PowerShell
   $env:MONA_MUSIC_DIR = "G:\My Drive\Music"

   # macOS / Linux
   export MONA_MUSIC_DIR="$HOME/Google Drive/My Drive/Music"
   ```

## Commands

```bash
# Download a single track (with duplicate detection and auto-tagging)
python mona_loader.py track "Daft Punk One More Time" --playlist "Favorites"

# Download with exact metadata (e.g., from a tracklist screenshot or Wikipedia)
python mona_loader.py track "Song Title" --artist "Artist" --album "Album" --year 2024 --duration 3:34

# Download a full album with real track numbering (01..N)
python mona_loader.py album "Daft Punk Discovery"

# Import a Spotify / Exportify CSV playlist
python mona_loader.py import-csv playlist.csv --playlist "My Playlist" --on-duplicate skip

# Import local files (Suno, Udio, AudioCraft, Bandcamp, or manual downloads)
python mona_loader.py import-local ./downloads --playlist "AI Tracks" --fetch-lyrics

# Download directly from a YouTube URL when auto-match misses
python mona_loader.py track "Song Title" --artist "Artist" --youtube-url "https://youtu.be/..."

# Fetch missing artist portraits from Deezer into _app/artists/
python mona_loader.py fetch-artists

# Backfill missing lyrics (LRCLIB synced → LRCLIB plain → Musixmatch* → Genius → lyrics.ovh)
python mona_loader.py backfill-lyrics

# Manage playlists & audit library integrity
python mona_loader.py playlist list
python mona_loader.py audit
```

*\*Musixmatch uses the official API when `MUSIXMATCH_API_KEY` is set in your environment.*

## Matching & Lyrics Priority

- **YouTube matching (`±4.0s` default, configurable with `--tolerance`):**
  1. `Artist - Topic`
  2. Artist's own channel
  3. Quality third-party reupload (artist verified in video title)
- Missed tracks print one-click YouTube search links and save `_app/not_found.md`.
- **Lyrics priority:** LRCLIB synced → LRCLIB plain → Musixmatch API → Genius → lyrics.ovh.

## Manual Downloads (Telegram & Browser)

If a track is not found automatically or fails to download, `mona_loader.py` prints YouTube search links followed by a fallback tip:

> для успешного скачивания можете воспользоваться расширением Nova Video Saver, для скачивания с youtube:  
> https://github.com/confeden/Nova-Video-Saver/releases/tag/v1.10
>
> или телеграмм-загрузчиками:  
> `@kpacu8omusic_bot` для YouTube и `@yndxapp` для Яндекс.Музыки

- **Telegram bots (usernames):** `@kpacu8omusic_bot` (YouTube), `@yndxapp` (Yandex Music).
- **Browser extension (YouTube):** [Nova Video Saver](https://github.com/confeden/Nova-Video-Saver/releases/tag/v1.10) — saves videos/tracks directly in your browser.
- **Import manual files:** drop any `.m4a`, `.mp3`, `.flac`, `.opus`, `.ogg`, `.wav`, `.aac`, `.webm`, or `.mka` file (including exports from **Suno**, **Udio**, **AudioCraft**, or **Bandcamp**) into `import-local` or straight into `Google Drive / Music/`.
