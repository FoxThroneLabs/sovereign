#!/system/bin/sh
# Settings keeper - a ready-made boot script of the Sovereign app.
# Puts a setting back when it has gone back to the phone's own value (a ROM update can do
# that). A different value was picked on purpose, so that one is kept and remembered.
# "save" as the argument only remembers today's values.
D=${SOV_DIR:-/data/adb/sovereign/scripts}
C=$D/sov-settings.conf
KEYS="global:window_animation_scale global:transition_animation_scale global:animator_duration_scale system:peak_refresh_rate system:min_refresh_rate"
MODE=$1
OLD=$(cat "$C" 2>/dev/null)
NEW=""
bad=0

saved() { echo "$OLD" | sed -n "s/^$1 //p" | head -1; }
keep() { NEW="$NEW$1 $2
"; }
# Is this the phone's own value? $1 key, $2 value
own() {
  case "$2" in ''|null) return 0 ;; esac
  case "$1:$2" in
    *_scale:1|*_scale:1.0) return 0 ;;
    *peak_refresh_rate:Infinity|*refresh_rate:0|*refresh_rate:0.0) return 0 ;;
  esac
  return 1
}
number() { case "$1" in Infinity) return 0 ;; ''|*[!0-9.]*) return 1 ;; esac; return 0; }

for k in $KEYS; do
  now=$(settings get "${k%%:*}" "${k#*:}" 2>/dev/null)
  old=$(saved "$k")
  name=${k#*:}
  if ! own "$k" "$now"; then
    number "$now" && { keep "$k" "$now"; echo "$name: $now"; }
  elif [ "$MODE" != save ] && number "$old"; then
    settings put "${k%%:*}" "$name" "$old"
    back=$(settings get "${k%%:*}" "$name" 2>/dev/null)
    if [ "$back" = "$old" ]; then echo "$name: had been reset, put back to $old"
    else echo "$name: could not be put back to $old"; bad=1; fi
    keep "$k" "$old"
  fi
done

# Display size. It only fits the resolution it was picked for, so that has to match.
now=$(wm density 2>/dev/null | sed -n 's/^Override density: *//p')
size=$(wm size 2>/dev/null | sed -n 's/^Override size: *//p')
[ -n "$size" ] || size=own
old=$(saved density); oldsize=$(saved size)
case "$now" in
  ''|*[!0-9]*)
    case "$old" in
      ''|*[!0-9]*) ;;
      *)
        if [ "$MODE" != save ]; then
          if [ "$size" != "$oldsize" ]; then echo "display size: left alone, the screen resolution is different now"
          elif wm density "$old" >/dev/null 2>&1; then echo "display size: had been reset, put back to $old"
          else echo "display size: could not be put back to $old"; bad=1; fi
          keep density "$old"; keep size "$oldsize"
        fi ;;
    esac ;;
  *) keep density "$now"; keep size "$size"; echo "display size: $now" ;;
esac

# Private DNS: automatic is the phone's own.
mode=$(settings get global private_dns_mode 2>/dev/null)
host=$(settings get global private_dns_specifier 2>/dev/null)
old=$(saved dns)
case "$mode" in
  hostname) keep dns "$host"; echo "private DNS: $host" ;;
  off) keep dns off; echo "private DNS: off" ;;
  *)
    if [ "$MODE" != save ]; then
      case "$old" in
        '') ;;
        *[!A-Za-z0-9.-]*) ;;
        off) settings put global private_dns_mode off; echo "private DNS: had been reset, turned off again"; keep dns off ;;
        *)
          settings put global private_dns_specifier "$old"
          settings put global private_dns_mode hostname
          echo "private DNS: had been reset, put back to $old"; keep dns "$old" ;;
      esac
    fi ;;
esac

printf '%s' "$NEW" > "$C.new" && mv "$C.new" "$C" || bad=1
[ -n "$NEW" ] || echo "Nothing to keep: these settings all have the phone's own values."
exit $bad
