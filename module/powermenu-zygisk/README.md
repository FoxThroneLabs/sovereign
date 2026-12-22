# Sovereign Power-Menu — Zygisk module (self-contained)

This is the **replacement for the LSPosed route**. Instead of asking the user to
install LSPosed/Vector (a separate app + manager), Sovereign ships *this* as its
own Zygisk module, installs it through its own engine, and does the SystemUI
hooking itself. The only outside requirement is that **Zygisk is enabled** in the
root the phone already runs (Magisk/ZygiskNext) — turned on from the Throne's
Zygisk card. No second app.

> Supersedes `module/powermenu/` (the Xposed/LSPosed version). That one stays as
> a reference for the inject logic, which is reused here as `PowerMenuInjector`.

## How it works

1. The device's Zygisk loads `zygisk/<abi>.so` into every app process.
2. We act only in `com.android.systemui`; everywhere else we ask Zygisk to
   unload us immediately (zero overhead).
3. In SystemUI we initialise **LSPlant** (embedded ART hooker), load the helper
   dex (`PowerMenuInjector`), and hook `GlobalActionsDialogLite.createActionItems()`.
4. After it runs, `PowerMenuInjector.install(dialog)` appends two native-looking
   rows — Reboot to recovery / bootloader — and reboots through SystemUI's own
   `PowerManager` (it already holds REBOOT).

ROM-agnostic by the same reflection/clone approach as before: no hard-coded
SystemUI class or row layout, every step wrapped so a mismatch means "no extra
items", never a crash.

## Control flags (`/data/adb/sovereign/`)

Same contract as the Xposed build: `powermenu_on` (off by default — Sovereign's
Zygisk card toggles it), `powermenu_disabled` (hard kill, drop from recovery/adb),
plus the crash-guard's `powermenu_arming` / `powermenu_crashes`.

## Build layout

```
module.prop
jni/zygisk_module.cpp       # the Zygisk module (this repo)
jni/zygisk.hpp              # VENDOR: Magisk's Zygisk API header
java/.../PowerMenuInjector.java  # compiled to a helper dex, shipped in the module
CMakeLists.txt
zygisk/arm64-v8a.so         # BUILD OUTPUT (+ armeabi-v7a if desired)
```

## Remaining work (the honest list)

Structure and control flow are written. These are left, and all need an NDK
build + Cuttlefish proof:

1. **Vendor `zygisk.hpp`** from the Magisk version the device runs.
2. **Vendor LSPlant + a hook backend** (ShadowHook or Dobby); wire them in
   `CMakeLists.txt` and `installHook()`'s `[NATIVE-TODO 1]`.
3. **Build the helper dex** from `PowerMenuInjector.java` and load it
   (`[NATIVE-TODO 2]`).
4. **Implement the `createActionItems` hook** (`[NATIVE-TODO 3]`).
5. **Cuttlefish proof** — the 7-step plan in `docs/power-menu-module-spec.md`:
   items appear, each reboots correctly, and a deliberately broken hook makes
   SystemUI recover + self-disable. Only then the Pixel.
6. **Bundle + wire**: drop the built module zip under the app's
   `assets/modules/`, install via `MagiskModuleEngine` (now Zygisk-aware), and
   point the Throne Power-menu card at Sovereign's own install/enable.

Until 1–5 are done, the Throne card stays experimental and nothing auto-enables
an unproven SystemUI hook on a real phone.
