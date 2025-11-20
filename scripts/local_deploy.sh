#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
export SKIP_NGINX="${SKIP_NGINX:-1}"
exec "$SCRIPT_DIR/setup_radio.sh" "$@"
