#!/usr/bin/env python3
"""Derive attempt 40's build + flash-generator scripts from attempt
39's, mechanically. Policy hash interpolated from the built stageA21
file itself - never hand-typed (standing rule, 2026-10-24)."""
import hashlib, pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
pol_sha = hashlib.sha256((WS/"policypatch/out/precompiled_sepolicy.stageA21").read_bytes()).hexdigest()
print("stageA21 policy sha256:", pol_sha)

src = (WS/"tools/build_attempt39.py").read_text()
old_doc = src[:src.index('"""\n', src.index('"""')+3)+4]
new_doc = '''"""Attempt 40: attempt 39's image with exactly one
payload swapped - the SELinux policy moves Stage
A.20 -> Stage A.21, the `cmd` startup posture
(allow sovereignd sovereignd:unix_dgram_socket
{ create } and allow sovereignd
servicemanager_prop:file { getattr read open }),
named by the 4,914 sovereignd AVC denials in the
founder-captured bugreport of 2026-10-30 19:48.
The daemon (v0.7.0, Module Engine) and the shim
are byte-identical to attempt 39. Payload hashes
are COMPUTED from the files at build time and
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
swap("sovereign_attempt39_vendor.img", "sovereign_attempt40_vendor.img", "OUT name")
swap("attempt39-vendor.patch", "attempt40-vendor.patch", "PATCH_OUT name")
swap("precompiled_sepolicy.stageA20", "precompiled_sepolicy.stageA21", "POLICY path")
swap("# Ground truth for the three payloads: the Stage A.20 policy\n# (this attempt's one change), the v0.6.1 daemon and the\n# v0.5.4-era shim (both byte-identical to attempt 37's).",
     "# Ground truth for the three payloads: the Stage A.21 policy\n# (this attempt's one change), the v0.7.0 daemon and the\n# shim (both byte-identical to attempt 39's).", "ground-truth comment")
swap('POLICY_SHA_PINNED = "998688482e1e79db992f3da087b2fcfb86ed816325d02f97968c12f9c09bf579"',
     f'POLICY_SHA_PINNED = "{pol_sha}"', "policy pin interpolated")
swap("attempt 39 (Track V", "attempt 40 (Track V", "rc label")
n = out.count(".scratch-a39"); out = out.replace(".scratch-a39", ".scratch-a40"); print(f"ok scratch rename x{n}")
assert n >= 5
swap("must hash to the Stage A.20 file", "must hash to the Stage A.21 file", "gate comment")
swap('print("attempt39 vendor:"', 'print("attempt40 vendor:"', "final print")
p = WS/"tools/build_attempt40.py"; p.write_text(out); print("wrote", p)

g = (WS/"tools/gen_attempt39_flash.py").read_text()
def gswap(old, new, tag, expect=1):
    global g
    n = g.count(old)
    assert n == expect, f"gen {tag}: found {n} (need {expect})"
    g = g.replace(old, new)
    print("ok gen", tag)
gswap('"""Generate attempt39-flash.ps1 from the proven attempt38-flash.ps1\n(extracted from the delivered attempt38-package.zip) by mechanical',
      '"""Generate attempt40-flash.ps1 from the proven attempt39-flash.ps1\n(extracted from the delivered attempt39-package.zip) by mechanical', "gen docstring")
gswap('sovereign_attempt39_vendor.img', 'sovereign_attempt40_vendor.img', "IMG path")
gswap('attempt38-package.zip', 'attempt39-package.zip', "source zip")
gswap('z.read("attempt38-flash.ps1")', 'z.read("attempt39-flash.ps1")', "source script")
gswap('"a38 script must carry the BOM"', '"a39 script must carry the BOM"', "bom assert")
gswap('lines[0].startswith("# Sovereign - Attempt 38 flash script")', 'lines[0].startswith("# Sovereign - Attempt 39 flash script")', "title assert")
gswap('lines[0] = "# Sovereign - Attempt 39 flash script (Module Engine daemon)"',
      'lines[0] = "# Sovereign - Attempt 40 flash script (Stage A.21 - cmd startup posture)"', "title new")
gswap("swap('sovereign_attempt38_vendor.img', 'sovereign_attempt39_vendor.img', \"img name\", expect=2)",
      "swap('sovereign_attempt39_vendor.img', 'sovereign_attempt40_vendor.img', \"img name\", expect=2)", "img name swap")
# old-hash literal: replace with a computed lookup of the attempt-39 image
old39 = hashlib.sha256((WS/"test-images/sovereign_attempt39_vendor.img").read_bytes()).hexdigest()
assert f'$imgHash = "{old39}"' in g, "a39 img hash literal not found in gen39"
g = g.replace(f'$imgHash = "{old39}"', '$imgHash = "ATTEMPT39_IMG_HASH"').replace("ATTEMPT39_IMG_HASH", old39)
print("ok gen img hash literal (a39 -> stays as the match target)")
gswap('Write-Host "Attempt 38 image verified (size + SHA-256)."', 'Write-Host "Attempt 39 image verified (size + SHA-256)."', "verify old")
gswap('\'Write-Host "Attempt 39 image verified (size + SHA-256)."\'', '\'Write-Host "Attempt 40 image verified (size + SHA-256)."\'', "verify new")
gswap("swap('attempt38-getvar-', 'attempt39-getvar-', \"getvar log name\")", "swap('attempt39-getvar-', 'attempt40-getvar-', \"getvar log name\")", "getvar swap")
gswap('Write-Host "Boot completed on attempt 38."', 'Write-Host "Boot completed on attempt 39."', "boot old")
gswap('\'Write-Host "Boot completed on attempt 39."\'', '\'Write-Host "Boot completed on attempt 40."\'', "boot new")
gswap('WS / "test-images/attempt39-flash.ps1"', 'WS / "test-images/attempt40-flash.ps1"', "gen out path")
p2 = WS/"tools/gen_attempt40_flash.py"; p2.write_text(g); print("wrote", p2)
