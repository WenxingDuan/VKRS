# Video Killed the Radio Star

Synchronized, lossless web radio built with Flask + React (Vite + Tailwind). The server keeps a single global playhead; every listener hears the same track in sync while the browser buffers audio locally with the Web Audio API.

## Highlights
- One library, many listeners: shared play/pause/next/seek state across all clients.
- Lossless playback: FLAC served directly; browser decodes and buffers whole tracks.
- Resilient frontend: guarded Web Audio scheduling to avoid double-audio issues, LRU audio cache to constrain memory.
- Fast boot: single setup script installs deps, builds frontend, syncs assets, configures nginx, launches Gunicorn.
- Log safety: backend log capped to ~10 MB with a rotated copy (`radio.log.1`).

## Stack
- Backend: Python + Flask, Gunicorn, soundfile for decoding, nginx as static proxy.
- Frontend: React 19, Vite, Tailwind, Axios, Web Audio API.

## Repo Layout
```
.
├── MusicLib/                 # Sample FLAC library (replace with your own)
├── backend/                  # Flask app and player core
│   ├── app.py                # Routes
│   ├── library.py            # Library scan + cover detection
│   ├── player_state.py       # Shared playhead state
│   ├── radio.py              # Broadcast/track advancement
│   └── requirements.txt
├── frontend/                 # Vite/React UI
│   └── src/App.tsx           # Player UI + Web Audio logic
├── deploy/frontend/          # Synced build artifacts for nginx
├── logs/radio.log            # Backend log (capped)
├── run/radio.pid             # Gunicorn PID
└── scripts/                  # Setup + nginx helpers
```

## Prerequisites
- Python 3.12 (>=3.10 works) and Node.js 18+
- FLAC library, organized as:
```
MusicLib/
  Album/
    01 - Track.flac
    02 - Track.flac
    cover.jpg|cover.png (optional)
```
- macOS: `brew install libsndfile` for `soundfile` to decode.
- Ubuntu (apt): `sudo apt-get update && sudo apt-get install -y python3-venv python3-pip nodejs npm nginx libsndfile1`

## Development Quick Start
```bash
python3 -m venv .venv
source .venv/bin/activate
pip install -r backend/requirements.txt

cd frontend
npm install
npm run dev  # Vite dev server
```
Backend (dev):
```bash
export FLASK_APP=backend.app
export FLASK_RUN_PORT=5000
flask run --reload
```

## One-Command Deploy (macOS / Homebrew nginx)
Runs end-to-end: stop old Gunicorn, cap/rotate log, install deps, build frontend, sync assets, configure nginx, start backend.
```bash
sudo PYTHON_BIN=python3.12 \
NGINX_CONF_DIR=/opt/homebrew/etc/nginx \
GUNICORN_TIMEOUT=600 \
./scripts/setup_radio.sh
```
Key env vars (defaults in parentheses):
- `MUSIC_LIBRARY` (`./MusicLib`): FLAC library root.
- `BACKEND_HOST`/`BACKEND_PORT` (`127.0.0.1`/`8000`): Gunicorn bind.
- `SERVER_NAME` (`radio.local`): nginx server_name.
- `PUBLIC_DIR` (`./deploy/frontend`): where the built UI is synced.
- `WORKER_CLASS` (`sync`), `GUNICORN_TIMEOUT` (`300`), `DEFAULT_PLAY_MODE` (`sequential`).
- `SKIP_BACKEND_START` (`0`), `SKIP_NGINX` (`0`).

After running, visit `http://radio.local/` (add `127.0.0.1 radio.local` to `/etc/hosts` if needed). API base: `http://127.0.0.1:8000/`.

## One-Command Deploy (Ubuntu)
`setup_radio_ubuntu.sh` targets the default Ubuntu layout (/etc/nginx, system OpenSSL, apt packages). It performs the same steps: stop old Gunicorn, cap/rotate log, install deps, build frontend, sync assets, configure nginx, start backend.
```bash
sudo PYTHON_BIN=python3.12 \
SERVER_NAME=radio.local \
BACKEND_HOST=127.0.0.1 \
BACKEND_PORT=8000 \
GUNICORN_TIMEOUT=600 \
./scripts/setup_radio_ubuntu.sh
```
Key env vars mirror the macOS script: `MUSIC_LIBRARY`, `PUBLIC_DIR`, `WORKER_CLASS`, `DEFAULT_PLAY_MODE`, `SKIP_BACKEND_START`, `SKIP_NGINX`, `NGINX_CONF_DIR` (defaults to /etc/nginx on Ubuntu).
After running, ensure `/etc/hosts` has `127.0.0.1 radio.local`, then open `http://radio.local/`.

## API Cheatsheet
- `GET /api/albums` — library listing with cover URLs
- `GET /api/status` — current album/track/position/mode
- `POST /api/play`, `/api/pause`
- `POST /api/next`, `/api/previous`
- `POST /api/play_track` — `{album, filename}`
- `POST /api/seek` — `{position: seconds}`
- `POST /api/set_mode` — `{mode: sequential|random}`
- `GET /api/tracks/<album>/<track>` — full FLAC
- `GET /cover/<album>` — cover art

## Playback Model
- Server maintains a monotonic playhead; `RadioBroadcast` advances tracks when they end.
- Frontend polls status (3s active-tab interval) and resyncs Web Audio only when drift exceeds a threshold.
- Audio cache keeps up to 4 decoded buffers; ArrayBuffers are released after decode to save memory.

## Operations
- Stop backend: `kill $(cat run/radio.pid)`
- Logs: `logs/radio.log` auto-truncated at ~10 MB, previous at `logs/radio.log.1`.
- Redeploy: rerun the setup script (can set `SKIP_NGINX=1` to avoid touching nginx).
