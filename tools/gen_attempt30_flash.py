#!/usr/bin/env python3
"""Generate attempt30-flash.txt from the verified attempt29-flash.txt.

Same asserted, counted-replacement discipline as the a17-a29
generators. Attempt 30 = attempt 29 + Stage A.13 policy ONLY
(the app-executable su shim): the policy gains the
sovereignd_shim_exec type and /bin/su is relabeled to it; the
daemon stays v0.5.4, the shim binary is byte-identical - only
its SELinux type moves. Named by the beta root probe's
on-device evidence (2026-10-27 ~01:35): a stranger app can
connect to @sovereignd (refused fast, by name) and can see
/vendor/bin/su, but execve dies error=13 under vendor_file.
The script verdict stays the su check (boot health + the
daemon's boot-time shim install surviving the relabel); the
REAL a30 verdict is the probe re-run afterwards: its su row
must reach the daemon and be refused by name ('su: err
root-or-shell-only' in the details) instead of error=13.
The restore target STAYS attempt 15. All hashes are computed
from the built artifacts or extracted from the a29 script and
cross-checked - never hand-typed.
"""
import hashlib
import pathlib
import re

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt29-flash.txt"
DST = WS / "test-images/attempt30-flash.txt"
IMG = WS / "test-images/sovereign_attempt30_vendor.img"
PATCH = WS / "test-images/attempt30-vendor.patch"

A30_IMG = hashlib.sha256(IMG.read_bytes()).hexdigest().upper()
A30_PATCH = hashlib.sha256(PATCH.read_bytes()).hexdigest().upper()

src_text = SRC.read_text()

def extract(var):
    m = re.search(rf'\${var} = "([0-9A-F]{{64}})"', src_text)
    assert m, f"{var} assignment not found in {SRC}"
    return m.group(1)

A29_IMG = extract("wantA29")
A29_PATCH = extract("wantPatch")
A15_RESTORE = extract("wantA15")
STOCK = extract("wantStock")
assert A29_IMG == "272A54C4E2783601AE9BC5B25D253B7675F4BCD346ADB350D9E3C3E6679A369F", A29_IMG
assert A15_RESTORE == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_RESTORE
assert STOCK == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK

HEADER = """# Sovereign - Attempt 30 flash script (Stage A.13: the app-executable su shim)
# Attempt 29 is the golden state (daemon v0.5.4, Stage
# A.12 policy): step 4 COMPLETE, Home reads SOVEREINED.
# Attempt 30 changes ONLY the policy: Stage A.13 gives
# the su shim its own SELinux type (sovereignd_shim_exec)
# and relabels /bin/su to it, with exactly two new allow
# entries - appdomain may execute the shim (no domain
# transition; the caller keeps its uid, so the daemon's
# gate still names the real caller) and sovereignd keeps
# its boot-time read for the shim install. Named by the
# beta root probe's on-device evidence (2026-10-27): a
# stranger app could connect to the daemon and SEE
# /vendor/bin/su, but execve died with error=13. After
# this flash the probe's su attempt must REACH the
# daemon and be refused BY NAME. The daemon binary, the
# shim binary, and everything else are attempt 29's,
# byte-identical. The script verdict below stays the su
# check (boot health); the REAL attempt-30 verdict is
# the probe re-run afterwards.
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

# --- Structural verdict changes first (still in a29 wording) ---
rep('Write-Host "ATTEMPT 29 BOOTED + SU ANSWERS + CONTEXT VISIBLE - daemon v0.5.4 (ABX resolver) is in. NOW OPEN THE APP: Home should read SOVEREINED with the exec line GRANTED (the step-4 verdict). su returned: $suOut"',
    'Write-Host "ATTEMPT 30 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.13 policy is in. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - the su row should reach the daemon and be refused BY NAME (Show details: su: err root-or-shell-only) instead of error=13. Sovereign itself should still read SOVEREINED. su returned: $suOut"', 1)
rep('Write-Host "ATTEMPT 29 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected with the ABX daemon. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 30 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the A.13 policy. su output verbatim: $suOut"', 1)
rep('Write-Host "ATTEMPT 29 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 30 BOOTED but SU FAILED - the boot-time shim install may have lost its read on the relabeled shim. su output verbatim: $suOut"', 1)
rep('Write-Host "Attempt 29 booted. Running the su verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 30 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a29 -> a30 ---
rep('function Invoke-A29 {', 'function Invoke-A30 {', 1)
rep('\nInvoke-A29', '\nInvoke-A30', 1)
rep(f'$wantA29 = "{A29_IMG}"', f'$wantA30 = "{A30_IMG}"', 1)
rep(f'$wantPatch = "{A29_PATCH}"', f'$wantPatch = "{A30_PATCH}"', 1)
rep('$wantA29', '$wantA30', 2)
rep('$a29', '$a30', 7)
rep('attempt29-vendor.patch', 'attempt30-vendor.patch', 6)
rep('vendor_a29.img', 'vendor_a30.img', 1)
rep('fastboot-log-a29.txt', 'fastboot-log-a30.txt', 3)
rep('Wait-Boot "attempt 29"', 'Wait-Boot "attempt 30"', 1)
rep('Flashing attempt 29 vendor...', 'Flashing attempt 30 vendor...', 1)
rep('Attempt 29', 'Attempt 30', 1)

for bad in ('$wantA29', '$a29', 'Invoke-A29', 'attempt29-vendor', 'a29.txt',
            '272A54C4', 'vendor_a29', 'Attempt 29', 'ATTEMPT 29', 'attempt 29'):
    assert bad not in text, f"residual token in body: {bad}"
assert '$wantA15' in text and 'ATTEMPT 15' in text

text = HEADER + text

for good in (A30_IMG, A30_PATCH, A15_RESTORE, STOCK, 'Invoke-A30',
             'fastboot-log-a30.txt', 'attempt30-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
