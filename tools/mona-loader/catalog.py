from __future__ import annotations

import json
import os
import tempfile
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from config import (
    catalog_path,
    make_fingerprint,
    normalize_key,
    playlists_dir,
    resolve_music_root,
    slugify,
)


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _atomic_write_json(path: Path, data: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{path.stem}.", suffix=".tmp", dir=str(path.parent))
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
            f.write("\n")
        os.replace(tmp_name, path)
    except Exception:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise


class Catalog:
    """Persistent registry of canonical tracks in _app/catalog.json."""

    def __init__(self, path: Path | None = None) -> None:
        self.path = path if path is not None else catalog_path(resolve_music_root())
        self.schema_version = 1
        self.next_sequence = 1
        self.tracks: list[dict[str, Any]] = []
        self._by_mona_id: dict[str, dict[str, Any]] = {}
        self._by_source_key: dict[str, dict[str, Any]] = {}
        self._by_rel_path: dict[str, dict[str, Any]] = {}
        self._by_isrc: dict[str, list[dict[str, Any]]] = {}
        self._by_fingerprint: dict[str, list[dict[str, Any]]] = {}
        self._by_artist_title: dict[str, list[dict[str, Any]]] = {}
        if self.path.exists():
            self.load()

    def load(self) -> None:
        raw = json.loads(self.path.read_text(encoding="utf-8"))
        self.schema_version = int(raw.get("schemaVersion", 1))
        self.next_sequence = int(raw.get("nextSequence", 1))
        self.tracks = list(raw.get("tracks", []))
        self._rebuild_indexes()

    def _rebuild_indexes(self) -> None:
        self._by_mona_id.clear()
        self._by_source_key.clear()
        self._by_rel_path.clear()
        self._by_isrc.clear()
        self._by_fingerprint.clear()
        self._by_artist_title.clear()

        max_seq = 0
        for t in self.tracks:
            mid = t.get("monaId")
            if mid:
                self._by_mona_id[mid] = t
                if isinstance(mid, str) and mid.startswith("MNA-"):
                    try:
                        max_seq = max(max_seq, int(mid[4:]))
                    except ValueError:
                        pass
            sk = t.get("sourceKey")
            if sk:
                self._by_source_key[sk] = t
            rp = t.get("relativePath")
            if rp:
                self._by_rel_path[rp.replace("\\", "/").lower()] = t
            isrc = (t.get("isrc") or "").strip().upper()
            if isrc:
                self._by_isrc.setdefault(isrc, []).append(t)
            fp = make_fingerprint(
                t.get("albumArtist") or t.get("artist"),
                t.get("title"),
                t.get("album"),
                t.get("year"),
            )
            if fp.strip("|"):
                self._by_fingerprint.setdefault(fp, []).append(t)
            at_key = f"{normalize_key(t.get('artist'))}|{normalize_key(t.get('title'))}"
            if at_key.strip("|"):
                self._by_artist_title.setdefault(at_key, []).append(t)

        if self.next_sequence <= max_seq:
            self.next_sequence = max_seq + 1

    def allocate_mona_id(self) -> str:
        mona_id = f"MNA-{self.next_sequence:04d}"
        self.next_sequence += 1
        return mona_id

    def find_by_mona_id(self, mona_id: str) -> dict[str, Any] | None:
        return self._by_mona_id.get(mona_id)

    def find_by_source_key(self, source_key: str) -> dict[str, Any] | None:
        return self._by_source_key.get(source_key)

    def find_by_relative_path(self, rel_path: str | Path) -> dict[str, Any] | None:
        key = str(rel_path).replace("\\", "/").lower()
        return self._by_rel_path.get(key)

    def find_duplicates(
        self,
        title: str | None,
        artist: str | None,
        album: str | None,
        year: int | None,
        isrc: str | None = None,
        duration_ms: int | None = None,
        album_artist: str | None = None,
    ) -> list[tuple[str, dict[str, Any]]]:
        """Return candidate duplicates ordered from strongest to weakest match."""
        results: list[tuple[str, dict[str, Any]]] = []
        seen_ids: set[str] = set()

        def _add(kind: str, entry: dict[str, Any]) -> None:
            mid = entry.get("monaId", "")
            if mid and mid not in seen_ids:
                seen_ids.add(mid)
                results.append((kind, entry))

        norm_isrc = (isrc or "").strip().upper()
        if norm_isrc:
            for entry in self._by_isrc.get(norm_isrc, []):
                _add("exact_isrc", entry)

        fp = make_fingerprint(album_artist or artist, title, album, year)
        if fp.strip("|"):
            for entry in self._by_fingerprint.get(fp, []):
                _add("exact_meta", entry)

        if artist and album_artist and normalize_key(artist) != normalize_key(album_artist):
            fp2 = make_fingerprint(artist, title, album, year)
            if fp2.strip("|"):
                for entry in self._by_fingerprint.get(fp2, []):
                    _add("exact_meta", entry)

        at_key = f"{normalize_key(artist)}|{normalize_key(title)}"
        if at_key.strip("|"):
            for entry in self._by_artist_title.get(at_key, []):
                if duration_ms and entry.get("durationMs"):
                    if abs(int(duration_ms) - int(entry["durationMs"])) > 10_000:
                        continue
                _add("similar_track", entry)

        return results

    def upsert_track(self, entry: dict[str, Any]) -> None:
        mid = entry["monaId"]
        existing = self._by_mona_id.get(mid)
        if existing is not None:
            idx = self.tracks.index(existing)
            self.tracks[idx] = entry
        else:
            self.tracks.append(entry)
        self._rebuild_indexes()

    def save(self) -> None:
        payload = {
            "schemaVersion": self.schema_version,
            "app": "Mona",
            "updatedAt": utc_now_iso(),
            "nextSequence": self.next_sequence,
            "trackCount": len(self.tracks),
            "tracks": self.tracks,
        }
        _atomic_write_json(self.path, payload)


class PlaylistStore:
    """Manages _app/playlists/<slug>.json files referencing canonical catalog tracks."""

    def __init__(self, target_dir: Path | None = None) -> None:
        self.playlists_dir = target_dir if target_dir is not None else playlists_dir(resolve_music_root())

    def _path_for_slug(self, slug: str) -> Path:
        return self.playlists_dir / f"{slug}.json"

    def list_playlists(self) -> list[dict[str, Any]]:
        if not self.playlists_dir.exists():
            return []
        items: list[dict[str, Any]] = []
        for p in sorted(self.playlists_dir.glob("*.json")):
            try:
                data = json.loads(p.read_text(encoding="utf-8"))
                data["_file"] = str(p)
                items.append(data)
            except Exception:
                continue
        return items

    def load_or_create(
        self,
        name: str,
        slug: str | None = None,
        description: str = "",
    ) -> tuple[dict[str, Any], Path]:
        pl_slug = slug or slugify(name)
        path = self._path_for_slug(pl_slug)
        if path.exists():
            data = json.loads(path.read_text(encoding="utf-8"))
            if name and data.get("name") != name:
                data["name"] = name
            return data, path
        data = {
            "schemaVersion": 1,
            "id": pl_slug,
            "name": name,
            "description": description,
            "coverRelativePath": None,
            "updatedAt": utc_now_iso(),
            "trackCount": 0,
            "items": [],
        }
        return data, path

    def load(self, slug: str) -> tuple[dict[str, Any], Path]:
        path = self._path_for_slug(slug)
        if not path.exists():
            raise FileNotFoundError(f"Playlist not found: {path}")
        return json.loads(path.read_text(encoding="utf-8")), path

    @staticmethod
    def _make_item(position: int, entry: dict[str, Any]) -> dict[str, Any]:
        return {
            "position": position,
            "monaId": entry["monaId"],
            "relativePath": entry["relativePath"],
            "isrc": entry.get("isrc"),
            "title": entry.get("title"),
            "artist": entry.get("artist"),
            "album": entry.get("album"),
        }

    def add_tracks(self, playlist: dict[str, Any], entries: list[dict[str, Any]], dedupe: bool = True) -> int:
        items: list[dict[str, Any]] = list(playlist.get("items", []))
        existing_ids = {it.get("monaId") for it in items}
        added = 0
        for entry in entries:
            if dedupe and entry["monaId"] in existing_ids:
                continue
            items.append(self._make_item(len(items) + 1, entry))
            existing_ids.add(entry["monaId"])
            added += 1
        playlist["items"] = items
        playlist["trackCount"] = len(items)
        playlist["updatedAt"] = utc_now_iso()
        return added

    def set_ordered_tracks(self, playlist: dict[str, Any], entries: list[dict[str, Any]]) -> None:
        items = [self._make_item(i, entry) for i, entry in enumerate(entries, start=1)]
        playlist["items"] = items
        playlist["trackCount"] = len(items)
        playlist["updatedAt"] = utc_now_iso()

    def remove_mona_id(self, playlist: dict[str, Any], mona_id: str) -> int:
        items = list(playlist.get("items", []))
        kept = [it for it in items if it.get("monaId") != mona_id]
        removed = len(items) - len(kept)
        for i, it in enumerate(kept, start=1):
            it["position"] = i
        playlist["items"] = kept
        playlist["trackCount"] = len(kept)
        playlist["updatedAt"] = utc_now_iso()
        return removed

    def save(self, playlist: dict[str, Any], path: Path) -> None:
        clean = {k: v for k, v in playlist.items() if k != "_file"}
        clean["trackCount"] = len(clean.get("items", []))
        clean["updatedAt"] = utc_now_iso()
        _atomic_write_json(path, clean)
