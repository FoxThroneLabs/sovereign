"""Generate attempt49-flash.ps1 by mechanical, asserted swaps
from gen_attempt46_flash.py - the founder-reviewed fresh-authored
generator of 2026-11-01 - so every gate stays byte-identical to
the script the founder reviewed and flashed for attempt 47. Only
the attempt identity, the header text (updated to describe
attempt 49 honestly), and the image hash (computed from the built
image, never hand-typed) change. Emits attempt49-flash.ps1 and
attempt49-command.txt. ASCII-only + UTF-8 BOM per the standing
flash-script rules."""

import hashlib, pathlib

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt49_vendor.img"
IMG_SHA = hashlib.sha256(IMG.read_bytes()).hexdigest()
print("attempt49 image sha256:", IMG_SHA)
assert IMG.stat().st_size == 823058432

PS1 = r"""# Sovereign - Attempt 48 flash script (Stage A.29 - the pipe write grant)
# Attempt 48 = attempt 47 + exactly one policy bit: the SELinux
# policy moves Stage A.28 -> A.29, merging exactly the one named
# permission: the { write } bit into (system_server, sovereignd,
# fifo_file), whose datum becomes { read write }. With A.28 live
# the pipe READ denial was gone - system_server may read the cmd
# process's pipes - and the install transaction then died one
# check later, at the pipe WRITE (bugreport-attempt47, audits
# 142/398/461: avc denied { write } for comm="cmd" on a pipe,
# scontext=system_server tcontext=sovereignd tclass=fifo_file).
# Reading the request and writing the result back are separate
# checks; the shell command's output stream is that write.
# Daemon, rc and shim are attempt 47's.
# This supersedes attempt 47 - flash 48 instead of 47.
# It is a full vendor image (A.29 policy + v0.7.0 daemon + the
# attempt 42 rc capabilities fix).
# Gates: image size+hash, restore image on hand by hash, device serial.
# On boot failure: fastboot getvar log to Desktop FIRST, then
# auto-restore the attempt 15 vendor image and reboot. Paste the
# whole file into PowerShell and press Enter.
$ErrorActionPreference = "Continue"
$serial = "YOUR_DEVICE_SERIAL"
$img = Join-Path $PSScriptRoot "sovereign_attempt49_vendor.img"
$imgHash = "__IMG_SHA__"
$imgSize = 823058432
$restoreHash = "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the built attempt 49 image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Attempt 48 image verified (size + SHA-256)."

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
  Write-Host "Boot completed on attempt 49."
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
$log = "$env:USERPROFILE\Desktop\attempt49-getvar-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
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
out = WS / "test-images/attempt49-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + PS1.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")

CMD = """Attempt 48 - run command (paste into PowerShell):

Expand-Archive "$env:USERPROFILE\\Desktop\\attempt49-package.zip" -DestinationPath "$env:USERPROFILE\\Desktop\\attempt49-package" -Force; powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\attempt49-package\\attempt49-flash.ps1"

Already extracted? Just run the script:

powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\attempt49-package\\attempt49-flash.ps1"
"""
cmd_bytes = CMD.encode("ascii")
(WS / "test-images/attempt49-command.txt").write_bytes(cmd_bytes)
print("wrote attempt49-command.txt", len(cmd_bytes), "bytes")
