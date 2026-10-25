#!/usr/bin/env python3
"""Generate attempt20-flash.txt from the verified attempt19-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a19 generators. Attempt 20 = attempt 19 + Stage A.4: exactly
ONE new avtab entry, allow sovereignd self:capability { dac_override
dac_read_search } (datum 0x00000006, nel 62,390). Attempt 19 was the
breakthrough: the daemon started once, never exited, init reported it
[running], the founder's pidof read 1134 live - and the entire bugreport
held exactly TWO sovereign denials, both dac_override on the daemon's own
capability class. The daemon is uid 0, but SELinux had not granted root's
file-access override, so the shim install died with EACCES at its first
write into shell-owned /data/local/tmp (no file, no partial residue; the
Leg A file-class rules all passed - zero file AVCs). A.4 grants the two
DAC-family bits and nothing else; every other capability stays out until
a log names it. Everything else is byte-identical to 19.
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt19-flash.txt"
DST = WS / "test-images/attempt20-flash.txt"

A20_IMG = "8DE7ADC9725C63DFEFCC7710768B175CFF2C7DD05ADF250000E42F325C4340A6"
A20_PATCH = "5DBF08B15B3FD0E7715BB2684DE82E691DB54FA9E53F5C44C5AFBACe811C0D1F"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

A20_PATCH = A20_PATCH.upper()

HEADER = """# Sovereign - Attempt 20 flash script (Stage A.4: the DAC capability grant)
# Attempt 20 = attempt 19 + exactly ONE new policy rule. Attempt 19 was
# the breakthrough: sovereignd started ONCE, never exited, init reported
# it [running], and a live pidof read 1134 - the daemon finally stands in
# its own domain. Its whole bugreport held exactly TWO sovereign denials,
# both dac_override on its own capability class: the daemon runs as uid
# 0, but SELinux had not granted root's file-access override, so the shim
# install died at its first write into the shell-owned /data/local/tmp
# (no file, no partial residue - and the Leg A file rules all passed).
# Stage A.4 adds the single rule allow sovereignd self:capability
# { dac_override dac_read_search } (datum composed from the stock
# rulebook's own tables, verified duplicate-free on the policy extracted
# back out of this image; 62,390 entries). No other capability bits.
# Everything else is byte-identical to 19: dir label, socket grant,
# process family, daemon v0.5.2, shim, token. If the install now lands,
# this script's su check is the first live test of the full chain.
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

rep('function Invoke-A19 {', 'function Invoke-A20 {', 1)
rep('\nInvoke-A19', '\nInvoke-A20', 1)
rep('$wantA19 = "EB8E1C4AD4AAF7B7D1B50B00F28741BC7AD77A95671DA2E5D3148D37A3E2FB68"',
    f'$wantA20 = "{A20_IMG}"', 1)
rep('$wantPatch = "9868C1D9D25EE4FAFD8694CE62D11F2DF83E6668EAF9135AEE706FBA3ED21647"',
    f'$wantPatch = "{A20_PATCH}"', 1)
rep('$wantA19', '$wantA20', 2)
rep('$a19', '$a20', 7)
rep('attempt19-vendor.patch', 'attempt20-vendor.patch', 6)
rep('vendor_a19.img', 'vendor_a20.img', 1)
rep('fastboot-log-a19.txt', 'fastboot-log-a20.txt', 3)
rep('Wait-Boot "attempt 19"', 'Wait-Boot "attempt 20"', 1)
rep('Flashing attempt 19 vendor...', 'Flashing attempt 20 vendor...', 1)
rep('Attempt 19 did not boot', 'Attempt 20 did not boot', 1)
rep('Attempt 19 booted. Running', 'Attempt 20 booted. Running', 1)
rep('ATTEMPT 19 BOOTED + SU ANSWERS', 'ATTEMPT 20 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 19 BOOTED but SU FAILED', 'ATTEMPT 20 BOOTED but SU FAILED', 1)
rep('If the attempt-19 boot fails', 'If the attempt-20 boot fails', 1)

for bad in ('$wantA19', '$a19', 'Invoke-A19', 'attempt19-vendor', 'a19.txt',
            'EB8E1C4A', '9868C1D9', 'vendor_a19'):
    assert bad not in text, f"residual token: {bad}"
for good in (A20_IMG, A20_PATCH, A15_RESTORE, STOCK, 'Invoke-A20',
             'fastboot-log-a20.txt', 'attempt20-vendor.patch'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
