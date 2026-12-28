# Sovereign: shows a disk image to the computer as a read-only USB stick or CD drive.
#
# sh disk.sh probe | start disk|cd <file> | stop | status      (watch is for its own use)
#
# A computer that starts from the stick needs it for an hour or more, so it stays until it
# is taken out or the phone restarts; Sovereign does not have to keep running. What it
# needs to know is in $D, which is in memory only.
#
# It is a function of Android's own gadget, for the reason given in keyboard.sh, and the only
# one while it is in: a PC's firmware skips a phone that is also a debugger or a media player
# (seen with UEFI: no drive at all). What was there is kept in $D/links and comes back after.
# Android rebuilds the gadget now and then; "watch" puts the stick back.
#
# Prints: @@none (no USB gadget to add to), @@nodisk (kernel can't be a USB stick),
#         @@typing (the USB keyboard is on), @@badfile, @@busy, @@ok,
#         and for status: @@off | @@on <file>, @@mode disk|cd, @@state <what the computer did>, @@ejected

G=${SOV_GADGET:-/config/usb_gadget}
C=${SOV_UDC:-/sys/class/udc}
D=${SOV_DIR:-/dev/.sov_stick}

trap '' PIPE HUP INT TERM

say() { echo "@@$*" 2>/dev/null; }

UDC=$(getprop sys.usb.controller 2>/dev/null)
[ -n "$UDC" ] && [ -e "$C/$UDC" ] || UDC=$(ls "$C" 2>/dev/null | head -n 1)
[ -d "$G" ] && [ -n "$UDC" ] || { say none; exit 2; }

OWN=
for g in "$G"/*; do
  [ "$(cat "$g/UDC" 2>/dev/null)" = "$UDC" ] && OWN=$g
done
[ -n "$OWN" ] || OWN=$G/g1
CFG=$(ls -d "$OWN"/configs/* 2>/dev/null | head -n 1)
[ -n "$CFG" ] || { say none; exit 2; }
F=$OWN/functions/mass_storage.sov
L=$CFG/mass_storage.sov
LUN=$F/lun.0

bound() { [ "$(cat "$OWN/UDC" 2>/dev/null)" = "$UDC" ]; }

bind() {
  n=0
  until bound; do
    echo "$UDC" > "$OWN/UDC" 2>/dev/null
    bound && break
    n=$((n + 1))
    [ $n -ge "$1" ] && return 1
    sleep 0.2
  done
}

let_go() { bound && echo "" > "$OWN/UDC" 2>/dev/null; }

# Does Android have something of its own on the port?
others() {
  for l in "$CFG"/*; do [ -L "$l" ] && [ "$l" != "$L" ] && return 0; done
  return 1
}

# Takes Android's own functions off; the last ones it asked for are the ones to give back.
alone() {
  others || return 0
  for l in "$CFG"/*; do
    [ -L "$l" ] && [ "$l" != "$L" ] && echo "$l $(readlink -f "$l")" && rm "$l"
  done > "$D/links.new" 2>/dev/null
  mv -f "$D/links.new" "$D/links"
}

give_back() {
  [ -e "$D/links" ] || return 0
  others || while read -r l t; do [ -e "$t" ] && ln -s "$t" "$l" 2>/dev/null; done < "$D/links"
  rm -f "$D/links"
}

link() {
  let_go
  alone
  ln -s "$F" "$L" 2>/dev/null
  [ -L "$L" ] && bind 50
}

take_out() {
  [ -e "$F" ] || [ -L "$L" ] || return 0
  let_go
  rm "$L" 2>/dev/null
  echo "" > "$LUN/file" 2>/dev/null
  rmdir "$F" 2>/dev/null
  give_back
  others || return 0
  bind 25 || svc usb resetUsbGadget >/dev/null 2>&1
  # Debugging closing its side late lets the port go once more.
  for i in 1 2 3 4 5 6; do sleep 0.5; bind 10; done
}

# The watcher goes by itself once its number is no longer in $D/pid.
forget() { rm -f "$D/pid" "$D/file" "$D/mode" 2>/dev/null; }

case "$1" in
probe)
  [ -e "$F" ] && { say ok; exit 0; }
  mkdir "$F" 2>/dev/null || { say nodisk; exit 3; }
  rmdir "$F" 2>/dev/null
  say ok
  ;;

start)
  MODE=$2
  FILE=$3
  mkdir -p "$D"; chmod 0700 "$D"
  [ -f "$FILE" ] || { say badfile; exit 5; }
  # A keyboard that was just closed needs a few seconds to give the port back.
  n=0
  while [ -e "$OWN/functions/hid.sov" ]; do
    n=$((n + 1))
    [ $n -ge 20 ] && { say typing; exit 6; }
    sleep 0.5
  done
  forget
  take_out
  mkdir "$F" 2>/dev/null || { say nodisk; exit 3; }
  echo 1 > "$LUN/removable"
  echo 1 > "$LUN/ro"
  if [ "$MODE" = cd ]; then echo 1 > "$LUN/cdrom"; else echo 0 > "$LUN/cdrom"; fi
  # The name in a computer's boot menu: 8 letters for the maker, 16 for the thing.
  printf '%-8s%-16s' Phone Sovereign > "$LUN/inquiry_string" 2>/dev/null
  echo "$FILE" > "$LUN/file" 2>/dev/null
  [ "$(cat "$LUN/ro")" = 1 ] && [ -n "$(cat "$LUN/file" 2>/dev/null)" ] || { take_out; say badfile; exit 5; }
  link || { take_out; say busy; exit 4; }
  echo "$MODE" > "$D/mode"
  echo "$FILE" > "$D/file"
  # Out of the app's process group, which Android ends together with the app.
  setsid sh "$D/run.sh" watch </dev/null >/dev/null 2>&1 &
  say ok
  ;;

watch)
  for c in /sys/fs/cgroup /acct; do echo $$ > "$c/cgroup.procs" 2>/dev/null; done
  echo $$ > "$D/pid"
  gone=0
  loose=0
  while sleep 1; do
    [ "$(cat "$D/pid" 2>/dev/null)" = $$ ] && [ -e "$F" ] || exit 0
    if [ -L "$L" ] && ! others; then gone=0; else gone=$((gone + 1)); fi
    if bound; then loose=0; else loose=$((loose + 1)); fi
    # Twice in a row: Android may be in the middle of its own change.
    if [ $gone -ge 2 ]; then link; gone=0; loose=0
    elif [ $loose -ge 4 ]; then bind 5; loose=0
    fi
  done
  ;;

stop)
  forget
  take_out
  [ -e "$F" ] && { say busy; exit 4; }
  say ok
  ;;

status)
  if [ -e "$F" ] && [ -e "$D/file" ]; then
    say "on $(cat "$D/file")"
    say "mode $(cat "$D/mode")"
    say "state $(cat "$C/$UDC/state" 2>/dev/null)"
    [ -n "$(cat "$LUN/file" 2>/dev/null)" ] || say ejected
  else
    say off
  fi
  ;;
esac
exit 0
