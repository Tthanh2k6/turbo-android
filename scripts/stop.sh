#!/system/bin/sh
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
PID_REL="/var/lib/turbo-android/daemon.pid"
PID_FILE="$CHROOT$PID_REL"

if [ ! -f "$PID_FILE" ]; then
  echo "[stop.sh] No PID file at $PID_FILE (daemon not running)"
  exit 0
fi

PID=$(tr -d ' \r\n' < "$PID_FILE" 2>/dev/null || true)
if [ -z "$PID" ]; then
  rm -f "$PID_FILE"
  echo "[stop.sh] Empty PID file removed"
  exit 0
fi

if chroot "$CHROOT" /bin/kill -0 "$PID" 2>/dev/null; then
  echo "[stop.sh] Stopping turbo-android-d (PID $PID)..."
  chroot "$CHROOT" /bin/kill -TERM "$PID" 2>/dev/null || true
  i=0
  while [ "$i" -lt 6 ]; do
    if ! chroot "$CHROOT" /bin/kill -0 "$PID" 2>/dev/null; then
      break
    fi
    sleep 1
    i=$((i + 1))
  done
  if chroot "$CHROOT" /bin/kill -0 "$PID" 2>/dev/null; then
    echo "[stop.sh] Sending SIGKILL to PID $PID..."
    chroot "$CHROOT" /bin/kill -KILL "$PID" 2>/dev/null || true
  fi
fi

rm -f "$PID_FILE"
echo "[stop.sh] turbo-android-d stopped"
