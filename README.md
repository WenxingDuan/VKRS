# VKRS

VKRS is being rebuilt as a synchronized private web radio system.

The old Flask backend and prototype React frontend have been removed. The current source tree is the start of the new Java/Spring Boot implementation described in [PROJECT_MEMORY.md](PROJECT_MEMORY.md).

## Current Stack

- Backend: Java 21, Spring Boot 3.5, Spring Web MVC
- Database: SQLite, Flyway migrations
- Build: Gradle Kotlin DSL
- Frontend: TypeScript, React, Vite, TanStack Query
- Audio strategy: original-file playback through browser-native HTTP Range media endpoints, with lossless formats preferred
- Default audio extensions: `flac`, `wav`, `wave`, `mp3`, `m4a`, `aac`, `ogg`, `oga`, `opus`, `webm`, `aif`, `aiff`, `aifc`, `alac`, `ape`, `mka`, `wma`

## Repository Layout

```text
.
├── PROJECT_MEMORY.md       # retained design plan and product memory
├── server/                 # new Spring Boot backend
├── frontend/               # new React frontend
├── scripts/dev_env.ps1     # local environment loader
├── MusicLib/               # ignored local test music library
└── gradle-*/               # ignored local Gradle distribution
```

## Local Environment

From PowerShell at the repository root:

```powershell
. .\scripts\dev_env.ps1
```

The script prepares this shell process to use:

- JDK 21
- the local root-level Gradle distribution, if present
- existing Node, npm, ffmpeg, Docker, and SQLite tools

## Backend Commands

```powershell
gradle :server:test
gradle :server:bootRun
gradle :server:bootJar
```

The backend defaults to:

- server port: `8080`
- data directory: `./data`
- SQLite database: `./data/vkrs.db`
- library root: `./MusicLib`
- ffprobe executable: `ffprobe`
- ffmpeg executable for embedded cover extraction: `ffmpeg`

Environment overrides:

```text
VKRS_SERVER_PORT
VKRS_DATA_DIR
VKRS_LIBRARY_ROOT
VKRS_FFPROBE_PATH
VKRS_FFMPEG_PATH
VKRS_DEFAULT_STATION_ID
VKRS_CONTROL_TOKEN
VKRS_MEDIA_ALLOWED_EXTENSIONS
```

`VKRS_MEDIA_ALLOWED_EXTENSIONS` can be supplied as a comma-separated list when the default scanner whitelist needs to be changed. The backend has MIME mappings for the default list and for `mp4` when it is explicitly enabled.

## Control Password

Set `VKRS_CONTROL_TOKEN` before exposing VKRS beyond a private local machine. When this value is configured, mutating control endpoints require the same value in `X-VKRS-Control-Token`; the frontend asks for it as the control password and stores it in the browser.

Read-only catalog, media, station status, and SSE endpoints remain available to listeners.

## Frontend Commands

From `frontend/`:

```powershell
npm install
npm run build
npm run dev
```

Run the backend and frontend in two foreground terminals during development. The Vite dev server defaults to `http://localhost:5173` and proxies `/api` plus `/actuator` to `http://localhost:8080`. Set `VITE_API_BASE_URL` only when the frontend should call a different backend origin.

## Production Package

The production Spring Boot jar includes the built frontend. From the repository root:

```powershell
gradle :server:bootJar
```

Run it with explicit server settings:

```powershell
$env:VKRS_LIBRARY_ROOT="D:\Music"
$env:VKRS_DATA_DIR="D:\vkrs-data"
$env:VKRS_CONTROL_TOKEN="change-this-control-password"
java -jar .\server\build\libs\server-0.1.0-SNAPSHOT.jar
```

Then open `http://localhost:8080`. The same process serves the React UI, `/api`, `/actuator`, and media streams.

For server deployment, use the production profile:

```powershell
$env:SPRING_PROFILES_ACTIVE="prod"
$env:VKRS_LIBRARY_ROOT="D:\Music"
$env:VKRS_DATA_DIR="D:\vkrs-data"
$env:VKRS_CONTROL_TOKEN="change-this-control-password"
java -jar .\server\build\libs\server-0.1.0-SNAPSHOT.jar
```

Reverse-proxy examples are available in:

- `deploy/Caddyfile.example`
- `deploy/nginx.conf.example`

They proxy all traffic to Spring Boot and include settings for SSE and HTTP Range media requests.

Optional Docker image after building the jar:

```powershell
docker build -t vkrs:local .
docker run --rm -p 8080:8080 --env-file .\deploy\vkrs.env.example -v "D:\Music:/music:ro" -v "D:\vkrs-data:/data" vkrs:local
```

Use a real env file instead of the example password before exposing the service.

## Current API

Available endpoints:

```text
GET /api/system/status
GET /api/catalog/albums
GET /api/catalog/albums/{albumId}
POST /api/catalog/rescan
GET /api/catalog/scan-status
GET /api/media/tracks/{trackId}/stream
GET /api/media/albums/{albumId}/cover
GET /api/stations/{stationId}/status
GET /api/stations/{stationId}/events
POST /api/stations/{stationId}/play
POST /api/stations/{stationId}/pause
POST /api/stations/{stationId}/seek
POST /api/stations/{stationId}/next
POST /api/stations/{stationId}/previous
POST /api/stations/{stationId}/play-track
POST /api/stations/{stationId}/mode
GET /actuator/health
```

Implemented so far:

- SQLite schema migration
- manual library rescan
- album/track catalog listing
- embedded metadata parsing through ffprobe, with directory and filename fallback
- album grouping across `Disc 1`, `CD2`, and similar disc subfolders
- filename fallback for `01 - Title`, `03 - Artist - Title`, `1-03 - Title`, and similar patterns
- original media file streaming with HTTP Range support
- default scan support for FLAC, WAV/WAVE, MP3, M4A, AAC, OGG/OGA, OPUS, WebM, AIFF/AIF/AIFC, ALAC, APE, MKA, and WMA files
- cover serving from album folder images such as `cover`, `folder`, `front`, `album`, `artwork`, `jacket`, and `sleeve`
- embedded album cover extraction through ffmpeg into the local `data/covers` cache when no folder cover exists
- persistent station playback timeline
- play, pause, seek, next, previous, play-track, and mode commands
- control password enforcement for station commands and catalog rescan when `VKRS_CONTROL_TOKEN` is configured
- SSE station snapshot stream
- automatic end-of-track transition scheduling
- React web UI with album browser, track list, station controls, SSE updates, and browser audio sync
- production boot jar packaging that serves the built frontend
- radio-console status metrics for listener count, server time offset, snapshot freshness, and audio format support
- browser-side lossless format compatibility detection

Server hardening, reverse-proxy examples, and real-device playback checks remain next according to `PROJECT_MEMORY.md`.
