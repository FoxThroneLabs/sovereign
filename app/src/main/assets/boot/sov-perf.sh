#!/system/bin/sh
# Performance profile - a ready-made boot script of the Sovereign app.
# Uses the processor and storage modes in sov-perf.conf ("gov <name>", "io <name>").
# A mode that isn't in there gets the phone's own value; "off" as the argument does that for both.
D=${SOV_DIR:-/data/adb/sovereign/scripts}
CPU=${SOV_CPU:-/sys/devices/system/cpu/cpufreq}
BLK=${SOV_BLOCK:-/sys/block}
C=$D/sov-perf.conf
O=$D/sov-perf.stock
gov=""; io=""
if [ "$1" != off ]; then
  gov=$(sed -n 's/^gov //p' "$C" 2>/dev/null | head -1)
  io=$(sed -n 's/^io //p' "$C" 2>/dev/null | head -1)
fi
now_io() { sed 's/.*\[//; s/\].*//' "$1/queue/scheduler" 2>/dev/null; }

# After a start the phone has its own values, so note them down once per start.
boot=$(cat /proc/sys/kernel/random/boot_id)
if [ "$(head -1 "$O" 2>/dev/null)" != "$boot" ]; then
  {
    echo "$boot"
    for p in "$CPU"/policy*; do [ -f "$p/scaling_governor" ] && echo "gov ${p##*/} $(cat "$p/scaling_governor")"; done
    for b in "$BLK"/sd? "$BLK"/mmcblk?; do [ -f "$b/queue/scheduler" ] && echo "io ${b##*/} $(now_io "$b")"; done
  } > "$O"
fi

bad=0
for p in "$CPU"/policy*; do
  [ -f "$p/scaling_governor" ] || continue
  want=$gov; [ -n "$want" ] || want=$(sed -n "s/^gov ${p##*/} //p" "$O")
  [ -n "$want" ] || continue
  case " $(cat "$p/scaling_available_governors") " in
    *" $want "*) ;;
    *) echo "${p##*/}: this phone has no $want"; bad=1; continue ;;
  esac
  [ "$(cat "$p/scaling_governor")" = "$want" ] || echo "$want" > "$p/scaling_governor" 2>/dev/null
  got=$(cat "$p/scaling_governor"); echo "processor ${p##*/}: $got"
  [ "$got" = "$want" ] || bad=1
done
for b in "$BLK"/sd? "$BLK"/mmcblk?; do
  [ -f "$b/queue/scheduler" ] || continue
  want=$io; [ -n "$want" ] || want=$(sed -n "s/^io ${b##*/} //p" "$O")
  [ -n "$want" ] || continue
  [ "$(now_io "$b")" = "$want" ] || echo "$want" > "$b/queue/scheduler" 2>/dev/null
  got=$(now_io "$b"); echo "storage ${b##*/}: $got"
  [ "$got" = "$want" ] || bad=1
done
exit $bad
