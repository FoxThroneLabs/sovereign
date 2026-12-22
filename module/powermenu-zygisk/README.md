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

## Build status

- **Proven:** `zygisk.hpp` vendored (official v5); `zygisk_module.cpp` compiles
  to `zygisk/{arm64-v8a,armeabi-v7a}.so` with the Magisk NDK; `PowerMenuInjector`
  builds to `powermenu_injector.dex`. See `build.sh` — but that builds the
  **no-op-hook skeleton** (no LSPlant).
- **Next (the real hook):** moves from `build.sh` to the **Gradle build**
  (`build.gradle.kts`), because LSPlant can't be plain-NDK compiled — it's
  consumed as a **prefab** prebuilt, with **ShadowHook** as the backend. Build
  in cloud CI (not while Studio is open).

## Remaining work — the LSPlant hook (needs Gradle build + Cuttlefish)

Exact wiring, from LSPlant's API:

1. **`lsplant::Init(env, InitInfo{...})`** in `JNI_OnLoad`/`onLoad`, with:
   - `inline_hooker` → `shadowhook_hook_sym_addr(target, hooker, &backup)`
   - `inline_unhooker` → `shadowhook_unhook(stub)`
   - `art_symbol_resolver` / `art_symbol_prefix_resolver` → resolve from
     `libart.so` `.symtab`+`.dynsym`. ShadowHook's `shadowhook_dlopen` +
     `shadowhook_dlsym` covers the exact-name resolver; the **prefix** resolver
     still needs either a ShadowHook prefix lookup or a small ElfImg — confirm
     on the build (open caveat).
2. **Load the dex**: `InMemoryDexClassLoader` over `powermenu_injector.dex`
   (shipped in the module), parent = the SystemUI classloader; resolve
   `PowerMenuInjector` and a `Hooker` whose callback is
   `public Object callback(Object[] args)` (LSPlant's required signature).
3. **Hook `createActionItems`**: `lsplant::Hook(env, targetMethod, hookerObj,
   callbackMethod)`. The callback calls the stored backup (original), then
   `PowerMenuInjector.install(args[0])` to append our rows.
4. **Cuttlefish proof** — the 7-step plan in
   `docs/power-menu-module-spec.md` (items appear, each reboots correctly, a
   deliberately broken hook self-recovers). Only then the Pixel.
5. **Bundle + wire**: drop the built module zip under the app's
   `assets/modules/`, install via `MagiskModuleEngine` (now Zygisk-aware), and
   point the Throne Power-menu card at Sovereign's own install/enable.

Until 1–4 are done, the Throne card stays experimental and nothing auto-enables
an unproven SystemUI hook on a real phone.
