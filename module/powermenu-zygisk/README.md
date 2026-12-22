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

`powermenu_probe` — **staged-proof mode.** When present (alongside `powermenu_on`)
the module loads into SystemUI and runs the entire stack — dlopen the hook libs,
`lsplant::Init`, load the dex, resolve the dialog class and `createActionItems` —
logging each step, then **stops before `lsplant::Hook`** so the menu is never
modified. This is the safe first test on real hardware: `adb logcat -s
SovereignPowerMenu` showing `PROBE: ready` confirms everything but the final ART
hook, with near-zero bootloop risk. Remove the flag to arm the real hook.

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

**The full hook is written and the whole native stack compiles + links** (dev
box, arm64, Magisk NDK), against the real prebuilt LSPlant + ShadowHook + the
vendored xDL. The module is self-contained on libc++ (static). Specifically:
- `lsplant::Init` wired with ShadowHook (`shadowhook_hook_sym_addr`/`_unhook`)
  as the inline hooker and xDL (`xdl_sym`/`xdl_dsym`) as the libart symbol
  resolver — xDL's `.symtab` lookup is what covers the resolver the dynamic
  table can't.
- Dex loaded via `InMemoryDexClassLoader` (parent = SystemUI classloader).
- `createActionItems` hooked via `lsplant::Hook`; the `Hooker.callback(Object[])`
  calls the backup then `PowerMenuInjector.install(dialog)`.

### Packaging solved (2026-12-22) — self-loading, no DT_NEEDED on the hook libs

Zygisk loads exactly one module `.so`, from memory (no `$ORIGIN`), so a
`DT_NEEDED` on `liblsplant.so`/`libshadowhook.so` would never resolve in the
target process. The prefab AARs ship **shared-only** (no `.a`), so static
linking isn't an option. Resolution: the module links **neither** lib; it
`dlopen()`s them from its own install dir at runtime (`loadHookLibs()` in
`jni/zygisk_module.cpp`) and `dlsym`s the handful of symbols it uses —
ShadowHook's C API by name, LSPlant's two C++ symbols by their mangled
`lsplant::v2` names (`_ZN7lsplant2v24InitE…`, `_ZN7lsplant2v24HookE…`). Both
libs are self-contained (only system deps), so plain `dlopen` works, and the
ABI is identical to the former linked build (same headers, same `InitInfo`).

`build.sh` verifies it: the produced `zygisk/<abi>.so` has **no**
`liblsplant`/`libshadowhook` `DT_NEEDED` (system libs + `dl` only), and it
stages the two prebuilt `.so` under `lib/<abi>/` for the runtime `dlopen`.

### Build + flashable module

Canonical build: `build.sh` (direct Magisk-NDK clang, self-contained; no prefab
*linking* needed — headers only, staged under `.prefab/`). `build.gradle.kts` /
`CMakeLists.txt` do the AGP/prefab equivalent for CI (also header-only now).
`build.sh` outputs:

```
zygisk/<abi>.so            self-contained module (dlopen's the hook libs)
lib/<abi>/liblsplant.so    bundled; module dlopen's at runtime
lib/<abi>/libshadowhook.so
powermenu_injector.dex
dist/sovereign-powermenu.zip   flashable module (module.prop + the above)
```

Install path on device: `/data/adb/modules/sovereign_powermenu/` — the dex at
the module root, the hook libs at `lib/<abi>/`, both matching the absolute
paths baked into `zygisk_module.cpp`.

## Remaining work (runtime — needs Cuttlefish)

1. ~~Single self-contained module `.so`~~ **DONE** — see "Packaging solved"
   above; the module self-loads `liblsplant`/`libshadowhook` and ships them in
   `lib/<abi>/`.
2. **Open runtime risk — prefix symbol resolver.** `art_symbol_prefix_resolver`
   currently does exact-name only; if a target ART build needs a prefix-matched
   symbol, swap in xDL's prefix lookup. Shows up (if at all) as `lsplant::Init`
   returning false in logcat — fix during VM bring-up.
3. **Cuttlefish proof** — the 7-step plan in `docs/power-menu-module-spec.md`
   (items appear, each reboots correctly, a deliberately broken hook
   self-recovers), on an Android-17 image with Magisk+Zygisk. Only then the Pixel.
4. **Bundle + wire**: package the module zip (module.prop + `zygisk/<abi>.so` +
   `powermenu_injector.dex` + deps), drop under the app's `assets/modules/`,
   install via `MagiskModuleEngine` (Zygisk-aware), point the Throne card at
   Sovereign's own install/enable.

Until 1–3 are done, the Throne card stays experimental and nothing auto-enables
an unproven SystemUI hook on a real phone.
