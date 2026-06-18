# VKRS Project Memory And Design Plan

Last updated: 2026-06-18

This document is the retained project memory for future design and refactor work. Read it before changing the codebase.

The old Flask + React implementation has been removed from this working tree. It remains useful only as historical context. The current implementation is the Java/Spring Boot rewrite under `server/`. The music album currently left in the local library is only a test fixture; do not hardcode the current library folder name, album name, or directory structure into the new design.

## 1. Product Intent

VKRS is a private web radio system for local music libraries.

The core product is not a normal single-user music player. It is a synchronized radio station:

- A server owns the authoritative playback timeline.
- Every connected browser hears the same station, same track, and roughly the same position.
- Users can view the local music library by album and track.
- Authorized users can control playback: play, pause, next, previous, seek, and mode changes.
- The browser performs local playback and buffering. The server should not continuously transcode or push audio unless a future feature explicitly requires that.

The first production-grade version should focus on one station named `main`. The design should still model stations explicitly so multi-station support can be added later without rewriting the core.

## 2. Current Implementation Snapshot

Current repository shape:

- `server/`: Spring Boot backend.
- `frontend/`: TypeScript/React/Vite frontend.
- `scripts/dev_env.ps1`: local PowerShell environment loader for JDK 21 and the root Gradle distribution.
- `MusicLib/`: ignored user-provided local music library, currently used as sample data.
- `data/`: ignored local SQLite data directory.
- `gradle-*/`: ignored local Gradle distribution placed at the repository root.

Implemented backend capabilities as of 2026-06-18:

- Java 21 + Spring Boot 3.5 service.
- Gradle Kotlin DSL build.
- SQLite datasource and Flyway migration.
- Catalog scanner for configured local music library root.
- Default scanner support for FLAC, WAV/WAVE, MP3, M4A, AAC, OGG/OGA, OPUS, WebM, AIFF/AIF/AIFC, ALAC, APE, MKA, and WMA files.
- Album/track persistence with stable IDs.
- ffprobe metadata reader for title, artist, album, album artist, disc, track number, duration, and embedded-cover presence.
- Directory and filename fallback when metadata is absent or unreadable, including common `Artist - Album`, `Artist - Year - Album`, `Disc 1`, `CD2`, `01 - Title`, `03 - Artist - Title`, and `1-03 - Title` patterns.
- Album and track listing APIs.
- Cover file serving from known album cover files and ffmpeg-extracted embedded covers cached under `data/covers`.
- Original audio streaming with HTTP Range support.
- Persistent `main` station timeline.
- Playback commands: play, pause, seek, next, previous, play-track, and mode.
- Shared control password enforcement for station commands and catalog rescan when `VKRS_CONTROL_TOKEN` is configured.
- Server-Sent Events station snapshot stream.
- Listener count updates over SSE.
- Automatic end-of-track transition scheduler based on station version.
- Backend integration tests for schema, scan fallback, playback state, and scheduled track advance.
- TypeScript/React/Vite frontend with album browser, track list, now-playing panel, player bar, SSE subscription, and native browser audio sync.
- Radio-console status metrics for listener count, server time offset, snapshot freshness, and audio format compatibility.
- Production `bootJar` packaging that includes the built frontend and serves it from Spring Boot.
- Production profile, reverse-proxy examples, minimal Dockerfile, and environment example for future server deployment.

Pending large work:

- Frontend polish after real-device playback testing.
- Queue UI and richer station history.
- Further server hardening and service manager examples.

## 3. Historical Prototype Summary

Removed repository shape:

- `backend/`: Flask API, in-memory player state, library scan, and chunk preprocessor.
- `frontend/`: Vite + React single page app, currently concentrated in `src/App.tsx`.
- `scripts/`: setup scripts for local deployment with nginx and gunicorn.
- `MusicLib/`: ignored user-provided local music library, currently used as sample data.

Important prototype behaviors:

- Backend scans albums from a filesystem directory at startup.
- Backend keeps one global in-memory `PlayerState`.
- Frontend polls `/api/status` and downloads complete FLAC files through `/api/tracks/...`.
- `RadioBroadcast` can pre-decode WAV chunks, but the current frontend does not use those chunk endpoints.

Prototype limitations to avoid carrying forward:

- Playback state is memory-only and does not survive restart.
- A multi-worker backend would split state across processes.
- Frontend API, playback engine, synchronization, cache, and UI are all coupled in one file.
- Track identity is based on album and filename rather than stable IDs.
- The chunk subsystem adds CPU and memory cost without being part of the actual playback path.
- There was no test suite.

## 4. Target Technical Stack

Preferred target stack:

- Backend language: Java 21
- Backend framework: Spring Boot 3.x
- Web layer: Spring Web MVC
- Realtime state updates: Server-Sent Events first, WebSocket only if later needed
- Persistence: SQLite for local single-machine mode, PostgreSQL-ready schema for future deployment
- Migrations: Flyway
- Database access: Spring Data JDBC preferred for explicit SQL-oriented modeling; JPA is acceptable only if it stays simple
- Tests: JUnit 5, AssertJ, Testcontainers where PostgreSQL compatibility matters
- Build: Gradle Kotlin DSL
- Frontend language: TypeScript
- Frontend framework: React
- Frontend build tool: Vite
- Frontend data layer: TanStack Query
- Frontend state store: Zustand only for small cross-component UI/player state
- Styling: Tailwind CSS or a restrained component-level CSS approach
- Audio playback: native `<audio>` element plus HTTP Range by default

Why Java is preferred for the long-term version:

- The project is a stateful server with clear domain boundaries and long-lived operational needs.
- Spring Boot gives a mature structure for REST APIs, SSE, static media responses, database migrations, testing, configuration, and production observability.
- Java's type system is useful for preserving correctness during a full rewrite.

Avoid unnecessary complexity:

- Do not use microservices.
- Do not introduce Kafka, Redis, Kubernetes, or a distributed cache in the first version.
- Do not use a custom chunked audio protocol unless the product requirement changes.
- Do not use reactive Spring WebFlux unless there is a measured reason.

## 5. Target Architecture

High-level flow:

```text
Filesystem Music Library
        |
        v
Library Scanner / Metadata Reader
        |
        v
SQLite Catalog
        |
        v
Spring Boot API
  - Catalog API
  - Media API
  - Playback Control API
  - SSE Events
        |
        v
React Frontend
        |
        v
Native Browser Audio Playback
```

Backend module boundaries:

```text
server/src/main/java/com/vkrs/
  catalog/       Albums, tracks, metadata, scanning
  media/         Audio file and cover file serving
  playback/      Authoritative station timeline and commands
  config/        Application configuration
  security/      Shared control password authorization
```

Frontend module boundaries:

```text
frontend/src/
  api/           Typed HTTP clients
  events/        SSE connection and reconnection handling
  audio/         AudioEngine and sync logic
  hooks/         useCatalog, usePlayback, useAudioSync
  components/    UI components
  pages/         RadioPage and future route-level views
  state/         Small Zustand stores if required
  styles/        Shared CSS/Tailwind setup
```

## 6. Core Domain Concepts

### Library

A library is a configured filesystem root that contains audio files. The implementation must not assume the current `MusicLib` or `Library` directory name.

Requirements:

- Library root is configurable through application config.
- Albums and tracks are discovered by scanning the root.
- File paths are stored internally, but never exposed directly as public API identity.
- Track identity uses stable database IDs.
- The sample album can be used for tests, smoke checks, and development only.

### Album

An album is a group of tracks discovered from the filesystem and metadata.

Preferred metadata sources:

1. Embedded audio tags, if present.
2. Folder name and filename fallback.
3. Optional sidecar metadata only if added later.

Current fallback parsing should prefer:

- Album tags over filesystem names.
- Most-common album and album-artist tags across the album when tags differ by track.
- Folder forms such as `Artist - Album`, `Artist - 2024 - Album`, and `2024 - Artist - Album`.
- Parent folder as album artist for `Artist/Album` layouts when the album folder itself has no artist.
- Disc subfolders such as `Disc 1`, `Disc 02`, `CD1`, `CD 2`, and `Volume 1` as disc numbers, while grouping tracks back under the parent album.
- Track filenames such as `01 - Title`, `03 - Artist - Title`, `1-03 - Title`, and `CD1 - 03 - Title`.

Cover discovery should prefer:

- Folder image files named or containing `cover`, `folder`, `front`, `album`, `artwork`, `art`, `jacket`, or `sleeve`.
- Supported folder image extensions: JPG/JPEG, PNG, WebP, GIF, BMP, and AVIF.
- Embedded covers extracted with ffmpeg into `data/covers` only when no suitable folder image exists.

### Track

A track is a playable audio file.

Default supported formats:

- Lossless-first formats: FLAC, WAV/WAVE, AIFF/AIF/AIFC, ALAC, and APE.
- Common lossy or container formats: MP3, M4A, AAC, OGG/OGA, OPUS, WebM, MKA, and WMA.
- MP4 audio is MIME-mapped and can be enabled through `vkrs.media.allowed-extensions`, but is not in the default scanner list because `.mp4` commonly contains video.

Playback quality decision:

- Prefer lossless original-file playback. Serve the source audio file directly with HTTP Range support when the browser can play it.
- Browser support is format-dependent. The frontend should keep warning when the current browser reports that a scanned format is unsupported.
- Transcoding is a fallback for compatibility only, not the default playback path.

Track identity must not be `album + filename`. Use `track_id`.

### Station

A station is a shared playback timeline.

First version:

- One station: `main`

Future-ready:

- Multiple stations can share the same catalog but have independent queues and timeline state.

### Playback Timeline

The server should store a compact authoritative timeline:

```json
{
  "stationId": "main",
  "trackId": "track_123",
  "playing": true,
  "basePositionSeconds": 42.5,
  "updatedAtEpochMillis": 1781530000123,
  "version": 91,
  "mode": "SEQUENTIAL"
}
```

Derived current position:

```text
if playing:
  currentPosition = basePositionSeconds + (serverNow - updatedAt)
else:
  currentPosition = basePositionSeconds
```

This avoids a background loop constantly updating position. The timeline only changes when a command occurs or when the current track reaches its end.

## 7. Playback Synchronization Design

The server is authoritative. The frontend should not decide what is globally playing.

Synchronization process:

1. Browser subscribes to station events through SSE.
2. Browser receives a playback snapshot with `serverTime`, `version`, `trackId`, `position`, and `playing`.
3. Browser estimates server time offset.
4. Browser loads the media URL for the track.
5. Browser compares local audio position with desired server position.
6. Browser corrects drift:
   - Drift <= 300 ms: do nothing.
   - Drift between 300 ms and 1500 ms: optionally adjust `playbackRate` briefly.
   - Drift > 1500 ms: seek directly.
7. Browser resets `playbackRate` to `1.0` after correction.

Initial implementation can skip playback-rate smoothing and use direct seek for larger drift. The design should keep the smoothing hook available.

Important browser behavior:

- User interaction may be required before audio can autoplay.
- The UI should show a blocked/unlocked playback state when needed.
- The browser may suspend audio in hidden tabs; on visibility restore, fetch a fresh station snapshot and resync.

## 8. Media Serving Design

Default approach:

- Serve original audio files over HTTP.
- Support HTTP Range requests.
- Let the browser handle buffering and seeking.

Primary endpoint:

```text
GET /api/media/tracks/{trackId}/stream
```

Expected behavior:

- Validate `trackId`.
- Resolve it to a known file inside the configured library root.
- Prevent path traversal.
- Return `206 Partial Content` for Range requests.
- Return accurate `Content-Type`, `Content-Length`, `Accept-Ranges`, and `Content-Range`.
- Support `HEAD` for metadata checks.

Cover endpoint:

```text
GET /api/media/albums/{albumId}/cover
```

Do not pre-decode every track into WAV chunks in the first version.

Optional future compatibility layer:

- Add cached transcoding with ffmpeg for clients that cannot play FLAC reliably.
- Possible target formats: Opus in WebM/Ogg, AAC/M4A, or HLS for broad compatibility.
- Transcoding should be explicit and cached, not done synchronously on every request.

## 9. Database Model

Initial tables:

```text
album
  id
  title
  album_artist
  folder_path
  cover_path
  created_at
  updated_at

track
  id
  album_id
  title
  artist
  disc_number
  track_number
  duration_seconds
  file_path
  file_name
  file_size_bytes
  file_mtime
  file_hash
  mime_type
  created_at
  updated_at

station
  id
  name
  current_track_id
  playing
  base_position_seconds
  updated_at_epoch_millis
  version
  mode
  created_at
  updated_at

queue_item
  id
  station_id
  track_id
  position
  source
  created_at

play_history
  id
  station_id
  track_id
  started_at
  ended_at
  reason
```

First version can omit `queue_item` if the product remains album-order only, but the service boundary should still make room for it.

Track hashing:

- A full content hash is accurate but expensive.
- First implementation may use a fingerprint made from path, size, and mtime.
- A deeper hash can be computed asynchronously later.

## 10. API Plan

Use `/api` prefix for application APIs.

Catalog:

```text
GET  /api/catalog/albums
GET  /api/catalog/albums/{albumId}
POST /api/catalog/rescan
GET  /api/catalog/scan-status
```

Playback:

```text
GET  /api/stations/main/status
POST /api/stations/main/play
POST /api/stations/main/pause
POST /api/stations/main/next
POST /api/stations/main/previous
POST /api/stations/main/seek
POST /api/stations/main/play-track
POST /api/stations/main/mode
```

Events:

```text
GET /api/stations/main/events
```

Media:

```text
GET  /api/media/tracks/{trackId}/stream
HEAD /api/media/tracks/{trackId}/stream
GET  /api/media/albums/{albumId}/cover
```

Representative status response:

```json
{
  "stationId": "main",
  "version": 91,
  "serverTimeEpochMillis": 1781530000456,
  "playing": true,
  "mode": "SEQUENTIAL",
  "track": {
    "id": "track_123",
    "title": "Example Track",
    "albumId": "album_456",
    "albumTitle": "Example Album",
    "durationSeconds": 245.2,
    "streamUrl": "/api/media/tracks/track_123/stream",
    "coverUrl": "/api/media/albums/album_456/cover"
  },
  "basePositionSeconds": 42.5,
  "updatedAtEpochMillis": 1781530000123,
  "currentPositionSeconds": 42.833
}
```

Control commands should return the new station snapshot after applying the command.

## 11. Playback State Machine

Supported commands:

- `play`
- `pause`
- `seek(positionSeconds)`
- `next`
- `previous`
- `playTrack(trackId)`
- `setMode(mode)`

Rules:

- Every command increments station `version`.
- Every command emits a station event.
- `pause` stores the derived current position as `basePositionSeconds`.
- `play` keeps the current base position and updates `updatedAt`.
- `seek` clamps position to `[0, duration]`.
- `next` and `playTrack` reset position to `0`.
- `previous` should return to previous track if the current position is near the start; otherwise it can seek to `0`. The exact UX rule should be decided before implementation.
- End-of-track transition should be handled by a scheduler that calculates the next expected boundary, not by polling every few hundred milliseconds.

Modes:

- `SEQUENTIAL`: next track follows full-library order.
- `SHUFFLE`: next track is randomly selected while avoiding immediate repeats when possible.

## 12. Frontend Design

The frontend should be a real application, not a landing page.

Primary views:

- Album/sidebar browser
- Track list
- Now playing panel
- Player bar
- Playback controls
- Library scan/status indicator
- Error and offline states

Core frontend services:

### `api/client.ts`

- Owns base URL handling.
- Exposes typed request helpers.
- Handles common errors.

### `events/stationEvents.ts`

- Opens SSE connection.
- Reconnects with backoff.
- Ignores stale events by comparing `version`.

### `audio/AudioEngine.ts`

Owns all direct browser audio operations:

- Load media URL.
- Play.
- Pause.
- Seek.
- Read current time.
- Set playback rate.
- Handle media errors.
- Expose unlock/autoplay state.

React components should not directly manipulate `<audio>` or Web Audio internals.

### `hooks/useAudioSync.ts`

Bridges server station state and `AudioEngine`.

Responsibilities:

- Determine desired server position.
- Load new track when `trackId` changes.
- Apply drift correction.
- Pause local audio when station is paused.
- Resync on tab visibility changes.

### UI principles

- Keep operational controls dense and clear.
- Do not build a marketing landing page.
- Avoid oversized decorative hero sections.
- Use icons for playback controls.
- Ensure mobile layout is usable.
- Keep text and controls from overlapping.

## 13. Configuration

Current application config uses the `vkrs.*` namespace:

```text
vkrs.data-dir
vkrs.library.root
vkrs.station.default-id
vkrs.media.ffprobe-path
vkrs.media.ffmpeg-path
vkrs.media.allowed-extensions
vkrs.media.enable-transcoding
vkrs.security.control-token
```

Environment variables should be supported for deployment:

```text
VKRS_SERVER_PORT
VKRS_DATA_DIR
VKRS_LIBRARY_ROOT
VKRS_FFPROBE_PATH
VKRS_FFMPEG_PATH
VKRS_DEFAULT_STATION_ID
VKRS_CONTROL_TOKEN
```

Never hardcode a developer-specific path.

## 14. Security And Safety

Important safety requirements:

- Never serve arbitrary filesystem paths.
- All media responses must resolve from known database records.
- Database file paths must be validated against the configured library root.
- Control endpoints should be protected before exposing beyond localhost.
- Library scanning must tolerate corrupt files and unreadable metadata.
- A bad track must not crash the server.
- SSE clients must be cleaned up when disconnected.

Initial auth can be simple:

- Read-only APIs available on local network.
- Control APIs require a shared admin token.

Future auth:

- User accounts.
- Per-station permissions.
- Read-only listener mode.

## 15. Testing Strategy

Backend tests:

- Catalog scanning with a temporary test library.
- Metadata fallback behavior.
- Path traversal prevention.
- HTTP Range responses.
- Playback state machine transitions.
- End-of-track scheduling.
- SSE event emission after commands.
- Persistence and restart recovery.

Frontend tests:

- API response parsing.
- Station event stale-version handling.
- Audio sync drift decision logic.
- Component rendering for empty, loading, playing, paused, and error states.

End-to-end smoke tests:

- Start backend with sample library.
- Load frontend.
- Confirm album appears.
- Play track.
- Seek.
- Pause/resume.
- Reload page and resync.

The local sample album can be used as a smoke-test fixture, but tests should not depend on its exact album name.

Implemented backend test coverage so far:

- Flyway schema creation.
- Library scanning with embedded-tag parsing, filename/folder fallback, disc subfolder grouping, folder cover discovery, and media-format filtering.
- Station command timeline transitions.
- Version-guarded end-of-track advance.
- Control password enforcement for station commands and catalog rescan.

## 16. Deployment Plan

Simple local deployment:

```text
Spring Boot service
  - serves the built React frontend
  - serves /api, /actuator, and media streams
  - reads config from environment or application config file

Caddy or nginx, optional
  - terminates TLS
  - proxies all traffic to Spring Boot
  - preserves SSE and HTTP Range behavior

SQLite database
  - stored outside source tree in a configured data directory
```

Container deployment:

```text
docker-compose.yml
  backend
  optional caddy/nginx reverse proxy
  optional postgres
  mounted music library volume
  mounted data volume
```

The first version should support non-container local development.

Current deployment artifacts:

- `server/src/main/resources/application-prod.yml`
- `deploy/Caddyfile.example`
- `deploy/nginx.conf.example`
- `deploy/vkrs.env.example`
- `Dockerfile`

## 17. Migration And Refactor Plan

Recommended phased rewrite:

### Phase 1: Design Freeze And Test Fixture

- Keep this document as the source of architectural intent.
- Identify the local sample album as a development fixture only.
- Add a minimal smoke test plan.
- Decide Java package names and target folder layout.

Status: done.

### Phase 2: New Backend Skeleton

- Add Spring Boot project.
- Add config loading.
- Add SQLite and Flyway.
- Add health endpoint.
- Add catalog schema.

Status: done.

### Phase 3: Catalog And Media

- Implement scanner.
- Persist albums and tracks.
- Implement album and track APIs.
- Implement cover serving.
- Implement audio stream endpoint with Range support.

Status: done for local files, folder covers, and embedded cover extraction through ffmpeg.

### Phase 4: Playback Core

- Implement station timeline model.
- Implement playback commands.
- Persist station state.
- Add scheduler for end-of-track transitions.
- Add unit tests around all state transitions.

Status: core done; queue/history behavior remains future work.

### Phase 5: Events

- Implement SSE.
- Broadcast snapshots on command and automatic transitions.
- Add reconnect and stale-version behavior.

Status: backend SSE done; frontend receives station snapshots and ignores stale versions through the query cache.

### Phase 6: Frontend Rewrite

- Create typed API layer.
- Create `AudioEngine`.
- Create playback sync hook.
- Build album list, track list, now-playing panel, and player bar.
- Add loading, empty, offline, and autoplay-blocked states.

Status: first usable version done; continue with visual QA and real-device browser playback testing.

### Phase 7: Replace Prototype

- Remove unused Flask backend once Java backend reaches feature parity.
- Remove unused chunk endpoints and Web Audio whole-buffer logic unless a measured requirement returns.
- Update README and deployment scripts.

Status: old Flask backend and prototype React frontend have been removed; production jar packaging serves the new frontend; README is updated; service-manager and reverse-proxy examples remain pending.

## 18. Product Decisions

Decided on 2026-06-17:

- Playback controls require a shared password. Backend enforcement uses `VKRS_CONTROL_TOKEN`; frontend presents this as a control password.
- Sequential playback moves across the full library.
- Deployment target is server-ready, not only a local desktop prototype.
- Playback should prioritize lossless original-file delivery.
- Frontend should feel like a radio control console and emphasize multi-listener synchronization state.

Decisions still needed:

- Should there be one global station forever, or should multi-station be first-class soon?
- Should `previous` go to previous track immediately, or restart current track when position is above a threshold?
- Should the library support nested folders beyond album directories?
- Should rescan be manual, automatic, or both?
- Should queueing and "play next" be included in v1?

Until these are answered, implement the smallest stable version:

- One station.
- Admin-token controls.
- Manual rescan plus optional startup scan.
- Original-file streams with Range support for the configured audio extension list.
- Sequential and shuffle modes.
- No queue UI in v1.

## 19. Non-Goals For First Version

Do not implement these in the first production-grade rewrite:

- Public user accounts.
- Social features.
- Comments or chat.
- Cloud library sync.
- Internet radio ingestion.
- Complex recommendation engine.
- Mobile native apps.
- Multi-server clustering.
- Real-time collaborative queue voting.

These can be added later only after the station timeline, catalog, and media serving are stable.

## 20. Success Criteria

The rewrite is successful when:

- The app can scan a configured local library without hardcoded paths.
- The browser can list albums and tracks.
- A listener can start playback from the web UI.
- Multiple browsers stay reasonably synchronized.
- Refreshing a browser restores the current station state.
- Restarting the backend restores catalog and station state.
- Media streaming supports seeking through HTTP Range.
- Control commands are protected.
- Backend core behavior has tests.
- Frontend playback sync is isolated from UI components.
