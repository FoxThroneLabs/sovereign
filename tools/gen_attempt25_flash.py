#!/usr/bin/env python3
"""Generate attempt25-flash.txt from the verified attempt24-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a24 generators. Attempt 25 = attempt 24 + Stage A.9, named
by the FULL census of bugreport-a24 - the cleanest census of the
ladder: exactly ONE sovereign denial kind remains, in two targets:
{ execute } sovereignd -> toolbox_exec file (name="toybox", comm="sh")
x3 and { execute } sovereignd -> vendor_toolbox_exec file
(name="toybox_vendor") x3. A.8's getattr and fifo-ioctl fixes landed
completely (zero other sovereign denials; daemon one start, pid 1146,
[running]); the shell now FINDS `id`, attempts execve, and is refused
on the plain execute bit A.8 deliberately omitted (no log had named
it). Stage A.9 merges { execute } (the evidence-named bit) plus
{ map } (its disclosed sibling - the dynamic linker mmaps the binary
it is about to run; same operation, same precedent as A.3's sigkill
and A.8's exec-half) into BOTH toolbox entries: datum 0x02040012 ->
0x02044412, which is exactly Leg D's proven shell_exec datum. Merges
only - nel stays 62,395, policy stays 1,154,936 bytes. Shim (sushim
0.1.1) and daemon (v0.5.2) byte-unchanged. Script change vs a24:
names/hashes/header only - the verdict check already uses the
device-side </dev/null form.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt24-flash.txt"
DST = WS / "test-images/attempt25-flash.txt"

A25_IMG = "0A46F6E614853AD369762A2C61FB2C58BC5ECFCFE1076790B2087B94896225F1"
A25_PATCH = "0BA204149A67B9648A7E5DF79D96A02C43C8EA958D4CAFFE8713E7C809D93401"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"
A24_IMG = "FE01982DE1B5167896D90F11F99D95A5205E546F083D0C1B0BBC4E7B9239EEC6"
A24_PATCH = "A61F84E5DF6A7522370053648DF205EB455D5588CF654A310A39285FB6899B77"

HEADER = """# Sovereign - Attempt 25 flash script (Stage A.9: the execute bit)
# Attempt 25 = attempt 24 + Stage A.9, named by bugreport-a24's full
# census - the cleanest of the ladder: exactly ONE sovereign denial
# kind remains, in two targets. Attempt 24 booted clean, the daemon
# started once and stayed up, the shim installed fresh, and the
# verdict moved to a new line: "id: can't execute: Permission denied"
# - the shell now FINDS `id` (A.8's getattr grant worked), attempts
# to run toybox, and is refused on { execute }: sovereignd ->
# toolbox_exec (path=/system/bin/toybox) x3 and sovereignd ->
# vendor_toolbox_exec (path=/vendor/bin/toybox_vendor) x3, comm=sh.
# Nothing else was denied - no getattr, no ioctl, no install
# denials. Stage A.9 merges { execute } (the bit the log names)
# plus { map } (its disclosed sibling - the dynamic linker mmaps
# the binary it is about to run) into both toolbox entries: datum
# 0x02040012 -> 0x02044412, exactly Leg D's proven shell_exec
# datum. Merges only: policy is still 62,395 entries and 1,154,936
# bytes, verified duplicate-free on the policy extracted back out
# of this image. Shim (0.1.1) and daemon (v0.5.2) are unchanged.
# The verdict check keeps the device-side </dev/null form. If
# uid=0 prints, step 3 of the ladder is COMPLETE.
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
rep('Write-Host "Attempt 24 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 25 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"', 1)

rep('function Invoke-A24 {', 'function Invoke-A25 {', 1)
rep('\nInvoke-A24', '\nInvoke-A25', 1)
rep(f'$wantA24 = "{A24_IMG}"',
    f'$wantA25 = "{A25_IMG}"', 1)
rep(f'$wantPatch = "{A24_PATCH}"',
    f'$wantPatch = "{A25_PATCH}"', 1)
rep('$wantA24', '$wantA25', 2)
rep('$a24', '$a25', 7)
rep('attempt24-vendor.patch', 'attempt25-vendor.patch', 6)
rep('vendor_a24.img', 'vendor_a25.img', 1)
rep('fastboot-log-a24.txt', 'fastboot-log-a25.txt', 3)
rep('Wait-Boot "attempt 24"', 'Wait-Boot "attempt 25"', 1)
rep('Flashing attempt 24 vendor...', 'Flashing attempt 25 vendor...', 1)
rep('Attempt 24 did not boot', 'Attempt 25 did not boot', 1)
rep('ATTEMPT 24 BOOTED + SU ANSWERS', 'ATTEMPT 25 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 24 BOOTED but SU FAILED', 'ATTEMPT 25 BOOTED but SU FAILED', 1)
rep('If the attempt-24 boot fails', 'If the attempt-25 boot fails', 1)

for bad in ('$wantA24', '$a24', 'Invoke-A24', 'attempt24-vendor', 'a24.txt',
            'FE01982D', 'A61F84E5', 'vendor_a24',
            'Attempt 24', 'ATTEMPT 24', 'attempt 24', 'attempt-24'):
    assert bad not in text, f"residual token in body: {bad}"

text = HEADER + text

for good in (A25_IMG, A25_PATCH, A15_RESTORE, STOCK, 'Invoke-A25',
             'fastboot-log-a25.txt', 'attempt25-vendor.patch',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
