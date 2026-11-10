#!/usr/bin/env python3
"""Derive gen_attempt40_flash.py from gen_attempt39_flash.py,
mechanically. The attempt-39 image hash (the match target inside
the delivered attempt39 script) is computed from the artifact on
disk - never hand-typed (standing rule, 2026-10-24)."""
import hashlib, pathlib

WS = pathlib.Path("/home/hatch/workspace/sovereign")
old39 = hashlib.sha256((WS/"test-images/sovereign_attempt39_vendor.img").read_bytes()).hexdigest()
print("attempt39 image sha256 (match target):", old39)

g = (WS/"tools/gen_attempt39_flash.py").read_text()
def gswap(old, new, tag, expect=1):
    global g
    n = g.count(old)
    assert n == expect, f"gen {tag}: found {n} (need {expect})"
    g = g.replace(old, new)
    print("ok", tag)
gswap('Generate attempt39-flash.ps1 from the proven attempt38-flash.ps1\n(extracted from the delivered attempt38-package.zip)',
      'Generate attempt40-flash.ps1 from the proven attempt39-flash.ps1\n(extracted from the delivered attempt39-package.zip)', "docstring")
gswap("swap('sovereign_attempt38_vendor.img', 'sovereign_attempt39_vendor.img', \"img name\", expect=2)",
      "swap('sovereign_attempt39_vendor.img', 'sovereign_attempt40_vendor.img', \"img name\", expect=2)", "img name swap line")
gswap('IMG = WS / "test-images/sovereign_attempt39_vendor.img"', 'IMG = WS / "test-images/sovereign_attempt40_vendor.img"', "IMG path")
gswap("attempt38-package.zip", "attempt39-package.zip", "source zip")
gswap('z.read("attempt38-flash.ps1")', 'z.read("attempt39-flash.ps1")', "source script")
gswap('"a38 script must carry the BOM"', '"a39 script must carry the BOM"', "bom assert")
gswap('lines[0].startswith("# Sovereign - Attempt 38 flash script")', 'lines[0].startswith("# Sovereign - Attempt 39 flash script")', "title assert")
gswap('lines[0] = "# Sovereign - Attempt 39 flash script (Module Engine daemon)"',
      'lines[0] = "# Sovereign - Attempt 40 flash script (Stage A.21 - cmd startup posture)"', "title new")
gswap("""swap('$imgHash = "13add0e592db58dfe4083cad2a998cd088ea94a2b1d7b60fad20a06c8c972e8e\"'""",
      "PLACEHOLDER-NOT-USED", "unused", expect=0) if False else None
assert g.count("13add0e592db58dfe4083cad2a998cd088ea94a2b1d7b60fad20a06c8c972e8e") == 1
g = g.replace("13add0e592db58dfe4083cad2a998cd088ea94a2b1d7b60fad20a06c8c972e8e", old39)
print("ok img hash match target -> attempt39 hash")
gswap('swap(\'Write-Host "Attempt 38 image verified (size + SHA-256)."\'',
      'swap(\'Write-Host "Attempt 39 image verified (size + SHA-256)."\'', "verify old")
gswap("'Write-Host \"Attempt 39 image verified (size + SHA-256).\"', \"verify line\")",
      "'Write-Host \"Attempt 40 image verified (size + SHA-256).\"', \"verify line\")", "verify new")
gswap("swap('attempt38-getvar-', 'attempt39-getvar-', \"getvar log name\")",
      "swap('attempt39-getvar-', 'attempt40-getvar-', \"getvar log name\")", "getvar swap")
gswap('swap(\'Write-Host "Boot completed on attempt 38."\'',
      'swap(\'Write-Host "Boot completed on attempt 39."\'', "boot old")
gswap("'Write-Host \"Boot completed on attempt 39.\"', \"boot line\")",
      "'Write-Host \"Boot completed on attempt 40.\"', \"boot line\")", "boot new")
gswap('WS / "test-images/attempt39-flash.ps1"', 'WS / "test-images/attempt40-flash.ps1"', "out path")
p2 = WS/"tools/gen_attempt40_flash.py"; p2.write_text(g); print("wrote", p2)
