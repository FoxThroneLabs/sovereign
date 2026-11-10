#!/system/bin/sh
# Sovereign Core — post-fs-data stage.
# This stage BLOCKS boot: keep it fast and failure-proof (design rule: <10s).
# Job: count boot attempts so Rescue Guard can spot a boot that never
# completes (service.sh resets the counter when boot finishes cleanly).

MODDIR=${0%/*}
SOVDIR=/data/adb/sovereign
mkdir -p "$SOVDIR"
LOG=$SOVDIR/core.log

ATTEMPTS_FILE=$SOVDIR/boot_attempts
n=0
if [ -f "$ATTEMPTS_FILE" ]; then
  n=$(cat "$ATTEMPTS_FILE" 2>/dev/null)
  case "$n" in ''|*[!0-9]*) n=0 ;; esac
fi
n=$((n + 1))
echo "$n" > "$ATTEMPTS_FILE"
echo "$(date '+%Y-%m-%d %H:%M:%S') post-fs-data: boot attempt $n" >> "$LOG"

if [ "$n" -ge 3 ]; then
  # Repeated boots that never reached late_start: flag degraded mode.
  # The daemon (and later Rescue Guard) treats this flag as "start reduced".
  touch "$SOVDIR/degraded"
  echo "$(date '+%Y-%m-%d %H:%M:%S') post-fs-data: degraded mode flagged (attempt $n)" >> "$LOG"
fi
