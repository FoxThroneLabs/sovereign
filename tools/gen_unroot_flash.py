"""Generate unroot-flash.ps1 - flashes the PRISTINE STOCK vendor
image (the exact bytes the Sovereign build starts from) to remove
Sovereign root completely, so the founder can test whether
FreeReels' in-app root check clears on an unrooted device.

Fresh-authored from the standing flash-script gate checklist:
image size+SHA-256 gate, restore image located BY HASH before
anything touches the phone (here the restore is the attempt 52
Sovereign image - flashing it re-roots), device serial pin,
fastbootd gate, vendor-only flash, boot watch, getvar log BEFORE
restore on failure. ASCII-only + UTF-8 BOM; EAP=Continue with
explicit gates. The stock image hash is computed from the file
itself, never hand-typed."""

import hashlib, pathlib

WS = pathlib.Path.home() / "workspace/sovereign"
STOCK = WS / "recon/2026-10-24/images/vendor.img"
IMG_SHA = hashlib.sha256(STOCK.read_bytes()).hexdigest()
print("stock vendor sha256:", IMG_SHA)
assert STOCK.stat().st_size == 823058432
assert IMG_SHA == "f85bf90fa0072ba60d31d8c7002af135acca406ace686818f4bdf8a745ce4a2c"

RESTORE_SHA = "3de2f1da6d3544025dac460fb6087784b54b6ef7c915b852be30a4dfce7d0571"  # attempt 52

PS1 = r"""# Sovereign - UNROOT flash script (pristine stock vendor)
# This flashes the factory stock vendor image for build
# CP3A.261005.002.A1 - the exact bytes every Sovereign image
# is built from, with NO Sovereign content: no sovereignd,
# no su shim, no patched policy. After it boots, the device
# is fully unrooted and the Sovereign app will read
# "not rooted". Purpose: test whether FreeReels' root-state
# check clears on an unrooted device.
# The bootloader stays unlocked (nothing here touches it),
# and no data is wiped - vendor only, like every attempt.
# Re-rooting is one flash of the attempt 52 package.
# Gates: image size+hash, restore image on hand by hash,
# device serial. On boot failure: fastboot getvar log to
# Desktop FIRST, then auto-restore the attempt 52 Sovereign
# image and reboot. Paste the whole file into PowerShell
# and press Enter.
$ErrorActionPreference = "Continue"
$serial = "YOUR_DEVICE_SERIAL"
$img = Join-Path $PSScriptRoot "stock_vendor.img"
$imgHash = "__IMG_SHA__"
$imgSize = 823058432
$restoreHash = "__RESTORE_SHA__"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the stock vendor image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Stock vendor image verified (size + SHA-256)."

# Gate 2 - the attempt 52 restore image is on hand, proven by
# hash, before anything touches the phone. Candidates: the
# attempt52-package folders (Downloads and Desktop), then
# .img files in Downloads and on the Desktop themselves.
$restore = $null
$candidates = @()
foreach ($dir in @("$env:USERPROFILE\Downloads\attempt52-package", "$env:USERPROFILE\Desktop\attempt52-package", "$env:USERPROFILE\Downloads", "$env:USERPROFILE\Desktop")) {
  if (Test-Path $dir) { $candidates += Get-ChildItem $dir -Filter *.img -File -ErrorAction SilentlyContinue }
}
foreach ($c in $candidates) {
  if ((Get-FileHash $c.FullName -Algorithm SHA256).Hash.ToLower() -eq $restoreHash) { $restore = $c.FullName; break }
}
if (-not $restore) { Fail "attempt 52 restore image not found by hash - extract attempt52-package.zip first; do not flash" }
Write-Host "Restore image (attempt 52) verified by hash: $restore"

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
Write-Host "Stock vendor flashed - device is unrooting."
fastboot -s $serial reboot 2>&1 | Out-Null

# Boot watch - sys.boot_completed within about three minutes.
$booted = $false
for ($i = 0; $i -lt 60; $i++) {
  Start-Sleep 3
  $b = (adb -s $serial shell getprop sys.boot_completed 2>&1 | Out-String).Trim()
  if ($b -eq "1") { $booted = $true; break }
}
if ($booted) {
  Write-Host "Boot completed on STOCK vendor - the device is now UNROOTED."
  Write-Host "Next: open FreeReels and see whether the root-state notice is gone."
  Write-Host "To re-root later, run the attempt 52 flash script."
  exit 0
}

# Boot failure - getvar log FIRST, then auto-restore attempt 52.
Write-Host "BOOT DID NOT COMPLETE - capturing getvar log and auto-restoring attempt 52 (SOVEREINED)..."
Write-Host "If the phone is stuck, hold Power + Volume Down until the bootloader screen appears; this script is waiting for it."
$back = $false
for ($i = 0; $i -lt 60; $i++) {
  $d = (fastboot devices 2>&1 | Out-String)
  if ($d -match [regex]::Escape($serial)) { $back = $true; break }
  if ($i -eq 0) { adb -s $serial reboot bootloader 2>&1 | Out-Null }
  Start-Sleep 2
}
if (-not $back) { Fail "phone not back in fastboot - restore NOT attempted; tell Anon" }
$log = "$env:USERPROFILE\Desktop\unroot-getvar-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
fastboot -s $serial getvar all 2>&1 | Out-File $log
Write-Host "getvar log saved: $log"
fastboot -s $serial flash vendor $restore
if ($LASTEXITCODE -ne 0) { Fail "restore flash failed (exit $LASTEXITCODE) - tell Anon" }
fastboot -s $serial reboot 2>&1 | Out-Null
Write-Host "Attempt 52 restored and rebooting. Send Anon the getvar log file from the Desktop."
"""

assert "__IMG_SHA__" in PS1 and "__RESTORE_SHA__" in PS1
PS1 = PS1.replace("__IMG_SHA__", IMG_SHA).replace("__RESTORE_SHA__", RESTORE_SHA)
PS1.encode("ascii")  # fails loudly on any non-ASCII char
assert "\r" not in PS1
out = WS / "test-images/unroot-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + PS1.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")
