#!/system/bin/sh
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
PID_REL="/var/lib/turbo-android/daemon.pid"
LOG_REL="/var/log/turbo-android-d.log"
PID_FILE="$CHROOT$PID_REL"

# Recover the user's keyboard after an interrupted type_text operation.
PREV_IME_FILE="/data/local/tmp/turbo_prev_ime"
if [ -f "$PREV_IME_FILE" ]; then
  PREV_IME=$(cat "$PREV_IME_FILE")
  if [ -n "$PREV_IME" ] && [ "$PREV_IME" != "null" ]; then
    ime set "$PREV_IME" || true
  fi
  rm -f "$PREV_IME_FILE"
fi

if [ ! -d "$CHROOT/opt/turbo-android" ]; then
  echo "[start.sh] Error: $CHROOT/opt/turbo-android not found. Run install.sh first." >&2
  exit 1
fi

# Ensure proc is mounted inside chroot so /proc/1/root works
if [ ! -e "$CHROOT/proc/1" ]; then
  mount -t proc proc "$CHROOT/proc" 2>/dev/null || true
fi

if [ -f "$PID_FILE" ]; then
  OLD_PID=$(tr -d ' \r\n' < "$PID_FILE" 2>/dev/null || true)
  if [ -n "$OLD_PID" ] && chroot "$CHROOT" /bin/kill -0 "$OLD_PID" 2>/dev/null; then
    echo "[start.sh] turbo-android-d is already running (PID $OLD_PID)"
    exit 0
  fi
  rm -f "$PID_FILE"
fi

chroot "$CHROOT" /bin/sh -c "
  PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
  export PATH
  nohup env -i PATH=\$PATH HOME=/root TMPDIR=/tmp LANG=C.UTF-8 node /opt/turbo-android/daemon/turbo-android-d.mjs >> '$LOG_REL' 2>&1 < /dev/null &
  echo \$! > '$PID_REL'
"

sleep 1
NEW_PID=$(tr -d ' \r\n' < "$PID_FILE" 2>/dev/null || true)
if [ -n "$NEW_PID" ] && chroot "$CHROOT" /bin/kill -0 "$NEW_PID" 2>/dev/null; then
  echo "[start.sh] turbo-android-d started (PID $NEW_PID), log: $CHROOT$LOG_REL"
else
  echo "[start.sh] Failed to start turbo-android-d. Last log lines:" >&2
  tail -n 30 "$CHROOT$LOG_REL" >&2 2>/dev/null || true
  exit 1
fi
