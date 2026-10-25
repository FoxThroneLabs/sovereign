#!/usr/bin/env python3
"""Generate attempt24-flash.txt from the verified attempt23-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a23 generators. Attempt 24 = attempt 23 + Stage A.8, named by
the FULL census of bugreport-a23 (exactly three sovereign denial kinds):
(1) { getattr } on toolbox_exec x8 (path=/system/bin/toybox) and on
vendor_toolbox_exec x8 (path=/vendor/bin/toybox_vendor): the session
shell stats the toybox binary during its PATH search for `id`; denied
the stat, it reports "inaccessible or not found" and never reaches
execve. A.8 answers with the WHOLE exec step on both toolbox binaries -
{ read getattr open execute_no_trans } (datum 0x02040012; getattr is
the observed denial, the rest are the disclosed exec-half of the same
operation - the shell stats the binary for exactly one reason: to run
it). For comparison, Leg D's shell_exec datum is 0x02044412: the
toolbox set is exactly Leg D minus map+execute.
(2) { ioctl } on self fifo_file x16 (TCGETS, the shell probing its
stdio pipes): merged into the existing entry, datum 0x00000006 ->
0x00000007 { ioctl read write }.
nel 62,393 -> 62,395. Shim (sushim 0.1.1) and daemon (v0.5.2)
byte-unchanged. Script change vs a23: names/hashes/header only - the
verdict check already uses the device-side </dev/null form.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt23-flash.txt"
DST = WS / "test-images/attempt24-flash.txt"

A24_IMG = "FE01982DE1B5167896D90F11F99D95A5205E546F083D0C1B0BBC4E7B9239EEC6"
A24_PATCH = "A61F84E5DF6A7522370053648DF205EB455D5588CF654A310A39285FB6899B77"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 24 flash script (Stage A.8: the toolbox exec step)
# Attempt 24 = attempt 23 + Stage A.8, named by bugreport-a23's full
# census (exactly three sovereign denial kinds). Attempt 23 booted
# clean with the pipeline fully proven and the linker silent (A.7's
# readlink grant worked); the session's `id` still died with one clean
# line, "inaccessible or not found". The census found why: the shell
# STATS the toybox binary while searching PATH for `id`, and that stat
# - { getattr } on /system/bin/toybox (toolbox_exec) and on
# /vendor/bin/toybox_vendor (vendor_toolbox_exec), x8 each - is denied,
# so the shell gives up before ever trying to run it. Stage A.8 grants
# the whole exec step on both toolbox binaries: { read getattr open
# execute_no_trans } (getattr is the observed denial; the rest are the
# exec-half of the same operation - a shell stats a binary for exactly
# one reason). The third denial, { ioctl } (TCGETS) on the session's
# own pipes x16, is merged into the fifo_file entry ({ ioctl read
# write }). Policy now 62,395 entries, verified duplicate-free on the
# policy extracted back out of this image. Shim (0.1.1) and daemon
# (v0.5.2) are unchanged. The verdict check keeps the device-side
# </dev/null form. If uid=0 prints, step 3 of the ladder is COMPLETE.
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
rep('Write-Host "Attempt 23 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 24 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"', 1)

rep('function Invoke-A23 {', 'function Invoke-A24 {', 1)
rep('\nInvoke-A23', '\nInvoke-A24', 1)
rep('$wantA23 = "1F7000D76C16664AD2D2EFFBA42573F58752B31D7F23CA9A761D004292E807A0"',
    f'$wantA24 = "{A24_IMG}"', 1)
rep('$wantPatch = "275116807E86D2D1472FE7A8C408E79B74578B85515016E0FEDF0763D21A490B"',
    f'$wantPatch = "{A24_PATCH}"', 1)
rep('$wantA23', '$wantA24', 2)
rep('$a23', '$a24', 7)
rep('attempt23-vendor.patch', 'attempt24-vendor.patch', 6)
rep('vendor_a23.img', 'vendor_a24.img', 1)
rep('fastboot-log-a23.txt', 'fastboot-log-a24.txt', 3)
rep('Wait-Boot "attempt 23"', 'Wait-Boot "attempt 24"', 1)
rep('Flashing attempt 23 vendor...', 'Flashing attempt 24 vendor...', 1)
rep('Attempt 23 did not boot', 'Attempt 24 did not boot', 1)
rep('ATTEMPT 23 BOOTED + SU ANSWERS', 'ATTEMPT 24 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 23 BOOTED but SU FAILED', 'ATTEMPT 24 BOOTED but SU FAILED', 1)
rep('If the attempt-23 boot fails', 'If the attempt-24 boot fails', 1)

for bad in ('$wantA23', '$a23', 'Invoke-A23', 'attempt23-vendor', 'a23.txt',
            '1F7000D7', '27511680', 'vendor_a23',
            'Attempt 23', 'ATTEMPT 23', 'attempt 23', 'attempt-23'):
    assert bad not in text, f"residual token in body: {bad}"

text = HEADER + text

for good in (A24_IMG, A24_PATCH, A15_RESTORE, STOCK, 'Invoke-A24',
             'fastboot-log-a24.txt', 'attempt24-vendor.patch',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
