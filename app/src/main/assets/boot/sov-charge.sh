#!/system/bin/sh
# Charge limiter - a ready-made boot script of the Sovereign app.
# Tells the charger to stop at the level in sov-charge.conf and to start again 5% lower.
# A number as the argument uses that level now; 100 takes the limit off.
D=${SOV_DIR:-/data/adb/sovereign/scripts}
G=${SOV_CHARGER:-/sys/devices/platform/google,charger}
P=${SOV_SUPPLY:-/sys/class/power_supply}
n=$1
[ -n "$n" ] || n=$(cat "$D/sov-charge.conf" 2>/dev/null)
case "$n" in ''|*[!0-9]*) echo "No level chosen."; exit 1 ;; esac
[ "$n" -ge 50 ] && [ "$n" -le 100 ] || { echo "$n% is not a level this uses."; exit 1; }

STOP=""; START=""
if [ -f "$G/charge_stop_level" ]; then
  STOP=$G/charge_stop_level; START=$G/charge_start_level
else
  for f in "$P"/*/charge_control_end_threshold; do
    [ -f "$f" ] && { STOP=$f; START=${f%end_threshold}start_threshold; break; }
  done
fi
[ -n "$STOP" ] || { echo "This phone has no control for it."; exit 2; }
[ -f "$START" ] || START=""

# The start level always has to stay below the stop level, so it goes down first.
[ -n "$START" ] && echo 0 > "$START" 2>/dev/null
echo "$n" > "$STOP" 2>/dev/null
[ -n "$START" ] && [ "$n" -lt 100 ] && echo $((n - 5)) > "$START" 2>/dev/null
now=$(cat "$STOP" 2>/dev/null)
[ "$now" = "$n" ] || { echo "The phone did not take $n%. It says $now%."; exit 1; }
if [ "$n" = 100 ]; then echo "No limit: charges to 100%."
else echo "Stops charging at $n%.$([ -n "$START" ] && echo " Starts again at $(cat "$START")%.")"; fi
exit 0
