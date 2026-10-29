# Grants prompt wake fix — prep brief (Anon, 2026-10-28, for tonight's catch-up session)

## Located evidence (daemon/src/main.rs)

- `wake_grant_app(id)` at line 942, called from the park path. It spawns, on a side thread:
  `/system/bin/am start -n com.sovereign.app/.GrantPromptActivity --es sovereign_grant_id <id>`
  with stdin/stdout/stderr all `Stdio::null()` and the exit status discarded (`let _ =`).
- The header comment (lines 936-941) says the silence is deliberate BECAUSE "The Activity does not exist until the app half of the Grants door ships, so failure is the EXPECTED outcome today." The app half has since shipped (GrantPromptActivity renders, verdicts flow). The comment's premise is dead; the silence is now pure debt — ANY failure mode (spawn refusal, SELinux, am permission denial) is invisible by construction.
- Field fact (acceptance run, Oct 28): the wake never fired on the real phone; the foreground `grant-pending` poll caught every prompt. Degradation is safe (never grants), so this is a reliability fix, not a security fix.

## Candidate failure modes (to distinguish tonight with evidence, not guesses)

1. **SELinux**: sovereignd domain executing /system/bin/am (app_process) and/or the binder call into system_server for the activity start gets denied; the denial would be in the kernel log the app can't read — but a daemon-side status capture would at least show am's exit/output.
2. **am's own gate**: `am start` from a non-shell, non-root context can be refused ("Permission Denial: startActivityAsUser") even when the exec works.
3. **Process mechanics**: am as a child of sovereignd may die with the thread or inherit a bad environment.

## Fix shape (decide tonight)

- Step 1 (always): stop discarding — capture am's stdout/stderr/exit into the daemon log per wake attempt. One build + one park test tells us which failure mode is real.
- Step 2 (depends on evidence): if SELinux, a Stage A.18 policy stage + daemon round; if am's gate, an alternate channel (e.g. the daemon signaling through a path the app can watch, or `cmd activity`); if mechanics, spawn hygiene.
- Keep the fallback poll regardless; the wake is an optimization, the timeout stays the bound.

## Session context

Catch-up night (missed Oct 27 to the health scare): tonight Oct 28 post-shift, founder called it to 5 AM. Board after this: honesty-pass batches, Foxlink NEARBY_WIFI_DEVICES fix; scope freeze holds — this is closing an existing Grants fix-list item, not a new feature.

## VERDICT (2026-10-29 01:11 EDT, attempt 35 / sovereignd v0.6.1, bundle sovereign-support-20261029-0111)
Daemon log, verbatim:
- `grant prompt parked: id=1 uid=10314 pid=15510 packages=com.sovereignlabs.probe argv="/system/bin/sh -c id"`
- `grant wake: id=1 am spawn failed: Permission denied (os error 13)`
- `grant verdict: id=1 uid=10314 verdict=timeout (silence = deny)` (60s later)

Failure mode 1 confirmed, in exec form: SELinux denies sovereignd the exec of /system/bin/am itself - the spawn never happens, so am's own gate (mode 2) and process mechanics (mode 3) were never reached. Next step is Stage A.18: policy for the am exec chain (am script -> sh -> app_process, execute_no_trans), then re-park and read the next line v0.6.1 hands us (once spawn succeeds, am stdout/stderr is captured). Expect possibly a binder rung after that.

## VERDICT 2 (2026-10-29 01:45 EDT, attempt 37 = A.18 + A.19, bundle sovereign-support-20261029-0145)
- `grant wake: id=1 am status=exit status: 134 stdout="" stderr="Binder driver '/dev/binder' could not be opened. Error: 13 (Permission denied) Opening '/dev/binder' failed. Terminating. libc: Fatal signal 6 (SIGABRT) ... (cmd)"`
- A.18 PROVEN on-device: am spawns (the os error 13 spawn failure is gone). A.19 PROVEN as far as it goes: app_process loads and runs to binder init (no jar/map death).
- Next wall: /dev/binder open - sovereignd -> binder_device:chr_file is NO ALLOW (query-pinned vs stageA19); shell's union is { ioctl read write getattr lock append map open watch watch_reads }. Stage A.20 = allow sovereignd binder_device:chr_file { ioctl read write open map } (the binder_use core). Ladder paused by founder order after this flash; A.20 builds on his word.
