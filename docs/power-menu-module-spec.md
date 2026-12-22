# Sovereign Power-Menu Module — Build Spec

**Status:** TWO builds exist. The chosen path is now a **self-contained Zygisk
module** (`module/powermenu-zygisk/`) — Sovereign ships and hooks it itself, no
LSPosed. The earlier **Xposed/LSPosed** build (`module/powermenu/`) is kept as a
reference for the inject logic. Both UNPROVEN — still need the Cuttlefish test
plan below before any device. App side: a Zygisk on/off control + a Power-menu
setup card are live in the Throne (1.1.23+). Rooted-only feature.
**Goal:** put Sovereign's reboot actions (Reboot / Reboot to Recovery / Reboot to
Bootloader) into Android's *real* long-press-Power menu, embedded in the Sovereign
APK and toggled from the app.

Written 2026-12-21. Device-independent — no Gradle, no root needed to produce
this. Implementation needs a Sovereign-rooted device + Cuttlefish proof.

---

## Why this can't be done app-side (or with Shizuku)

The long-press-Power menu is the *global actions dialog*, drawn entirely by
SystemUI (`com.android.systemui`). Nothing but code running **inside SystemUI**
can add an item to it.

- A normal app: no API for it. Can only *show* the existing dialog
  (accessibility `GLOBAL_ACTION_POWER_DIALOG`), never change it.
- **Shizuku** (shell / uid 2000): can run `reboot` etc., but **cannot** inject
  into or hook SystemUI — so no power-menu entry. (Shizuku users keep the QS
  tile + in-app menu.)
- Root + a **Zygisk module** that hooks SystemUI: the only route. This spec.

---

## STEP 0 — Check the new ROM FIRST (this may delete all the work below)

You're about to flash a different ROM. **Many custom ROMs already have an
"Advanced restart / Advanced reboot" power-menu option built in** (LineageOS,
crDroid, Pixel Experience, EvolutionX, etc. all do). Stock Pixel does **not**.

On the new ROM, before building anything:

1. Long-press Power → **Restart** → is there a **Recovery / Bootloader**
   choice (a submenu, or a long-press)?
2. Check Settings for a "Power menu" / "Advanced restart" toggle.

**If the ROM has it:** there is *no module to build at all.* Enable it with a
single root command (name varies by ROM — confirm on-device):

```
settings put secure advanced_reboot 1
# or, on some ROMs:
settings put global advanced_reboot 1
```

Then Sovereign ships a tiny gated action: "Enable advanced reboot in the power
menu" → one `RootShell.execute("settings put ...")`. Done. No Zygisk, no risk.

**Only if the new ROM lacks it (behaves like stock Pixel)** do you need the
Zygisk hook below. So: flash first, check the power menu, then decide.

Also check: does the new ROM ship **Magisk + Zygisk**? If yes, the module can
run under the ROM's own Zygisk and Sovereign doesn't have to add Zygisk support
to its *own* engine (see the dependency chain). If Sovereign is the root solution
instead, step 1 below is required.

---

## Dependency chain (only if a hook is actually needed)

1. **Zygisk support** — Sovereign's engine currently runs core-format modules
   only; its Module Store says Zygisk modules "aren't supported yet." So either
   (a) add Zygisk-module support to Sovereign's engine [big native task — also
   unlocks hide-root / DenyList], or (b) rely on the ROM's own Magisk+Zygisk.
2. **The power-menu hook module** (this doc).
3. **Embed** it in the APK (easy — same assets pattern as the Magisk engine).

Each step must be proven on **Cuttlefish first**, then the device.

---

## The Zygisk hook module

### What it hooks
- Process: `com.android.systemui`.
- Class: the global-actions dialog — on modern AOSP it is
  `GlobalActionsDialogLite` (older: `GlobalActionsDialog`).
- Method: the one that builds the action list (around `createActionItems()` /
  the code that populates the items list from `config_globalActionsList`).

> The exact class + method name for **Android 17 / the chosen ROM** must be
> confirmed by decompiling *that build's* `SystemUIGoogle.apk` /
> `SystemUI.apk`. This spec names where to look, not a guaranteed signature —
> it drifts between versions and OEM skins.

### Hooking technology
- Zygisk companion loads a native `.so` into the SystemUI process.
- Java-method hooking via **LSPlant** (the ART hook lib LSPosed uses) embedded
  in the module, or Dobby for native. Resolve SystemUI classes through the
  process classloader.

### What the injected actions do
SystemUI is a privileged system app and already performs reboots (its own
Restart button). So the injected items can reboot **using SystemUI's own
privileges** — no IPC back to Sovereign needed:

- "Reboot to Recovery" → reboot with reason `recovery`
- "Reboot to Bootloader" → reboot with reason `bootloader`
  (via the same `IPowerManager.reboot(..., reason, ...)` path SystemUI uses)

This is the robust design: the reboot runs where it already has permission.
A callback into Sovereign is only needed if we want Sovereign-specific actions
beyond plain reboots (skip for v1).

### Enable / disable flag
Module reads a flag file (e.g. `/data/adb/sovereign/powermenu_on`) so Sovereign's
UI can turn it on/off without reinstalling.

---

## Embedding in the APK

- Ship the module zip under `app/src/main/assets/modules/powermenu/`
  (`module.prop`, `zygisk/arm64-v8a.so`, the loader scripts).
- Install via `ModuleEngine.installZip(...)` — **requires the Zygisk-support
  work in step 1** so the engine lays down the `zygisk/` payload correctly.
- App UI: a **gated** "Power-menu integration" toggle in the Throne (reuse
  `ConfirmActionDialog`, root-only), warning that it modifies SystemUI.

---

## Safety / rollback (non-negotiable)

A wrong hook **crashes SystemUI** → the system UI soft-bootloops. So:

- **Self-disable on repeated crashes:** the module keeps a crash counter; past
  N fast crashes it writes its own `disable` flag and stops hooking, so the UI
  comes back on the next boot.
- Tie into **Sovereign's rescue** (`rescue-arm` / `BootloopGuard`): arming safe
  mode must also skip this module.
- An escape that works with **no UI and no root shell**: dropping
  `/data/adb/modules/<id>/disable` from recovery/adb disables it.

---

## Cuttlefish test plan (must pass before the device)

1. Build/boot Cuttlefish on the **same SystemUI** as the target ROM.
2. Install + enable the module, reboot.
3. Long-press Power → verify **Recovery** and **Bootloader** appear.
4. Tap each → verify it actually reboots to the right mode.
5. **Crash test:** deliberately break the hook → verify SystemUI recovers and
   the module self-disables.
6. Only after 7/7 green → move to the physical device.

---

## Open questions to resolve on the new ROM

- Does it already have advanced reboot? (→ Step 0; may make this whole module
  unnecessary.)
- Does it ship Magisk + Zygisk? (→ decides whether Sovereign's engine needs its
  own Zygisk support first.)
- Exact Android-17 SystemUI class/method for the global-actions list (decompile
  that ROM's SystemUI to confirm).
