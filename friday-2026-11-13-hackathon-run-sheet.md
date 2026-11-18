# Friday Nov 13, 2026 hackathon — run sheet

Consolidated from Nathanael's own deferrals on Nov 12. Four Fridays remain before Beta Round One (Dec 11): Nov 13, 20, 27, Dec 4. No new features — closing gates only (scope freeze stands).

## Verified ready (checked Thu Nov 12, 2026-11-12 ~19:40 EST)

- Attempt 58 package: `~/workspace/sovereign/test-images/attempt58-package.zip`
  - 418,811,123 bytes on disk; contents verified: `sovereign_attempt58_vendor.img`, `attempt58-vendor.patch`, `attempt58-flash.ps1`, `RUN-COMMAND.txt`
  - Run command (also inside the zip): Expand-Archive to Desktop\attempt58-package, then `powershell -ExecutionPolicy Bypass -File ...\attempt58-flash.ps1`
  - A.36 policy: `~/workspace/sovereign/policypatch/out/precompiled_sepolicy.stageA36`, sha256 `1c03d22f9eb0878fca97d9de4df696977e3d1a6201ed82ea66f5f2915610eca1`
  - Policy-only attempt: daemon untouched (v0.8.3 plant code already runs every boot). A.35 (OTA Survival block-device grant) rides along cumulatively inside the A.36 policy.
  - NOT flashed yet — flash is Friday, per his call: "Build and package tonight, flash Friday at the hackathon."

## Order for the night

### 1. Beta R2 download diagnosis (the Dec 11 gate)
Checklist: `~/workspace/sovereign/worker/beta-r2-diagnosis-2026-11-11.md` — header already re-dated to Friday Nov 13.
- Start at check 1: Cloudflare dashboard → KV namespace `sovereign-beta-roster` → key `meta:latest` → copy `objectKey` character-for-character.
- Check 2: R2 bucket `sovereign-beta` → Objects tab → exact object key. Compare character-for-character with check 1.
- Stop at the first check that explains the 404. Do NOT re-test what is already proven: token, roster, installId, KV settling (12 of 13 founder checks passed Nov 10; the downloaded body was the Worker's own 404, "build not found").
- Decision tree is in the checklist (re-set latest / re-put / rebind BETA_BUCKET / escalate to a temporary admin debug route).

### 2. Attempt 58 flash — two test legs, kept separate
Logs every time (standing order): at any fastboot fallback, `fastboot getvar all` to a file BEFORE restoring; after every restore, a fresh `adb bugreport`.
- **A.36 leg:** after boot, check the /data/local/su plant (daemon status shows local plant ok; `ls -Z` confirms the label), then AFWall+ with the daemon log and logcat open. Arrivals in the log prove the beacon-plus-PATH flow; an execute denial on /data/local/su would prove AFWall execs the planted path directly. Evidence settles it either way.
- **A.35 leg:** the slot-B OTA dry run already owed. Policy: daemon may write only the non-running slot's vendor partition.

### 3. Session close (standing orders)
- GitHub sync of VM-side source (policypatch A.36 changes) — Studio pushes its own rounds; VM sync is Anon's.
- Proactive Muse usage-% report at session end.

## Not on this card
- No new board items (freeze). Fo's three ideas stay in the drawer.
- Huntingdon Dental Care retry is Tuesday Nov 17, not Friday.
