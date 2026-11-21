#!/system/bin/sh
# Manual script to stop CloudCLI (port 3001) after accepting turbo-android as its replacement.
# Never executed automatically by install.sh or service.d. Touches nothing else (no Lune Bridge, CrossControl, PC mode, or service.d).
set -eu

CHROOT="${CHROOT:-/data/local/linux-debian}"
CONFIRM=0

for arg in "$@"; do
  case "$arg" in
    --confirm) CONFIRM=1 ;;
    -h|--help)
      echo "Usage: sh disable-cloudcli.sh [--confirm]"
      echo "Without --confirm, prints matching CloudCLI processes in $CHROOT without stopping them."
      exit 0
      ;;
    *)
      echo "[disable-cloudcli.sh] Unknown argument: $arg" >&2
      exit 2
      ;;
  esac
done

if [ ! -d "$CHROOT" ]; then
  echo "[disable-cloudcli.sh] Error: chroot not found at $CHROOT" >&2
  exit 1
fi

PIDS=$(chroot "$CHROOT" /bin/sh -c 'pgrep -f "cloudcli.*(start|3001)|@cloudcli-ai/cloudcli" || true' 2>/dev/null | tr '\n' ' ' | sed 's/[[:space:]]*$//')

if [ -z "$PIDS" ]; then
  echo "[disable-cloudcli.sh] CloudCLI is not running."
  exit 0
fi

if [ "$CONFIRM" -ne 1 ]; then
  echo "[disable-cloudcli.sh] Dry-run only. Found CloudCLI PID(s): $PIDS"
  echo "[disable-cloudcli.sh] Re-run with --confirm to stop CloudCLI."
  exit 0
fi

echo "[disable-cloudcli.sh] Stopping CloudCLI PID(s): $PIDS"
for pid in $PIDS; do
  chroot "$CHROOT" /bin/kill -TERM "$pid" 2>/dev/null || true
done
sleep 2
for pid in $PIDS; do
  if chroot "$CHROOT" /bin/kill -0 "$pid" 2>/dev/null; then
    chroot "$CHROOT" /bin/kill -KILL "$pid" 2>/dev/null || true
  fi
done
echo "[disable-cloudcli.sh] CloudCLI stopped. Verify port 3001 is closed."
