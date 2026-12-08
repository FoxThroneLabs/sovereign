#!/usr/bin/env bash
# CF root smoke-test — re-prove the Sovereign root chain in the running
# Cuttlefish VM. READ-ONLY except for one throwaway root-write probe it cleans
# up. Targets the CF instance (HOME=~/cuttlefish-test adb), never the phone.
# Exit 0 = all checks pass.
set -u
export HOME=/home/nathanaelmyers/cuttlefish-test
export PATH=/home/nathanaelmyers/bin:$PATH
pass=0; fail=0
ok(){   printf '  [PASS] %s\n' "$1"; pass=$((pass+1)); }
no(){   printf '  [FAIL] %s\n' "$1"; fail=$((fail+1)); }
A(){ adb "$@"; }

echo "== CF root smoke-test =="
# Pick the CF device (127.0.0.1:*), not any phone that might be attached.
DEV=$(A devices 2>/dev/null | awk 'NR>1 && $2=="device" && $1 ~ /^127\.0\.0\.1:/{print $1; exit}')
[ -n "$DEV" ] || { echo "  [FAIL] no Cuttlefish adb device (127.0.0.1:*) — is cvd running?"; exit 1; }
echo "  device: $DEV"
S(){ A -s "$DEV" "$@"; }

[ "$(S shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] \
  && ok "boot_completed=1" || no "boot not completed"
[ "$(S shell getprop init.svc.sovereignd 2>/dev/null | tr -d '\r')" = "running" ] \
  && ok "init.svc.sovereignd=running" || no "daemon service not running"
[ "$(S shell id -u 2>/dev/null | tr -d '\r')" = "2000" ] \
  && ok "adb shell is uid 2000 (shell)" || no "adb shell not uid 2000 (rooted adb? run 'adb unroot')"

# Staged artifacts on the system_file share mount.
S shell 'ls /dev/sovereign/su /dev/sovereign/token' >/dev/null 2>&1 \
  && ok "/dev/sovereign/{su,token} staged" || no "share mount missing su/token"

# Abstract socket bound.
S shell 'cat /proc/net/unix' 2>/dev/null | grep -q '@sovereignd' \
  && ok "@sovereignd socket bound" || no "@sovereignd not in /proc/net/unix"

# THE proof: shell -> su -> daemon -> root. </dev/null so the shim's stdin
# preload hits EOF immediately instead of hanging.
IDOUT=$(S shell '/dev/sovereign/su -c id' </dev/null 2>&1)
echo "$IDOUT" | grep -q 'uid=0(root)' \
  && ok "su -c id -> $IDOUT" || no "su did not return root: $IDOUT"

# A real root write (and clean it up).
WPROBE=/data/local/tmp/.sov_smoke_$$
WOUT=$(S shell "/dev/sovereign/su -c 'echo ok > $WPROBE && cat $WPROBE'" </dev/null 2>&1)
S shell "/dev/sovereign/su -c 'rm -f $WPROBE'" </dev/null >/dev/null 2>&1
[ "$(echo "$WOUT" | tr -d '\r')" = "ok" ] \
  && ok "root write+read round-trip" || no "root write failed: $WOUT"

echo "== $pass passed, $fail failed =="
[ "$fail" -eq 0 ]
