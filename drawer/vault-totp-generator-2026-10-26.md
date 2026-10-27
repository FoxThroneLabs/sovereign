# Vault 2FA code generator (TOTP) — founder idea, 2026-10-26 18:21 EDT

**Status: ON THE BOARD — founder promoted it 2026-10-26 18:22 EDT,
a named exception to the scope freeze, superseding the 2026-10-21
vault-v1 TOTP exclusion (see the tension note below).**

## The idea (founder, verbatim): "We should add 2FA Code generator"

A TOTP/HOTP authenticator built into the Sovereign Vault: the Vault
gains a "Codes" section holding 2FA seeds; each entry shows the live
6-digit code with a countdown to the next window.

## Why it fits Sovereign specifically
- His own Authy REFUSES to run on his unlocked-bootloader Pixel 7
  (proven 2026-10-26 during the Google security incident) — the exact
  "password managers that refuse rooted/tampered devices" grievance
  that motivated the Vault in the first place. A generator inside his
  own vault, on his own rooted-by-him phone, cannot refuse him.
- Seeds live in the same encrypted store as passwords (Argon2id +
  AES-256-GCM), unlocked by the same Vault unlock. No third-party
  account, no sync service holding his seeds.

## Shape (design sketch, not built)
- Algorithms: TOTP (RFC 6238, SHA-1 default; SHA-256/512 variants),
  HOTP counter mode as an entry option. 6/8-digit, 30s window default.
- Entry: type/paste the base32 secret + issuer + label; QR scan to
  enroll (camera) is the expected second path — decide at build time.
- Display: code + seconds-remaining ring; tap to copy. Codes computed
  on-device from the device clock; a clock-skew warning if the device
  time is far off network time is a nice honesty touch.
- Storage: seeds are Vault items, encrypted at rest like passwords.
  Seeds NEVER leave in plaintext: the Vault's plaintext CSV transport
  must NOT carry TOTP seeds; seed export rides ONLY the encrypted
  Vault backup (same rule as the backup-reminder design).
- Coexists with passkeys (separate Vault capability, already working).

## Settled-rule tension (recorded, founder's call)
The 2026-10-21 Vault scope said "no autofill/TOTP/passkeys in v1 of
the vault" — passkeys already superseded that line by his later
direction. Promoting this feature supersedes the TOTP exclusion the
same way. If it stays in the drawer, the exclusion stands for beta.

## Engine — BUILT + PROVEN (2026-10-26 18:24 EDT)
`~/workspace/sovereign/code/TotpEngine.kt` (6,074 B, sha256 1e8bfb4e…)
— pure Kotlin/JVM, zero Android imports. Verified on the VM with a
downloaded Temurin JDK 21 + kotlinc 2.1.20: **95/95 checks pass** —
RFC 4648 Base32 vectors 7/7 (+ tolerance/malformed suites), RFC 4226
HOTP 10/10, RFC 6238 TOTP 18/18 (SHA-1/256/512 × 6 timestamps),
36 truncation-consistency checks, 13 invalid-input checks. Vectors
were extracted from the fetched RFC texts, not memory; Anon re-ran
the harness independently (95/95). Test jar kept at
`~/workspace/.scratch/totp-test.jar` (re-runnable). REMAINING: Vault
storage integration (needs the current SovereignVault.kt paste-back)
and the Codes UI — both ride an app round.

## Open questions for build time (not now)
- QR enrollment at launch of the feature, or manual-key only first?
- Import path: Authy exports are not officially supported; manual
  re-enrollment per account is the honest default.
- Steam Guard / Blizzard-style variants: out of scope unless asked.
