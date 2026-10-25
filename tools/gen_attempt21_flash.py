#!/usr/bin/env python3
"""Generate attempt21-flash.txt from the verified attempt20-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a20 generators. Attempt 21 = attempt 20 + Stage A.5: NO new
avtab entries (nel stays 62,390) - three permission bits merged into two
existing Leg A rules. Attempt 20's evidence: the daemon alive, and the
shim install's WRITE finally landed - /data/local/tmp/.su.installing sat
on the phone at full size (397,984 B) but mode 0600 under its temp name,
and bugreport-a20 named the two denials verbatim: { setattr } on the file
(the chmod) and { remove_name } on the directory (the daemon could not
even clean up its own failed temp file). A pre-build falsification gate
dumped the live Leg A grants from the A.4 policy and confirmed the
diagnosis from the rulebook itself: the file rule held only
{ write create getattr open } and the dir rule { write getattr add_name
search }. A.5 merges in file { setattr rename } and dir { remove_name } -
rename being the exact remaining check of rename(2), the install's final
step. Everything else is byte-identical to 20.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt20-flash.txt"
DST = WS / "test-images/attempt21-flash.txt"

A21_IMG = "A02A79375EF6698B0D19853D97F881EDD6CB00FBE084350ECF0D14A449E3959F"
A21_PATCH = "249F1D06EC223BE4812C5002AC9BE14818994980F5008E48EDF1D579F42F3A08"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 21 flash script (Stage A.5: chmod + rename bits for the install)
# Attempt 21 = attempt 20 + three permission bits merged into two
# existing rules (no new entries; still 62,390). Attempt 20 proved the
# daemon alive AND its write landed: .su.installing reached the phone at
# full size but sat at mode 0600 under its temp name, and its bugreport
# named the blockers verbatim - { setattr } on the file (the chmod step)
# and { remove_name } on the directory (the daemon could not even delete
# its own failed temp file). A pre-build gate then dumped the live Leg A
# grants from the shipped policy itself and confirmed it: the file rule
# held only { write create getattr open }, the dir rule { write getattr
# add_name search }. Stage A.5 merges file { setattr rename } and dir
# { remove_name } into those rules - rename being the exact last check
# of rename(2), the install's final step. Everything else is
# byte-identical to 20. If the install now completes, this script's su
# check is the first live test of the full step-3 chain.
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

rep('function Invoke-A20 {', 'function Invoke-A21 {', 1)
rep('\nInvoke-A20', '\nInvoke-A21', 1)
rep('$wantA20 = "8DE7ADC9725C63DFEFCC7710768B175CFF2C7DD05ADF250000E42F325C4340A6"',
    f'$wantA21 = "{A21_IMG}"', 1)
rep('$wantPatch = "5DBF08B15B3FD0E7715BB2684DE82E691DB54FA9E53F5C44C5AFBACE811C0D1F"',
    f'$wantPatch = "{A21_PATCH}"', 1)
rep('$wantA20', '$wantA21', 2)
rep('$a20', '$a21', 7)
rep('attempt20-vendor.patch', 'attempt21-vendor.patch', 6)
rep('vendor_a20.img', 'vendor_a21.img', 1)
rep('fastboot-log-a20.txt', 'fastboot-log-a21.txt', 3)
rep('Wait-Boot "attempt 20"', 'Wait-Boot "attempt 21"', 1)
rep('Flashing attempt 20 vendor...', 'Flashing attempt 21 vendor...', 1)
rep('Attempt 20 did not boot', 'Attempt 21 did not boot', 1)
rep('Attempt 20 booted. Running', 'Attempt 21 booted. Running', 1)
rep('ATTEMPT 20 BOOTED + SU ANSWERS', 'ATTEMPT 21 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 20 BOOTED but SU FAILED', 'ATTEMPT 21 BOOTED but SU FAILED', 1)
rep('If the attempt-20 boot fails', 'If the attempt-21 boot fails', 1)

for bad in ('$wantA20', '$a20', 'Invoke-A20', 'attempt20-vendor', 'a20.txt',
            '8DE7ADC9', '5DBF08B1', 'vendor_a20'):
    assert bad not in text, f"residual token: {bad}"
for good in (A21_IMG, A21_PATCH, A15_RESTORE, STOCK, 'Invoke-A21',
             'fastboot-log-a21.txt', 'attempt21-vendor.patch'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
