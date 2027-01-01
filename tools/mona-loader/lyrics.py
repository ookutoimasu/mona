from __future__ import annotations

import os
import re
from typing import Any
from urllib.parse import quote

import requests
from bs4 import BeautifulSoup

USER_AGENT = "MonaLoader/1.0 (https://github.com/ookutoimasu/mona)"
BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
)
TIMEOUT = 12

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

_TOKEN_RE = re.compile(r"[a-zа-яё0-9ぁ-んァ-ン一-龥]+", re.I)


def _primary_artist(artist: str) -> str:
    raw = (artist or "").strip()
    if not raw:
        return ""
    placeholders: dict[str, str] = {}
    masked = raw
    for idx, name in enumerate(PROTECTED_ARTISTS):
        token = f"__PROT_{idx}__"
        if re.search(re.escape(name), masked, flags=re.I):
            masked = re.sub(re.escape(name), token, masked, flags=re.I)
            placeholders[token] = name

    parts = re.split(r"\s*(?:,|;|/|feat\.?|ft\.?|featuring|×|\+)\s*", masked, flags=re.I)
    first = next((p.strip() for p in parts if p.strip()), masked.strip())
    for token, name in placeholders.items():
        first = first.replace(token, name)
    return first.strip()


def _clean_title(title: str) -> str:
    s = (title or "").strip()
    s = re.sub(r"\[[^\]]*\]", " ", s)
    s = re.sub(r"\((?:feat|ft|featuring|with|from|prod)[^)]*\)", " ", s, flags=re.I)
    s = re.sub(r"\s+-\s+.*?(?:remaster|soundtrack|motion picture|radio edit|single version).*$", "", s, flags=re.I)
    return re.sub(r"\s+", " ", s).strip()


def _tokens(s: str) -> set[str]:
    cleaned = re.sub(r"\([^)]*\)|\[[^\]]*\]", " ", (s or "").lower())
    return {t for t in _TOKEN_RE.findall(cleaned) if len(t) >= 2}


def _clean_lyrics_text(text: str) -> str:
    if not text:
        return ""
    t = text.replace("\r\n", "\n").replace("\r", "\n").strip()
    lines = t.splitlines()
    # Strip leading Genius/lyrics.ovh header lines.
    if lines:
        first = lines[0].strip()
        if (
            re.match(r"^\[(?:текст песни|lyrics(?:\s+of)?)\b.*\]$", first, flags=re.I)
            or re.match(r"^paroles\s+de\s+la\s+chanson\b", first, flags=re.I)
            or re.match(r"^.{1,100}\blyrics$", first, flags=re.I)
        ):
            lines = lines[1:]
    t = "\n".join(lines).strip()
    t = re.sub(r"\n{3,}", "\n\n", t)
    return t


def _fetch_lrclib(
    artist: str,
    title: str,
    album: str | None = None,
    duration_ms: int | None = None,
) -> tuple[str | None, bool, str | None]:
    headers = {"User-Agent": USER_AGENT}
    dur_sec = round(duration_ms / 1000.0) if duration_ms else None
    prim_artist = _primary_artist(artist)
    clean_title = _clean_title(title)
    best_plain: str | None = None

    def _try_get(a: str, t: str, alb: str | None) -> tuple[str | None, str | None]:
        params: dict[str, Any] = {"artist_name": a, "track_name": t}
        if alb:
            params["album_name"] = alb
        if dur_sec:
            params["duration"] = dur_sec
        try:
            resp = requests.get("https://lrclib.net/api/get", params=params, headers=headers, timeout=TIMEOUT)
            if resp.status_code == 200:
                data = resp.json()
                return data.get("syncedLyrics"), data.get("plainLyrics")
        except Exception:
            pass
        return None, None

    synced, plain = _try_get(artist, title, album)
    if synced:
        return synced.strip(), True, "lrclib"
    if plain:
        best_plain = plain.strip()

    if (prim_artist and prim_artist.lower() != artist.lower()) or (clean_title and clean_title.lower() != title.lower()):
        synced2, plain2 = _try_get(prim_artist or artist, clean_title or title, None)
        if synced2:
            return synced2.strip(), True, "lrclib"
        if plain2 and not best_plain:
            best_plain = plain2.strip()

    search_attempts = [
        {"track_name": clean_title or title, "artist_name": prim_artist or artist},
        {"q": f"{prim_artist or artist} {clean_title or title}".strip()},
    ]
    for params in search_attempts:
        try:
            resp = requests.get("https://lrclib.net/api/search", params=params, headers=headers, timeout=TIMEOUT)
            if resp.status_code != 200:
                continue
            rows = resp.json()
            if not isinstance(rows, list) or not rows:
                continue

            filtered: list[tuple[int, float, dict[str, Any]]] = []
            for row in rows:
                row_dur = row.get("duration")
                if dur_sec and row_dur is not None:
                    diff = abs(float(row_dur) - dur_sec)
                    if diff > 10:
                        continue
                else:
                    diff = 999.0 if dur_sec else 0.0
                if not row.get("syncedLyrics") and not row.get("plainLyrics"):
                    continue
                has_synced = 0 if row.get("syncedLyrics") else 1
                filtered.append((has_synced, diff, row))

            if not filtered:
                continue
            filtered.sort(key=lambda item: (item[0], item[1]))
            best = filtered[0][2]
            if best.get("syncedLyrics"):
                return best["syncedLyrics"].strip(), True, "lrclib"
            if best.get("plainLyrics") and not best_plain:
                best_plain = best["plainLyrics"].strip()
        except Exception:
            continue

    if best_plain:
        return best_plain, False, "lrclib-plain"
    return None, False, None


def _fetch_genius(artist: str, title: str) -> str | None:
    prim_artist = _primary_artist(artist)
    clean_title = _clean_title(title)
    if not clean_title:
        return None

    headers = {"User-Agent": BROWSER_UA}
    try:
        resp = requests.get(
            "https://genius.com/api/search/multi",
            params={"q": f"{prim_artist} {clean_title}".strip()},
            headers=headers,
            timeout=TIMEOUT,
        )
        if resp.status_code != 200:
            return None
        payload = resp.json()
    except Exception:
        return None

    sections = (payload.get("response") or {}).get("sections") or []
    hits: list[dict[str, Any]] = []
    for sec in sections:
        if sec.get("type") not in ("top_hit", "song"):
            continue
        for hit in sec.get("hits") or []:
            if hit.get("type") == "song" and isinstance(hit.get("result"), dict):
                hits.append(hit["result"])

    target_artist_toks = _tokens(prim_artist or artist)
    target_title_toks = _tokens(clean_title)

    chosen_url: str | None = None
    for res in hits:
        hit_artist_str = " ".join(
            [
                str((res.get("primary_artist") or {}).get("name") or ""),
                str(res.get("artist_names") or ""),
            ]
        )
        hit_title_str = str(res.get("title") or "")
        hit_artist_toks = _tokens(hit_artist_str)
        hit_title_toks = _tokens(hit_title_str)

        artist_ok = not target_artist_toks or bool(target_artist_toks & hit_artist_toks)
        if target_title_toks:
            overlap = len(target_title_toks & hit_title_toks) / len(target_title_toks)
            title_ok = overlap >= 0.5 or len(target_title_toks & hit_title_toks) >= 1
        else:
            title_ok = True

        if artist_ok and title_ok and res.get("url"):
            chosen_url = str(res["url"])
            break

    if not chosen_url:
        return None

    try:
        page = requests.get(chosen_url, headers=headers, timeout=TIMEOUT)
        if page.status_code != 200:
            return None
    except Exception:
        return None

    soup = BeautifulSoup(page.text, "html.parser")
    divs = soup.find_all(attrs={"data-lyrics-container": "true"})
    if not divs:
        return None

    blocks: list[str] = []
    for d in divs:
        for excluded in d.find_all(attrs={"data-exclude-from-selection": "true"}):
            excluded.decompose()
        for br in d.find_all("br"):
            br.replace_with("\n")
        block_text = d.get_text()
        if block_text and block_text.strip():
            blocks.append(block_text.strip())

    cleaned = _clean_lyrics_text("\n\n".join(blocks))
    return cleaned if len(cleaned) >= 30 else None


def _fetch_musixmatch(artist: str, title: str) -> str | None:
    api_key = os.environ.get("MUSIXMATCH_API_KEY", "").strip()
    if not api_key:
        return None
    prim_artist = _primary_artist(artist)
    clean_title = _clean_title(title)
    try:
        resp = requests.get(
            "https://api.musixmatch.com/ws/1.1/matcher.lyrics.get",
            params={
                "apikey": api_key,
                "q_artist": prim_artist or artist,
                "q_track": clean_title or title,
                "format": "json",
            },
            headers={"User-Agent": USER_AGENT},
            timeout=TIMEOUT,
        )
        if resp.status_code != 200:
            return None
        body = ((resp.json().get("message") or {}).get("body") or {}).get("lyrics") or {}
        raw = str(body.get("lyrics_body") or "").strip()
        if not raw:
            return None
        # Strip standard Musixmatch non-commercial footer.
        raw = re.sub(
            r"\*{4,}\s*This Lyrics is NOT for Commercial use\s*\*{4,}.*$",
            "",
            raw,
            flags=re.I | re.S,
        ).strip()
        cleaned = _clean_lyrics_text(raw)
        return cleaned if len(cleaned) >= 30 else None
    except Exception:
        return None


def _fetch_lyrics_ovh(artist: str, title: str) -> str | None:
    prim_artist = _primary_artist(artist)
    clean_title = _clean_title(title)
    if not prim_artist or not clean_title:
        return None
    url = f"https://api.lyrics.ovh/v1/{quote(prim_artist)}/{quote(clean_title)}"
    try:
        resp = requests.get(url, headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
        if resp.status_code != 200:
            return None
        raw = str(resp.json().get("lyrics") or "")
        cleaned = _clean_lyrics_text(raw)
        return cleaned if len(cleaned) >= 30 else None
    except Exception:
        return None


def fetch_lyrics_detailed(
    artist: str,
    title: str,
    album: str | None = None,
    duration_ms: int | None = None,
) -> tuple[str | None, bool, str | None]:
    """Fetch lyrics with priority:
    LRCLIB synced -> LRCLIB plain -> Musixmatch (if API key set) -> Genius plain -> lyrics.ovh plain.
    Returns (text, is_synced, source).
    """
    text, is_synced, source = _fetch_lrclib(artist, title, album=album, duration_ms=duration_ms)
    if text and is_synced:
        return text, True, source
    if text:
        return text, False, source

    mxm_text = _fetch_musixmatch(artist, title)
    if mxm_text:
        return mxm_text, False, "musixmatch"

    genius_text = _fetch_genius(artist, title)
    if genius_text:
        return genius_text, False, "genius"

    ovh_text = _fetch_lyrics_ovh(artist, title)
    if ovh_text:
        return ovh_text, False, "lyrics.ovh"

    return None, False, None


def fetch_lyrics(
    artist: str,
    title: str,
    album: str | None = None,
    duration_ms: int | None = None,
) -> tuple[str | None, bool]:
    """Backward-compatible wrapper returning (text, is_synced)."""
    text, is_synced, _ = fetch_lyrics_detailed(artist, title, album=album, duration_ms=duration_ms)
    return text, is_synced
