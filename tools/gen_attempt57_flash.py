"""Generate attempt57-flash.ps1 from the standing gate checklist
(AGENTS.md): image size+SHA-256 gate with the hash computed from
the built image here (never hand-typed), attempt-15 restore
located by hash before anything touches the phone, serial gate,
fastbootd gate, flash gated on fastboot's own exit code, boot
watch, and on boot failure the getvar log is captured FIRST and
the restore auto-flashes. $ErrorActionPreference stays Continue
(never Stop around native exes). ASCII-only + UTF-8 BOM.
Emits attempt57-flash.ps1 and attempt57-command.txt (the same
text also ships inside the package as RUN-COMMAND.txt)."""

import hashlib, pathlib

WS = pathlib.Path.home() / "workspace/sovereign"
IMG = WS / "test-images/sovereign_attempt57_vendor.img"
IMG_SIZE = IMG.stat().st_size
IMG_SHA = hashlib.sha256(IMG.read_bytes()).hexdigest()
print("attempt57 image:", IMG_SIZE, "bytes  sha256:", IMG_SHA)
assert IMG_SIZE == 823058432

PS1_TEMPLATE = r"""# Sovereign - Attempt 57 flash script (daemon v0.8.3; policy Stage A.34 unchanged)
# Attempt 57 = attempt 56 with exactly one payload swapped: the
# daemon, v0.8.2 -> v0.8.3. The policy stays Stage A.34 and the
# su shim is byte-identical to attempts 54-56. The v0.8.3 change
# is Module v2: module installs move daemon-side. A new
# module-install-zip verb takes the picked module zip's
# shared-storage path; sovereignd reads the zip itself with a
# new self-contained in-daemon zip reader, validates every
# entry (zip-slip guard, declared-size caps, CRC-32 per entry)
# and module.prop daemon-side, extracts root-side into
# modules-incoming, and installs through the same
# install_from_incoming path that already works - deleting the
# root cause of the five-time-broken app-side staging chain.
# The parked-grant reap fix from v0.8.2 carries over unchanged.
# Daemon suite 101/101. This supersedes attempt 56.
# Gates: image size+hash, restore image on hand by hash, device serial.
# On boot failure: fastboot getvar log to Desktop FIRST, then
# auto-restore the attempt 15 vendor image and reboot. Paste the
# whole file into PowerShell and press Enter.
$ErrorActionPreference = "Continue"
$serial = "YOUR_DEVICE_SERIAL"
$img = Join-Path $PSScriptRoot "sovereign_attempt57_vendor.img"
$imgHash = "__IMG_SHA__"
$imgSize = __IMG_SIZE__
$restoreHash = "d372b3f5f40fa24709ebd7a559400a5a325381f7fbaa93a1659000c9ad0e7169"
function Fail($msg) { Write-Host "STOP: $msg"; exit 1 }

# Gate 1 - the image on disk is exactly the built attempt 57 image.
if (-not (Test-Path $img)) { Fail "image not found next to this script: $img" }
if ((Get-Item $img).Length -ne $imgSize) { Fail "image size mismatch - do not flash" }
if ((Get-FileHash $img -Algorithm SHA256).Hash.ToLower() -ne $imgHash) { Fail "image hash mismatch - do not flash" }
Write-Host "Attempt 57 image verified (size + SHA-256)."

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
  Write-Host "Boot completed on attempt 57."
  Write-Host "Next: in Sovereign, install Battery Guardian from its module zip - the daemon now unpacks and installs it itself (Module v2). Then reboot and send Anon a support bundle either way."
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
$log = "$env:USERPROFILE\Desktop\attempt57-getvar-$(Get-Date -Format yyyyMMdd-HHmmss).txt"
fastboot -s $serial getvar all 2>&1 | Out-File $log
Write-Host "getvar log saved: $log"
fastboot -s $serial flash vendor $restore
if ($LASTEXITCODE -ne 0) { Fail "restore flash failed (exit $LASTEXITCODE) - tell Anon" }
fastboot -s $serial reboot 2>&1 | Out-Null
Write-Host "Attempt 15 restored and rebooting. Send Anon the getvar log file from the Desktop."
"""

assert "__IMG_SHA__" in PS1_TEMPLATE and "__IMG_SIZE__" in PS1_TEMPLATE
PS1 = PS1_TEMPLATE.replace("__IMG_SHA__", IMG_SHA).replace("__IMG_SIZE__", str(IMG_SIZE))
PS1.encode("ascii")  # fails loudly on any non-ASCII char
assert "\r" not in PS1
assert "$ErrorActionPreference = \"Continue\"" in PS1
assert "$ErrorActionPreference = \"Stop\"" not in PS1
out = WS / "test-images/attempt57-flash.ps1"
out.write_bytes(b"\xef\xbb\xbf" + PS1.encode("ascii"))
print("wrote", out, out.stat().st_size, "bytes")

CMD = """Attempt 57 - run command (paste into PowerShell):

Expand-Archive "$env:USERPROFILE\\Desktop\\attempt57-package.zip" -DestinationPath "$env:USERPROFILE\\Desktop\\attempt57-package" -Force; powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\attempt57-package\\attempt57-flash.ps1"

Already extracted? Just run the script:

powershell -ExecutionPolicy Bypass -File "$env:USERPROFILE\\Desktop\\attempt57-package\\attempt57-flash.ps1"
"""
cmd_bytes = CMD.encode("ascii")
(WS / "test-images/attempt57-command.txt").write_bytes(cmd_bytes)
(WS / "test-images/RUN-COMMAND.txt").write_bytes(cmd_bytes)
print("wrote attempt57-command.txt + RUN-COMMAND.txt", len(cmd_bytes), "bytes each")
print("RUN-COMMAND text:")
print(CMD)
