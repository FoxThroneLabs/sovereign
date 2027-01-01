# Sovereign System UI — one module for everything Sovereign adds to System UI

Its parts: the Foxgate power menu (FoxgateHook), the fox volume panel (FoxVolume), the
Sovereign Island (FoxIsland; its song, downloads and timers come from FoxIslandFeed), the
Kitsune matched set (Kitsune and the Kit* files) and the charger signal for the charge
animation and alarm.
Each has its own switch in the app. The module id stays `sovereign_powermenu` so that
older installs update in place.

## The Kitsune matched set

On while `Settings.Global sovereign_look` is `kitsune`; `sovereign_look_without` lists the
parts that are off and `sovereign_look_play` shows one part once. `Kitsune.java` names the
parts. Nothing is hooked and nothing is polled:

- Colors are runtime overlays that System UI registers itself (KitColors). The user's own
  theme setting is kept in `sovereign_look_before` and put back when the set goes off.
  Android keeps the layers over a restart, so `restore.sh` takes them off when the module
  can't: after an uninstall (`uninstall.sh`), or when Sovereign finds it isn't running.
- Everything drawn sits in windows nobody can touch, and only while it moves. The ring is
  cut out over the fingerprint reader, so the sensor stays clear.
- `stubs/` holds the hidden Android classes this compiles against. They never ship.

## The Foxgate

Holding the power button on an unlocked phone opens Sovereign's Foxgate
(`PowerMenuActivity`) instead of Android's power menu. No LSPosed, no ART method
hooking: a Zygisk module loads a 10 KB Java helper into System UI, and the helper
swaps System UI's power-menu object (`GlobalActionsComponent.mPlugin` and its
extension's `mItem`) for a wrapper. Everything else goes to the real menu.

Android's own menu shows when the phone is locked, when the Foxgate is switched off
in Sovereign (PowerMenuActivity disabled), when Sovereign isn't installed, and after
"Phone menu" in the Foxgate (broadcast `com.sovereign.powermenu.SHOW_STOCK`).

Crash guard: state in `/data/adb/sovereign/powermenu/`. The 4th System UI start
inside 5 minutes writes `tripped` and the hook stays out; Sovereign's Throne card
clears it ("Turn it back on").

Build: `./build.sh` (Magisk NDK + jdk-17 + d8) writes `out/sovereign_powermenu.zip`
and copies it to `app/src/main/assets/powermenu/`, which Sovereign installs itself.
ABIs: arm64-v8a, armeabi-v7a, x86_64, x86. Proven on the Cuttlefish VM (x86_64)
2026-12-26: Foxgate on hold, Phone menu, locked, switch off/on, crash guard, re-arm.
