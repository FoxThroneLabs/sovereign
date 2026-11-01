"""Generate attempt45-flash.ps1 from the proven attempt44-flash.ps1
(extracted from the delivered attempt44-package.zip) by mechanical
swaps, so every gate, message and flow line is identical except the
attempt identity, the image hash (computed from the built image,
never hand-typed), and the header/next-step text, which are updated
to describe attempt 45 honestly. The verdict target is Hail - Neo
Backup was installed manually on 2026-10-31, so its store button
reads Installed and proves nothing. Also emits attempt45-command.txt
/ RUN-COMMAND.txt and assembles attempt45-package.zip in
~/workspace/your_files. ASCII-only + UTF-8 BOM per the standing
flash-script rules."""
import hashlib, pathlib, re, zipfile

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt45_vendor.img"
PATCH = WS / "test-images/attempt45-vendor.patch"
IMG_SHA = hashlib.sha256(IMG.read_bytes()).hexdigest()
print("attempt45 image sha256:", IMG_SHA)
assert IMG.stat().st_size == 823058432

PKG44 = (pathlib.Path.home() / "workspace/goals/"
         "attempt-44-build-stage-a-24-pm-fix/files/attempt44-package.zip")
z = zipfile.ZipFile(PKG44)
raw = z.read("attempt44-flash.ps1")
assert raw.startswith(b"\xef\xbb\xbf") and raw.count(b"\xef\xbb\xbf") == 1
text = raw.decode("utf-8").lstrip("\ufeff")
text.encode("ascii")  # fails loudly if any non-ASCII char snuck in
assert text.count("\r") == 0

def swap(old, new, tag, expect=1):
    global text
    n = text.count(old)
    assert n == expect, f"{tag}: {n} != {expect}"
    text = text.replace(old, new)

swap("# Sovereign - Attempt 44 flash script (Stage A.24 - the Pm stream read + cmd completion)",
     "# Sovereign - Attempt 45 flash script (Stage A.26 - the package_service find grant)",
     "header")
swap("""# Attempt 44 = attempt 43 + exactly one change: the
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
     """# Attempt 45 = attempt 44 + exactly one policy
# move: the SELinux policy moves Stage A.24 ->
# A.26, in two steps. Stage A.25 merges the Module
# Store staging grants into A.22's entries -
# sovereignd gains { getattr write add_name
# remove_name create rmdir } on media_rw_data_file
# dirs and { create write unlink } on its files,
# exactly what the staging rm/mkdir/cp commands
# exercise under /data/media. Stage A.26 then
# inserts exactly ONE new entry: allow sovereignd
# package_service:service_manager { find } - the
# lookup the daemon-side install client was denied,
# named verbatim by the device's own toast on
# attempt 44: "Install did not confirm: cmd: Can't
# find service: package" (exit 20). Daemon, rc and
# shim are attempt 44's.
# This supersedes attempt 44 - flash 45 instead
# of 44.
# It is a full vendor image (A.26 policy + v0.7.0
# daemon + the attempt 42 rc capabilities fix).""",
     "header block")
swap('sovereign_attempt44_vendor.img', 'sovereign_attempt45_vendor.img', "img name", expect=2)
# image hash: extract the template's own hash, never hand-type either side
m = re.search(r'\$imgHash = "([0-9a-f]{64})"', text)
assert m, "template imgHash not found"
swap(f'$imgHash = "{m.group(1)}"', f'$imgHash = "{IMG_SHA}"', "image hash")
swap('Write-Host "Attempt 44 image verified (size + SHA-256)."',
     'Write-Host "Attempt 45 image verified (size + SHA-256)."', "verified line")
swap('attempt44-getvar-', 'attempt45-getvar-', "getvar log name")
swap('Write-Host "Boot completed on attempt 44."',
     'Write-Host "Boot completed on attempt 45."', "boot line")
swap('Write-Host "Next: open Sovereign and run the Root App Store verdict - Neo Backup install. Then send Anon a support bundle either way."',
     'Write-Host "Next: open Sovereign and run the Root App Store verdict - tap Install on Hail. Then send Anon a support bundle either way."',
     "next-step line")
# residual checks: no stale identity tokens may survive
for bad in ("attempt44", "Attempt 44 image", "Neo Backup", "Stage A.24 - the Pm"):
    assert bad not in text, f"residual token: {bad}"

out = WS / "test-images/attempt45-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + text.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")

# --- run command text (command.txt and RUN-COMMAND.txt carry the same text)
cmd = z.read("RUN-COMMAND.txt").decode("utf-8")
cmd = cmd.replace("Attempt 44 - run command", "Attempt 45 - run command")
cmd = cmd.replace("attempt44-package.zip", "attempt45-package.zip")
cmd = cmd.replace("attempt44-package", "attempt45-package")
cmd = cmd.replace("attempt44-flash.ps1", "attempt45-flash.ps1")
assert "attempt44" not in cmd and "Attempt 44" not in cmd
cmd_bytes = cmd.encode("ascii")
(WS / "test-images/attempt45-command.txt").write_bytes(cmd_bytes)

# --- assemble the package (same entry order as attempt44-package.zip)
pkg = pathlib.Path.home() / "workspace/your_files/attempt45-package.zip"
with zipfile.ZipFile(pkg, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zo:
    zo.write(IMG, "sovereign_attempt45_vendor.img")
    zo.write(PATCH, "attempt45-vendor.patch")
    zo.write(out, "attempt45-flash.ps1")
    zo.writestr("attempt45-command.txt", cmd_bytes)
    zo.writestr("RUN-COMMAND.txt", cmd_bytes)
print("wrote", pkg, pkg.stat().st_size, "bytes")
print("package sha256:", hashlib.sha256(pkg.read_bytes()).hexdigest())
