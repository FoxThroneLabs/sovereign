# Flashed panther A.40 — provenance (resolved 2026-12-10)

This directory is the **durable, reproducible record of the init_boot currently
flashed and live on the Pixel 7 (panther)**. Its inputs previously existed only in
the ephemeral session scratchpad (`.../scratchpad/pbuild-tiered/`), which a reboot or
cleanup would have destroyed. Copied here so the flashed image stays reproducible.

## What is flashed

| artifact | sha256 (16) | size | meaning |
|---|---|---|---|
| `init_boot_panther.tiered_a40_fix.img` | `fb178e360982f5b5` | 8388608 | **THE FLASHED IMAGE** |
| `sepolicy_data.h` | `69d739d6acf93569` | 7348416 | policy header compiled into init |
| `sovereign_init.arm64` | `1745647a1fcbb14e` | 2732664 | compiled /init payload in the image |
| `sovereignd.arm64.ccbb48dc` | `ccbb48dc38b3f431` | 767824 | daemon embedded in the image |
| `su_data.h` | — | 2043802 | su helper embed |
| `sovereignd_data.h` | — | 4735121 | daemon embed (xz) |
| `panther_a40.sepolicy` | — | 1191601 | raw compiled policy = **A.40** |
| `panther_a39.sepolicy` | — | 1191589 | raw compiled policy = A.39 (prev) |

Built 2026-12-10 14:28 (daemon `ccbb48dc` built 14:27).

## Policy numbering (bytes of the compiled sepolicy blob)
- `1191517` = ~A.37 (what the `~/sovereign-claude` trees still hold)
- `1191529` = A.38 (what `/mnt/projects/Sovereign/sovereign-init` still holds)
- `1191589` = A.39
- `1191601` = **A.40 — FLASHED** (sov_sepolicy_len in this dir's sepolicy_data.h)

## The tangle, resolved
**No git tree reproduces the flashed image.** All three trees' `sovereign-init/sepolicy_data.h`
are stale relative to what is flashed:
- `/mnt/projects/Sovereign` (branch claude-root-overnight, 143 dirty) → `6106e9a6`, A.38 (1191529)
- `~/sovereign-claude` (main) → `6f1c021a`, ~A.37 (1191517)
- `~/sovereign-claude-copy` (master) → `6f1c021a`, ~A.37 (1191517)

The flashed header (`69d739d6`, A.40 1191601) matches none of them — it was generated
in the scratchpad build and never committed. **This dir is the only match.**

The flashed **daemon** `ccbb48dc` is the arm64 release built from `/mnt/projects/Sovereign/daemon`
(claude-root-overnight) at 14:27 — i.e. BEFORE the beta-trust patch was applied to that
source. So the flashed daemon does **not** trust `com.sovereign.app.beta`.

## Rebuild recipe (to change ONLY the daemon, e.g. beta-trust)
1. Rebuild daemon arm64 from `/mnt/projects/Sovereign/daemon` (now carries the beta-trust
   patch: SOVEREIGN_BETA_APP_PACKAGE, classify_peer branch; 133 tests pass). Produces a new
   `sovereignd` to replace `ccbb48dc`.
2. Regenerate `sovereignd_data.h` from the new daemon; KEEP this dir's `sepolicy_data.h`
   (A.40) and `su_data.h` byte-identical.
3. Recompile `sovereign_init.c` (clang NDK aarch64) → new `sovereign_init.arm64`.
4. `sovereign-init/build_init_boot.py --stock <stock init_boot 21270d10...>
   --init sovereign_init.arm64 --out init_boot_new.img` (header v4, lz4 -9, AVB per PIN).
5. Diff against the flashed image: ONLY the daemon bytes should differ.
6. CF-prove: regression smoketest 7/7 + beta-uid→App admitted.
7. Record `ro.boot.veritymode` + `ro.boot.verifiedbootstate` on the phone first.
8. Flash **init_boot_b ONLY**, user HOME, stock init_boot `21270d10` ready to revert.
   NEVER vbmeta --disable-verification while enforcing.

## Note for the on-phone patcher (task #2)
The correct `sovereign_init` to bundle as the app asset is **`1745647a` (this dir)** —
the flashed A.40 init. (The earlier CF payload proof used an older Dec-9 init `d3a9c8a2`
from `/mnt/projects/.../sovereign-init/`; that proved the patcher mechanism, not the asset.)
