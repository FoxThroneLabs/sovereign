#!/system/bin/sh
# App freezer - a ready-made boot script of the Sovereign app.
# Switches the apps you chose off again when an update or "Open" switched them on.
# "undo" as the argument switches back on what this did just before the phone kept failing to start.
D=${SOV_DIR:-/data/adb/sovereign/scripts}
C=$D/sov-apps.conf
DID=$D/sov-apps.did

if [ "$1" = undo ]; then
  i=0
  until pm path android >/dev/null 2>&1; do sleep 2; i=$((i + 2)); [ $i -ge 600 ] && exit 1; done
  while read -r p; do
    case "$p" in ''|*[!A-Za-z0-9_.]*) continue ;; esac
    # Android's tools can't use this list as their input, so they get an empty one.
    pm enable --user 0 "$p" </dev/null 2>&1 | grep -q "new state" || echo "$p" >> "$DID.left"
  done < "$DID"
  # One that didn't work stays on the list for the next start.
  if [ -f "$DID.left" ]; then mv "$DID.left" "$DID"; else rm -f "$DID"; fi
  exit 0
fi

[ -s "$C" ] || { echo "No apps chosen."; exit 0; }
ALL=$(pm list packages --user 0 2>/dev/null) || { echo "Android's app list did not answer."; exit 1; }
OFF=$(pm list packages -d --user 0 2>/dev/null)
bad=0
while read -r p; do
  case "$p" in
    ''|*[!A-Za-z0-9_.]*) continue ;;
    android|com.android.systemui|com.android.settings|com.android.phone|com.sovereign.app) echo "$p: never switched off"; continue ;;
  esac
  if ! echo "$ALL" | grep -qxF "package:$p"; then echo "$p: not installed any more"
  elif echo "$OFF" | grep -qxF "package:$p"; then echo "$p: still off"
  else
    echo "$p" >> "$DID"; sync
    if pm disable-user --user 0 "$p" 2>&1 < /dev/null | grep -q "new state"; then echo "$p: was on, switched off again"
    else echo "$p: could not be switched off"; bad=1; fi
  fi
done < "$C"
# The phone runs fine with them off, so there is nothing to undo any more.
( sleep 200; rm -f "$DID" ) >/dev/null 2>&1 </dev/null &
exit $bad
