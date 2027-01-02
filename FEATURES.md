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
- Refuses to patch an image made for another phone or another build (Android
  version, security patch month, or kernel), with no override, so a wrong
  file never gets made (new in 1.1.45)
- Images that don't name their phone are refused too, unless a hash check
  proves the file is this phone's own image (root): its own boot or init_boot
  on either slot, or the stock image Magisk or the boot guard recorded
  (new in 1.1.46)
- Kernel root method (KernelPatch) — new in 1.1.36; root grants are manual
  for safety
- Boot image backup before patching

## Managing root

- Root check: shows your root status and which method is active
- Root permission prompts and grant management
- DenyList control
- Zygisk control
- Shizuku support
- Root Profiles (Magisk engine), in the Throne tab: save root settings as a
  profile and put many apps on it at once — root forever, root for some hours,
  ask me, or no root. It also shows what is running as root right now (new in
  1.1.57)
- Root Doctor, in the Throne tab: checks root, Zygisk, your modules, boot
  scripts and the System UI module, says what is wrong in plain words, and
  offers safe fixes (new in 1.1.57)

## Modules

- Module manager plus a module store — browse and install modules like an
  app store
- Module repository search
- View a module's code before you install it
- Install gate with signing and revocation checks, for module updates too
  (updates since 1.1.52)
- Virtual spaces: switch between module sets to find which module is
  causing a conflict
- WebUI: a module that comes with its own web page (a webroot folder) gets an
  Open WebUI button, and the page opens inside the app. Most pages made
  for KernelSU work, and a page can save a file to the phone: you pick where
  (new in the next version)
- Remove a module from any look: it asks first, and can be undone until the
  next restart (new in the next version)
- Module update alerts: checks your modules for newer versions once a day,
  tells you, and updates one with a tap. The download has to be the same
  module before it installs (new in 1.1.39)

## Safety

- Bootloop Guard: watches for a bad boot and recovers — restores only what
  was on, instead of leaving you stuck in a bootloop
- Auto-Unroot for the Magisk engine: if the phone keeps failing to start
  after rooting, Sovereign takes root off so it boots again, and tells you
  (new in 1.1.38)
- Advanced tools stay behind a deliberate confirmation, not one stray tap

- Spy Catcher: blocks scam, phishing and malware sites in every app, with
  safe DNS from Quad9 (root or Foxlink) and a list of known scam sites that
  renews daily (root). It has its own test button, and turning it off puts
  your DNS back. It can't stop scam calls or texts (new in 1.1.49)
- DNS chooser in Settings: Quad9, Cloudflare, AdGuard, Google or your own
  address. If your network doesn't work with it, your old setting comes back
  by itself. Without root or Foxlink it copies the address for you to paste
  (new in 1.1.49)

## Vault (local only — nothing leaves your phone)

- Encrypted password vault (AES-256-GCM)
- 2FA / TOTP codes
- Passkeys
- QR code scanning and CSV import
- Vault backups
- Type by USB (root): the phone types a saved login into a computer like a USB
  keyboard, with nothing to install there. Seven keyboard layouts (new in 1.1.54)

## Backups

- Sovereign Backup: backs up your apps (APKs) and files you pick; restore
  can install all missing apps in one go
- Settings backup
- Scheduled backups (root): runs the full root snapshot on its own while
  the phone charges, into a folder you pick, and keeps the newest few.
  Snapshots you make by hand are never deleted (new in 1.1.39)
- ROM Mover (root), in the Tweaks tab: save your root setup to one file before
  you change ROMs, and choose what you want back afterwards — root permissions,
  modules, boot scripts, internet and tracker blocks and per-app settings. Your
  apps, photos and Vault are not in it (new in 1.1.57)

## Tools

- Foxlink: pair the phone with your PC
- Wireless ADB / wireless debugging manager
- ROM hub with a ROM downloader. On a custom ROM it detects which ROM you
  run (for example AuroraOSP, crDroid, /e/OS, LineageOS) and lists that
  ROM's official zips, checksum-verified (new in 1.1.37). Now also
  Evolution X, with each build's changelog (new in 1.1.38)
  and RisingOS (new in 1.1.57)
- Custom ROM updates installed inside Sovereign (new in 1.1.37; needs
  root and a ROM that publishes an update feed). With the Magisk engine
  it re-roots the updated slot before you restart
- Files: a full file browser — copy, move, rename, delete, look inside and
  extract zips, read text files. With root it can open system areas, and
  asks first before changing one (new in 1.1.38)
- Boot animation changer (root): pick any boot animation zip, preview it,
  play it straight away, or go back to stock. No module needed (new in
  1.1.38)
- Systemless hosts (root): ad block without a module, working at once with
  no restart; turning it off brings back the exact original (new in 1.1.38)
- System font changer (root): pick your own font file for the phone's text
  and emoji, or go back to the phone's own. No module needed (new in 1.1.39)
- Per-app internet blocker (root): cut any app off from Wi-Fi, mobile data
  or both. Blocks stay after a restart, and no VPN is used (new in 1.1.39).
  Also covers apps in a work profile (new in 1.1.52)
- Tracker & autostart blocker (root), in the Tweaks tab: switch off the ad and
  tracking parts inside your apps and stop apps from starting themselves, one
  app at a time or all trackers at once, with one tap to undo (new in 1.1.52)
- Boot scripts (root), in the Tweaks tab: write or import your own commands,
  try them, read their output, and have them run after each start. They pause
  by themselves if the phone keeps going down after starting (new in 1.1.52)
- Ready-made boot scripts (root), in the same card, all off until you turn
  them on, with one Run at start switch for everything (new in 1.1.53):
  - Settings keeper: puts animation speed, display size, refresh rate and
    private DNS back when an update resets them
  - App freezer: freezes the apps you pick again after each start
  - Charge limiter: stops charging at 80, 85 or 90%, on phones whose kernel
    has a control for it, such as Pixels
  - Performance profile: uses the processor and storage mode you pick
  - Boot log saver: keeps the logs of your last 5 starts, usually also of one
    that never finished. Logs are private, so look through one before sharing
- Memory tuning (root), in the Tweaks tab: choose how big Android's compressed
  memory is and how early it is used. A new size starts after a restart, and it
  pauses by itself like boot scripts do (new in 1.1.52)
- Rescue backup (root), in the Tweaks tab: saves the parts of your phone that
  can't be downloaded again, such as the ones for IMEI and signal, plus the boot
  parts, in one zip that is checked after saving. It only reads; there is no
  restore button (new in 1.1.52)
- Crash Catcher (root), in the Tweaks tab: which apps crash or freeze, how often
  and why, from the records Android keeps for a few days (new in 1.1.54)
- Phone as a USB stick (root), in the Tweaks tab: start a computer from an ISO
  file on your phone. The computer can only read it. Discs that only work as a
  CD, such as Windows ones, can be 2.3 GB at most (new in 1.1.54)
- Who's Talking (root), in the Tweaks tab: which apps are online right now and
  which company is at the other end, with a Block button. No VPN, and the list
  of companies is on your phone (new in 1.1.54)
- Per-app settings (root, Shizuku or Foxlink), in the Tweaks tab: a refresh
  rate, brightness or screen rotation for just the apps you pick, which goes
  back when you leave them (new in 1.1.54)
- Wakelock blocker (root), in Wakelock Detective in the Boost tab: stop an app
  that keeps your phone awake from running in the background (new in 1.1.54)
- What woke my phone (root or Foxlink), in the Boost tab: what turned your
  screen on and which apps woke your phone from sleep, when and why, with a
  button to block an app (new in 1.1.55)
- Slow Boot Finder (root), in the Boost tab: how long your phone took to start,
  and which modules and apps took the time (new in 1.1.57)
- Button Remapper (root), in the Tweaks tab: a long or double press of a volume
  button does something else, such as the flashlight, the next song, the camera
  or opening an app. A normal press still changes the volume (new in 1.1.57)
- Leftover cleaner (root or Foxlink), in the Spirit tab: finds folders left
  behind by apps you deleted, also on SD cards. It warns you when photos or
  documents are inside and asks before it deletes (new in 1.1.55)
- Device name editor (root): change the model, brand and maker name that
  apps see, with a button to go back to the original (new in 1.1.39)
- App Lock: lock the apps you pick behind your fingerprint or screen lock.
  Choose when they lock again: when you leave, 5 minutes later, or when the
  screen turns off. Works without root; with root or Foxlink it turns on in
  one tap. It only sees which app opens, never what's on screen (new in
  1.1.40)
- Display tweaks (root or Foxlink), in the Tweaks tab: change the display
  size, screen resolution and refresh rate. After each change you get 15
  seconds to keep it, or it goes back by itself (new in 1.1.41)
- Sovereign remembers where you left off: the tab you were on and how far
  you scrolled in each tab, also after closing the app (new in 1.1.41)
- Status bar tweaks (root or Foxlink), in the Tweaks tab: clock position,
  battery icon style and battery percentage, using your ROM's own choices.
  Works on LineageOS-based ROMs (new in 1.1.42)
- Quick settings tile editor (root or Foxlink), in the Tweaks tab: reorder,
  add and remove your quick settings tiles, with a button to go back to how
  they were (new in 1.1.42)
- More status bar options, using your ROM's own choices: clock seconds,
  auto hide and AM/PM style; a network speed meter in the status bar;
  quick pull-down, brightness slider and double-tap to sleep (new in
  1.1.43)
- Kernel log viewer (root): the Tools log viewer switches between the
  system log and the kernel log, with a filter and a Copy button (new in
  1.1.43)
- On-screen root prompt (Magisk engine): when an app asks for root, a box
  pops up over it with Grant, 1 hour or Deny. The notification stays as a
  backup (new in 1.1.43)
- What's new card on Home: lists everything that's new in the version you
  have, read from that release's notes, with the update button when a
  newer version is out (new in 1.1.43). A Got it button hides it until the
  next update (new in 1.1.44)
- Foxgate power menu (root with Zygisk): holding the power button opens the
  Foxgate — Power off, every reboot, Safe Mode Ward, and Phone menu for the
  phone's own menu. Sovereign's own System UI module, no LSPosed; set up and
  switched on in Throne. A locked phone still gets the phone's own menu
  (new in 1.1.44)
- Safe Mode Ward starts the phone in Android's real Safe Mode on the next
  restart: it says what will change first, turns airplane mode back off
  afterwards, and one tap in Throne brings your modules back (fixed in 1.1.50)
- Phone's power menu card (Tweaks, LineageOS-based ROMs): pick which items
  the ROM's power menu shows and turn Advanced restart on or off (new in
  1.1.44)
- The root prompt waits for your answer instead of refusing straight away,
  on boot images patched with 1.1.44 or later (Magisk engine, new in 1.1.44)
- Community card on Home: live downloads, stars, patrons and contributors,
  and your version next to the latest one (new in 1.1.44)
- Shared wallpapers in a full-screen grid, with a Report button on each
  (new in 1.1.49)
- Card on Home to join the FoxThrone Discord, which you can close
  (new in 1.1.49)
- Foxgate on the lock screen: behind a Sovereign lock code (fingerprint
  optional), every button asks first and Emergency always works; without a
  code the lock screen keeps the phone's own menu (new in 1.1.45)
- Power Menu Designs tab: six designs for the Foxgate; Vulpine Pink and
  Kitsune use a ring layout (new in 1.1.45)
- Each Foxgate design has its own moving effect (sakura blossoms, sparkles,
  gold embers, smoke and coals, light rays, northern lights), shown in its
  Designs tab preview (new in 1.1.48)
- The Foxgate ring layout shows each button's name under it (new in 1.1.47)
- Fox Teleport for the Foxgate: Anon and Chloe rise in petals, cross as a
  ribbon of light and step out of a burning portal above the buttons. The
  buttons work the whole time, and a switch in Settings turns it off
  (rebuilt in 1.1.49)
- 17 Foxgate layouts to pick from in the Designs tab, from rings and arcs to
  a sideways infinity loop, with the buttons and names kept clear of each
  other (new in 1.1.51)
- Charge Animation (Boost tab): six moving screens that show the battery level
  when you plug in a locked phone. Tap or unplug to close it. Plugging in is
  noticed by Sovereign's power menu module, so it needs root with Zygisk;
  the preview works without (new in 1.1.51)
- Fox volume panel (Designs tab, root with Zygisk): the volume keys show the fox
  in its portal instead of the phone's slider, in your Foxgate design. The three
  dots open every volume and the ring, vibrate and silent buttons. Off until you
  turn it on (new in 1.1.52)
- Sovereign System UI module (root with Zygisk), in the Throne tab: the power
  menu module is now one module for everything Sovereign adds to System UI, with
  a switch for each part (new in 1.1.57)
- Sovereign Island (root with Zygisk): a dark pill around the front camera with
  the time and battery. It opens when you plug in or another song starts, and
  shows downloads and timers. Off until you turn it on (new in 1.1.57)
- Kitsune matched set (root with Zygisk): one red, pink and gold look for the
  colors, quick settings, fingerprint, lock screen, notifications, back swipe,
  swipe pill and screen off, each with its own switch. Your own colors come back
  when you turn it off (new in 1.1.57)
- Edge Lighting (Boost tab): the edge of the screen lights up when a
  notification arrives, in the color you pick (new in 1.1.51)
- A store for root apps
- In-app terminal
- System tweaks, app freezing, charge alarm, doze timing, storage forecast
- Quick-settings reboot tile and power-menu integration
- Sage, the in-app assistant: full-screen chat, with new chats and a list of
  your saved ones (new in 1.1.51)
- Sage has a face: a moving fox at the top of the chat whose expression follows
  what you write (new in 1.1.56)
- Sage can answer with Claude Opus 5.6 when you add your own Claude key with API
  credits (new in 1.1.56)
- Sage can remember facts about you and use them in later chats: see, edit or
  delete each one, and turn learning off. They are saved on the phone and sent
  to the AI you chose with each chat (new in the next version)
- Sage and the egg hunt: ask for one hint a day, plainer as the month goes on,
  and once a month the Court tells you if a door is real or a decoy (new in 1.1.50)
- Egg hunt leaderboard: share the doors you find and see the top hunters, only
  if you turn sharing on (new in 1.1.51)
- January's egg hunt, The Turning Year: 15 new doors with their own scenes, and
  only one hides the real egg. It works in every look (new in 1.1.57)
- Support bundle export for bug reports

## Languages

- English, Spanish, Portuguese (Brazil), German, French, Russian, Turkish,
  and Indonesian
- Any other language is translated on your phone, following the phone's own
  language by itself (one download of about 30 MB from Google, on Wi-Fi). The
  What's new notes and newer screens are translated the same way (new in 1.1.50)

## Tested on

- Developed and tested on a Pixel 7. Other phones are untested until people
  run it and report back — reports are welcome, good or bad.
