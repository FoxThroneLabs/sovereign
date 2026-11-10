#!/usr/bin/env python3
"""Generate attempt29-flash.txt from the verified attempt28-flash.txt.

Authored by Anon with the same asserted, counted-replacement discipline
as the a17-a28 generators. Attempt 29 = attempt 28 + daemon v0.5.4
ONLY (the ABX app-uid resolver). Attempt 28 booted on Stage A.12 and
the app door opened - Home read SOVEREINED (2026-10-26 14:52) - but
the authenticated half refused every session: daemon.log repeated
"app-uid unresolved" and "connection denied: uid=10460
(root-or-shell-only)", leaving the exec path ROOT: DENIED. The cause
was byte-proven on the phone: /data/system/packages.xml begins
41 42 58 00 - "ABX\\0", Android Binary XML - and the daemon's Stage
3.3 resolver read the registry as text (fs::read_to_string + XML
text parse), a format Android has not written since Android 12.
The alternate sources are walled from the sovereignd domain
(packages.list carries its own file type with no grant; the `cmd`
binary cannot execute there), so v0.5.4 teaches the resolver the
real format: bytes in, ABX-magic dispatch to a bounds-checked
event-stream parser built against AOSP's BinaryXmlSerializer
(userId arrives as an integer-typed attribute), the text parser
kept as fallback. 50 daemon tests green. The policy stays Stage
A.12 BYTE-IDENTICAL (pinned b60055b4...), the shim stays sushim
0.1.1; the image changes only in the daemon binary it carries
(609,688 B, sha 284296b5...). Script changes vs a28: names/hashes/
header + verdict wording (the script-side verdict stays su uid=0 +
context; the REAL a29 verdict is in the app: Home reads SOVEREINED,
the line under it reads GRANTED, and daemon.log gains
"app-uid resolved=10460" / auth-ok lines for the app's own uid).
The restore target STAYS attempt 15, as in every generator since
a16. The a29 image/patch hashes are computed from the built
artifacts at generation time, never hand-typed; the a28/a15/stock
values are read out of the a28 script itself and cross-checked
against the recorded constants.
"""
import hashlib
import pathlib
import re

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt28-flash.txt"
DST = WS / "test-images/attempt29-flash.txt"
IMG = WS / "test-images/sovereign_attempt29_vendor.img"
PATCH = WS / "test-images/attempt29-vendor.patch"

A29_IMG = hashlib.sha256(IMG.read_bytes()).hexdigest().upper()
A29_PATCH = hashlib.sha256(PATCH.read_bytes()).hexdigest().upper()

src_text = SRC.read_text()


def extract(var):
    m = re.search(rf'\${var} = "([0-9A-F]{{64}})"', src_text)
    assert m, f"{var} assignment not found in {SRC}"
    return m.group(1)


A28_IMG = extract("wantA28")
A28_PATCH = extract("wantPatch")
A15_RESTORE = extract("wantA15")
STOCK = extract("wantStock")
# Cross-check the extracted carry-overs against the recorded values.
assert A28_IMG == "C50642B765CA9E1E573C0EE17DDE937D97B9D09CEF2A57FA3A51BBEFCCA85966", A28_IMG
assert A28_PATCH == "6F251E8AD8ED9E5055912914828FED50D73ED289290A186D69C15D89B4F435FE", A28_PATCH
assert A15_RESTORE == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_RESTORE
assert STOCK == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK

HEADER = """# Sovereign - Attempt 29 flash script (daemon v0.5.4: the ABX app-uid resolver)
# Attempt 28 landed Stage A.12 and the app door OPENED -
# Home read SOVEREINED on 2026-10-26 - but the
# authenticated half still refused every session:
# daemon.log repeated "app-uid unresolved" and
# "connection denied: uid=10460 (root-or-shell-only)",
# so the exec line stayed ROOT: DENIED. The cause was
# read off the phone in hex: /data/system/packages.xml
# begins 41 42 58 00 - "ABX\\0", Android Binary XML -
# and the daemon's Stage 3.3 resolver read the registry
# as TEXT, a format Android has not written since
# Android 12. Daemon v0.5.4 reads the file as bytes and
# parses the ABX event stream (AOSP BinaryXmlSerializer
# format; userId is an integer-typed attribute), the
# text parser kept as fallback. The policy is Stage
# A.12 BYTE-IDENTICAL (b60055b4...), the shim is
# unchanged; only the daemon binary differs (609,688
# bytes, sha 284296b5...). The script verdict below
# stays the su check (boot health); the REAL attempt-29
# verdict is in the app afterwards: Home reads
# SOVEREINED, the line under it reads GRANTED, and
# daemon.log gains "app-uid resolved" lines for the
# app's own uid.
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

# --- Structural verdict changes first (still in a28 wording) ---
rep('''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 28 BOOTED + SU ANSWERS + CONTEXT VISIBLE - Stage A.12 policy is in. NOW OPEN THE APP: Home should read SOVEREINED (the app door verdict). su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 28 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected on the finished policy. su output verbatim: $suOut"
    } else {''',
    '''    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 29 BOOTED + SU ANSWERS + CONTEXT VISIBLE - daemon v0.5.4 (ABX resolver) is in. NOW OPEN THE APP: Home should read SOVEREINED with the exec line GRANTED (the step-4 verdict). su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 29 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected with the ABX daemon. su output verbatim: $suOut"
    } else {''', 1)

rep('Write-Host "Attempt 28 booted. Running the su verdict check: su -c id (stdin from /dev/null)"',
    'Write-Host "Attempt 29 booted. Running the su verdict check: su -c id (stdin from /dev/null)"', 1)

# --- Generic renames a28 -> a29 ---
rep('function Invoke-A28 {', 'function Invoke-A29 {', 1)
rep('\nInvoke-A28', '\nInvoke-A29', 1)
rep(f'$wantA28 = "{A28_IMG}"',
    f'$wantA29 = "{A29_IMG}"', 1)
rep(f'$wantPatch = "{A28_PATCH}"',
    f'$wantPatch = "{A29_PATCH}"', 1)
rep('$wantA28', '$wantA29', 2)
rep('$a28', '$a29', 7)
rep('attempt28-vendor.patch', 'attempt29-vendor.patch', 6)
rep('vendor_a28.img', 'vendor_a29.img', 1)
rep('fastboot-log-a28.txt', 'fastboot-log-a29.txt', 3)
rep('Wait-Boot "attempt 28"', 'Wait-Boot "attempt 29"', 1)
rep('Flashing attempt 28 vendor...', 'Flashing attempt 29 vendor...', 1)
rep('Attempt 28 did not boot', 'Attempt 29 did not boot', 1)
rep('ATTEMPT 28 BOOTED but SU FAILED', 'ATTEMPT 29 BOOTED but SU FAILED', 1)
rep('If the attempt-28 boot fails', 'If the attempt-29 boot fails', 1)

for bad in ('$wantA28', '$a28', 'Invoke-A28', 'attempt28-vendor', 'a28.txt',
            'C50642B7', '6F251E8A', 'vendor_a28',
            'Attempt 28', 'ATTEMPT 28', 'attempt 28', 'attempt-28',
            'Stage A.12'):
    assert bad not in text, f"residual token in body: {bad}"

# The restore target stays attempt 15.
assert '$wantA15' in text and 'ATTEMPT 15' in text

text = HEADER + text

for good in (A29_IMG, A29_PATCH, A15_RESTORE, STOCK, 'Invoke-A29',
             'fastboot-log-a29.txt', 'attempt29-vendor.patch',
             'context=u:r:sovereignd:s0',
             '"/data/local/tmp/su -c id < /dev/null"'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
