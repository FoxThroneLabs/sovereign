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

### Not yet done (honest residual)
- **panther's own kernel loading A.38** — unproven (same residual as attempt 60;
  A.38 is A.37 + one trivial avtab entry). Bind-race timing on panther unverified.
- **External `su` shim plant** — the daemon copies `su` from `/vendor/bin/su`
  (`SHIM_SRC`), which exists on neither CF nor stock panther, so the plant at
  `/data/local/{tmp/su,su}` fails (non-fatal; logged). Staging `su` is a
  separate next increment. In-app root (the app talks to `@sovereignd` directly)
  does not depend on it.
- **State is ephemeral** (`/dev/sovstate` tmpfs, per-boot). Persistent state
  (`/data/misc/vold/sovereign`) is a later rung (needs `/data` traversal).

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
| `init_boot_panther.sovdaemon-a38.img` | 8388608 | `333cb6fd5cf2b0a2622f47305d54063e87b91461611cf251ca2510ca67cdcf77` |

Durable (not git-tracked): `~/cuttlefish-test/init_boot_panther.sovdaemon-a38.img`,
`~/cuttlefish-test/sovereign_init.a38.arm64`, `~/cuttlefish-test/panther_a38.sepolicy`.

## Reproduce

```sh
NDK=$HOME/android-ndk-dl/android-ndk-r27c
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
cd policypatch && cargo build --release && cd ..

# panther A.38 = patch-a37(stock panther) + the one associate rung
policypatch/target/release/policypatch patch-a37 <stock-panther-precompiled> panther_a37.sepolicy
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
