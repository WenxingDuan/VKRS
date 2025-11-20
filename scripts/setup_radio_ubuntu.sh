#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd -- "$SCRIPT_DIR/.." && pwd)"

PYTHON_BIN="${PYTHON_BIN:-python3}"
VENV_DIR="${VENV_DIR:-$ROOT_DIR/.venv}"
MUSIC_LIBRARY="${MUSIC_LIBRARY:-$ROOT_DIR/MusicLib}"
BACKEND_HOST="${BACKEND_HOST:-127.0.0.1}"
BACKEND_PORT="${BACKEND_PORT:-8000}"
PUBLIC_DIR="${PUBLIC_DIR:-$ROOT_DIR/deploy/frontend}"
SERVER_NAME="${SERVER_NAME:-radio.local}"
NGINX_CONF_DIR="${NGINX_CONF_DIR:-/etc/nginx}"
CONFIG_NAME="${CONFIG_NAME:-musicradio}"
WORKER_CLASS="${WORKER_CLASS:-sync}"
GUNICORN_TIMEOUT="${GUNICORN_TIMEOUT:-300}"
DEFAULT_PLAY_MODE="${DEFAULT_PLAY_MODE:-sequential}"
BACKEND_LOG="${BACKEND_LOG:-$ROOT_DIR/logs/radio.log}"
PID_FILE="${PID_FILE:-$ROOT_DIR/run/radio.pid}"

SKIP_BACKEND_START="${SKIP_BACKEND_START:-${SKIP_SERVER_START:-0}}"
SKIP_NGINX="${SKIP_NGINX:-0}"

MAX_LOG_SIZE_BYTES=$((10 * 1024 * 1024))

log() {
  printf '[setup-ubuntu] %s\n' "$*"
}

require_cmd() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "[error] Missing required command: $1" >&2
    exit 1
  fi
}

ensure_dirs() {
  mkdir -p "$ROOT_DIR/logs" "$ROOT_DIR/run" "$PUBLIC_DIR"
}

rotate_backend_log() {
  if [[ ! -f "$BACKEND_LOG" ]]; then
    return
  fi
  local size
  size=$(stat -c%s "$BACKEND_LOG" 2>/dev/null || stat -f%z "$BACKEND_LOG" 2>/dev/null || echo 0)
  if [[ ${size:-0} -gt $MAX_LOG_SIZE_BYTES ]]; then
    log "Truncating backend log (size ${size} > ${MAX_LOG_SIZE_BYTES})"
    mv -f "$BACKEND_LOG" "${BACKEND_LOG}.1" 2>/dev/null || true
    : >"$BACKEND_LOG"
  fi
}

ensure_venv() {
  if [[ ! -d "$VENV_DIR" ]]; then
    log "Creating Python venv at $VENV_DIR"
    "$PYTHON_BIN" -m venv "$VENV_DIR"
  fi
  "$VENV_DIR/bin/python" -m pip install --upgrade pip >/dev/null
}

install_backend_deps() {
  log "Installing backend dependencies"
  "$VENV_DIR/bin/pip" install -r "$ROOT_DIR/backend/requirements.txt" >/dev/null
}

build_frontend() {
  log "Building frontend"
  pushd "$ROOT_DIR/frontend" >/dev/null
  rm -rf dist
  npm install >/dev/null
  npm run build >/dev/null
  popd >/dev/null
}

sync_frontend() {
  log "Syncing frontend build to $PUBLIC_DIR"
  if command -v rsync >/dev/null 2>&1; then
    rsync -a --delete "$ROOT_DIR/frontend/dist/" "$PUBLIC_DIR"/
  else
    rm -rf "$PUBLIC_DIR"/*
    cp -R "$ROOT_DIR/frontend/dist/." "$PUBLIC_DIR"/
  fi
}

configure_nginx() {
  if [[ "$SKIP_NGINX" == "1" ]]; then
    log "Skipping nginx configuration"
    return
  fi
  log "Configuring nginx (server_name=$SERVER_NAME, conf_dir=$NGINX_CONF_DIR)"
  local cmd=("$SCRIPT_DIR/configure_nginx.sh")
  local envs=(SERVER_NAME="$SERVER_NAME" BACKEND_HOST="$BACKEND_HOST" BACKEND_PORT="$BACKEND_PORT" PUBLIC_DIR="$PUBLIC_DIR" CONFIG_NAME="$CONFIG_NAME" NGINX_CONF_DIR="$NGINX_CONF_DIR")
  if [[ $EUID -ne 0 ]]; then
    if command -v sudo >/dev/null 2>&1; then
      sudo env "${envs[@]}" "${cmd[@]}"
    else
      echo "[setup-ubuntu] sudo unavailable; run configure script manually" >&2
    fi
  else
    env "${envs[@]}" "${cmd[@]}"
  fi
}

stop_existing_backend() {
  if [[ -f "$PID_FILE" ]]; then
    local old_pid
    old_pid=$(cat "$PID_FILE" || true)
    if [[ -n "$old_pid" ]] && kill -0 "$old_pid" >/dev/null 2>&1; then
      log "Stopping existing backend process $old_pid"
      kill "$old_pid"
      wait "$old_pid" 2>/dev/null || true
    fi
    rm -f "$PID_FILE"
  fi
}

start_backend() {
  if [[ "$SKIP_BACKEND_START" == "1" ]]; then
    log "SKIP_BACKEND_START=1, not launching backend"
    return
  fi
  log "Starting backend with gunicorn on ${BACKEND_HOST}:${BACKEND_PORT}"
  nohup env \
    MUSIC_LIBRARY="$MUSIC_LIBRARY" \
    DEFAULT_PLAY_MODE="$DEFAULT_PLAY_MODE" \
    PYTHONPATH="$ROOT_DIR" \
    "$VENV_DIR/bin/gunicorn" backend.app:app \
    --chdir "$ROOT_DIR" \
    --worker-class "$WORKER_CLASS" \
    --timeout "$GUNICORN_TIMEOUT" \
    --bind "${BACKEND_HOST}:${BACKEND_PORT}" \
    --access-logfile - >>"$BACKEND_LOG" 2>&1 &
  local new_pid=$!
  echo "$new_pid" >"$PID_FILE"
  log "Backend started with PID $new_pid (logs: $BACKEND_LOG)"
}

main() {
  require_cmd "$PYTHON_BIN"
  require_cmd npm
  require_cmd node

  log "Project root: $ROOT_DIR"
  log "Music library: $MUSIC_LIBRARY"
  ensure_dirs
  rotate_backend_log
  stop_existing_backend
  ensure_venv
  install_backend_deps
  build_frontend
  sync_frontend
  configure_nginx
  start_backend
  log "Setup complete. Visit http://$SERVER_NAME/ (proxy) or http://${BACKEND_HOST}:${BACKEND_PORT}/ for APIs."
  if [[ "$SKIP_BACKEND_START" != "1" ]]; then
    local pid_hint
    pid_hint=$(cat "$PID_FILE" 2>/dev/null || echo "<pid>")
    log "To stop backend: kill $pid_hint"
  fi
}

main "$@"
