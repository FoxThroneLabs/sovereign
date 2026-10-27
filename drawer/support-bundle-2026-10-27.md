# Support bundle — spec (founder-approved contents, 2026-10-27)

Origin: Veyra take #2 from the 2026-10-25 study, promoted 2026-10-27
("one-tap support bundle" — pick #1), contents list approved by the
founder the same night ("nope add em" — every item below is in).
Status: ADDED — rides the Beta Round One rails. User-facing name:
"Support bundle" (Settings).

## UX

- Settings → **Create support bundle** button.
- App assembles a single `.zip`, then offers the Android share sheet
  (tester sends it wherever they talk to us — Discord, email).
- Optional second step on the same screen: **Send to Sovereign** —
  uploads the same zip to the Worker crash channel. Upload is per-tap
  and explicit; nothing is ever sent silently.
- **Save to Downloads (added 2026-10-27, founder field report):** v1
  shipped share-only; the founder had to share the zip to himself to
  get the file out. After a build, the card offers BOTH Share and
  **Save to Downloads** (MediaStore Downloads insert, API 29+; older
  APIs fall back to Share with the reason shown). A tester must be
  able to keep the file without sending it anywhere.

## Contents (exactly the approved list)

### Device & build
- Device model, Android build fingerprint, active slot
- Bootloader state (labeled "as reported" — props can be spoofed)
- SELinux mode via plain `getenforce` (never via the daemon)
- Sovereign app version + install/update time
- Daemon version (from the daemon `status` answer)
- Running SELinux policy file hash (SHA-256 of precompiled_sepolicy;
  if unreadable, the honesty section says so)

### Daemon evidence
- Daemon status snapshot (existing `status` / `boot-state` commands)
- Tail of `daemon.log` (existing `get-log-tail` command — no daemon
  change needed for v1)
- Superuser grant count (real counter once Grants lands; until then
  the honest value, 0, labeled as such)

### App evidence
- Sovereign logcat slice (app process lines, incl. `SovereignSu`)
- Root verdict snapshot: RootProviders tier + detail string, socket
  knock result, exec proof output verbatim (`uid=0(root)` line)
- Vault status: counts only — entries / codes / passkeys.
  **Never contents, never seeds, never the recovery phrase.**

### Honesty section (`UNAVAILABLE.txt` inside the zip)
- Lists anything the bundle could not read, by name, with the reason
  (e.g. "kernel log / AVC denials — kernel log is locked on this
  device, even to sovereignd"). Missing data is declared, never faked
  and never silently omitted.

## Redaction rules (hard)

- Daemon token: presence + length only, never the value.
- Account emails, home/public IPs stripped from logs.
- Installed-package list limited to root-relevant packages
  (Sovereign, known root managers, the probe app).
- No file paths under other users' storage; no chat/message data.

## Build notes

- Assembly is app-side (Kotlin) using the existing daemon protocol —
  v1 needs NO daemon change and NO policy change.
- Zip layout: `device.txt`, `daemon-status.txt`, `daemon-log.txt`,
  `app-log.txt`, `root-verdict.txt`, `vault-status.txt`,
  `UNAVAILABLE.txt`, `manifest.json` (bundle schema version + app
  version + generated-at timestamp).
- Every fact carries the evidence-tier doctrine: PROVEN items are raw
  command output; INFERRED items are labeled `(inferred)` inline.
