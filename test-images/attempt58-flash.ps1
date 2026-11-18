# Sovereign - Attempt 58 flash script (daemon v0.8.3 unchanged; policy Stage A.34 -> A.36)
# Attempt 58 = attempt 57 with exactly one payload swapped: the
# policy, Stage A.34 -> A.36. The daemon stays v0.8.3 and the
# su shim is byte-identical to attempts 54-57. Stage A.36 is
# the su-plant rung: exactly two grants merged into the
# sovereignd -> system_data_file keys Stage A.10 created -
# dir { add_name remove_name write } and file { create write
# setattr rename unlink } - so the daemon's boot plant of its
# second su copy at /data/local/su (refused by SELinux since
# Attempt 55) can finally land. Stage A.35's OTA Survival
# block-device grant rides along cumulatively, untouched.
# No new types, no new avtab entries (pure merge).
# Policypatch suite 66/66, check (cc) pins the merge shape.
# This supersedes attempt 57.
# Gates: image size+hash, restore image on hand by hash, device serial.
# On boot failure: fastboot getvar log to Desktop FIRST, then
# auto-restore the attempt 15 vendor image and reboot. Paste the
# whole file into PowerShell and press Enter.
$ErrorActionPreference = "Continue"
$serial = "YOUR_DEVICE_SERIAL"
$img = Join-Path $PSScriptRoot "sovereign_attempt58_vendor.img"
$imgHash = "9cd15843818afc8ce197f0d4da60b814c5a3b1149675f853b56b57652a11d2f6"
$imgSize = 823058432
$restoreHash = "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the built attempt 58 image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Attempt 58 image verified (size + SHA-256)."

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
  Write-Host "Boot completed on attempt 58."
  Write-Host "Next: check the /data/local/su plant landed (support bundle shows shim_install_local), then run AFWall+ and watch whether it reaches the daemon now. Send Anon a support bundle and a fresh bugreport either way."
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
$log = "$env:USERPROFILE\Desktop\attempt58-getvar-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
fastboot -s $serial getvar all 2>&1 | Out-File $log
Write-Host "getvar log saved: $log"
fastboot -s $serial flash vendor $restore
if ($LASTEXITCODE -ne 0) { Fail "restore flash failed (exit $LASTEXITCODE) - tell Anon" }
fastboot -s $serial reboot 2>&1 | Out-Null
Write-Host "Attempt 15 restored and rebooting. Send Anon the getvar log file from the Desktop."
