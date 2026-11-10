"""Generate attempt43-flash.ps1 from the proven attempt42-flash.ps1
(extracted from the delivered attempt42-package.zip) by mechanical
swaps, so every gate, message and flow line is identical except the
attempt identity, the image hash (computed from the built image,
never hand-typed), and the header/next-step text, which are updated
to describe attempt 43 honestly. ASCII-only + UTF-8 BOM per the
standing flash-script rules."""
import hashlib, pathlib, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt43_vendor.img"
IMG_SHA = hashlib.sha256(IMG.read_bytes()).hexdigest()
print("attempt43 image sha256:", IMG_SHA)

z = zipfile.ZipFile(pathlib.Path.home() / "workspace/your_files/attempt42-package.zip")
raw = z.read("attempt42-flash.ps1")
assert raw.startswith(b"\xef\xbb\xbf") and raw.count(b"\xef\xbb\xbf") == 1
text = raw.decode("utf-8").lstrip("\ufeff")
text.encode("ascii")  # fails loudly if any non-ASCII char snuck in
assert text.count("\r") == 0

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: {n} != {expect}"
    text = text.replace(old, new)

swap("# Sovereign - Attempt 42 flash script (sovereignd rc capabilities - the DAC fix)",
     "# Sovereign - Attempt 43 flash script (Stage A.23 - the media_userdir traversal grant)",
     "header")
swap("""# Attempt 39 = attempt 38 + exactly one change: the daemon
# moves v0.6.1 -> v0.7.0, which carries the Module Engine
# (clean-room Magisk-format module support). Policy stays A.20.
# This supersedes attempt 38 - flash 39 instead of 38. It is
# a full vendor image (A.20 policy + v0.7.0 daemon).""",
     """# Attempt 43 = attempt 42 + exactly one change: the
# SELinux policy moves Stage A.22 -> A.23, adding
# sovereignd { search } on media_userdir_file dirs -
# traversal of /data/media itself, the wall the
# 2026-10-31 bugreport named verbatim (denied
# { search } on media_userdir_file at the "media"
# component). Daemon, rc and shim are attempt 42's.
# This supersedes attempt 42 - flash 43 instead of 42.
# It is a full vendor image (A.23 policy + v0.7.0
# daemon + the attempt 42 rc capabilities fix).""",
     "header block")
swap('sovereign_attempt42_vendor.img', 'sovereign_attempt43_vendor.img', "img name", expect=2)
swap('$imgHash = "c2a5aa897ed03e32f8bd9c1c52559cee85edfcac14eed8b56ee890d0a76aa77b"',
     f'$imgHash = "{IMG_SHA}"', "image hash")
swap('Write-Host "Attempt 42 image verified (size + SHA-256)."',
     'Write-Host "Attempt 43 image verified (size + SHA-256)."', "verified line")
swap('attempt42-getvar-', 'attempt43-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 42."',
     'Write-Host "Boot completed on attempt 43."', "boot line")
swap('Write-Host "Next: run the probe once to park a request (Sovereign closed) - with A.20 the grant prompt should pop on its own now. Then send Anon a support bundle either way."',
     'Write-Host "Next: open Sovereign and run the Root App Store verdict - Neo Backup install. Then send Anon a support bundle either way."',
     "next line")

out = WS / "test-images/attempt43-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + text.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")
