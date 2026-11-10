# OTA Survival — build plan (from the 2026-10-26 Option 2 spec)

Prepped 2026-10-30 by Anon, the night the founder called the finish line:
"Two more flashes and were officially rooted" — flash 1 = attempt 40
(Stage A.21), flash 2 = this build (attempt 41).

## Preconditions — status

- Spec sequencing said: build AFTER SOVEREINED lands (the app must talk to
  the daemon before asking it to write a partition). MET — attempt 39
  flashed 2026-10-29, root verdict PROVEN on-device 2026-10-30.
- Attempt 40 (Stage A.21, `cmd` startup posture) is built first so the OTA
  attempt's policy base is the final cumulative policy.

## Numbering — resolved honestly

The spec names the policy delta "Stage A.16". The policypatch enum
cannot take A.16 retroactively: the cumulative ladder stepped
A.15 -> A.17 on purpose (patch.rs reserves the number for this feature)
and every stage's `includes_*` chain is ordered. The block-device grant
therefore implements as the next cumulative stage, **A.22**, and
"A.16 / OTA survival stage" stays the feature's name. No history is
rewritten; the reservation comment in patch.rs gets a pointer here at
build time.

## Evidence already in hand (locate-first, done 2026-10-30)

- Query against the running Stage A.20 policy (policypatch query,
  precompiled_sepolicy.stageA20):
  `NO ALLOW  sovereignd -> block_device : blk_file`
  => the slot-write DOES need a policy grant. A.21's two rules do not
  touch block access, so the answer carries to the A.21 base unchanged.

## Open locates — first hour of the build session

1. The /dev/block/by-name/vendor_<slot> node LABEL on the real device:
   block_device vs a vendor-specific type. The 2026-10-30 bugreport
   does not carry it. Get it as root (`ls -Z /dev/block/by-name/`) in a
   support session, then query the policy for that exact type.
2. Whether the Stage A.8 toolbox family already covers `bootctl`
   (slot-state reads) — verify against main.rs specs, don't assume.
3. Detection signal: update_engine state files vs slot metadata via
   bootctl — pick from what (1)/(2) prove readable.

## Build sequence (one attempt, four parts)

1. **Daemon v0.8.0** (daemon/src, new verbs):
   - `stage-file`: chunked streaming verb — app streams the image into
     /data/misc/vold/sovereign; daemon hashes on completion. (The 1 MiB
     exec-frame cap rules out stdin; socket streaming per the spec's
     PREFERRED route.)
   - `write-vendor-image`: gates BEFORE the target opens — image size
     == partition size exactly; target slot != running slot (hard check
     against the running slot suffix); staged hash on file. Then:
     sequential write, fsync, close, re-open, full readback hash,
     compare. Any mismatch = slot reported UNPATCHED, never half-done
     silently. Every step logged to daemon.log.
2. **Policy Stage A.22**: the block grant the query + label locate
   prove: `allow sovereignd <node-type>:blk_file { open read write
   getattr ioctl lock }` (perms trimmed to what the daemon's write path
   actually uses — evidence rule). Plus whatever (2)/(3) prove the
   detection reads need, each named by a denial or a query, nothing
   speculative.
3. **App round**: detection on app start + slow cadence; ONE Home card
   below status + a Tools entry. Honest states only: "No update
   staged" / "Update staged — unpatched" / "Update patched (verified)"
   / "Patch failed — use the PC script". Progress = real bytes from
   daemon reports. Battery gate: refuse to start under 30% unless
   charging. The app never writes the partition itself.
4. **Attempt 41 package**: A.22 policy + daemon v0.8.0 + app round,
   family-format image + hash-gated flash script. Restore target stays
   attempt 15.

## Test ladder (his Pixel 7, in order — spec's ladder, current numbers)

1. Dry run: running attempt 41 on slot A, write the SAME attempt-41
   image into slot B's vendor via the new verb; verify readback hash;
   boot B; confirm SOVEREINED on B.
2. Rollback drill: fastboot --set-active back to A; confirm A untouched.
3. First real ride: the next monthly OTA — hold the reboot, patch
   ahead, reboot, verify. (The developer-options "Automatic system
   updates" toggle must be OFF for this to be safe — advised
   2026-10-30; founder's tap still owed.)

## Distribution — deliberately out of this build

Per-tester signed URLs ride the beta-gate rails (Worker + R2), which
are not built yet — that gate is Beta Round One's long pole, shared
with enrollment. The founder's own dry run + first ride use images
from the local pipeline; the PC flash script for each new build stays
published alongside as the standing fallback. OTA survival ships to
testers only when the gate exists.
