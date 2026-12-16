$ErrorActionPreference = "Continue"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $here
Write-Host ""
Write-Host "=== Sovereign Worker v2 deploy ==="
Write-Host ""

# Gate 1: worker.js present and byte-exact
$expected = "4b0d04d75ae00818d0787a15ae7ec54a59978e46dacad215644ed1e2092b4b7d"
if (-not (Test-Path .\worker.js)) { Write-Host "STOP: worker.js not found next to this script. Extract the WHOLE zip first, then run deploy.ps1 from the extracted folder."; exit 1 }
$actual = (Get-FileHash .\worker.js -Algorithm SHA256).Hash.ToLower()
if ($actual -ne $expected) { Write-Host "STOP: worker.js hash mismatch - the file is damaged or edited. Do not deploy. Tell Anon."; Write-Host "  expected: $expected"; Write-Host "  actual:   $actual"; exit 1 }
Write-Host "Gate 1 OK: worker.js verified ($actual)"

# Gate 2: Node.js present
if (-not (Get-Command node -ErrorAction SilentlyContinue)) { Write-Host "STOP: Node.js not found. Tell Anon - do not install anything on your own."; exit 1 }
Write-Host "Gate 2 OK: Node $(node --version)"

# Step 1: Cloudflare login (opens browser only if needed - click Allow there)
$who = (npx --yes wrangler@latest whoami 2>&1 | Out-String)
if ($who -match "not authenticated|not logged in|Failed to fetch auth") {
  Write-Host "Opening Cloudflare login in your browser - sign in and click Allow..."
  npx --yes wrangler@latest login
  if ($LASTEXITCODE -ne 0) { Write-Host "STOP: login did not complete. Tell Anon."; exit 1 }
}
Write-Host "Step 1 OK: logged in to Cloudflare"

# Step 2: look up the beta roster KV namespace id (so the deploy config matches the dashboard exactly)
$kvOut = (npx --yes wrangler@latest kv namespace list 2>&1 | Out-String)
try { $kvList = $kvOut | ConvertFrom-Json } catch { Write-Host "STOP: could not read KV namespace list. Send Anon the output above."; exit 1 }
$kv = $kvList | Where-Object { $_.title -eq "sovereign-beta-roster" } | Select-Object -First 1
if (-not $kv) { Write-Host "STOP: KV namespace sovereign-beta-roster not found on this account. Tell Anon."; exit 1 }
Write-Host "Step 2 OK: KV sovereign-beta-roster id = $($kv.id)"

# Step 3: write wrangler.toml with the SAME bindings the dashboard already has
$toml = @"
name = "sovereign-worker"
main = "worker.js"
compatibility_date = "2025-06-01"

[[kv_namespaces]]
binding = "BETA_KV"
id = "$($kv.id)"

[[r2_buckets]]
binding = "BETA_BUCKET"
bucket_name = "sovereign-beta"
"@
[IO.File]::WriteAllText("$here\wrangler.toml", $toml, [Text.Encoding]::ASCII)
Write-Host "Step 3 OK: wrangler.toml written"

# Step 4: deploy
Write-Host "Deploying..."
npx --yes wrangler@latest deploy
if ($LASTEXITCODE -ne 0) { Write-Host "STOP: wrangler deploy failed. Copy the output above and send it to Anon."; exit 1 }
Write-Host "Step 4 OK: deployed"

# Step 5: live check
Start-Sleep -Seconds 5
$health = (curl.exe -s https://sovereign-worker.foxthronelabs.workers.dev/health)
$upd = (curl.exe -s "https://sovereign-worker.foxthronelabs.workers.dev/beta/update?installId=00000000-0000-0000-0000-000000000000")
Write-Host ""
Write-Host "health:      $health"
Write-Host "beta/update: $upd"
if ($upd -match '"active":\s*false') { Write-Host ""; Write-Host "SUCCESS: Worker v2 is LIVE - beta gate routes are answering." }
else { Write-Host ""; Write-Host "Deployed, but the beta route answer is unexpected. Send this whole window to Anon." }
