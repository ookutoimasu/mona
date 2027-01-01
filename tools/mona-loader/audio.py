from __future__ import annotations

import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path
from typing import Any
from urllib.parse import quote_plus

import yt_dlp
from mutagen.id3 import APIC, ID3, ID3NoHeaderError, TALB, TDRC, TIT2, TPE1, TPE2, TRCK, TSRC, TXXX, USLT
from mutagen.mp4 import MP4, MP4Cover, MP4FreeForm

BAD_WORDS = (
    "live", "remix", "slowed", "reverb", "sped up", "speed up", "nightcore",
    "cover", "karaoke", "instrumental", "reaction", "lyrics video", "1 hour",
    "extended", "mashup", "acoustic", "clean", "edit", "teaser", "trailer",
    "backing track", "vocals only", "isolated", "acapella", "a cappella",
    "bass boosted", "8d audio", "piano version", "tutorial", "lesson",
    "минус", "караоке", "кавер", "432 hz", "432hz", "528 hz",
    "pitched", "earrape", "playalong", "play along", "bass tab",
    "guitar tab", "drumless", "カラオケ", "歌ってみた", "弾いてみた",
    "叩いてみた", "off vocal", "без мата", "цензура", "censored", "dance video",
)

NOISE_WORDS = {
    "the", "a", "an", "and", "or", "of", "in", "on", "to", "for", "with", "feat", "ft",
    "remaster", "remastered", "version", "from", "soundtrack", "original", "motion", "picture",
    "prod", "by",
}

VIDEO_PENALTY_WORDS = (
    "official video", "official music video", "music video", "official mv",
    "клип", "видеоклип", "official clip",
)


def find_ffmpeg_dir() -> str | None:
    ff = shutil.which("ffmpeg")
    if ff:
        return str(Path(ff).parent)
    local = Path(os.environ.get("LOCALAPPDATA", "")) / "Microsoft" / "WinGet" / "Packages"
    if local.exists():
        for p in local.rglob("ffmpeg.exe"):
            return str(p.parent)
    return None


def _clean_query(s: str) -> str:
    s = re.sub(r"\[[^\]]*\]", " ", s)
    s = re.sub(r"\((?:feat|ft|with|from|prod)[^)]*\)", " ", s, flags=re.I)
    s = re.sub(r"_+", " ", s)
    s = re.sub(r"\s+-\s+.*?(?:remaster|soundtrack|motion picture).*$", "", s, flags=re.I)
    return re.sub(r"\s+", " ", s).strip()


def youtube_search_url(artist: str, title: str) -> str:
    """Return a clickable YouTube search results URL for manual lookup."""
    query = f"{artist} {_clean_query(title)}".strip()
    return f"https://www.youtube.com/results?search_query={quote_plus(query)}"


def _title_tokens(s: str) -> set[str]:
    s = re.sub(r"\([^)]*\)|\[[^\]]*\]", " ", s.lower())
    toks = re.findall(r"[a-zа-яё0-9ぁ-んァ-ン一-龥]+", s)
    return {t for t in toks if len(t) >= 2 and t not in NOISE_WORDS}


def _artist_tokens(artist: str) -> set[str]:
    cleaned = re.sub(r"\([^)]*\)|\[[^\]]*\]", " ", (artist or "").lower())
    toks = re.findall(r"[a-zа-яё0-9ぁ-んァ-ン一-龥]+", cleaned)
    return {t for t in toks if len(t) >= 2 and t not in NOISE_WORDS}


def _score_candidate(
    entry: dict[str, Any],
    target_dur_sec: float | None,
    target_title: str,
    target_artist: str = "",
) -> tuple[bool, int, float, bool, str | None]:
    dur = entry.get("duration")
    if dur is None:
        return False, 9, 999999.0, True, "missing duration"
    diff = abs(float(dur) - target_dur_sec) if target_dur_sec else 0.0
    title_l = (entry.get("title") or "").lower()
    sp_title_l = target_title.lower()
    channel = (entry.get("channel") or entry.get("uploader") or "").lower()

    penalty = 0.0
    for bw in BAD_WORDS:
        if bw in title_l and bw not in sp_title_l:
            penalty += 50.0

    for vw in VIDEO_PENALTY_WORDS:
        if vw in title_l and vw not in sp_title_l:
            penalty += 6.0

    sp_toks = _title_tokens(target_title)
    yt_toks = _title_tokens(title_l)
    if sp_toks:
        overlap = len(sp_toks & yt_toks) / len(sp_toks)
        if overlap == 0:
            penalty += 100.0
        elif overlap < 0.5 and len(sp_toks) >= 2:
            penalty += 45.0

    art_toks = _artist_tokens(target_artist)
    ch_toks = _title_tokens(channel)
    artist_in_channel = bool(art_toks & ch_toks) if art_toks else False
    artist_in_title = bool(art_toks & yt_toks) if art_toks else False
    is_topic = channel.endswith("- topic")

    tier = 2
    if art_toks:
        if artist_in_channel and is_topic:
            tier = 0
            penalty -= 2.0
        elif artist_in_channel:
            tier = 1
            penalty -= 1.2
        elif artist_in_title:
            tier = 2
            if "official audio" in title_l:
                penalty -= 1.0
        else:
            tier = 9
            penalty += 60.0
    else:
        if is_topic:
            tier = 0
            penalty -= 0.8
        elif "official" in channel or "vevo" in channel:
            tier = 1
            penalty -= 0.3

    reasons: list[str] = []
    if target_dur_sec is not None and diff > 3.0:
        reasons.append(f"duration diff {diff:.1f}s")
    if art_toks and not is_topic and not artist_in_channel:
        reasons.append("non-topic channel")

    uncertain = bool(reasons)
    return (penalty < 25.0), tier, diff + penalty, uncertain, (", ".join(reasons) if reasons else None)


def search_youtube(meta: dict[str, Any], tolerance_sec: float = 4.0) -> list[dict[str, Any]]:
    title = meta.get("title") or ""
    artist = meta.get("albumArtist") or meta.get("artist") or ""
    target_dur = (meta["durationMs"] / 1000.0) if meta.get("durationMs") else None
    clean_title = _clean_query(title)
    queries = [
        f"ytsearch8:{artist} - {clean_title} topic",
        f"ytsearch8:{artist} - {clean_title} official audio",
        f"ytsearch8:{artist} {clean_title}",
    ]
    opts = {
        "quiet": True,
        "no_warnings": True,
        "extract_flat": True,
        "skip_download": True,
    }
    seen: set[str] = set()
    candidates: list[dict[str, Any]] = []
    with yt_dlp.YoutubeDL(opts) as ydl:
        for q in queries:
            try:
                info = ydl.extract_info(q, download=False)
            except Exception:
                continue
            for entry in (info or {}).get("entries") or []:
                if not entry:
                    continue
                vid = entry.get("id")
                if not vid or vid in seen:
                    continue
                seen.add(vid)
                ok, tier, score, uncertain, reason = _score_candidate(entry, target_dur, title, artist)
                if not ok:
                    continue
                dur = entry.get("duration")
                if target_dur and dur is not None and abs(float(dur) - target_dur) > tolerance_sec:
                    continue
                candidates.append({
                    "url": entry.get("url") or f"https://www.youtube.com/watch?v={vid}",
                    "title": entry.get("title") or "",
                    "duration": float(dur) if dur is not None else None,
                    "channel": entry.get("channel") or entry.get("uploader") or "",
                    "tier": tier,
                    "score": score,
                    "uncertain": uncertain,
                    "uncertainReason": reason,
                })
    candidates.sort(key=lambda c: (c["tier"], c["score"]))
    return candidates


def download_audio_m4a(youtube_url: str, dest_m4a: Path) -> bool:
    """Download best audio and remux/convert to faststart .m4a (moov at byte 0)."""
    ffmpeg_dir = find_ffmpeg_dir()
    dest_m4a.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="mona_dl_") as tmp_dir:
        tmp_path = Path(tmp_dir)
        out_tmpl = str(tmp_path / "audio.%(ext)s")
        raw_m4a = tmp_path / "audio.m4a"
        plans = [
            (None, "bestaudio[ext=m4a]/bestaudio/best"),
            (["android_vr", "tv"], "bestaudio/best"),
            (["ios", "web"], "bestaudio/best"),
        ]
        last_err: Exception | None = None
        for clients, fmt in plans:
            opts: dict[str, Any] = {
                "format": fmt,
                "outtmpl": out_tmpl,
                "quiet": True,
                "no_warnings": True,
                "noprogress": True,
                "postprocessors": [
                    {
                        "key": "FFmpegExtractAudio",
                        "preferredcodec": "m4a",
                        "preferredquality": "0",
                    }
                ],
            }
            if ffmpeg_dir:
                opts["ffmpeg_location"] = ffmpeg_dir
            if clients:
                opts["extractor_args"] = {"youtube": {"player_client": clients}}
            try:
                with yt_dlp.YoutubeDL(opts) as ydl:
                    ydl.download([youtube_url])
                if raw_m4a.exists():
                    last_err = None
                    break
            except Exception as e:
                last_err = e
                continue

        if last_err is not None and not raw_m4a.exists():
            raise last_err
        if not raw_m4a.exists():
            return False

        # Ensure moov atom sits at byte 0 for instant HTTP Range parsing in Mona.
        ffmpeg_exe = str(Path(ffmpeg_dir) / "ffmpeg.exe") if ffmpeg_dir else "ffmpeg"
        fast_m4a = tmp_path / "audio_fast.m4a"
        try:
            proc = subprocess.run(
                [ffmpeg_exe, "-y", "-i", str(raw_m4a), "-c", "copy", "-movflags", "+faststart", str(fast_m4a)],
                capture_output=True,
                check=False,
            )
            chosen = fast_m4a if proc.returncode == 0 and fast_m4a.exists() else raw_m4a
        except Exception:
            chosen = raw_m4a

        shutil.copy2(chosen, dest_m4a)
    return dest_m4a.exists()


def _detect_image_format(data: bytes) -> tuple[int, str]:
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return MP4Cover.FORMAT_PNG, "image/png"
    return MP4Cover.FORMAT_JPEG, "image/jpeg"


def tag_audio_file(
    path: Path,
    meta: dict[str, Any],
    mona_id: str,
    cover_bytes: bytes | None = None,
    lyrics_text: str | None = None,
) -> None:
    """Write full metadata, Mona ID, artwork, and lyrics to .m4a or .mp3."""
    ext = path.suffix.lower()
    if ext == ".m4a":
        audio = MP4(str(path))
        audio.clear()
        if meta.get("title"):
            audio["\xa9nam"] = [str(meta["title"])]
        if meta.get("artist"):
            audio["\xa9ART"] = [str(meta["artist"])]
        if meta.get("albumArtist"):
            audio["aART"] = [str(meta["albumArtist"])]
        if meta.get("album"):
            audio["\xa9alb"] = [str(meta["album"])]
        if meta.get("releaseDate"):
            audio["\xa9day"] = [str(meta["releaseDate"])]
        elif meta.get("year"):
            audio["\xa9day"] = [str(meta["year"])]
        if meta.get("trackNumber"):
            audio["trkn"] = [(int(meta["trackNumber"]), int(meta.get("trackTotal") or 0))]
        if meta.get("explicit") is not None:
            audio["rtng"] = [1 if meta["explicit"] else 0]
        if meta.get("isrc"):
            audio["----:com.apple.iTunes:ISRC"] = [MP4FreeForm(str(meta["isrc"]).encode("utf-8"))]
        audio["----:com.mona:id"] = [MP4FreeForm(mona_id.encode("utf-8"))]
        if cover_bytes:
            fmt, _ = _detect_image_format(cover_bytes)
            audio["covr"] = [MP4Cover(cover_bytes, imageformat=fmt)]
        if lyrics_text:
            audio["\xa9lyr"] = [lyrics_text]
        audio.save()
        return

    if ext == ".mp3":
        try:
            tags = ID3(str(path))
        except ID3NoHeaderError:
            tags = ID3()
        if meta.get("title"):
            tags.delall("TIT2")
            tags.add(TIT2(encoding=3, text=[str(meta["title"])]))
        if meta.get("artist"):
            tags.delall("TPE1")
            tags.add(TPE1(encoding=3, text=[str(meta["artist"])]))
        if meta.get("albumArtist"):
            tags.delall("TPE2")
            tags.add(TPE2(encoding=3, text=[str(meta["albumArtist"])]))
        if meta.get("album"):
            tags.delall("TALB")
            tags.add(TALB(encoding=3, text=[str(meta["album"])]))
        date_val = meta.get("releaseDate") or (str(meta["year"]) if meta.get("year") else None)
        if date_val:
            tags.delall("TDRC")
            tags.add(TDRC(encoding=3, text=[str(date_val)]))
        if meta.get("trackNumber"):
            total = meta.get("trackTotal")
            trck_str = f"{int(meta['trackNumber'])}/{int(total)}" if total else str(int(meta["trackNumber"]))
            tags.delall("TRCK")
            tags.add(TRCK(encoding=3, text=[trck_str]))
        if meta.get("isrc"):
            tags.delall("TSRC")
            tags.add(TSRC(encoding=3, text=[str(meta["isrc"])]))
        tags.add(TXXX(encoding=3, desc="MONA_ID", text=[mona_id]))
        if cover_bytes:
            _, mime = _detect_image_format(cover_bytes)
            tags.delall("APIC")
            tags.add(APIC(encoding=3, mime=mime, type=3, desc="Cover", data=cover_bytes))
        if lyrics_text:
            tags.delall("USLT")
            tags.add(USLT(encoding=3, lang="eng", desc="", text=lyrics_text))
        tags.save(str(path), v2_version=3)


def embed_mona_id_only(
    path: Path,
    mona_id: str,
    fallback_meta: dict[str, Any] | None = None,
    cover_path: Path | None = None,
    lyrics_path: Path | None = None,
) -> dict[str, bool]:
    """Safely embed Mona ID without destroying existing tags/covers/lyrics.
    Fills missing cover/lyrics/basic tags from fallback_meta if available.
    Returns dict {hasCover, hasLyrics}.
    """
    ext = path.suffix.lower()
    cover_bytes = cover_path.read_bytes() if (cover_path and cover_path.exists()) else None
    lyrics_text = lyrics_path.read_text(encoding="utf-8", errors="replace") if (lyrics_path and lyrics_path.exists()) else None

    if ext == ".m4a":
        audio = MP4(str(path))
        changed = False
        existing_id = audio.get("----:com.mona:id")
        if not existing_id or bytes(existing_id[0]).decode("utf-8", errors="ignore") != mona_id:
            audio["----:com.mona:id"] = [MP4FreeForm(mona_id.encode("utf-8"))]
            changed = True
        if fallback_meta:
            for key, tag in (
                ("title", "\xa9nam"),
                ("artist", "\xa9ART"),
                ("albumArtist", "aART"),
                ("album", "\xa9alb"),
            ):
                if fallback_meta.get(key) and not audio.get(tag):
                    audio[tag] = [str(fallback_meta[key])]
                    changed = True
            if not audio.get("\xa9day") and (fallback_meta.get("releaseDate") or fallback_meta.get("year")):
                audio["\xa9day"] = [str(fallback_meta.get("releaseDate") or fallback_meta.get("year"))]
                changed = True
            if not audio.get("----:com.apple.iTunes:ISRC") and fallback_meta.get("isrc"):
                audio["----:com.apple.iTunes:ISRC"] = [MP4FreeForm(str(fallback_meta["isrc"]).encode("utf-8"))]
                changed = True
        if not audio.get("covr") and cover_bytes:
            fmt, _ = _detect_image_format(cover_bytes)
            audio["covr"] = [MP4Cover(cover_bytes, imageformat=fmt)]
            changed = True
        if not audio.get("\xa9lyr") and lyrics_text:
            audio["\xa9lyr"] = [lyrics_text]
            changed = True
        if changed:
            audio.save()
        return {"hasCover": bool(audio.get("covr")), "hasLyrics": bool(audio.get("\xa9lyr"))}

    if ext == ".mp3":
        try:
            tags = ID3(str(path))
        except ID3NoHeaderError:
            tags = ID3()
        changed = False
        existing_txxx = [f for f in tags.getall("TXXX") if f.desc == "MONA_ID"]
        if not existing_txxx or existing_txxx[0].text != [mona_id]:
            tags.add(TXXX(encoding=3, desc="MONA_ID", text=[mona_id]))
            changed = True
        if fallback_meta:
            if fallback_meta.get("title") and not tags.getall("TIT2"):
                tags.add(TIT2(encoding=3, text=[str(fallback_meta["title"])]))
                changed = True
            if fallback_meta.get("artist") and not tags.getall("TPE1"):
                tags.add(TPE1(encoding=3, text=[str(fallback_meta["artist"])]))
                changed = True
            if fallback_meta.get("albumArtist") and not tags.getall("TPE2"):
                tags.add(TPE2(encoding=3, text=[str(fallback_meta["albumArtist"])]))
                changed = True
            if fallback_meta.get("album") and not tags.getall("TALB"):
                tags.add(TALB(encoding=3, text=[str(fallback_meta["album"])]))
                changed = True
            if not tags.getall("TDRC") and (fallback_meta.get("releaseDate") or fallback_meta.get("year")):
                tags.add(TDRC(encoding=3, text=[str(fallback_meta.get("releaseDate") or fallback_meta.get("year"))]))
                changed = True
            if not tags.getall("TSRC") and fallback_meta.get("isrc"):
                tags.add(TSRC(encoding=3, text=[str(fallback_meta["isrc"])]))
                changed = True
        if not tags.getall("APIC") and cover_bytes:
            _, mime = _detect_image_format(cover_bytes)
            tags.add(APIC(encoding=3, mime=mime, type=3, desc="Cover", data=cover_bytes))
            changed = True
        if not tags.getall("USLT") and lyrics_text:
            tags.add(USLT(encoding=3, lang="eng", desc="", text=lyrics_text))
            changed = True
        if changed:
            tags.save(str(path), v2_version=3)
        return {"hasCover": bool(tags.getall("APIC")), "hasLyrics": bool(tags.getall("USLT"))}

    return {"hasCover": False, "hasLyrics": False}


def embed_lyrics_only(path: Path, lyrics_text: str) -> bool:
    """Embed lyrics (©lyr / USLT) without modifying covers or other tags."""
    if not lyrics_text or not path.exists():
        return False
    ext = path.suffix.lower()
    if ext == ".m4a":
        audio = MP4(str(path))
        audio["\xa9lyr"] = [lyrics_text]
        audio.save()
        return True
    if ext == ".mp3":
        try:
            tags = ID3(str(path))
        except ID3NoHeaderError:
            tags = ID3()
        tags.delall("USLT")
        tags.add(USLT(encoding=3, lang="eng", desc="", text=lyrics_text))
        tags.save(str(path), v2_version=3)
        return True
    return False


def _first_str(val: Any) -> str | None:
    if val is None:
        return None
    if isinstance(val, (list, tuple)):
        return str(val[0]).strip() if val else None
    return str(val).strip() or None


def read_existing_tags(path: Path) -> dict[str, Any]:
    """Read basic tags, duration, cover/lyrics presence from any mutagen-supported audio file."""
    from mutagen import File as MutagenFile

    meta: dict[str, Any] = {
        "title": None,
        "artist": None,
        "albumArtist": None,
        "album": None,
        "year": None,
        "releaseDate": None,
        "trackNumber": None,
        "durationMs": None,
        "isrc": None,
        "hasCover": False,
        "hasLyrics": False,
    }
    ext = path.suffix.lower()
    try:
        af = MutagenFile(str(path))
    except Exception:
        af = None

    if af is not None:
        if getattr(af, "info", None) and getattr(af.info, "length", None):
            meta["durationMs"] = int(round(float(af.info.length) * 1000.0))
        tags = getattr(af, "tags", None)
        if tags is not None:
            if ext in (".m4a", ".mp4"):
                meta["title"] = _first_str(tags.get("\xa9nam"))
                meta["artist"] = _first_str(tags.get("\xa9ART"))
                meta["albumArtist"] = _first_str(tags.get("aART"))
                meta["album"] = _first_str(tags.get("\xa9alb"))
                rd = _first_str(tags.get("\xa9day"))
                meta["releaseDate"] = rd
                if rd and len(rd) >= 4 and rd[:4].isdigit():
                    meta["year"] = int(rd[:4])
                trkn = tags.get("trkn")
                if trkn and isinstance(trkn[0], tuple) and trkn[0][0]:
                    meta["trackNumber"] = int(trkn[0][0])
                isrc_atom = tags.get("----:com.apple.iTunes:ISRC")
                if isrc_atom:
                    meta["isrc"] = bytes(isrc_atom[0]).decode("utf-8", errors="ignore").strip().upper() or None
                meta["hasCover"] = bool(tags.get("covr"))
                meta["hasLyrics"] = bool(tags.get("\xa9lyr"))
            elif ext == ".mp3":
                meta["title"] = _first_str(tags.get("TIT2"))
                meta["artist"] = _first_str(tags.get("TPE1"))
                meta["albumArtist"] = _first_str(tags.get("TPE2"))
                meta["album"] = _first_str(tags.get("TALB"))
                rd = _first_str(tags.get("TDRC"))
                meta["releaseDate"] = rd
                if rd and len(rd) >= 4 and rd[:4].isdigit():
                    meta["year"] = int(rd[:4])
                trck = _first_str(tags.get("TRCK"))
                if trck:
                    num = trck.split("/")[0].strip()
                    if num.isdigit():
                        meta["trackNumber"] = int(num)
                tsrc = _first_str(tags.get("TSRC"))
                if tsrc:
                    meta["isrc"] = tsrc.upper()
                meta["hasCover"] = bool(tags.getall("APIC")) if hasattr(tags, "getall") else False
                meta["hasLyrics"] = bool(tags.getall("USLT")) if hasattr(tags, "getall") else False
            else:
                meta["title"] = _first_str(tags.get("title"))
                meta["artist"] = _first_str(tags.get("artist"))
                meta["albumArtist"] = _first_str(tags.get("albumartist"))
                meta["album"] = _first_str(tags.get("album"))
                rd = _first_str(tags.get("date"))
                meta["releaseDate"] = rd
                if rd and len(rd) >= 4 and rd[:4].isdigit():
                    meta["year"] = int(rd[:4])
                trck = _first_str(tags.get("tracknumber"))
                if trck:
                    num = trck.split("/")[0].strip()
                    if num.isdigit():
                        meta["trackNumber"] = int(num)
                isrc = _first_str(tags.get("isrc"))
                if isrc:
                    meta["isrc"] = isrc.upper()
                meta["hasCover"] = bool(getattr(af, "pictures", None)) or bool(tags.get("metadata_block_picture"))
                meta["hasLyrics"] = bool(tags.get("lyrics") or tags.get("unsyncedlyrics"))

    # Filename fallback (strip leading track index like "01 - ").
    if not meta["title"] or not meta["artist"]:
        stem = re.sub(r"^\d{1,4}\s*[-._]\s*", "", path.stem).strip()
        if " - " in stem:
            a, t = stem.split(" - ", 1)
            meta["artist"] = meta["artist"] or a.strip()
            meta["title"] = meta["title"] or t.strip()
        else:
            meta["title"] = meta["title"] or stem

    meta["artist"] = meta["artist"] or "Unknown Artist"
    meta["albumArtist"] = meta["albumArtist"] or meta["artist"]
    meta["album"] = meta["album"] or "Single"
    return meta
