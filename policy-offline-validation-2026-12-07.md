# Sovereign — offline policy validation results (2026-12-07)

Goal of this session: continue the root/policy work and **prove, offline,
that the patched SELinux policy will not break the phone** before any
flash. No device was touched.

## What was tested

Two real compiled policies (both `SE Linux policy v30`, split-policy
`precompiled_sepolicy`), extracted with `debugfs` (no mount):

- **Stock Pixel 7 (panther):** `Pixel 7 Stock Rom/images/vendor.img`
  → `precompiled_sepolicy`, 1,190,632 bytes,
  sha256 `6ea6cbe4…3737c40`. Pristine, Google-signed.
- **Attempt-59 (patched, A.37):** `attempt59-package/.../sovereign_attempt59_vendor.img`
  → `precompiled_sepolicy`, 1,155,428 bytes,
  sha256 `26dc773f…655c2f`. (Different build vintage than the stock
  rom above — cp4a.261105 vs cp4a.261205 — so it is NOT stock+A.37 of
  the same base; used only as an independent real sample.)

## Finding 1 — upstream libsepol is the WRONG oracle for Android policy

`checkpolicy -b`, `seinfo`, `sesearch` (setools 4.4.4 / libsepol 3.5,
installed via apt) **reject every Android policy**, including the
pristine Google stock one, with:

```
libsepol.validate_avtab: Invalid avtab
libsepol.policydb_validate: Invalid policydb
```

Since unmodified Google policy that boots the phone daily fails the same
way, this is upstream libsepol's `validate_avtab` being stricter than
Android's loader — a false positive, **not** a defect in our patch.

> Corrects the assumption in `policy-load-design-2026-12-07.md`
> ("verified loadable by secilc/libsepol offline"): upstream
> libsepol/secilc/checkpolicy is NOT a usable offline loadability oracle
> for Android policy. The real loadability gate is an Android kernel —
> i.e. an emulator/Cuttlefish boot or the gated on-device test.

## Finding 2 — Sovereign's own parser is a faithful oracle

`policypatch <file>` round-trips **byte-identical** (SHA-256 equal,
0-byte unparsed tail, walk lands exactly on EOF) for:
- stock Pixel policy ✅
- attempt-59 patched policy ✅
- the freshly patched stock output (below) ✅

## Finding 3 — `patch-a37` on the real stock Pixel policy is clean

`policypatch patch-a37 stock_sepolicy out` → **STAGE A.37 PATCH
VERIFIED**, +885 bytes, output re-parses clean. Its self-verification
gates, which are the ones that bear on "won't brick boot":

- **(e) preservation:** all 64,981 stock avtab entries and all 3,263
  stock type datums present unchanged — patch is purely additive.
- **(f) duplicate-key gate:** zero duplicate avtab keys among 65,036
  entries (the kernel `avtab_insert` acceptance criterion).
- **(d) neverallow spot-check:** no appended rule grants `load_policy`,
  `read_policy` or `setenforce` (Leg 0 absent, as specified).
- **(c) accounting:** entire +885 B delta reconciled; SYM_TYPES +3
  (sovereignd domain + 2 exec types), avtab +55 appends, all other
  regions byte-identical to stock.
- The six A.37 versioned-domain `connectto` doorbells are present.

A.37 source itself was already written back into `patch.rs`
(`a37_allow_specs()`); `STAGE-A37-spec.md` was stale and is now updated.

## Finding 4 — the REAL Android kernel accepts the patched policy (Cuttlefish)

The missing load oracle (an actual Android kernel) was obtained with
Cuttlefish: `cvd fetch` (aosp-android-latest-release,
`aosp_cf_x86_64_only_phone`, build 17087704) + `cvd create`, booted
headless on this PC (KVM). Device put in **permissive** so the
`load_policy` restriction doesn't block the experiment, then each policy
written to `/sys/fs/selinux/load` and the kernel's verdict read from the
`dd` write() result (`EINVAL` on reject) + `type=1403` load audit.

Kernel is policydb **v35** (reads the v30 Pixel policies down-level).

| Policy written to `/sys/fs/selinux/load` | Kernel verdict |
|---|---|
| stock Pixel (control) | ACCEPTED — write_rc=0, `type=1403 res=1`, capability banner |
| A.37-patched (patch-a37 from stock) | ACCEPTED — write_rc=0, full write, banner |
| attempt-59 (real on-phone build) | ACCEPTED — write_rc=0, full write, banner |
| corrupt header (magic smashed) | REJECTED — write_rc=1, `EINVAL`, 0 bytes |
| truncated policy | REJECTED — write_rc=1, `EINVAL`, 0 bytes |

The negative controls prove the oracle is discriminating: the kernel
really validates and rejects malformed policydbs. Therefore a real
Android kernel loads the A.37 policy exactly as it loads Google's stock
policy. **This closes the offline load-safety question** and fully
explains Finding 1 (upstream libsepol was simply wrong about Android
policy — the kernel accepts what libsepol rejected).

Caveat: Cuttlefish uses a generic Android kernel, not the Pixel's. The
kernel policydb loader is device-independent, so this proves the policy
is structurally loadable; the Pixel's own kernel is the final on-device
gate (A.37 `connectto` still to be confirmed live, per below).

## Residual risk / NEXT

Offline risk is minimized but not zero: the one thing not provable with
the tools here is whether the Android **kernel loader** accepts the
patched policy (upstream libsepol can't stand in for it). That is the
remaining gate, and it is exactly the planned step 4 of the init_boot
design:

- **Recommended next:** boot a patched policy under **Cuttlefish** (an
  Android kernel) and confirm `/sys/fs/selinux/load` accepts it — the
  true loadability oracle. This needs a Cuttlefish guest image (download)
  + the android-cuttlefish host tooling already in this tree.
- Then the gated on-device A.37 `connectto` validation (attempt 59 was
  never confirmed on-device).

Repro of this session's checks (scratchpad, not committed): extract with
`debugfs -R "dump /etc/selinux/precompiled_sepolicy <out>" <vendor.img>`,
then `policypatch <out>` and `policypatch patch-a37 <stock> <patched>`.
