#!/system/bin/sh
# Update an installed daemon from this checkout and restart it (run as root on the Android host).
# Keeps the previous files in /opt/turbo-android.prev and puts them back if the new daemon does not stay up.
# DELAY=<seconds> waits first, so a session running under the daemon can finish its reply.
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
SRC_DIR=$(dirname -- "$SCRIPT_DIR")
DEST="$CHROOT/opt/turbo-android"
PREV="$CHROOT/opt/turbo-android.prev"
PID_FILE="$CHROOT/var/lib/turbo-android/daemon.pid"

sleep "${DELAY:-0}"

if [ ! -d "$DEST/daemon" ]; then
  echo "[update.sh] $DEST not found. Run install.sh first." >&2
  exit 1
fi

copy_tree() {
  # $1 = source root, $2 = destination root
  mkdir -p "$2/daemon/adapters" "$2/mcp"
  cp "$1/daemon/"*.mjs "$2/daemon/"
  cp "$1/daemon/adapters/"*.mjs "$2/daemon/adapters/"
  cp "$1/daemon/codex.rules" "$1/daemon/screen.py" "$2/daemon/"
  cp "$1/mcp/android-mcp.mjs" "$2/mcp/"
  chown -R 0:0 "$2/daemon" "$2/mcp"
  chmod 755 "$2/daemon" "$2/daemon/adapters" "$2/mcp"
  chmod 644 "$2/daemon/"*.mjs "$2/daemon/adapters/"*.mjs "$2/daemon/codex.rules"
  chmod 755 "$2/daemon/turbo-android-d.mjs" "$2/daemon/screen.py" "$2/mcp/android-mcp.mjs"
}

alive() {
  PID=$(tr -d ' \r\n' < "$PID_FILE" 2>/dev/null || true)
  [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null
}

copy_tree "$DEST" "$PREV"
sh "$SCRIPT_DIR/stop.sh"
copy_tree "$SRC_DIR" "$DEST"

if sh "$SCRIPT_DIR/start.sh" && sleep 3 && alive; then
  echo "[update.sh] Updated and running."
  exit 0
fi

echo "[update.sh] New daemon did not stay up; restoring the previous files." >&2
sh "$SCRIPT_DIR/stop.sh" || true
copy_tree "$PREV" "$DEST"
sh "$SCRIPT_DIR/start.sh"
exit 1
