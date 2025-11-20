"""Backend configuration helpers."""
from __future__ import annotations

import os
from pathlib import Path

# Root directory holding the album folders. Defaults to ./MusicLib next to repo root.
MUSIC_DIR = Path(os.environ.get("MUSIC_LIBRARY", "MusicLib")).expanduser()

# Duration (in seconds) of each precomputed chunk for local caching playback.
CHUNK_DURATION_SECONDS = float(os.environ.get("CHUNK_DURATION_SECONDS", 3.0))

DEFAULT_PLAY_MODE = os.environ.get("DEFAULT_PLAY_MODE", "sequential")
