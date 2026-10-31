#!/usr/bin/env python3
"""Generate attempt40-flash.ps1 from the proven attempt39-flash.ps1
(extracted from the delivered attempt39-package.zip) by mechanical
string swaps. The image hash is interpolated from the built
artifact itself - never hand-typed (standing rule, 2026-10-24).
Output is ASCII-only text with a UTF-8 BOM (standing rule,
2026-10-28) and $ErrorActionPreference = "Continue" throughout
(standing rule, 2026-10-28)."""
import hashlib, pathlib, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt40_vendor.img"
img_hash = hashlib.sha256(IMG.read_bytes()).hexdigest()
img_size = IMG.stat().st_size
print(f"image: {img_size} bytes sha256 {img_hash}")
assert img_size == 823058432

z = zipfile.ZipFile(pathlib.Path.home() / "workspace/your_files/attempt39-package.zip")
raw = z.read("attempt39-flash.ps1")
assert raw[:3] == b"\xef\xbb\xbf", "a39 script must carry the BOM"
text = raw[3:].decode("ascii")

# Header block: locate the leading comment lines and replace the
# attempt-38 title line only; the rest of the header names the
# one-change story, so swap its first two lines generically.
lines = text.split("\n")
assert lines[0].startswith("# Sovereign - Attempt 39 flash script"), lines[0]
lines[0] = "# Sovereign - Attempt 40 flash script (Stage A.21 - cmd startup posture)"
text = "\n".join(lines)

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: found {n} (need {expect})"
    text = text.replace(old, new)
    print(f"ok {tag}")

swap('sovereign_attempt39_vendor.img', 'sovereign_attempt40_vendor.img', "img name", expect=2)
swap('$imgHash = "803998743c4f485b62c879f1e33ac069c60bc8188e65b888b72bf0a3b0aa2179"',
     f'$imgHash = "{img_hash}"', "img hash interpolated")
swap('Write-Host "Attempt 39 image verified (size + SHA-256)."',
     'Write-Host "Attempt 40 image verified (size + SHA-256)."', "verify line")
swap('attempt39-getvar-', 'attempt40-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 39."',
     'Write-Host "Boot completed on attempt 40."', "boot line")

# Standing-rule gates on the generated script itself.
assert '$ErrorActionPreference = "Continue"' in text
assert text.isascii(), "script must be ASCII-only"
assert "YOUR_DEVICE_SERIAL" in text, "serial gate"
assert "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169" in text, "restore hash gate"
assert "is-userspace" in text, "fastbootd poll"
assert "getvar all" in text, "getvar capture"

out = WS / "test-images/attempt40-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + text.encode("ascii"))
print(f"wrote {out} {out.stat().st_size} bytes sha256 {hashlib.sha256(out.read_bytes()).hexdigest()}")
