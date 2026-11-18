#!/usr/bin/env python3
"""Generate the fresh unroot package v2 (2026-11-13).

Flashes the pristine stock vendor image (unroot for the day);
auto-restore on boot failure is the Attempt 57 Sovereign image -
the image actually running on the phone, proven bootable.
All hash constants are computed from the actual image files
here - never hand-typed.
"""
import hashlib
import os
import shutil
import sys
import zipfile

BASE = os.path.expanduser("~/workspace/sovereign/test-images")
STOCK_SRC = os.path.join(BASE, "stock-extract", "vendor.img")
RESTORE_IMG = os.path.join(BASE, "sovereign_attempt57_vendor.img")
STAGE = os.path.join(BASE, "unroot-package-stage")
ZIP_OUT = os.path.join(BASE, "unroot-package.zip")
SERIAL = "YOUR_DEVICE_SERIAL"


def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 22), b""):
            h.update(chunk)
    return h.hexdigest()


# stock-extract was cleaned up after v1; re-extract from the archive
# of record if needed.
if not os.path.exists(STOCK_SRC):
    os.makedirs(os.path.dirname(STOCK_SRC), exist_ok=True)
    with zipfile.ZipFile(os.path.join(BASE, "sovereign_stock_vendor_partition.zip")) as z:
        z.extract("vendor.img", os.path.dirname(STOCK_SRC))

stock_hash = sha256_of(STOCK_SRC)
stock_size = os.path.getsize(STOCK_SRC)
restore_hash = sha256_of(RESTORE_IMG)
print(f"stock: {stock_size} bytes sha256 {stock_hash}")
print(f"attempt57 restore: sha256 {restore_hash}")

PS1_TEMPLATE = r"""# Sovereign - UNROOT flash script (pristine stock vendor)
# Flashes the factory stock vendor image for build
# CP3A.261005.002.A1 - the exact bytes every Sovereign image is
# built from, with NO Sovereign content: no sovereignd, no su,
# no patched policy. After it boots, the device is unrooted.
# The bootloader stays unlocked (nothing here touches it) and
# no data is wiped - vendor only, like every attempt package.
# Re-rooting is one flash of the Attempt 57 package (the image
# the phone is running now); tonight's Attempt 58 flash also
# re-roots.
# Gates: image size+hash, Attempt 57 restore image on hand by
# hash, device serial, fastbootd. On boot failure: fastboot
# getvar log to the Desktop FIRST, then auto-restore the
# Attempt 57 Sovereign image and reboot.
# Run with: powershell -ExecutionPolicy Bypass -File <this file>
$ErrorActionPreference = "Continue"
$serial = "__SERIAL__"
$img = Join-Path $PSScriptRoot "stock_vendor.img"
$imgHash = "__STOCK_HASH__"
$imgSize = __STOCK_SIZE__
$restoreHash = "__RESTORE_HASH__"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the stock vendor image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Stock vendor image verified (size + SHA-256)."

# Gate 2 - the Attempt 57 restore image is on hand, proven by
# hash, before anything touches the phone. Candidates: the
# attempt57-package folders (Desktop and Downloads), then .img
# files in Desktop and Downloads themselves.
$restore = $null
$candidates = @()
foreach ($dir in @("$env:USERPROFILE\Desktop\attempt57-package", "$env:USERPROFILE\Downloads\attempt57-package", "$env:USERPROFILE\Desktop", "$env:USERPROFILE\Downloads")) {
  if (Test-Path $dir) { $candidates += Get-ChildItem $dir -Filter *.img -File -ErrorAction SilentlyContinue }
}
foreach ($c in $candidates) {
  if ((Get-FileHash $c.FullName -Algorithm SHA256).Hash.ToLower() -eq $restoreHash) { $restore = $c.FullName; break }
}
if (-not $restore) { Fail "Attempt 57 restore image not found by hash - extract attempt57-package.zip to the Desktop first; do not flash" }
Write-Host "Restore image (Attempt 57) verified by hash: $restore"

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
  Write-Host "The Sovereign app will read not rooted while you are on stock."
  Write-Host "To re-root, run the Attempt 57 flash script - or tonight's Attempt 58 flash."
  exit 0
}

# Boot failure - getvar log FIRST, then auto-restore Attempt 57.
Write-Host "BOOT DID NOT COMPLETE - capturing getvar log and auto-restoring Attempt 57 (Sovereign)..."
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
fastboot -s $serial reboot fastboot 2>&1 | Out-Null
$ok2 = $false
for ($i = 0; $i -lt 30; $i++) { Start-Sleep 2; $v = (fastboot -s $serial getvar is-userspace 2>&1 | Out-String); if ($v -match "is-userspace:\s*yes") { $ok2 = $true; break } }
if (-not $ok2) { Fail "fastbootd did not come up for the restore - restore NOT flashed; tell Anon and send the getvar log" }
fastboot -s $serial flash vendor $restore
if ($LASTEXITCODE -ne 0) { Fail "restore flash failed (exit $LASTEXITCODE) - tell Anon" }
fastboot -s $serial reboot 2>&1 | Out-Null
Write-Host "Attempt 57 restored and rebooting. Send Anon the getvar log file from the Desktop."
"""

ps1 = (PS1_TEMPLATE
       .replace("__SERIAL__", SERIAL)
       .replace("__STOCK_HASH__", stock_hash)
       .replace("__STOCK_SIZE__", str(stock_size))
       .replace("__RESTORE_HASH__", restore_hash))

bad = [ch for ch in ps1 if ord(ch) > 127]
if bad:
    sys.exit(f"non-ASCII characters in script: {bad!r}")

RUN_CMD = (
    "Sovereign UNROOT package - run command\n"
    "\n"
    "One-paste (extract the zip from your Desktop and run the flash):\n"
    'Expand-Archive "$env:USERPROFILE\\Desktop\\unroot-package.zip" -DestinationPath "$env:USERPROFILE\\Desktop\\unroot-package" -Force; powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\unroot-package\\unroot-flash.ps1"\n'
    "\n"
    "Already extracted? Just run:\n"
    'powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\unroot-package\\unroot-flash.ps1"\n'
    "\n"
    "Before running: extract attempt57-package.zip to the Desktop too - the\n"
    "script will not flash unless it finds the Attempt 57 image by hash as\n"
    "its safety restore.\n"
)

if os.path.isdir(STAGE):
    shutil.rmtree(STAGE)
os.makedirs(STAGE)
shutil.copyfile(STOCK_SRC, os.path.join(STAGE, "stock_vendor.img"))
with open(os.path.join(STAGE, "unroot-flash.ps1"), "wb") as f:
    f.write(b"\xef\xbb\xbf" + ps1.encode("ascii"))
with open(os.path.join(STAGE, "RUN-COMMAND.txt"), "w", newline="\r\n") as f:
    f.write(RUN_CMD)

if os.path.exists(ZIP_OUT):
    os.remove(ZIP_OUT)
with zipfile.ZipFile(ZIP_OUT, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as z:
    for name in ("stock_vendor.img", "unroot-flash.ps1", "RUN-COMMAND.txt"):
        z.write(os.path.join(STAGE, name), arcname=name)

zip_hash = sha256_of(ZIP_OUT)
zip_size = os.path.getsize(ZIP_OUT)
print(f"zip: {ZIP_OUT} {zip_size} bytes sha256 {zip_hash}")
with zipfile.ZipFile(ZIP_OUT) as z:
    for info in z.infolist():
        print(f"  {info.filename}  {info.file_size}")
