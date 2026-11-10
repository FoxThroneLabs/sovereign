# Beta Root Probe — standalone tester app (founder decision 2026-10-26 ~23:54)

Status: BUILT + RUN 2026-10-27 ~01:34 (as a :probe module in the
Sovereign project — same package com.sovereignlabs.probe / own uid;
the standalone-project shell never landed and the module route
serves the spec's intent). First run produced the Grants spike
evidence the same night: daemon knock answered with a first frame
("err root-or-shell-only" — refused fast, by uid), /vendor/bin/su
VISIBLE and on PATH, su exec dead at execve (error=13, SELinux)
→ Stage A.13 policy built in response (attempt 30). Fox icon +
header added in v2 (founder ask, 2026-10-27). Sequence from here:
the Grants door (release-gating), with this same probe build as
its acceptance test.

## What it is
A tiny standalone Android app shipped to beta testers so they can see, with
their own eyes, exactly what a stranger app sees of Sovereign's root.
Separate package (proposal: com.sovereignlabs.probe) and its own uid —
non-negotiable: if it lived inside Sovereign, the daemon gate would admit
it and the test would prove nothing.

## Root state for the probe
OFF, by design, for now. The daemon stays default-deny for the probe
exactly as for every other third-party app. When the Grants door lands,
the founder grants the probe manually in Sovereign like any other app —
the probe is never special-cased.

## Checks (all read-only, no state changes)
1. Sovereign installed? (package presence: com.sovereign.app)
2. Daemon knock: connect to abstract socket @sovereignd; report whether a
   daemon answered and whether this app was refused as not granted.
3. su discovery: scan PATH + the standard locations legacy checkers use
   (/system/bin/su, /system/xbin/su, /su/bin/su, /vendor/bin/su, ...).
4. su exec attempt: `su -c id` with a hard timeout; show exit code and
   output verbatim.
5. Device facts through normal routes: model, build fingerprint, slot
   suffix prop, SELinux mode if readable from an app context (report
   "unreadable" honestly if not).

## Verdict wording doctrine (founder 2026-10-26: "the beta app will tell
them that root's not active yet")
The banner states the precise truth in one sentence; the words ROOTED /
NOT ROOTED never appear bare anywhere in the app.
- Pre-Grants (today's truth): "Sovereign's own root is live. Root for
  other apps is NOT ACTIVE YET — it arrives with the Grants update. This
  app is not granted, and that is correct for now."
- Granted: "Root is ACTIVE for this app — su returned uid=0."
- No Sovereign on device: "Sovereign not found on this device."
Each check row gets a plain-language result a tester can screenshot for
support; raw outputs shown under a details fold.

## Distribution
Rides the beta channel (Worker-gated, per-tester), versioned alongside
Sovereign builds. When Grants ships, the SAME probe build is the
acceptance test: grant -> rerun -> uid=0.

## Build notes
Anon-authored Kotlin, single-activity, minimal UI (no theming work).
Separate Studio project on the founder's PC; standard gates apply
(gradle assembleDebug, lastUpdateTime check, on-device verdict).
