#!/usr/bin/env python3
"""Generate attempt22-flash.txt from the verified attempt21-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a21 generators. Attempt 22 = attempt 21 + TWO fixes in one
image:
(1) Stage A.6 policy: exactly two new avtab entries (nel 62,390 ->
62,392): allow sovereignd self:fifo_file { read write } (the daemon's
pump threads reading the session child's pipes - read was denied 18x in
bugreport-a21b; write is the same pipe's other direction, the child's
half) and allow sovereignd self:dir { search } (the /proc/<pid>
traversal denied 33x in the same report). The a21b census held no other
sovereign denials: auth, spawn, and the install are all proven.
(2) sushim 0.1.1: the shim's stdin preload (read-to-EOF before connect)
is now skipped when stdin is a terminal - on a console it waited forever
for an EOF that never comes. Daemon untouched (v0.5.2).
Script change vs the a21 script: the verdict check now invokes su with
its stdin redirected from /dev/null ON THE DEVICE SIDE, the form proven
live on attempt 21 - belt and suspenders alongside the shim fix.
Everything else is byte-identical to 21.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt21-flash.txt"
DST = WS / "test-images/attempt22-flash.txt"

A22_IMG = "C075AAF80F5204D02751DED5C6182B2C47D0449C986C0B8B0C7E48A8831ACF91"
A22_PATCH = "FF0FA92CCCB7D606CA3EC282B956477C76EB36A5DB5E242A7610C2678EC8C5D0"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 22 flash script (Stage A.6 session plumbing + shim stdin fix)
# Attempt 22 = attempt 21 + two fixes in one image. Attempt 21 COMPLETED
# THE INSTALL (su sits at /data/local/tmp/su, mode 0755, root-owned) and
# its first live sessions ran end-to-end structurally: the daemon authed
# the shim, spawned the shell, and relayed its exit code (127, no
# output). bugreport-a21b's full census held exactly two denial kinds:
# the daemon's reader threads could not READ THE PIPES carrying the
# child's output ({ read } fifo_file, 18x), and the session actors could
# not SEARCH /proc/<pid> ({ search } dir, 33x). Stage A.6 adds exactly
# those two rules (self fifo_file { read write }; self dir { search };
# 62,392 entries, verified duplicate-free on the policy extracted back
# out of this image). The second fix is the shim itself (sushim 0.1.1):
# its stdin preload is skipped when attached to a terminal, so the naked
# su command can never hang waiting for an EOF again. The daemon is
# untouched (v0.5.2). This script's verdict check also uses the
# device-side </dev/null form proven live on 21. If uid=0 prints, step 3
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
text = HEADER + text[idx:]

# Verdict-check edits FIRST (full unique lines from the a21 script).
rep('Write-Host "Attempt 21 booted. Running the step-3 verdict check: adb shell /data/local/tmp/su -c id"',
    'Write-Host "Attempt 22 booted. Running the step-3 verdict check: su -c id (stdin from /dev/null)"', 1)
rep('$suOut = (adb -s $serial shell /data/local/tmp/su -c id 2>&1 | Out-String).Trim()',
    '$suOut = (adb -s $serial shell "/data/local/tmp/su -c id < /dev/null" 2>&1 | Out-String).Trim()', 1)
rep('(adb shell /data/local/tmp/su -c id)', '(su -c id, stdin from /dev/null)', 1)

rep('function Invoke-A21 {', 'function Invoke-A22 {', 1)
rep('\nInvoke-A21', '\nInvoke-A22', 1)
rep('$wantA21 = "A02A79375EF6698B0D19853D97F881EDD6CB00FBE084350ECF0D14A449E3959F"',
    f'$wantA22 = "{A22_IMG}"', 1)
rep('$wantPatch = "249F1D06EC223BE4812C5002AC9BE14818994980F5008E48EDF1D579F42F3A08"',
    f'$wantPatch = "{A22_PATCH}"', 1)
rep('$wantA21', '$wantA22', 2)
rep('$a21', '$a22', 7)
rep('attempt21-vendor.patch', 'attempt22-vendor.patch', 6)
rep('vendor_a21.img', 'vendor_a22.img', 1)
rep('fastboot-log-a21.txt', 'fastboot-log-a22.txt', 3)
rep('Wait-Boot "attempt 21"', 'Wait-Boot "attempt 22"', 1)
rep('Flashing attempt 21 vendor...', 'Flashing attempt 22 vendor...', 1)
rep('Attempt 21 did not boot', 'Attempt 22 did not boot', 1)
rep('ATTEMPT 21 BOOTED + SU ANSWERS', 'ATTEMPT 22 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 21 BOOTED but SU FAILED', 'ATTEMPT 22 BOOTED but SU FAILED', 1)
rep('If the attempt-21 boot fails', 'If the attempt-22 boot fails', 1)

for bad in ('$wantA21', '$a21', 'Invoke-A21', 'attempt21-vendor', 'a21.txt',
            'A02A7937', '249F1D06', 'vendor_a21',
            'shell /data/local/tmp/su -c id'):
    assert bad not in text, f"residual token: {bad}"
for good in (A22_IMG, A22_PATCH, A15_RESTORE, STOCK, 'Invoke-A22',
             'fastboot-log-a22.txt', 'attempt22-vendor.patch',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
