#!/usr/bin/env python3
"""Generate attempt26-flash.txt from the verified attempt25-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a25 generators. Attempt 26 = attempt 25 + Stage A.10 +
daemon v0.5.3 (the app door). A.10 is named by the bugreport-a25
census of the WINNING build: exactly two sovereign denials remained,
both from the single verdict `id` run - { read } on
/proc/self/attr/current (why `id` printed context=?) and { getattr }
on the session stdout pipe. A.10 merges { getattr } into the
self:fifo_file entry (datum 0x00000007 -> 0x00000017) and adds ONE new
entry (sovereignd, sovereignd, file) { read getattr open } (datum
0x00040012). It also adds the two system_data_file grants the v0.5.3
packages.xml resolver needs (dir { search } datum 0x10000000; file
{ read getattr open } datum 0x00040012) - feature-required, disclosed,
probe proved A.9 held zero sovereignd->system_data_file entries.
Policy nel 62,395 -> 62,398, 1,154,972 bytes, SHA-256 135de113...
Daemon v0.5.3: handle_client's peer gate also admits the uid resolved
fresh from /data/system/packages.xml for com.sovereign.app (root and
shell paths untouched; the non-root ping+exec restriction applies to
the app automatically). Binary 605,624 B, SHA-256 c3fdb9ad...,
bit-reproducible. Shim (sushim 0.1.1) byte-unchanged. Script change
vs a25: names/hashes/header + the verdict check now requires BOTH
uid=0 AND context=u:r:sovereignd:s0 for full success, with a distinct
partial line if root answers but the context still does not print.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt25-flash.txt"
DST = WS / "test-images/attempt26-flash.txt"

A26_IMG = "18FADACF4684DF68FA4E00EB251A8AC575DB87434A2F90A0EAB777B4A2564D69"
A26_PATCH = "958D272D02FB77C9D04E174E4F7B3A46449CA343C39271B463A44414DE089B49"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"
A25_IMG = "0A46F6E614853AD369762A2C61FB2C58BC5ECFCFE1076790B2087B94896225F1"
A25_PATCH = "0BA204149A67B9648A7E5DF79D96A02C43C8EA958D4CAFFE8713E7C809D93401"

HEADER = """# Sovereign - Attempt 26 flash script (Stage A.10 cleanup + daemon v0.5.3 app door)
# Attempt 25 WON: Sovereign's own su answers uid=0(root). The
# bugreport-a25 census of that winning build held exactly TWO
# sovereign denials, both from the single verdict `id` run:
# { read } on /proc/self/attr/current - why id printed context=? -
# and { getattr } on the session stdout pipe. Stage A.10 fixes both:
# { getattr } merged into self:fifo_file (datum 0x00000007 ->
# 0x00000017) and ONE new entry (sovereignd, sovereignd, file)
# { read getattr open } (datum 0x00040012). A.10 also adds the two
# system_data_file grants daemon v0.5.3's app-uid resolver needs
# (dir { search }; file { read getattr open }) - feature-required
# and disclosed; A.9 provably held zero such entries. Policy is now
# 62,398 entries / 1,154,972 bytes, duplicate-free, verified on the
# policy extracted back out of this image. Daemon is v0.5.3: the
# socket door now also admits the Sovereign app's own uid (resolved
# fresh from the system package registry on every connection) into
# the same ping+exec-only world as shell - the daemon half of
# ladder step 4. Root and shell paths are unchanged; the shim
# (0.1.1) is unchanged. The verdict check now requires uid=0 AND
# context=u:r:sovereignd:s0 in the su output for full success.
"""

text = SRC.read_text()

def rep(old, new, n):
    global text
    c = text.count(old)
    assert c == n, f"expected {n}x {old!r}, found {c}"
    text = text.replace(old, new)

marker = "# THE NO-DOWNLOAD ROUTE"
idx = text.index(marker)
body = text[idx:]

# Work on the body only; the new header is prepended at the end.
text = body

# --- Structural verdict changes first (still in a25 wording) ---
rep('if ($suOut -match "uid=0") { break }',
    'if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") { break }', 1)

rep('''    if ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 25 BOOTED + SU ANSWERS - STEP 3 COMPLETE: Sovereign's own su returned: $suOut"
    } else {''',
    '''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 25 BOOTED + SU ANSWERS + CONTEXT VISIBLE - A.10 CLEANUP CONFIRMED and the app door is live (daemon v0.5.3): Sovereign's own su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 25 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - the A.10 self-file grant did not land as expected. su output verbatim: $suOut"
    } else {''', 1)

rep('Write-Host "Attempt 25 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 26 booted. Running the A.10 verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a25 -> a26 ---
rep('function Invoke-A25 {', 'function Invoke-A26 {', 1)
rep('\nInvoke-A25', '\nInvoke-A26', 1)
rep(f'$wantA25 = "{A25_IMG}"',
    f'$wantA26 = "{A26_IMG}"', 1)
rep(f'$wantPatch = "{A25_PATCH}"',
    f'$wantPatch = "{A26_PATCH}"', 1)
rep('$wantA25', '$wantA26', 2)
rep('$a25', '$a26', 7)
rep('attempt25-vendor.patch', 'attempt26-vendor.patch', 6)
rep('vendor_a25.img', 'vendor_a26.img', 1)
rep('fastboot-log-a25.txt', 'fastboot-log-a26.txt', 3)
rep('Wait-Boot "attempt 25"', 'Wait-Boot "attempt 26"', 1)
rep('Flashing attempt 25 vendor...', 'Flashing attempt 26 vendor...', 1)
rep('Attempt 25 did not boot', 'Attempt 26 did not boot', 1)
rep('ATTEMPT 25 BOOTED + SU ANSWERS', 'ATTEMPT 26 BOOTED + SU ANSWERS', 2)
rep('ATTEMPT 25 BOOTED but SU FAILED', 'ATTEMPT 26 BOOTED but SU FAILED', 1)
rep('If the attempt-25 boot fails', 'If the attempt-26 boot fails', 1)

for bad in ('$wantA25', '$a25', 'Invoke-A25', 'attempt25-vendor', 'a25.txt',
            '0A46F6E6', '0BA20414', 'vendor_a25',
            'Attempt 25', 'ATTEMPT 25', 'attempt 25', 'attempt-25'):
    assert bad not in text, f"residual token in body: {bad}"

text = HEADER + text

for good in (A26_IMG, A26_PATCH, A15_RESTORE, STOCK, 'Invoke-A26',
             'fastboot-log-a26.txt', 'attempt26-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
