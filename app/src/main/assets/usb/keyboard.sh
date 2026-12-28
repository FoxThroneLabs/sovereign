# Sovereign: adds a USB keyboard to the phone's own USB functions for as long as this runs.
#
# Key reports come in on standard input and go straight to the USB keyboard; nothing
# is written to disk. When the input ends (the app closed it, or the app is gone) the
# keyboard is taken out again.
#
# It has to be a function of Android's own gadget. A second gadget would be tidier, but
# Android's kernels give every gadget an "androidN" device and delete the wrong one when
# the second gadget goes, which breaks USB until a restart.
#
# Prints: @@none (no USB gadget to add to), @@nohid (kernel can't be a keyboard),
#         @@stick (the phone is a USB stick now), @@busy, @@ready, @@state <what the computer did>, @@back

G=${SOV_GADGET:-/config/usb_gadget}
C=${SOV_UDC:-/sys/class/udc}
H=${SOV_HIDG:-/sys/class/hidg}
V=${SOV_DEV:-/dev}

# The app may be gone while this still has to clean up.
trap '' PIPE HUP INT TERM

say() { echo "@@$*" 2>/dev/null; }

UDC=$(getprop sys.usb.controller 2>/dev/null)
[ -n "$UDC" ] && [ -e "$C/$UDC" ] || UDC=$(ls "$C" 2>/dev/null | head -n 1)
[ -d "$G" ] && [ -n "$UDC" ] || { say none; exit 2; }

# Android's gadget: the one that has the USB port, else the usual g1.
OWN=
HAD=
for g in "$G"/*; do
  [ "$(cat "$g/UDC" 2>/dev/null)" = "$UDC" ] && { OWN=$g; HAD=1; }
done
[ -n "$OWN" ] || OWN=$G/g1
CFG=$(ls -d "$OWN"/configs/* 2>/dev/null | head -n 1)
[ -n "$CFG" ] || { say none; exit 2; }
F=$OWN/functions/hid.sov
L=$CFG/hid.sov

bound() { [ "$(cat "$OWN/UDC" 2>/dev/null)" = "$UDC" ]; }

# USB debugging starts over when the port is let go, and the port can't be taken before it is ready.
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

take_out() {
  [ -e "$F" ] || [ -L "$L" ] || return 0
  bound && echo "" > "$OWN/UDC" 2>/dev/null
  rm "$L" 2>/dev/null
  rmdir "$F" 2>/dev/null
  [ -n "$HAD" ] || return 0
  bind 25 || svc usb resetUsbGadget >/dev/null 2>&1
  # Debugging closing its side late lets the port go once more.
  for i in 1 2 3 4 5 6; do sleep 0.5; bind 10; done
}

# Taking the port now would pull a USB stick out of a computer that runs from it.
[ -L "$CFG/mass_storage.sov" ] && { say stick; exit 5; }

# Left over from a time this was killed.
take_out

mkdir "$F" 2>/dev/null || { say nohid; exit 3; }
echo 1 > "$F/protocol"
echo 1 > "$F/subclass"
echo 8 > "$F/report_length"
# The standard 8-byte boot keyboard, with every key number up to 0xff allowed.
printf '\005\001\011\006\241\001\005\007\031\340\051\347\025\000\045\001\165\001\225\010\201\002\225\001\165\010\201\003\225\005\165\001\005\010\031\001\051\005\221\002\225\001\165\003\221\003\225\006\165\010\025\000\046\377\000\005\007\031\000\052\377\000\201\000\300' > "$F/report_desc"

bound && echo "" > "$OWN/UDC" 2>/dev/null
ln -s "$F" "$L" 2>/dev/null
[ -L "$L" ] && bind 50 || { take_out; say busy; exit 4; }

# Our own /dev/hidgN: the phone can have another keyboard function.
N=
n=0
while [ -z "$N" ] && [ $n -lt 20 ]; do
  for d in "$H"/*; do
    [ -e "$d/dev" ] && [ "$(cat "$d/dev")" = "$(cat "$F/dev" 2>/dev/null)" ] && [ -e "$V/${d##*/}" ] && N=$V/${d##*/}
  done
  [ -n "$N" ] || sleep 0.1
  n=$((n + 1))
done
[ -n "$N" ] || { take_out; say busy; exit 4; }

say ready
(
  last=
  calm=0
  while :; do
    # Take the port again if debugging let it go while starting over.
    bound || echo "$UDC" > "$OWN/UDC" 2>/dev/null
    now=$(cat "$C/$UDC/state" 2>/dev/null)
    # "configured" counts once it lasts: the computer looks more than once at the start.
    if [ "$now" = configured ]; then calm=$((calm + 1)); [ $calm -ge 4 ] || now=settling; else calm=0; fi
    [ "$now" = "$last" ] || say "state $now"
    last=$now
    sleep 0.3
  done
) &
W=$!

# A write fails when the computer goes away; the rest of the input is not typed later.
cat > "$N" 2>/dev/null

kill -9 $W 2>/dev/null
take_out
say back
exit 0
