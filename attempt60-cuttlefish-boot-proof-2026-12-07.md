# Attempt 60 — Cuttlefish boot proof (2026-12-07)

First end-to-end boot of our `init_boot` shim on a real Android kernel.
No phone touched. Done on a throwaway Cuttlefish VM (Android 17.0.0,
`aosp_cf_x86_64`, build 17087704, KVM on this PC).

## What was proven ✅

Our PID-1 init (`sovereign-init/sovereign_init.c`, x86_64 build
`vm-artifacts/sovereign_init.x86_64`) was injected into the CF
`init_boot` ramdisk with `cpio_surgery.py` (init → init.real, our init
in as init; device nodes preserved), repacked with `mkbootimg`, booted
with AVB verification disabled (`vbmeta --flags 2`, throwaway VM).

Full kernel console (`cuttlefish/instances/cvd-3/kernel.log`):

```
[1.536] Run /init as init process                      <- kernel execs OUR init as PID 1
[1.538][T1] [sovereign] init: PID 1 up, handing off to real init
[1.541] init: init first stage started!                <- real init.real took over
```
...and the device reached `sys.boot_completed=1`.

So, on a real Android 17 kernel:
- our init runs as **PID 1**,
- it **hands off to the real init** (execs `/init.real`),
- Android **boots fully**.

This resolves the scariest unknown: **the fail-safe handoff works**, so
a Sovereign `init_boot` degrades to "boots without Sovereign," not a
brick. `cpio_surgery.py` + `mkbootimg` repack is correct and bootable.

## Tooling / method notes

- CF's on-device `dmesg` ring evicts everything before ~t=4s (audit
  spam), and the real init mounts a fresh `/dev` tmpfs that shadows the
  markers our init/monitor drop in `/dev`. So **neither on-device dmesg
  nor the `/dev/sov_*` markers are usable as proof** — the CF
  `kernel.log` console file (full, from t=0) is the oracle.
- AVB on CF: `vbmeta.img` had verification enabled (Flags 0) with an
  init_boot hash descriptor. Rebuilt it with `avbtool make_vbmeta_image
  --flags 2` (VERIFICATION_DISABLED) to boot the modified image. CF
  ships the test keys at `etc/cvd_avb_testkey_rsa*.pem`. Originals
  backed up: `init_boot.img.orig`, `vbmeta.img.orig` in `~/cuttlefish-test`.

## Policy-bind interception — PROVEN on CF ✅ (phase 2, same day)

A CF-matched init was built and the bind was proven to win the load race.

Build: `gcc -static -O2
-DPOLICY_TGT='"/proc/1/root/odm/etc/selinux/precompiled_sepolicy"'
sovereign_init.c` with a regenerated `sepolicy_data.h` embedding an
**A.37-patched copy of CF's own `precompiled_sepolicy`**. The Sovereign
patcher handled CF's v30 policy natively: round-trip byte-exact, and
`patch-a37` VERIFIED on it (49,418 stock avtab entries preserved, zero
duplicate keys, +885 B, adds the `sovereignd` type). Both CF stock and
the patched copy were first confirmed to load on the live kernel
(`write_rc=0`). Repacked into init_boot via `cpio_surgery.py` +
`mkbootimg`, booted on CF (vbmeta verification disabled).

Marker method: `sovereignd` appears **0×** in CF stock policy, **3×** in
our A.37 copy — so its presence in the *live loaded* policy is proof our
file was loaded.

Result after boot (`sys.boot_completed=1`):
- `kernel.log`: `[1.538][T1] [sovereign] init: PID 1 up …` (our init ran).
- `/sys/fs/selinux/policy` (the policy the kernel is actually running)
  pulled live = **909,515 bytes with 3× `sovereignd`**. CF stock is
  **908,630 bytes, 0× `sovereignd`**. Size matches our embed exactly;
  the only source of the `sovereignd` type is our binary embed.
  (SHA differs from the input only because the kernel re-serializes on
  export; size + marker are conclusive.)

Therefore, on a real Android 17 kernel: our init bound our A.37 policy
over `/odm/.../precompiled_sepolicy`, `selinux_setup` read **our** file,
and the device booted with our policy active. **The interception works.**

Caveat on the monitor kmsg: only the PID-1 line shows in `kernel.log`;
the monitor's "policy bound" kmsg still did not appear even though the
bind demonstrably succeeded — a logging quirk (monitor writes from the
post-switch_root old-root context), not a functional gap. Worth tidying
so the success path is self-evident in logs.

## On-device (phone) — still the final gate

CF uses a generic Android kernel, not panther's, and the arm64 init
(`attempt60-arm64/sovereign_init.arm64`) has not been booted. The Pixel
remains the final gate; today's result de-risks the handoff, not the
device-specific policy load.
