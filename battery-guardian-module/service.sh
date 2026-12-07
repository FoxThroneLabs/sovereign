#!/system/bin/sh
# Sovereign Battery Guardian v0.3 -- applies saved settings at every boot.
# Root boot scripts CANNOT see /sdcard (app-namespace path) -- use /data/media/0.
# Android 17 removed 'dumpsys deviceidle set-inactive-timeout' -- doze timings now
# live in the device_config store under the device_idle namespace.
# Config: /data/media/0/Sovereign/battery_guardian.conf (written by the Sovereign app)

BASE=/data/media/0/Sovereign
CONF=$BASE/battery_guardian.conf
LOG=$BASE/module-log.txt

mkdir -p "$BASE"

# Defaults (used until the app writes real values)
DOZE_MS=900000
BG_LIMIT=2

if [ -f "$CONF" ]; then
  . "$CONF"
fi

# Apply doze aggressiveness (Android 17 way)
device_config put device_idle inactive_to $DOZE_MS
device_config put device_idle light_after_inactive_to $DOZE_MS

# Apply background process limit
settings put global background_process_limit $BG_LIMIT

echo "[$(date)] Sovereign Battery Guardian v0.3 applied: doze=${DOZE_MS}ms bg=${BG_LIMIT}" >> "$LOG"
