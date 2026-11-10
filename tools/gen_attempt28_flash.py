#!/usr/bin/env python3
"""Generate attempt28-flash.txt from the verified attempt27-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a27 generators. Attempt 28 = attempt 27 + Stage A.12 ONLY.
A.12 is named by the on-device failure of the shipped A.11 policy
(2026-10-26): the app's knock, rebuilt end to end and freed of the
v4.1 soTimeout-before-connect bug, reached connect and died with
EACCES - "io: Permission denied" in the SovereignSu logcat - while
daemon.log showed the connection never arrived. The A.11 blob was
then exonerated: regenerated locally it reproduces its pinned hash
(08ca2551...) byte-exactly, avtab allow and attribute-map edit both
present. The refusal lives in the one place A.11 never touched: the
unix_stream_socket connectto constraint, whose two NAMES type sets
are the mlstrustedsubject expansion FROZEN into the class datum at
stock compile time (65 types; shell in, sovereignd out) - and
constraint evaluation reads those stored sets directly, never the
type-attribute map. A.12 sets the sovereignd bit in both NAMES sets
of that one node: policy 1,154,996 B (+24 over A.11 - the gained
bit's ebitmap node was new to both sets), avtab byte-identical
(62,398 entries), SHA-256 b60055b4... Verify check (g) pins
A.12 = A.11 + this one edit structurally. Daemon v0.5.3 and shim
0.1.1 byte-unchanged. Script changes vs a27: names/hashes/header +
verdict wording (the script-side verdict stays su uid=0 + context;
the REAL a28 verdict is in the app: Home reads SOVEREINED and
daemon.log gains app-uid lines). The restore target STAYS attempt
15, as in every generator since a16. The a28 image/patch hashes
are computed from the built artifacts at generation time, never
hand-typed; the a27/a15/stock values are read out of the a27
script itself and cross-checked against the recorded constants.
"""
import hashlib
import pathlib
import re

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt27-flash.txt"
DST = WS / "test-images/attempt28-flash.txt"
IMG = WS / "test-images/sovereign_attempt28_vendor.img"
PATCH = WS / "test-images/attempt28-vendor.patch"

A28_IMG = hashlib.sha256(IMG.read_bytes()).hexdigest().upper()
A28_PATCH = hashlib.sha256(PATCH.read_bytes()).hexdigest().upper()

src_text = SRC.read_text()


def extract(var):
    m = re.search(rf'\${var} = "([0-9A-F]{{64}})"', src_text)
    assert m, f"{var} assignment not found in {SRC}"
    return m.group(1)


A27_IMG = extract("wantA27")
A27_PATCH = extract("wantPatch")
A15_RESTORE = extract("wantA15")
STOCK = extract("wantStock")
# Cross-check the extracted carry-overs against the recorded values.
assert A27_IMG == "4824E753B3DFB116084D2D5C06F6AF7AB0CEA32D5B7FC1016BD3A5E885B20260", A27_IMG
assert A27_PATCH == "7967CDC4736D2D4E66907457DA8182F144A2B57A75A6D7D7A954E84DA215BC2D", A27_PATCH
assert A15_RESTORE == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_RESTORE
assert STOCK == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK

HEADER = """# Sovereign - Attempt 28 flash script (Stage A.12: sovereignd joins the connectto constraint's trusted set)
# Attempt 27 landed Stage A.11 and the daemon side stayed
# proven end to end, but the APP still could not knock: on
# 2026-10-26 the rebuilt app chain (RootProviders v4,
# RootShell graduated, SovereignSu v4.1) reached connect
# and died with "io: Permission denied", and daemon.log
# showed the connection never arrived. The A.11 blob was
# exonerated byte-for-byte - regenerated locally, hash
# 08ca2551... exact, its avtab allow (datum 0x00200000)
# and its mlstrustedsubject map edit both present. The
# real gate was dumped from the binary itself with
# policypatch's constraints subcommand: the
# unix_stream_socket connectto constraint is (level-eq)
# OR (t1 in NAMES) OR (t2 in NAMES), and both NAMES sets
# are the mlstrustedsubject expansion FROZEN at stock
# compile time - 65 types, shell among them, sovereignd
# not - and constraint evaluation reads those stored
# sets, never the type-attribute map A.11 edited. Stage
# A.12 edits that node itself: both NAMES sets gain
# exactly the sovereignd bit (policy 1,154,996 bytes,
# +24 over A.11; avtab byte-identical, 62,398 entries;
# verify check (g) pins A.12 = A.11 + this one edit).
# Daemon v0.5.3 and the shim are byte-unchanged. The
# script verdict below stays the su check (boot health);
# the REAL attempt-28 verdict is in the app afterwards:
# Home reads SOVEREINED and daemon.log gains app-uid
# resolved / auth ok lines for the app.
"""

text = src_text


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

# --- Structural verdict changes first (still in a27 wording) ---
rep('''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 27 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.11 policy is in. NOW OPEN THE APP: Home should read SOVEREINED (the app door verdict). su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 27 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the finished policy. su output verbatim: $suOut"
    } else {''',
    '''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 28 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.12 policy is in. NOW OPEN THE APP: Home should read SOVEREINED (the app door verdict). su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 28 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the finished policy. su output verbatim: $suOut"
    } else {''', 1)

rep('Write-Host "Attempt 27 booted. Running the su verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 28 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a27 -> a28 ---
rep('function Invoke-A27 {', 'function Invoke-A28 {', 1)
rep('\nInvoke-A27', '\nInvoke-A28', 1)
rep(f'$wantA27 = "{A27_IMG}"',
    f'$wantA28 = "{A28_IMG}"', 1)
rep(f'$wantPatch = "{A27_PATCH}"',
    f'$wantPatch = "{A28_PATCH}"', 1)
rep('$wantA27', '$wantA28', 2)
rep('$a27', '$a28', 7)
rep('attempt27-vendor.patch', 'attempt28-vendor.patch', 6)
rep('vendor_a27.img', 'vendor_a28.img', 1)
rep('fastboot-log-a27.txt', 'fastboot-log-a28.txt', 3)
rep('Wait-Boot "attempt 27"', 'Wait-Boot "attempt 28"', 1)
rep('Flashing attempt 27 vendor...', 'Flashing attempt 28 vendor...', 1)
rep('Attempt 27 did not boot', 'Attempt 28 did not boot', 1)
rep('ATTEMPT 27 BOOTED but SU FAILED', 'ATTEMPT 28 BOOTED but SU FAILED', 1)
rep('If the attempt-27 boot fails', 'If the attempt-28 boot fails', 1)

for bad in ('$wantA27', '$a27', 'Invoke-A27', 'attempt27-vendor', 'a27.txt',
            '4824E753', '7967CDC4', 'vendor_a27',
            'Attempt 27', 'ATTEMPT 27', 'attempt 27', 'attempt-27',
            'Stage A.11'):
    assert bad not in text, f"residual token in body: {bad}"

# The restore target stays attempt 15.
assert '$wantA15' in text and 'ATTEMPT 15' in text

text = HEADER + text

for good in (A28_IMG, A28_PATCH, A15_RESTORE, STOCK, 'Invoke-A28',
             'fastboot-log-a28.txt', 'attempt28-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
