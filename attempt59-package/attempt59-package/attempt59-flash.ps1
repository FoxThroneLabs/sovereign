# Sovereign - Attempt 59 flash script (2026-11-23)
# Attempt 59 = attempt 58 with exactly one payload swapped: the
# SELinux policy, Stage A.36 -> A.37. Daemon stays v0.8.3, su shim
# byte-identical to attempts 54-58. Stage A.37 is the grants-door
# completion: six new { connectto } entries, one per versioned app
# domain (untrusted_app_25/27/29/30/32/34) toward sovereignd -
# Leg C granted the doorbell to the base untrusted_app type only,
# and modern apps run in the versioned domains, so their su could
# never reach the daemon (2026-11-23 Root Checker evidence:
# avc denied { connectto } in untrusted_app_34, shim exits
# "sovereignd unreachable").
# Restore leg: the phone runs ATTEMPT 58 today (verified
# 2026-11-23), so on boot failure this script restores the
# attempt 58 vendor image - the image proven running on the
# device now.
# Gates: image size+hash, restore image on hand by hash, serial.
# On boot failure: fastboot getvar log to Desktop FIRST, then
# auto-restore attempt 58 and reboot.
$ErrorActionPreference = "Continue"
$serial = "YOUR_DEVICE_SERIAL"
$img = Join-Path $PSScriptRoot "sovereign_attempt59_vendor.img"
$imgHash = "c5a3c619c48a1d16f6161bfb19eb7aa51f830636d42e1aafa804b5de9f48dd0e"
$imgSize = 823058432
$restoreHash = "9cd15843818afc8ce197f0d4da60b814c5a3b1149675f853b56b57652a11d2f6"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the built attempt 59 image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Attempt 59 image verified (size + SHA-256)."

# Gate 2 - the attempt 58 restore image is on hand, proven by
# hash, before anything touches the phone. First candidate is the
# known copy inside the attempt 58 package on the Seagate; then a
# copy next to this script; then any matching .img under
# Downloads / Desktop.
$restore = $null
$candidates = @()
$known = "F:\Sovereign\attempt58-package\sovereign_attempt58_vendor.img"
if (Test-Path $known) { $candidates += Get-Item $known }
$local = Join-Path $PSScriptRoot "sovereign_attempt58_vendor.img"
if (Test-Path $local) { $candidates += Get-Item $local }
$candidates += Get-ChildItem (Join-Path $env:USERPROFILE "Downloads") -Filter *.img -File -ErrorAction SilentlyContinue
$candidates += Get-ChildItem (Join-Path $env:USERPROFILE "Desktop") -Filter *.img -File -ErrorAction SilentlyContinue
foreach ($c in $candidates) {
  if ((Get-FileHash $c.FullName -Algorithm SHA256).Hash.ToLower() -eq $restoreHash) { $restore = $c.FullName; break }
}
if (-not $restore) { Fail "attempt 58 restore image not found by hash - do not flash" }
Write-Host "Attempt 58 restore image verified by hash: $restore"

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
  Write-Host "Boot completed on attempt 59."
  Write-Host "Next: Anon runs the Root Checker proof - it should knock, the Sovereign grant prompt should appear, and Allow should earn uid=0."
  exit 0
}

# Boot failure - getvar log FIRST, then auto-restore attempt 58.
Write-Host "BOOT DID NOT COMPLETE - capturing getvar log and auto-restoring attempt 58..."
Write-Host "If the phone is stuck, hold Power + Volume Down until the bootloader screen appears; this script is waiting for it."
$back = $false
for ($i = 0; $i -lt 60; $i++) {
  $d = (fastboot devices 2>&1 | Out-String)
  if ($d -match [regex]::Escape($serial)) { $back = $true; break }
  if ($i -eq 0) { adb -s $serial reboot bootloader 2>&1 | Out-Null }
  Start-Sleep 2
}
if (-not $back) { Fail "phone not back in fastboot - restore NOT attempted; tell Anon" }
$log = "$env:USERPROFILE\Desktop\attempt59-getvar-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
fastboot -s $serial getvar all 2>&1 | Out-File $log
Write-Host "getvar log saved: $log"
fastboot -s $serial flash vendor $restore
if ($LASTEXITCODE -ne 0) { Fail "restore flash failed (exit $LASTEXITCODE) - tell Anon" }
fastboot -s $serial reboot 2>&1 | Out-Null
Write-Host "Attempt 58 restored and rebooting. Send Anon the getvar log file from the Desktop."
