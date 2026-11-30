# sovereignd — Sovereign Alpha Core daemon

Original code, written from the specification in
`~/workspace/sovereign/alpha-core-daemon-design.md` (researched 2026-10-20).
No reference daemon code (Magisk/KernelSU/APatch) was copied or adapted;
the design doc's clean-room rules apply to every future change here too.

## Stage 1 scope (what this build does)

- Long-running root daemon launched by the Sovereign Core module:
  `sovereignd --socket sovereignd --token-file /data/adb/sovereign/token`
  (binary lives at `/data/adb/modules/sovereign-core/sovereignd`).
- Filesystem Unix socket at `<state-dir>/<socket-name>.sock`
  (default state dir `/data/adb/sovereign`, mode 0700 dir / 0660 socket) —
  per design §3: never `/dev/socket`, never abstract.
- Every connection: SO_PEERCRED check (uid must be 0), then challenge–
  response — daemon sends a fresh 128-bit nonce, client answers
  `HMAC-SHA256(token, nonce)`; the token itself never crosses the socket.
- Allow-list protocol v1, length-framed (4-byte BE length + payload),
  size-capped, 5s I/O timeouts, fully audit-logged to `daemon.log` (UTC):
  - `ping` → `ok pong`
  - `status` → version / protocol / mode / pid / uptime / boot attempts
  - `boot-state` → Rescue Guard attempt counter + degraded flag
  - `get-log-tail [n]` → last n lines of daemon.log (full mode only)
  - `shutdown` → graceful stop (socket + pidfile cleanup)
  There is intentionally **no** verb that executes a command or a shell.
- Rescue Guard contract: if `/data/adb/sovereign/degraded` exists at
  start, the daemon runs in reduced mode (ping/status/boot-state/
  shutdown only).
- Single instance: O_EXCL pidfile; a stale pidfile is only trusted after
  `/proc/<pid>/comm` proves the owner is not a live sovereignd.

## Layout

- `src/main.rs` — daemon (args, socket server, auth, dispatch, logging)
- `src/sha256.rs` — SHA-256 + HMAC implemented from FIPS 180-4 / RFC 2104,
  verified against the published test vectors (keeps dependencies at
  exactly one crate: `libc`)
- `tests/smoke_test.py` — live end-to-end test vs a host build (auth ok,
  wrong-token rejection, shell-attempt refusal, log tail, shutdown,
  socket cleanup, 0660 mode check)
- `sovereignd-aarch64-musl` — prebuilt static ARM64 binary (see below)

## Verification (2026-11-30, v0.8.4 maintenance pass, host build)

- `cargo test --release`: 101/101 pass (SHA-256 FIPS vectors, HMAC
  RFC 4231 cases, zip reader round-trips and slip rejection, the
  watched-wait grant tests, and the rest of the suite).
- `tests/smoke_test.py`: ALL PASS against the release binary. The
  smoke test reads its expected version from Cargo.toml (it had
  been frozen at the rehearsal-era 0.1.0).

## Builds

Rehearsal/static (what ships for the first on-device test):

```sh
export RUSTUP_HOME=~/workspace/rust/rustup CARGO_HOME=~/workspace/rust/cargo
export PATH=$CARGO_HOME/bin:$PATH
cargo build --release --target aarch64-unknown-linux-musl
# -> target/aarch64-unknown-linux-musl/release/sovereignd (static, ~410 KB)
```

Production (design §4: bionic target, pinned NDK): install the NDK
(`ndk;27.2.12479018` — the 2026-10-21 sdkmanager attempt failed on a Java
error and is still outstanding), point the `aarch64-linux-android`
linker at the NDK clang in `.cargo/config.toml`, then:

```sh
cargo build --release --target aarch64-linux-android
```

## Deploy (first on-device test — do LAST, after other device work)

1. Push `sovereignd-aarch64-musl` to the phone, install as
   `/data/adb/modules/sovereign-core/sovereignd`, `chmod 755`.
2. Reboot. The Core module's service.sh launches it automatically.
3. Check `/data/adb/sovereign/daemon.log` for the starting line.
4. From a root shell, run the smoke-test flow against
   `/data/adb/sovereign/sovereignd.sock` (a Kotlin client in the app is
   the follow-up; Stage 1 ships the server side only).

## Not in Stage 1 (later stages, per the design doc)

- App-side client + Spirit Link verbs (the daemon grows verbs only when
  a real feature needs them, each with its own authorisation rule)
- Capability dropping (needs the bionic build's capset work + on-device
  validation), token rotation, hot update hand-over, standalone (.rc)
  mode — all specified in the design doc, none faked here.
