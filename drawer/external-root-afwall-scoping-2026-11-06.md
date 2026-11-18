# External root (AFWall+) — scoping note before any A.34 is designed

Prepared 2026-11-06 (background research, while the founder sleeps).
Purpose: reconcile two records that do not sit together, BEFORE a
policy rung is built on Friday night. Locate first, build next.

## What is confirmed

- 2026-11-06 ~02:44 EST: AFWall+ launched, hung ~49 s on its root
  request, reported it could not acquire root. The support bundle's
  daemon log has traffic before and after, and ZERO lines for
  AFWall+'s uid — no park, no failed auth. Its request never reached
  sovereignd. (Founder-shared bundle sovereign-support-20261106-0254;
  verdict delivered in main chat 2026-11-06T07:55Z.)
- Working diagnosis delivered to the founder: Joint 1, the exec
  boundary — "no copy of su an ordinary app can both find and
  execute."

## Why that diagnosis is too broad as stated

The grants door has already worked end-to-end for a stranger app on
this phone:

- policypatch Stage A.13 (attempt 30) created the
  sovereignd_shim_exec type and granted appdomain
  { getattr execute execute_no_trans } on it; A.14 merged
  { read open }; A.15 merged { map }. All cumulative in the live
  A.33 policy. (policypatch/src/patch.rs, a13/a14/a15_allow_specs
  and apply_stage_a13/a14/a15 docs.)
- Every attempt image builder since 30 — including
  build_attempt52.py (LABEL_SU, line 52; stamp line 133) — relabels
  /bin/su in the vendor image to sovereignd_shim_exec.
- The beta root probe (com.sovereignlabs.probe) execs bare
  `su -c id` via ProcessBuilder (PATH lookup) —
  code/probe/MainActivity.kt line 189.
- Grants-probe acceptance run, 2026-10-28, physical Pixel 7,
  Stage A.17 policy: all 7 tests PASS — stranger probe parked,
  prompt fired, Allow-once and Always both returned uid=0, across
  reruns and a reboot. (drawer/grants-probe-acceptance-runbook.md.)

So "apps can't execute su" was false for the probe on A.17, and the
policy grants it relies on are still in A.33. The AFWall+ failure is
therefore one of:

  (a) a REGRESSION between A.17 (Oct 28) and the current
      Attempt 52 / A.33 build (daemon or policy), or
  (b) AFWALL+-SPECIFIC su discovery: it never execs a su it can
      reach — e.g. a fixed search-path list that omits /vendor/bin,
      or a pre-check that fails before any exec is attempted.
      Zero daemon arrivals fit (b) exactly, and also fit (a) if the
      break is at spawn.

Shizuku+'s "Start (for rooted devices)" failing the same night is a
second data point for the same question — which invocation it uses
(bare su vs fixed path) is not yet known.

## The discriminating test (5 minutes, no flash, do FIRST tonight)

Re-run the probe app on the CURRENT build, before the Attempt 53
flash changes the daemon:

- Probe reaches the daemon / returns uid=0 after a grant
  → the door is alive; (a) is dead. The fix is about how AFWall+
  finds su, NOT a new appdomain exec rung — A.13–A.15 already are
  that rung. Do not build A.34 as an exec grant.
- Probe now also fails with zero daemon arrivals
  → regression confirmed; diff the A.17→A.33 stages and the daemon
  versions for the shim/socket path before designing anything.

Either result names the joint. Building A.34 before this run risks
rebuilding a rung that already exists while the real break sits
elsewhere.

## Not in scope of this note

Attempt 53 (daemon peer-gate for the Sovereign app's own module
verbs) is a separate failure, code-ready, and still tonight's
flash. This note concerns only the external-app su path.
