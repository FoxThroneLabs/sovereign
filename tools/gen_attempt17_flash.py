#!/usr/bin/env python3
"""Generate attempt17-flash.txt from the verified attempt16-flash.txt.

Authored by Anon (the a17 build agent's derivation route was blocked, so the
a17 script is produced here by asserted, counted replacements on the a16
script — a file Anon verified line-by-line after the a16 build).

Attempt 17 = attempt 15 + the dir-label fix (proven good in 16) + the FIXED
Stage A.1 policy: attempt 16 appended {noatsecure} as a second avtab entry
under the existing (init, sovereignd, process) key; the kernel rejects
duplicate avtab keys at load, so 16 never booted. The fixed policy merges
noatsecure into the existing datum (0x00580002), avtab nel stays 62,387,
verified duplicate-free by an independent parser on the image-extracted file.
"""
import hashlib
import pathlib
import sys

WS = pathlib.Path("/home/hatch/workspace/sovereign")
SRC = WS / "test-images/attempt16-flash.txt"
DST = WS / "test-images/attempt17-flash.txt"

A17_IMG = "1EA0C64A988492CF0F964954A09349CE332C7BBA2ED20F29BF5372B0C1FDBEC8"
A17_PATCH = "E91C2CD82AE97AB82F23B17C738D63C14467292E370EFE82212E96A655A893E9"
A15_RESTORE = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
STOCK = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"

HEADER = """# Sovereign - Attempt 17 flash script (Stage A.1 FIXED: merged noatsecure + token-dir label)
# Attempt 17 = attempt 15 + the two attempt-16 fixes, with the policy corrected.
# Attempt 16 never booted: its Stage A.1 policy appended allow init
# sovereignd:process { noatsecure } as a SECOND avtab entry under a key Stage A
# already owned, and the kernel refuses to load a policy with duplicate avtab
# keys - no policy, no Android, straight to fastboot. The fixed Stage A.1 in
# this attempt MERGES noatsecure into the existing entry (datum 0x00580002,
# avtab count unchanged at 62,387), verified duplicate-free by an independent
# parser run on the policy extracted back out of this image. The other fix is
# unchanged from 16: the /etc/sovereign directory now carries its
# vendor_configs_file inode label - in 15 it had NO label at all, sovereignd
# was denied entry to its own token directory and exited at its token gate
# (88 starts, 88 exits, status 3). Daemon is still v0.5.2; su shim and token
# are unchanged.
"""

text = SRC.read_text()

def rep(old, new, n):
    global text
    c = text.count(old)
    assert c == n, f"expected {n}x {old!r}, found {c}"
    text = text.replace(old, new)

# --- header: swap the a16 explanation block (up to the NO-DOWNLOAD line) ---
marker = "# THE NO-DOWNLOAD ROUTE"
idx = text.index(marker)
text = HEADER + text[idx:]

# --- code replacements (asserted counts) ---
rep('function Invoke-A16 {', 'function Invoke-A17 {', 1)
rep('\nInvoke-A16', '\nInvoke-A17', 1)
rep('$wantA16 = "0D036601599B1B605D7C7E266E97CEE3B58712D402D369E49DEE11CCAD4E2E06"',
    f'$wantA17 = "{A17_IMG}"', 1)
rep('$wantPatch = "5307F31DFD173335E260086F9485686539A5CABD5BE8056FCCFA60829D316252"',
    f'$wantPatch = "{A17_PATCH}"', 1)
rep('$wantA16', '$wantA17', 2)
rep('$a16', '$a17', 7)
rep('attempt16-vendor.patch', 'attempt17-vendor.patch', 6)
rep('vendor_a16.img', 'vendor_a17.img', 1)
rep('fastboot-log-a16.txt', 'fastboot-log-a17.txt', 3)
rep('Wait-Boot "attempt 16"', 'Wait-Boot "attempt 17"', 1)
rep('Flashing attempt 16 vendor...', 'Flashing attempt 17 vendor...', 1)
rep('Attempt 16 did not boot', 'Attempt 17 did not boot', 1)
rep('Attempt 16 booted. Running', 'Attempt 17 booted. Running', 1)
rep('ATTEMPT 16 BOOTED + SU ANSWERS', 'ATTEMPT 17 BOOTED + SU ANSWERS', 1)
rep('ATTEMPT 16 BOOTED but SU FAILED', 'ATTEMPT 17 BOOTED but SU FAILED', 1)
rep('applies attempt16-vendor.patch', 'applies attempt17-vendor.patch', 0)  # header already rewritten; guard
rep('If the attempt-16 boot fails', 'If the attempt-17 boot fails', 1)

# --- final invariants ---
for bad in ('$a16', 'Invoke-A16', 'attempt16-vendor', 'a16.txt',
            '0D036601', '5307F31D', 'vendor_a16'):
    assert bad not in text, f"residual token: {bad}"
for good in (A17_IMG, A17_PATCH, A15_RESTORE, STOCK, 'Invoke-A17',
             'fastboot-log-a17.txt', 'attempt17-vendor.patch'):
    assert good in text, f"missing token: {good}"

DST.write_text(text)
print("wrote", DST, len(text), "bytes")
print("sha256", hashlib.sha256(text.encode()).hexdigest())
