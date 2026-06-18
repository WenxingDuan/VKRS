CREATE TABLE IF NOT EXISTS album (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    album_artist TEXT,
    folder_path TEXT NOT NULL UNIQUE,
    cover_path TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS track (
    id TEXT PRIMARY KEY,
    album_id TEXT NOT NULL,
    title TEXT NOT NULL,
    artist TEXT,
    disc_number INTEGER,
    track_number INTEGER,
    duration_seconds REAL NOT NULL DEFAULT 0,
    file_path TEXT NOT NULL UNIQUE,
    file_name TEXT NOT NULL,
    file_size_bytes INTEGER NOT NULL,
    file_mtime INTEGER NOT NULL,
    file_hash TEXT,
    mime_type TEXT NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    FOREIGN KEY (album_id) REFERENCES album(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_track_album_id ON track(album_id);
CREATE INDEX IF NOT EXISTS idx_track_ordering ON track(album_id, disc_number, track_number, file_name);

CREATE TABLE IF NOT EXISTS station (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    current_track_id TEXT,
    playing INTEGER NOT NULL DEFAULT 0,
    base_position_seconds REAL NOT NULL DEFAULT 0,
    updated_at_epoch_millis INTEGER NOT NULL,
    version INTEGER NOT NULL DEFAULT 0,
    mode TEXT NOT NULL DEFAULT 'SEQUENTIAL',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    FOREIGN KEY (current_track_id) REFERENCES track(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS queue_item (
    id TEXT PRIMARY KEY,
    station_id TEXT NOT NULL,
    track_id TEXT NOT NULL,
    position INTEGER NOT NULL,
    source TEXT NOT NULL,
    created_at TEXT NOT NULL,
    FOREIGN KEY (station_id) REFERENCES station(id) ON DELETE CASCADE,
    FOREIGN KEY (track_id) REFERENCES track(id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_queue_station_position ON queue_item(station_id, position);

CREATE TABLE IF NOT EXISTS play_history (
    id TEXT PRIMARY KEY,
    station_id TEXT NOT NULL,
    track_id TEXT,
    started_at TEXT NOT NULL,
    ended_at TEXT,
    reason TEXT,
    FOREIGN KEY (station_id) REFERENCES station(id) ON DELETE CASCADE,
    FOREIGN KEY (track_id) REFERENCES track(id) ON DELETE SET NULL
);
