# Sovereign — What It Does

A full feature list, kept current so you can see exactly what the app does
before you install it. If a feature is not on this list, it is not in the
public app yet.

Sovereign is an Android app (not a PC program, not a recovery flash, not an
exploit). Your bootloader still has to be unlockable — it does not root
locked phones. Open source under GPL-3.0.

## Getting root

- Patches your own boot / init_boot image in the app and walks you through
  flashing it (forked Magisk engine, disclosed openly — temporary until our
  own engine is stable)
- Identifies the exact boot image your phone's build needs before you patch
- Kernel root method (KernelPatch) — new in 1.1.36; root grants are manual
  for safety
- Boot image backup before patching

## Managing root

- Root check: shows your root status and which method is active
- Root permission prompts and grant management
- DenyList control
- Zygisk control
- Shizuku support

## Modules

- Module manager plus a module store — browse and install modules like an
  app store
- Module repository search
- View a module's code before you install it
- Install gate with signing and revocation checks
- Virtual spaces: switch between module sets to find which module is
  causing a conflict
- WebUI support for modules that use it

## Safety

- Bootloop Guard: watches for a bad boot and recovers — restores only what
  was on, instead of leaving you stuck in a bootloop
- Advanced tools stay behind a deliberate confirmation, not one stray tap

## Vault (local only — nothing leaves your phone)

- Encrypted password vault (AES-256-GCM)
- 2FA / TOTP codes
- Passkeys
- QR code scanning and CSV import
- Vault backups

## Backups

- Sovereign Backup: backs up your apps (APKs) and files you pick; restore
  can install all missing apps in one go
- Settings backup

## Tools

- Foxlink: pair the phone with your PC
- Wireless ADB / wireless debugging manager
- ROM hub with a ROM downloader. On a custom ROM it detects which ROM you
  run (for example AuroraOSP, crDroid, /e/OS, LineageOS) and lists that
  ROM's official zips, checksum-verified (new in 1.1.37)
- Custom ROM updates installed inside Sovereign (new in 1.1.37; needs
  root and a ROM that publishes an update feed). With the Magisk engine
  it re-roots the updated slot before you restart
- A store for root apps
- In-app terminal
- System tweaks, app freezing, charge alarm, doze timing, storage forecast
- Quick-settings reboot tile and power-menu integration
- Sage, the in-app assistant
- Support bundle export for bug reports

## Languages

- English, Spanish, Portuguese (Brazil), German, French, Russian, Turkish,
  and Indonesian
- On-device auto-translate for other languages

## Tested on

- Developed and tested on a Pixel 7. Other phones are untested until people
  run it and report back — reports are welcome, good or bad.
