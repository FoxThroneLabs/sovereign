#!/usr/bin/env python3
"""Generate attempt27-flash.txt from the verified attempt26-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a26 generators. Attempt 27 = attempt 26 + Stage A.11 ONLY.
A.11 is named by the bugreport-a26b census: at 23:52:37 the Sovereign
app's first-ever knock was refused by the kernel -
avc denied { connectto } scontext=u:r:untrusted_app:s0:c58,c257,c512,c768
tcontext=u:r:sovereignd:s0 tclass=unix_stream_socket. A direct avtab
query of the A.10 policy PROVED the allow entry (untrusted_app ->
sovereignd : unix_stream_socket { connectto }, datum 0x00200000) was
already present, identical to shell's working grant; the refusal is
MLS: the app context carries categories, the daemon is plain s0, and
Stage A assigned mlstrustedsubject only to sovereignd. A.11 adds the
mlstrustedsubject attribute to untrusted_app's type attribute map -
exactly ONE byte differs from the A.10 policy (offset 1096217,
0x80 -> 0xa0); avtab byte-identical, nel 62,398, policy 1,154,972 B,
SHA-256 08ca2551... Daemon v0.5.3 and shim 0.1.1 byte-unchanged.
Script changes vs a26: names/hashes/header + verdict wording (the
script-side verdict stays su uid=0 + context; the REAL a27 verdict is
in the app: Home reads SOVEREINED and daemon.log gains app-uid lines).
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt26-flash.txt"
DST = WS / "test-images/attempt27-flash.txt"

A27_IMG = "4824E753B3DFB116084D2D5C06F6AF7AB0CEA32D5B7FC1016BD3A5E885B20260"
A27_PATCH = "7967CDC4736D2D4E66907457DA8182F144A2B57A75A6D7D7A954E84DA215BC2D"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"
A26_IMG = "18FADACF4684DF68FA4E00EB251A8AC575DB87434A2F90A0EAB777B4A2564D69"
A26_PATCH = "958D272D02FB77C9D04E174E4F7B3A46449CA343C39271B463A44414DE089B49"

HEADER = """# Sovereign - Attempt 27 flash script (Stage A.11: mlstrustedsubject for the app domain)
# Attempt 26 landed the daemon app door (v0.5.3) and the phone has
# been rooted by Sovereign's own su since. What remained: the APP
# could not knock. bugreport-a26b caught its first attempt at
# 23:52:37 - avc denied { connectto } for
# u:r:untrusted_app:s0:c58,c257,c512,c768 -> u:r:sovereignd:s0.
# The allow rule was verified PRESENT in the A.10 policy (datum
# 0x00200000, identical to shell's working grant); the refusal is
# MLS: the app carries isolation categories, the daemon is plain
# s0, and Stage A gave mlstrustedsubject only to sovereignd. The
# original Leg C design also required it on untrusted_app; A.11
# adds exactly that one attribute - ONE byte differs from the A.10
# policy, avtab byte-identical (62,398 entries, 1,154,972 bytes).
# Daemon v0.5.3 and the shim are byte-unchanged. The script verdict
# below stays the su check (boot health); the REAL attempt-27
# verdict is in the app afterwards: Home reads SOVEREINED and
# daemon.log gains app-uid resolved / auth ok lines for uid 10314.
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

# --- Structural verdict changes first (still in a26 wording) ---
rep('''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 26 BOOTED + SU ANSWERS + CONTEXT VISIBLE - A.10 CLEANUP CONFIRMED and the app door is live (daemon v0.5.3): Sovereign's own su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 26 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - the A.10 self-file grant did not land as expected. su output verbatim: $suOut"
    } else {''',
    '''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 27 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.11 policy is in. NOW OPEN THE APP: Home should read SOVEREINED (the app door verdict). su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 27 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the finished policy. su output verbatim: $suOut"
    } else {''', 1)

rep('Write-Host "Attempt 26 booted. Running the A.10 verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 27 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a26 -> a27 ---
rep('function Invoke-A26 {', 'function Invoke-A27 {', 1)
rep('\nInvoke-A26', '\nInvoke-A27', 1)
rep(f'$wantA26 = "{A26_IMG}"',
    f'$wantA27 = "{A27_IMG}"', 1)
rep(f'$wantPatch = "{A26_PATCH}"',
    f'$wantPatch = "{A27_PATCH}"', 1)
rep('$wantA26', '$wantA27', 2)
rep('$a26', '$a27', 7)
rep('attempt26-vendor.patch', 'attempt27-vendor.patch', 6)
rep('vendor_a26.img', 'vendor_a27.img', 1)
rep('fastboot-log-a26.txt', 'fastboot-log-a27.txt', 3)
rep('Wait-Boot "attempt 26"', 'Wait-Boot "attempt 27"', 1)
rep('Flashing attempt 26 vendor...', 'Flashing attempt 27 vendor...', 1)
rep('Attempt 26 did not boot', 'Attempt 27 did not boot', 1)
rep('ATTEMPT 26 BOOTED but SU FAILED', 'ATTEMPT 27 BOOTED but SU FAILED', 1)
rep('If the attempt-26 boot fails', 'If the attempt-27 boot fails', 1)

for bad in ('$wantA26', '$a26', 'Invoke-A26', 'attempt26-vendor', 'a26.txt',
            '18FADACF', '958D272D', 'vendor_a26',
            'Attempt 26', 'ATTEMPT 26', 'attempt 26', 'attempt-26'):
    assert bad not in text, f"residual token in body: {bad}"

text = HEADER + text

for good in (A27_IMG, A27_PATCH, A15_RESTORE, STOCK, 'Invoke-A27',
             'fastboot-log-a27.txt', 'attempt27-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
