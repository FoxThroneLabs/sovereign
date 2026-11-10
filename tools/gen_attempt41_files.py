#!/usr/bin/env python3
"""Derive attempt 41's build + flash-generator scripts from attempt
40's, mechanically. Hashes interpolated from the artifacts on disk -
never hand-typed (standing rule, 2026-10-24)."""
import hashlib, pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
pol_sha = hashlib.sha256((WS/"policypatch/out/precompiled_sepolicy.stageA22").read_bytes()).hexdigest()
img40_sha = hashlib.sha256((WS/"test-images/sovereign_attempt40_vendor.img").read_bytes()).hexdigest()
print("stageA22 policy sha256:", pol_sha)
print("attempt40 image sha256:", img40_sha)

# ---- build_attempt41.py from build_attempt40.py ----
src = (WS/"tools/build_attempt40.py").read_text()
old_doc = src[:src.index('"""\n', src.index('"""')+3)+4]
new_doc = '''"""Attempt 41: attempt 39's image with exactly one
payload swapped - the SELinux policy moves Stage
A.21 -> Stage A.22, the shared-storage staging
read (allow sovereignd media_rw_data_file:file
{ getattr read open } and allow sovereignd
media_rw_data_file:dir { search }), named by the
Round 15 verdict test of 2026-10-31 (daemon
twin-path cp exit 1; NO ALLOW query-pinned). The
cumulative policy also carries Stage A.21 (cmd
startup posture) - attempt 40 was built with A.21
only and stayed unflashed, superseded by this
attempt so the flash count holds. The daemon
(v0.7.0, Module Engine) and the shim are
byte-identical to attempt 39. Payload hashes are
COMPUTED from the files at build time and
asserted against pinned ground truth - never
hand-typed into the image. Emits the family-format
binary patch vs stock and self-verifies it by
re-applying to pristine stock in memory."""
'''
out = new_doc + src[len(old_doc):]
def swap(old, new, tag, expect=1):
    global out
    n = out.count(old)
    assert n == expect, f"{tag}: found {n} (need {expect})"
    out = out.replace(old, new)
    print("ok", tag)
swap("sovereign_attempt40_vendor.img", "sovereign_attempt41_vendor.img", "OUT name")
swap("attempt40-vendor.patch", "attempt41-vendor.patch", "PATCH_OUT name")
swap("precompiled_sepolicy.stageA21", "precompiled_sepolicy.stageA22", "POLICY path")
swap("# Ground truth for the three payloads: the Stage A.21 policy\n# (this attempt's one change), the v0.7.0 daemon and the\n# shim (both byte-identical to attempt 39's).",
     "# Ground truth for the three payloads: the Stage A.22 policy\n# (this attempt's one change), the v0.7.0 daemon and the\n# shim (both byte-identical to attempt 39's).", "ground-truth comment")
swap('POLICY_SHA_PINNED = "1e2391bb71a97a4f08b0005d11cc18c49b23ce02818c827a3f2b4b6d9f8775cc"',
     f'POLICY_SHA_PINNED = "{pol_sha}"', "policy pin interpolated")
swap("attempt 40 (Track V", "attempt 41 (Track V", "rc label")
n = out.count(".scratch-a40"); out = out.replace(".scratch-a40", ".scratch-a41"); print(f"ok scratch rename x{n}")
assert n >= 5
swap("must hash to the Stage A.21 file", "must hash to the Stage A.22 file", "gate comment")
swap('print("attempt40 vendor:"', 'print("attempt41 vendor:"', "final print")
p = WS/"tools/build_attempt41.py"; p.write_text(out); print("wrote", p)

# ---- gen_attempt41_flash.py, authored on the gen-39 pattern ----
gen = '''#!/usr/bin/env python3
"""Generate attempt41-flash.ps1 from the proven attempt40-flash.ps1
(extracted from the delivered attempt40-package.zip) by mechanical
string swaps. The image hash is interpolated from the built
artifact itself - never hand-typed (standing rule, 2026-10-24).
Output is ASCII-only text with a UTF-8 BOM (standing rule,
2026-10-28) and $ErrorActionPreference = "Continue" throughout
(standing rule, 2026-10-28)."""
import hashlib, pathlib, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt41_vendor.img"
img_hash = hashlib.sha256(IMG.read_bytes()).hexdigest()
img_size = IMG.stat().st_size
print(f"image: {img_size} bytes sha256 {img_hash}")
assert img_size == 823058432

z = zipfile.ZipFile(pathlib.Path.home() / "workspace/your_files/attempt40-package.zip")
raw = z.read("attempt40-flash.ps1")
assert raw[:3] == b"\\xef\\xbb\\xbf", "a40 script must carry the BOM"
text = raw[3:].decode("ascii")

lines = text.split("\\n")
assert lines[0].startswith("# Sovereign - Attempt 40 flash script"), lines[0]
lines[0] = "# Sovereign - Attempt 41 flash script (Stage A.22 - media staging read)"
text = "\\n".join(lines)

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: found {n} (need {expect})"
    text = text.replace(old, new)
    print(f"ok {tag}")

swap('sovereign_attempt40_vendor.img', 'sovereign_attempt41_vendor.img', "img name", expect=2)
swap('$imgHash = "ATTEMPT40_IMG_HASH"',
     f'$imgHash = "{img_hash}"', "img hash interpolated")
swap('Write-Host "Attempt 40 image verified (size + SHA-256)."',
     'Write-Host "Attempt 41 image verified (size + SHA-256)."', "verify line")
swap('attempt40-getvar-', 'attempt41-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 40."',
     'Write-Host "Boot completed on attempt 41."', "boot line")

assert '$ErrorActionPreference = "Continue"' in text
assert text.isascii(), "script must be ASCII-only"
assert "YOUR_DEVICE_SERIAL" in text, "serial gate"
assert "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169" in text, "restore hash gate"
assert "is-userspace" in text, "fastbootd poll"
assert "getvar all" in text, "getvar capture"

out = WS / "test-images/attempt41-flash.ps1"
out.write_bytes(b"\\xef\\xbb\\xbf" + text.encode("ascii"))
print(f"wrote {out} {out.stat().st_size} bytes sha256 {hashlib.sha256(out.read_bytes()).hexdigest()}")
'''
gen = gen.replace("ATTEMPT40_IMG_HASH", img40_sha)
p2 = WS/"tools/gen_attempt41_flash.py"; p2.write_text(gen); print("wrote", p2)
