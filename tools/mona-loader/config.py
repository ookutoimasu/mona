from __future__ import annotations

import hashlib
import os
import re
from pathlib import Path

AUDIO_EXTENSIONS = {".m4a", ".mp3", ".mp4", ".flac", ".ogg", ".oga", ".opus", ".wav", ".aac", ".webm", ".mka"}

WINDOWS_RESERVED = {
    "CON", "PRN", "AUX", "NUL",
    *(f"COM{i}" for i in range(1, 10)),
    *(f"LPT{i}" for i in range(1, 10)),
}

_ILLEGAL_CHARS_RE = re.compile(r'[<>:"/\\|?*\x00-\x1f]')
_WHITESPACE_RE = re.compile(r"\s+")
_PUNCT_RE = re.compile(r"[^\w\sぁ-んァ-ン一-龥]+", re.UNICODE)


def resolve_music_root(override: str | Path | None = None) -> Path:
    """Resolve the Mona music library root directory cleanly across platforms.

    Priority:
    1. Explicit --music-dir override
    2. MONA_MUSIC_DIR environment variable
    3. ~/Google Drive/My Drive/Music (if present)
    4. ~/Music/Mona
    """
    if override:
        return Path(override).expanduser().resolve()
    env_dir = os.environ.get("MONA_MUSIC_DIR", "").strip()
    if env_dir:
        return Path(env_dir).expanduser().resolve()
    gdrive_default = Path.home() / "Google Drive" / "My Drive" / "Music"
    if gdrive_default.exists():
        return gdrive_default
    return Path.home() / "Music" / "Mona"


def app_dir(root: Path) -> Path:
    return root / "_app"


def catalog_path(root: Path) -> Path:
    return app_dir(root) / "catalog.json"


def playlists_dir(root: Path) -> Path:
    return app_dir(root) / "playlists"


def artists_dir(root: Path) -> Path:
    return app_dir(root) / "artists"


def artists_index_path(root: Path) -> Path:
    return artists_dir(root) / "index.json"


def sanitize_component(name: str | None, fallback: str = "Unknown", max_len: int = 96) -> str:
    """Make a string safe for use as a cross-platform file or folder component."""
    if not name:
        return fallback
    s = _ILLEGAL_CHARS_RE.sub(" ", str(name))
    s = _WHITESPACE_RE.sub(" ", s).strip()
    s = s.rstrip(". ").strip()
    if len(s) > max_len:
        s = s[:max_len].rstrip(". ").strip()
    if not s:
        return fallback
    if s.upper().split(".")[0] in WINDOWS_RESERVED:
        s = f"_{s}"
    return s


def slugify(name: str) -> str:
    """Create a clean filename slug for playlist JSON files and artist portraits."""
    s = name.lower().strip()
    ascii_part = re.sub(r"[^a-z0-9\s-]", " ", s)
    ascii_part = re.sub(r"[\s_-]+", "-", ascii_part).strip("-")
    if ascii_part:
        return ascii_part[:64]
    digest = hashlib.sha1(s.encode("utf-8")).hexdigest()[:10]
    return f"item-{digest}"


def canonical_relative_path(
    album_artist: str | None,
    year: int | None,
    album: str | None,
    track_number: int | None,
    title: str | None,
    ext: str,
    disambiguator: str | None = None,
) -> Path:
    """Compute canonical path relative to the music root:
    <Artist>/<Year> - <Album>/[<NN> - ]<Title>[ [<disambiguator>]].<ext>
    """
    artist_dir = sanitize_component(album_artist, fallback="Unknown Artist", max_len=80)
    clean_album = (album or "").strip()
    if clean_album:
        if year and 1900 <= int(year) <= 2100:
            album_dir = sanitize_component(f"{int(year)} - {clean_album}", fallback="Unknown Album", max_len=96)
        else:
            album_dir = sanitize_component(clean_album, fallback="Unknown Album", max_len=96)
    else:
        album_dir = "Singles"

    clean_title = sanitize_component(title, fallback="Untitled", max_len=96)
    suffix = f" [{sanitize_component(disambiguator, fallback='alt', max_len=24)}]" if disambiguator else ""
    clean_ext = ext.lower().lstrip(".") or "m4a"

    if track_number and int(track_number) > 0:
        filename = f"{int(track_number):02d} - {clean_title}{suffix}.{clean_ext}"
    else:
        filename = f"{clean_title}{suffix}.{clean_ext}"

    if len(filename) > 128:
        overhead = len(filename) - len(clean_title)
        trimmed = clean_title[: max(16, 128 - overhead)].rstrip(". ").strip()
        if track_number and int(track_number) > 0:
            filename = f"{int(track_number):02d} - {trimmed}{suffix}.{clean_ext}"
        else:
            filename = f"{trimmed}{suffix}.{clean_ext}"

    return Path(artist_dir) / album_dir / filename


def normalize_key(s: str | None) -> str:
    """Normalize text for case/punctuation-insensitive duplicate matching."""
    if not s:
        return ""
    s = s.lower().strip()
    s = _PUNCT_RE.sub(" ", s)
    s = _WHITESPACE_RE.sub(" ", s).strip()
    return s


def make_fingerprint(artist: str | None, title: str | None, album: str | None, year: int | None) -> str:
    parts = [
        normalize_key(artist),
        normalize_key(title),
        normalize_key(album),
        str(int(year)) if year else "",
    ]
    return "|".join(parts)
