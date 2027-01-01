from __future__ import annotations

import argparse
import csv
import re
import shutil
import sys
from pathlib import Path
from typing import Any

from artists import ArtistPhotoStore, split_artists
from audio import (
    download_audio_m4a,
    embed_lyrics_only,
    embed_mona_id_only,
    read_existing_tags,
    search_youtube,
    tag_audio_file,
    youtube_search_url,
)
from catalog import Catalog, PlaylistStore, utc_now_iso
from config import (
    AUDIO_EXTENSIONS,
    app_dir,
    artists_index_path,
    canonical_relative_path,
    catalog_path,
    playlists_dir,
    resolve_music_root,
)
from lyrics import fetch_lyrics_detailed
from metadata import download_cover_bytes, get_album_tracks, search_album, search_track

if sys.platform == "win32":
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass


def _fmt_dur(ms: int | None) -> str:
    if not ms:
        return "?:??"
    s = max(0, int(round(ms / 1000.0)))
    return f"{s // 60}:{s % 60:02d}"


def _parse_duration_to_ms(raw: str | None) -> int | None:
    if not raw:
        return None
    s = str(raw).strip()
    if not s:
        return None
    if ":" in s:
        parts = s.split(":")
        try:
            nums = [float(p) for p in parts]
        except ValueError:
            return None
        if len(nums) == 2:
            return int(round((nums[0] * 60 + nums[1]) * 1000))
        if len(nums) == 3:
            return int(round((nums[0] * 3600 + nums[1] * 60 + nums[2]) * 1000))
        return None
    try:
        val = float(s.replace(",", "."))
    except ValueError:
        return None
    if val <= 0:
        return None
    return int(round(val if val > 3600 else val * 1000))


def _print_review_log(review_log: list[tuple[dict[str, Any], dict[str, Any]]]) -> None:
    if not review_log:
        return
    print("\n=== Needs review ===")
    for entry, cand in review_log:
        reason = cand.get("uncertainReason") or "uncertain match"
        print(
            f"  [REVIEW] {entry.get('monaId')} | {entry.get('artist')} - {entry.get('title')} "
            f"| {reason} | yt='{cand.get('title')}' ({cand.get('channel')}, {cand.get('duration')}s)"
        )


MANUAL_FALLBACK_TIP = (
    "для успешного скачивания можете воспользоваться расширением Nova Video Saver, для скачивания с youtube:\n"
    "https://github.com/confeden/Nova-Video-Saver/releases/tag/v1.10\n"
    "\n"
    "или телеграмм-загрузчиками:\n"
    "@kpacu8omusic_bot для YouTube и @yndxapp для Яндекс.Музыки"
)


def _print_and_save_not_found(
    root: Path,
    not_found_log: list[dict[str, Any]],
    dry_run: bool = False,
    report_name: str = "not_found.md",
) -> None:
    if not not_found_log:
        return
    print("\n=== Not found — click to search YouTube ===")
    lines = ["# Tracks not found on YouTube", ""]
    for item in not_found_log:
        label = f"{item['artist']} - {item['title']} ({item['duration']})"
        url = item["searchUrl"]
        print(f"  [MISS] {label} -> {url}")
        lines.append(f"- [{label}]({url})")
    print(f"\n{MANUAL_FALLBACK_TIP}")
    lines.extend(["", MANUAL_FALLBACK_TIP])
    if not dry_run:
        out_dir = app_dir(root)
        out_dir.mkdir(parents=True, exist_ok=True)
        out_path = out_dir / report_name
        out_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(f"  Saved report: {out_path}")


def _print_duplicates(dups: list[tuple[str, dict[str, Any]]]) -> None:
    print("Possible duplicate(s) already in library:")
    for kind, entry in dups[:5]:
        print(
            f"  [{kind}] {entry['monaId']} | {entry.get('artist')} - {entry.get('title')} "
            f"| {entry.get('album')} ({entry.get('year')}) | {_fmt_dur(entry.get('durationMs'))}"
        )
        print(f"      -> {entry.get('relativePath')}")


def _decide_duplicate(dups: list[tuple[str, dict[str, Any]]], policy: str, dry_run: bool) -> str:
    _print_duplicates(dups)
    if policy == "skip":
        return "skip"
    if policy == "force":
        return "download"
    if dry_run or not sys.stdin.isatty():
        print("[INFO] Non-interactive mode with --on-duplicate=ask -> skipping duplicate.")
        return "skip"
    ans = input("Track already exists. Add another copy anyway? [y/N]: ").strip().lower()
    return "download" if ans in ("y", "yes") else "skip"


def _add_to_playlist(root: Path, playlist_name: str | None, entries: list[dict[str, Any]], dry_run: bool) -> None:
    if not playlist_name or not entries:
        return
    store = PlaylistStore(playlists_dir(root))
    pl, pl_path = store.load_or_create(playlist_name)
    added = store.add_tracks(pl, entries, dedupe=True)
    if dry_run:
        print(f"[DRY-RUN] Would add {added} track(s) to playlist '{playlist_name}' ({pl_path.name}).")
    else:
        store.save(pl, pl_path)
        print(f"[PLAYLIST] Added {added} track(s) to '{playlist_name}' ({pl_path.name}).")


def _ingest_single_track(
    root: Path,
    meta: dict[str, Any],
    catalog: Catalog,
    on_duplicate: str,
    dry_run: bool,
    review_log: list[tuple[dict[str, Any], dict[str, Any]]] | None = None,
    not_found_log: list[dict[str, Any]] | None = None,
    tolerance_sec: float = 4.0,
    youtube_url: str | None = None,
) -> dict[str, Any] | None:
    print(
        f"\nTrack: {meta.get('artist')} - {meta.get('title')} | "
        f"{meta.get('album')} ({meta.get('year')}) | {_fmt_dur(meta.get('durationMs'))} | "
        f"ISRC: {meta.get('isrc') or 'none'}"
    )
    dups = catalog.find_duplicates(
        title=meta.get("title"),
        artist=meta.get("artist"),
        album=meta.get("album"),
        year=meta.get("year"),
        isrc=meta.get("isrc"),
        duration_ms=meta.get("durationMs"),
        album_artist=meta.get("albumArtist"),
    )
    disambiguator: str | None = None
    if dups:
        action = _decide_duplicate(dups, on_duplicate, dry_run)
        if action == "skip":
            return dups[0][1]
        disambiguator = "dup"

    mona_id = catalog.allocate_mona_id()
    if disambiguator:
        disambiguator = mona_id
    rel_path = canonical_relative_path(
        album_artist=meta.get("albumArtist") or meta.get("artist"),
        year=meta.get("year"),
        album=meta.get("album"),
        track_number=meta.get("trackNumber"),
        title=meta.get("title"),
        ext="m4a",
        disambiguator=disambiguator,
    )
    dest_abs = root / rel_path

    if dry_run:
        print(f"[DRY-RUN] Would download {mona_id} -> {rel_path}")
        return {
            "monaId": mona_id,
            "relativePath": str(rel_path).replace("\\", "/"),
            "isrc": meta.get("isrc"),
            "title": meta.get("title"),
            "artist": meta.get("artist"),
            "album": meta.get("album"),
        }

    if youtube_url:
        best = {"url": youtube_url, "title": "manual URL", "channel": "manual", "duration": None, "uncertain": False}
    else:
        cands = search_youtube(meta, tolerance_sec=tolerance_sec)
        if not cands:
            search_link = youtube_search_url(
                meta.get("albumArtist") or meta.get("artist") or "",
                meta.get("title") or "",
            )
            print(f"[NOT FOUND] No YouTube audio within ±{tolerance_sec:g}s.")
            print(f"  Search YouTube: {search_link}")
            if not_found_log is not None:
                not_found_log.append(
                    {
                        "artist": meta.get("artist") or meta.get("albumArtist") or "",
                        "title": meta.get("title") or "",
                        "album": meta.get("album") or "",
                        "year": meta.get("year"),
                        "duration": _fmt_dur(meta.get("durationMs")),
                        "searchUrl": search_link,
                    }
                )
            return None
        best = cands[0]

    uncertain_tag = f" [REVIEW: {best.get('uncertainReason')}]" if best.get("uncertain") else ""
    print(f"  YouTube: {best['title']} ({best['channel']}, {best['duration']}s){uncertain_tag}")

    if not download_audio_m4a(best["url"], dest_abs):
        search_link = youtube_search_url(
            meta.get("albumArtist") or meta.get("artist") or "",
            meta.get("title") or "",
        )
        print("[ERROR] Download failed.")
        print(f"  Search YouTube: {search_link}")
        if not_found_log is not None:
            not_found_log.append(
                {
                    "artist": meta.get("artist") or meta.get("albumArtist") or "",
                    "title": meta.get("title") or "",
                    "album": meta.get("album") or "",
                    "year": meta.get("year"),
                    "duration": _fmt_dur(meta.get("durationMs")),
                    "searchUrl": search_link,
                }
            )
        return None

    cover_bytes = download_cover_bytes(meta.get("coverUrl"))
    lyrics_text, is_synced, lyrics_source = fetch_lyrics_detailed(
        artist=meta.get("artist") or "",
        title=meta.get("title") or "",
        album=meta.get("album"),
        duration_ms=meta.get("durationMs"),
    )
    tag_audio_file(dest_abs, meta, mona_id=mona_id, cover_bytes=cover_bytes, lyrics_text=lyrics_text)

    entry = {
        "monaId": mona_id,
        "sourceKey": f"{meta.get('source', 'manual')}:{meta.get('sourceId', mona_id)}",
        "relativePath": str(rel_path).replace("\\", "/"),
        "isrc": meta.get("isrc"),
        "title": meta.get("title"),
        "artist": meta.get("artist"),
        "albumArtist": meta.get("albumArtist"),
        "album": meta.get("album"),
        "year": meta.get("year"),
        "releaseDate": meta.get("releaseDate"),
        "trackNumber": meta.get("trackNumber"),
        "trackTotal": meta.get("trackTotal"),
        "durationMs": meta.get("durationMs"),
        "format": "m4a",
        "hasCover": bool(cover_bytes),
        "hasLyrics": bool(lyrics_text),
        "hasSyncedLyrics": bool(is_synced),
        "lyricsSource": lyrics_source,
        "youtubeUrl": best["url"],
        "addedAt": utc_now_iso(),
    }
    catalog.upsert_track(entry)
    catalog.save()

    photo_store = ArtistPhotoStore(artists_index_path(root))
    photo_store.ensure_for_track_artist(meta.get("artist"))
    if meta.get("albumArtist") and meta.get("albumArtist") != meta.get("artist"):
        photo_store.ensure_for_track_artist(meta.get("albumArtist"))
    if photo_store.dirty:
        photo_store.save()

    if best.get("uncertain") and review_log is not None:
        review_log.append((entry, best))
    lyr_label = f"{'synced' if is_synced else 'plain'}({lyrics_source or 'unknown'})" if lyrics_text else "no"
    print(f"  [SAVED] {mona_id} -> {rel_path} (cover={'yes' if cover_bytes else 'no'}, lyrics={lyr_label})")
    return entry


def cmd_track(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    catalog = Catalog(catalog_path(root))
    override_dur_ms = _parse_duration_to_ms(args.duration)
    search_q = f"{args.artist} {args.query}".strip() if args.artist else args.query
    hits = search_track(search_q, limit=5)

    chosen: dict[str, Any] | None = None
    if hits:
        if override_dur_ms:
            hits_with_dur = [h for h in hits if h.get("durationMs")]
            if hits_with_dur:
                chosen = min(hits_with_dur, key=lambda h: abs(int(h["durationMs"]) - override_dur_ms))
        if chosen is None:
            chosen = hits[0]
        if len(hits) > 1 and not override_dur_ms and not args.dry_run and sys.stdin.isatty():
            print("Select track:")
            for i, h in enumerate(hits, start=1):
                print(
                    f"  {i}. {h.get('artist')} - {h.get('title')} | "
                    f"{h.get('album')} ({h.get('year')}) | {_fmt_dur(h.get('durationMs'))}"
                )
            pick = input("Choice [1]: ").strip()
            if pick.isdigit() and 1 <= int(pick) <= len(hits):
                chosen = hits[int(pick) - 1]
    elif args.artist:
        chosen = {
            "source": "manual",
            "sourceId": re.sub(r"\W+", "_", f"{args.artist}_{args.query}").strip("_").lower(),
            "title": args.query.strip(),
            "artist": args.artist.strip(),
            "albumArtist": args.artist.strip(),
            "album": (args.album or "Single").strip(),
            "year": args.year,
            "releaseDate": str(args.year) if args.year else None,
            "durationMs": override_dur_ms,
            "isrc": None,
            "coverUrl": None,
        }
    else:
        print(f"No metadata found for: {args.query}")
        return 1

    if args.artist:
        chosen["artist"] = args.artist.strip()
        chosen["albumArtist"] = args.artist.strip()
    if args.album:
        chosen["album"] = args.album.strip()
    if args.year is not None:
        chosen["year"] = args.year
        chosen["releaseDate"] = str(args.year)
    if override_dur_ms is not None:
        chosen["durationMs"] = override_dur_ms

    review_log: list[tuple[dict[str, Any], dict[str, Any]]] = []
    not_found_log: list[dict[str, Any]] = []
    entry = _ingest_single_track(
        root,
        chosen,
        catalog,
        args.on_duplicate,
        args.dry_run,
        review_log=review_log,
        not_found_log=not_found_log,
        tolerance_sec=args.tolerance,
        youtube_url=args.youtube_url,
    )
    if entry:
        _add_to_playlist(root, args.playlist, [entry], args.dry_run)
        _print_review_log(review_log)
        return 0
    _print_and_save_not_found(root, not_found_log, dry_run=args.dry_run)
    return 1


def cmd_import_local(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    source = Path(args.source_path).expanduser().resolve()
    if not source.exists():
        print(f"Source path not found: {source}")
        return 1

    if source.is_file():
        files = [source] if source.suffix.lower() in AUDIO_EXTENSIONS else []
    else:
        files = sorted(p for p in source.rglob("*") if p.is_file() and p.suffix.lower() in AUDIO_EXTENSIONS)

    if not files:
        print("No supported audio files found.")
        return 1

    catalog = Catalog(catalog_path(root))
    photo_store = ArtistPhotoStore(artists_index_path(root))
    collected: list[dict[str, Any]] = []

    for fpath in files:
        meta = read_existing_tags(fpath)
        if args.artist:
            meta["artist"] = args.artist.strip()
            meta["albumArtist"] = args.artist.strip()
        if args.album:
            meta["album"] = args.album.strip()
        if args.year is not None:
            meta["year"] = args.year
            meta["releaseDate"] = str(args.year)

        print(
            f"\nLocal file: {fpath.name} -> {meta.get('artist')} - {meta.get('title')} "
            f"| {meta.get('album')} ({meta.get('year')}) | {_fmt_dur(meta.get('durationMs'))}"
        )
        dups = catalog.find_duplicates(
            title=meta.get("title"),
            artist=meta.get("artist"),
            album=meta.get("album"),
            year=meta.get("year"),
            isrc=meta.get("isrc"),
            duration_ms=meta.get("durationMs"),
            album_artist=meta.get("albumArtist"),
        )
        disambiguator: str | None = None
        if dups:
            action = _decide_duplicate(dups, args.on_duplicate, args.dry_run)
            if action == "skip":
                collected.append(dups[0][1])
                continue
            disambiguator = "dup"

        mona_id = catalog.allocate_mona_id()
        if disambiguator:
            disambiguator = mona_id
        rel_path = canonical_relative_path(
            album_artist=meta.get("albumArtist") or meta.get("artist"),
            year=meta.get("year"),
            album=meta.get("album"),
            track_number=meta.get("trackNumber"),
            title=meta.get("title"),
            ext=fpath.suffix.lower().lstrip("."),
            disambiguator=disambiguator,
        )
        dest_abs = root / rel_path

        if args.dry_run:
            print(f"[DRY-RUN] Would copy {mona_id} -> {rel_path}")
            collected.append({
                "monaId": mona_id,
                "relativePath": str(rel_path).replace("\\", "/"),
                "isrc": meta.get("isrc"),
                "title": meta.get("title"),
                "artist": meta.get("artist"),
                "album": meta.get("album"),
            })
            continue

        dest_abs.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(fpath, dest_abs)
        tag_info = embed_mona_id_only(dest_abs, mona_id=mona_id, fallback_meta=meta)
        has_cover = bool(meta.get("hasCover") or tag_info.get("hasCover"))
        has_lyrics = bool(meta.get("hasLyrics") or tag_info.get("hasLyrics"))
        has_synced = False
        lyrics_source: str | None = "embedded" if has_lyrics else None

        if args.fetch_lyrics and not has_lyrics:
            ltext, is_synced, lsrc = fetch_lyrics_detailed(
                artist=meta.get("artist") or "",
                title=meta.get("title") or "",
                album=meta.get("album"),
                duration_ms=meta.get("durationMs"),
            )
            if ltext and embed_lyrics_only(dest_abs, ltext):
                has_lyrics = True
                has_synced = bool(is_synced)
                lyrics_source = lsrc

        entry = {
            "monaId": mona_id,
            "sourceKey": f"local:{fpath.name}",
            "relativePath": str(rel_path).replace("\\", "/"),
            "isrc": meta.get("isrc"),
            "title": meta.get("title"),
            "artist": meta.get("artist"),
            "albumArtist": meta.get("albumArtist"),
            "album": meta.get("album"),
            "year": meta.get("year"),
            "releaseDate": meta.get("releaseDate"),
            "trackNumber": meta.get("trackNumber"),
            "durationMs": meta.get("durationMs"),
            "format": fpath.suffix.lower().lstrip("."),
            "hasCover": has_cover,
            "hasLyrics": has_lyrics,
            "hasSyncedLyrics": has_synced,
            "lyricsSource": lyrics_source,
            "addedAt": utc_now_iso(),
        }
        catalog.upsert_track(entry)
        catalog.save()
        photo_store.ensure_for_track_artist(meta.get("artist"))
        if photo_store.dirty:
            photo_store.save()
        collected.append(entry)
        print(f"  [IMPORTED] {mona_id} -> {rel_path} (cover={'yes' if has_cover else 'no'}, lyrics={'yes' if has_lyrics else 'no'})")

    _add_to_playlist(root, args.playlist, collected, args.dry_run)
    return 0


def _csv_col(row: dict[str, str], *names: str) -> str | None:
    lower_map = {k.strip().lower(): (v.strip() if v is not None else "") for k, v in row.items() if k}
    for n in names:
        val = lower_map.get(n.lower())
        if val:
            return val
    return None


def cmd_import_csv(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    csv_path = Path(args.csv_path)
    if not csv_path.exists():
        print(f"CSV file not found: {csv_path}")
        return 1

    catalog = Catalog(catalog_path(root))
    playlist_name = args.playlist or csv_path.stem
    review_log: list[tuple[dict[str, Any], dict[str, Any]]] = []
    not_found_log: list[dict[str, Any]] = []
    collected: list[dict[str, Any]] = []
    processed = 0
    failed = 0

    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        reader = csv.DictReader(f)
        for row in reader:
            if args.limit and processed >= args.limit:
                break
            title = _csv_col(row, "Track Name", "Title", "Name", "Song")
            artist = _csv_col(row, "Artist Name(s)", "Artist", "Artists", "Artist Name")
            if not title or not artist:
                continue
            processed += 1

            album = _csv_col(row, "Album Name", "Album")
            release_date = _csv_col(row, "Album Release Date", "Release Date", "Year")
            year: int | None = int(release_date[:4]) if (release_date and len(release_date) >= 4 and release_date[:4].isdigit()) else None
            dur_ms = _parse_duration_to_ms(_csv_col(row, "Duration (ms)", "Duration", "Length"))
            tr_num_raw = _csv_col(row, "Track Number", "Track #", "Track")
            track_number = int(tr_num_raw) if (tr_num_raw and tr_num_raw.isdigit()) else None
            isrc = _csv_col(row, "ISRC")
            explicit_raw = _csv_col(row, "Explicit")
            explicit = explicit_raw.lower() in ("true", "1", "yes") if explicit_raw else None
            cover_url = _csv_col(row, "Album Image URL", "Cover", "Cover URL", "Artwork")

            meta: dict[str, Any] = {
                "source": "csv",
                "sourceId": isrc or re.sub(r"\W+", "_", f"{artist}_{title}").strip("_").lower(),
                "title": title,
                "artist": artist,
                "albumArtist": split_artists(artist)[0] if split_artists(artist) else artist,
                "album": album or "Single",
                "releaseDate": release_date or (str(year) if year else None),
                "year": year,
                "trackNumber": track_number,
                "trackTotal": None,
                "durationMs": dur_ms,
                "isrc": isrc.upper() if isrc else None,
                "explicit": explicit,
                "coverUrl": cover_url,
            }

            if not meta.get("coverUrl") or not meta.get("year") or not meta.get("isrc") or not meta.get("durationMs"):
                hits = search_track(f"{meta['albumArtist']} {title}".strip(), limit=3)
                if hits:
                    pick = hits[0]
                    if dur_ms:
                        with_dur = [h for h in hits if h.get("durationMs")]
                        if with_dur:
                            pick = min(with_dur, key=lambda h: abs(int(h["durationMs"]) - dur_ms))
                    for k in ("coverUrl", "year", "releaseDate", "isrc", "durationMs"):
                        if not meta.get(k) and pick.get(k):
                            meta[k] = pick[k]
                    if pick.get("albumArtist"):
                        meta["albumArtist"] = pick["albumArtist"]

            entry = _ingest_single_track(
                root,
                meta,
                catalog,
                args.on_duplicate,
                args.dry_run,
                review_log=review_log,
                not_found_log=not_found_log,
                tolerance_sec=args.tolerance,
            )
            if entry:
                collected.append(entry)
            else:
                failed += 1

    _add_to_playlist(root, playlist_name, collected, args.dry_run)
    print(f"\n=== import-csv summary: processed={processed}, saved/reused={len(collected)}, failed={failed} ===")
    _print_review_log(review_log)
    _print_and_save_not_found(root, not_found_log, dry_run=args.dry_run)
    return 0


def cmd_backfill_lyrics(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    catalog = Catalog(catalog_path(root))
    targets = [t for t in catalog.tracks if not t.get("hasLyrics")]
    if args.limit and args.limit > 0:
        targets = targets[: args.limit]
    if not targets:
        print("All catalog tracks already have lyrics.")
        return 0

    counts: dict[str, int] = {}
    updated = 0
    for idx, t in enumerate(targets, start=1):
        rel = t.get("relativePath") or ""
        abs_path = root / rel
        if not abs_path.exists():
            counts["missing_file"] = counts.get("missing_file", 0) + 1
            print(f"  [{idx}/{len(targets)}] MISSING FILE: {t.get('monaId')} -> {rel}")
            continue

        artist = t.get("artist") or t.get("albumArtist") or ""
        title = t.get("title") or ""
        text, is_synced, source = fetch_lyrics_detailed(artist, title, album=t.get("album"), duration_ms=t.get("durationMs"))
        if not text:
            counts["not_found"] = counts.get("not_found", 0) + 1
            print(f"  [{idx}/{len(targets)}] [MISS] {t.get('monaId')} {artist} - {title}")
            continue

        src_key = source or "unknown"
        counts[src_key] = counts.get(src_key, 0) + 1
        kind = "synced" if is_synced else "plain"
        if args.dry_run:
            print(f"  [{idx}/{len(targets)}] [DRY-RUN] {t.get('monaId')} {artist} - {title} -> {kind}({src_key}, {len(text)} chars)")
        elif embed_lyrics_only(abs_path, text):
            t["hasLyrics"] = True
            t["hasSyncedLyrics"] = bool(is_synced)
            t["lyricsSource"] = src_key
            updated += 1
            print(f"  [{idx}/{len(targets)}] [OK] {t.get('monaId')} {artist} - {title} -> {kind}({src_key}, {len(text)} chars)")
            if updated % 10 == 0:
                catalog.save()
        else:
            counts["embed_error"] = counts.get("embed_error", 0) + 1

    if not args.dry_run and updated > 0:
        catalog.save()

    print("\n=== backfill-lyrics summary ===")
    for k, v in sorted(counts.items()):
        print(f"  {k}: {v}")
    print(f"  updated: {updated}" + (" (dry-run)" if args.dry_run else ""))
    return 0


def cmd_fetch_artists(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    catalog = Catalog(catalog_path(root))
    store = ArtistPhotoStore(artists_index_path(root))

    unique_artists: dict[str, str] = {}
    for t in catalog.tracks:
        for raw in (t.get("artist"), t.get("albumArtist")):
            for name in split_artists(raw):
                key = name.lower()
                if key not in unique_artists:
                    unique_artists[key] = name

    targets = sorted(unique_artists.values(), key=lambda s: s.lower())
    if args.limit and args.limit > 0:
        targets = targets[: args.limit]
    if not targets:
        print("No artists found in catalog.")
        return 0

    counts = {"cached": 0, "downloaded": 0, "would_download": 0, "not_found": 0}
    for idx, name in enumerate(targets, start=1):
        status, info = store.ensure_artist(name, dry_run=args.dry_run)
        counts[status] = counts.get(status, 0) + 1
        print(f"  [{idx}/{len(targets)}] [{status.upper()}] {name}" + (f" -> {info}" if info else ""))
        if not args.dry_run and store.dirty and counts["downloaded"] % 15 == 0:
            store.save()

    if not args.dry_run and store.dirty:
        store.save()

    print("\n=== fetch-artists summary ===")
    for k, v in counts.items():
        if v or k in ("cached", "downloaded", "not_found"):
            print(f"  {k}: {v}")
    return 0


def cmd_album(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    catalog = Catalog(catalog_path(root))
    hits = search_album(args.query, limit=5)
    if not hits:
        print(f"No albums found for: {args.query}")
        return 1
    chosen = hits[0]
    if len(hits) > 1 and not args.dry_run and sys.stdin.isatty():
        print("Select album:")
        for i, h in enumerate(hits, start=1):
            print(f"  {i}. {h.get('albumArtist')} - {h.get('album')} ({h.get('trackTotal') or '?'} tracks)")
        pick = input("Choice [1]: ").strip()
        if pick.isdigit() and 1 <= int(pick) <= len(hits):
            chosen = hits[int(pick) - 1]

    album_info, tracks = get_album_tracks(chosen)
    if not tracks:
        print("Album tracklist is empty.")
        return 1
    print(f"Album: {album_info.get('albumArtist')} - {album_info.get('album')} ({album_info.get('year')}) [{len(tracks)} tracks]")
    collected: list[dict[str, Any]] = []
    review_log: list[tuple[dict[str, Any], dict[str, Any]]] = []
    not_found_log: list[dict[str, Any]] = []
    for t in tracks:
        entry = _ingest_single_track(
            root,
            t,
            catalog,
            args.on_duplicate,
            args.dry_run,
            review_log=review_log,
            not_found_log=not_found_log,
            tolerance_sec=args.tolerance,
        )
        if entry:
            collected.append(entry)
    _add_to_playlist(root, args.playlist, collected, args.dry_run)
    _print_review_log(review_log)
    _print_and_save_not_found(root, not_found_log, dry_run=args.dry_run)
    return 0


def cmd_playlist(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    store = PlaylistStore(playlists_dir(root))
    catalog = Catalog(catalog_path(root))
    action = args.pl_action
    if action == "list":
        pls = store.list_playlists()
        if not pls:
            print("No playlists yet.")
            return 0
        for p in pls:
            print(f"  {p.get('id')} | {p.get('name')} ({p.get('trackCount', 0)} tracks)")
        return 0
    if action == "show":
        pl, _ = store.load(args.slug)
        print(f"{pl.get('name')} ({pl.get('trackCount', 0)} tracks)")
        for it in pl.get("items", [])[:30]:
            print(f"  {it.get('position', 0):04d}. [{it.get('monaId')}] {it.get('artist')} - {it.get('title')}")
        if len(pl.get("items", [])) > 30:
            print(f"  ... ({len(pl['items']) - 30} more)")
        return 0
    if action == "create":
        pl, path = store.load_or_create(args.name)
        store.save(pl, path)
        print(f"Created/updated playlist: {pl['id']} -> {path}")
        return 0
    if action == "add":
        pl, path = store.load(args.slug)
        valid = [e for mid in args.mona_ids if (e := catalog.find_by_mona_id(mid)) is not None]
        added = store.add_tracks(pl, valid, dedupe=True)
        store.save(pl, path)
        print(f"Added {added} track(s) to {args.slug}.")
        return 0
    if action == "remove":
        pl, path = store.load(args.slug)
        removed = sum(store.remove_mona_id(pl, mid) for mid in args.mona_ids)
        store.save(pl, path)
        print(f"Removed {removed} track(s) from {args.slug}.")
        return 0
    return 1


def cmd_audit(args: argparse.Namespace) -> int:
    root = resolve_music_root(args.music_dir)
    catalog = Catalog(catalog_path(root))
    store = PlaylistStore(playlists_dir(root))

    disk_files: dict[str, Path] = {}
    if root.exists():
        for f in root.rglob("*"):
            if not f.is_file() or "_app" in f.parts:
                continue
            if f.suffix.lower() in AUDIO_EXTENSIONS:
                rel = str(f.relative_to(root)).replace("\\", "/")
                disk_files[rel.lower()] = f

    cat_rels = {t["relativePath"].replace("\\", "/").lower() for t in catalog.tracks if t.get("relativePath")}
    missing = [t for t in catalog.tracks if t.get("relativePath", "").replace("\\", "/").lower() not in disk_files]
    orphans = [str(p.relative_to(root)).replace("\\", "/") for k, p in disk_files.items() if k not in cat_rels]

    artists = {t.get("albumArtist") or t.get("artist") for t in catalog.tracks}
    albums = {(t.get("albumArtist") or t.get("artist"), t.get("year"), t.get("album")) for t in catalog.tracks}
    with_cover = sum(1 for t in catalog.tracks if t.get("hasCover"))
    with_lyrics = sum(1 for t in catalog.tracks if t.get("hasLyrics"))

    print(f"=== Mona Library Audit ({root}) ===")
    print(f"  Catalog tracks : {len(catalog.tracks)} (next ID: MNA-{catalog.next_sequence:04d})")
    print(f"  Files on disk  : {len(disk_files)}")
    print(f"  Unique artists : {len(artists)}")
    print(f"  Unique albums  : {len(albums)}")
    print(f"  With cover     : {with_cover}/{len(catalog.tracks)}")
    print(f"  With lyrics    : {with_lyrics}/{len(catalog.tracks)}")
    print(f"  Missing files  : {len(missing)}")
    print(f"  Orphan files   : {len(orphans)}")
    for m in missing[:5]:
        print(f"    MISSING: {m['monaId']} -> {m['relativePath']}")
    for o in orphans[:5]:
        print(f"    ORPHAN: {o}")
    if store.playlists_dir.exists():
        print("  Playlists:")
        for pl in store.list_playlists():
            broken = sum(1 for it in pl.get("items", []) if not catalog.find_by_mona_id(it.get("monaId", "")))
            print(f"    - {pl.get('id')}: {pl.get('trackCount', 0)} items (broken refs: {broken})")
    return 0


def build_parser() -> argparse.ArgumentParser:
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument(
        "--music-dir",
        default=None,
        help="Path to Mona music library root (or set MONA_MUSIC_DIR env var).",
    )

    p = argparse.ArgumentParser(
        prog="mona_loader",
        parents=[common],
        description="Portable Google Drive / local library loader for Mona.",
    )
    sub = p.add_subparsers(dest="command", required=True)

    pt = sub.add_parser("track", parents=[common], help="Search, deduplicate, download & tag a single track.")
    pt.add_argument("query")
    pt.add_argument("--artist", default=None)
    pt.add_argument("--album", default=None)
    pt.add_argument("--year", type=int, default=None)
    pt.add_argument("--duration", default=None, help="Target duration: mm:ss, h:mm:ss, seconds, or ms.")
    pt.add_argument("--tolerance", type=float, default=4.0, help="Max duration difference in seconds (default: 4.0).")
    pt.add_argument("--youtube-url", default=None, help="Download directly from this YouTube URL.")
    pt.add_argument("--playlist", default=None)
    pt.add_argument("--on-duplicate", choices=("ask", "skip", "force"), default="ask")
    pt.add_argument("--dry-run", action="store_true")
    pt.set_defaults(func=cmd_track)

    pa = sub.add_parser("album", parents=[common], help="Search, deduplicate, download & tag a full album.")
    pa.add_argument("query")
    pa.add_argument("--playlist", default=None)
    pa.add_argument("--tolerance", type=float, default=4.0, help="Max duration difference in seconds (default: 4.0).")
    pa.add_argument("--on-duplicate", choices=("ask", "skip", "force"), default="ask")
    pa.add_argument("--dry-run", action="store_true")
    pa.set_defaults(func=cmd_album)

    pcsv = sub.add_parser("import-csv", parents=[common], help="Import tracks from a Spotify/Exportify CSV playlist.")
    pcsv.add_argument("csv_path")
    pcsv.add_argument("--playlist", default=None)
    pcsv.add_argument("--tolerance", type=float, default=4.0, help="Max duration difference in seconds (default: 4.0).")
    pcsv.add_argument("--on-duplicate", choices=("ask", "skip", "force"), default="ask")
    pcsv.add_argument("--limit", type=int, default=0)
    pcsv.add_argument("--dry-run", action="store_true")
    pcsv.set_defaults(func=cmd_import_csv)

    ploc = sub.add_parser("import-local", parents=[common], help="Import local audio file(s) (e.g., Suno, Udio, AudioCraft, Bandcamp).")
    ploc.add_argument("source_path")
    ploc.add_argument("--artist", default=None)
    ploc.add_argument("--album", default=None)
    ploc.add_argument("--year", type=int, default=None)
    ploc.add_argument("--playlist", default=None)
    ploc.add_argument("--fetch-lyrics", action="store_true", help="Fetch missing lyrics from LRCLIB/Genius/lyrics.ovh.")
    ploc.add_argument("--on-duplicate", choices=("ask", "skip", "force"), default="ask")
    ploc.add_argument("--dry-run", action="store_true")
    ploc.set_defaults(func=cmd_import_local)

    pbl = sub.add_parser("backfill-lyrics", parents=[common], help="Fetch and embed missing lyrics for catalog tracks.")
    pbl.add_argument("--limit", type=int, default=0)
    pbl.add_argument("--dry-run", action="store_true")
    pbl.set_defaults(func=cmd_backfill_lyrics)

    pfa = sub.add_parser("fetch-artists", parents=[common], help="Fetch artist portraits from Deezer into _app/artists/.")
    pfa.add_argument("--limit", type=int, default=0)
    pfa.add_argument("--dry-run", action="store_true")
    pfa.set_defaults(func=cmd_fetch_artists)

    pp = sub.add_parser("playlist", parents=[common], help="Manage _app/playlists/*.json files.")
    pps = pp.add_subparsers(dest="pl_action", required=True)
    pps.add_parser("list")
    ps = pps.add_parser("show")
    ps.add_argument("slug")
    pc = pps.add_parser("create")
    pc.add_argument("name")
    padd = pps.add_parser("add")
    padd.add_argument("slug")
    padd.add_argument("mona_ids", nargs="+")
    pr = pps.add_parser("remove")
    pr.add_argument("slug")
    pr.add_argument("mona_ids", nargs="+")
    pp.set_defaults(func=cmd_playlist)

    pau = sub.add_parser("audit", parents=[common], help="Audit catalog.json vs actual files on disk.")
    pau.set_defaults(func=cmd_audit)

    return p


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
