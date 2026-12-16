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
Write-Host "=== Sovereign beta gate - founder live test ==="
Write-Host ""
if (-not (Test-Path .\wrangler.toml)) { Write-Host "STOP: wrangler.toml not found here. Run this from the sovereign-worker-v2-deploy folder (extract the test zip INTO that folder)."; exit 1 }

$sec = Read-Host "Paste your NEW BETA_ADMIN_TOKEN from LastPass (input is hidden, nothing is saved)" -AsSecureString
$token = (New-Object System.Net.NetworkCredential("", $sec)).Password
if (-not $token) { Write-Host "STOP: no token entered."; exit 1 }
Write-Host "Token received ($($token.Length) characters - the value itself is never printed or saved)."

# 1. Issue a founder test code
$issue = PostJson "$base/beta/admin/issue" '{"name":"Founder live test"}' $token | ConvertFrom-Json
Check "admin issue returns ok" ($issue.ok -eq $true)
$code = $issue.record.code
Write-Host "  code issued: $code  expires: $($issue.record.expiresAt)"
if (-not $code) { Write-Host "STOP: no code issued - the token may be wrong. Nothing else was changed."; exit 1 }

# 2. Build a dummy test payload and upload it to the private bucket
$payloadText = "SOVEREIGN BETA GATE LIVE TEST PAYLOAD - not a real APK"
[IO.File]::WriteAllText("$here\test-build.apk", $payloadText, [Text.Encoding]::ASCII)
$hash = (Get-FileHash .\test-build.apk -Algorithm SHA256).Hash.ToLower()
npx --yes wrangler@latest r2 object put sovereign-beta/sovereign-beta.apk --remote --file=test-build.apk | Out-Null
Check "test payload uploaded to R2" ($LASTEXITCODE -eq 0)

# 3. Point 'latest' at the test payload
$latestJson = '{"versionCode":9999,"versionName":"0.0-test","objectKey":"sovereign-beta.apk","sha256":"' + $hash + '","changelog":"live test build"}'
$latest = PostJson "$base/beta/admin/latest" $latestJson $token | ConvertFrom-Json
Check "admin latest set" ($latest.ok -eq $true)

# 4. Redeem as a test install
$redeemJson = '{"code":"' + $code + '","installId":"founder-test-install"}'
$redeem = PostJson "$base/beta/redeem" $redeemJson $null | ConvertFrom-Json
Check "redeem ok" ($redeem.ok -eq $true)
Check "redeem reports the test build hash" ($redeem.sha256 -eq $hash)
Write-Host "  testerExpiresAt: $($redeem.testerExpiresAt)"

# 5. Download through the signed URL and compare bytes
curl.exe -s -o downloaded-test.apk $redeem.downloadUrl
$dlHash = (Get-FileHash .\downloaded-test.apk -Algorithm SHA256).Hash.ToLower()
Check "downloaded file hash matches uploaded payload" ($dlHash -eq $hash)

# 6. A different install must NOT be able to use the same code
$stealJson = '{"code":"' + $code + '","installId":"someone-else"}'
$steal = PostJson "$base/beta/redeem" $stealJson $null
Check "second install refused" ($steal -match "not available")

# 7. Update check for the bound install is active
$upd = (curl.exe -s "$base/beta/update?installId=founder-test-install") | ConvertFrom-Json
Check "update reports active for bound install" ($upd.active -eq $true)

# 8. Revoke the code
$revokeJson = '{"code":"' + $code + '"}'
$rev = PostJson "$base/beta/admin/revoke" $revokeJson $token | ConvertFrom-Json
Check "admin revoke ok" ($rev.ok -eq $true)

# 9. After revoke: update inactive, redeem refused
$upd2 = (curl.exe -s "$base/beta/update?installId=founder-test-install") | ConvertFrom-Json
Check "update inactive after revoke" ($upd2.active -eq $false)
$again = PostJson "$base/beta/redeem" $redeemJson $null
Check "redeem refused after revoke" ($again -match "not available")

# 10. Clean the test payload out of the bucket
npx --yes wrangler@latest r2 object delete sovereign-beta/sovereign-beta.apk --remote | Out-Null
Check "test payload removed from R2" ($LASTEXITCODE -eq 0)
Remove-Item .\test-build.apk, .\downloaded-test.apk -Force -ErrorAction SilentlyContinue

Write-Host ""
if ($fails -eq 0) { Write-Host "ALL CHECKS PASSED - the beta gate works end to end." }
else { Write-Host "$fails CHECK(S) FAILED - send this whole window to Anon." }
$token = $null
