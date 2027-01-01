from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

import requests

from catalog import _atomic_write_json, utc_now_iso
from config import artists_index_path, normalize_key, resolve_music_root, slugify

USER_AGENT = "MonaLoader/1.0 (https://github.com/ookutoimasu/mona)"
TIMEOUT = 15

PROTECTED_ARTISTS = (
    "Tyler, The Creator",
    "Earth, Wind & Fire",
    "Crosby, Stills & Nash",
    "Simon & Garfunkel",
    "Florence + The Machine",
    "Hall & Oates",
    "Above & Beyond",
    "Blood, Sweat & Tears",
    "Of Monsters and Men",
    "Kool & The Gang",
)

_EMPTY_ARTIST_MD5 = "d41d8cd98f00b204e9800998ecf8427e"


def _strip_matching_outer_parens(val: str) -> str:
    s = val.strip()
    if len(s) >= 2 and s[0] == "(" and s[-1] == ")":
        depth = 0
        for i, ch in enumerate(s):
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0 and i < len(s) - 1:
                    return s
        return s[1:-1].strip()
    return s


def split_artists(raw_artist: str | None) -> list[str]:
    """Split multi-artist tag matching Mona's parseTrackArtists rules."""
    raw = (raw_artist or "").strip()
    if not raw:
        return []

    placeholders: dict[str, str] = {}
    masked = raw
    for idx, name in enumerate(PROTECTED_ARTISTS):
        token = f"__PROT_{idx}__"
        if re.search(re.escape(name), masked, flags=re.I):
            masked = re.sub(re.escape(name), token, masked, flags=re.I)
            placeholders[token] = name

    parts = re.split(
        r"\s*(?:,|;|\s/\s|\sfeat\.?\s|\sft\.?\s|\sfeaturing\s|\s×\s|\s\+\s)\s*",
        masked,
        flags=re.I,
    )
    out: list[str] = []
    seen_lower: set[str] = set()
    for p in parts:
        val = _strip_matching_outer_parens(p)
        for token, name in placeholders.items():
            val = val.replace(token, name)
        val = val.strip()
        if not val:
            continue
        key = val.lower()
        if key not in seen_lower:
            seen_lower.add(key)
            out.append(val)
    return out


def _is_valid_image_bytes(data: bytes) -> bool:
    if not data or len(data) < 2000:
        return False
    return (
        data[:3] == b"\xff\xd8\xff"  # JPEG
        or data[:8] == b"\x89PNG\r\n\x1a\n"  # PNG
        or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")  # WebP
    )


def _is_placeholder_url(url: str | None) -> bool:
    if not url:
        return True
    if "/images/artist//" in url:
        return True
    if _EMPTY_ARTIST_MD5 in url:
        return True
    return False


def _name_match_score(query_name: str, candidate_name: str) -> float:
    nq = normalize_key(query_name)
    nc = normalize_key(candidate_name)
    if not nq or not nc:
        return 0.0
    if nq == nc:
        return 1.0
    q_toks = set(nq.split())
    c_toks = set(nc.split())
    if not q_toks or not c_toks:
        return 0.0
    return len(q_toks & c_toks) / max(len(q_toks), len(c_toks))


def fetch_deezer_artist_photo(artist_name: str, download: bool = True) -> tuple[str | None, bytes | None]:
    """Fetch a genuine artist portrait URL (and optionally bytes) from Deezer public API."""
    clean = (artist_name or "").strip()
    if not clean:
        return None, None
    try:
        resp = requests.get(
            "https://api.deezer.com/search/artist",
            params={"q": clean, "limit": 5},
            headers={"User-Agent": USER_AGENT},
            timeout=TIMEOUT,
        )
        if resp.status_code != 200:
            return None, None
        data = resp.json().get("data") or []
    except Exception:
        return None, None

    best_url: str | None = None
    best_score = 0.0
    for item in data:
        cand_name = str(item.get("name") or "")
        score = _name_match_score(clean, cand_name)
        if score < 0.8:
            continue
        pic = item.get("picture_xl") or item.get("picture_big") or ""
        if _is_placeholder_url(pic):
            continue
        if score > best_score:
            best_score = score
            best_url = str(pic)

    if not best_url:
        return None, None
    if not download:
        return best_url, None

    try:
        img_resp = requests.get(best_url, headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
        if img_resp.status_code == 200 and _is_valid_image_bytes(img_resp.content):
            return best_url, img_resp.content
    except Exception:
        pass
    return None, None


class ArtistPhotoStore:
    """Manages canonical artist portraits in <music_root>/_app/artists/."""

    def __init__(self, index_path: Path | None = None) -> None:
        self.index_path = index_path if index_path is not None else artists_index_path(resolve_music_root())
        self.artists_dir = self.index_path.parent
        self.schema_version = 1
        self.artists: dict[str, dict[str, Any]] = {}
        self.dirty = False
        if self.index_path.exists():
            self.load()

    def load(self) -> None:
        raw = json.loads(self.index_path.read_text(encoding="utf-8"))
        self.schema_version = int(raw.get("schemaVersion", 1))
        self.artists = dict(raw.get("artists", {}))

    def save(self) -> None:
        payload = {
            "schemaVersion": self.schema_version,
            "updatedAt": utc_now_iso(),
            "artists": self.artists,
        }
        _atomic_write_json(self.index_path, payload)
        self.dirty = False

    def ensure_artist(self, artist_name: str, dry_run: bool = False) -> tuple[str, str | None]:
        """Ensure a portrait exists for artist_name without overwriting existing files."""
        clean = (artist_name or "").strip()
        if not clean:
            return "not_found", None
        key = clean.lower()

        existing = self.artists.get(key)
        if existing and existing.get("file"):
            if (self.artists_dir / existing["file"]).exists():
                return "cached", str(existing["file"])

        filename = f"{slugify(clean)}.jpg"
        dest_path = self.artists_dir / filename
        if dest_path.exists():
            if not dry_run:
                self.artists[key] = {
                    "name": clean,
                    "file": filename,
                    "source": "local",
                    "sourceUrl": None,
                }
                self.dirty = True
            return "cached", filename

        url, img_bytes = fetch_deezer_artist_photo(clean, download=not dry_run)
        if not url:
            return "not_found", None
        if dry_run:
            return "would_download", url

        if not img_bytes:
            return "not_found", None

        self.artists_dir.mkdir(parents=True, exist_ok=True)
        dest_path.write_bytes(img_bytes)
        self.artists[key] = {
            "name": clean,
            "file": filename,
            "source": "deezer",
            "sourceUrl": url,
        }
        self.dirty = True
        return "downloaded", filename

    def ensure_for_track_artist(self, raw_artist: str | None, dry_run: bool = False) -> list[tuple[str, str]]:
        """Ensure portraits for every parsed artist in raw_artist."""
        results: list[tuple[str, str]] = []
        for name in split_artists(raw_artist):
            status, _ = self.ensure_artist(name, dry_run=dry_run)
            results.append((name, status))
        return results
