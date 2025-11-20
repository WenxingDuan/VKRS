"""Thread-safe player state and helpers."""
from __future__ import annotations

import random
import threading
import time
from typing import Dict, Optional

from .library import MusicLibrary, TrackInfo


class PlayerState:
    """Stores the global player state that all listeners share."""

    def __init__(self, library: MusicLibrary, play_mode: str = "sequential"):
        self._lock = threading.Lock()
        first_track = library.get_first_track()
        self.current_album: Optional[str] = first_track.album if first_track else None
        self.track_index: int = first_track.index if first_track else 0
        self.play_mode: str = play_mode
        self.is_playing: bool = True
        self.position: float = 0.0
        self._position_timestamp: float = time.time()

    # ------------------------------------------------------------------ #
    # Internal helpers
    def _current_track_locked(self, library: MusicLibrary) -> Optional[TrackInfo]:
        if self.current_album is None:
            return None
        return library.get_track(self.current_album, self.track_index)

    def _update_position_locked(self, track: Optional[TrackInfo] = None) -> float:
        if not track:
            return 0.0
        position = self.position
        if self.is_playing:
            now = time.time()
            position += now - self._position_timestamp
            self._position_timestamp = now
        position = max(0.0, min(position, track.duration or position))
        self.position = position
        return position

    def _set_track_locked(self, track: TrackInfo) -> None:
        self.current_album = track.album
        self.track_index = track.index
        self.position = 0.0
        self._position_timestamp = time.time()

    def _set_position_locked(self, seconds: float) -> None:
        self.position = max(0.0, seconds)
        self._position_timestamp = time.time()

    # ------------------------------------------------------------------ #
    # Public API
    def ensure_track_available(self, library: MusicLibrary) -> Optional[TrackInfo]:
        with self._lock:
            track = self._current_track_locked(library)
            if track:
                return track
            fallback = library.get_first_track()
            if fallback:
                self._set_track_locked(fallback)
            return fallback

    def play(self) -> None:
        with self._lock:
            if self.is_playing:
                return
            self.is_playing = True
            self._position_timestamp = time.time()

    def is_playing_now(self) -> bool:
        with self._lock:
            return self.is_playing

    def pause(self, library: MusicLibrary) -> None:
        with self._lock:
            track = self._current_track_locked(library)
            if not track:
                return
            self._update_position_locked(track)
            self.is_playing = False

    def toggle(self, library: MusicLibrary) -> bool:
        with self._lock:
            track = self._current_track_locked(library)
            if not track:
                return False
            if self.is_playing:
                self._update_position_locked(track)
                self.is_playing = False
            else:
                self.is_playing = True
                self._position_timestamp = time.time()
            return self.is_playing

    def seek(self, position: float, library: MusicLibrary) -> float:
        with self._lock:
            track = self._current_track_locked(library)
            if not track:
                return 0.0
            position = max(0.0, min(position, track.duration or position))
            self._set_position_locked(position)
            return position

    def play_track(self, track: TrackInfo) -> None:
        with self._lock:
            self._set_track_locked(track)
            self.is_playing = True

    def set_track_by_album_index(self, library: MusicLibrary, album: str, index: int) -> Optional[TrackInfo]:
        with self._lock:
            track = library.get_track(album, index)
            if not track:
                return None
            self._set_track_locked(track)
            return track

    def set_track_by_filename(self, library: MusicLibrary, album: str, filename: str) -> Optional[TrackInfo]:
        with self._lock:
            track = library.find_track(album, filename)
            if not track:
                return None
            self._set_track_locked(track)
            return track

    def get_current_track(self, library: MusicLibrary) -> Optional[TrackInfo]:
        with self._lock:
            return self._current_track_locked(library)

    def set_mode(self, mode: str) -> None:
        if mode not in {"sequential", "random"}:
            raise ValueError("mode must be sequential or random")
        with self._lock:
            self.play_mode = mode

    def next_track(self, library: MusicLibrary) -> Optional[TrackInfo]:
        with self._lock:
            next_track = self._select_next_track_locked(library)
            if next_track:
                self._set_track_locked(next_track)
            return next_track

    def previous_track(self, library: MusicLibrary) -> Optional[TrackInfo]:
        with self._lock:
            track = self._current_track_locked(library)
            if not track:
                return None
            prev_index = track.index - 1
            album = library.get_album(track.album)
            if not album:
                return None
            if prev_index < 0:
                prev_index = max(0, len(album.tracks) - 1)
            prev_track = album.tracks[prev_index]
            self._set_track_locked(prev_track)
            return prev_track

    def _select_next_track_locked(self, library: MusicLibrary) -> Optional[TrackInfo]:
        if self.play_mode == "random":
            tracks = library.all_tracks()
            if not tracks:
                return None
            if len(tracks) == 1:
                return tracks[0]
            current = self._current_track_locked(library)
            choices = [track for track in tracks if track != current]
            return random.choice(choices) if choices else tracks[0]

        # Sequential mode
        track = self._current_track_locked(library)
        if not track:
            return library.get_first_track()
        album = library.get_album(track.album)
        if not album:
            return None
        next_index = (track.index + 1) % len(album.tracks)
        return album.tracks[next_index]

    def status(self, library: MusicLibrary) -> Dict[str, object]:
        with self._lock:
            track = self._current_track_locked(library)
            if not track:
                return {
                    "album": None,
                    "track": None,
                    "title": None,
                    "position": 0,
                    "duration": 0,
                    "is_playing": False,
                    "mode": self.play_mode,
                }
            position = self.position
            if self.is_playing:
                now = time.time()
                position += now - self._position_timestamp
            position = max(0.0, min(position, track.duration or position))
            status = {
                "album": track.album,
                "track": track.filename,
                "title": track.title,
                "position": position,
                "duration": track.duration,
                "is_playing": self.is_playing,
                "mode": self.play_mode,
            }
            return status
