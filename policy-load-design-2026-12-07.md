# Sovereign — how our init loads the SELinux policy (design)

Date: 2026-12-07. Decision doc for attempt 60, step 2 (the gate).
Device: Pixel 7 (panther), Android 17, `init_boot` = ramdisk only (8 MB,
no kernel — confirmed from the stock image). Split SELinux policy with a
precompiled policy shipped on `/vendor`.

Plain-language goal: when the phone turns on, Android builds a security
rulebook (the "SELinux policy") and then locks it. Sovereign needs its
own rules (A.13–A.37 — the ones that let the daemon talk to the system
and let apps reach root) to be in that rulebook. The question is *how*
our code gets them in, now that we patch the tiny `init_boot` partition
instead of baking them into `vendor`.

## How the phone loads the policy today (the facts)

1. The kernel starts `init` from the `init_boot` ramdisk. `init` is the
   very first program (PID 1).
2. Early in first-stage, `init` mounts `selinuxfs` at `/sys/fs/selinux`,
   assembles the policy, and writes it to the kernel through
   `/sys/fs/selinux/load`.
3. On a split-policy device, `init` either loads the **precompiled**
   policy from `/vendor/etc/selinux/precompiled_sepolicy` (used only if
   the hashes of the `system`/`product`/`system_ext` CIL pieces match
   what vendor was built against) **or**, on any mismatch, compiles the
   policy on the fly from the CIL fragments.
4. Once loaded, the policy is effectively sealed for the rest of boot.

So there is exactly one moment that matters: **the instant `init` writes
the assembled policy to the kernel.** Whoever controls that write
controls the rulebook.

## The three ways in

### Option 1 — swap the precompiled policy file (our old plan A)
Put a patched `precompiled_sepolicy` where `init` will read it.
- **Problem:** that file lives on `/vendor`, the partition we are
  deliberately no longer touching. We can't change it there without
  being back in the vendor-flashing business that broke things on
  2026-12-07.
- **Also:** if the hashes don't line up, `init` ignores the precompiled
  file and compiles from CIL anyway, so the swap silently does nothing.
- **Verdict: rejected.** It drags us back onto vendor and is fragile.

### Option 2 — reload the whole policy after init (our old plan B)
Let `init` load the stock policy, then write our own full policy to
`/sys/fs/selinux/load` afterward.
- **Problem:** by the time we run, the policy is already active and
  domains have started under it; a late full reload is racy, and writing
  to `load` needs the `load_policy` permission in *our* context, which
  the stock policy won't give a process that init just spawned.
- This is exactly the approach Magisk tried early and then abandoned as
  "not scalable."
- **Verdict: rejected.** Right idea, wrong moment.

### Option 3 — intercept init's own load and patch in memory (recommended)
Our `init` becomes PID 1 (it already is, from the patched `init_boot`).
Before handing off to the real `init`, it arranges to **catch the policy
at the exact moment the real `init` tries to load it**, inserts our
A.13–A.37 rules into the compiled policy in memory, and lets the patched
version be what actually reaches the kernel. Then it execs the real
`init` so boot continues normally.

Two known techniques for the interception, both proven by Magisk on
split-policy phones like the Pixel 7:
- **selinuxfs mock (preferred):** our init replaces the kernel's
  `/sys/fs/selinux/load` node with a FIFO (a fake pipe) wired to a tiny
  pre-init helper. The real `init` writes the policy into the pipe
  thinking it's the kernel; our helper reads it, patches it, and writes
  the real kernel node. Robust and version-stable.
- **`LD_PRELOAD` hook:** start the real `init` with a small shim that
  intercepts its `security_load_policy()` call and patches the buffer
  before it reaches the kernel. Simpler, but more exposed to hardening
  on newer Android.

- **Verdict: chosen, selinuxfs-mock first.** It patches the rulebook at
  the one moment it's writable, needs no kernel patch (unlike KernelSU),
  and never touches `/vendor`.

## What this means we have to build

1. **Our init** in the `init_boot` ramdisk: does its first-stage work,
   sets up the selinuxfs mock, execs the real init. (New code.)
2. **A policy patcher:** reads the compiled binary policy, adds our
   rules, writes it back. This is the one genuinely new, fiddly piece —
   it's what `magiskpolicy` does using `libsepol`. We reimplement it
   (our own code against the public SELinux policy format / our own
   `libsepol` build), consistent with Sovereign's "nothing copied from
   Magisk" rule — the *technique* is public; the *code* is ours.
3. **The rc hooks + binary exposure** from attempt 60 steps already
   planned: start `sovereignd --post-fs-data` and the service, expose
   the binaries from tmpfs.

## Risks / unknowns to prove on the PC first (no phone)

- Confirm the Pixel 7 build uses the **FIFO-mockable** load path (it
  should — it's split-policy, Android 13+), by inspecting the stock
  `init_boot` ramdisk's `init` behavior and the selinuxfs nodes.
- Decide patcher route: our own minimal binary-policy editor vs. linking
  a trimmed `libsepol`. (Licensing: `libsepol` is LGPL — linkable, but
  keep it a separate component so Sovereign's own code stays ours.)
- A.37 was **never actually proven on-device** (attempt 59 is
  unconfirmed), so whichever path we take, the versioned-app-domain rule
  must be validated fresh once the init_boot build boots.

## Bottom line

Stop trying to hand `init` a pre-made policy (Option 1) or to overrule it
afterward (Option 2). Instead stand in the one doorway the policy must
pass through and edit it as it goes by (Option 3, selinuxfs mock). It's
the proven method on this class of device, needs no kernel patch, and
keeps us entirely off the `vendor` partition — which is the whole reason
we're moving to `init_boot`.
