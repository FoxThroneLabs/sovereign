#!/usr/bin/env python3
"""Generate attempt33-flash.ps1 from the verified attempt32-flash.txt.

Same asserted, counted-replacement discipline as the a17-a32
generators. Attempt 33 = attempt 32 + daemon v0.6.0 ONLY:
the Stage A.15 policy is byte-identical (9fcc2a95...),
the shim and token are byte-identical, and the image
diff vs attempt 32 is the daemon binary (plus the rc
header's attempt number). v0.6.0 is the Grants door's
daemon half: a stranger uid's exec now PARKS up to
60 s awaiting the owner's verdict (grant-pending /
grant-verdict / grants-list / grants-revoke /
grants-history, restricted to root and the app peer);
with no grant on file and no app prompt yet, the
probe's su row still ends refused BY NAME - but only
after the hold. Sovereign's own root and the shell
route are untouched, so the script verdict stays the
su check (boot health). The restore target STAYS
attempt 15. All hashes are computed from the built
artifacts or extracted from the a32 script and
cross-checked - never hand-typed.

NEW NAMING RULE (founder, 2026-10-27): the flash
script ships as attempt33-flash.ps1 - .ps1 directly,
no rename step - so DST carries the .ps1 extension.
"""
import hashlib
import pathlib
import re
import struct

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt32-flash.txt"
DST = WS / "test-images/attempt33-flash.ps1"
IMG = WS / "test-images/sovereign_attempt33_vendor.img"
PATCH = WS / "test-images/attempt33-vendor.patch"

A33_IMG = hashlib.sha256(IMG.read_bytes()).hexdigest().upper()
A33_PATCH = hashlib.sha256(PATCH.read_bytes()).hexdigest().upper()
PATCH_RUNS = struct.unpack_from("<I", PATCH.read_bytes(), 0)[0]

src_text = SRC.read_text()

def extract(var):
    m = re.search(rf'\${var} = "([0-9A-F]{{64}})"', src_text)
    assert m, f"{var} assignment not found in {SRC}"
    return m.group(1)

A32_IMG = extract("wantA32")
A32_PATCH = extract("wantPatch")
A15_RESTORE = extract("wantA15")
STOCK = extract("wantStock")
assert A32_IMG == "1E86CF3017713AA51AB92BB6230D086EA2254207FC71343F51EB56494A202562", A32_IMG
assert A32_PATCH == "4BDE1CF876C94CF5A43449C936A3D10122775A4CB5B6C86981C68A67EB7BD872", A32_PATCH
assert A15_RESTORE == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_RESTORE
assert STOCK == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK

HEADER = """# Sovereign - Attempt 33 flash script (daemon v0.6.0: the Grants door, daemon half)
# Attempt 32 is the current golden state (daemon
# v0.5.4, Stage A.15 policy): it boots, su answers,
# Home reads SOVEREINED, and the probe's su row
# reaches the daemon and is refused BY NAME.
# Attempt 33 changes ONLY the daemon binary:
# v0.6.0 adds the Grants door's gate - a uid with a
# persisted grant in grants.json is admitted, and a
# stranger's exec now PARKS up to 60 s while the
# daemon waits for the owner's verdict (the prompt
# UI ships with the app half; until then, with no
# grant on file, the hold simply times out into the
# same named refusal). The Stage A.15 policy, the
# shim binary, and everything else are attempt 32's,
# byte-identical. The script verdict below stays
# the su check (boot health); the REAL attempt-33
# verdict is the probe re-run afterwards: its su
# row must STILL end refused BY NAME (Show details:
# su: err root-or-shell-only) - but now only after
# the park, which is the new behavior working.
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

# --- Structural verdict changes first (still in a32 wording) ---
rep('Write-Host "ATTEMPT 32 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.15 policy is in. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - the su row should reach the daemon and be refused BY NAME (Show details: su: err root-or-shell-only) instead of exit 139. Sovereign itself should still read SOVEREINED. su returned: $suOut"',
    'Write-Host "ATTEMPT 33 BOOTED + SU ANSWERS + CONTEXT VISIBLE - daemon v0.6.0 (Grants gate) is in on the A.15 policy. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - with no grant on file its su row still ends refused BY NAME (Show details: su: err root-or-shell-only), but it now PARKS up to 60 s first while the daemon waits for a verdict - the hold IS the new behavior (the prompt UI ships with the app half). Sovereign itself should still read SOVEREINED. su returned: $suOut"', 1)
rep('Write-Host "ATTEMPT 32 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the A.15 policy. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 33 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected with daemon v0.6.0. su output verbatim: $suOut"', 1)
rep('Write-Host "ATTEMPT 32 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"',
    'Write-Host "ATTEMPT 33 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"', 1)
rep('Write-Host "Attempt 32 booted. Running the su verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 33 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Inherited stale reference in the body comments: the
# --- no-download route blurb has said "attempt-29" since a30.
rep('If the attempt-29 boot fails', 'If the attempt 33 boot fails', 1)
# --- The patch-application label carries a stale run count
# --- from an earlier generation; stamp the real one.
rep('Write-Host "Applying the 11-block patch..."',
    f'Write-Host "Applying the patch ({PATCH_RUNS} runs)..."', 1)

# --- Generic renames a32 -> a33 (counts from the verified
# --- census of the a32 script body itself) ---
rep('function Invoke-A32 {', 'function Invoke-A33 {', 1)
rep('\nInvoke-A32', '\nInvoke-A33', 1)
rep(f'$wantA32 = "{A32_IMG}"', f'$wantA33 = "{A33_IMG}"', 1)
rep(f'$wantPatch = "{A32_PATCH}"', f'$wantPatch = "{A33_PATCH}"', 1)
rep('$wantA32', '$wantA33', 2)
rep('$a32', '$a33', 7)
rep('attempt32-vendor.patch', 'attempt33-vendor.patch', 6)
rep('vendor_a32.img', 'vendor_a33.img', 1)
rep('fastboot-log-a32.txt', 'fastboot-log-a33.txt', 3)
rep('Wait-Boot "attempt 32"', 'Wait-Boot "attempt 33"', 1)
rep('Flashing attempt 32 vendor...', 'Flashing attempt 33 vendor...', 1)
rep('Attempt 32', 'Attempt 33', 1)

for bad in ('$wantA32', '$a32', 'Invoke-A32', 'attempt32-vendor', 'a32.txt',
            '1E86CF30', '4BDE1CF8', 'vendor_a32', 'Attempt 32', 'ATTEMPT 32',
            'attempt 32', 'attempt-29', '11-block'):
    assert bad not in text, f"residual token in body: {bad}"
assert '$wantA15' in text and 'ATTEMPT 15' in text

text = HEADER + text

for good in (A33_IMG, A33_PATCH, A15_RESTORE, STOCK, 'Invoke-A33',
             'fastboot-log-a33.txt', 'attempt33-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"',
             'v0.6.0', 'Grants gate', 'PARKS up to 60'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
