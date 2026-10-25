#!/usr/bin/env python3
import hashlib, pathlib, struct
TI = pathlib.Path("/home/hatch/workspace/sovereign/test-images")
RECON = pathlib.Path("/home/hatch/workspace/sovereign/recon/2026-10-24/images")
A16_IMG = hashlib.sha256((TI/"sovereign_attempt16_vendor.img").read_bytes()).hexdigest().upper()
assert A16_IMG == "0D036601599B1B605D7C7E266E97CEE3B58712D402D369E49DEE11CCAD4E2E06", A16_IMG
A15_IMG = hashlib.sha256((TI/"sovereign_attempt15_vendor.img").read_bytes()).hexdigest().upper()
assert A15_IMG == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_IMG
_patch_bytes = (TI/"attempt16-vendor.patch").read_bytes()
PATCH_SHA = hashlib.sha256(_patch_bytes).hexdigest().upper()
PATCH_BLOCKS = struct.unpack_from("<I", _patch_bytes, 0)[0]
_stock_path = RECON/"vendor.img"
if _stock_path.exists():
    STOCK_IMG = hashlib.sha256(_stock_path.read_bytes()).hexdigest().upper()
    assert STOCK_IMG == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK_IMG
else:
    STOCK_IMG = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"
print("A16 image:", A16_IMG)
print("A15 restore:", A15_IMG)
print("patch sha:", PATCH_SHA, "blocks:", PATCH_BLOCKS)
print("stock:", STOCK_IMG)

script = r'''# Sovereign - Attempt 16 flash script (Stage A.1: token-dir label fix + noatsecure)
# Attempt 16 = attempt 15 + TWO fixes, both from the attempt-15 bugreport: (1) the
# /etc/sovereign directory now carries its vendor_configs_file inode label - in 15 it
# had NO SELinux label at all, sovereignd was denied entry to its own token directory
# and exited at its token gate (88 starts, 88 exits, status 3); (2) the policy is
# Stage A.1 = Stage A + exactly one entry, allow init sovereignd:process { noatsecure }.
# Daemon is still v0.5.2; the su shim and the token are unchanged.
# THE NO-DOWNLOAD ROUTE: your factory zip already contains vendor.img as a plain entry.
# This script extracts ONLY vendor.img from it (Windows' built-in tar reads the big
# zip), hash-verifies it as factory stock, applies attempt16-vendor.patch (already in
# your Downloads - the patch file itself is hash-verified before it is applied),
# hash-verifies the patched image, proves the attempt-15 restore image is on hand by
# hash BEFORE flashing, and flashes via fastbootd. If the attempt-16 boot fails, the
# script saves a fastboot getvar log to the Desktop FIRST, then auto-restores the
# ATTEMPT 15 vendor image (proven bootable). After a successful boot, the script
# itself runs the step-3 verdict check (adb shell /data/local/tmp/su -c id) and
# prints the output in its final verdict line.
# Peak extra disk during the run is ~4.7 GB (a temp copy of the inner image zip,
# deleted by the script itself); SovA11 ends holding ~3.3 GB (stock + patched +
# restore vendor). Any failed check STOPs safely.
# Paste this whole file into PowerShell and press Enter.

function Find-ByHashAny($roots, $ext, $want) {
    foreach ($root in $roots) {
        if (-not (Test-Path $root)) { continue }
        $hits = Get-ChildItem -Path $root -Recurse -Filter "*.$ext" -ErrorAction SilentlyContinue
        foreach ($h in $hits) {
            if ((Get-FileHash $h.FullName -Algorithm SHA256).Hash -eq $want) { return $h.FullName }
        }
    }
    return $null
}
function In-FastbootD {
    $v = (fastboot getvar is-userspace 2>&1 | Out-String)
    return ($v -match "is-userspace:\s*yes")
}
function Enter-FastbootD {
    if (In-FastbootD) { return $true }
    fastboot reboot fastboot | Out-Null
    for ($i = 0; $i -lt 30; $i++) { Start-Sleep -Seconds 2; if (In-FastbootD) { return $true } }
    return $false
}
function Wait-Boot($label) {
    Start-Sleep -Seconds 10
    for ($i = 0; $i -lt 45; $i++) {
        if ((adb devices) -match "YOUR_DEVICE_SERIAL") {
            if ((adb -s YOUR_DEVICE_SERIAL shell getprop sys.boot_completed) -match "1") { return $true }
        }
        if ((fastboot devices) -match "YOUR_DEVICE_SERIAL") {
            Write-Host "Phone is in fastboot/fastbootd during $label pass - boot did not reach Android."
            return $false
        }
        Start-Sleep -Seconds 4
    }
    return $false
}
function Invoke-A16 {
    $serial = "YOUR_DEVICE_SERIAL"
    $wantA16 = "__A16IMG__"
    $wantA15 = "__A15IMG__"
    $wantStock = "__STOCKIMG__"
    $wantPatch = "__PATCHSHA__"
    $dl = Join-Path $env:USERPROFILE "Downloads"
    $desk = [Environment]::GetFolderPath("Desktop")
    $work = Join-Path $desk "SovA11"
    if (-not (Test-Path $work)) { New-Item -ItemType Directory -Path $work | Out-Null }
    $a16 = Find-ByHashAny @($dl, $desk, $work) "img" $wantA16
    if ($a16) { Write-Host "Patched vendor image found: $a16" }
    $stock = Find-ByHashAny @($dl, $desk, $work) "img" $wantStock
    if (-not $stock) {
        $factory = Get-ChildItem -Path $desk -Recurse -Filter "*cp3a.261005.002.a1-factory*.zip" -ErrorAction SilentlyContinue | Where-Object { $_.FullName -notmatch "Pixel_Lab|CLEAN_BACKUP" } | Select-Object -First 1
        if (-not $factory) { Write-Host "STOP: no stock vendor image by hash, and the factory zip was not found on the Desktop. Nothing was flashed."; return }
        Write-Host "Factory zip: $($factory.FullName)"
        $entries = tar -tf $factory.FullName
        $innerName = $entries | Where-Object { $_ -match "image-.*\.zip$" } | Select-Object -First 1
        if (-not $innerName) { Write-Host "STOP: no image zip entry inside the factory zip. Nothing was flashed."; return }
        Write-Host "Extracting vendor.img from your factory zip via $innerName (a few minutes)..."
        Push-Location $work
        tar -xf $factory.FullName $innerName
        $innerPath = Join-Path $work $innerName
        if (-not (Test-Path $innerPath)) { Pop-Location; Write-Host "STOP: inner image zip did not extract. Nothing was flashed."; return }
        $entries2 = tar -tf $innerPath
        $vEntry = $entries2 | Where-Object { $_ -match "(^|/)vendor\.img$" } | Select-Object -First 1
        if (-not $vEntry) { Remove-Item $innerPath -Force; Pop-Location; Write-Host "STOP: no vendor.img entry inside the image zip. Nothing was flashed."; return }
        tar -xf $innerPath $vEntry
        Remove-Item $innerPath -Force
        Pop-Location
        $cand = Join-Path $work $vEntry
        if (-not (Test-Path $cand)) { Write-Host "STOP: vendor.img did not extract. Nothing was flashed."; return }
        if ((Get-FileHash $cand -Algorithm SHA256).Hash -ne $wantStock) { Write-Host "STOP: extracted vendor.img is not the factory stock image (hash mismatch). Nothing was flashed."; return }
        $stock = $cand
    }
    Write-Host "Stock vendor verified: $stock"
    if (-not $a16) {
        $patch = $null
        foreach ($candp in @((Join-Path $dl "attempt16-vendor.patch"), (Join-Path $desk "attempt16-vendor.patch"), (Join-Path $work "attempt16-vendor.patch"))) {
            if (Test-Path $candp) { $patch = $candp; break }
        }
        if (-not $patch) { Write-Host "STOP: attempt16-vendor.patch not found in Downloads, Desktop, or SovA11. Save the patch file Anon sent, then run again."; return }
        if ((Get-FileHash $patch -Algorithm SHA256).Hash -ne $wantPatch) { Write-Host "STOP: attempt16-vendor.patch failed its own hash check - this is not the patch Anon built. Nothing was flashed."; return }
        Write-Host "Patch verified: $patch"
        $built = Join-Path $work "vendor_a16.img"
        Copy-Item $stock $built -Force
        Write-Host "Applying the __BLOCKS__-block patch..."
        $pfs = [IO.File]::OpenRead($patch)
        $br = New-Object IO.BinaryReader($pfs)
        $count = $br.ReadUInt32()
        $tfs = [IO.File]::Open($built, [IO.FileMode]::Open, [IO.FileAccess]::Write)
        for ($k = 0; $k -lt $count; $k++) {
            $off = $br.ReadUInt64(); $len = $br.ReadUInt32(); $bytes = $br.ReadBytes($len)
            $tfs.Seek($off, [IO.SeekOrigin]::Begin) | Out-Null
            $tfs.Write($bytes, 0, $len)
        }
        $tfs.Close(); $br.Close(); $pfs.Close()
        if ((Get-FileHash $built -Algorithm SHA256).Hash -ne $wantA16) { Write-Host "STOP: patched image failed its hash check. Nothing was flashed."; return }
        $a16 = $built
        Write-Host "Patched vendor built and hash-verified: $a16"
    }
    $restore = Find-ByHashAny @($dl, $desk, $work) "img" $wantA15
    if (-not $restore) { Write-Host "STOP: the attempt-15 vendor image (the auto-restore target) was not found by hash in Downloads, Desktop, or SovA11. Nothing was flashed."; return }
    Write-Host "Restore target (attempt 15 vendor) verified: $restore"
    $seen = $false
    for ($i = 0; $i -lt 15; $i++) {
        if ((adb devices) -match $serial) { $seen = $true; break }
        Start-Sleep -Seconds 2
    }
    if (-not $seen) { Write-Host "STOP: phone $serial not in adb devices (unlock it, check the cable, tap Allow if asked)."; return }
    adb -s $serial reboot bootloader
    for ($i = 0; $i -lt 30; $i++) { Start-Sleep -Seconds 2; if ((fastboot devices) -match $serial) { break } }
    if ((fastboot devices) -notmatch $serial) { Write-Host "STOP: phone did not reach fastboot."; return }
    if (-not (Enter-FastbootD)) { Write-Host "Could not enter fastbootd - rebooting the phone back to Android. Nothing was flashed."; fastboot reboot; return }
    Write-Host "In fastbootd. Flashing attempt 16 vendor..."
    fastboot flash vendor $a16
    fastboot --set-active=a
    fastboot reboot
    if (-not (Wait-Boot "attempt 16")) {
        if ((fastboot devices) -match $serial) {
            fastboot getvar all 2>&1 | Out-File "$desk\fastboot-log-a16.txt"
            if (Enter-FastbootD) {
                Write-Host "Boot failed - auto-restoring ATTEMPT 15 vendor (log saved first: fastboot-log-a16.txt on Desktop)."
                fastboot flash vendor $restore
                fastboot --set-active=a
                fastboot reboot
                if (Wait-Boot "restore") { Write-Host "RESTORED: attempt 15 vendor back, Android booted. Attempt 16 did not boot - log on Desktop: fastboot-log-a16.txt" }
                else { Write-Host "PROBLEM: attempt 15 vendor flashed but Android not confirmed up. Do not flash anything else - tell Anon exactly what the phone shows." }
                return
            }
        }
        Write-Host "PROBLEM: boot not confirmed and the phone is not answering in fastboot. Do not flash anything else - tell Anon exactly what the phone shows."
        return
    }
    Write-Host "Attempt 16 booted. Running the step-3 verdict check: adb shell /data/local/tmp/su -c id"
    $suOut = ""
    for ($t = 0; $t -lt 3; $t++) {
        $suOut = (adb -s $serial shell /data/local/tmp/su -c id 2>&1 | Out-String).Trim()
        if ($suOut -match "uid=0") { break }
        Start-Sleep -Seconds 3
    }
    if ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 16 BOOTED + SU ANSWERS - STEP 3 COMPLETE: Sovereign's own su returned: $suOut"
    } else {
        Write-Host "ATTEMPT 16 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"
    }
}
Invoke-A16
'''
script = (script.replace("__A16IMG__", A16_IMG)
                .replace("__A15IMG__", A15_IMG)
                .replace("__STOCKIMG__", STOCK_IMG)
                .replace("__PATCHSHA__", PATCH_SHA)
                .replace("__BLOCKS__", str(PATCH_BLOCKS)))
out = TI/"attempt16-flash.txt"
open(out, "w", encoding="utf-8", newline="\r\n").write(script)
data = open(out, encoding="utf-8").read()
for h in (A16_IMG, A15_IMG, STOCK_IMG, PATCH_SHA):
    assert h in data.upper(), h
assert data.lower().rstrip().endswith("invoke-a16")
print("attempt16-flash.txt written; hashes OK")
print("A16 image:", A16_IMG)
print("A15 restore:", A15_IMG)
print("patch sha:", PATCH_SHA, "blocks:", PATCH_BLOCKS)
print("stock:", STOCK_IMG)
