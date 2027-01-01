from __future__ import annotations

from typing import Any

import requests

USER_AGENT = "MonaLoader/1.0 (https://github.com/ookutoimasu/mona)"
TIMEOUT = 15


def _get_json(url: str, params: dict[str, Any] | None = None) -> dict[str, Any] | None:
    try:
        resp = requests.get(
            url,
            params=params,
            headers={"User-Agent": USER_AGENT},
            timeout=TIMEOUT,
        )
        if resp.status_code != 200:
            return None
        return resp.json()
    except Exception:
        return None


def _extract_year(date_str: str | None) -> int | None:
    if not date_str:
        return None
    s = str(date_str).strip()
    if len(s) >= 4 and s[:4].isdigit():
        return int(s[:4])
    return None


def _normalize_deezer_track(raw: dict[str, Any], album_override: dict[str, Any] | None = None) -> dict[str, Any]:
    album_obj = album_override or raw.get("album") or {}
    artist_obj = raw.get("artist") or {}
    album_artist_obj = album_obj.get("artist") or artist_obj

    release_date = album_obj.get("release_date") or raw.get("release_date") or None
    cover_url = (
        album_obj.get("cover_xl")
        or album_obj.get("cover_big")
        or album_obj.get("cover_medium")
        or (raw.get("album") or {}).get("cover_xl")
        or (raw.get("album") or {}).get("cover_big")
    )

    contributors = raw.get("contributors") or []
    if contributors:
        artist_display = ", ".join(c.get("name", "").strip() for c in contributors if c.get("name"))
    else:
        artist_display = (artist_obj.get("name") or "").strip()

    duration_sec = raw.get("duration")
    return {
        "source": "deezer",
        "sourceId": str(raw.get("id") or ""),
        "title": (raw.get("title") or "").strip(),
        "artist": artist_display or (artist_obj.get("name") or "").strip(),
        "albumArtist": (album_artist_obj.get("name") or artist_obj.get("name") or "").strip(),
        "album": (album_obj.get("title") or "").strip(),
        "releaseDate": release_date,
        "year": _extract_year(release_date),
        "trackNumber": int(raw["track_position"]) if raw.get("track_position") else None,
        "trackTotal": int(album_obj["nb_tracks"]) if album_obj.get("nb_tracks") else None,
        "durationMs": int(duration_sec) * 1000 if duration_sec else None,
        "isrc": (raw.get("isrc") or "").strip().upper() or None,
        "explicit": bool(raw.get("explicit_lyrics")),
        "coverUrl": cover_url,
    }


def _enrich_deezer_track(track: dict[str, Any]) -> dict[str, Any]:
    """Fetch full Deezer track details to obtain ISRC, release_date, and track_position."""
    tid = track.get("sourceId")
    if not tid or track.get("source") != "deezer":
        return track
    full = _get_json(f"https://api.deezer.com/track/{tid}")
    if not full or "id" not in full:
        return track
    album_obj = full.get("album") or {}
    if album_obj.get("id") and not album_obj.get("release_date"):
        alb_full = _get_json(f"https://api.deezer.com/album/{album_obj['id']}")
        if alb_full and "id" in alb_full:
            album_obj = alb_full
    return _normalize_deezer_track(full, album_override=album_obj)


def _normalize_itunes_track(raw: dict[str, Any]) -> dict[str, Any]:
    release_date = (raw.get("releaseDate") or "")[:10] or None
    art = raw.get("artworkUrl100") or ""
    if art:
        art = art.replace("100x100bb", "1000x1000bb")
    return {
        "source": "itunes",
        "sourceId": str(raw.get("trackId") or ""),
        "title": (raw.get("trackName") or "").strip(),
        "artist": (raw.get("artistName") or "").strip(),
        "albumArtist": (raw.get("artistName") or "").strip(),
        "album": (raw.get("collectionName") or "").strip(),
        "releaseDate": release_date,
        "year": _extract_year(release_date),
        "trackNumber": int(raw["trackNumber"]) if raw.get("trackNumber") else None,
        "trackTotal": int(raw["trackCount"]) if raw.get("trackCount") else None,
        "durationMs": int(raw["trackTimeMillis"]) if raw.get("trackTimeMillis") else None,
        "isrc": None,
        "explicit": raw.get("trackExplicitness") == "explicit",
        "coverUrl": art or None,
    }


def search_track(query: str, limit: int = 5) -> list[dict[str, Any]]:
    results: list[dict[str, Any]] = []
    dz = _get_json("https://api.deezer.com/search/track", {"q": query, "limit": limit})
    if dz and dz.get("data"):
        for item in dz["data"][:limit]:
            results.append(_enrich_deezer_track(_normalize_deezer_track(item)))
        return results

    it = _get_json(
        "https://itunes.apple.com/search",
        {"term": query, "entity": "song", "limit": limit},
    )
    if it and it.get("results"):
        for item in it["results"][:limit]:
            results.append(_normalize_itunes_track(item))
    return results


def search_album(query: str, limit: int = 5) -> list[dict[str, Any]]:
    results: list[dict[str, Any]] = []
    dz = _get_json("https://api.deezer.com/search/album", {"q": query, "limit": limit})
    if dz and dz.get("data"):
        for item in dz["data"][:limit]:
            results.append({
                "source": "deezer",
                "sourceId": str(item.get("id") or ""),
                "album": (item.get("title") or "").strip(),
                "albumArtist": ((item.get("artist") or {}).get("name") or "").strip(),
                "trackTotal": int(item["nb_tracks"]) if item.get("nb_tracks") else None,
                "coverUrl": item.get("cover_xl") or item.get("cover_big") or item.get("cover_medium"),
                "year": None,
                "releaseDate": None,
            })
        return results

    it = _get_json(
        "https://itunes.apple.com/search",
        {"term": query, "entity": "album", "limit": limit},
    )
    if it and it.get("results"):
        for item in it["results"][:limit]:
            rd = (item.get("releaseDate") or "")[:10] or None
            art = (item.get("artworkUrl100") or "").replace("100x100bb", "1000x1000bb")
            results.append({
                "source": "itunes",
                "sourceId": str(item.get("collectionId") or ""),
                "album": (item.get("collectionName") or "").strip(),
                "albumArtist": (item.get("artistName") or "").strip(),
                "trackTotal": int(item["trackCount"]) if item.get("trackCount") else None,
                "coverUrl": art or None,
                "year": _extract_year(rd),
                "releaseDate": rd,
            })
    return results


def get_album_tracks(album_ref: dict[str, Any]) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    """Return (album_info, ordered_tracks) with real album track numbers."""
    src = album_ref.get("source")
    aid = album_ref.get("sourceId")
    if src == "deezer" and aid:
        alb = _get_json(f"https://api.deezer.com/album/{aid}")
        if alb and "id" in alb:
            rd = alb.get("release_date") or None
            album_info = {
                "source": "deezer",
                "sourceId": str(alb["id"]),
                "album": (alb.get("title") or "").strip(),
                "albumArtist": ((alb.get("artist") or {}).get("name") or "").strip(),
                "releaseDate": rd,
                "year": _extract_year(rd),
                "trackTotal": int(alb["nb_tracks"]) if alb.get("nb_tracks") else None,
                "coverUrl": alb.get("cover_xl") or alb.get("cover_big") or alb.get("cover_medium"),
            }
            raw_tracks = (alb.get("tracks") or {}).get("data") or []
            tracks: list[dict[str, Any]] = []
            for idx, item in enumerate(raw_tracks, start=1):
                enriched = _enrich_deezer_track(_normalize_deezer_track(item, album_override=alb))
                if not enriched.get("trackNumber"):
                    enriched["trackNumber"] = idx
                if not enriched.get("trackTotal"):
                    enriched["trackTotal"] = len(raw_tracks)
                tracks.append(enriched)
            return album_info, tracks

    if src == "itunes" and aid:
        data = _get_json("https://itunes.apple.com/lookup", {"id": aid, "entity": "song"})
        if data and data.get("results"):
            rows = data["results"]
            col = next((r for r in rows if r.get("wrapperType") == "collection"), {})
            rd = (col.get("releaseDate") or "")[:10] or album_ref.get("releaseDate")
            art = (col.get("artworkUrl100") or "").replace("100x100bb", "1000x1000bb")
            album_info = {
                "source": "itunes",
                "sourceId": str(aid),
                "album": (col.get("collectionName") or album_ref.get("album") or "").strip(),
                "albumArtist": (col.get("artistName") or album_ref.get("albumArtist") or "").strip(),
                "releaseDate": rd,
                "year": _extract_year(rd),
                "trackTotal": int(col["trackCount"]) if col.get("trackCount") else album_ref.get("trackTotal"),
                "coverUrl": art or album_ref.get("coverUrl"),
            }
            songs = [r for r in rows if r.get("wrapperType") == "track"]
            tracks = [_normalize_itunes_track(s) for s in songs]
            tracks.sort(key=lambda t: (t.get("trackNumber") or 999))
            return album_info, tracks

    return album_ref, []


def download_cover_bytes(url: str | None) -> bytes | None:
    if not url:
        return None
    try:
        resp = requests.get(url, headers={"User-Agent": USER_AGENT}, timeout=TIMEOUT)
        if resp.status_code == 200 and resp.content:
            return resp.content
    except Exception:
        pass
    return None
