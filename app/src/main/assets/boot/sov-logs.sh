#!/system/bin/sh
# Boot log saver - a ready-made boot script of the Sovereign app.
# Saves the system and kernel log of each start as a text file and keeps the last 5.
# "early" as the argument starts listening while the phone is still starting. When a start
# never finishes, its log is still there at the next one and is saved then.
D=${SOV_DIR:-/data/adb/sovereign/scripts}
OUT=${SOV_OUT:-/data/media/0/Sovereign}
T=$D/.bootlog
KEEP=5

# The parts of the log so far, oldest first.
parts() { for n in .3 .2 .1 ''; do [ -f "$T/now.txt$n" ] && cat "$T/now.txt$n"; done; }

stop() {
  p=$(cat "$T/pid" 2>/dev/null); rm -f "$T/pid"
  case "$p" in ''|*[!0-9]*) return ;; esac
  grep -q logcat "/proc/$p/cmdline" 2>/dev/null && kill "$p"
}

if [ "$1" = early ]; then
  mkdir -p "$T"; rm -f "$T/pid"
  if [ -s "$T/now.txt" ]; then
    parts > "$T/cut.txt"
    touch -r "$T/now.txt" "$T/cut.txt"
  fi
  rm -f "$T"/now.txt*
  logcat -b main,system,crash -v threadtime -f "$T/now.txt" -r 2048 -n 3 >/dev/null 2>&1 </dev/null &
  p=$!; echo $p > "$T/pid"
  # After two bad starts everything is paused. That is when the logs matter most, so save them still.
  n=$(cat "$D/fails" 2>/dev/null)
  case "$n" in ''|*[!0-9]*) n=0 ;; esac
  if [ "$n" -ge 2 ]; then
    i=0
    until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; i=$((i + 2)); [ $i -ge 900 ] && exit 0; done
    date +%s > "$D/sov-logs.time"; rm -f "$D/sov-logs.rc"
    sh "$0" > "$D/sov-logs.log" 2>&1; echo $? > "$D/sov-logs.rc"
    exit 0
  fi
  sleep 1000; [ "$(cat "$T/pid" 2>/dev/null)" = "$p" ] && stop
  exit 0
fi

mkdir -p "$T"
if [ -f "$T/pid" ]; then
  sleep 60; stop; sleep 1
  parts > "$T/ready.txt"
else
  logcat -d -b main,system,crash -v threadtime > "$T/ready.txt" 2>/dev/null
fi
dmesg > "$T/kernel.txt" 2>/dev/null
# From here on this start counts as finished.
rm -f "$T"/now.txt*

# The phone's storage can only be written after it has been unlocked once.
i=0
until [ -d "${OUT%/*}/Android" ]; do
  sleep 5; i=$((i + 5)); [ $i -ge 21600 ] && { echo "Not saved: the phone was not unlocked."; exit 1; }
done
new=0; [ -d "$OUT" ] || new=1
mkdir -p "$OUT/boot-logs" || { echo "Could not make the folder."; exit 1; }

save() { # $1 name, $2 title, $3 log, $4 kernel log
  f=$OUT/boot-logs/$1
  {
    echo "Sovereign boot log: $2"
    echo "Phone: $(getprop ro.product.model), Android $(getprop ro.build.version.release), $(getprop ro.build.display.id)"
    echo "Kernel: $(uname -r)"
    echo "Why it started: $(getprop ro.boot.bootreason)"
    echo "PRIVATE: a log can show app names, account names, networks and places. Look through it before you share it."
    if [ -s "$4" ]; then echo; echo "===== Kernel ====="; cat "$4"; fi
    echo; echo "===== System ====="; cat "$3"
  } > "$f" && [ -s "$3" ] || { echo "Could not save $1."; return 1; }
  chown 1023:1023 "$f"; chmod 0664 "$f"
  echo "Saved /sdcard/Sovereign/boot-logs/$1 ($(($(wc -c < "$f") / 1024)) KB)"
}

bad=0
if [ -s "$T/cut.txt" ]; then
  save "boot-$(date -r "$T/cut.txt" +%Y-%m-%d_%H-%M-%S)-cut-off.txt" "a start that never finished" "$T/cut.txt" "" || bad=1
fi
save "boot-$(date +%Y-%m-%d_%H-%M-%S).txt" "$(date)" "$T/ready.txt" "$T/kernel.txt" || bad=1
[ $new = 1 ] && chown 1023:1023 "$OUT" && chmod 0775 "$OUT"
chown 1023:1023 "$OUT/boot-logs"; chmod 0775 "$OUT/boot-logs"
rm -f "$T/cut.txt" "$T/ready.txt" "$T/kernel.txt"
ls -t "$OUT"/boot-logs/boot-20*.txt 2>/dev/null | tail -n +$((KEEP + 1)) | while read -r f; do rm -f "$f"; done
exit $bad
