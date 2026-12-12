# Stage A.37 — spec (source recovery)

Why this file exists: stages A.1–A.36 are real source in
`policypatch/src/patch.rs`. **A.37 was never written back into the
source** — it exists only compiled inside
`attempt59-package/.../sovereign_attempt59_vendor.img`. This file records
exactly what A.37 is so the rule is kept as source and carries into the
attempt 60 / `init_boot` policy, not stranded in a binary.

Authoritative description, from `attempt59-flash.ps1` (2026-11-23):

> Attempt 59 = attempt 58 with exactly one payload swapped: the SELinux
> policy, Stage A.36 → A.37. Daemon stays v0.8.3, su shim byte-identical
> to attempts 54–58. Stage A.37 is the grants-door completion: six new
> `{ connectto }` entries, one per versioned app domain
> (`untrusted_app_25/27/29/30/32/34`) toward sovereignd — Leg C granted
> the doorbell to the base `untrusted_app` type only, and modern apps run
> in the versioned domains, so their su could never reach the daemon
> (2026-11-23 Root Checker evidence: `avc denied { connectto }` in
> `untrusted_app_34`, shim exits "sovereignd unreachable").

## The rule, in words

For each versioned untrusted-app domain, allow it to connect to the
daemon's local socket. In `allow`-rule terms (one per domain):

```
# source domain            target                     class    perm
allow untrusted_app_25      sovereignd                unix_stream_socket  connectto
allow untrusted_app_27      sovereignd                unix_stream_socket  connectto
allow untrusted_app_29      sovereignd                unix_stream_socket  connectto
allow untrusted_app_30      sovereignd                unix_stream_socket  connectto
allow untrusted_app_32      sovereignd                unix_stream_socket  connectto
allow untrusted_app_34      sovereignd                unix_stream_socket  connectto
```

Notes:
- The exact class/target naming must match how A.1–A.36 express the base
  `untrusted_app → sovereignd` doorbell (Leg C). Mirror that spec's
  wording when porting; the six entries above are the same grant, just
  for the versioned domains. Confirm against `patch.rs` before encoding.
- The authoritative COMPILED copy of A.37 is the attempt 59 vendor image.
  If any doubt about the precise permission set, diff that image's
  avtab against the A.36 output (same method the `apply_a36.py` verifier
  uses) to read the exact entries back out.

## Status / next

- **A.1–A.36:** source in `patch.rs`. ✅ kept.
- **A.37:** ✅ written back as source in `patch.rs` — `a37_allow_specs()`
  (the six `connectto` entries above), wired into the `Stage::A37`
  include-chain and applied by `patch-a37`. Matches this spec exactly.
- **Not yet proven loadable offline:** this working copy has no stock
  `precompiled_sepolicy` fixture and no SELinux validator, so the A.37
  output has not been round-trip / load tested here. Supply a real
  compiled policy (Pixel recon or a Cuttlefish image) + a validator to
  close this.
- **Never proven on-device** (attempt 59 unconfirmed), so validate the
  versioned-domain `connectto` fresh once the `init_boot` build boots.

See `policy-load-design-2026-12-07.md` for how these rules get loaded in
the `init_boot` design.
