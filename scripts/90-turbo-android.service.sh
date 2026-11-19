#!/system/bin/sh
# KernelSU service.d: start the turbo-android daemon after boot (owner approved 19/11/2026).
# Waits for the Debian chroot that 99-xiaoxin-linux.sh mounts, then runs start.sh. Touches nothing else.
CHROOT=/data/local/linux-debian
BASE=/data/adb/turbo-android
LOG=$BASE/boot.log
mkdir -p "$BASE"
(
  until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 5; done
  i=0
  while [ $i -lt 60 ]; do
    if [ -e "$CHROOT/proc/1" ] && [ -x "$CHROOT/usr/bin/node" ] && [ -d "$CHROOT/opt/turbo-android" ]; then
      echo "$(date) chroot ready, starting daemon" >> "$LOG"
      sh "$BASE/start.sh" >> "$LOG" 2>&1
      exit 0
    fi
    i=$((i + 1))
    sleep 5
  done
  echo "$(date) chroot not ready after 5 minutes, daemon not started" >> "$LOG"
) &
