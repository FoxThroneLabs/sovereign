#!/usr/bin/env python3
"""Derive attempt 42's build + flash-generator scripts from attempt
41's, mechanically. Attempt 42 is an rc-only change: sovereignd's
service definition gains the capabilities and groups it always
needed (DAC_OVERRIDE DAC_READ_SEARCH SYS_ADMIN; root sdcard_rw
media_rw) - the missing DAC layer under Stage A.22's SELinux
grants, root-caused 2026-10-31 from .scratch rc evidence + zero
AVCs + the module-engine bisect. Policy (Stage A.22), daemon
(v0.7.0) and shim stay byte-identical to attempt 41."""
import hashlib, pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
img41_sha = hashlib.sha256((WS/"test-images/sovereign_attempt41_vendor.img").read_bytes()).hexdigest()
print("attempt41 image sha256:", img41_sha)

src = (WS/"tools/build_attempt41.py").read_text()
old_doc = src[:src.index('"""\n', src.index('"""')+3)+4]
new_doc = '''"""Attempt 42: attempt 41's image with exactly one
payload swapped - sovereignd's init rc. The
service gains "group root sdcard_rw media_rw" and
"capabilities DAC_OVERRIDE DAC_READ_SEARCH
SYS_ADMIN". Root cause (2026-10-31): the rc named
no capabilities, and Android init grants a service
only the capabilities its rc lists - so sovereignd
ran as uid 0 with an empty capability set and plain
DAC closed /data/media to it (media_rw-owned,
mode 0770/2770), silently (DAC denials raise no
AVC). Every staging flow in both the Root App
Store and the module engine died on that wall;
Stage A.22's SELinux grants were necessary but
not sufficient. SYS_ADMIN is for the module
engine's mount(2) calls, which would have failed
the same silent way at the first real module. The
Stage A.22 policy, the daemon (v0.7.0, Module
Engine) and the shim are byte-identical to
attempt 41. Payload hashes are COMPUTED from the
files at build time and asserted against pinned
ground truth - never hand-typed into the image.
Emits the family-format binary patch vs stock and
self-verifies it by re-applying to pristine stock
in memory."""
'''
out = new_doc + src[len(old_doc):]
def swap(old, new, tag, expect=1):
    global out
    n = out.count(old)
    assert n == expect, f"{tag}: found {n} (need {expect})"
    out = out.replace(old, new)
    print("ok", tag)
swap("sovereign_attempt41_vendor.img", "sovereign_attempt42_vendor.img", "OUT name")
swap("attempt41-vendor.patch", "attempt42-vendor.patch", "PATCH_OUT name")
swap("attempt 41 (Track V", "attempt 42 (Track V", "rc header")
swap("""    user root
    group root
    disabled""",
"""    user root
    group root sdcard_rw media_rw
    capabilities DAC_OVERRIDE DAC_READ_SEARCH SYS_ADMIN
    disabled""", "rc capabilities+groups", expect=1)
n = out.count(".scratch-a41"); out = out.replace(".scratch-a41", ".scratch-a42"); print(f"ok scratch rename x{n}")
assert n >= 5
swap('print("attempt41 vendor:"', 'print("attempt42 vendor:"', "final print")
p = WS/"tools/build_attempt42.py"; p.write_text(out); print("wrote", p)

# ---- gen_attempt42_flash.py on the gen-41 pattern (reads the a41 script) ----
gen = '''#!/usr/bin/env python3
"""Generate attempt42-flash.ps1 from the proven attempt41-flash.ps1
(extracted from the delivered attempt41-package.zip) by mechanical
string swaps. The image hash is interpolated from the built
artifact itself - never hand-typed (standing rule, 2026-10-24).
Output is ASCII-only text with a UTF-8 BOM (standing rule,
2026-10-28) and $ErrorActionPreference = "Continue" throughout
(standing rule, 2026-10-28)."""
import hashlib, pathlib, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt42_vendor.img"
img_hash = hashlib.sha256(IMG.read_bytes()).hexdigest()
img_size = IMG.stat().st_size
print(f"image: {img_size} bytes sha256 {img_hash}")
assert img_size == 823058432

z = zipfile.ZipFile(pathlib.Path.home() / "workspace/your_files/attempt41-package.zip")
raw = z.read("attempt41-flash.ps1")
assert raw[:3] == b"\\xef\\xbb\\xbf", "a41 script must carry the BOM"
text = raw[3:].decode("ascii")

lines = text.split("\\n")
assert lines[0].startswith("# Sovereign - Attempt 41 flash script"), lines[0]
lines[0] = "# Sovereign - Attempt 42 flash script (sovereignd rc capabilities - the DAC fix)"
text = "\\n".join(lines)

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: found {n} (need {expect})"
    text = text.replace(old, new)
    print(f"ok {tag}")

swap('sovereign_attempt41_vendor.img', 'sovereign_attempt42_vendor.img', "img name", expect=2)
swap('$imgHash = "ATTEMPT41_IMG_HASH"',
     f'$imgHash = "{img_hash}"', "img hash interpolated")
swap('Write-Host "Attempt 41 image verified (size + SHA-256)."',
     'Write-Host "Attempt 42 image verified (size + SHA-256)."', "verify line")
swap('attempt41-getvar-', 'attempt42-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 41."',
     'Write-Host "Boot completed on attempt 42."', "boot line")

assert '$ErrorActionPreference = "Continue"' in text
assert text.isascii(), "script must be ASCII-only"
assert "YOUR_DEVICE_SERIAL" in text, "serial gate"
assert "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169" in text, "restore hash gate"
assert "is-userspace" in text, "fastbootd poll"
assert "getvar all" in text, "getvar capture"

out = WS / "test-images/attempt42-flash.ps1"
out.write_bytes(b"\\xef\\xbb\\xbf" + text.encode("ascii"))
print(f"wrote {out} {out.stat().st_size} bytes sha256 {hashlib.sha256(out.read_bytes()).hexdigest()}")
'''
gen = gen.replace("ATTEMPT41_IMG_HASH", img41_sha)
p2 = WS/"tools/gen_attempt42_flash.py"; p2.write_text(gen); print("wrote", p2)
