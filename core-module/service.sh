#!/system/bin/sh
# Sovereign Core — late_start service stage (non-blocking; boot is up).
# Jobs: (1) bootstrap the per-install auth token, (2) launch sovereignd
# if the binary is present; otherwise log monitor-only mode honestly.
# Boot counting moved into sovereignd's rescue (daemon v0.9.0).

MODDIR=${0%/*}
SOVDIR=/data/adb/sovereign
mkdir -p "$SOVDIR"
LOG=$SOVDIR/core.log
stamp() { echo "$(date '+%Y-%m-%d %H:%M:%S') service: $*" >> "$LOG"; }

# (1) Per-install token (>=128-bit), generated ON DEVICE, never shipped.
TOKEN=$SOVDIR/token
if [ ! -f "$TOKEN" ]; then
  head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n' > "$TOKEN"
  chmod 600 "$TOKEN"
  stamp "auth token generated"
fi

# (2) Launch the daemon if it exists.
DAEMON=$MODDIR/sovereignd
if [ -x "$DAEMON" ]; then
  "$DAEMON" --socket sovereignd --token-file "$TOKEN" &
  stamp "sovereignd launched (pid $!)"
else
  stamp "sovereignd binary not present — monitor-only mode"
fi
