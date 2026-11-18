# Saturday Nov 14, 2026 — Sovereign session run sheet (starts ~11:00 AM EST)

Deferred from Friday Nov 13 hackathon night by Nathanael's call; he confirmed the 11 AM Saturday start on Nov 14 (~12:05 AM EST: "we will do the app later today" / "well start around 11 am").

## New since Friday's sheet — do these first

### 0a. Open the project at its NEW home and prove the file
- Project moved overnight: `A:\AndroidStudioProjects\Sovereign` (robocopy 2,459/2,459 files, 0 failed; hidden-file count re-verified at exactly 2,459; C: original deleted by him). Do NOT open the old C: path — Studio showing "nothing found" just means no project is loaded.
- Hash check he deferred ("ill do it later"): 
  `Get-FileHash "A:\AndroidStudioProjects\Sovereign\app\src\main\java\com\sovereign\app\Sovereign.kt"` — should end in `…d5e2`, matching the uploaded file Anon audited.
- Then let it index/sync and Build → Rebuild Project. Whatever stays red in the actual Problems list after that is real. The audit of the uploaded Sovereign.kt (10,774 lines) found the file structurally clean — braces/parens/brackets balanced, no duplicate imports/functions, PatchBootScreen complete — so most of the overnight red is expected to be indexing fallout from the full C: drive + the move, not code.

### 0b. C: drive is still nearly full — flag, don't rabbit-hole
- After the move C: had only 4.51 GB free on a ~929 GB drive; the project was only 264 MB, so the big consumer is still unidentified (October's suspect was the Desktop games folder — measure, don't assume).
- If Studio indexing/build struggles, run the WizTree scan of C: and screenshot the top folders before deleting anything. Not a session blocker unless builds fail.

### 0c. The four known Sovereign.kt issues are still in the file (from the Nov 8 review, re-verified in last night's audit)
1. Unroot button (~line 6857) — old Magisk-era code; cannot unroot vendor-based root.
2. Sage API keys (lines 9857–9940) — saved raw in plain settings storage, not the encrypted Vault. Nothing exposed (no key ever entered), but must be fixed before beta.
3. Local model address (line 9859) — defaults to 10.0.2.2, emulator-only; a real phone can't reach it.
4. AdBlock (~line 2035) — copies hosts into a Magisk module folder Sovereign doesn't mount; block duplicated 6× across styles.
Plus warnings: 16 `magisk --sqlite` calls (dead on a Sovereign-only phone) and 14 empty catch blocks.
These are fix candidates for this session only if he picks them — the card order below is still his Friday order.

## Original card (unchanged order)

### 1. Beta R2 download diagnosis (the Dec 11 gate)
Checklist: `~/workspace/sovereign/worker/beta-r2-diagnosis-2026-11-11.md`
- Check 1: Cloudflare dashboard → KV namespace `sovereign-beta-roster` → key `meta:latest` → copy `objectKey` character-for-character.
- Check 2: R2 bucket `sovereign-beta` → Objects tab → exact object key. Compare.
- Stop at the first check that explains the 404 ("build not found" — 12 of 13 founder checks passed Nov 10). Do NOT re-test token, roster, installId, KV settling.

### 2. Attempt 58 flash — two test legs, kept separate
Package verified on disk Nov 12: `~/workspace/sovereign/test-images/attempt58-package.zip`, 418,811,123 bytes, hash matches build record; posted in the Sovereign Attempts thread only.
Logs every time: `fastboot getvar all` to a file at any fastboot fallback BEFORE restoring; fresh `adb bugreport` after every restore.
- **A.36 leg:** boot → check /data/local/su plant → AFWall+ with daemon log + logcat open.
- **A.35 leg:** slot-B OTA dry run, non-running slot's vendor partition only.
- Open question to settle at flash time, not assumed: whether the Nov 13 unroot was ever run is unreported, so confirm the phone's current proven state before flashing (last proven = Attempt 57; Attempt 58 has never been flashed or booted).

### 3. Session close (standing orders)
- VM-side GitHub sync (Studio pushes its own rounds).
- Proactive Muse usage-% report.

## Not on this card
- No new features (scope freeze to Beta Round One, Dec 11, 2026). Fridays left: Nov 20, Nov 27, Dec 4 — plus today.
- Huntingdon Dental Care retry is scheduled Tue Nov 17, 9:30 AM (cron exists) — not today.
