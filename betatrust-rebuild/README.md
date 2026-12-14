# Beta-trust daemon rebuild — candidate (built 2026-12-13)

Fixes the beta app's module-install "Error: forbidden": the flashed daemon
`ccbb48dc` predates the beta-trust patch, so it never classed
`com.sovereign.app.beta` (uid 10460) as an App. This rebuild does.

## What changed vs the live flashed A.40 image
ONLY the daemon. Init source (commit 8fc4c0d, the one the flashed A.40 image
was built from), A.40 sepolicy (`flashed-a40/sepolicy_data.h`) and the su
shim (`flashed-a40/su_data.h`) are kept byte-identical. Proven by A/B diff:
two inits built from identical source/policy/su/toolchain differing only in the
daemon embed differ in exactly 669355 bytes, all within the 767824-byte daemon
region (offsets 1629713..2397481).

## Artifacts
| file | sha256(16) | note |
|---|---|---|
| sovereignd.arm64.38506caf | 38506caf1305a96f | NEW daemon, beta-trust (HEAD: 8fc4c0d + 4bc7f63 PATH-su). strings has com.sovereign.app.beta |
| sovereign_init.arm64 | 9588e588bbeb1f96 | init @8fc4c0d + new daemon embed, android34-clang -static -O2 |
| init_boot_betatrust.img | 135bbf93c498d7a4 | 8388608 B, unsigned AVB, init.real==stock (fail-safe intact) |

Old flashed daemon ccbb48dc: 0 occurrences of com.sovereign.app.beta (the bug).
New daemon 38506caf: 1 occurrence (the fix).

## NOT yet done (gates before flash)
1. CF-prove: regression smoketest 7/7 + beta-uid -> App admitted (recipe step 6).
2. Flash init_boot ONLY, user HOME, go-ahead given, record veritymode/
   verifiedbootstate first; stock revert ~/Desktop/init_boot.img (21270d10).
   NEVER vbmeta --disable-verification while enforcing.

## Note: flashed init is NOT byte-reproducible from git
The live init (1745647a, 2732664 B) came from ephemeral scratchpad state; the
closest git rebuild (8fc4c0d, every API level) is 2732920 B — a 256-byte
compile-environment delta, behaviorally identical (same source commit + A.40
policy). This candidate is built from that same 8fc4c0d source.

## CF-PROVEN 2026-12-14 (Cuttlefish, Android 17, Enforcing)
Built the x86_64 twin (musl-static daemon + aligned su shim + CF A.38 policy,
init -DPOLICY_TGT=/odm), packaged a CF init_boot, booted a throwaway CF VM.
- Smoketest 7/7: boot_completed, init.svc.sovereignd=running, shell uid 2000,
  /dev/sovereign/{su,token} staged, @sovereignd bound, su -c id -> uid=0(root)
  ctx=u:r:sovereignd:s0, root write round-trip.
- Beta admission (THE fix): installed a com.sovereign.app.beta stand-in (uid
  10124, untrusted_app), token handshake, sent module-list ->
  "ok {"version":1,"modules":[]}" (NOT forbidden). Daemon log:
  "app-uid (beta) matched uid=10124 / auth ok uid=10124 / cmd verb=module-list".
Gate step 6 (CF-prove) PASSED. Remaining: flash init_boot ONLY, device + go-ahead.
