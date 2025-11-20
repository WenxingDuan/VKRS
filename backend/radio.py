"""Playback coordinator that prepares chunked audio for listeners."""
from __future__ import annotations

import io
import threading
import time
from dataclasses import dataclass
from typing import Dict, List, Optional

import soundfile as sf

from .config import CHUNK_DURATION_SECONDS
from .library import MusicLibrary, TrackInfo
from .player_state import PlayerState


@dataclass
class ChunkedTrack:
    """Holds decoded chunk data for the currently active track."""

    track: TrackInfo
    chunks: List[bytes]
    chunk_durations: List[float]
    chunk_seconds: float


class RadioBroadcast:
    """Prepares chunk metadata and advances the shared player state."""

    def __init__(self, library: MusicLibrary, state: PlayerState):
        self.library = library
        self.state = state
        self._chunk_seconds = CHUNK_DURATION_SECONDS
        self._chunk_cache: Dict[str, ChunkedTrack] = {}
        self._lock = threading.Lock()
        self._reload_event = threading.Event()
        self._stop_event = threading.Event()
        self._thread = threading.Thread(target=self._run, daemon=True)

    # ------------------------------------------------------------------ #
    def start(self) -> None:
        if not self._thread.is_alive():
            self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        self._reload_event.set()
        if self._thread.is_alive():
            self._thread.join(timeout=2)

    def notify_track_changed(self) -> None:
        self._reload_event.set()

    def request_seek(self, position: float) -> None:
        # Seeking does not require special handling now, but we still wake the worker
        # so it can reevaluate whether the current track should roll over.
        self._reload_event.set()

    # ------------------------------------------------------------------ #
    def chunk_manifest(self, track: TrackInfo) -> Dict[str, object]:
        cached = self._ensure_chunks(track)
        return {
            "chunk_seconds": cached.chunk_seconds,
            "chunk_count": len(cached.chunks),
            "chunk_durations": cached.chunk_durations,
        }

    def chunk_bytes(self, track: TrackInfo, index: int) -> Optional[bytes]:
        cached = self._ensure_chunks(track)
        if index < 0 or index >= len(cached.chunks):
            return None
        return cached.chunks[index]

    # ------------------------------------------------------------------ #
    def _run(self) -> None:
        """Continuously prepares chunks and advances to the next track."""
        while not self._stop_event.is_set():
            track = self.state.ensure_track_available(self.library)
            if not track:
                time.sleep(0.5)
                continue

            self._ensure_chunks(track)

            status = self.state.status(self.library)
            duration = status.get("duration") or 0.0
            position = status.get("position") or 0.0
            if duration > 0 and position >= duration - 0.05:
                self.state.next_track(self.library)
                self._reload_event.set()
                continue

            if self._reload_event.wait(timeout=0.5):
                self._reload_event.clear()

    def _ensure_chunks(self, track: TrackInfo) -> ChunkedTrack:
        key = self._track_key(track)
        with self._lock:
            cached = self._chunk_cache.get(key)
            if cached:
                return cached

        chunked = self._create_chunks(track)
        with self._lock:
            # Keep only the most recently used track in memory to bound usage.
            self._chunk_cache = {key: chunked}
        return chunked

    def _create_chunks(self, track: TrackInfo) -> ChunkedTrack:
        chunks: List[bytes] = []
        durations: List[float] = []
        frames_per_chunk: Optional[int] = None

        with sf.SoundFile(track.path) as source:
            if source.samplerate <= 0:
                raise ValueError("invalid samplerate for track %s" % track.filename)
            frames_per_chunk = max(1, int(self._chunk_seconds * source.samplerate))
            while True:
                frames = source.read(frames_per_chunk, dtype="float32", always_2d=True)
                if len(frames) == 0:
                    break
                actual_duration = len(frames) / source.samplerate
                durations.append(actual_duration)
                buffer = io.BytesIO()
                sf.write(buffer, frames, source.samplerate, format="WAV", subtype="PCM_16")
                chunks.append(buffer.getvalue())

        if not chunks:
            raise ValueError(f"Unable to decode audio for track {track.filename}")

        return ChunkedTrack(
            track=track,
            chunks=chunks,
            chunk_durations=durations,
            chunk_seconds=self._chunk_seconds,
        )

    def _track_key(self, track: TrackInfo) -> str:
        return f"{track.album}::{track.filename}"
