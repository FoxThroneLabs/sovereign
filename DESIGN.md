# Sovereign — systemless design

Last updated 2026-12-06. Covers the bootloop rescue, phase 1 (module
install cleanup), and the attempt 60 plan, with what is done and what
is still to do.

## Where this is going

Sovereign is moving from flashing a patched **vendor** image
(attempts 50–59) to a **systemless** setup on the Pixel 7 (Android 17),
all in our own code:

```
patched init_boot  →  our init  →  real init
                         │
                         ├─ loads Sovereign's SELinux rules
                         └─ adds Sovereign's boot steps:
                              post-fs-data  →  sovereignd --post-fs-data   (rescue check + module phase 1)
                              late start    →  sovereignd                  (daemon, su server, module phase 2)
                                                 └─ Kotlin manager app (Foxlink, module store, grants)
```

Nothing is copied from, linked to, or shelled out to Magisk. Modules
use the published Magisk module *format* (zip layout, module.prop,
lifecycle scripts), which Sovereign implements itself.

## On-device layout

| Path | Owner | What |
|---|---|---|
| `/data/adb/sovereign/` | root, 0700 | sovereignd's state dir (its default `--state-dir`) |
| `…/modules/<id>/` | root | installed modules |
| `…/modules-incoming/`, `…/modules-trash/` | root | install staging, replaced trees (purged next boot) |
| `…/modules.json` | root, 0600 | module ledger |
| `…/daemon.log` | root, 0600 | daemon log (UTC) |
| `…/rescue/` | root, 0700 | rescue fallback state dir |
| `/metadata/sovereign/` | root, 0700 | rescue's primary state dir |
| `/data/adb/modules/` | foreign roots | never touched by Sovereign |

Everything Sovereign-side now uses `/data/adb/sovereign`. The vendor
attempts (50–59) ran the daemon with
`--state-dir /data/misc/vold/sovereign`; attempt 60 drops that flag.

## Bootloop rescue — DONE (daemon v0.9.0, `daemon/src/rescue.rs`)

**What happens each boot, before any module code runs** (at
post-fs-data, in `sovereignd --post-fs-data`):

1. `degraded` flag present → skip modules. The flag is sticky until the
   owner clears it.
2. `skip_modules` flag file present (`/metadata/sovereign`, or the
   fallback) → enter rescue, and delete the file.
3. Volume-down held → enter rescue. On the Pixel 7, hold it **after the
   "G" logo appears**; power + volume-down at power-on opens the
   bootloader instead. Two samples in a row within 1.5 s count as held.
4. Boot counter ≥ 3, or unreadable → enter rescue.
5. Otherwise the counter goes up by 1 (saved to disk immediately) and
   modules run.

**Entering rescue**, in a crash-safe order:
- write `rescue.json`: the reason, the time, the suspect module, and
  the modules rescue is about to turn off;
- write `degraded`;
- write a `disable` file into every enabled module;
- then reset the counter, drop the breadcrumb and delete flag files.

Modules the owner had already disabled are not on the list, so clearing
rescue never turns them on. The tail of the previous boot's kernel log
(`/sys/fs/pstore/console-ramoops-0`) is saved as `last_kmsg.txt`.

**Breadcrumbs.** Before each module step, `step <stage> <id>` is
written and saved (stages: props, mounts, post-fs-data, service-start);
after a whole phase, `done <phase>`. A failed boot's last line becomes
the suspect. If the failed boot finished every step, the record says
so instead of blaming one module.

**Script time limits.** Each post-fs-data.sh runs in its own process
group: 10 s, then SIGTERM to the group, 2 s grace, then SIGKILL. The
whole stage has a 30 s budget; once it is spent, remaining scripts are
skipped. init waits on this step with no time limit of its own, so the
budget is what keeps one hung script from freezing boot. A module whose
post-fs-data.sh times out on **2 boots in a row** is disabled and
listed in `timeout_disabled`. service.sh has no limit (it is meant to
run long) and is started detached.

**Boot OK.** A daemon thread waits for `sys.boot_completed=1`, then 60 s.
If boot is still complete and system_server has the same pid (a crash
restarts it with a new one), the counter resets to 0. If the pid can't
be read at either sample (e.g. an SELinux denial), boot-completed alone
decides, so a denial can't cause a false rescue every fourth boot. If
completion isn't confirmed within 15 minutes, the counter is
deliberately not reset.

**Degraded mode** still allows:

| Command | Callers |
|---|---|
| `module-set-enabled`, `module-remove`, `module-unremove` | root, app |
| `rescue-status`, `rescue-clear none\|all\|except-suspect`, `rescue-arm` | root, app |
| `get-log-tail` | root |
| su `exec` | root, adb shell (not the app, not granted apps) |

Installs and the Spirit Link writers stay refused. `rescue-clear`
re-enables the chosen modules, archives the record as
`rescue-last.json`, removes `degraded` (rescue's and the legacy
Core-module flag) and leaves degraded mode at once; modules start
again at the next boot. `rescue-arm` sets `skip_modules`: the
"next boot safe" switch to use before trying a risky module.

**Two hostings.** In the systemless setup, init runs `--post-fs-data`,
which leaves a per-boot marker (the kernel's `boot_id`). If the daemon
starts and finds no marker for this boot (the current vendor-image
setup), it runs the rescue check and module phase 1 itself.

**The old core-module counter is retired.** `core-module/post-fs-data.sh`
no longer counts boots; `service.sh` no longer resets a counter.
The daemon's `status`/`boot-state` replies report rescue's counter.

**Tests:** 130 daemon tests pass (`cd daemon && cargo test`),
including rescue's full trip/stick/clear cycle, every trigger,
process-group kills, the stage budget, the timeout streaks and the
command permissions. Tests that open a real su session only run as
uid 0, and the smoke test (`tests/smoke_test.py`) must be run as root.

## Phase 1: module install cleanup — DONE

- The app's `ModuleEngine.kt` is now the v2 engine (based on the copy
  in `code/`): the daemon reads, validates and unpacks the zip
  (`module-install-zip`). The old app-side unpack plus root-shell copy
  (`installZipLegacy`) is gone, and with it a root shell injection
  through zip entry names.
- Every `magisk --install-module` call is gone (`ModuleStore.kt` ×2,
  the update button in `Sovereign.kt`). Without sovereignd, installs
  say so. Other `magisk` calls (`--sqlite`, `-v`) only detect or
  interoperate with an existing Magisk install and were left alone.
- Installs now run off the main thread (`Dispatchers.IO`).
- A store install whose zip names a different module id than the
  catalog entry now shows a warning instead of a quiet success.
- Module X-Ray unpacks into the app's private cache (only for reading)
  and deletes it after the scan; it no longer leaves trees in
  `Download/Sovereign`.
- Paths: `ModuleEngine.ENGINE_ROOT`, the module.prop read in
  `Sovereign.kt` and `SupportBundle`'s daemon log now use
  `/data/adb/sovereign`. The unused `BOOT_ATTEMPTS_PATH` /
  `DEGRADED_FLAG_PATH` constants were removed.

**Built and tested** on 2026-12-06 with Android Studio's bundled JDK
(`JAVA_HOME=…/com.google.AndroidStudio/current/active/files/extra/jbr`,
`sh ./gradlew --offline :app:assembleBetaDebug :app:testBetaDebugUnitTest`):
the `betaDebug` APK builds and the app's 28 unit tests pass.
While the phone still runs a vendor attempt (state dir
`/data/misc/vold/sovereign`), the support bundle's daemon log path and
the module.prop read in `Sovereign.kt` point at the new location.

**Stale copies:** `ModuleStore.kt` at the project root and everything
in `code/` (including `code/ModuleEngine.kt`) are older duplicates.
They are not built.

## App side of rescue — DONE in app, not seen on device

`RescueEngine.kt` wraps the three verbs (`rescue-status`,
`rescue-clear`, `rescue-arm`) and parses their replies (unit-tested in
`RescueEngineTest`). `RescueCard.kt` sits at the top of both Modules
screens (`StandardModules`, `SovereignModules`):

- **Degraded:** a red "Safe mode — modules are off" card with the
  reason, time, likely cause and its stage, what rescue turned off,
  and whether the kernel log was saved. Three ways out, each behind a
  confirm dialog: back on except the suspect (shown only when there is
  one), all back on, or leave them off. The module list reloads after.
- **Normal:** a "Boot safety" card with the "Make next boot safe"
  button (`rescue-arm`), the armed state, modules disabled for
  timing out twice, and the volume-down hint.
- **Daemon unreachable or older than v0.9.0:** nothing is shown.

Installed on the Pixel on 2026-12-06. The phone still runs the
vendor-seat daemon (v0.8.3), which has no rescue verbs, so the card
stays hidden until a v0.9.0 daemon runs there (attempt 60).

## Attempt 60: first systemless build — PLAN

Background: attempt 58 (vendor seat, policy A.36, daemon v0.8.3) was
verified running on 2026-11-23. Attempt 59 = attempt 58 plus policy
**A.37**: `{ connectto }` to sovereignd for each versioned app domain
(`untrusted_app_25/27/29/30/32/34`), because modern apps run in those
domains and Root Checker's su was denied in `untrusted_app_34`. The
package is in `attempt59-package/`. This folder holds neither the A.37
policy source (`policypatch/src` stops at A.36) nor a record of whether
attempt 59 booted.

### What attempt 60 changes
- **init_boot:** patched ramdisk with our init, which hands off to the
  real init. **Vendor:** back to stock.
- **SELinux:** the A.13–A.37 rules, including the versioned
  `untrusted_app_NN` rule, loaded by our init instead of baked into
  vendor's `precompiled_sepolicy`.
- **Boot steps added by our init:**
  - `on post-fs-data`: `exec - root root -- <sovereignd> --post-fs-data`
  - start the `sovereignd` service at late start, no `--state-dir`,
    socket `@sovereignd`.
- **Binaries:** ship sovereignd and the su shim **in the ramdisk**, and
  have our init expose them from a tmpfs location at boot. Rescue must
  run even when `/data` content is the problem.

### Steps
1. **Recover attempt 59's state.** Find the A.37 policypatch source and
   the attempt 59 build script and bring them into this folder. Attempt
   59 **booted** (owner, 2026-12-07); the A.37 grant path is not yet
   confirmed — see the retest checklist below.

   **Attempt 59 retest checklist** (flash the package in
   `attempt59-package/`, stock images on hand to restore):
   - **Boots:** reaches the launcher. (Confirmed once already.)
   - **Daemon up:** `/data/misc/vold/sovereign/daemon.log` shows a
     fresh start line; from a root adb shell, `ping` over
     `sovereignd.sock` answers `ok`.
   - **A.37 grant path (the point of attempt 59):** open Root Checker
     (or any normal app — it runs in a versioned `untrusted_app_NN`
     domain), request root. **Pass** = the Sovereign grant prompt
     appears, Allow is tapped, and the app gets uid 0 (`id` shows
     `uid=0`). **Fail** = no prompt / permission denied; then check
     `dmesg`/`logcat` for an `avc: denied { connectto }` on sovereignd
     from the app's domain, which means A.37 didn't cover that domain.
   - **Note the domain:** `ps -Z` on the test app records which
     `untrusted_app_NN` it actually ran in, so A.37's domain list can
     be checked against reality.
   - **Record the result here** and in memory, and keep the A.37
     source once recovered so attempt 60 can carry the same rule.
2. **Our init**, minimal and testable on the PC: first-stage handoff to
   the real init, rc injection, and finding the binaries. Main
   technical unknown: how the rules get into the policy init loads at
   `selinux_setup`. Two candidates:
   - give init a patched policy file, presented in place of
     `precompiled_sepolicy` before init reads it;
   - load the patched policy ourselves through `/sys/fs/selinux/load`
     right after init's own load.

   Decide this with evidence before writing init code.
3. **SELinux additions for the systemless pieces:**
   - a domain transition from init to sovereignd for both the
     `--post-fs-data` exec and the service;
   - a dedicated label for `/metadata/sovereign` (never broad
     `/metadata` access);
   - `/data/adb/sovereign` access;
   - read on `/dev/input/event*` (volume key);
   - running `getprop`, or read access to `sys.boot_completed`;
   - read on system_server's `/proc/<pid>/cmdline`;
   - read on pstore;
   - module bind mounts and setprop (the vendor ladder had these);
   - running module scripts.

   Same evidence-led ladder as A.13–A.37: no broad grants.
4. **App authentication** (open decision, below).
5. **Migration:** move `/data/misc/vold/sovereign` (modules, ledger,
   grants, Spirit Link policy) to `/data/adb/sovereign`. Either the
   first `--post-fs-data` does it once, when the old dir exists and the
   new one has no ledger, or modules get reinstalled.
6. **Flash script**, modeled on `attempt59-flash.ps1`. Gates: image size
   and hash, the restore images on hand by hash, device serial. Flash
   stock vendor plus patched init_boot. On boot failure: `getvar all`
   log first, then restore stock init_boot plus the last good vendor
   image.
7. **On-device test plan**, stock images ready to flash:
   - plain boot: `rescue: boot OK` in the daemon log;
   - a test module whose `post-fs-data.sh` runs `sleep 999`: stopped at
     10 s, boot continues; on a second boot it is disabled;
   - a test module that reboots in post-fs-data: the 4th boot enters
     rescue, with that module as the suspect;
   - the volume-down gesture;
   - `rescue-arm` from the app;
   - `rescue-clear except-suspect`;
   - su from adb shell while degraded;
   - Root Checker's su → grant prompt → uid 0 (the A.37 path).

### Open decisions
- **App ↔ daemon authentication.** On the vendor image the app reads a
  world-readable token at `/vendor/etc/sovereign/token`
  (`SovereignSu.kt`). Systemlessly the token lives at
  `/data/adb/sovereign/token` (0600 root), which the app can't read.
  Options:
  - **(a)** admit the app by uid (SO_PEERCRED + packages.xml, which the
    daemon already resolves) with no token;
  - **(b)** the daemon hands the app a per-install token over an
    authenticated first contact;
  - **(c)** expose a copy readable by the app's uid only.

  `SovereignSu.kt` keeps the vendor path until this is decided.
- **Migration vs. reinstall** (step 5).
- **The policy-load approach** (step 2).

### Also to do
- **Catalog verification:** add `sha256` (ideally plus a signature) to
  the store catalog, and have the daemon check it and reject an id that
  doesn't match the entry. Today the store only warns after install.
- **SELinux labels on module files:** module files carry the state
  dir's label when bind-mounted over `/system`; give overlay files
  their target's label.
- **Toolchains:** add the aarch64 Rust target for device builds.

## Done / to do

| Item | Status |
|---|---|
| Rescue logic (`rescue.rs`), unit-tested | ✅ done |
| Rescue wired into the daemon (both hostings), commands, degraded rules | ✅ done |
| `get-log-tail` works while degraded | ✅ done |
| Shared-path test fixtures run off-device | ✅ done |
| Core-module boot counter retired | ✅ done |
| Phase 1: v2 engine built, legacy install + Magisk calls removed, `/data/adb/sovereign` paths | ✅ done |
| App compile + unit tests after phase 1 | ✅ done (28 tests) |
| Delete stale copies (`ModuleStore.kt` at root, `code/`) | ⏳ waiting for the owner's go-ahead |
| Recover A.37 source and the attempt 59 result | ⏳ to do |
| Our init + policy loading | ⏳ to do |
| SELinux rules for systemless pieces | ⏳ to do |
| App authentication decision | ⏳ open |
| State migration | ⏳ open |
| Attempt 60 flash script + on-device tests | ⏳ to do |
| Catalog hash/signature checks | ⏳ to do |
| Merge GitHub `main` (to aab146c) into this folder | ✅ done 2026-12-06 (not pushed) |
| `battery-guardian-module/` from `sovereign-open-modules` | ✅ added; that repo's Sovereign Core is older than `core-module/` |
| App rescue UI (`RescueCard.kt`) | ✅ built / ⏳ needs a v0.9.0 daemon on the phone to see it |
