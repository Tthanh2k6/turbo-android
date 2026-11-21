#!/system/bin/sh
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
STATE_REL="/var/lib/turbo-android"
PID_REL="$STATE_REL/daemon.pid"
WATCHDOG_PID_REL="$STATE_REL/watchdog.pid"
STOP_FLAG_REL="$STATE_REL/stop.flag"
LOG_REL="/var/log/turbo-android-d.log"

PID_FILE="$CHROOT$PID_REL"
WATCHDOG_PID_FILE="$CHROOT$WATCHDOG_PID_REL"
STOP_FLAG="$CHROOT$STOP_FLAG_REL"

if [ ! -d "$CHROOT/opt/turbo-android" ]; then
  echo "[start.sh] Error: $CHROOT/opt/turbo-android not found. Run install.sh first." >&2
  exit 1
fi

rm -f "$STOP_FLAG"

if [ -f "$PID_FILE" ]; then
  OLD_PID=$(tr -d ' \r\n' < "$PID_FILE" 2>/dev/null || true)
  if [ -n "$OLD_PID" ] && kill -0 "$OLD_PID" 2>/dev/null; then
    echo "[start.sh] turbo-android-d is already running (PID $OLD_PID)"
    exit 0
  fi
  rm -f "$PID_FILE"
fi

if [ -f "$WATCHDOG_PID_FILE" ]; then
  OLD_WD=$(tr -d ' \r\n' < "$WATCHDOG_PID_FILE" 2>/dev/null || true)
  if [ -n "$OLD_WD" ] && kill -0 "$OLD_WD" 2>/dev/null; then
    echo "[start.sh] watchdog is already running (PID $OLD_WD)"
    exit 0
  fi
  rm -f "$WATCHDOG_PID_FILE"
fi

WATCHDOG_SCRIPT="$CHROOT/opt/turbo-android/scripts/watchdog.sh"
if [ ! -f "$WATCHDOG_SCRIPT" ]; then
  WATCHDOG_SCRIPT="$SCRIPT_DIR/watchdog.sh"
fi

if [ ! -f "$WATCHDOG_SCRIPT" ]; then
  echo "[start.sh] Error: watchdog.sh not found." >&2
  exit 1
fi

CHROOT="$CHROOT" nohup /system/bin/sh "$WATCHDOG_SCRIPT" >/dev/null 2>&1 < /dev/null &

i=0
while [ "$i" -lt 6 ]; do
  if [ -f "$PID_FILE" ]; then
    NEW_PID=$(tr -d ' \r\n' < "$PID_FILE" 2>/dev/null || true)
    if [ -n "$NEW_PID" ] && kill -0 "$NEW_PID" 2>/dev/null; then
      WD_PID=$(tr -d ' \r\n' < "$WATCHDOG_PID_FILE" 2>/dev/null || true)
      echo "[start.sh] turbo-android-d started (PID $NEW_PID, watchdog PID ${WD_PID:-unknown}), log: $CHROOT$LOG_REL"
      exit 0
    fi
  fi
  sleep 1
  i=$((i + 1))
done

echo "[start.sh] Failed to start turbo-android-d via watchdog. Last log lines:" >&2
tail -n 30 "$CHROOT$LOG_REL" >&2 2>/dev/null || true
exit 1
