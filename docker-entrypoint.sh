#!/bin/sh
# Bind-mounted data dirs are often created by Docker as root. Start as root,
# make sure the app user owns DATA_DIR, then drop privileges before running.
set -e
if [ "$(id -u)" = "0" ]; then
  mkdir -p "$DATA_DIR"
  chown -R node:node "$DATA_DIR" 2>/dev/null || true
  exec setpriv --reuid=node --regid=node --init-groups "$@"
fi
exec "$@"
