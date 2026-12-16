$ErrorActionPreference = "Continue"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here
$base = "https://sovereign-worker.foxthronelabs.workers.dev"
$fails = 0
function Check($name, $cond) { if ($cond) { Write-Host "PASS: $name" } else { Write-Host "FAIL: $name"; $script:fails++ } }
function PostJson($url, $jsonText, $token) {
  $f = Join-Path $env:TEMP ("svr-body-" + [guid]::NewGuid().ToString("N") + ".json")
  [IO.File]::WriteAllText($f, $jsonText, [Text.Encoding]::ASCII)
  if ($token) { $r = (curl.exe -s -X POST $url -H "x-admin-token: $token" -H "content-type: application/json" -d "@$f") }
  else { $r = (curl.exe -s -X POST $url -H "content-type: application/json" -d "@$f") }
  Remove-Item $f -Force -ErrorAction SilentlyContinue
  return $r
}
Write-Host ""
Write-Host "=== Sovereign beta gate - download retest ==="
Write-Host ""
if (-not (Test-Path .\wrangler.toml)) { Write-Host "STOP: wrangler.toml not found here. Run this from the sovereign-worker-v2-deploy folder."; exit 1 }

$sec = Read-Host "Paste your BETA_ADMIN_TOKEN from LastPass (input is hidden, nothing is saved)" -AsSecureString
$token = (New-Object System.Net.NetworkCredential("", $sec)).Password
if (-not $token) { Write-Host "STOP: no token entered."; exit 1 }
Write-Host "Token received ($($token.Length) characters - the value itself is never printed or saved)."

# 1. Issue a retest code
$issue = PostJson "$base/beta/admin/issue" '{"name":"Download retest"}' $token | ConvertFrom-Json
Check "admin issue returns ok" ($issue.ok -eq $true)
$code = $issue.record.code
Write-Host "  code issued: $code  expires: $($issue.record.expiresAt)"
if (-not $code) { Write-Host "STOP: no code issued - the token may be wrong. Nothing else was changed."; exit 1 }

# 2. Dummy payload up to R2
$payloadText = "SOVEREIGN BETA GATE DOWNLOAD RETEST PAYLOAD - not a real APK"
[IO.File]::WriteAllText("$here\retest-build.apk", $payloadText, [Text.Encoding]::ASCII)
$hash = (Get-FileHash .\retest-build.apk -Algorithm SHA256).Hash.ToLower()
npx --yes wrangler@latest r2 object put sovereign-beta/sovereign-beta.apk --remote --file=retest-build.apk | Out-Null
Check "test payload uploaded to R2" ($LASTEXITCODE -eq 0)

# 3. Latest points at the payload
$latestJson = '{"versionCode":9998,"versionName":"0.0-retest","objectKey":"sovereign-beta.apk","sha256":"' + $hash + '","changelog":"download retest build"}'
$latest = PostJson "$base/beta/admin/latest" $latestJson $token | ConvertFrom-Json
Check "admin latest set" ($latest.ok -eq $true)

# 4. Redeem as a test install
$redeemJson = '{"code":"' + $code + '","installId":"founder-retest-install"}'
$redeem = PostJson "$base/beta/redeem" $redeemJson $null | ConvertFrom-Json
Check "redeem ok" ($redeem.ok -eq $true)

# 5. Give the roster write a few seconds to settle worldwide, then download
Write-Host "  waiting 5 seconds for the roster write to settle..."
Start-Sleep -Seconds 5
curl.exe -s -o retest-download.apk $redeem.downloadUrl
$dlHash = (Get-FileHash .\retest-download.apk -Algorithm SHA256).Hash.ToLower()
Check "downloaded hash matches after settle" ($dlHash -eq $hash)

# 6. If it still mismatches, wait and retry once with a fresh URL from update
if ($dlHash -ne $hash) {
  Write-Host "  first download mismatched - waiting 10 more seconds and retrying with a fresh URL..."
  Start-Sleep -Seconds 10
  $upd = (curl.exe -s "$base/beta/update?installId=founder-retest-install") | ConvertFrom-Json
  if ($upd.downloadUrl) {
    curl.exe -s -o retest-download.apk $upd.downloadUrl
    $dlHash = (Get-FileHash .\retest-download.apk -Algorithm SHA256).Hash.ToLower()
  }
  Check "downloaded hash matches on retry" ($dlHash -eq $hash)
  if ($dlHash -ne $hash) {
    $item = Get-Item .\retest-download.apk
    Write-Host "  evidence: downloaded file is $($item.Length) bytes; payload was $($payloadText.Length) bytes."
    Write-Host "  evidence: first bytes of the downloaded file:"
    Write-Host (Get-Content .\retest-download.apk -Raw).Substring(0, [Math]::Min(200, $item.Length))
  }
}

# 7. Revoke and confirm inactive
$revokeJson = '{"code":"' + $code + '"}'
$rev = PostJson "$base/beta/admin/revoke" $revokeJson $token | ConvertFrom-Json
Check "admin revoke ok" ($rev.ok -eq $true)
$upd2 = (curl.exe -s "$base/beta/update?installId=founder-retest-install") | ConvertFrom-Json
Check "update inactive after revoke" ($upd2.active -eq $false)

# 8. Clean the payload out of the bucket no matter what
npx --yes wrangler@latest r2 object delete sovereign-beta/sovereign-beta.apk --remote | Out-Null
Check "test payload removed from R2" ($LASTEXITCODE -eq 0)
if ($fails -eq 0) { Remove-Item .\retest-build.apk, .\retest-download.apk -Force -ErrorAction SilentlyContinue }
else { Write-Host "  local retest files kept in this folder as evidence." }

Write-Host ""
if ($fails -eq 0) { Write-Host "ALL CHECKS PASSED - downloads deliver the exact bytes." }
else { Write-Host "$fails CHECK(S) FAILED - send this whole window to Anon." }
$token = $null
