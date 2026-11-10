#!/usr/bin/env python3
"""Generate attempt19-flash.txt from the verified attempt18-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline as
the a17/a18 generators. Attempt 19 = attempt 18 + Stage A.3: exactly ONE
new avtab entry, allow sovereignd self:process { fork sigchld sigkill
sigstop signull signal getsched setsched getsession getpgid setpgid getcap
setcap getattr setexec setfscreate setrlimit } (datum 0x00277F7D, nel
62,389). Attempt 18 booted and cleared the socket wall (zero socket AVCs)
but sovereignd segfaulted 52 times in 52 starts; the only denials in its
bugreport were { fork } (x158) and { signal } (x316) on self:process -
sovereignd is a bare type that never inherited a daemon's base self-rights.
A first wider closure (mirror all of vold's self rules) was rejected at
Anon's sanity gate: 14 classes including vold's full capability set and a
lockdown grant, none of them named by any log. A.3 grants exactly the
process family the evidence named. Everything else is byte-identical to
18 (dir stamp, self-socket grant, daemon v0.5.2, shim, token).
"""
import hashlib
import pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt18-flash.txt"
DST = WS / "test-images/attempt19-flash.txt"

A19_IMG = "EB8E1C4AD4AAF7B7D1B50B00F28741BC7AD77A95671DA2E5D3148D37A3E2FB68"
A19_PATCH = "9868C1D9D25EE4FAFD8694CE62D11F2DF83E6668EAF9135AEE706FBA3ED21647"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 19 flash script (Stage A.3: daemon base self-rights, process class)
# Attempt 19 = attempt 18 + exactly ONE new policy rule. Attempt 18 BOOTED
# and cleared the socket wall completely (zero socket denials), but
# sovereignd segfaulted on every start (52 starts, 52 SIGSEGVs): the only
# denials in its bugreport were { fork } (158x) and { signal } (316x) on
# the daemon's OWN process - sovereignd was created as a bare type and
# never inherited the base self-rights every Android daemon domain is
# born with. Stage A.3 adds the single rule allow sovereignd self:process
# { fork sigchld sigkill sigstop signull signal + the scheduler/session/
# capability-query family } (datum composed from the stock rulebook's own
# tables, verified duplicate-free on the policy extracted back out of
# this image; 62,389 entries). A wider vold-mirror was built, measured,
# and REJECTED before shipping: it smuggled in vold's full capability set
# and a lockdown grant that no log ever named. Everything else is
# byte-identical to 18: dir label, self-socket grant, daemon v0.5.2,
# shim, token. The shim install (Leg A) is still untested - it lives
# downstream of the thread creation this attempt unblocks.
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

rep('function Invoke-A18 {', 'function Invoke-A19 {', 1)
rep('\nInvoke-A18', '\nInvoke-A19', 1)
rep('$wantA18 = "09B7CE03922F2FCAA1D666B1FF696DFA6A08C34980492A2A4003254996A22DA9"',
    f'$wantA19 = "{A19_IMG}"', 1)
rep('$wantPatch = "60B951A5A412851D217EA1E4961370E4D62D2BC59ADD523C2C8E2CB317036132"',
    f'$wantPatch = "{A19_PATCH}"', 1)
rep('$wantA18', '$wantA19', 2)
rep('$a18', '$a19', 7)
rep('attempt18-vendor.patch', 'attempt19-vendor.patch', 6)
rep('vendor_a18.img', 'vendor_a19.img', 1)
rep('fastboot-log-a18.txt', 'fastboot-log-a19.txt', 3)
rep('Wait-Boot "attempt 18"', 'Wait-Boot "attempt 19"', 1)
rep('Flashing attempt 18 vendor...', 'Flashing attempt 19 vendor...', 1)
rep('Attempt 18 did not boot', 'Attempt 19 did not boot', 1)
rep('Attempt 18 booted. Running', 'Attempt 19 booted. Running', 1)
rep('ATTEMPT 18 BOOTED + SU ANSWERS', 'ATTEMPT 19 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 18 BOOTED but SU FAILED', 'ATTEMPT 19 BOOTED but SU FAILED', 1)
rep('If the attempt-18 boot fails', 'If the attempt-19 boot fails', 1)

for bad in ('$wantA18', '$a18', 'Invoke-A18', 'attempt18-vendor', 'a18.txt',
            '09B7CE03', '60B951A5', 'vendor_a18'):
    assert bad not in text, f"residual token: {bad}"
for good in (A19_IMG, A19_PATCH, A15_RESTORE, STOCK, 'Invoke-A19',
             'fastboot-log-a19.txt', 'attempt19-vendor.patch'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
