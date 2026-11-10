"""Generate attempt44-flash.ps1 from the proven attempt43-flash.ps1
(extracted from the delivered attempt43-package.zip) by mechanical
swaps, so every gate, message and flow line is identical except the
attempt identity, the image hash (computed from the built image,
never hand-typed), and the header/next-step text, which are updated
to describe attempt 44 honestly. ASCII-only + UTF-8 BOM per the
standing flash-script rules."""
import hashlib, pathlib, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt44_vendor.img"
IMG_SHA = hashlib.sha256(IMG.read_bytes()).hexdigest()
print("attempt44 image sha256:", IMG_SHA)

z = zipfile.ZipFile(pathlib.Path.home() / "workspace/your_files/attempt43-package.zip")
raw = z.read("attempt43-flash.ps1")
assert raw.startswith(b"\xef\xbb\xbf") and raw.count(b"\xef\xbb\xbf") == 1
text = raw.decode("utf-8").lstrip("\ufeff")
text.encode("ascii")  # fails loudly if any non-ASCII char snuck in
assert text.count("\r") == 0

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: {n} != {expect}"
    text = text.replace(old, new)

swap("# Sovereign - Attempt 43 flash script (Stage A.23 - the media_userdir traversal grant)",
     "# Sovereign - Attempt 44 flash script (Stage A.24 - the Pm stream read + cmd completion)",
     "header")
swap("""# Attempt 43 = attempt 42 + exactly one change: the
# SELinux policy moves Stage A.22 -> A.23, adding
# sovereignd { search } on media_userdir_file dirs -
# traversal of /data/media itself, the wall the
# 2026-10-31 bugreport named verbatim (denied
# { search } on media_userdir_file at the \"media\"
# component). Daemon, rc and shim are attempt 42's.
# This supersedes attempt 42 - flash 43 instead of 42.
# It is a full vendor image (A.23 policy + v0.7.0
# daemon + the attempt 42 rc capabilities fix).""",
     """# Attempt 44 = attempt 43 + exactly one change: the
# SELinux policy moves Stage A.23 -> A.24, three
# bit-merges and no new entries. sovereignd gains
# { read } on shell_data_file files - the Pm
# app_process client streams the staged APK out of
# /data/local/tmp into the install session and that
# entry carried no read, so Root App Store installs
# hung - plus { write connect } on its own
# unix_dgram_socket and { map } on
# servicemanager_prop files, the A.21 completion the
# cmd AVCs in the 2026-10-31 00:45 bugreport named.
# Daemon, rc and shim are attempt 43's.
# This supersedes attempt 43 - flash 44 instead of 43.
# It is a full vendor image (A.24 policy + v0.7.0
# daemon + the attempt 42 rc capabilities fix).""",
     "header block")
swap('sovereign_attempt43_vendor.img', 'sovereign_attempt44_vendor.img', "img name", expect=2)
swap('$imgHash = "78882a27dce1599424888a4e14dc972bc9bebcbeeb4d6233bf997925ffe6ef26"',
     f'$imgHash = "{IMG_SHA}"', "image hash")
swap('Write-Host "Attempt 43 image verified (size + SHA-256)."',
     'Write-Host "Attempt 44 image verified (size + SHA-256)."', "verified line")
swap('attempt43-getvar-', 'attempt44-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 43."',
     'Write-Host "Boot completed on attempt 44."', "boot line")
# next-step line unchanged: the Root App Store verdict (Neo Backup install) is attempt 44's test too.

out = WS / "test-images/attempt44-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + text.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")
