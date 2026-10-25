#!/usr/bin/env python3
import hashlib, pathlib, struct
TI = pathlib.Path("/home/hatch/workspace/sovereign/test-images")
RECON = pathlib.Path("/home/hatch/workspace/sovereign/recon/2026-10-24/images")
A15_IMG = hashlib.sha256((TI/"sovereign_attempt15_vendor.img").read_bytes()).hexdigest().upper()
assert A15_IMG == "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169", A15_IMG
A14_IMG = hashlib.sha256((TI/"sovereign_attempt14_vendor.img").read_bytes()).hexdigest().upper()
assert A14_IMG == "8A1AE6D0B81BB011E0C32ACB31B94075B973E936E951821A10C85F1A1CF42D9C", A14_IMG
_patch_bytes = (TI/"attempt15-vendor.patch").read_bytes()
PATCH_SHA = hashlib.sha256(_patch_bytes).hexdigest().upper()
PATCH_BLOCKS = struct.unpack_from("<I", _patch_bytes, 0)[0]
_stock_path = RECON/"vendor.img"
if _stock_path.exists():
    STOCK_IMG = hashlib.sha256(_stock_path.read_bytes()).hexdigest().upper()
    assert STOCK_IMG == "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C", STOCK_IMG
else:
    STOCK_IMG = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"
print("A15 image:", A15_IMG)
print("A14 restore:", A14_IMG)
print("patch sha:", PATCH_SHA, "blocks:", PATCH_BLOCKS)
print("stock:", STOCK_IMG)

script = r'''# Sovereign - Attempt 15 flash script (Stage A: sovereignd runs in its OWN SELinux domain)
# Attempt 15 = daemon v0.5.2 + sovereignd_exec inode label + Stage A patched
# precompiled_sepolicy. THE NO-DOWNLOAD ROUTE: your factory zip already contains
# vendor.img as a plain entry. This script extracts ONLY vendor.img from it (Windows'
# built-in tar reads the big zip), hash-verifies it as factory stock, applies
# attempt15-vendor.patch (already in your Downloads - the patch file itself is
# hash-verified before it is applied), hash-verifies the patched image, proves the
# attempt-14 restore image is on hand by hash BEFORE flashing, and flashes via fastbootd.
# If the attempt-15 boot fails, the script saves a fastboot getvar log to the Desktop
# FIRST, then auto-restores the ATTEMPT 14 vendor image (the last known-good state).
# Peak extra disk during the run is ~4.7 GB (a temp copy of the inner image zip, deleted
# by the script itself); SovA11 ends holding ~2.5 GB (stock + patched + restore vendor).
# Any failed check STOPs safely.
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
function Invoke-A15 {
    $serial = "YOUR_DEVICE_SERIAL"
    $wantA15 = "__A15IMG__"
    $wantA14 = "__A14IMG__"
    $wantStock = "__STOCKIMG__"
    $wantPatch = "__PATCHSHA__"
    $dl = Join-Path $env:USERPROFILE "Downloads"
    $desk = [Environment]::GetFolderPath("Desktop")
    $work = Join-Path $desk "SovA11"
    if (-not (Test-Path $work)) { New-Item -ItemType Directory -Path $work | Out-Null }
    $a15 = Find-ByHashAny @($dl, $desk, $work) "img" $wantA15
    if ($a15) { Write-Host "Patched vendor image found: $a15" }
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
    if (-not $a15) {
        $patch = $null
        foreach ($candp in @((Join-Path $dl "attempt15-vendor.patch"), (Join-Path $desk "attempt15-vendor.patch"), (Join-Path $work "attempt15-vendor.patch"))) {
            if (Test-Path $candp) { $patch = $candp; break }
        }
        if (-not $patch) { Write-Host "STOP: attempt15-vendor.patch not found in Downloads, Desktop, or SovA11. Save the patch file Anon sent, then run again."; return }
        if ((Get-FileHash $patch -Algorithm SHA256).Hash -ne $wantPatch) { Write-Host "STOP: attempt15-vendor.patch failed its own hash check - this is not the patch Anon built. Nothing was flashed."; return }
        Write-Host "Patch verified: $patch"
        $built = Join-Path $work "vendor_a15.img"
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
        if ((Get-FileHash $built -Algorithm SHA256).Hash -ne $wantA15) { Write-Host "STOP: patched image failed its hash check. Nothing was flashed."; return }
        $a15 = $built
        Write-Host "Patched vendor built and hash-verified: $a15"
    }
    $restore = Find-ByHashAny @($dl, $desk, $work) "img" $wantA14
    if (-not $restore) { Write-Host "STOP: the attempt-14 vendor image (the auto-restore target) was not found by hash in Downloads, Desktop, or SovA11. Nothing was flashed."; return }
    Write-Host "Restore target (attempt 14 vendor) verified: $restore"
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
    Write-Host "In fastbootd. Flashing attempt 15 vendor..."
    fastboot flash vendor $a15
    fastboot --set-active=a
    fastboot reboot
    if (-not (Wait-Boot "attempt 15")) {
        if ((fastboot devices) -match $serial) {
            fastboot getvar all 2>&1 | Out-File "$desk\fastboot-log-a15.txt"
            if (Enter-FastbootD) {
                Write-Host "Boot failed - auto-restoring ATTEMPT 14 vendor (log saved first: fastboot-log-a15.txt on Desktop)."
                fastboot flash vendor $restore
                fastboot --set-active=a
                fastboot reboot
                if (Wait-Boot "restore") { Write-Host "RESTORED: attempt 14 vendor back, Android booted. Attempt 15 did not boot - log on Desktop: fastboot-log-a15.txt" }
                else { Write-Host "PROBLEM: attempt 14 vendor flashed but Android not confirmed up. Do not flash anything else - tell Anon exactly what the phone shows." }
                return
            }
        }
        Write-Host "PROBLEM: boot not confirmed and the phone is not answering in fastboot. Do not flash anything else - tell Anon exactly what the phone shows."
        return
    }
    Write-Host "ATTEMPT 15 BOOTED - sovereignd v0.5.2 now runs in its own sovereignd SELinux domain. Run: adb shell /data/local/tmp/su -c id"
}
Invoke-A15
'''
script = (script.replace("__A15IMG__", A15_IMG)
                .replace("__A14IMG__", A14_IMG)
                .replace("__STOCKIMG__", STOCK_IMG)
                .replace("__PATCHSHA__", PATCH_SHA)
                .replace("__BLOCKS__", str(PATCH_BLOCKS)))
out = TI/"attempt15-flash.txt"
open(out, "w", encoding="utf-8", newline="\r\n").write(script)
data = open(out, encoding="utf-8").read()
for h in (A15_IMG, A14_IMG, STOCK_IMG, PATCH_SHA):
    assert h in data.upper(), h
assert data.lower().rstrip().endswith("invoke-a15")
print("attempt15-flash.txt written; hashes OK")
print("A15 image:", A15_IMG)
print("A14 restore:", A14_IMG)
print("patch sha:", PATCH_SHA, "blocks:", PATCH_BLOCKS)
print("stock:", STOCK_IMG)
