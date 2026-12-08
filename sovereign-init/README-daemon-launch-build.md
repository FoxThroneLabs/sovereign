# arm64 daemon-launch init_boot — build record (2026-12-08)

The daemon-launch increment, cross-built for the Pixel 7 (panther): attempt-60
`init_boot` policy interception **plus** an injected `service sovereignd` that
execs the embedded daemon in its SELinux domain, which then **serves** on an
abstract socket.

## STATUS — PROVEN serving in Cuttlefish (Enforcing)

Proven in CF (x86_64 twin of this exact source), under Enforcing:
- init runs as PID 1, binds the A.38 policy over `precompiled_sepolicy`, hands
  off to real init; boots clean (no bootloop).
- the injected `service sovereignd` execs the daemon **in `u:r:sovereignd:s0`**,
  it reaches **full mode** and **listens on the abstract socket `@sovereignd`**:
  `sovereignd 0.9.0 starting (protocol 1, mode=full)` / `listening on abstract
  socket @sovereignd`. `init.svc.sovereignd = running`, stable.
- the socket **serves**: a client connect returns a fresh per-connection nonce
  (`00000026 "nonce " <32 hex>`) — the daemon's HMAC-token handshake.
- `untrusted_app` holds `connectto` on `sovereignd:unix_stream_socket` — the
  app→daemon path is granted in policy.

### What made it work (all logs-first, each denial named by CF under Enforcing)
1. **Abstract socket.** A daemon domain may not create a `sock_file`
   (`sovereignd -> vold_data_file : sock_file` = NO ALLOW), so a filesystem
   socket bind failed → exit(1). Fixed by `--socket @sovereignd` (needs only
   `sovereignd self:unix_stream_socket`, already granted). No policy change.
2. **Token in the state dir.** The running daemon has no `search` on
   `sovereignd_exec:dir`, so it could not traverse `/dev/sov` to read a token
   there. Moved the token to `/dev/sovstate` (`vold_data_file`, fully owned). No
   policy change.
3. **One policy rung (A.38).** The state tmpfs is a `context=vold_data_file`
   mount, so creating any inode needs `allow vold_data_file self:filesystem
   associate` — which no sovereignd-writable type had. CF named this under
   Enforcing (`permissive=0`). A.38 adds exactly this one benign rule
   (filesystem labeling; grants nothing over real data).

### External `su` — PROVEN serving root in CF (Enforcing), 2026-12-08
Shell (uid 2000) runs the staged shim and gets **real root**, with nothing
manual (no `adb root`, no push, no env):
```
monitor auto-stages  /dev/sovereign/su     (system_file, 0755)
                     /dev/sovereign/token  (system_file, 0444)
shell(2000) → /dev/sovereign/su -c id → uid=0(root) ... context=u:r:sovereignd:s0
root write  → /data/local/tmp/rootwrote owned root:root
```
Design: the monitor mounts a **public share tmpfs at `/dev/sovereign`
(`context=system_file`)** in its permissive early window and drops both the
0444 token and the su shim there. `system_file` is read+open by `sovereignd`,
`shell` and `untrusted_app`, and `shell` execs it (`execute_no_trans`) — all
verified via `policypatch query` on A.38; the monitor's early writes mean no
`associate` rule is needed for `system_file`. The token is world-readable **by
design**: the daemon's real gate is `SO_PEERCRED` (peer uid must be 0 or 2000),
so an ordinary app that can read the token still cannot pass the uid check.
**Zero new policy beyond A.38.** The shim is invoked by full path (systemless;
no `/system/bin/su` overlay). All three — daemon `--token-file`, shim
`DEFAULT_TOKEN_FILE`, and the app's `TOKEN_PATH` (app change still pending) —
point at `/dev/sovereign/token`.

### Not yet done (honest residual)
- **panther's own kernel loading A.38** — unproven (same residual as attempt 60;
  A.38 is A.37 + one trivial avtab entry). Bind-race timing on panther unverified.
- **App token path** — `SovereignSu.kt` `TOKEN_PATH` still reads
  `/vendor/etc/sovereign/token`; it must move to `/dev/sovereign/token`. That is
  the ONLY blocker for in-app root — **proven in CF (Enforcing) 2026-12-08** with
  a stand-in APK (`tools/cf-app-door-test/`: package `com.sovereign.app`,
  targetSdk 37 → `untrusted_app`, mirrors SovereignSu.kt's handshake+exec
  byte-for-byte, token from `/dev/sovereign/token`):
  `peer uid=10124 ctx=untrusted_app → nonce → token read OK → exec id →
  uid=0(root)`; daemon log `app-uid resolved=10124` (it parses the ABX
  packages.xml itself — A.10's `system_data_file` read is in A.38) →
  `auth ok uid=10124` → `exec ... result=exit 0`. Zero new policy. The daemon's
  peer gate is three-way: root/shell by uid; the Sovereign app by uid resolved
  fresh from packages.xml (pkg `com.sovereign.app` — matches the app, no beta
  suffix); any other app via the grants door (owner approves in-app).
- **Rescue guard is inert (harmless to root).** sovereignd can't write
  `/metadata` (only dir `search`), so rescue state falls back to ephemeral
  `/dev/sovstate/rescue` — "boot attempt 1" every boot, never trips. It also
  can't read `boot_status_prop` (avc every 2 s; "boot never confirmed completed;
  counter NOT reset"). The init's gate reads `/metadata/sovereign/{degraded,
  boot_count}`, which nothing writes, so it always arms root. Net: root does not
  self-disarm; automatic bootloop detection is not functional (the init.real
  fail-safe + manual stock-init_boot rescue remain the safety nets). Residual:
  a STALE `/metadata/sovereign` from some earlier on-device run would make the
  init skip root (no evidence one exists).
- **Grants persistence** — `grants.json` lives in the ephemeral state dir, so
  "Always" grants for OTHER apps are lost on reboot (the Sovereign app itself
  needs no grant).
- **State is ephemeral** (`/dev/sovstate` tmpfs, per-boot). Persistent state
  (`/data/misc/vold/sovereign`) is a later rung (needs `/data` traversal).
- **Phone shim linkage**: the CF proof used an x86_64 musl-static shim; the arm64
  phone shim is bionic-dynamic (`/system/bin/linker64`). Same SELinux chain (the
  allow rules are linkage-independent; shell loads dynamic system_file binaries
  routinely), but not yet exercised on panther.

## Inputs (hash-verified by the patcher)

| Input | Size | sha256 |
|---|---|---|
| Stock panther `init_boot.img` | 8388608 | `21270d10…d1a7c74b` |
| panther A.38 policy (`sepolicy_data.h`) | 1191529 | `990f076d92c32bc5f975b0142b66e41e49b2bbd60fbf0b5d3cebe683f6b26232` |
| — = patch-a37(stock panther) `6bbd3279…` + add-allow associate | | |
| arm64 daemon v0.9.0 (`sovereignd_data.h`) | 988696 | `f11f4dd1…d0f29d4e` |
| Compiled init (static aarch64, stripped) | — | `02593c5ca5d9d2f1b1565ba3e2740df0f56f1407c22456dfd27b2c70b099ecd1` |

## Output

| Artifact | Size | sha256 |
|---|---|---|
| `init_boot_panther.sovdaemon-a38.img` (daemon-serving; **tonight's flash**) | 8388608 | `333cb6fd5cf2b0a2622f47305d54063e87b91461611cf251ca2510ca67cdcf77` |
| `init_boot_panther.sovsu-a38.img` (+ su shim; follow-up, CF-proven) | 8388608 | `02d3dd40cce5ea729a50165a5342f39ed07dcd59eb67cfdf12a06522d93a2c06` |

Durable (not git-tracked), in `~/cuttlefish-test/`: `init_boot_panther.sovdaemon-a38.img`,
`init_boot_panther.sovsu-a38.img`, `sovereign_init.a38.arm64`, `sovereign_init.su-a38.arm64`,
`su.arm64` (arm64 shim), `panther_a38.sepolicy`, `panther_stock.sepolicy`.

The su image embeds, additionally, the su shim (`su_data.h`): arm64 bionic
`331392 B`. Its init round-trips bit-exact and `init.real` == genuine stock.

## Reproduce

```sh
NDK=$HOME/android-ndk-dl/android-ndk-r27c
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
cd policypatch && cargo build --release && cd ..

# stock panther precompiled_sepolicy (sha 6ea6cbe4…, 1190632 B) from the rom:
debugfs -R "dump /etc/selinux/precompiled_sepolicy panther_stock.sepolicy" \
        "$HOME/Desktop/Pixel 7 Stock Rom/images/vendor.img"

# panther A.38 = patch-a37(stock panther) + the one associate rung
#   verified 2026-12-08: patch-a37(genuine stock) == 6bbd3279… (all gates pass),
#   + add-allow == 990f076d… (byte-identical to the policy in 333cb6fd)
policypatch/target/release/policypatch patch-a37 panther_stock.sepolicy panther_a37.sepolicy
policypatch/target/release/policypatch add-allow panther_a37.sepolicy panther_a38.sepolicy \
        vold_data_file vold_data_file filesystem associate

cd sovereign-init
python3 -I tools/gen_cheader.py ../panther_a38.sepolicy sov_sepolicy sepolicy_data.h
python3 -I tools/gen_cheader.py ../attempt60-arm64/sovereignd.arm64 sov_daemon sovereignd_data.h
$BIN/aarch64-linux-android34-clang -static -O2 -Wall -o sovereign_init.arm64 sovereign_init.c
$BIN/llvm-strip sovereign_init.arm64
python3 -I build_init_boot.py \
        --stock "$HOME/Desktop/Pixel 7 Stock Rom/images/init_boot.img" \
        --init sovereign_init.arm64 --out init_boot_panther.sovdaemon-a38.img
```

Panther build uses the source defaults (`POLICY_TGT=/vendor…`, `RC_TGT=…/init.panther.rc`).
The CF x86_64 build overrides both (`-DPOLICY_TGT=…/odm…`, `-DRC_TGT=…/init.cutf_cvm.rc`)
and embeds the CF A.38 policy + x86_64 daemon.

## Flash (unchanged from attempt-60 preflight)

Gate 0 build-match, unlocked bootloader, rescue ready, then:
`fastboot --disable-verity --disable-verification flash vbmeta vbmeta.img` then
`fastboot flash init_boot init_boot_panther.sovdaemon-a38.img`. Rescue =
`Pixel 7 Stock Rom/images/init_boot.img` (`21270d10…`). Fail-safe: worst case
boots as stock (init.real = genuine stock init).
