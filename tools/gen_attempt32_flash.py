#!/usr/bin/env python3
"""Generate attempt32-flash.txt from the verified attempt31-flash.txt.

Same asserted, counted-replacement discipline as the a17-a31
generators. Attempt 32 = attempt 31 + Stage A.15 policy ONLY:
A.14's single appdomain shim rule gains { map } by merge -
the attempt-31 bugreport census proved the app spawn now
reaches execve (A.14's { read open } worked) but the static
ET_EXEC shim dies at load with SIGSEGV (probe: exit 139,
empty output), because the kernel mmaps a static binary's
segments directly from its file and SELinux's map
permission gates exactly that; the census's ONLY shim
denial was { map } on /vendor/bin/su. No new types, no new
avtab entries; the daemon stays v0.5.4, the shim binary is
byte-identical and keeps its sovereignd_shim_exec label.
The script verdict stays the su check (boot health + the
daemon's boot-time shim install); the REAL a32 verdict is
the probe re-run afterwards: its su row must reach the
daemon and be refused by name ('su: err root-or-shell-only'
in the details) instead of exit 139. The restore target
STAYS attempt 15. All hashes are computed from the built
artifacts or extracted from the a31 script and
cross-checked - never hand-typed.
"""
import hashlib
import pathlib
import re

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt31-flash.txt"
DST = WS / "test-images/attempt32-flash.txt"
IMG = WS / "test-images/sovereign_attempt32_vendor.img"
PATCH = WS / "test-images/attempt32-vendor.patch"

A32_IMG = hashlib.sha256(IMG.read_bytes()).hexdigest().upper()
A32_PATCH = hashlib.sha256(PATCH.read_bytes()).hexdigest().upper()

src_text = SRC.read_text()

def extract(var):
    m = re.search(rf'\${var} = "([0-9A-F]{{64}})"', src_text)
    assert m, f"{var} assignment not found in {SRC}"
    return m.group(1)

A31_IMG = extract("wantA31")
A31_PATCH = extract("wantPatch")
A15_RESTORE = extract("wantA15")
STOCK = extract("wantStock")
assert A31_IMG == "E3F21B991B7B40B28EB732BDA46EAC39EAA8934A113235D171C97D4B70BFA97B", A31_IMG
assert A31_PATCH == "0737712EA06A9BBF511F18006EF1B3773211FC3D90F647330A09703008DF1DE7", A31_PATCH
assert A15_RESTORE == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_RESTORE
assert STOCK == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK

HEADER = """# Sovereign - Attempt 32 flash script (Stage A.15: the load half of the shim launch)
# Attempt 31 is the current state (daemon v0.5.4, Stage
# A.14 policy): it boots, su answers, Home reads
# SOVEREINED - but the A.14 acceptance test failed with
# a NEW failure mode: error=13 is gone, the probe's su
# spawn now REACHES execve, but the shim dies with
# SIGSEGV before running a single instruction (probe:
# exit 139, empty output). The attempt-31 bugreport
# census found why: the ONLY denial touching the shim
# is { map } on /vendor/bin/su - the shim is a static
# ET_EXEC binary, so the kernel loads it by mmap'ing
# its segments directly from the file, and SELinux's
# map permission gates exactly that. Attempt 32
# changes ONLY the policy: Stage A.15 merges { map }
# into A.14's single appdomain shim rule (a merge -
# same avtab entry, no new types, no new entries).
# The daemon binary, the shim binary, and everything
# else are attempt 31's, byte-identical. The script
# verdict below stays the su check (boot health); the
# REAL attempt-32 verdict is the probe re-run
# afterwards: its su row must REACH the daemon and be
# refused BY NAME instead of segfaulting (exit 139).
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

# --- Structural verdict changes first (still in a31 wording) ---
rep('Write-Host "ATTEMPT 31 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.14 policy is in. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - the su row should reach the daemon and be refused BY NAME (Show details: su: err root-or-shell-only) instead of error=13. Sovereign itself should still read SOVEREINED. su returned: $suOut"',
    'Write-Host "ATTEMPT 32 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.15 policy is in. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - the su row should reach the daemon and be refused BY NAME (Show details: su: err root-or-shell-only) instead of exit 139. Sovereign itself should still read SOVEREINED. su returned: $suOut"', 1)
rep('Write-Host "ATTEMPT 31 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the A.14 policy. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 32 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the A.15 policy. su output verbatim: $suOut"', 1)
rep('Write-Host "ATTEMPT 31 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 32 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"', 1)
rep('Write-Host "Attempt 31 booted. Running the su verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 32 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a31 -> a32 (counts derived from the
# --- verified a31 script body itself) ---
rep('function Invoke-A31 {', 'function Invoke-A32 {', 1)
rep('\nInvoke-A31', '\nInvoke-A32', 1)
rep(f'$wantA31 = "{A31_IMG}"', f'$wantA32 = "{A32_IMG}"', 1)
rep(f'$wantPatch = "{A31_PATCH}"', f'$wantPatch = "{A32_PATCH}"', 1)
rep('$wantA31', '$wantA32', 2)
rep('$a31', '$a32', 7)
rep('attempt31-vendor.patch', 'attempt32-vendor.patch', 6)
rep('vendor_a31.img', 'vendor_a32.img', 1)
rep('fastboot-log-a31.txt', 'fastboot-log-a32.txt', 3)
rep('Wait-Boot "attempt 31"', 'Wait-Boot "attempt 32"', 1)
rep('Flashing attempt 31 vendor...', 'Flashing attempt 32 vendor...', 1)
rep('Attempt 31', 'Attempt 32', 1)

for bad in ('$wantA31', '$a31', 'Invoke-A31', 'attempt31-vendor', 'a31.txt',
            'E3F21B99', '0737712E', 'vendor_a31', 'Attempt 31', 'ATTEMPT 31',
            'attempt 31', 'Stage A.14', 'error=13'):
    assert bad not in text, f"residual token in body: {bad}"
assert '$wantA15' in text and 'ATTEMPT 15' in text

text = HEADER + text

for good in (A32_IMG, A32_PATCH, A15_RESTORE, STOCK, 'Invoke-A32',
             'fastboot-log-a32.txt', 'attempt32-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"', 'exit 139'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
