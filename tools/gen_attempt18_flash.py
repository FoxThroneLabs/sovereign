#!/usr/bin/env python3
"""Generate attempt18-flash.txt from the verified attempt17-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline as
the a17 generator. Attempt 18 = attempt 17 + the Stage A.2 policy: exactly
one new avtab entry, allow sovereignd self:unix_stream_socket
{ create_stream_socket_perms } (datum 0x000FFA7F, nel 62,388). Attempt 17
booted and passed the token gate (exits moved 3 -> 1); its bugreport held
exactly one sovereign denial class (172 hits): denied { create } on the
daemon's own unix stream socket - Stage A granted others connectto but
never the daemon's socket lifecycle. Everything else is byte-identical
to 17 (dir stamp, daemon v0.5.2, shim, token).
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt17-flash.txt"
DST = WS / "test-images/attempt18-flash.txt"

A18_IMG = "09B7CE03922F2FCAA1D666B1FF696DFA6A08C34980492A2A4003254996A22DA9"
A18_PATCH = "60B951A5A412851D217EA1E4961370E4D62D2BC59ADD523C2C8E2CB317036132"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 18 flash script (Stage A.2: daemon self-socket grant)
# Attempt 18 = attempt 17 + exactly ONE new policy rule. Attempt 17 BOOTED and
# beat the token gate (daemon exits moved from status 3 to status 1); its
# bugreport contained exactly one sovereign denial, 172 times: sovereignd was
# denied { create } on its OWN unix stream socket - Stage A let other domains
# connect to the socket but never granted the daemon its socket lifecycle.
# Stage A.2 adds the single rule allow sovereignd self:unix_stream_socket
# { create_stream_socket_perms } (the full standard set in one shot). The
# policy was verified duplicate-free by an independent parser run on the file
# extracted back out of this image (62,388 entries). Everything else is
# byte-identical to 17: the /etc/sovereign dir label, daemon v0.5.2, the su
# shim, and the token are unchanged. The shim install (Leg A) is still
# untested - it lives downstream of the socket this attempt unblocks.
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

rep('function Invoke-A17 {', 'function Invoke-A18 {', 1)
rep('\nInvoke-A17', '\nInvoke-A18', 1)
rep('$wantA17 = "1EA0C64A988492CF0F964954A09349CE332C7BBA2ED20F29BF5372B0C1FDBEC8"',
    f'$wantA18 = "{A18_IMG}"', 1)
rep('$wantPatch = "E91C2CD82AE97AB82F23B17C738D63C14467292E370EFE82212E96A655A893E9"',
    f'$wantPatch = "{A18_PATCH}"', 1)
rep('$wantA17', '$wantA18', 2)
rep('$a17', '$a18', 7)
rep('attempt17-vendor.patch', 'attempt18-vendor.patch', 6)
rep('vendor_a17.img', 'vendor_a18.img', 1)
rep('fastboot-log-a17.txt', 'fastboot-log-a18.txt', 3)
rep('Wait-Boot "attempt 17"', 'Wait-Boot "attempt 18"', 1)
rep('Flashing attempt 17 vendor...', 'Flashing attempt 18 vendor...', 1)
rep('Attempt 17 did not boot', 'Attempt 18 did not boot', 1)
rep('Attempt 17 booted. Running', 'Attempt 18 booted. Running', 1)
rep('ATTEMPT 17 BOOTED + SU ANSWERS', 'ATTEMPT 18 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 17 BOOTED but SU FAILED', 'ATTEMPT 18 BOOTED but SU FAILED', 1)
rep('If the attempt-17 boot fails', 'If the attempt-18 boot fails', 1)

for bad in ('$wantA17', '$a17', 'Invoke-A17', 'attempt17-vendor', 'a17.txt',
            '1EA0C64A', 'E91C2CD8', 'vendor_a17'):
    assert bad not in text, f"residual token: {bad}"
for good in (A18_IMG, A18_PATCH, A15_RESTORE, STOCK, 'Invoke-A18',
             'fastboot-log-a18.txt', 'attempt18-vendor.patch'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
