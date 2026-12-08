# arm64 daemon-launch init_boot — build record (2026-12-08)

The daemon-launch increment, cross-built for the Pixel 7 (panther). This is
the attempt-60 `init_boot` interception **plus** an injected
`service sovereignd` that execs the embedded daemon inside its SELinux
domain. The x86_64 twin of this exact init source is PROVEN in Cuttlefish
(Enforcing: exec + domain transition + token delivery). The arm64 image
below is its faithful cross-build.

## STATUS — DO NOT FLASH YET

- **On-device UNPROVEN.** Only the x86_64 twin ran (in Cuttlefish). panther's
  own kernel loading the policy and the arm64 daemon launching are unverified.
- **Known open rung:** the launched daemon `exit(1)`s before serving — A.37
  does not grant `sovereignd adb_data_file:dir search`, so it cannot reach
  `/data/adb/sovereign`. That grant is deliberately un-laddered (see
  `policypatch/src/patch.rs`) and must be named by a real phone bugreport
  before it is added. Until then this image boots the phone fine (fail-safe
  handoff to the real init) but the daemon does not come up.
- Flash only after the preflight in `attempt60-ondevice-preflight-*.md`
  (Gate 0 build match, unlocked bootloader, rescue ready,
  `--disable-verification` vbmeta).

## Inputs (all hash-verified by the patcher)

| Input | Size | sha256 |
|---|---|---|
| Stock panther `init_boot.img` | 8388608 | `21270d1062f5b94b3bbe4beb5b38c5649123839eedf85df3b1efcc79d1a7c74b` |
| Embedded policy (panther A.37, `sepolicy_data.h`) | 1191517 | `6bbd3279280afff3826ab006263da2aa1722a52a7c68953a7ac7bd0a1db6847f` |
| Embedded daemon (arm64 v0.9.0, `sovereignd_data.h`) | 988696 | `f11f4dd1b56be75a7a5213396243d9d6a18e8222333cb680a6bc1c58d0f29d4e` |
| Compiled init (static aarch64, stripped) | 2621272 | `2149d2e1721495731886f11ef51eb6eae11396bf6b2a4692ff38dbef2f6f887a` |

## Output

| Artifact | Size | sha256 |
|---|---|---|
| `init_boot_panther.sovdaemon.img` | 8388608 | `d7c7712adc86415d8c697ef203054cc645011b56029cfac09141c33c806358f2` |

Durable copies (not git-tracked, like the attempt-60 baseline):
`~/cuttlefish-test/init_boot_panther.sovdaemon.img` and the stripped init
`~/cuttlefish-test/sovereign_init.daemon.arm64`.

## Reproduce

```sh
NDK=$HOME/android-ndk-dl/android-ndk-r27c
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
cd sovereign-init

# 1. embed the arm64 daemon as a C header (policy header already present)
python3 -I tools/gen_cheader.py ../attempt60-arm64/sovereignd.arm64 \
        sov_daemon sovereignd_data.h

# 2. compile the PID-1 init for arm64 (default POLICY_TGT = /vendor, panther)
$BIN/aarch64-linux-android34-clang -static -O2 -Wall \
        -o sovereign_init.daemon.arm64 sovereign_init.c
$BIN/llvm-strip sovereign_init.daemon.arm64

# 3. patch stock init_boot (hash-checked) -> flashable image
python3 -I build_init_boot.py \
        --stock "$HOME/Desktop/Pixel 7 Stock Rom/images/init_boot.img" \
        --init  sovereign_init.daemon.arm64 \
        --out   init_boot_panther.sovdaemon.img
```

The patcher aborts unless: the stock image matches the pinned sha256, the
injected `/init` round-trips bit-exact, and `/init.real` is bit-identical to
the stock init. The AVB footer is an **unsigned** `add_hash_footer`
(partition_size 8388608) — the documented flash disables verification, so the
footer is not consulted; pass `--avb-key KEY.pem` to sign it SHA256_RSA4096
if a signed footer is ever wanted.

## Pipeline fidelity

The pre-AVB pipeline (cpio surgery + `lz4 -l -9` + `mkbootimg` header v4,
os 17.0.0, patch 2026-12) reproduces the on-device-proven attempt-60 baseline
(`68b8b40e…`) **byte-for-byte** when fed the baseline's policy-only init —
confirmed this session. This image differs from that proven baseline in
exactly one input: the init binary (policy-only → daemon-launch, same source
proven in CF), plus an unsigned vs signed AVB footer (not verified at flash).
