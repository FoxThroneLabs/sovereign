# Sovereign - Attempt 33 flash script (daemon v0.6.0: the Grants door, daemon half)
# Attempt 32 is the current golden state (daemon
# v0.5.4, Stage A.15 policy): it boots, su answers,
# Home reads SOVEREINED, and the probe's su row
# reaches the daemon and is refused BY NAME.
# Attempt 33 changes ONLY the daemon binary:
# v0.6.0 adds the Grants door's gate - a uid with a
# persisted grant in grants.json is admitted, and a
# stranger's exec now PARKS up to 60 s while the
# daemon waits for the owner's verdict (the prompt
# UI ships with the app half; until then, with no
# grant on file, the hold simply times out into the
# same named refusal). The Stage A.15 policy, the
# shim binary, and everything else are attempt 32's,
# byte-identical. The script verdict below stays
# the su check (boot health); the REAL attempt-33
# verdict is the probe re-run afterwards: its su
# row must STILL end refused BY NAME (Show details:
# su: err root-or-shell-only) - but now only after
# the park, which is the new behavior working.
# THE NO-DOWNLOAD ROUTE: your factory zip already contains vendor.img as a plain entry.
# This script extracts ONLY vendor.img from it (Windows' built-in tar reads the big
# zip), hash-verifies it as factory stock, applies attempt33-vendor.patch (already in
# your Downloads - the patch file itself is hash-verified before it is applied),
# hash-verifies the patched image, proves the attempt-15 restore image is on hand by
# hash BEFORE flashing, and flashes via fastbootd. If the attempt 33 boot fails, the
# script saves a fastboot getvar log to the Desktop FIRST, then auto-restores the
# ATTEMPT 15 vendor image (proven bootable). After a successful boot, the script
# itself runs the step-3 verdict check (su -c id, stdin from /dev/null) and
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
function Invoke-A33 {
    $serial = "YOUR_DEVICE_SERIAL"
    $wantA33 = "7AC7336DCFB26DA886299B0C08F8EC8C0F0C8F7C9262BCDF08707C79719CB99A"
    $wantA15 = "D372B3F5F40FA24709EBD7A559400A5A325381F7FBAA93A1659000C9AD0E7169"
    $wantStock = "F85BF90FA0072BA60D31D8C7002AF135ACCA406ACE686818F4BDF8A745CE4A2C"
    $wantPatch = "8DF392E1EECD2D2A3DD67E39824AB39C9CDF213B363F328BF8AB8CDFE8DFA261"
    $dl = Join-Path $env:USERPROFILE "Downloads"
    $desk = [Environment]::GetFolderPath("Desktop")
    $work = Join-Path $desk "SovA11"
    if (-not (Test-Path $work)) { New-Item -ItemType Directory -Path $work | Out-Null }
    $a33 = Find-ByHashAny @($dl, $desk, $work) "img" $wantA33
    if ($a33) { Write-Host "Patched vendor image found: $a33" }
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
    if (-not $a33) {
        $patch = $null
        foreach ($candp in @((Join-Path $dl "attempt33-vendor.patch"), (Join-Path $desk "attempt33-vendor.patch"), (Join-Path $work "attempt33-vendor.patch"))) {
            if (Test-Path $candp) { $patch = $candp; break }
        }
        if (-not $patch) { Write-Host "STOP: attempt33-vendor.patch not found in Downloads, Desktop, or SovA11. Save the patch file Anon sent, then run again."; return }
        if ((Get-FileHash $patch -Algorithm SHA256).Hash -ne $wantPatch) { Write-Host "STOP: attempt33-vendor.patch failed its own hash check - this is not the patch Anon built. Nothing was flashed."; return }
        Write-Host "Patch verified: $patch"
        $built = Join-Path $work "vendor_a33.img"
        Copy-Item $stock $built -Force
        Write-Host "Applying the patch (10 runs)..."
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
        if ((Get-FileHash $built -Algorithm SHA256).Hash -ne $wantA33) { Write-Host "STOP: patched image failed its hash check. Nothing was flashed."; return }
        $a33 = $built
        Write-Host "Patched vendor built and hash-verified: $a33"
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
    Write-Host "In fastbootd. Flashing attempt 33 vendor..."
    fastboot flash vendor $a33
    fastboot --set-active=a
    fastboot reboot
    if (-not (Wait-Boot "attempt 33")) {
        if ((fastboot devices) -match $serial) {
            fastboot getvar all 2>&1 | Out-File "$desk\fastboot-log-a33.txt"
            if (Enter-FastbootD) {
                Write-Host "Boot failed - auto-restoring ATTEMPT 15 vendor (log saved first: fastboot-log-a33.txt on Desktop)."
                fastboot flash vendor $restore
                fastboot --set-active=a
                fastboot reboot
                if (Wait-Boot "restore") { Write-Host "RESTORED: attempt 15 vendor back, Android booted. Attempt 33 did not boot - log on Desktop: fastboot-log-a33.txt" }
                else { Write-Host "PROBLEM: attempt 15 vendor flashed but Android not confirmed up. Do not flash anything else - tell Anon exactly what the phone shows." }
                return
            }
        }
        Write-Host "PROBLEM: boot not confirmed and the phone is not answering in fastboot. Do not flash anything else - tell Anon exactly what the phone shows."
        return
    }
    Write-Host "Attempt 33 booted. Running the su verdict check: su -c id (stdin from /dev/null)"
    $suOut = ""
    for ($t = 0; $t -lt 3; $t++) {
        $suOut = (adb -s $serial shell "/data/local/tmp/su -c id < /dev/null" 2>&1 | Out-String).Trim()
        if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") { break }
        Start-Sleep -Seconds 3
    }
    if ($suOut -match "uid=0" -and $suOut -match "context=u:r:sovereignd:s0") {
        Write-Host "ATTEMPT 33 BOOTED + SU ANSWERS + CONTEXT VISIBLE - daemon v0.6.0 (Grants gate) is in on the A.15 policy. NOW THE REAL VERDICT: open the Sovereign Root Probe, re-run checks - with no grant on file its su row still ends refused BY NAME (Show details: su: err root-or-shell-only), but it now PARKS up to 60 s first while the daemon waits for a verdict - the hold IS the new behavior (the prompt UI ships with the app half). Sovereign itself should still read SOVEREINED. su returned: $suOut"
    } elseif ($suOut -match "uid=0") {
        Write-Host "ATTEMPT 33 BOOTED + SU ANSWERS (root OK) but CONTEXT NOT VISIBLE - unexpected with daemon v0.6.0. su output verbatim: $suOut"
    } else {
        Write-Host "ATTEMPT 33 BOOTED but SU FAILED - step 3 NOT complete. su output verbatim: $suOut"
    }
}
Invoke-A33
