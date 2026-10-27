#!/usr/bin/env python3
"""Generate attempt31-flash.txt from the verified attempt30-flash.txt.

Same asserted, counted-replacement discipline as the a17-a30
generators. Attempt 31 = attempt 30 + Stage A.14 policy ONLY:
A.13's single appdomain shim rule gains { read open } by
merge - the attempt-30 bugreport census (211 denials) proved
the app spawn opens the shim binary for read before execve,
so A.13's execute-only datum was never reached and the
probe's su attempt kept dying with error=13. No new types,
no new avtab entries; the daemon stays v0.5.4, the shim
binary is byte-identical and keeps its sovereignd_shim_exec
label. The script verdict stays the su check (boot health +
the daemon's boot-time shim install); the REAL a31 verdict
is the probe re-run afterwards: its su row must reach the
daemon and be refused by name ('su: err root-or-shell-only'
in the details) instead of error=13. The restore target
STAYS attempt 15. All hashes are computed from the built
artifacts or extracted from the a30 script and cross-checked
- never hand-typed.
"""
import hashlib
import pathlib
import re

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt30-flash.txt"
DST = WS / "test-images/attempt31-flash.txt"
IMG = WS / "test-images/sovereign_attempt31_vendor.img"
PATCH = WS / "test-images/attempt31-vendor.patch"

A31_IMG = hashlib.sha256(IMG.read_bytes()).hexdigest().upper()
A31_PATCH = hashlib.sha256(PATCH.read_bytes()).hexdigest().upper()

src_text = SRC.read_text()

def extract(var):
    m = re.search(rf'\${var} = "([0-9A-F]{{64}})"', src_text)
    assert m, f"{var} assignment not found in {SRC}"
    return m.group(1)

A30_IMG = extract("wantA30")
A30_PATCH = extract("wantPatch")
A15_RESTORE = extract("wantA15")
STOCK = extract("wantStock")
assert A30_IMG == "2CF3968A61194947B0BEC11F845B4504C2A4615C10D95760A51DC0AFE184B088", A30_IMG
assert A30_PATCH == "0902DC915EF4A6A1D85700DD17D3B7A51B58C87D0E1D2027E948B4FE16921BFA", A30_PATCH
assert A15_RESTORE == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_RESTORE
assert STOCK == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK

HEADER = """# Sovereign - Attempt 31 flash script (Stage A.14: the read half of the shim launch)
# Attempt 30 is the current state (daemon v0.5.4, Stage
# A.13 policy): it boots, su answers, Home reads
# SOVEREINED - but the A.13 acceptance test failed: the
# root probe's su attempt still died with error=13. The
# attempt-30 bugreport census (211 denials) found why:
# the only { execute } denial in the report is
# unrelated shell/idmap2 noise, and every denial
# touching the shim is { read } or { read open } - on
# this Android build an app's spawn OPENS the binary
# for read before execve, and A.13 granted execute
# without read. Attempt 31 changes ONLY the policy:
# Stage A.14 merges { read open } into A.13's single
# appdomain shim rule (a merge - same avtab entry, no
# new types, no new entries). The daemon binary, the
# shim binary, and everything else are attempt 30's,
# byte-identical. The script verdict below stays the
# su check (boot health); the REAL attempt-31 verdict
# is the probe re-run afterwards: its su row must
# REACH the daemon and be refused BY NAME.
"""

text = src_text

def rep(old, new, n):
    global text
    c = text.count(old)
    assert c == n, f"expected {n}x {old!r}, found {c}"
    text = text.replace(old, new)

marker = "# THE NO-DOWNLOAD ROUTE"
idx = text.index(marker)
text = text[idx:]

# --- Structural verdict changes first (still in a30 wording) ---
rep('Write-Host "ATTEMPT 30 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.13 policy is in. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - the su row should reach the daemon and be refused BY NAME (Show details: su: err root-or-shell-only) instead of error=13. Sovereign itself should still read SOVEREINED. su returned: $suOut"',
    'Write-Host "ATTEMPT 31 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.14 policy is in. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - the su row should reach the daemon and be refused BY NAME (Show details: su: err root-or-shell-only) instead of error=13. Sovereign itself should still read SOVEREINED. su returned: $suOut"', 1)
rep('Write-Host "ATTEMPT 30 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the A.13 policy. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 31 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the A.14 policy. su output verbatim: $suOut"', 1)
rep('Write-Host "ATTEMPT 30 BOOTED but SU FAILED - the boot-time shim install may have lost its read on the relabeled shim. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 31 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"', 1)
rep('Write-Host "Attempt 30 booted. Running the su verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 31 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a30 -> a31 (counts inherited from the
# --- verified a29 -> a30 transform: the a30 body is exactly
# --- what that transform produced) ---
rep('function Invoke-A30 {', 'function Invoke-A31 {', 1)
rep('\nInvoke-A30', '\nInvoke-A31', 1)
rep(f'$wantA30 = "{A30_IMG}"', f'$wantA31 = "{A31_IMG}"', 1)
rep(f'$wantPatch = "{A30_PATCH}"', f'$wantPatch = "{A31_PATCH}"', 1)
rep('$wantA30', '$wantA31', 2)
rep('$a30', '$a31', 7)
rep('attempt30-vendor.patch', 'attempt31-vendor.patch', 6)
rep('vendor_a30.img', 'vendor_a31.img', 1)
rep('fastboot-log-a30.txt', 'fastboot-log-a31.txt', 3)
rep('Wait-Boot "attempt 30"', 'Wait-Boot "attempt 31"', 1)
rep('Flashing attempt 30 vendor...', 'Flashing attempt 31 vendor...', 1)
rep('Attempt 30', 'Attempt 31', 1)

for bad in ('$wantA30', '$a30', 'Invoke-A30', 'attempt30-vendor', 'a30.txt',
            '2CF3968A', 'vendor_a30', 'Attempt 30', 'ATTEMPT 30', 'attempt 30'):
    assert bad not in text, f"residual token in body: {bad}"
assert '$wantA15' in text and 'ATTEMPT 15' in text

text = HEADER + text

for good in (A31_IMG, A31_PATCH, A15_RESTORE, STOCK, 'Invoke-A31',
             'fastboot-log-a31.txt', 'attempt31-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
