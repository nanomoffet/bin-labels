#!/bin/sh
# Bind-mounted data dirs are often created by Docker as root. Start as root,
# make sure the app user owns DATA_DIR (and BACKUP_DIR), then drop privileges.
set -e
if [ "$(id -u)" = "0" ]; then
  for d in "$DATA_DIR" ${BACKUP_DIR:+"$BACKUP_DIR"}; do
    mkdir -p "$d"
    chown -R node:node "$d" 2>/dev/null || true
  done
  exec setpriv --reuid=node --regid=node --init-groups "$@"
fi
exec "$@"
