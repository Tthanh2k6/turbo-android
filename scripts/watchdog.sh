#!/system/bin/sh
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
STATE_REL="/var/lib/turbo-android"
PID_REL="$STATE_REL/daemon.pid"
WATCHDOG_PID_REL="$STATE_REL/watchdog.pid"
STOP_FLAG_REL="$STATE_REL/stop.flag"
LOG_REL="/var/log/turbo-android-d.log"

PID_FILE="$CHROOT$PID_REL"
WATCHDOG_PID_FILE="$CHROOT$WATCHDOG_PID_REL"
STOP_FLAG="$CHROOT$STOP_FLAG_REL"
LOG_FILE="$CHROOT$LOG_REL"
MAX_LOG_BYTES="${TURBO_MAX_LOG_BYTES:-5242880}"
PREV_IME_FILE="/data/local/tmp/turbo_prev_ime"

log_msg() {
  printf '%s [watchdog.sh] %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$1" >> "$LOG_FILE" 2>/dev/null || true
}

recover_ime() {
  if [ -f "$PREV_IME_FILE" ]; then
    PREV_IME=$(cat "$PREV_IME_FILE" 2>/dev/null || true)
    if [ -n "$PREV_IME" ] && [ "$PREV_IME" != "null" ]; then
      ime set "$PREV_IME" 2>/dev/null || true
    fi
    rm -f "$PREV_IME_FILE"
  fi
}

rotate_log() {
  if [ -f "$LOG_FILE" ]; then
    SIZE=$(wc -c < "$LOG_FILE" 2>/dev/null | tr -d ' \r\n' || echo 0)
    case "$SIZE" in
      ''|*[!0-9]*) SIZE=0 ;;
    esac
    if [ "$SIZE" -gt "$MAX_LOG_BYTES" ]; then
      mv -f "$LOG_FILE" "${LOG_FILE}.1" 2>/dev/null || true
    fi
  fi
}

cleanup_watchdog() {
  if [ -f "$WATCHDOG_PID_FILE" ]; then
    CUR=$(tr -d ' \r\n' < "$WATCHDOG_PID_FILE" 2>/dev/null || true)
    if [ "$CUR" = "$$" ]; then
      rm -f "$WATCHDOG_PID_FILE"
    fi
  fi
}

mkdir -p "$CHROOT$STATE_REL" "$CHROOT/var/log"

if [ -f "$WATCHDOG_PID_FILE" ]; then
  EXISTING_WD=$(tr -d ' \r\n' < "$WATCHDOG_PID_FILE" 2>/dev/null || true)
  if [ -n "$EXISTING_WD" ] && [ "$EXISTING_WD" != "$$" ] && kill -0 "$EXISTING_WD" 2>/dev/null; then
    exit 0
  fi
  rm -f "$WATCHDOG_PID_FILE"
fi

printf '%s\n' "$$" > "$WATCHDOG_PID_FILE"
trap cleanup_watchdog EXIT INT TERM

# Lower OOM priority so Android LMK prefers killing background apps over the watchdog.
printf '%s\n' "-500" > "/proc/$$/oom_score_adj" 2>/dev/null || true

BACKOFF=2
CRASH_COUNT=0
CRASH_WINDOW_START=$(date +%s)

while true; do
  if [ -f "$STOP_FLAG" ]; then
    rm -f "$STOP_FLAG" "$PID_FILE"
    log_msg "Stop flag detected before launch; exiting cleanly."
    exit 0
  fi

  recover_ime
  rotate_log

  if [ ! -e "$CHROOT/proc/1" ]; then
    mount -t proc proc "$CHROOT/proc" 2>/dev/null || true
  fi

  START_TS=$(date +%s)
  log_msg "Starting turbo-android-d"

  chroot "$CHROOT" /bin/sh -c "
    PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
    export PATH
    exec env -i PATH=\"\$PATH\" HOME=/root TMPDIR=/tmp LANG=C.UTF-8 node /opt/turbo-android/daemon/turbo-android-d.mjs
  " >> "$LOG_FILE" 2>&1 < /dev/null &
  CHILD_PID=$!
  printf '%s\n' "$CHILD_PID" > "$PID_FILE"
  printf '%s\n' "-300" > "/proc/$CHILD_PID/oom_score_adj" 2>/dev/null || true

  set +e
  wait "$CHILD_PID"
  EXIT_CODE=$?
  set -e

  rm -f "$PID_FILE"

  if [ -f "$STOP_FLAG" ]; then
    rm -f "$STOP_FLAG"
    log_msg "Daemon exited (code $EXIT_CODE) with stop flag set; watchdog exiting cleanly."
    exit 0
  fi

  NOW_TS=$(date +%s)
  UPTIME=$((NOW_TS - START_TS))
  if [ "$UPTIME" -ge 60 ]; then
    BACKOFF=2
    CRASH_COUNT=0
    CRASH_WINDOW_START=$NOW_TS
  else
    if [ $((NOW_TS - CRASH_WINDOW_START)) -gt 180 ]; then
      CRASH_COUNT=1
      CRASH_WINDOW_START=$NOW_TS
    else
      CRASH_COUNT=$((CRASH_COUNT + 1))
    fi
  fi

  if [ "$CRASH_COUNT" -gt 10 ]; then
    log_msg "Daemon crashed $CRASH_COUNT times within 3 minutes (last exit $EXIT_CODE); stopping watchdog to protect battery."
    exit 1
  fi

  log_msg "Daemon exited unexpectedly (code $EXIT_CODE, uptime ${UPTIME}s); restarting in ${BACKOFF}s."

  WAITED=0
  while [ "$WAITED" -lt "$BACKOFF" ]; do
    if [ -f "$STOP_FLAG" ]; then
      rm -f "$STOP_FLAG"
      log_msg "Stop flag detected during backoff; exiting cleanly."
      exit 0
    fi
    sleep 1
    WAITED=$((WAITED + 1))
  done

  case "$BACKOFF" in
    2) BACKOFF=5 ;;
    5) BACKOFF=15 ;;
    15) BACKOFF=60 ;;
    *) BACKOFF=60 ;;
  esac
done
