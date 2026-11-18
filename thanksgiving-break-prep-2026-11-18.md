# Thanksgiving-break prep — prepared overnight 2026-11-18 (VM-side only, nothing flashed or changed)

Break context: Nathanael's pacing call (Nov 15) parked the big items to Thanksgiving
break. Beta Round One gate date is still Fri Dec 11, 2026. This note consolidates the
three source docs; where they disagree, the flags are in section (d).

## (a) Packaged and ready — Attempt 58 flash
- Package on disk, verified 2026-11-18: `~/workspace/sovereign/test-images/attempt58-package.zip`,
  418,811,123 bytes, SHA-256 `3709ecc03c8753221b94b1fa98bdb2de1f79827a805b211b07e9b9cfc0d75b6f`
  (matches the build record). Vendor image inside the build set:
  `sovereign_attempt58_vendor.img`, SHA-256 `9cd15843818afc8ce197f0d4da60b814c5a3b1149675f853b56b57652a11d2f6`.
- Content: policy-only — Stage A.34 → A.36 cumulative (A.35 OTA block-device grant rides
  inside; A.36 = sovereignd { add_name remove_name write } on system_data_file dirs +
  { create write setattr rename unlink } on files, for the /data/local/su plant).
  Daemon unchanged (v0.8.3). Attempt 58 has never been flashed or booted.
- Acceptance legs (keep separate, per the Nov 14 run sheet):
  - **A.36 leg:** boot → check the /data/local/su plant (`ls -Z /data/local/su` =
    system_data_file; daemon status shim_install_local = ok) → AFWall+ run with daemon
    log + logcat open.
  - **A.35 leg:** slot-B OTA dry run — non-running slot's vendor partition only,
    hash-checked write + read-back verify.
  - Root verdict must read SOVEREINED / PROVEN with zero unexpected denials.
- Logs every time (standing order): `fastboot getvar all` to a file at any fastboot
  fallback BEFORE restoring; fresh `adb bugreport` after every restore.
- Settle before flashing, do not assume: the phone's current proven state. Last proven
  running = Attempt 57. Whether the Nov 13 unroot package was ever run is still
  unreported — confirm on-device state first.
- Physical Straight Talk SIM fallback kit ($4.88 BYOP SIM-only, kept UNactivated) is
  the pre-flash errand if not already bought — a wipe with "Erase downloaded SIMs"
  checked would kill the working eSIM.

## (b) R2 diagnosis — first steps, in order
Source: `worker/beta-r2-diagnosis-2026-11-11.md`. Already proven, do NOT re-test:
token, roster, installId, KV-settling theory (dead). The failing leg is purely the R2
read — download returned the Worker's own 404 "build not found" while 12/13 founder
checks passed. Stop at the first check that explains it.
1. **KV `meta:latest`:** Cloudflare dashboard → KV namespace `sovereign-beta-roster`
   (id 622b59860b784e1fb628cc24d5c175b6) → copy `objectKey` character-for-character.
   (It still holds test values 9998/9999; missing objectKey falls back to
   `sovereign-beta.apk`.)
2. **R2 Objects tab:** bucket `sovereign-beta` → exact object key (name, case, any
   prefix). Compare character-for-character with step 1.
3. **Wrangler round-trip:** `wrangler r2 object get sovereign-beta/sovereign-beta.apk
   --file=roundtrip.apk`, compare hash/size to the uploaded payload; note which
   account/bucket wrangler is authenticated against.
4. **Deployed binding:** Workers → sovereign-worker → Settings → Bindings — confirm
   `BETA_BUCKET` is bound to the bucket literally named `sovereign-beta`.
5. Only if 1–4 all line up: re-run the joint live sequence from
   `worker/README-beta-deploy.md` (issue → set latest → upload → redeem → download →
   hash compare) and capture which step's value diverges.
Fixes per the doc's decision tree: step 1≠2 → re-set meta:latest (no redeploy);
step 2 empty despite put exit 0 → wrong account/bucket, re-auth/re-put;
step 4 wrong → rebind + redeploy + download-only retest.

## (c) Sage local URL fix — state
- Draft complete: `sage-local-url-fix-draft-2026-11-16.md`. The emulator-only default
  `http://10.0.2.2:1234/v1/chat/completions` is hard-coded in THREE places (Settings
  field in Sovereign.kt ~line 9859; SageAI.kt line 19 fallback; SageAI.kt line 149
  blank-URL fallback). Fixing only the Settings field would leave the fallbacks live.
- **Waiting on Nathanael's A/B pick — not chosen for him, fix NOT applied:**
  A = `http://127.0.0.1:1234/v1/chat/completions` (adb reverse route) ·
  B = blank default, he types his PC's LAN IP.
  (The choice was put to him Nov 16 ~19:52 EST; unanswered as of this prep.)
- At delivery: verify the exact lines in the LIVE PC project first
  (A:\AndroidStudioProjects\Sovereign\...\Sovereign.kt and SageAI.kt), then deliver
  the pure-code edit, one file per message. MODEL: Flash. The encrypted-storage move
  for Sage keys is a separate menu item — keep it separate.

## (d) Stale or contradicted items found in the source docs
- **Run sheet is a Nov 14 artifact.** Its session didn't run as planned (deferred by
  the Nov 15 pacing call); its items 1–2 are now the break agenda above. Its
  "Not on this card" line (Huntingdon Dental Care retry Tue Nov 17, 9:30 AM) is past
  and not Sovereign work. Its §0a PC-side Sovereign.kt `Get-FileHash` check (should
  end …d5e2) is still owed — no file here can settle it.
- **Run sheet §1 compresses the R2 checklist to 2 checks.** The diagnosis doc has 5
  ordered checks plus a decision tree; the doc governs, not the run-sheet summary.
- **R2 diagnosis doc header is dated by its original plan** ("prepared 2026-11-10, for
  the Friday Nov 13 hackathon", filename says 2026-11-11). Nothing in the files
  supersedes it; treat content as current, dates as history.
- **Sage draft status line is slightly stale.** It says Nathanael "has not picked
  this item yet from the Nov 15 small-stuff menu" — the A/B choice was in fact
  delivered to him on Nov 16 and is simply unanswered. Either way: no pick, no fix.
  The draft's line numbers come from VM mirror copies; the live-PC verification it
  calls for is still owed at delivery time.
- **Uncertainty flagged, not guessed:** whether the Nov 13 unroot was ever run, and
  the PC-side Sovereign.kt hash — both need device/PC evidence at break time, not
  assumptions from these docs.
