# Attempt 60 — on-device pre-flight & go/no-go (2026-12-07)

The Pixel is the final gate. Everything below is already proven on PC;
this is the checklist for flashing `init_boot_panther.img` onto panther
without risking a brick. Read the whole thing before plugging in.

## What you are flashing (verified this session)

| Fact | Value |
|---|---|
| Image | `attempt60-arm64/init_boot_panther.img` (8,388,608 B) |
| Image sha256 | `68b8b40e7b22706c5673def6af527aed191ecf5ab02aa23f2d44fe76c8e3ce79` |
| Packed `/init` | = `sovereign_init.arm64`, sha `41bd0aa6…f11c39` (aarch64 static) |
| Packed `/init.real` | = THIS rom's stock init, sha `fe8b9d5d…2bb85` |
| Embedded policy | `patch-a37(stock panther)`, sha `6bbd3279…6847f`, 1,191,517 B, 3× `sovereignd` |

- The embedded policy is **reproducible**: `patch-a37` of the stock
  panther `precompiled_sepolicy` (`6ea6cbe4…3737c40`) yields exactly the
  embedded bytes, and re-verifies clean (64,981 stock avtab entries
  preserved, 0 duplicate keys, no `load_policy`/`read_policy`/`setenforce`
  grants, +885 B additive).
- `init.real` is **bit-identical** to the init inside the stock
  `init_boot.img` of this rom — so the fail-safe handoff lands on the
  genuine Google init. Worst case = "boots as stock, without Sovereign."

## Gate 0 — the phone must match this rom (STOP if it doesn't)

The image embeds this build's policy and stock init. Flashing it onto a
different build is the one way this could misbehave.

- On phone: Settings → About phone → Build number, OR
  `adb shell getprop ro.build.fingerprint`.
- Must be: `google/panther/panther:17/CP4A.261205.008.B2/16937301:user/release-keys`
  (build `CP4A.261205.008.B2`, security patch 2026-12-05).
- If it differs: **do not flash.** Re-extract the stock + patched policy
  from the rom that matches the phone first.

## Gate 1 — rescue ready before you touch anything

- Bootloader unlocked (`fastboot getvar unlocked` → `yes`). If locked,
  stop — flashing a locked panther with a mismatched init_boot bricks it.
- Full factory image on hand (you have it):
  `Pixel 7 Stock Rom/images/` — `init_boot.img` and `vbmeta.img` are the
  two you need to revert this change.
- Charge ≥ 50%.
- `fastboot` works: `fastboot devices` lists the phone in bootloader mode.

## Flash (fastboot, bootloader mode)

init_boot has no A/B-only quirk here, but flash the current slot explicitly.

```
adb reboot bootloader
fastboot getvar unlocked          # expect: unlocked: yes
fastboot getvar current-slot      # note a or b

# optional but cleanest on unlocked panther: relax AVB so the modified
# init_boot is accepted without an orange-state hash complaint
fastboot --disable-verity --disable-verification flash vbmeta vbmeta.img

fastboot flash init_boot "init_boot_panther.img"
fastboot reboot
```

Flash `vbmeta.img` from the stock rom (not CF's). On an unlocked
bootloader the phone boots even on an AVB mismatch, so the vbmeta step is
belt-and-suspenders, not strictly required — but it keeps the boot clean.

## Success criteria (in order)

1. **It boots.** `adb wait-for-device` then
   `adb shell getprop sys.boot_completed` → `1`. This alone proves the
   handoff works on panther's own kernel.
2. **Our init ran as PID 1.** `adb shell dmesg | grep sovereign`
   → `[sovereign] init: PID 1 up, handing off to real init`.
   (dmesg may have rotated; not fatal if missing — step 3 is the real proof.)
3. **Our policy is live.** The clean proof, but it needs a domain with
   `read_policy` — plain `adb shell` (shell domain, enforcing) is denied,
   so this works only once root/su is up:
   ```
   adb shell su -c 'cat /sys/fs/selinux/policy' > live_policy
   ```
   Then on PC: `grep -c sovereignd live_policy` → **≥1** means the kernel
   loaded OUR A.37 policy. Stock panther policy has 0×. (Do not read this
   as failure if it's "Permission denied" before su works — that's the
   normal enforcing restriction, not a sign the policy didn't load.)
4. **su → sovereignd reaches the daemon — the real end-to-end signal.**
   From an app's `untrusted_app_3x` domain, `connectto` the daemon socket
   succeeds (no `avc denied { connectto }` in logcat). If su works from an
   app, our A.37 policy *is* loaded — the connectto grant only exists in
   it. This is both the goal and the proof, and is what attempt 59 never
   confirmed. Watch for denials: `adb logcat -b all | grep -iE 'avc|sovereign'`.

## If anything is wrong — rollback

Degradation is designed to be "boots without Sovereign," but to fully
revert the partition:

```
fastboot flash init_boot "Pixel 7 Stock Rom/images/init_boot.img"
fastboot --disable-verity --disable-verification flash vbmeta "Pixel 7 Stock Rom/images/vbmeta.img"
fastboot reboot
```

If it won't boot at all (shouldn't happen — fail-safe + matching
init.real): `fastboot flash init_boot` the stock image as above. If still
stuck, the full factory `flash-all` from the stock rom restores
everything.

## Why the bind target is correct for panther (confirmed this session)

The interception bind-mounts over `/vendor/etc/selinux/precompiled_sepolicy`.
Verified from the stock rom that this is the path panther's init actually
reads:

- There is **no `odm.img`** — `/odm` is a directory inside vendor, and
  `/odm/etc/selinux` has **no `precompiled_sepolicy`** (only `*_contexts`
  and a 1-byte `odm_sepolicy.cil`). Init checks the odm path first, finds
  nothing, and falls through to `/vendor`.
- `/vendor/etc/selinux/precompiled_sepolicy` (1,190,632 B) is present with
  its sidecars (`precompiled_sepolicy.{plat,product,system_ext}_sepolicy_and_mapping.sha256`).
- Our patch edits **only** `precompiled_sepolicy`, not the plat/product/
  system_ext source CIL that those sidecars hash. So init's fast-path
  validation still passes → it loads the (bound) precompiled file directly
  instead of recompiling from CIL. The interception fires; it does not
  silently no-op.

(CF used `/odm` because Cuttlefish's layout differs — the arm64 build is
compiled with the `/vendor` target, confirmed in the binary's strings.)

## What is NOT yet proven (honest residual risk)

- panther's **own kernel** loading the policy. CF (generic kernel, same
  device-independent policydb loader) accepted it; panther's kernel is the
  last unproven loader. Structurally identical, but it is the real gate.
- The A.37 `connectto` working live (step 4) — never confirmed on any
  device. If it fails, Sovereign is inert but the phone is fine.
- The monitor's bind timing against panther's real-init schedule. On CF
  the bind won the race with margin; panther's timing is unverified but
  the monitor sweeps a ~12 s window.
