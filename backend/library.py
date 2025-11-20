"""Music library discovery and metadata helpers."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional

from mutagen import File as MutagenFile


@dataclass
class TrackInfo:
    """Metadata about a single audio track."""

    album: str
    index: int
    title: str
    filename: str
    path: Path
    duration: float
    size_bytes: int

    def to_dict(self) -> Dict[str, object]:
        return {
            "title": self.title,
            "filename": self.filename,
            "duration": self.duration,
            "index": self.index,
        }


@dataclass
class AlbumInfo:
    """Metadata about an album folder."""

    name: str
    path: Path
    cover_path: Optional[Path]
    tracks: List[TrackInfo]

    def to_dict(self) -> Dict[str, object]:
        return {
            "album": self.name,
            "cover": self.cover_path.name if self.cover_path else None,
            "tracks": [track.to_dict() for track in self.tracks],
        }


class MusicLibrary:
    """Scans the music directory and exposes album/track metadata."""

    def __init__(self, root: Path):
        self.root = Path(root)
        self.albums: Dict[str, AlbumInfo] = {}
        self.reload()

    def reload(self) -> None:
        self.albums.clear()
        if not self.root.exists():
            return

        for album_dir in sorted(p for p in self.root.iterdir() if p.is_dir()):
            tracks = self._load_tracks(album_dir)
            if not tracks:
                continue
            album = AlbumInfo(
                name=album_dir.name,
                path=album_dir,
                cover_path=self._find_cover(album_dir),
                tracks=tracks,
            )
            self.albums[album.name] = album

    def _load_tracks(self, album_dir: Path) -> List[TrackInfo]:
        tracks: List[TrackInfo] = []
        for index, track_path in enumerate(sorted(album_dir.glob("*.flac"))):
            metadata = self._read_metadata(track_path)
            title = metadata.get("title") or track_path.stem
            duration = metadata.get("duration", 0.0)
            size_bytes = track_path.stat().st_size
            tracks.append(
                TrackInfo(
                    album=album_dir.name,
                    index=index,
                    title=title,
                    filename=track_path.name,
                    path=track_path,
                    duration=duration,
                    size_bytes=size_bytes,
                )
            )
        return tracks

    def _read_metadata(self, track_path: Path) -> Dict[str, object]:
        metadata: Dict[str, object] = {}
        try:
            audio = MutagenFile(track_path)
            if audio and audio.info:
                metadata["duration"] = float(getattr(audio.info, "length", 0.0))
            if audio:
                raw_title = None
                for key in ("title", "TITLE"):
                    value = audio.tags.get(key) if audio.tags else None
                    if value:
                        raw_title = value
                        break
                if isinstance(raw_title, list):
                    metadata["title"] = raw_title[0]
                elif raw_title:
                    metadata["title"] = raw_title
        except Exception:
            pass
        return metadata

    def _find_cover(self, album_dir: Path) -> Optional[Path]:
        for candidate in ("cover.jpg", "cover.jpeg", "cover.png"):
            cover_path = album_dir / candidate
            if cover_path.exists():
                return cover_path
        return None

    def get_first_track(self) -> Optional[TrackInfo]:
        if not self.albums:
            return None
        first_album = sorted(self.albums)[0]
        album = self.albums[first_album]
        return album.tracks[0] if album.tracks else None

    def get_album(self, name: str) -> Optional[AlbumInfo]:
        return self.albums.get(name)

    def get_track(self, album_name: str, track_index: int) -> Optional[TrackInfo]:
        album = self.get_album(album_name)
        if not album:
            return None
        if 0 <= track_index < len(album.tracks):
            return album.tracks[track_index]
        return None

    def find_track(self, album_name: str, filename: str) -> Optional[TrackInfo]:
        album = self.get_album(album_name)
        if not album:
            return None
        for track in album.tracks:
            if track.filename == filename:
                return track
        return None

    def all_albums(self) -> List[AlbumInfo]:
        return [self.albums[name] for name in sorted(self.albums)]

    def all_tracks(self) -> List[TrackInfo]:
        tracks: List[TrackInfo] = []
        for album in self.all_albums():
            tracks.extend(album.tracks)
        return tracks
