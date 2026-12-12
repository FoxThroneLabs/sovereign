# Sovereign — our own init (design)

Date: 2026-12-07. Attempt 60, step 2 (second half). Pairs with
`policy-load-design-2026-12-07.md`, which decided *how* the SELinux rules
get loaded; this decides *what our init program does* around that.

Plain-language goal: put a tiny program of ours first in line when the
phone boots (inside the patched `init_boot`), have it quietly set up
Sovereign's pieces, then hand the phone back to Android's normal startup
so everything boots as usual. If anything about Sovereign is broken, it
must still hand off cleanly so the phone always boots.

## Where it sits

`init_boot` is an 8 MB ramdisk whose only real content is the startup
program `init` (confirmed: no kernel in that partition). Today that's
Google's `init`. We replace it with **our** `init`, keeping Google's
original alongside it (renamed), and our job is to do a little work then
run the original so boot proceeds normally. This is the same shape Magisk
uses; the code is ours.

## Boot sequence (what our init does, in order)

1. **Be PID 1.** The kernel runs our `init` as the first process.
2. **Do the bare minimum first-stage work**, then prepare the handoff.
   We do NOT reimplement Android's first-stage; we lean on the real
   `init` for all of it. (Magisk learned the hard way that rebuilding
   first-stage is unmaintainable — we don't.)
3. **Stage our binaries** into a tmpfs location that survives into the
   running system: `sovereignd` and the `su` shim, shipped inside our
   ramdisk. They live in RAM, so rescue works even when `/data` is the
   problem.
4. **Arm the policy interception** (per the policy-load design): set up
   the selinuxfs mock so that when the real `init` loads the SELinux
   policy, our helper catches it, injects A.13–A.37, and passes the
   patched policy to the kernel.
5. **Inject our `.rc` lines** so the real `init` will, on its own
   schedule, run:
   - `on post-fs-data`: `exec ... sovereignd --post-fs-data`
     (rescue check + module phase 1, before modules touch anything)
   - a `late_start` service for `sovereignd` (the daemon, su server,
     module phase 2), socket `@sovereignd`.
6. **Exec the real `init`.** From here the phone boots exactly like
   stock, except the policy carries our rules and the daemon starts.

## The one rule that cannot break: always hand off

Every step above is wrapped so that **any failure still execs the real
`init`**. A broken Sovereign must degrade to "phone boots normally
without Sovereign," never to "phone won't boot." Concretely:
- staging/mock/rc-injection failures are logged and skipped, not fatal;
- if our `init` can't find or exec the real `init` at the expected
  renamed path, it falls back to the known stock path;
- this is the first line of defence; the bootloop rescue (already built,
  `rescue.rs`) is the second, for failures that only show up later.

## Pieces to build (all PC-provable before any flash)

| Piece | New? | Can prove on PC? |
|---|---|---|
| our `init` (handoff, staging, rc inject) | yes | yes — run it in a chroot/VM, confirm it execs a stub "real init" and drops the rc lines |
| selinuxfs mock + policy patcher | yes (the fiddly one) | yes — feed it a stock compiled policy, confirm output = stock + A.13–A.37 (**DONE 2026-12-07**: `patch-a37` clean on the real stock Pixel policy). **NOTE:** upstream `secilc`/`libsepol` is NOT a valid offline load oracle for Android policy — it rejects even pristine Google stock; the real load gate is an Android-kernel boot (Cuttlefish). See `policy-offline-validation-2026-12-07.md`. |
| ramdisk repack of `init_boot` | tooling | yes — unpack stock `init_boot`, insert our init + binaries, repack, diff |
| `.rc` content | small | yes — static file, lint against init syntax |
| sovereignd `--post-fs-data` hosting | DONE | already unit-tested |

## Open, smaller decisions (don't block starting)

- **App ↔ daemon auth** without the vendor token file (SO_PEERCRED by
  uid is the leading option) — needed before on-device app test, not
  before the init/patcher proof.
- **State migration** `/data/misc/vold/sovereign` → `/data/adb/sovereign`
  — a one-time move in the first `--post-fs-data`.

## Suggested order of work (when given the go-ahead to build)

1. **Policy patcher first**, proven offline: stock policy in →
   stock + A.13–A.37 out, verified loadable. This is the highest-risk
   new piece; prove it before anything else.
2. **Ramdisk repack tooling**: reliably unpack/repack `init_boot`.
3. **Our init**, proven in a chroot/VM against a stub real-init.
4. **Integrate**: build a patched `init_boot`, boot it in an emulator if
   one can run this image; otherwise straight to the gated on-device
   test with stock images staged (the lesson from 2026-12-07: full
   factory image on hand, build fingerprint confirmed, before flashing).

## Why this is the right shape

It keeps us off `vendor` entirely (the thing that broke on 2026-12-07),
it leans on the real `init` instead of rebuilding it, every new piece is
provable on the PC before touching the phone, and it fails safe: the
worst case is "boots without Sovereign," not a brick.
