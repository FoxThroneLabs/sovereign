#!/usr/bin/env python3
"""Generate attempt38-flash.ps1 from the proven attempt37-flash.ps1
(extracted from the delivered attempt37-package.zip) by mechanical
string swaps. The image hash is interpolated from the built artifact
itself - never hand-typed (standing rule, 2026-10-24). Output is
ASCII-only text with a UTF-8 BOM (standing rule, 2026-10-28) and
$ErrorActionPreference = "Continue" throughout (standing rule,
2026-10-28)."""
import hashlib, pathlib, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt38_vendor.img"
img_hash = hashlib.sha256(IMG.read_bytes()).hexdigest()
img_size = IMG.stat().st_size
print(f"image: {img_size} bytes sha256 {img_hash}")
assert img_size == 823058432

z = zipfile.ZipFile(pathlib.Path.home() / "workspace/your_files/attempt37-package.zip")
raw = z.read("attempt37-flash.ps1")
assert raw[:3] == b"\xef\xbb\xbf", "a37 script must carry the BOM"
text = raw[3:].decode("ascii")

HDR_OLD = """# Sovereign - Attempt 37 flash script (Stage A.19: the am runtime stage)
# Attempt 37 = attempt 37 (Stage A.18) + exactly one change:
# the SELinux policy gains Stage A.19 - the am runtime stage:
# system_file { map } widened in, plus the binder_call posture
# (binder call/transfer both ways, fd use) toward system_server
# and servicemanager, templated on shell's proven am posture.
# Built ahead of the attempt-36 verdict under the pipeline order."""
HDR_NEW = """# Sovereign - Attempt 38 flash script (Stage A.20: opening /dev/binder)
# Attempt 38 = attempt 37 (Stage A.19) + exactly one change:
# the SELinux policy gains Stage A.20 - one entry, sovereignd
# { ioctl read write open map } on binder_device chr_file, the
# binder_use core set for opening /dev/binder, named verbatim by
# the attempt-37 wake verdict (am spawned and loaded, then died
# at binder init: '/dev/binder' could not be opened, Error 13)."""
assert text.count(HDR_OLD) == 1
text = text.replace(HDR_OLD, HDR_NEW)

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: found {n} (need {expect})"
    text = text.replace(old, new)
    print(f"ok {tag}")

swap('sovereign_attempt37_vendor.img', 'sovereign_attempt38_vendor.img', "img name", expect=2)
swap('$imgHash = "a4508e9fd90d9671981b7db860aef1d3f1f50014405842397d5ee02ae030865c"',
     f'$imgHash = "{img_hash}"', "img hash interpolated")
swap('Write-Host "Attempt 37 image verified (size + SHA-256)."',
     'Write-Host "Attempt 38 image verified (size + SHA-256)."', "verify line")
swap('attempt37-getvar-', 'attempt38-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 37."\nWrite-Host "Next: run the probe once to park a request (Sovereign closed), watch for the prompt, then send Anon a support bundle."',
     'Write-Host "Boot completed on attempt 38."\nWrite-Host "Next: run the probe once to park a request (Sovereign closed) - with A.20 the grant prompt should pop on its own now. Then send Anon a support bundle either way."', "final lines")

# Standing-rule gates on the generated script itself.
assert '$ErrorActionPreference = "Continue"' in text
assert "Stop" not in text.split("$ErrorActionPreference")[1].split("\n")[0]
assert text.isascii(), "script must be ASCII-only"
assert "YOUR_DEVICE_SERIAL" in text, "serial gate"
assert "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169" in text, "restore hash gate"
assert "is-userspace" in text, "fastbootd poll"
assert "getvar all" in text, "getvar capture"

out = WS / "test-images/attempt38-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + text.encode("ascii"))
print(f"wrote {out} {out.stat().st_size} bytes sha256 {hashlib.sha256(out.read_bytes()).hexdigest()}")
