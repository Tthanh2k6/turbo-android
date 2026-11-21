#!/system/bin/sh
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
STATE_REL="/var/lib/turbo-android"
PID_FILE="$CHROOT$STATE_REL/daemon.pid"
WATCHDOG_PID_FILE="$CHROOT$STATE_REL/watchdog.pid"
STOP_FLAG="$CHROOT$STATE_REL/stop.flag"

mkdir -p "$CHROOT$STATE_REL"
printf 'stop\n' > "$STOP_FLAG"

stop_pid_file() {
  LABEL="$1"
  FILE="$2"
  WAIT_SECS="$3"
  if [ ! -f "$FILE" ]; then
    return 0
  fi
  PID=$(tr -d ' \r\n' < "$FILE" 2>/dev/null || true)
  if [ -z "$PID" ]; then
    rm -f "$FILE"
    return 0
  fi
  if kill -0 "$PID" 2>/dev/null; then
    echo "[stop.sh] Stopping $LABEL (PID $PID)..."
    kill -TERM "$PID" 2>/dev/null || true
    i=0
    while [ "$i" -lt "$WAIT_SECS" ]; do
      if ! kill -0 "$PID" 2>/dev/null; then
        break
      fi
      sleep 1
      i=$((i + 1))
    done
    if kill -0 "$PID" 2>/dev/null; then
      echo "[stop.sh] Sending SIGKILL to $LABEL (PID $PID)..."
      kill -KILL "$PID" 2>/dev/null || true
    fi
  fi
  rm -f "$FILE"
}

stop_pid_file "turbo-android-d" "$PID_FILE" 6
stop_pid_file "watchdog" "$WATCHDOG_PID_FILE" 3

rm -f "$STOP_FLAG"
echo "[stop.sh] turbo-android-d and watchdog stopped"
