#!/usr/bin/env python3
"""Generate attempt23-flash.txt from the verified attempt22-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a22 generators. Attempt 23 = attempt 22 + Stage A.7, exactly
two policy changes (nel 62,392 -> 62,393), both named by the FULL census
of bugreport-a22, which held exactly two sovereign denial kinds:
(1) MERGE { unlink } into the existing (sovereignd, shell_data_file,
file) entry, datum 0x0004203c -> 0x0004283c: the daemon's shim-install
REPLACE path tried to unlink the old su and .su.installing at boot and
was refused x4 - the new shim (0.1.1, 398,096 B) sat fully written as
.su.installing while the old one (397,984 B) kept the su name.
(2) ONE NEW entry allow sovereignd self lnk_file { read } (datum
0x00000002): the dynamic linker in session children readlinks
/proc/self/exe and /proc/self/fd/* and was denied x49 - the session's
`id` died inside the linker ("inaccessible or not found") with NO
execute-class denial anywhere in the report.
Shim (sushim 0.1.1) and daemon (v0.5.2) are byte-unchanged from a22.
Script change vs the a22 script: NONE beyond names/hashes/header - the
verdict check already uses the device-side </dev/null form.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt22-flash.txt"
DST = WS / "test-images/attempt23-flash.txt"

A23_IMG = "1F7000D76C16664AD2D2EFFBA42573F58752B31D7F23CA9A761D004292E807A0"
A23_PATCH = "275116807E86D2D1472FE7A8C408E79B74578B85515016E0FEDF0763D21A490B"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 23 flash script (Stage A.7: install replace + linker readlink)
# Attempt 23 = attempt 22 + Stage A.7, exactly two policy changes, both
# named by bugreport-a22's full census (the report held exactly two
# sovereign denial kinds, nothing else). Attempt 22 PROVED THE PIPELINE:
# session, auth, shell spawn, and output relay all live - the child's own
# stderr came back through the daemon. Two walls remained. (1) At boot
# the daemon's shim install tried to REPLACE the old shim and was denied
# { unlink } on shell_data_file x4: the new shim sat fully written as
# .su.installing (398,096 B) while the old one kept the su name. A.7
# merges { unlink } into the Leg A file entry (datum 0x0004203c ->
# 0x0004283c), so on this boot the swap completes and shim 0.1.1 takes
# the name. (2) The session's `id` died inside the dynamic linker,
# which readlinks /proc/self/exe and /proc/self/fd/* and was denied
# { read } on self lnk_file x49 - with NO execute denial anywhere, the
# linker is the wall, not the exec. A.7 adds the single entry allow
# sovereignd self lnk_file { read }. Policy now 62,393 entries,
# verified duplicate-free on the policy extracted back out of this
# image. Shim (0.1.1) and daemon (v0.5.2) are unchanged. The verdict
# check keeps the device-side </dev/null form. If uid=0 prints, step 3
# of the ladder is COMPLETE.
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

# Verdict-check line (the </dev/null invocation itself is unchanged).
rep('Write-Host "Attempt 22 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 23 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"', 1)

rep('function Invoke-A22 {', 'function Invoke-A23 {', 1)
rep('\nInvoke-A22', '\nInvoke-A23', 1)
rep('$wantA22 = "C075AAF80F5204D02751DED5C6182B2C47D0449C986C0B8B0C7E48A8831ACF91"',
    f'$wantA23 = "{A23_IMG}"', 1)
rep('$wantPatch = "FF0FA92CCCB7D606CA3EC282B956477C76EB36A5DB5E242A7610C2678EC8C5D0"',
    f'$wantPatch = "{A23_PATCH}"', 1)
rep('$wantA22', '$wantA23', 2)
rep('$a22', '$a23', 7)
rep('attempt22-vendor.patch', 'attempt23-vendor.patch', 6)
rep('vendor_a22.img', 'vendor_a23.img', 1)
rep('fastboot-log-a22.txt', 'fastboot-log-a23.txt', 3)
rep('Wait-Boot "attempt 22"', 'Wait-Boot "attempt 23"', 1)
rep('Flashing attempt 22 vendor...', 'Flashing attempt 23 vendor...', 1)
rep('Attempt 22 did not boot', 'Attempt 23 did not boot', 1)
rep('ATTEMPT 22 BOOTED + SU ANSWERS', 'ATTEMPT 23 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 22 BOOTED but SU FAILED', 'ATTEMPT 23 BOOTED but SU FAILED', 1)
rep('If the attempt-22 boot fails', 'If the attempt-23 boot fails', 1)

for bad in ('$wantA22', '$a22', 'Invoke-A22', 'attempt22-vendor', 'a22.txt',
            'C075AAF8', 'FF0FA92C', 'vendor_a22',
            'Attempt 22', 'ATTEMPT 22', 'attempt 22', 'attempt-22'):
    assert bad not in text, f"residual token in body: {bad}"

text = HEADER + text

for good in (A23_IMG, A23_PATCH, A15_RESTORE, STOCK, 'Invoke-A23',
             'fastboot-log-a23.txt', 'attempt23-vendor.patch',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
