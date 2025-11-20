#!/usr/bin/env bash
set -Eeuo pipefail

ROOT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER_NAME="${SERVER_NAME:-radio.local}"
PUBLIC_DIR="${PUBLIC_DIR:-$ROOT_DIR/deploy/frontend}"
BACKEND_HOST="${BACKEND_HOST:-127.0.0.1}"
BACKEND_PORT="${BACKEND_PORT:-8000}"
CONFIG_NAME="${CONFIG_NAME:-musicradio}"
NGINX_CONF_DIR="${NGINX_CONF_DIR:-}"

if [[ -z "$NGINX_CONF_DIR" ]]; then
  if [[ -d /etc/nginx ]]; then
    NGINX_CONF_DIR=/etc/nginx
  elif [[ -d /usr/local/etc/nginx ]]; then
    NGINX_CONF_DIR=/usr/local/etc/nginx
  else
    echo "[error] Cannot locate nginx configuration directory. Set NGINX_CONF_DIR explicitly." >&2
    exit 1
  fi
fi

AVAILABLE_DIR="$NGINX_CONF_DIR/sites-available"
ENABLED_DIR="$NGINX_CONF_DIR/sites-enabled"
if [[ ! -d "$AVAILABLE_DIR" ]]; then
  if [[ -d "$NGINX_CONF_DIR/servers" ]]; then
    AVAILABLE_DIR="$NGINX_CONF_DIR/servers"
    ENABLED_DIR="$AVAILABLE_DIR"
  elif [[ -d "$NGINX_CONF_DIR/conf.d" ]]; then
    AVAILABLE_DIR="$NGINX_CONF_DIR/conf.d"
    ENABLED_DIR="$AVAILABLE_DIR"
  else
    AVAILABLE_DIR="$NGINX_CONF_DIR"
    ENABLED_DIR="$NGINX_CONF_DIR"
  fi
fi

SITE_CONF="$AVAILABLE_DIR/$CONFIG_NAME.conf"

if [[ ! -d "$PUBLIC_DIR" ]]; then
  echo "[info] Creating public directory at $PUBLIC_DIR"
  mkdir -p "$PUBLIC_DIR"
fi
PUBLIC_DIR_ABS="$(cd "$PUBLIC_DIR" && pwd)"

log() {
  printf '[nginx-setup] %s\n' "$*"
}

SUDO_CMD=""
if [[ $EUID -ne 0 ]]; then
  if command -v sudo >/dev/null 2>&1; then
    SUDO_CMD="sudo"
  else
    echo "[error] Script must be run as root or have sudo available." >&2
    exit 1
  fi
fi

log "Writing nginx config to $SITE_CONF"
cat <<'NGINX' | sed \
  -e "s#__SERVER_NAME__#$SERVER_NAME#g" \
  -e "s#__PUBLIC_DIR__#$PUBLIC_DIR_ABS#g" \
  -e "s#__BACKEND_HOST__#$BACKEND_HOST#g" \
  -e "s#__BACKEND_PORT__#$BACKEND_PORT#g" > /tmp/musicradio.conf
server {
    listen 80;
    server_name __SERVER_NAME__;

    root __PUBLIC_DIR__;
    index index.html;

    location / {
        try_files $uri $uri/ /index.html;
    }

    location /api {
        proxy_pass http://__BACKEND_HOST__:__BACKEND_PORT__;
        proxy_set_header Host $host;
        proxy_read_timeout 3600;
    }

    location /cover {
        proxy_pass http://__BACKEND_HOST__:__BACKEND_PORT__;
    }

}
NGINX
$SUDO_CMD mv /tmp/musicradio.conf "$SITE_CONF"

if [[ -d "$ENABLED_DIR" && "$ENABLED_DIR" != "$AVAILABLE_DIR" ]]; then
  LINK_PATH="$ENABLED_DIR/$CONFIG_NAME.conf"
  if [[ ! -L "$LINK_PATH" ]]; then
    log "Creating symlink $LINK_PATH -> $SITE_CONF"
    $SUDO_CMD ln -sf "$SITE_CONF" "$LINK_PATH"
  else
    log "Symlink already exists: $LINK_PATH"
  fi
fi

log "Testing nginx configuration"
$SUDO_CMD nginx -t

log "Reloading nginx"
if $SUDO_CMD systemctl reload nginx 2>/dev/null; then
  :
elif $SUDO_CMD service nginx reload 2>/dev/null; then
  :
else
  $SUDO_CMD nginx -s reload
fi

log "Nginx configured. Visit http://$SERVER_NAME/ after running ./scripts/setup_radio.sh"
