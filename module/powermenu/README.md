# Sovereign Power-Menu module

Adds **Reboot to recovery** and **Reboot to bootloader** to Android's real
long-press-Power menu (the global actions dialog). Only code running inside
SystemUI can add items there, so this runs inside SystemUI as an
**Xposed / LSPosed module**, loaded by the device's existing **Magisk + Zygisk**.

Status: **source complete, UNPROVEN.** Must pass the Cuttlefish test plan in
[`docs/power-menu-module-spec.md`](../../docs/power-menu-module-spec.md) before it
touches a real phone — a wrong SystemUI hook bootloops the UI.

## Why Xposed and not raw Zygisk

A raw Zygisk module would have to carry its own ART hooker (LSPlant + an inline
backend) and get Android-version internals exactly right — that's where SystemUI
bootloops come from, and it can't be validated off-device. LSPosed already does
that part correctly across versions; this module is just the hook *logic*, in
pure Java. The logic here is reusable if we later fold it into a self-contained
Zygisk build.

**Dependency:** LSPosed must be installed. LSPosed is itself a **Zygisk module**,
so it rides on the Magisk + Zygisk already on the phone — a one-tap install in
the Magisk app (Modules → Install from storage → the LSPosed Zygisk zip →
reboot). Then enable this module for the `System UI` scope in LSPosed Manager.

Sovereign can't auto-flash LSPosed with today's engine: `MagiskModuleEngine`
installs **core-format** modules and refuses `customize.sh`/Zygisk payloads,
which LSPosed uses. So the app **detects and guides** rather than silently
installing it (see `PowerMenuIntegration.kt`). Full auto-install would need the
engine's Zygisk-support work from the spec's dependency chain.

## How it works

- Loads only into `com.android.systemui` (scope locked in `arrays.xml`).
- Discovers the global-actions dialog class (`GlobalActionsDialogLite`, falling
  back to older names) and hooks `createActionItems()`.
- Discovers SystemUI's internal `Action` interface from a real item already in
  the list, then appends two actions built as dynamic proxies that **clone an
  existing item's row styling** (so they look native on any ROM) and only
  override the label + `onPress()`.
- The reboot runs through SystemUI's own `PowerManager.reboot(reason)` — no IPC
  back to Sovereign, no extra permissions.

Nothing is hard-coded per ROM; every reflection step is wrapped so a mismatch
degrades to "no extra items", never a crash.

## Control flags (under `/data/adb/sovereign/`)

| File | Meaning |
|------|---------|
| `powermenu_on` | **OFF by default.** Module does nothing unless this exists. Sovereign's UI creates/removes it to toggle the feature. |
| `powermenu_disabled` | Hard kill-switch. Drop this from recovery/adb to disable with no UI and no working SystemUI. |
| `powermenu_arming` / `powermenu_crashes` | Crash guard's own bookkeeping — don't touch. |

**Crash guard:** the module arms a marker before hooking and disarms it 60s after
a healthy load. If SystemUI dies before that, the next load counts a fast crash;
after 3 it writes its own `powermenu_disabled` and stops, so the UI recovers.

## Building (do NOT wire into the app build until proven)

This module is deliberately **not** in the root `settings.gradle`, so the main
Sovereign app is untouched. To build it:

1. In `settings.gradle`, add the include and the Xposed API repo (the root uses
   `FAIL_ON_PROJECT_REPOS`, so the repo must live in `dependencyResolutionManagement`):

   ```kotlin
   // dependencyResolutionManagement { repositories { ... } }
   maven { url = uri("https://api.xposed.info/") }   // for de.robv.android.xposed:api

   // bottom of the file:
   include(":module:powermenu")
   ```

2. Build in **cloud CI** (not while Android Studio is open):

   ```
   ./gradlew :module:powermenu:assembleRelease
   ```

3. Prove on **Cuttlefish** running the target SystemUI (the 7-step plan in the
   spec) before the Pixel 7.

## App-side wiring

`PowerMenuIntegration.kt` (in the app) is the glue:
- `detect(context)` → a `Status` with the next `Step`
  (NEED_LSPOSED → NEED_MODULE → NEED_ENABLE_IN_MANAGER → READY).
- `setFeatureEnabled(true/false)` → touch/rm `/data/adb/sovereign/powermenu_on`.
- `guidance(step)` → the one-line instruction for each step.

**Still TODO:** a gated Throne card (reuse `ConfirmActionDialog`, root-only) that
renders the step + guidance, a switch bound to `setFeatureEnabled`, and a warning
that it modifies SystemUI. Bundling/installing the module APK itself (via
Sovereign's existing APK-install flow) is also TODO.
