# OTA Survival — in-app slot patcher (Option 2)

Founder decision: 2026-10-26 14:32 EDT — "lets do 2."
Status: APPROVED BUILD (freeze exception already covered it: OTA Survival +
in-app flasher were founder-approved Oct 24). Sequenced AFTER ladder step 4
(SOVEREINED) lands — the app must be able to talk to the daemon before it can
ask the daemon to write a partition. Spec authored by Anon at decision time.

## The idea

An A/B OTA writes the new stock build to the INACTIVE slot while the phone
keeps running rooted on the active slot. Before the user reboots into that
new slot, Sovereign patches the new slot's vendor partition in place, from
inside Android, using its own daemon. The user reboots once and lands in the
new build already SOVEREINED. No PC, no fastboot, no cable.

This is the same shape as Magisk's "Install to Inactive Slot" — stated
plainly; the mechanism differs (they patch a boot image; we write a whole
rebased vendor image built by our own pipeline).

Why nothing else works (the welded door): the kernel takes its SELinux
rulebook from vendor at boot, before anything in /data can act, and no
running process may reload policy (load_policy held by nobody + neverallow).
Root cannot hide in /data and re-implant itself after a stock boot. Patch
AHEAD of the reboot or not at all.

## Flow (user's seat)

1. Android downloads/stages a monthly OTA to the inactive slot (normal
   system behavior; update_engine does this on its own schedule).
2. Sovereign detects a staged update (see Detection) and Home shows:
   "Update staged — patch it before you reboot?" [Patch update] [Later]
3. On tap: app fetches the rebased vendor image for the NEW build from the
   distribution channel (Worker/R2, per-tester signed URL — same rails as
   the beta gate), verifies SHA-256 on-device.
4. App asks the daemon (existing token socket) to write the image to the
   inactive slot's vendor partition. Daemon writes, then reads back and
   verifies the hash of what it wrote.
5. App reports "Update patched — reboot when ready." User reboots on their
   own schedule; the new slot boots with daemon + policy intact.
6. Any failure at any gate: NOTHING is half-written silently — the write is
   verified or the slot is flagged unpatched, and the standing fallback is
   the PC flash script for that build (always published alongside).

## Components

### Policy — Stage A.13 (delta on top of A.12)
Grants for sovereignd to do the write, evidence-verified against the stock
policy with the policypatch query tool BEFORE building (names indicative,
to be confirmed from the actual policy):
- `allow sovereignd block_device:blk_file { open read write getattr ioctl lock }`
  (or the vendor-specific block type if the partition node carries one —
  locate first: check the /dev/block/by-name/vendor_<slot> node label in a
  bugreport / ls -Z as root.)
- Read access to slot state: bootctl's data lives in /misc — if the daemon
  shells out to the existing `bootctl` toolbox binary instead, the Stage
  A.8 toolbox execute family may already cover it; verify, don't assume.
- Self-imposed limit (design, not policy): the daemon writes ONLY to the
  vendor partition of the slot that is NOT currently running. Hard-coded
  check against the running slot suffix before any write opens.

### Daemon (sovereignd) — new verb
- `write-vendor-image` operation over the existing token channel: input =
  path to a staged image file (app downloads to its own storage, passes the
  path; daemon needs read access to that path — app-private dirs are NOT
  readable by sovereignd under current policy; use a state-dir handoff:
  app streams the image over the socket, or writes it to the daemon state
  dir via a dedicated verb — decide at build time; socket streaming avoids
  new file grants but the exec-frame caps (1 MiB stdin) don't fit a 823 MB
  image, so a chunked transfer verb or a state-dir file grant is required.
  PREFERRED: app writes the image into /data/misc/vold/sovereign via a
  small `stage-file` streaming verb (chunked frames), daemon verifies hash,
  then writes from there.)
- Write method: open the by-name vendor_<inactive> node, write the image
  sequentially, fsync, close, re-open, hash the partition contents back,
  compare. Refuse on: size mismatch (image must be exactly the partition
  size), running-slot target, hash mismatch after write.
- Log every step to daemon.log (the standing logs-every-time rule).

### App
- Detection: poll update_engine status via the daemon (root read of the
  update engine's state / `bootctl get-current-slot` + slot metadata
  "successful/unbootable" flags) on app start and on a slow cadence; the
  signal that matters: inactive slot carries a NEWER build than the running
  one and is marked as the next boot.
- UI: one card on Home (below status) + a Tools entry. Copy discipline:
  honest states only — "No update staged", "Update staged — unpatched",
  "Update patched ✓ (verified)", "Patch failed — use the PC script".
  No theater, no fake progress: progress = real bytes written from the
  daemon's reports.
- The app never writes the partition itself (it stays untrusted_app,
  root-on-call — the architecture's founding rule).

### Distribution
- Rebased images are built by the existing builder pipeline from each
  month's factory image (the monthly rebase cron already watches for it).
- Served via the beta-gate rails (Worker + R2, per-tester codes, expiring
  signed URLs). Image manifest: build fingerprint → image SHA-256 + size.
- The app refuses an image whose build fingerprint doesn't match the
  staged slot's build (read from the slot before patching — the daemon can
  mount/read the target vendor's build.prop, or compare against
  update_engine's payload metadata; locate at build time).

## Preconditions (honest, shown in-app)
- Bootloader unlocked + vbmeta verification disabled (the Sovereign
  install precondition generally — a patched vendor cannot boot a locked,
  verifying device).
- The staged OTA must be FULLY downloaded/applied to the inactive slot by
  update_engine before patching (patching a half-written slot is refused
  by the fingerprint + size checks).

## Test ladder (his Pixel 7, in order)
1. Dry run: while running attempt 28 on slot A, stage the SAME a28 image
   into slot B's vendor via the new verb; verify readback hash; boot B;
   confirm SOVEREINED on B. (No Google update needed — proves the whole
   write path with a known-good image.)
2. Rollback drill: boot A again (fastboot --set-active), confirm nothing
   about A changed.
3. First real ride: the next monthly OTA (November build) — hold the
   reboot, patch ahead, reboot, verify.

## Risks / open questions for build time
- update_engine may VERIFY or re-apply parts of the slot at reboot
  (post-install steps run from the NEW slot's system on first boot —
  our vendor write doesn't touch system, so post-install is unaffected;
  confirm empirically at test 1/3).
- If Google ever ships a vendor-only delta that changes partition size,
  the exact-size gate catches it; the pipeline rebuilds from the full
  factory image regardless.
- Battery/thermal: an 823 MB write is seconds-to-a-minute of flash I/O;
  require battery > 30% or charging (app-side check, honest copy).

## Out of scope (settled elsewhere)
- Stage B runtime policy reload — different feature, post-beta drawer.
- Blocking OTAs entirely — the user takes updates on the patched-ahead
  path instead; a "hold updates" toggle is NOT part of this spec.
