# Sovereign System UI — one module for everything Sovereign adds to System UI

Its parts: the Foxgate power menu (FoxgateHook), the fox volume panel (FoxVolume), the
Sovereign Island (FoxIsland; its song, downloads and timers come from FoxIslandFeed) and the charger signal for the charge animation and alarm.
Each has its own switch in the app. The module id stays `sovereign_powermenu` so that
older installs update in place.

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
