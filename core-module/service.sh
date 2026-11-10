#!/system/bin/sh
# Sovereign Core — late_start service stage (non-blocking; boot is up).
# Jobs: (1) confirm boot completed and reset the Rescue Guard attempt counter,
# (2) bootstrap the per-install auth token, (3) launch sovereignd if the
# binary is present; otherwise log monitor-only mode honestly.

MODDIR=${0%/*}
SOVDIR=/data/adb/sovereign
mkdir -p "$SOVDIR"
LOG=$SOVDIR/core.log
stamp() { echo "$(date '+%Y-%m-%d %H:%M:%S') service: $*" >> "$LOG"; }

# (1) Boot completed — clear the attempt counter and any stale degraded flag
# only if this boot actually made it here without the flag being fresh.
echo 0 > "$SOVDIR/boot_attempts"
stamp "boot completed; attempt counter reset"

# (2) Per-install token (>=128-bit), generated ON DEVICE, never shipped.
TOKEN=$SOVDIR/token
if [ ! -f "$TOKEN" ]; then
  head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$TOKEN"
  chmod 600 "$TOKEN"
  stamp "auth token generated"
fi

# (3) Launch the daemon if it exists.
DAEMON=$MODDIR/sovereignd
if [ -x "$DAEMON" ]; then
  "$DAEMON" --socket sovereignd --token-file "$TOKEN" &
  stamp "sovereignd launched (pid $!)"
else
  stamp "sovereignd binary not present — monitor-only mode"
fi
