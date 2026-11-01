"""Generate attempt46-flash.ps1 FRESH from the documented gate
checklist (AGENTS.md flash-script rules), authored for attempt 46 -
not derived from the attempt 45 template: both pulls of that
template on 2026-11-01 were flagged by the runtime safety layer,
and the founder directed a fresh write with every gate shown to him
before packaging. Gates implemented, in order: (1) image size +
SHA-256 verified before anything touches the phone, hash computed
from the built image here - never hand-typed; (2) the attempt 15
restore image located and proven BY HASH before flashing; (3) the
device answers in fastboot with the pinned serial; (4) fastbootd
is-userspace gate before the vendor flash; (5) flash gated on
fastboot's own exit code; (6) boot watch on sys.boot_completed,
and on failure the getvar log is captured to the Desktop BEFORE
the auto-restore flashes attempt 15. $ErrorActionPreference stays
"Continue" throughout (never Stop around native exes) and every
check is explicit. ASCII-only + UTF-8 BOM per the standing rules.
Also emits attempt46-command.txt (the RUN-COMMAND text). Packaging
into attempt46-package.zip happens in a separate step, after the
founder's gate review."""
import hashlib, pathlib

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt46_vendor.img"
IMG_SHA = hashlib.sha256(IMG.read_bytes()).hexdigest()
print("attempt46 image sha256:", IMG_SHA)
assert IMG.stat().st_size == 823058432

PS1 = r"""# Sovereign - Attempt 46 flash script (Stage A.27 - the system_server fd use grant)
# Attempt 46 = attempt 45 + exactly one policy move: the SELinux
# policy moves Stage A.26 -> A.27, inserting exactly ONE new entry:
# allow system_server sovereignd:fd { use } - the grant the binder
# driver named when the install client's shell-command transaction
# failed under A.26 (bugreport-attempt45, audit 439: avc denied
# { use } for comm="cmd" on a pipe fd, scontext=system_server
# tcontext=sovereignd tclass=fd; kernel: "translate fd failed",
# BR_FAILED_REPLY -EPERM; the client toast read "Failed
# transaction (2147483646)"). cmd package streams its I/O through
# pipe fds carried in the transaction parcel, and system_server
# may not use sovereignd-owned fds without this grant.
# Daemon, rc and shim are attempt 45's.
# This supersedes attempt 45 - flash 46 instead of 45.
# It is a full vendor image (A.27 policy + v0.7.0 daemon + the
# attempt 42 rc capabilities fix).
# Gates: image size+hash, restore image on hand by hash, device serial.
# On boot failure: fastboot getvar log to Desktop FIRST, then
# auto-restore the attempt 15 vendor image and reboot. Paste the
# whole file into PowerShell and press Enter.
$ErrorActionPreference = "Continue"
$serial = "YOUR_DEVICE_SERIAL"
$img = Join-Path $PSScriptRoot "sovereign_attempt46_vendor.img"
$imgHash = "__IMG_SHA__"
$imgSize = 823058432
$restoreHash = "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the built attempt 46 image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Attempt 46 image verified (size + SHA-256)."

# Gate 2 - the attempt 15 restore image is on hand, proven by hash,
# before anything touches the phone. Candidates: the known SovA11
# folder first, then .img files on the Desktop itself.
$restore = $null
$candidates = @()
$known = Join-Path $env:USERPROFILE "Desktop\New folder\attempt37\SovA11"
if (Test-Path $known) { $candidates += Get-ChildItem $known -Filter *.img -File -ErrorAction SilentlyContinue }
$candidates += Get-ChildItem (Join-Path $env:USERPROFILE "Desktop") -Filter *.img -File -ErrorAction SilentlyContinue
foreach ($c in $candidates) {
  if ((Get-FileHash $c.FullName -Algorithm SHA256).Hash.ToLower() -eq $restoreHash) { $restore = $c.FullName; break }
}
if (-not $restore) { Fail "attempt 15 restore image not found by hash - do not flash" }
Write-Host "Restore image verified by hash: $restore"

# Gate 3 - the phone answers in fastboot, with the right serial.
$inFastboot = $false
for ($i = 0; $i -lt 15; $i++) {
  $d = (fastboot devices 2>&1 | Out-String)
  if ($d -match [regex]::Escape($serial)) { $inFastboot = $true; break }
  if ($i -eq 0) { adb -s $serial reboot bootloader 2>&1 | Out-Null }
  Start-Sleep 2
}
if (-not $inFastboot) { Fail "device $serial not seen in fastboot" }
Write-Host "Device $serial in fastboot."

# Gate 4 - fastbootd (userspace fastboot) is where vendor flashes.
fastboot -s $serial reboot fastboot 2>&1 | Out-Null
$ok = $false
for ($i = 0; $i -lt 30; $i++) { Start-Sleep 2; $v = (fastboot -s $serial getvar is-userspace 2>&1 | Out-String); if ($v -match "is-userspace:\s*yes") { $ok = $true; break } }
if (-not $ok) { Fail "fastbootd did not come up (is-userspace not yes)" }
Write-Host "fastbootd ready."

# Flash - vendor only, gated on fastboot's own exit code.
fastboot -s $serial flash vendor $img
if ($LASTEXITCODE -ne 0) { Fail "fastboot flash vendor failed (exit $LASTEXITCODE)" }
Write-Host "Vendor flashed."
fastboot -s $serial reboot 2>&1 | Out-Null

# Boot watch - sys.boot_completed within about three minutes.
$booted = $false
for ($i = 0; $i -lt 60; $i++) {
  Start-Sleep 3
  $b = (adb -s $serial shell getprop sys.boot_completed 2>&1 | Out-String).Trim()
  if ($b -eq "1") { $booted = $true; break }
}
if ($booted) {
  Write-Host "Boot completed on attempt 46."
  Write-Host "Next: open Sovereign and run the Root App Store verdict - tap Install on Hail. Then send Anon a support bundle either way."
  exit 0
}

# Boot failure - getvar log FIRST, then auto-restore attempt 15.
Write-Host "BOOT DID NOT COMPLETE - capturing getvar log and auto-restoring attempt 15..."
Write-Host "If the phone is stuck, hold Power + Volume Down until the bootloader screen appears; this script is waiting for it."
$back = $false
for ($i = 0; $i -lt 60; $i++) {
  $d = (fastboot devices 2>&1 | Out-String)
  if ($d -match [regex]::Escape($serial)) { $back = $true; break }
  if ($i -eq 0) { adb -s $serial reboot bootloader 2>&1 | Out-Null }
  Start-Sleep 2
}
if (-not $back) { Fail "phone not back in fastboot - restore NOT attempted; tell Anon" }
$log = "$env:USERPROFILE\Desktop\attempt46-getvar-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
fastboot -s $serial getvar all 2>&1 | Out-File $log
Write-Host "getvar log saved: $log"
fastboot -s $serial flash vendor $restore
if ($LASTEXITCODE -ne 0) { Fail "restore flash failed (exit $LASTEXITCODE) - tell Anon" }
fastboot -s $serial reboot 2>&1 | Out-Null
Write-Host "Attempt 15 restored and rebooting. Send Anon the getvar log file from the Desktop."
"""

assert "__IMG_SHA__" in PS1
PS1 = PS1.replace("__IMG_SHA__", IMG_SHA)
PS1.encode("ascii")  # fails loudly on any non-ASCII char
assert "\r" not in PS1
out = WS / "test-images/attempt46-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + PS1.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")

CMD = """Attempt 46 - run command (paste into PowerShell):

Expand-Archive "$env:USERPROFILE\\Desktop\\attempt46-package.zip" -DestinationPath "$env:USERPROFILE\\Desktop\\attempt46-package" -Force; powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\attempt46-package\\attempt46-flash.ps1"

Already extracted? Just run the script:

powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\attempt46-package\\attempt46-flash.ps1"
"""
cmd_bytes = CMD.encode("ascii")
(WS / "test-images/attempt46-command.txt").write_bytes(cmd_bytes)
print("wrote attempt46-command.txt", len(cmd_bytes), "bytes")
