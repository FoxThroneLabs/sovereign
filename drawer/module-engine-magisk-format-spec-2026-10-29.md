# Module Engine — Magisk-format support spec

Filed 2026-10-29. Status: BUILT (founder decision 2026-10-29 ~19:30
EDT: "Do the module engine too" — placement option 2, build BEFORE
beta). Engine v1 shipped as sovereignd v0.7.0 (daemon/src/modules.rs,
74/74 daemon tests) + app Round 14 (ModuleEngine.kt + MainActivity
wiring). Delivery: attempt 39 vendor image (A.20 policy + v0.7.0
daemon) and sovereign-round14.zip, both handed over 2026-10-29.
Device verification is still owed: the boot run's mount/setprop
legs may name the next SELinux rung (A.21) — the daemon log's
"modules: boot run done" line is the evidence. v1 logged
limitations: .replace dirs not honored; overlay files whose target
does not exist on a read-only partition are skipped and logged.

## Doctrine (founder, 2026-10-29)

Magisk-format module support is the ONE sanctioned exception to
Sovereign's Magisk-free rule. The format is a file layout, not Magisk
code: Sovereign stays clean-room original — the engine reads the
published module format (zip layout, module.prop, lifecycle scripts)
and implements the runtime itself inside sovereignd. No Magisk code
is copied, linked, or shelled out to (the old ModuleStoreContent
`magisk --install-module` path is exactly what this replaces).

## Why

- The Module Store catalog (sovereign-modules repo.json) and the wider
  ecosystem already speak this format; testers will arrive with zips.
- Round 10's honesty rows already frame foreign roots; a Sovereign
  engine makes modules work under SOVEREINED, not only "Ruled by
  Others."

## Format surface the engine must honor (v1)

- Zip layout: module.prop at root; system/ tree overlaid onto /system
  (bind-mount or symlink farm from sovereignd at post-fs-data);
  replace/ + .replace markers; system.prop merged at boot.
- module.prop fields: id, name, version, versionCode, author,
  description. id is the ledger key, same as the Grants ledger's
  package keying discipline.
- Lifecycle: post-fs-data.sh and service.sh executed by sovereignd in
  module order, output captured to the module's log; disable and
  remove flag files honored exactly as the format defines.
- update.json / WebUI: catalog side already exists (Module Store);
  WebUI hosting stays the store's concern, not the engine's.

## Safety shape (non-negotiable, mirrors Rescue Guard)

- Install = stage to a pending area; activation only at next boot.
- A module that breaks boot trips the existing Rescue Guard counter;
  degraded mode disables ALL modules, last-known-good set restores.
- Every engine write is daemon-side and policy-gated: a new SELinux
  stage is expected (module staging dir + overlay mounts) and goes
  through the same evidence-led ladder as A.13-A.20 — no broad grants.
- Uninstall leaves no residue: overlay teardown + ledger entry closed.

## Honesty rules

- Modules installed under a foreign root keep working there; the
  engine never claims them. Home/Throne counts read the daemon ledger
  only (Round 10 pattern).
- The store label already says what the catalog is; the engine does
  not change store copy.

## Open decision (founder, pending at filing)

Placement vs Beta Round One (Dec 11, 2026):
1. Spec now (this doc) + build AFTER beta.
2. Build BEFORE beta (joins the beta critical path; the enrollment
   gate is already the long pole).
3. Spec now, placement decided later.

Default if unanswered: option 1 posture — no engine code before beta.
