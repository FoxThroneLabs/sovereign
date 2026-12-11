//! sovereignd — Sovereign Alpha Core daemon, Stage 1 + Spirit Link Stage 2.
//!
//! Original code, written from the Alpha Core daemon design doc
//! (`alpha-core-daemon-design.md`), which is the specification for this
//! program. Design rules implemented here, by section:
//!
//! - §2: single instance (O_EXCL pidfile + "is that PID really sovereignd"
//!   check before trusting it), stale-socket discipline, own log file.
//! - §3: filesystem Unix socket in a 0700 root-owned directory (never
//!   /dev/socket, never abstract), socket file 0660, SO_PEERCRED on every
//!   connection (peer uid must be 0 or 2000 — root, or the adb shell —
//!   or, since Stage 3.3, the Sovereign app's own uid), then a
//!   per-install token handshake: daemon sends a fresh nonce,
//!   client answers HMAC-SHA256(token, nonce) so the token itself never
//!   crosses the socket in reusable form.
//! - §5: allow-list protocol only — a fixed set of versioned verbs, length-
//!   framed, size-capped, read-timeouts, every request audit-logged. The
//!   single verb that runs anything is `exec` (Stage 3, below); it is not
//!   a shell escape hatch — argv comes in as data, never as a string the
//!   daemon interprets.
//! - Rescue contract (v0.9.0, see rescue.rs): if a `degraded` flag is
//!   present at start (rescue's, in /metadata/sovereign or
//!   <state-dir>/rescue, or the legacy Core-module flag in
//!   <state-dir>), the daemon runs in reduced mode until the owner
//!   clears it with `rescue-clear`. Reduced mode still allows the
//!   repair verbs (module-set-enabled/remove/unremove, rescue-*) and
//!   exec for root and adb-shell peers.
//! - Stage 2 (v0.2.0): Spirit Link policy verbs over the same
//!   authenticated channel — `spirit-policy-read`, `spirit-policy-write`,
//!   `spirit-authorize`, `spirit-set-enabled` — backed by the policy store
//!   at `<state-dir>/spirit-link-policy.json` (see `policy.rs`). The store
//!   is schema-validated as a whole on every write and swapped in
//!   atomically; authorization fails closed and every decision is
//!   audit-logged. In degraded mode the three mutating/deciding verbs
//!   refuse with `err degraded-mode`; reads still work.
//! - Stage 3 (v0.5.0): the `exec` verb — the su server. Behind the same
//!   SO_PEERCRED + HMAC gates, a peer asks the daemon to run ONE command
//!   as root: the request is `exec <json>` (argv/cwd/env as data),
//!   followed by one raw stdin frame; the daemon streams the child's
//!   stdout/stderr back as base64 frames and ends with an `exit ...`
//!   frame. Non-root peers (uid 2000) may use only `ping` and `exec`;
//!   every exec is audit-logged with its exit outcome, and degraded
//!   mode refuses exec outright. The su shim (crate `sovereign-su`) is
//!   the reference client. Stdin is a single pre-loaded payload, not an
//!   interactive stream — this protocol revision serves the
//!   command/response pattern every su caller actually uses.
//! - Stage 3.1 (v0.5.1): the daemon installs the su shim itself at
//!   startup. The adb shell domain cannot stat or execute anything
//!   under /vendor/bin on the stock build, but it can execute from
//!   /data/local/tmp — so once the socket is bound, a side thread
//!   copies /vendor/bin/su to /data/local/tmp/su atomically (temp
//!   file, chmod 0755, rename over the destination). The v0.5.0-era
//!   plan — an init rc `on post-fs-data` copy stanza — shipped in
//!   attempt 13 and produced no file on-device; the daemon doing
//!   its own install is the replacement. Install failures are
//!   logged per attempt and are never fatal to serving.
//! - Stage 3.2 (v0.5.2): the startup shim install records its final
//!   outcome (installed byte count, or the OS error that ended the
//!   retry loop) in daemon state, and the `status` verb reports it
//!   as a trailing `shim_install=` field. In v0.5.1 the outcome
//!   existed only in the daemon's log file — on attempt 14 the
//!   install was refused by policy and the refusal was invisible
//!   to anything that can be queried on-device.
//! - Stage 3.3 (v0.5.3): the app door (ladder step 4). The peer gate
//!   additionally admits the Sovereign app's own uid — resolved
//!   FRESH from /data/system/packages.xml on every non-root,
//!   non-shell connection (never cached: an app reinstall changes
//!   the uid, and a stale cached value would lock the legitimate
//!   app out or, worse, admit a different app that inherited the
//!   number). The app peer lands in the same non-root two-verb
//!   world as the shell (ping + exec only); root and shell
//!   handling is unchanged. This is what lets the Sovereign app
//!   itself drive su through the daemon. Policy side: Stage A.10
//!   grants the daemon's read of packages.xml.
//! - Stage 3.4 (v0.5.4): the resolver learns to read the registry
//!   as it actually exists on current Android. Since Android 12,
//!   packages.xml is ABX — Android Binary XML, a typed binary
//!   event stream (magic "ABX\0") — not text; v0.5.3's text read
//!   of it could never succeed, so on-device every app connection
//!   logged "app-uid unresolved" and was refused at the gate
//!   (attempt 28: the app knocked, SOVEREINED lit on the strength
//!   of the knock, but no session was admitted). The resolver now
//!   parses the ABX stream (interned strings, typed attribute
//!   values — userId arrives as an integer, not text) and keeps
//!   the original text parser as a fallback for pre-ABX files.
//! - Stage 3.5 (v0.6.0): the Grants door (daemon half; see
//!   design/grants-door-design.md). The flat refusal for stranger
//!   uids becomes a three-way branch: the Sovereign app
//!   (unchanged), a uid holding a persisted grant in
//!   `<state-dir>/grants.json` (admitted; its use counters are
//!   stamped and persisted on admission), or a stranger — whose
//!   exec, behind the usual auth and stdin intake, PARKS for up
//!   to 60 s while the daemon wakes the Sovereign app (best
//!   effort; the app's poll is the fallback) and waits for the
//!   owner's verdict, delivered over five new verbs restricted
//!   to root and the app peer (`grant-pending`, `grant-verdict`,
//!   `grants-list`, `grants-revoke`, `grants-history`). "Once"
//!   runs the parked exec; "Always" persists the grant first;
//!   "Deny" — and silence, at the timeout — end in the same
//!   byte-identical `err root-or-shell-only` a stranger saw in
//!   v0.5.4. Every outcome is recorded in the store's capped
//!   decision history. The membership proof is the
//!   kernel-reported peer uid — never the token, which any local
//!   app can read (0444 by design).
//! - v0.8.0 (groundwork): OTA survival verbs (see ota.rs) —
//!   `stage-file-begin` / `stage-file-chunk` / `stage-file-finish`
//!   / `stage-file-abort` / `stage-file-status` stream a vendor
//!   image into <state-dir>/ota-stage/ in 1 MiB frames and verify
//!   its size and SHA-256 before it earns its final name, and
//!   `write-vendor-image` writes a staged, hash-verified image to
//!   the NON-running slot's vendor partition behind the spec's
//!   gates (running slot refused, exact size, staged hash on
//!   file, fsync + full readback hash; a readback mismatch
//!   reports the slot UNPATCHED). Code only: no policy stage
//!   ships with it, so on-device the partition open still fails
//!   closed until the block_device grant lands as its own rung.
//! - v0.8.1: a second startup shim copy, planted at
//!   /data/local/su alongside the shell's /data/local/tmp copy.
//!   Named by three support bundles (2026-11-05, -06, -07): the
//!   probe app reaches sovereignd and earns uid=0, while AFWall+
//!   produces ZERO daemon arrivals and declares the device
//!   unrooted - it never execs a su at all. Its root check is a
//!   RootTools-style existence test over a fixed path list from
//!   before the vendor partition era: /vendor/bin is not on it,
//!   /data/local/tmp is not on it, but /data/local itself is.
//!   The planted copy is the same inert shim - every privilege
//!   decision stays in the daemon's peer gate - so the checker's
//!   existence test passes and its real su calls still resolve
//!   through PATH to /vendor/bin/su and the grants door. The
//!   outcome is recorded as shim_install_local= in `status`,
//!   beside the original shim_install=; a failed plant (a policy
//!   refusal on the /data/local write, say) is logged, reported,
//!   and never fatal, and names its own policy rung if the
//!   device demands one.
//! - v0.8.2: the parked-grant wait watches the client. A
//!   stranger's exec parks for up to 60 s awaiting the owner's
//!   verdict, and the wait used to be deaf to the connection:
//!   an app that gave up (the probe kills its su at 4 s) left a
//!   dead request squatting in the per-uid slot for the full
//!   timeout, and its own retries bounced with
//!   err prompt-pending. The handler now peeks the socket
//!   between verdict slices; a gone client reaps the request
//!   at once and the decision history records it as
//!   client-gone - not a timeout, because it wasn't one.
//! - v0.8.3 (Module v2, Attempt 57): a new module verb,
//!   `module-install-zip <path>`, installs a module straight
//!   from a zip in shared storage. The daemon reads and
//!   unpacks the archive root-side with its own zip reader
//!   (src/zip.rs: stored + deflate, CRC-verified, name- and
//!   size-capped), stages it under modules-incoming, and
//!   hands off to the same install_from_incoming path as the
//!   staged-tree verb. This deletes the app-side unpack +
//!   staging-copy chain. The path is gated to shared-storage
//!   prefixes so the app peer cannot point the root daemon
//!   at arbitrary files.
//! - v0.8.4 (November 2026 maintenance pass): no new verbs.
//!   Source reviewed end to end; the full test suite (101
//!   tests) and the live smoke test pass. The smoke test's
//!   status assertion had been frozen at the rehearsal-era
//!   version (0.1.0); it now reads the expected version from
//!   Cargo.toml, so it stays true across bumps. The app
//!   bundle is brought back in step: the app had been
//!   carrying a v0.6.0 daemon asset and now ships this
//!   build.
//! - v0.9.0 (systemless track, bootloop rescue): `--post-fs-data`
//!   one-shot mode for init's post-fs-data hook (rescue check, then
//!   module phase 1 under time limits, breadcrumbed); the daemon
//!   itself starts service.sh (phase 2) and watches for a stable
//!   boot to reset the boot counter. When no post-fs-data hook ran
//!   this boot (vendor-seat hosting), the daemon runs the rescue
//!   check and phase 1 itself at start. New verbs: rescue-status,
//!   rescue-clear <none|all|except-suspect>, rescue-arm. The
//!   module repair verbs and root/shell exec now work in degraded
//!   mode.
//!
//! The launcher is the Sovereign Core module's service.sh:
//!   sovereignd --socket sovereignd --token-file /data/adb/sovereign/token
//! `--socket` is a NAME: the socket file is <state-dir>/<name>.sock.

mod b64;
mod grants;
mod json;
mod modules;
mod ota;
mod policy;
mod rescue;
mod sha256;
mod zip;

use sha256::{ct_eq, hex_decode, hex_encode, hmac_sha256};
use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Write};
use std::os::unix::fs::PermissionsExt;
use std::os::unix::io::{AsRawFd, FromRawFd};
use std::os::unix::net::{UnixListener, UnixStream};
#[cfg(target_os = "linux")]
use std::os::linux::net::SocketAddrExt as _;
#[cfg(target_os = "android")]
use std::os::android::net::SocketAddrExt as _;
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::mpsc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

const PROTOCOL_VERSION: u32 = 1;
const DEFAULT_STATE_DIR: &str = "/data/adb/sovereign";
const MAX_AUTH_FRAME: usize = 4096;
const MAX_CMD_FRAME: usize = 65536;
const MAX_STDIN_FRAME: usize = 1024 * 1024;
const EXEC_TIMEOUT: Duration = Duration::from_secs(120);
const IO_TIMEOUT: Duration = Duration::from_secs(5);
/// DEBUG/TEST ONLY — never set in a shipping build. When compiled with the
/// env var SOV_DEBUG_FORCE_FAIL set, the boot-OK watcher suppresses the
/// counter reset, so EVERY boot counts as a failed boot. This drives the real
/// bootloop counter up through the real init gate (3 strikes -> daemon not
/// armed), to prove the rescue trip end to end without any real instability.
/// A production build (no such env at compile time) leaves this `false` and
/// the watcher behaves normally.
const DEBUG_FORCE_FAIL_BOOT: bool = option_env!("SOV_DEBUG_FORCE_FAIL").is_some();
/// How long a stranger's exec parks awaiting the owner's grant
/// verdict (Stage 3.5). At the deadline the request denies,
/// byte-identical to a refusal: silence = deny is the timeout
/// branch, not a slogan. A monotonic clock drives the wait, so
/// wall-clock jumps can neither extend nor shorten a hold.
const PROMPT_TIMEOUT: Duration = Duration::from_secs(60);
/// The adb shell's uid — the first non-root peer allowed through the
/// door (Stage 3). It holds the token and speaks for the device's
/// owner at a physical/debug console; other app uids stay locked
/// out entirely — the single exception since Stage 3.3 is the
/// Sovereign app's own uid, resolved per connection (below).
const SHELL_UID: u32 = 2000;
/// The Sovereign app's package name (Stage 3.3): its uid — and only
/// its uid — is the third peer admitted through the door.
const SOVEREIGN_APP_PACKAGE: &str = "com.sovereign.app";
/// The side-by-side beta/debug build (Stage 3.6, 2026-12-10): a
/// DISTINCT package and uid from the public app. Trusted as an App
/// peer alongside the public app so the beta build can manage modules
/// (module-list/-install) during development — without it, the beta
/// app is admitted only as a granted-root stranger, which is forbidden
/// the module verbs. NOTE: this is a dev convenience; a hardened
/// production daemon may want to drop beta trust (see classify_peer).
const SOVEREIGN_BETA_APP_PACKAGE: &str = "com.sovereign.app.beta";
/// Android's package registry, the resolver's source (Stage 3.3).
/// Read fresh on every app-peer connection; never cached.
const PACKAGES_XML: &str = "/data/system/packages.xml";
/// Where the su shim binary ships: systemless share mount first, legacy vendor fallback.
const SHIM_SRCS: [&str; 2] = ["/dev/sovereign/su", "/vendor/bin/su"];
/// Where the adb shell can actually execute it (Stage 3.1): stock
/// SELinux policy gives the shell domain no stat/execute on anything
/// under /vendor/bin, but /data/local/tmp is executable for it.
const SHIM_DST: &str = "/data/local/tmp/su";
/// The second shim destination (v0.8.1): directly under
/// /data/local, where RootTools-style root checkers look for a
/// su file. Same shim bytes, same daemon-enforced grants; this
/// copy exists so an existence test can find it.
const SHIM_DST_LOCAL: &str = "/data/local/su";

static SHUTDOWN: AtomicBool = AtomicBool::new(false);

extern "C" fn on_signal(_sig: libc::c_int) {
    SHUTDOWN.store(true, Ordering::SeqCst);
}

// ---------------------------------------------------------------------------
// Small utilities
// ---------------------------------------------------------------------------

/// Format a Unix epoch second count as `YYYY-MM-DD HH:MM:SS` (UTC).
/// The daemon log is UTC by design; the Core module scripts log local time.
fn format_utc(epoch_secs: u64) -> String {
    let days = (epoch_secs / 86400) as i64;
    let secs = epoch_secs % 86400;
    let (hh, mm, ss) = (secs / 3600, (secs % 3600) / 60, secs % 60);
    // Civil-from-days (Howard Hinnant's algorithm).
    let z = days + 719468;
    let era = if z >= 0 { z } else { z - 146096 } / 146097;
    let doe = (z - era * 146097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if m <= 2 { y + 1 } else { y };
    format!("{:04}-{:02}-{:02} {:02}:{:02}:{:02}", y, m, d, hh, mm, ss)
}

fn now_stamp() -> String {
    let secs = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0);
    format_utc(secs)
}

/// Epoch seconds, for grant store timestamps (Stage 3.5).
fn now_secs() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

/// Epoch milliseconds, for Spirit Link policy timestamps.
fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

struct Logger {
    path: PathBuf,
}

impl Logger {
    fn log(&self, msg: &str) {
        let line = format!("{} daemon: {}\n", now_stamp(), msg);
        if let Ok(mut f) = OpenOptions::new().create(true).append(true).open(&self.path) {
            let _ = f.write_all(line.as_bytes());
        }
    }
}

fn read_file_trimmed(path: &Path) -> Option<String> {
    fs::read_to_string(path).ok().map(|s| s.trim().to_string())
}

fn random_bytes(n: usize) -> io::Result<Vec<u8>> {
    let mut buf = vec![0u8; n];
    let mut f = File::open("/dev/urandom")?;
    f.read_exact(&mut buf)?;
    Ok(buf)
}

// ---------------------------------------------------------------------------
// Framing: 4-byte big-endian length + payload, hard caps (§5 parser limits)
// ---------------------------------------------------------------------------

fn write_frame(stream: &mut UnixStream, payload: &[u8]) -> io::Result<()> {
    let len = payload.len() as u32;
    stream.write_all(&len.to_be_bytes())?;
    stream.write_all(payload)?;
    stream.flush()
}

fn read_frame(stream: &mut UnixStream, max: usize) -> io::Result<Vec<u8>> {
    let mut len_buf = [0u8; 4];
    stream.read_exact(&mut len_buf)?;
    let len = u32::from_be_bytes(len_buf) as usize;
    if len > max {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            format!("frame too large: {} > {}", len, max),
        ));
    }
    let mut buf = vec![0u8; len];
    stream.read_exact(&mut buf)?;
    Ok(buf)
}

// ---------------------------------------------------------------------------
// Peer credentials via SO_PEERCRED (§3 layer 2)
// ---------------------------------------------------------------------------

struct PeerCred {
    pid: i32,
    uid: u32,
}

fn peer_cred(stream: &UnixStream) -> io::Result<PeerCred> {
    let fd = stream.as_raw_fd();
    let mut cred: libc::ucred = unsafe { std::mem::zeroed() };
    let mut len = std::mem::size_of::<libc::ucred>() as libc::socklen_t;
    let rc = unsafe {
        libc::getsockopt(
            fd,
            libc::SOL_SOCKET,
            libc::SO_PEERCRED,
            &mut cred as *mut libc::ucred as *mut libc::c_void,
            &mut len,
        )
    };
    if rc != 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(PeerCred { pid: cred.pid, uid: cred.uid })
}

// ---------------------------------------------------------------------------
// The app door (Stage 3.3): resolve the Sovereign app's uid from
// /data/system/packages.xml
// ---------------------------------------------------------------------------

/// The value of attribute `attr` inside one XML tag's text, or None.
/// The attribute name must stand alone (preceded by whitespace or
/// the start of the tag), be followed by `=` (whitespace tolerated
/// on both sides), and carry a single- or double-quoted value.
fn xml_attr_value<'a>(tag: &'a str, attr: &str) -> Option<&'a str> {
    let mut search = tag;
    loop {
        let pos = search.find(attr)?;
        let before_ok =
            pos == 0 || search[..pos].chars().next_back().map_or(false, |c| c.is_whitespace());
        let after_eq = search[pos + attr.len()..].trim_start();
        if before_ok && after_eq.starts_with('=') {
            let v = after_eq[1..].trim_start();
            let q = v.chars().next()?;
            if q != '"' && q != '\'' {
                return None;
            }
            let inner = &v[1..];
            let end = inner.find(q)?;
            return Some(&inner[..end]);
        }
        search = &search[pos + attr.len()..];
    }
}

/// Extract the uid Android assigned to `package` from the text of
/// packages.xml: find the `<package` element whose `name` attribute
/// equals `package` exactly, then read that same element's `userId`
/// attribute (attribute order inside the tag does not matter).
/// Returns None when the package is absent, its element carries no
/// parseable userId, or the document is malformed. Pure function of
/// its inputs — the resolver below feeds it the live file; the
/// tests feed it snippets. A different package's uid is never
/// returned: the name match is exact and the userId is read from
/// the matched element only.
pub fn parse_package_uid(xml: &str, package: &str) -> Option<u32> {
    let mut rest = xml;
    loop {
        let tag_start = rest.find("<package")?;
        let after = &rest[tag_start + "<package".len()..];
        // "<packages>", "<package-restricted" and friends share the
        // "<package" prefix; the element itself has whitespace
        // right after its name, before its first attribute.
        match after.chars().next() {
            Some(c) if c.is_whitespace() => {}
            _ => {
                rest = after;
                continue;
            }
        }
        let tag_end = after.find('>')?;
        let tag = &after[..tag_end];
        if xml_attr_value(tag, "name") == Some(package) {
            return xml_attr_value(tag, "userId").and_then(|v| v.parse::<u32>().ok());
        }
        rest = &after[tag_end + 1..];
    }
}

/// The Sovereign app's uid, resolved FRESH from PACKAGES_XML on
/// every call (no caching — see the Stage 3.3 note in the header).
/// None when the file cannot be read or the app is not installed.
///
/// The registry's on-disk format decides the parser: Android 12+
/// writes ABX (binary) packages.xml — the file begins with the
/// "ABX\0" magic — and the text parser above can never succeed on
/// it (that was the v0.5.3 app-door failure: every app connection
/// logged "app-uid unresolved"). ABX files go to the binary parser;
/// anything else falls back to the text parser (pre-ABX registries,
/// hand-written fixtures).
fn pkg_uid(package: &str) -> Option<u32> {
    let bytes = fs::read(PACKAGES_XML).ok()?;
    if bytes.starts_with(ABX_MAGIC) {
        parse_package_uid_abx(&bytes, package)
    } else {
        let xml = String::from_utf8_lossy(&bytes);
        parse_package_uid(&xml, package)
    }
}

fn sovereign_app_uid() -> Option<u32> {
    pkg_uid(SOVEREIGN_APP_PACKAGE)
}

/// The beta/debug build's uid, resolved FRESH from PACKAGES_XML like
/// sovereign_app_uid. None when the beta app is not installed.
fn sovereign_beta_app_uid() -> Option<u32> {
    pkg_uid(SOVEREIGN_BETA_APP_PACKAGE)
}

/// The reverse lookup (Stage 3.5): every package name Android has
/// assigned to `uid` (a shared uid names several packages; the
/// list is the whole principal). Reads PACKAGES_XML fresh, like
/// the forward resolver. The Option is the trust signal: None
/// means the registry could not be read or walked cleanly this
/// time, and callers must treat the answer as UNKNOWN — never as
/// "no packages", because the grant store prunes on this answer
/// and pruning on a guess could revoke a legitimate key.
fn packages_for_uid(uid: u32) -> Option<Vec<String>> {
    let bytes = fs::read(PACKAGES_XML).ok()?;
    if bytes.starts_with(ABX_MAGIC) {
        parse_packages_for_uid_abx(&bytes, uid)
    } else {
        let xml = String::from_utf8_lossy(&bytes);
        parse_packages_for_uid(&xml, uid)
    }
}

/// Text-registry half of packages_for_uid: walk every `<package`
/// element, collect the `name` of each whose `userId` equals
/// `uid`. None (untrusted) when a package tag is unterminated —
/// a torn registry read must not masquerade as a complete one.
pub fn parse_packages_for_uid(xml: &str, uid: u32) -> Option<Vec<String>> {
    let mut out = Vec::new();
    let mut rest = xml;
    loop {
        let tag_start = match rest.find("<package") {
            Some(p) => p,
            None => return Some(out),
        };
        let after = &rest[tag_start + "<package".len()..];
        match after.chars().next() {
            Some(c) if c.is_whitespace() => {}
            _ => {
                rest = after;
                continue;
            }
        }
        let tag_end = after.find('>')?;
        let tag = &after[..tag_end];
        let elem_uid = xml_attr_value(tag, "userId").and_then(|v| v.parse::<u32>().ok());
        if elem_uid == Some(uid) {
            if let Some(name) = xml_attr_value(tag, "name") {
                out.push(name.to_string());
            }
        }
        rest = &after[tag_end + 1..];
    }
}

/// ABX half of packages_for_uid: the same full-stream walk as
/// parse_package_uid_abx, but collecting the name of EVERY
/// `package` element whose userId/appId equals `uid`. Any
/// malformed event anywhere in the stream fails the whole read
/// (None): a partial registry is not evidence.
pub fn parse_packages_for_uid_abx(bytes: &[u8], uid: u32) -> Option<Vec<String>> {
    let mut r = AbxReader::new(bytes)?;
    let mut out = Vec::new();
    loop {
        let event = r.u8()?;
        let token = event & 0x0F;
        let ty = event & 0xF0;
        match token {
            ABX_TOK_END_DOCUMENT => return Some(out),
            ABX_TOK_START_TAG => {
                let element = r.string_value(ty)?;
                let mut name_attr: Option<String> = None;
                let mut elem_uid: Option<u32> = None;
                loop {
                    let save = r.pos;
                    let next = r.u8()?;
                    if next & 0x0F != ABX_TOK_ATTRIBUTE {
                        r.pos = save;
                        break;
                    }
                    let attr_name = r.interned_utf()?;
                    let value = r.value(next & 0xF0)?;
                    if element == "package" {
                        match attr_name.as_str() {
                            "name" => {
                                if let AbxValue::Text(s) = &value {
                                    name_attr = Some(s.clone());
                                }
                            }
                            "userId" | "appId" => {
                                elem_uid = value.as_uid().or(elem_uid);
                            }
                            _ => {}
                        }
                    }
                }
                if element == "package" && elem_uid == Some(uid) {
                    if let Some(name) = name_attr {
                        out.push(name);
                    }
                }
            }
            ABX_TOK_END_TAG => {
                r.string_value(ty)?;
            }
            ABX_TOK_ATTRIBUTE => return None, // attribute with no start tag
            _ => {
                r.value(ty)?;
            }
        }
    }
}

// ---------------------------------------------------------------------------
// ABX (Android Binary XML) — the wire format BinaryXmlSerializer
// writes and BinaryXmlPullParser reads (frameworks/base, now
// frameworks/libs/modules-utils: com.android.modules.utils).
// packages.xml has been stored in this format since Android 12.
//
// The stream, after the 4-byte magic ("ABX" + a version byte,
// 0 today), is a sequence of single-byte events. Each event byte
// is (value-type << 4) | token, where the token is an XmlPullParser
// event type (0 START_DOCUMENT, 1 END_DOCUMENT, 2 START_TAG,
// 3 END_TAG, 4 TEXT, ...) plus the serializer's private ATTRIBUTE
// token (15), and the type nibble says how the event's payload is
// encoded:
//
//   0x10 null          no payload
//   0x20 string        readUTF: u16 length + modified UTF-8 bytes
//   0x30 string interned (see below)
//   0x40 bytes hex     u16 length + raw bytes
//   0x50 bytes base64  u16 length + raw bytes
//   0x60 int           i32 big-endian
//   0x70 int hex       i32 big-endian
//   0x80 long          i64 big-endian
//   0x90 long hex      i64 big-endian
//   0xA0 float         f32 big-endian
//   0xB0 double        f64 big-endian
//   0xC0 boolean true  no payload
//   0xD0 boolean false no payload
//
// All multi-byte numbers are big-endian (the stream is Java
// DataOutput/DataInput compatible). Element names and attribute
// names are written as INTERNED strings (FastDataOutput.
// writeInternedUTF): a u16 — 0xFFFF introduces a new string,
// which follows as readUTF and joins the pool under the next
// index; any other value is the pool index of a string written
// earlier. There is no attribute count: ATTRIBUTE events directly
// follow their element's START_TAG until the first non-ATTRIBUTE
// event. An attribute's name is always interned; its value is
// encoded per the event's own type nibble, strongly typed — the
// registry's userId arrives as a TYPE_INT payload, never as text.
// ---------------------------------------------------------------------------

/// The ABX protocol magic: "ABX" + version byte (0).
const ABX_MAGIC: &[u8; 4] = b"ABX\0";

const ABX_TOK_END_DOCUMENT: u8 = 1;
const ABX_TOK_START_TAG: u8 = 2;
const ABX_TOK_END_TAG: u8 = 3;
const ABX_TOK_ATTRIBUTE: u8 = 15;

const ABX_TYPE_NULL: u8 = 0x10;
const ABX_TYPE_STRING: u8 = 0x20;
const ABX_TYPE_STRING_INTERNED: u8 = 0x30;
const ABX_TYPE_BYTES_HEX: u8 = 0x40;
const ABX_TYPE_BYTES_BASE64: u8 = 0x50;
const ABX_TYPE_INT: u8 = 0x60;
const ABX_TYPE_INT_HEX: u8 = 0x70;
const ABX_TYPE_LONG: u8 = 0x80;
const ABX_TYPE_LONG_HEX: u8 = 0x90;
const ABX_TYPE_FLOAT: u8 = 0xA0;
const ABX_TYPE_DOUBLE: u8 = 0xB0;
const ABX_TYPE_BOOLEAN_TRUE: u8 = 0xC0;
const ABX_TYPE_BOOLEAN_FALSE: u8 = 0xD0;

/// A typed ABX payload. Integers of both wire widths unify to i64;
/// byte arrays are consumed but not retained (nothing the resolver
/// looks for is ever a byte array, and the registry's signature
/// blobs are the largest payloads in the file).
enum AbxValue {
    Null,
    Text(String),
    Bytes,
    Int(i64),
    Real,
    Bool(bool),
}

impl AbxValue {
    /// The uid reading of a value: a non-negative integer payload,
    /// or — belt and braces, for registries written by serializers
    /// that stringify numbers — a decimal string. Anything else is
    /// not a uid.
    fn as_uid(&self) -> Option<u32> {
        match self {
            AbxValue::Int(v) => u32::try_from(*v).ok(),
            AbxValue::Text(s) => s.trim().parse::<u32>().ok(),
            _ => None,
        }
    }
}

/// Decode Java's modified UTF-8 (the readUTF/writeUTF encoding):
/// 1–3 byte sequences producing UTF-16 code units (NUL is the
/// two-byte form 0xC0 0x80; astral characters arrive as surrogate
/// pairs). Invalid or truncated sequences degrade to U+FFFD —
/// lossy, never a panic.
fn decode_modified_utf8(raw: &[u8]) -> String {
    let mut units: Vec<u16> = Vec::with_capacity(raw.len());
    let mut i = 0;
    while i < raw.len() {
        let b = raw[i];
        if b < 0x80 {
            units.push(b as u16);
            i += 1;
        } else if b & 0xE0 == 0xC0 && i + 1 < raw.len() && raw[i + 1] & 0xC0 == 0x80 {
            units.push(((b as u16 & 0x1F) << 6) | (raw[i + 1] as u16 & 0x3F));
            i += 2;
        } else if b & 0xF0 == 0xE0
            && i + 2 < raw.len()
            && raw[i + 1] & 0xC0 == 0x80
            && raw[i + 2] & 0xC0 == 0x80
        {
            units.push(
                ((b as u16 & 0x0F) << 12)
                    | ((raw[i + 1] as u16 & 0x3F) << 6)
                    | (raw[i + 2] as u16 & 0x3F),
            );
            i += 3;
        } else {
            units.push(0xFFFD);
            i += 1;
        }
    }
    String::from_utf16_lossy(&units)
}

/// A bounds-checked big-endian cursor over an ABX stream, holding
/// the interned-string pool. Every read yields None on truncation
/// or inconsistency (malformed input), never a panic: the daemon
/// resolves uids from a registry file it does not control, and a
/// corrupt registry must fail closed, not take the daemon down.
struct AbxReader<'a> {
    bytes: &'a [u8],
    pos: usize,
    interned: Vec<String>,
}

impl<'a> AbxReader<'a> {
    fn new(bytes: &'a [u8]) -> Option<AbxReader<'a>> {
        if !bytes.starts_with(ABX_MAGIC) {
            return None;
        }
        Some(AbxReader {
            bytes,
            pos: ABX_MAGIC.len(),
            interned: Vec::new(),
        })
    }

    fn u8(&mut self) -> Option<u8> {
        let b = *self.bytes.get(self.pos)?;
        self.pos += 1;
        Some(b)
    }

    fn take(&mut self, n: usize) -> Option<&'a [u8]> {
        let end = self.pos.checked_add(n)?;
        let s = self.bytes.get(self.pos..end)?;
        self.pos = end;
        Some(s)
    }

    fn u16(&mut self) -> Option<u16> {
        let b = self.take(2)?;
        Some(u16::from_be_bytes([b[0], b[1]]))
    }

    /// DataInput.readUTF: u16 length + modified UTF-8 bytes.
    fn utf(&mut self) -> Option<String> {
        let len = self.u16()? as usize;
        let raw = self.take(len)?;
        Some(decode_modified_utf8(raw))
    }

    /// FastDataInput.readInternedUTF: a u16 — 0xFFFF means a new
    /// string follows as readUTF and joins the pool; any other
    /// value is the pool index of a string written earlier.
    fn interned_utf(&mut self) -> Option<String> {
        let index = self.u16()?;
        if index == 0xFFFF {
            let s = self.utf()?;
            self.interned.push(s.clone());
            Some(s)
        } else {
            self.interned.get(index as usize).cloned()
        }
    }

    /// A string payload in either of its wire forms (plain or
    /// interned); a null payload reads as the empty string.
    fn string_value(&mut self, ty: u8) -> Option<String> {
        match ty {
            ABX_TYPE_STRING => self.utf(),
            ABX_TYPE_STRING_INTERNED => self.interned_utf(),
            ABX_TYPE_NULL => Some(String::new()),
            _ => None,
        }
    }

    /// One typed payload, consumed in full. Unknown type nibbles
    /// are malformed input: their length is unknowable, so the
    /// stream cannot be walked past them.
    fn value(&mut self, ty: u8) -> Option<AbxValue> {
        match ty {
            ABX_TYPE_NULL => Some(AbxValue::Null),
            ABX_TYPE_STRING => Some(AbxValue::Text(self.utf()?)),
            ABX_TYPE_STRING_INTERNED => Some(AbxValue::Text(self.interned_utf()?)),
            ABX_TYPE_BYTES_HEX | ABX_TYPE_BYTES_BASE64 => {
                let len = self.u16()? as usize;
                self.take(len)?;
                Some(AbxValue::Bytes)
            }
            ABX_TYPE_INT | ABX_TYPE_INT_HEX => {
                let b = self.take(4)?;
                Some(AbxValue::Int(i32::from_be_bytes([b[0], b[1], b[2], b[3]]) as i64))
            }
            ABX_TYPE_LONG | ABX_TYPE_LONG_HEX => {
                let b = self.take(8)?;
                Some(AbxValue::Int(i64::from_be_bytes([
                    b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
                ])))
            }
            ABX_TYPE_FLOAT => {
                self.take(4)?;
                Some(AbxValue::Real)
            }
            ABX_TYPE_DOUBLE => {
                self.take(8)?;
                Some(AbxValue::Real)
            }
            ABX_TYPE_BOOLEAN_TRUE => Some(AbxValue::Bool(true)),
            ABX_TYPE_BOOLEAN_FALSE => Some(AbxValue::Bool(false)),
            _ => None,
        }
    }
}

/// Extract the uid Android assigned to `package` from an ABX
/// (binary) packages.xml: walk the event stream to the `package`
/// element whose `name` attribute equals `package` exactly, then
/// read that same element's `userId` attribute (attribute order
/// does not matter; "appId" is accepted as a fallback spelling —
/// the registry has used both across Android versions). Returns
/// None when the package is absent or the stream is malformed at
/// any point before the match. Mirrors the text parser's
/// contract: a different package's uid is never returned, and the
/// search stops at the first matching element.
pub fn parse_package_uid_abx(bytes: &[u8], package: &str) -> Option<u32> {
    let mut r = AbxReader::new(bytes)?;
    loop {
        let event = r.u8()?;
        let token = event & 0x0F;
        let ty = event & 0xF0;
        match token {
            ABX_TOK_END_DOCUMENT => return None,
            ABX_TOK_START_TAG => {
                let element = r.string_value(ty)?;
                // Attributes follow the START_TAG with no count:
                // consume ATTRIBUTE events until the first other
                // event, which is rewound for the main loop.
                let mut name_attr: Option<String> = None;
                let mut uid: Option<u32> = None;
                loop {
                    let save = r.pos;
                    let next = r.u8()?;
                    if next & 0x0F != ABX_TOK_ATTRIBUTE {
                        r.pos = save;
                        break;
                    }
                    let attr_name = r.interned_utf()?;
                    let value = r.value(next & 0xF0)?;
                    if element == "package" {
                        match attr_name.as_str() {
                            "name" => {
                                if let AbxValue::Text(s) = &value {
                                    name_attr = Some(s.clone());
                                }
                            }
                            "userId" | "appId" => {
                                uid = value.as_uid().or(uid);
                            }
                            _ => {}
                        }
                    }
                }
                if element == "package" && name_attr.as_deref() == Some(package) {
                    return uid;
                }
            }
            ABX_TOK_END_TAG => {
                r.string_value(ty)?;
            }
            ABX_TOK_ATTRIBUTE => return None, // attribute with no start tag
            _ => {
                // START_DOCUMENT, TEXT, and the remaining token
                // kinds carry a (possibly null) string-shaped
                // payload; consume it to keep the walk — and the
                // intern pool — in sync.
                r.value(ty)?;
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Daemon state
// ---------------------------------------------------------------------------

/// Recorded outcome of the startup shim install (Stage 3.2). The
/// install thread writes the final state once its retry loop ends;
/// `status_line` renders it as the `shim_install=` field.
enum ShimInstall {
    Pending,
    Installed(u64),
    Failed(String),
}

impl ShimInstall {
    fn render(&self) -> String {
        match self {
            ShimInstall::Pending => "pending".to_string(),
            ShimInstall::Installed(n) => format!("ok:{}", n),
            // The status line is space-separated key=value pairs, so
            // the OS error's whitespace collapses to underscores.
            ShimInstall::Failed(e) => {
                format!("failed:{}", e.split_whitespace().collect::<Vec<_>>().join("_"))
            }
        }
    }
}

/// Who is on the other end of a connection (Stage 3.5's
/// three-way gate, plus the two peers that predate it). Root and
/// shell are decided from the peer credentials alone; the other
/// three need the per-connection app resolution and the grant
/// store.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum PeerClass {
    Root,
    Shell,
    /// The Sovereign app itself: admitted, never prompts.
    App,
    /// A stranger uid holding a persisted grant: admitted.
    Granted,
    /// A stranger uid with no grant: its exec may park for a
    /// verdict; everything else is refused, as in v0.5.4.
    Stranger,
}

/// The owner's answer to a parked request (Stage 3.5). Delivered
/// from the grant-verdict verb to the waiting handler thread.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum GrantVerdict {
    Once,
    Always,
    Deny,
}

/// How a watched parked wait ended (v0.8.2): the owner's
/// verdict, the silence timeout, or the client vanishing
/// mid-question - three different history entries, because
/// they are three different stories about what happened.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum WaitOutcome {
    Verdict(GrantVerdict),
    Timeout,
    ClientGone,
}

/// True when the peer end of a parked connection is gone.
/// The probe is a one-byte nonblocking read: the parked
/// protocol owes no bytes in either direction, so a live
/// peer has nothing to consume - it answers WouldBlock; a
/// closed peer answers a clean 0 (EOF); a reset peer
/// answers with an error. Only silence means still there.
/// The socket is left nonblocking; the caller restores
/// blocking mode before writing frames on it again.
fn client_gone(stream: &UnixStream) -> bool {
    use std::io::Read;
    let _ = stream.set_nonblocking(true);
    let mut buf = [0u8; 1];
    let mut reader = stream;
    match reader.read(&mut buf) {
        Ok(0) => true,
        Ok(_) => false,
        Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => false,
        Err(_) => true,
    }
}

/// One parked stranger exec awaiting a verdict (Stage 3.5). The
/// handler thread that owns the connection creates it, registers
/// it in the daemon's parked map, and blocks in wait_verdict;
/// whoever answers (the verdict verb, a revocation of the uid,
/// or the timeout) resolves it exactly once. The request's stdin
/// payload is NOT parked here: it never leaves the handler
/// thread, which still owns it across the wait.
struct ParkedRequest {
    id: u64,
    uid: u32,
    pid: i32,
    packages: Vec<String>,
    argv: Vec<String>,
    cwd: Option<String>,
    parked_at: Instant,
    verdict: std::sync::Mutex<Option<GrantVerdict>>,
    verdict_cv: std::sync::Condvar,
}

impl ParkedRequest {
    /// Block until a verdict lands or `timeout` elapses (None).
    /// The loop re-checks the slot after every wakeup, so a
    /// spurious wakeup or a notify that raced the wait can
    /// neither lose nor fabricate a verdict.
    fn wait_verdict(&self, timeout: Duration) -> Option<GrantVerdict> {
        let deadline = Instant::now() + timeout;
        let mut slot = self.verdict.lock().unwrap();
        loop {
            if let Some(v) = *slot {
                return Some(v);
            }
            let now = Instant::now();
            if now >= deadline {
                return None;
            }
            let (guard, _timeout) = self
                .verdict_cv
                .wait_timeout(slot, deadline - now)
                .unwrap();
            slot = guard;
        }
    }

    /// The watched wait (v0.8.2): like wait_verdict, but the
    /// client connection is peeked between short slices - a
    /// client that has already gone away (its su was killed,
    /// its app died) reaps the request immediately instead of
    /// squatting in the parked slot for the full timeout and
    /// bouncing its own retries with err prompt-pending.
    /// A verdict that lands first still wins: the slot is
    /// checked before liveness on every pass.
    fn wait_verdict_watching(&self, timeout: Duration, client: &UnixStream) -> WaitOutcome {
        let deadline = Instant::now() + timeout;
        let mut slot = self.verdict.lock().unwrap();
        loop {
            if let Some(v) = *slot {
                return WaitOutcome::Verdict(v);
            }
            let now = Instant::now();
            if now >= deadline {
                return WaitOutcome::Timeout;
            }
            if client_gone(client) {
                return WaitOutcome::ClientGone;
            }
            let slice = (deadline - now).min(Duration::from_millis(200));
            let (guard, _timeout) = self.verdict_cv.wait_timeout(slot, slice).unwrap();
            slot = guard;
        }
    }

    /// Resolve the request. The first verdict wins; later
    /// deliveries (a double-tap, a racing revoke) are no-ops.
    fn deliver(&self, v: GrantVerdict) {
        {
            let mut slot = self.verdict.lock().unwrap();
            if slot.is_none() {
                *slot = Some(v);
            }
        }
        self.verdict_cv.notify_all();
    }

    /// The grant-pending rendering: exactly the fields the
    /// owner's prompt needs — who, what command, from where,
    /// and how long it has been waiting.
    fn summary_json(&self) -> json::Json {
        json::Json::Object(vec![
            ("id".to_string(), json::Json::Int(self.id as i64)),
            ("uid".to_string(), json::Json::Int(self.uid as i64)),
            (
                "packages".to_string(),
                json::Json::Array(self.packages.iter().cloned().map(json::Json::Str).collect()),
            ),
            (
                "argv".to_string(),
                json::Json::Array(self.argv.iter().cloned().map(json::Json::Str).collect()),
            ),
            (
                "cwd".to_string(),
                match &self.cwd {
                    Some(c) => json::Json::Str(c.clone()),
                    None => json::Json::Null,
                },
            ),
            (
                "age_secs".to_string(),
                json::Json::Int(self.parked_at.elapsed().as_secs() as i64),
            ),
        ])
    }
}

/// The five Grants door verbs (Stage 3.5, design §4). Dispatched
/// in handle_client, reachable only by root and the app peer.
fn is_grant_verb(verb: &str) -> bool {
    matches!(
        verb,
        "grant-pending" | "grant-verdict" | "grants-list" | "grants-revoke" | "grants-history"
    )
}

fn is_module_verb(verb: &str) -> bool {
    matches!(
        verb,
        "module-list"
            | "module-install"
            | "module-install-zip"
            | "module-set-enabled"
            | "module-remove"
            | "module-unremove"
            | "rescue-status"
            | "rescue-clear"
            | "rescue-arm"
    )
}

/// Whether `class` may still exec while the daemon is degraded
/// (v0.9.0): root and the adb shell keep su as a repair tool;
/// granted apps and the Sovereign app do not (the app repairs
/// through the module-* / rescue-* verbs).
fn exec_allowed_in_degraded(class: PeerClass) -> bool {
    matches!(class, PeerClass::Root | PeerClass::Shell)
}

/// Whether a non-root peer of `class` may run `verb` through
/// handle_command. exec and stage-file-chunk are dispatched before
/// this gate and the grant verbs beside it; none of those are
/// covered here. ping is every admitted class's proof of life; the
/// module verbs belong to root and the app peer alone — a granted
/// stranger or the shell reaching them would be holding root by
/// another name.
fn command_verb_allowed(verb: &str, class: PeerClass) -> bool {
    // ping and status are read-only proof-of-life: every admitted class
    // may call them. The app peer NEEDS `status` to read `mode=` so its
    // bootloop-recovery UI (notification + Re-enable card) can tell which
    // stage the daemon is in — without this the recovery UI is dead in
    // degraded/rescue-only (where it matters most). status_line carries
    // only non-sensitive operational info (version, mode, uptime, counts).
    if verb == "ping" || verb == "status" {
        return true;
    }
    if is_module_verb(verb) {
        return matches!(class, PeerClass::Root | PeerClass::App);
    }
    false
}

/// Best-effort wake of the Sovereign app's grant prompt
/// (design §3 step 4): argv form, no shell, on a side thread so
/// a slow `am` can never stall the parked handler. The app half
/// of the Grants door has shipped, so a failed wake is no longer
/// an expected outcome: since v0.6.1 the attempt's exit status
/// and output are captured into the daemon log, so a refusal
/// says its name instead of failing silently. The app's
/// grant-pending poll remains the fallback path, and the 60 s
/// timeout bounds the hold regardless.
fn wake_grant_app(id: u64, log_path: PathBuf) {
    std::thread::spawn(move || {
        let log = Logger { path: log_path };
        match Command::new("/system/bin/am")
            .args([
                "start",
                "-n",
                "com.sovereign.app/.GrantPromptActivity",
                "--es",
                "sovereign_grant_id",
                &id.to_string(),
            ])
            .stdin(Stdio::null())
            .output()
        {
            Ok(out) => {
                let flat = |b: &[u8]| -> String {
                    String::from_utf8_lossy(b)
                        .replace('\n', " ")
                        .trim()
                        .chars()
                        .take(200)
                        .collect()
                };
                log.log(&format!(
                    "grant wake: id={} am status={} stdout=\"{}\" stderr=\"{}\"",
                    id,
                    out.status,
                    flat(&out.stdout),
                    flat(&out.stderr)
                ));
            }
            Err(e) => {
                log.log(&format!("grant wake: id={} am spawn failed: {}", id, e));
            }
        }
    });
}

struct Daemon {
    state_dir: PathBuf,
    socket_path: PathBuf,
    socket_borrowed: bool,
    pid_path: PathBuf,
    log: Logger,
    token_key: Vec<u8>,
    /// Reduced mode (rescue). Set at start from the flag files;
    /// rescue-clear turns it off without a reboot.
    degraded: AtomicBool,
    /// Stage 2 of the tiered bootloop guard: root OFF (rescue-only). Set at
    /// start from the `hard_degraded` flag; rescue-clear turns it off.
    hard_degraded: AtomicBool,
    /// Where rescue keeps its state (v0.9.0): /metadata/sovereign,
    /// falling back to <state-dir>/rescue; `rescue_dir` is the one
    /// selected for this boot.
    rescue_dirs: rescue::RescueDirs,
    rescue_dir: PathBuf,
    started: Instant,
    shim_install: std::sync::Mutex<ShimInstall>,
    /// The /data/local/su plant (v0.8.1), reported as
    /// shim_install_local= beside shim_install=.
    shim_install_local: std::sync::Mutex<ShimInstall>,
    /// The Grants door (Stage 3.5): persisted grants + decision
    /// history, loaded at startup by init_grants.
    grants: std::sync::Mutex<grants::GrantStore>,
    /// The Module Engine ledger (v0.7.0), loaded at startup by
    /// init_modules; the boot run and the module-* verbs share it.
    modules: std::sync::Mutex<modules::Ledger>,
    /// Parked stranger execs awaiting a verdict, by request id.
    parked: std::sync::Mutex<HashMap<u64, std::sync::Arc<ParkedRequest>>>,
    next_grant_request: AtomicU64,
}

impl Daemon {
    fn is_degraded(&self) -> bool {
        self.degraded.load(Ordering::SeqCst)
    }

    /// Stage 2 (root off, rescue-only). When true the daemon stays reachable
    /// for status + rescue-clear but grants no root to anyone.
    fn is_hard_degraded(&self) -> bool {
        self.hard_degraded.load(Ordering::SeqCst)
    }

    fn rescue_ctx<'a>(&'a self, log: &'a dyn Fn(&str)) -> rescue::Ctx<'a> {
        rescue::Ctx {
            dirs: &self.rescue_dirs,
            dir: &self.rescue_dir,
            engine_root: &self.state_dir,
            pstore: None,
            log,
        }
    }

    /// Rescue's boot counter (v0.9.0; it replaced the Core
    /// module's boot_attempts file). "unknown" when unreadable.
    fn boot_attempts(&self) -> Option<String> {
        match rescue::read_counter(&self.rescue_dir) {
            rescue::CounterRead::Value(n) => Some(n.to_string()),
            rescue::CounterRead::Missing => Some("0".to_string()),
            rescue::CounterRead::Corrupt => None,
        }
    }

    fn status_line(&self) -> String {
        format!(
            "ok version={} protocol={} mode={} pid={} uptime_s={} boot_attempts={} shim_install={} shim_install_local={}",
            env!("CARGO_PKG_VERSION"),
            PROTOCOL_VERSION,
            if self.is_hard_degraded() {
                "rescue-only"
            } else if self.is_degraded() {
                "degraded"
            } else {
                "full"
            },
            std::process::id(),
            self.started.elapsed().as_secs(),
            self.boot_attempts().unwrap_or_else(|| "unknown".to_string()),
            self.shim_install.lock().unwrap().render(),
            self.shim_install_local.lock().unwrap().render()
        )
    }

    fn handle_command(&self, cmd: &str) -> (String, bool) {
        // Returns (response, keep_running).
        let mut parts = cmd.splitn(2, char::is_whitespace);
        let verb = parts.next().unwrap_or("");
        let arg = parts.next().unwrap_or("").trim();
        match verb {
            "ping" => ("ok pong".to_string(), true),
            "status" => (self.status_line(), true),
            "boot-state" => (
                format!(
                    "ok attempts={} degraded={}",
                    self.boot_attempts().unwrap_or_else(|| "unknown".to_string()),
                    self.is_degraded()
                ),
                true,
            ),
            "shutdown" => ("ok bye".to_string(), false),
            "get-log-tail" => {
                // Works in degraded mode (v0.9.0): rescue is when the
                // log matters most.
                let n: usize = arg.parse().unwrap_or(50).clamp(1, 200);
                let text = fs::read_to_string(self.state_dir.join("daemon.log"))
                    .unwrap_or_default();
                let lines: Vec<&str> = text.lines().collect();
                let start = lines.len().saturating_sub(n);
                (format!("ok {}", lines[start..].join("\n")), true)
            }
            "stage-file-begin" => (self.cmd_stage_file_begin(arg), true),
            "stage-file-finish" => (self.cmd_stage_file_finish(arg), true),
            "stage-file-abort" => (self.cmd_stage_file_abort(arg), true),
            "stage-file-status" => (self.cmd_stage_file_status(arg), true),
            "write-vendor-image" => (self.cmd_write_vendor_image(arg), true),
            "module-list" => (self.cmd_module_list(), true),
            "module-install" => (self.cmd_module_install(arg), true),
            "module-install-zip" => (self.cmd_module_install_zip(arg), true),
            "module-set-enabled" => (self.cmd_module_set_enabled(arg), true),
            "module-remove" => (self.cmd_module_remove(arg), true),
            "module-unremove" => (self.cmd_module_unremove(arg), true),
            "rescue-status" => (self.cmd_rescue_status(), true),
            "rescue-clear" => (self.cmd_rescue_clear(arg), true),
            "rescue-arm" => (self.cmd_rescue_arm(), true),
            "spirit-policy-read" => (self.cmd_spirit_policy_read(), true),
            "spirit-policy-write" => (self.cmd_spirit_policy_write(arg), true),
            "spirit-authorize" => (self.cmd_spirit_authorize(arg), true),
            "spirit-set-enabled" => (self.cmd_spirit_set_enabled(arg), true),
            "" => ("err empty-command".to_string(), true),
            _ => ("err unknown-command".to_string(), true),
        }
    }

    // -------------------------------------------------------------------
    // Spirit Link policy verbs (Stage 2) — see policy.rs for the store.
    // -------------------------------------------------------------------

    fn cmd_spirit_policy_read(&self) -> String {
        match policy::read_store_raw(&self.state_dir) {
            Ok(text) => format!("ok {}", text),
            Err(()) => "err policy-corrupt".to_string(),
        }
    }

    fn cmd_spirit_policy_write(&self, payload: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        let bytes = payload.len();
        match policy::validate_policy_json(payload) {
            Ok(store) => match policy::save_store(&self.state_dir, &store, true) {
                Ok(()) => {
                    self.log
                        .log(&format!("spirit policy-write bytes={} result=ok", bytes));
                    "ok written".to_string()
                }
                Err(_) => {
                    self.log.log(&format!(
                        "spirit policy-write bytes={} result=invalid",
                        bytes
                    ));
                    "err invalid-policy io-error".to_string()
                }
            },
            Err(reason) => {
                self.log.log(&format!(
                    "spirit policy-write bytes={} result=invalid",
                    bytes
                ));
                format!("err invalid-policy {}", reason)
            }
        }
    }

    fn cmd_spirit_authorize(&self, arg: &str) -> String {
        let toks: Vec<&str> = arg.split_whitespace().collect();
        if self.is_degraded() {
            let pkg = toks.first().copied().unwrap_or("-");
            let scope = toks.get(2).copied().unwrap_or("-");
            self.log.log(&format!(
                "spirit authorize pkg={} scope={} result=degraded",
                pkg, scope
            ));
            return "err degraded-mode".to_string();
        }
        if toks.len() != 3 {
            return "err invalid-args".to_string();
        }
        let outcome = policy::authorize(&self.state_dir, toks[0], toks[1], toks[2], now_ms());
        self.log.log(&format!(
            "spirit authorize pkg={} scope={} result={}",
            toks[0],
            toks[2],
            outcome.log_token()
        ));
        outcome.reply().to_string()
    }

    fn cmd_spirit_set_enabled(&self, arg: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        match arg {
            "0" => {
                let _ = fs::write(self.state_dir.join(policy::DISABLED_FILE), b"");
                "ok enabled=0".to_string()
            }
            "1" => {
                let _ = fs::remove_file(self.state_dir.join(policy::DISABLED_FILE));
                "ok enabled=1".to_string()
            }
            _ => "err invalid-args".to_string(),
        }
    }

    // -------------------------------------------------------------------
    // OTA survival verbs (v0.8.0 groundwork) — see ota.rs. Mutating
    // verbs refuse in degraded mode, same as the Spirit Link and
    // Module Engine writers. The chunk verb is NOT here: like exec
    // it carries a binary frame, so it dispatches in handle_client
    // (handle_stage_file_chunk, below).
    // -------------------------------------------------------------------

    fn cmd_stage_file_begin(&self, arg: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        let toks: Vec<&str> = arg.split_whitespace().collect();
        if toks.len() != 3 {
            return "err invalid-args".to_string();
        }
        let total: u64 = match toks[1].parse() {
            Ok(v) => v,
            Err(_) => return "err invalid-args".to_string(),
        };
        match ota::begin_stage(&self.state_dir, toks[0], total, toks[2]) {
            Ok(meta) => {
                self.log.log(&format!(
                    "ota: stage-file-begin name={} size={} sha256={}",
                    toks[0], meta.total_size, meta.sha256_hex
                ));
                format!("ok staging {} size={}", toks[0], meta.total_size)
            }
            Err(e) => {
                self.log
                    .log(&format!("ota: stage-file-begin name={} result={}", toks[0], e));
                e
            }
        }
    }

    fn cmd_stage_file_finish(&self, arg: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        let name = arg.trim();
        match ota::finish_stage(&self.state_dir, name) {
            Ok((len, sha)) => {
                self.log.log(&format!(
                    "ota: stage-file-finish name={} size={} sha256={} result=ok",
                    name, len, sha
                ));
                format!("ok staged {} size={} sha256={}", name, len, sha)
            }
            Err(e) => {
                self.log
                    .log(&format!("ota: stage-file-finish name={} result={}", name, e));
                e
            }
        }
    }

    fn cmd_stage_file_abort(&self, arg: &str) -> String {
        let name = arg.trim();
        match ota::abort_stage(&self.state_dir, name) {
            Ok(()) => {
                self.log.log(&format!("ota: stage-file-abort name={}", name));
                format!("ok aborted {}", name)
            }
            Err(e) => e,
        }
    }

    fn cmd_stage_file_status(&self, arg: &str) -> String {
        let name = arg.trim();
        if !ota::valid_stage_name(name) {
            return "err ota-invalid-name".to_string();
        }
        if let Some(sha) = ota::read_staged_hash(&self.state_dir, name) {
            let len = fs::metadata(ota::staged_path(&self.state_dir, name))
                .map(|m| m.len())
                .unwrap_or(0);
            return format!("ok staged {} size={} sha256={}", name, len, sha);
        }
        if let Some(meta) = ota::read_stage_meta(&self.state_dir, name) {
            let received = fs::metadata(
                ota::stage_dir(&self.state_dir).join(format!("{}.part", name)),
            )
            .map(|m| m.len())
            .unwrap_or(0);
            return format!(
                "ok staging {} received={} size={} sha256={}",
                name, received, meta.total_size, meta.sha256_hex
            );
        }
        "err ota-not-found".to_string()
    }

    fn cmd_write_vendor_image(&self, arg: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        let toks: Vec<&str> = arg.split_whitespace().collect();
        if toks.len() != 2 {
            return "err invalid-args".to_string();
        }
        let (name, slot_tok) = (toks[0], toks[1]);
        let slot = match slot_tok {
            "a" => 'a',
            "b" => 'b',
            _ => return "err invalid-args".to_string(),
        };
        if !ota::valid_stage_name(name) {
            return "err ota-invalid-name".to_string();
        }
        let expected = match ota::read_staged_hash(&self.state_dir, name) {
            Some(h) => h,
            None => return "err ota-not-staged".to_string(),
        };
        let staged = ota::staged_path(&self.state_dir, name);
        let target = PathBuf::from(ota::vendor_partition_path(slot));
        let running = ota::running_slot();
        self.log.log(&format!(
            "ota: write-vendor-image name={} slot={} running={} target={} sha256={}",
            name,
            slot,
            running.map(|c| c.to_string()).unwrap_or_else(|| "unknown".to_string()),
            target.display(),
            expected
        ));
        match ota::write_image_to_target(&staged, &target, slot, running, &expected) {
            Ok(readback) => {
                self.log.log(&format!(
                    "ota: write-vendor-image slot={} result=ok readback_sha256={}",
                    slot, readback
                ));
                format!("ok written slot={} sha256={}", slot, readback)
            }
            Err(e) => {
                self.log
                    .log(&format!("ota: write-vendor-image slot={} result={}", slot, e));
                e
            }
        }
    }

    /// The binary half of stage-file: one connection carries the
    /// `stage-file-chunk <name>` command frame (already read by the
    /// caller) plus exactly one data frame of at most 1 MiB, which
    /// is appended to the open staging session. Dispatched from
    /// handle_client like exec, for the same reason: a text-only
    /// command handler cannot carry image bytes. Root and the app
    /// peer only — strangers get the standing refusal.
    fn handle_stage_file_chunk(&self, stream: &mut UnixStream, cmd: &str, class: PeerClass) {
        match class {
            PeerClass::Stranger => {
                let _ = write_frame(stream, b"err root-or-shell-only");
                return;
            }
            PeerClass::Root | PeerClass::App => {}
            _ => {
                let _ = write_frame(stream, b"err forbidden");
                return;
            }
        }
        if self.is_degraded() {
            let _ = write_frame(stream, b"err degraded-mode");
            return;
        }
        let name = cmd
            .split_whitespace()
            .nth(1)
            .unwrap_or("")
            .to_string();
        let _ = stream.set_write_timeout(None);
        let _ = stream.set_read_timeout(Some(EXEC_TIMEOUT));
        let payload = match read_frame(stream, MAX_STDIN_FRAME) {
            Ok(p) => p,
            Err(_) => {
                let _ = stream.set_write_timeout(Some(IO_TIMEOUT));
                let _ = write_frame(stream, b"err ota-chunk-read");
                return;
            }
        };
        let response = match ota::append_chunk(&self.state_dir, &name, &payload) {
            Ok(received) => {
                self.log.log(&format!(
                    "ota: stage-file-chunk name={} received={}",
                    name, received
                ));
                format!("ok chunk received={}", received)
            }
            Err(e) => {
                self.log
                    .log(&format!("ota: stage-file-chunk name={} result={}", name, e));
                e
            }
        };
        let _ = write_frame(stream, response.as_bytes());
    }

    // -------------------------------------------------------------------
    // Module Engine verbs (v0.7.0) — see modules.rs. The install
    // verbs refuse in degraded mode, same as the Spirit Link writers;
    // since v0.9.0 the repair verbs (set-enabled, remove, unremove)
    // work in degraded mode, so a bad module can be dealt with
    // without leaving it first.
    // -------------------------------------------------------------------

    fn cmd_module_list(&self) -> String {
        let ledger = self.modules.lock().unwrap();
        format!(
            "ok {}",
            modules::list_json(&self.state_dir, &ledger).to_compact_string()
        )
    }

    fn cmd_module_install(&self, arg: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        let staging = arg.trim();
        let mut ledger = self.modules.lock().unwrap();
        match modules::install_from_incoming(&self.state_dir, staging, &mut ledger, now_secs()) {
            Ok(prop) => {
                if let Err(e) = modules::save_ledger(&self.state_dir, &ledger) {
                    self.log
                        .log(&format!("modules: ledger save after install failed: {}", e));
                    return "err ledger-save-failed".to_string();
                }
                self.log.log(&format!(
                    "modules: installed {} ({}) from staging {}",
                    prop.id, prop.version, staging
                ));
                format!("ok installed {}", prop.id)
            }
            Err(e) => {
                self.log
                    .log(&format!("modules: install from {} refused: {}", staging, e));
                format!("err {}", e)
            }
        }
    }

    fn cmd_module_install_zip(&self, arg: &str) -> String {
        if self.is_degraded() {
            return "err degraded-mode".to_string();
        }
        let path = arg.trim();
        let mut ledger = self.modules.lock().unwrap();
        match modules::install_zip_from_shared(&self.state_dir, path, &mut ledger, now_secs()) {
            Ok(prop) => {
                if let Err(e) = modules::save_ledger(&self.state_dir, &ledger) {
                    self.log
                        .log(&format!("modules: ledger save after zip install failed: {}", e));
                    return "err ledger-save-failed".to_string();
                }
                self.log.log(&format!(
                    "modules: installed {} ({}) from zip {}",
                    prop.id, prop.version, path
                ));
                format!("ok installed {}", prop.id)
            }
            Err(e) => {
                self.log
                    .log(&format!("modules: install from zip {} refused: {}", path, e));
                format!("err {}", e)
            }
        }
    }

    fn cmd_module_set_enabled(&self, arg: &str) -> String {
        // Allowed in degraded mode: a repair verb (v0.9.0).
        let mut parts = arg.split_whitespace();
        let (id, flag) = match (parts.next(), parts.next()) {
            (Some(i), Some(f)) => (i, f),
            _ => return "err invalid-args".to_string(),
        };
        let enabled = match flag {
            "1" => true,
            "0" => false,
            _ => return "err invalid-args".to_string(),
        };
        match modules::set_enabled(&self.state_dir, id, enabled) {
            Ok(()) => {
                self.log.log(&format!(
                    "modules: {} {}",
                    id,
                    if enabled { "enabled" } else { "disabled" }
                ));
                format!("ok {} enabled={}", id, if enabled { 1 } else { 0 })
            }
            Err(e) => format!("err {}", e),
        }
    }

    fn cmd_module_remove(&self, arg: &str) -> String {
        // Allowed in degraded mode: a repair verb (v0.9.0).
        let id = arg.trim();
        match modules::mark_remove(&self.state_dir, id) {
            Ok(()) => {
                self.log
                    .log(&format!("modules: {} marked for removal at next boot", id));
                format!("ok {} remove=pending", id)
            }
            Err(e) => format!("err {}", e),
        }
    }

    fn cmd_module_unremove(&self, arg: &str) -> String {
        // Allowed in degraded mode: a repair verb (v0.9.0).
        let id = arg.trim();
        match modules::unmark_remove(&self.state_dir, id) {
            Ok(()) => format!("ok {} remove=cleared", id),
            Err(e) => format!("err {}", e),
        }
    }

    // -------------------------------------------------------------------
    // Rescue verbs (v0.9.0) — see rescue.rs. All work in degraded mode:
    // they are how the owner gets out of it.
    // -------------------------------------------------------------------

    fn cmd_rescue_status(&self) -> String {
        let mut status = rescue::status_json(&self.rescue_dirs, &self.rescue_dir);
        if let json::Json::Object(fields) = &mut status {
            fields.push((
                "legacy_degraded".to_string(),
                json::Json::Bool(self.state_dir.join("degraded").exists()),
            ));
            fields.push(("daemon_degraded".to_string(), json::Json::Bool(self.is_degraded())));
        }
        format!("ok {}", status.to_compact_string())
    }

    /// `rescue-clear <none|all|except-suspect>`: which of the modules
    /// rescue turned off come back on. The flag (rescue's and the
    /// legacy Core-module one) goes, the counter resets, and the
    /// daemon leaves degraded mode at once; modules themselves start
    /// again at the next boot.
    fn cmd_rescue_clear(&self, arg: &str) -> String {
        let mode = match arg.trim() {
            "none" => rescue::ReEnable::None,
            "all" => rescue::ReEnable::All,
            "except-suspect" => rescue::ReEnable::AllExceptSuspect,
            _ => return "err invalid-args".to_string(),
        };
        let log = |m: &str| self.log.log(m);
        let ctx = self.rescue_ctx(&log);
        let reenabled = match rescue::clear_rescue(&ctx, mode) {
            Ok(r) => r,
            Err(e) => return format!("err {}", e),
        };
        let legacy = self.state_dir.join("degraded");
        match fs::remove_file(&legacy) {
            Ok(()) => {}
            Err(e) if e.kind() == io::ErrorKind::NotFound => {}
            Err(e) => return format!("err could not remove legacy degraded flag: {}", e),
        }
        self.degraded.store(false, Ordering::SeqCst);
        self.hard_degraded.store(false, Ordering::SeqCst);
        format!("ok cleared reenabled={}", reenabled.join(","))
    }

    /// `rescue-arm`: skip modules on the next boot (the "next boot
    /// safe" switch, e.g. before trying a risky module).
    fn cmd_rescue_arm(&self) -> String {
        match rescue::arm_skip_next_boot(&self.rescue_dir) {
            Ok(()) => {
                self.log.log("rescue: armed — modules will be skipped next boot");
                "ok armed".to_string()
            }
            Err(e) => format!("err {}", e),
        }
    }

    /// Startup module ledger load (v0.7.0): fail closed on
    /// corruption exactly like grants, then adopt any on-disk
    /// module tree the ledger does not know (a tree installed
    /// while the ledger was lost still deserves its boot run —
    /// the DISK is the source of truth for what exists; the
    /// ledger only remembers metadata).
    fn init_modules(&self) {
        match modules::load_ledger(&self.state_dir, now_secs()) {
            modules::LedgerLoad::Missing(l) | modules::LedgerLoad::Loaded(l) => {
                *self.modules.lock().unwrap() = l;
            }
            modules::LedgerLoad::CorruptRenamed(name) => {
                self.log.log(&format!(
                    "modules ledger corrupt; renamed to {}; starting with an empty ledger (disk trees are adopted below)",
                    name
                ));
            }
        }
        let mut adopted = 0usize;
        {
            let mut ledger = self.modules.lock().unwrap();
            for id in modules::installed_ids(&self.state_dir) {
                if ledger.get(&id).is_none() {
                    if let Some(state) = modules::read_module_state(&self.state_dir, &id) {
                        ledger.upsert(&state.prop, now_secs());
                        adopted += 1;
                    }
                }
            }
            if adopted > 0 {
                if let Err(e) = modules::save_ledger(&self.state_dir, &ledger) {
                    self.log
                        .log(&format!("modules: ledger save after adopt failed: {}", e));
                }
            }
        }
        let count = self.modules.lock().unwrap().modules.len();
        self.log.log(&format!(
            "modules: ledger ready: {} module(s), {} adopted from disk",
            count, adopted
        ));
    }

    /// The engine's boot run, on its own thread. `pfd_here` is Some
    /// when no post-fs-data hook ran this boot (vendor-seat hosting):
    /// the daemon then runs module phase 1 itself, with the rescue
    /// decision already taken at start (Some(run_modules)). Phase 2
    /// (service.sh) always runs here. Failures are logged per module
    /// and never fatal.
    fn run_module_boot(&self, pfd_here: Option<bool>) {
        let log = |m: &str| self.log.log(m);
        let ctx = self.rescue_ctx(&log);
        if let Some(run_modules) = pfd_here {
            let mut ledger = self.modules.lock().unwrap().clone();
            let report = rescue::run_post_fs_data_modules(
                &ctx,
                &mut ledger,
                run_modules,
                now_secs(),
                &modules::SystemBootExec,
                rescue::StageBudget::post_fs_data(Instant::now()),
                &Instant::now,
            );
            *self.modules.lock().unwrap() = ledger;
            log_phase1_report(&self.log, &report);
        }
        let svc = rescue::service_step(&ctx, self.is_degraded(), &modules::SystemBootExec);
        self.log.log(&format!(
            "modules: service phase done: started={} failed={}",
            svc.scripts_run, svc.scripts_failed
        ));
    }

    /// Wait for a stable boot, then reset rescue's boot counter.
    fn watch_boot_ok(&self) {
        let log = |m: &str| self.log.log(m);
        if DEBUG_FORCE_FAIL_BOOT {
            log("DEBUG(SOV_DEBUG_FORCE_FAIL): boot-ok reset suppressed; this boot counts as FAILED (bootloop-guard trip test)");
            return;
        }
        let completed = || -> Option<bool> {
            let out = Command::new("/system/bin/getprop")
                .arg("sys.boot_completed")
                .stdin(Stdio::null())
                .output()
                .ok()?;
            if !out.status.success() {
                return None;
            }
            Some(String::from_utf8_lossy(&out.stdout).trim() == "1")
        };
        let ss = || rescue::find_pid_by_cmdline(Path::new(rescue::PROC_DIR), "system_server");
        let sleep = |d: Duration| std::thread::sleep(d);
        let w = rescue::BootWatch {
            completed: &completed,
            system_server: &ss,
            sleep: &sleep,
            poll: rescue::BOOT_WAIT_POLL,
            window: rescue::STABILITY_WINDOW,
            max_wait: rescue::BOOT_WAIT_MAX,
        };
        rescue::watch_boot_ok(&self.rescue_dir, &w, &log);
    }

    // -------------------------------------------------------------------
    // Stage 3: the exec verb — the su server.
    // -------------------------------------------------------------------

    /// Handle one `exec` request on an authenticated connection. The
    /// command frame has already been read by the caller; exactly one
    /// more frame follows it on the wire — the stdin payload — and we
    /// read it before anything else, so an error reply never races
    /// unread client bytes on a closing socket.
    fn handle_exec(&self, stream: &mut UnixStream, cmd: &str, cred: &PeerCred, class: PeerClass) {
        // From here the 120 s exec budget governs, not the 5 s verb
        // timeout: the stdin read gets that budget, and streaming runs
        // against the deadline in run_exec.
        let _ = stream.set_write_timeout(None);
        let _ = stream.set_read_timeout(Some(EXEC_TIMEOUT));
        let stdin_payload = match read_frame(stream, MAX_STDIN_FRAME) {
            Ok(p) => p,
            Err(_) => {
                let _ = write_frame(stream, b"err exec-bad-request");
                self.log.log(&format!(
                    "exec uid={} pid={} result=bad-stdin-frame",
                    cred.uid, cred.pid
                ));
                return;
            }
        };
        let _ = stream.set_read_timeout(None);

        if self.is_hard_degraded() {
            // Stage 2 (root off): rescue-only. No peer execs — not even root
            // or the adb shell. Root returns only when the user re-enables it
            // (rescue-clear), the one path out of a bootloop the guard caught.
            let _ = write_frame(stream, b"err rescue-only");
            self.log.log(&format!(
                "exec uid={} pid={} result=rescue-only (root disabled; bootloop Stage 2)",
                cred.uid, cred.pid
            ));
            return;
        }
        if self.is_degraded() && !exec_allowed_in_degraded(class) {
            let _ = write_frame(stream, b"err degraded-mode");
            self.log.log(&format!(
                "exec uid={} pid={} result=degraded",
                cred.uid, cred.pid
            ));
            return;
        }

        let arg = cmd
            .splitn(2, char::is_whitespace)
            .nth(1)
            .unwrap_or("")
            .trim();
        let req = match parse_exec_request(arg).and_then(validate_exec_request) {
            Ok(r) => r,
            Err(()) => {
                let _ = write_frame(stream, b"err exec-bad-request");
                self.log.log(&format!(
                    "exec uid={} pid={} result=bad-request",
                    cred.uid, cred.pid
                ));
                return;
            }
        };
        // Stage 3.5: only a well-formed stranger request reaches
        // the prompt — a malformed one was answered above and
        // never parks (the owner is never asked to judge garbage).
        if class == PeerClass::Stranger {
            self.exec_via_prompt(stream, &req, &stdin_payload, cred);
            return;
        }
        self.run_exec(stream, &req, &stdin_payload, cred);
    }

    /// The Grants door prompt path (Stage 3.5, design §3): park
    /// a stranger's well-formed exec and hold its connection —
    /// no frame owed in either direction — until the owner's
    /// verdict arrives, PROMPT_TIMEOUT elapses, or the client
    /// goes away (the v0.8.2 reap: a dead request no longer
    /// holds the per-uid slot hostage for the full minute).
    /// Every outcome
    /// is written to the decision history before it takes effect,
    /// and a denial (given or timed out) is byte-identical to
    /// the refusal a stranger saw before the door existed.
    fn exec_via_prompt(
        &self,
        stream: &mut UnixStream,
        req: &ExecRequest,
        stdin_payload: &[u8],
        cred: &PeerCred,
    ) {
        let packages = packages_for_uid(cred.uid).unwrap_or_default();
        let parked = match self.park_request(cred, req, packages) {
            Ok(p) => p,
            Err(()) => {
                // One parked request per uid (design §3 step 8):
                // no queue, no stacked prompts, no shared verdicts.
                let _ = write_frame(stream, b"err prompt-pending");
                self.log.log(&format!(
                    "grant prompt refused (already pending): uid={} pid={}",
                    cred.uid, cred.pid
                ));
                return;
            }
        };
        let argv_joined: String = req.argv.join(" ").chars().take(200).collect();
        self.log.log(&format!(
            "grant prompt parked: id={} uid={} pid={} packages={} argv=\"{}\"",
            parked.id,
            cred.uid,
            cred.pid,
            if parked.packages.is_empty() {
                "-".to_string()
            } else {
                parked.packages.join(",")
            },
            argv_joined
        ));
        wake_grant_app(parked.id, self.log.path.clone());
        // The hold (design §3 step 3): with no frame owed in
        // either direction until the verdict, the connection's
        // timeouts come off entirely; run_exec manages its own
        // deadline if the request is allowed through.
        let _ = stream.set_read_timeout(None);
        let _ = stream.set_write_timeout(None);
        // v0.8.2: watch the client while parked - if its su
        // dies mid-question the request is reaped at once
        // instead of holding the per-uid slot for the full
        // timeout and bouncing the app's own retries.
        let outcome = parked.wait_verdict_watching(PROMPT_TIMEOUT, stream);
        // The liveness probe leaves the socket nonblocking;
        // the frames below are written in blocking mode.
        let _ = stream.set_nonblocking(false);
        let verdict = match outcome {
            WaitOutcome::Verdict(v) => Some(v),
            WaitOutcome::Timeout => None,
            WaitOutcome::ClientGone => {
                self.unpark(parked.id);
                self.record_decision(
                    cred.uid,
                    &parked.packages.first().cloned().unwrap_or_default(),
                    &req.argv,
                    grants::VERDICT_CLIENT_GONE,
                );
                self.log.log(&format!(
                    "grant verdict: id={} uid={} verdict=client-gone (parked request reaped)",
                    parked.id, cred.uid
                ));
                return;
            }
        };
        self.unpark(parked.id);
        let package = parked.packages.first().cloned().unwrap_or_default();
        match verdict {
            Some(GrantVerdict::Once) => {
                self.record_decision(cred.uid, &package, &req.argv, grants::VERDICT_ALLOW_ONCE);
                self.log.log(&format!(
                    "grant verdict: id={} uid={} verdict=allow-once",
                    parked.id, cred.uid
                ));
                self.run_exec(stream, req, stdin_payload, cred);
            }
            Some(GrantVerdict::Always) => {
                self.add_grant(cred.uid, parked.packages.clone());
                self.record_decision(cred.uid, &package, &req.argv, grants::VERDICT_ALWAYS);
                self.log.log(&format!(
                    "grant verdict: id={} uid={} verdict=always",
                    parked.id, cred.uid
                ));
                self.run_exec(stream, req, stdin_payload, cred);
            }
            Some(GrantVerdict::Deny) => {
                self.record_decision(cred.uid, &package, &req.argv, grants::VERDICT_DENY);
                self.log.log(&format!(
                    "grant verdict: id={} uid={} verdict=deny",
                    parked.id, cred.uid
                ));
                let _ = write_frame(stream, b"err root-or-shell-only");
            }
            None => {
                self.record_decision(cred.uid, &package, &req.argv, grants::VERDICT_TIMEOUT);
                self.log.log(&format!(
                    "grant verdict: id={} uid={} verdict=timeout (silence = deny)",
                    parked.id, cred.uid
                ));
                let _ = write_frame(stream, b"err root-or-shell-only");
            }
        }
    }

    /// Spawn the requested command as root and stream its stdio back:
    /// `out <base64>` / `err <base64>` frames, then exactly one terminal
    /// frame — `exit <code>`, `exit signal <signo>`, or `exit timeout`
    /// (the child is killed at the 120 s deadline). Every run ends in
    /// exactly one audit-log line carrying the outcome.
    fn run_exec(
        &self,
        stream: &mut UnixStream,
        req: &ExecRequest,
        stdin_payload: &[u8],
        cred: &PeerCred,
    ) {
        let argv_joined: String = req.argv.join(" ").chars().take(200).collect();
        let mut command = Command::new(&req.argv[0]);
        command
            .args(&req.argv[1..])
            .current_dir(req.cwd.as_deref().unwrap_or("/"))
            .env_clear()
            .env(
                "PATH",
                "/product/bin:/apex/com.android.runtime/bin:/system/bin:/system/xbin:/vendor/bin",
            )
            .env("HOME", "/")
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        for (k, v) in &req.env {
            command.env(k, v);
        }
        let mut child = match command.spawn() {
            Ok(c) => c,
            Err(e) => {
                let _ = write_frame(stream, b"err exec-spawn-failed");
                self.log.log(&format!(
                    "exec uid={} pid={} argv=\"{}\" result=spawn-failed ({})",
                    cred.uid, cred.pid, argv_joined, e
                ));
                return;
            }
        };

        // stdin pump: deliver the one payload, then EOF.
        let mut child_stdin = child.stdin.take();
        let payload = stdin_payload.to_vec();
        let stdin_thread = std::thread::spawn(move || {
            if let Some(mut si) = child_stdin.take() {
                let _ = si.write_all(&payload);
                let _ = si.flush();
            }
        });

        // stdout/stderr pumps: tagged chunks over one channel, so this
        // handler thread stays the only writer on the socket and frames
        // can never interleave. The pump threads are deliberately not
        // joined: a grandchild that inherits a pipe could otherwise pin
        // this handler past the deadline; a stuck pump ends when the
        // pipe finally closes.
        let (tx, rx) = mpsc::channel::<(bool, Vec<u8>)>();
        for is_err in [false, true] {
            let pipe: Option<Box<dyn Read + Send>> = if is_err {
                child
                    .stderr
                    .take()
                    .map(|p| Box::new(p) as Box<dyn Read + Send>)
            } else {
                child
                    .stdout
                    .take()
                    .map(|p| Box::new(p) as Box<dyn Read + Send>)
            };
            if let Some(mut pipe) = pipe {
                let tx = tx.clone();
                std::thread::spawn(move || {
                    let mut buf = [0u8; 8192];
                    loop {
                        match pipe.read(&mut buf) {
                            Ok(0) => break,
                            Ok(n) => {
                                if tx.send((is_err, buf[..n].to_vec())).is_err() {
                                    break;
                                }
                            }
                            Err(_) => break,
                        }
                    }
                });
            }
        }
        drop(tx);

        let deadline = Instant::now() + EXEC_TIMEOUT;
        let mut status: Option<std::process::ExitStatus> = None;
        let mut timed_out = false;
        let mut chan_open = true;
        let mut client_gone = false;
        loop {
            if status.is_none() {
                match child.try_wait() {
                    Ok(s) => status = s,
                    Err(_) => break,
                }
            }
            if status.is_some() && !chan_open {
                break;
            }
            if Instant::now() >= deadline {
                if status.is_none() {
                    let _ = child.kill();
                    timed_out = true;
                    status = child.wait().ok();
                }
                while let Ok((is_err, chunk)) = rx.try_recv() {
                    if send_chunk(stream, is_err, &chunk).is_err() {
                        client_gone = true;
                        break;
                    }
                }
                break;
            }
            match rx.recv_timeout(Duration::from_millis(50)) {
                Ok((is_err, chunk)) => {
                    if send_chunk(stream, is_err, &chunk).is_err() {
                        client_gone = true;
                        let _ = child.kill();
                        status = child.wait().ok();
                        break;
                    }
                }
                Err(mpsc::RecvTimeoutError::Timeout) => {}
                Err(mpsc::RecvTimeoutError::Disconnected) => {
                    chan_open = false;
                    if status.is_some() {
                        break;
                    }
                }
            }
        }
        let _ = stdin_thread.join();

        use std::os::unix::process::ExitStatusExt as _;
        let (frame, outcome) = if timed_out {
            ("exit timeout".to_string(), "timeout".to_string())
        } else {
            match status {
                Some(s) => match (s.code(), s.signal()) {
                    (Some(code), _) => (format!("exit {}", code), format!("exit {}", code)),
                    (None, Some(sig)) => {
                        (format!("exit signal {}", sig), format!("signal {}", sig))
                    }
                    _ => ("exit signal".to_string(), "signal".to_string()),
                },
                None => ("exit signal".to_string(), "signal".to_string()),
            }
        };
        if !client_gone {
            let _ = write_frame(stream, frame.as_bytes());
        }
        self.log.log(&format!(
            "exec uid={} pid={} argv=\"{}\" result={}",
            cred.uid, cred.pid, argv_joined, outcome
        ));
    }

    /// Classify a connection's peer (Stage 3.5's three-way
    /// gate). Root and shell pass on credentials alone. Any
    /// other uid triggers the fresh app resolution (Stage 3.3 —
    /// per connection, never cached, logged as it always was);
    /// failing that match, the grant store decides between a
    /// granted admission — which stamps the grant's use counters
    /// and persists them on the spot — and stranger.
    fn classify_peer(&self, cred: &PeerCred) -> PeerClass {
        if cred.uid == 0 {
            return PeerClass::Root;
        }
        if cred.uid == SHELL_UID {
            return PeerClass::Shell;
        }
        let resolved = sovereign_app_uid();
        match resolved {
            Some(u) => self.log.log(&format!("app-uid resolved={}", u)),
            None => self.log.log("app-uid unresolved"),
        }
        if resolved == Some(cred.uid) {
            return PeerClass::App;
        }
        // Stage 3.6: the side-by-side beta/debug build is a distinct
        // package/uid; trust it as the App peer too so it can manage
        // modules during development. Resolved fresh, same as the
        // public app. (Drop this call to harden a production daemon.)
        if sovereign_beta_app_uid() == Some(cred.uid) {
            self.log
                .log(&format!("app-uid (beta) matched uid={}", cred.uid));
            return PeerClass::App;
        }
        let granted = {
            let mut store = self.grants.lock().unwrap();
            if store.touch(cred.uid, now_secs()) {
                if let Err(e) = grants::save_store(&self.state_dir, &store) {
                    self.log
                        .log(&format!("grants save after admission touch failed: {}", e));
                }
                true
            } else {
                false
            }
        };
        if granted {
            self.log.log(&format!(
                "grant admission: uid={} pid={}",
                cred.uid, cred.pid
            ));
            PeerClass::Granted
        } else {
            PeerClass::Stranger
        }
    }

    /// Startup grant store load (Stage 3.5): read grants.json,
    /// fail closed on corruption (load_store already renamed the
    /// bad file aside), then prune grants whose app is gone.
    /// Called once from main; tests seed the store field
    /// directly instead.
    fn init_grants(&self) {
        match grants::load_store(&self.state_dir, now_secs()) {
            grants::LoadResult::Missing(store) => {
                *self.grants.lock().unwrap() = store;
            }
            grants::LoadResult::Loaded(store) => {
                self.log.log(&format!(
                    "grants loaded: {} grants, {} history entries",
                    store.grants.len(),
                    store.history.len()
                ));
                *self.grants.lock().unwrap() = store;
            }
            grants::LoadResult::CorruptRenamed(name) => {
                self.log.log(&format!(
                    "grants store corrupt; renamed to {}; starting with an empty grant list",
                    name
                ));
            }
        }
        let pruned = {
            let mut store = self.grants.lock().unwrap();
            grants::prune_unresolvable(&mut store, &packages_for_uid)
        };
        if !pruned.is_empty() {
            for uid in &pruned {
                self.log.log(&format!(
                    "grant pruned: uid={} (no package resolves to it)",
                    uid
                ));
            }
            let store = self.grants.lock().unwrap();
            if let Err(e) = grants::save_store(&self.state_dir, &store) {
                self.log.log(&format!("grants save after prune failed: {}", e));
            }
        }
    }

    /// Register a stranger's exec as parked. At most one parked
    /// request per uid: Err(()) when this uid already has one.
    fn park_request(
        &self,
        cred: &PeerCred,
        req: &ExecRequest,
        packages: Vec<String>,
    ) -> Result<std::sync::Arc<ParkedRequest>, ()> {
        let mut map = self.parked.lock().unwrap();
        if map.values().any(|p| p.uid == cred.uid) {
            return Err(());
        }
        let id = self.next_grant_request.fetch_add(1, Ordering::SeqCst);
        let parked = std::sync::Arc::new(ParkedRequest {
            id,
            uid: cred.uid,
            pid: cred.pid,
            packages,
            argv: req.argv.clone(),
            cwd: req.cwd.clone(),
            parked_at: Instant::now(),
            verdict: std::sync::Mutex::new(None),
            verdict_cv: std::sync::Condvar::new(),
        });
        map.insert(id, parked.clone());
        Ok(parked)
    }

    fn unpark(&self, id: u64) {
        self.parked.lock().unwrap().remove(&id);
    }

    fn find_parked(&self, id: u64) -> Option<std::sync::Arc<ParkedRequest>> {
        self.parked.lock().unwrap().get(&id).cloned()
    }

    fn parked_for_uid(&self, uid: u32) -> Option<std::sync::Arc<ParkedRequest>> {
        self.parked
            .lock()
            .unwrap()
            .values()
            .find(|p| p.uid == uid)
            .cloned()
    }

    /// Persist (or refresh) a standing grant from an "Always"
    /// verdict.
    fn add_grant(&self, uid: u32, packages: Vec<String>) {
        let mut store = self.grants.lock().unwrap();
        store.add_grant(uid, packages, now_secs());
        if let Err(e) = grants::save_store(&self.state_dir, &store) {
            self.log.log(&format!("grants save after add failed: {}", e));
        }
    }

    /// Append one prompt outcome to the decision history and
    /// persist it — the audit trail is a feature, so a decision
    /// that cannot be recorded is at least logged loudly.
    fn record_decision(&self, uid: u32, package: &str, argv: &[String], verdict: &str) {
        let mut store = self.grants.lock().unwrap();
        store.push_history(grants::HistoryEntry {
            ts: now_secs(),
            uid,
            package: package.to_string(),
            argv: argv.to_vec(),
            verdict: verdict.to_string(),
        });
        if let Err(e) = grants::save_store(&self.state_dir, &store) {
            self.log
                .log(&format!("grants save after decision failed: {}", e));
        }
    }

    /// The five Grants door verbs (Stage 3.5, design §4). The
    /// caller (handle_client) has already established that the
    /// peer is root or the Sovereign app — the only two peers
    /// that may see parked requests, deliver verdicts, or read
    /// and revoke grants. Replies follow the wire conventions:
    /// `ok ...` on success, `err <token>` otherwise; an unknown
    /// or expired verdict id is `err no-such-request`.
    fn handle_grant_command(&self, cmd: &str) -> String {
        let mut parts = cmd.splitn(2, char::is_whitespace);
        let verb = parts.next().unwrap_or("");
        let arg = parts.next().unwrap_or("").trim();
        match verb {
            "grant-pending" => {
                let mut list: Vec<std::sync::Arc<ParkedRequest>> =
                    self.parked.lock().unwrap().values().cloned().collect();
                list.sort_by_key(|p| p.id); // oldest first
                let summaries: Vec<json::Json> = list.iter().map(|p| p.summary_json()).collect();
                format!("ok {}", json::Json::Array(summaries).to_compact_string())
            }
            "grant-verdict" => {
                let toks: Vec<&str> = arg.split_whitespace().collect();
                if toks.len() != 2 {
                    return "err invalid-args".to_string();
                }
                let id: u64 = match toks[0].parse() {
                    Ok(v) => v,
                    Err(_) => return "err invalid-args".to_string(),
                };
                let verdict = match toks[1] {
                    "once" => GrantVerdict::Once,
                    "always" => GrantVerdict::Always,
                    "deny" => GrantVerdict::Deny,
                    _ => return "err invalid-args".to_string(),
                };
                match self.find_parked(id) {
                    Some(p) => {
                        p.deliver(verdict);
                        self.log.log(&format!(
                            "grant verdict received: id={} uid={} verdict={}",
                            id, p.uid, toks[1]
                        ));
                        format!("ok verdict={} id={}", toks[1], id)
                    }
                    None => "err no-such-request".to_string(),
                }
            }
            "grants-list" => {
                let store = self.grants.lock().unwrap();
                format!("ok {}", grants::grants_to_json(&store).to_compact_string())
            }
            "grants-history" => {
                let store = self.grants.lock().unwrap();
                format!(
                    "ok {}",
                    grants::history_array_to_json(&store).to_compact_string()
                )
            }
            "grants-revoke" => {
                let uid: u32 = match arg.parse() {
                    Ok(v) => v,
                    Err(_) => return "err invalid-args".to_string(),
                };
                let existed = {
                    let mut store = self.grants.lock().unwrap();
                    let had = store.revoke(uid);
                    if had {
                        if let Err(e) = grants::save_store(&self.state_dir, &store) {
                            self.log
                                .log(&format!("grants save after revoke failed: {}", e));
                        }
                    }
                    had
                };
                // A parked request from this uid denies with the
                // revocation: no standing key, no pending question.
                if let Some(p) = self.parked_for_uid(uid) {
                    p.deliver(GrantVerdict::Deny);
                }
                self.log.log(&format!(
                    "grants revoke: uid={} existed={}",
                    uid, existed as u8
                ));
                format!("ok revoked={}", existed as u8)
            }
            _ => "err unknown-command".to_string(),
        }
    }

    fn handle_client(&self, mut stream: UnixStream) {
        let _ = stream.set_read_timeout(Some(IO_TIMEOUT));
        let _ = stream.set_write_timeout(Some(IO_TIMEOUT));
        let _ = stream.set_nonblocking(false);

        let cred = match peer_cred(&stream) {
            Ok(c) => c,
            Err(e) => {
                self.log.log(&format!("connection rejected: no peer creds ({})", e));
                return;
            }
        };
        // Stage 3.5: classification no longer refuses strangers
        // on the spot — a stranger proceeds through the same
        // auth as everyone else, and only its exec (dispatched
        // below) parks for a verdict; every other verb keeps the
        // v0.5.4 refusal, byte-identical.
        let class = self.classify_peer(&cred);

        // Challenge–response: nonce out, HMAC(token, nonce) back (§3 layer 3).
        let nonce = match random_bytes(16) {
            Ok(n) => n,
            Err(_) => return,
        };
        if write_frame(&mut stream, format!("nonce {}", hex_encode(&nonce)).as_bytes()).is_err() {
            return;
        }
        let auth_frame = match read_frame(&mut stream, MAX_AUTH_FRAME) {
            Ok(f) => f,
            Err(_) => return,
        };
        let auth_text = String::from_utf8_lossy(&auth_frame).to_string();
        let provided = auth_text.strip_prefix("auth ").map(str::trim).unwrap_or("");
        let expected = hex_encode(&hmac_sha256(&self.token_key, &nonce));
        if provided.is_empty() || !ct_eq(provided.as_bytes(), expected.as_bytes()) {
            self.log.log(&format!(
                "auth FAILED for pid={} uid={}",
                cred.pid, cred.uid
            ));
            let _ = write_frame(&mut stream, b"err auth-failed");
            return;
        }
        self.log.log(&format!(
            "auth ok pid={} uid={}",
            cred.pid, cred.uid
        ));

        let cmd_frame = match read_frame(&mut stream, MAX_CMD_FRAME) {
            Ok(f) => f,
            Err(_) => return,
        };
        let cmd = String::from_utf8_lossy(&cmd_frame).trim().to_string();
        let verb = cmd.split_whitespace().next().unwrap_or("").to_string();
        self.log.log(&format!("cmd verb={} pid={}", verb, cred.pid));
        if verb == "exec" {
            self.handle_exec(&mut stream, &cmd, &cred, class);
            return;
        }
        if verb == "stage-file-chunk" {
            self.handle_stage_file_chunk(&mut stream, &cmd, class);
            return;
        }
        // A stranger's one door is exec; every other verb is the
        // refusal it has always seen, and it never reaches the
        // grant dispatch below.
        if class == PeerClass::Stranger {
            self.log.log(&format!(
                "connection denied: uid={} pid={} (root-or-shell-only)",
                cred.uid, cred.pid
            ));
            let _ = write_frame(&mut stream, b"err root-or-shell-only");
            return;
        }
        // The Grants door verbs (Stage 3.5): root and the app
        // peer only. Shell and granted peers are admitted for
        // ping/exec and nothing more — for them these verbs are
        // forbidden like any other non-root verb.
        if is_grant_verb(&verb) {
            if class == PeerClass::Root || class == PeerClass::App {
                let response = self.handle_grant_command(&cmd);
                let _ = write_frame(&mut stream, response.as_bytes());
            } else {
                self.log.log(&format!(
                    "forbidden verb={} uid={} pid={}",
                    verb, cred.uid, cred.pid
                ));
                let _ = write_frame(&mut stream, b"err forbidden");
            }
            return;
        }
        // Non-root peers live in a small verb world: ping + status
        // (read-only proof of life) and exec (the su server, dispatched
        // above) for every admitted class, plus the module/rescue verbs
        // for the app peer — the module store and bootloop recovery are
        // the app's own surface. Root keeps the full verb set.
        if cred.uid != 0 && !command_verb_allowed(&verb, class) {
            self.log.log(&format!(
                "forbidden verb={} uid={} pid={}",
                verb, cred.uid, cred.pid
            ));
            let _ = write_frame(&mut stream, b"err forbidden");
            return;
        }
        let (response, keep_running) = self.handle_command(&cmd);
        let _ = write_frame(&mut stream, response.as_bytes());
        if !keep_running {
            SHUTDOWN.store(true, Ordering::SeqCst);
        }
    }
}

// ---------------------------------------------------------------------------
// Stage 3 exec: request shape, parsing, validation, chunk framing
// ---------------------------------------------------------------------------

/// One exec request, already decoded from JSON. `argv` is data — it is
/// never joined into a string for a shell to re-parse; the daemon hands
/// it to execvp via std::process::Command.
struct ExecRequest {
    argv: Vec<String>,
    cwd: Option<String>,
    env: Vec<(String, String)>,
}

/// Structural validation of the `exec <json>` argument: argv must be a
/// non-empty array of strings with a non-empty argv[0]; cwd, if present,
/// must be a string; env, if present, must be an object of string ->
/// string. Anything else is `err exec-bad-request` on the wire.
fn parse_exec_request(text: &str) -> Result<ExecRequest, ()> {
    let root = json::Json::parse(text).map_err(|_| ())?;
    let argv_json = root.get("argv").ok_or(())?.as_array().ok_or(())?;
    if argv_json.is_empty() || argv_json.len() > 512 {
        return Err(());
    }
    let mut argv = Vec::with_capacity(argv_json.len());
    for a in argv_json {
        argv.push(a.as_str().ok_or(())?.to_string());
    }
    if argv[0].is_empty() {
        return Err(());
    }
    let cwd = match root.get("cwd") {
        None => None,
        Some(c) => Some(c.as_str().ok_or(())?.to_string()),
    };
    let mut env = Vec::new();
    if let Some(e) = root.get("env") {
        for (k, v) in e.as_object().ok_or(())? {
            if k.is_empty() {
                return Err(());
            }
            env.push((k.clone(), v.as_str().ok_or(())?.to_string()));
        }
    }
    Ok(ExecRequest { argv, cwd, env })
}

/// Filesystem validation: a named cwd must exist and be a directory.
fn validate_exec_request(req: ExecRequest) -> Result<ExecRequest, ()> {
    if let Some(cwd) = &req.cwd {
        let md = fs::metadata(cwd).map_err(|_| ())?;
        if !md.is_dir() {
            return Err(());
        }
    }
    Ok(req)
}

/// One streamed stdio frame: `out <base64>` or `err <base64>`.
fn send_chunk(stream: &mut UnixStream, is_err: bool, chunk: &[u8]) -> io::Result<()> {
    let tag: &[u8] = if is_err { b"err " } else { b"out " };
    let mut payload = Vec::with_capacity(tag.len() + (chunk.len() + 2) / 3 * 4);
    payload.extend_from_slice(tag);
    payload.extend_from_slice(b64::encode(chunk).as_bytes());
    write_frame(stream, &payload)
}

// ---------------------------------------------------------------------------
// Startup
// ---------------------------------------------------------------------------

struct Args {
    socket_name: String,
    token_file: PathBuf,
    state_dir: PathBuf,
    /// Rescue's primary state dir (v0.9.0); the fallback is always
    /// <state-dir>/rescue.
    rescue_dir: PathBuf,
    /// One-shot mode for init's post-fs-data hook (v0.9.0).
    post_fs_data: bool,
}

impl Args {
    fn rescue_dirs(&self) -> rescue::RescueDirs {
        rescue::RescueDirs {
            primary: self.rescue_dir.clone(),
            fallback: self.state_dir.join("rescue"),
        }
    }
}

fn parse_args() -> Result<Args, String> {
    let mut args = Args {
        socket_name: "sovereignd".to_string(),
        token_file: PathBuf::from(DEFAULT_STATE_DIR).join("token"),
        state_dir: PathBuf::from(DEFAULT_STATE_DIR),
        rescue_dir: PathBuf::from(rescue::PRIMARY_DIR),
        post_fs_data: false,
    };
    let argv: Vec<String> = std::env::args().skip(1).collect();
    let mut i = 0;
    while i < argv.len() {
        match argv[i].as_str() {
            "--socket" => {
                i += 1;
                args.socket_name = argv.get(i).ok_or("--socket needs a name")?.clone();
            }
            "--token-file" => {
                i += 1;
                args.token_file = PathBuf::from(argv.get(i).ok_or("--token-file needs a path")?);
            }
            "--state-dir" => {
                i += 1;
                args.state_dir = PathBuf::from(argv.get(i).ok_or("--state-dir needs a path")?);
            }
            "--rescue-dir" => {
                i += 1;
                args.rescue_dir = PathBuf::from(argv.get(i).ok_or("--rescue-dir needs a path")?);
            }
            "--post-fs-data" => args.post_fs_data = true,
            "--version" => {
                println!("sovereignd {} protocol {}", env!("CARGO_PKG_VERSION"), PROTOCOL_VERSION);
                std::process::exit(0);
            }
            "--help" => {
                println!("usage: sovereignd [--socket NAME] [--token-file PATH] [--state-dir PATH] [--rescue-dir PATH]");
                println!("       sovereignd --post-fs-data [--state-dir PATH] [--rescue-dir PATH]");
                std::process::exit(0);
            }
            other => return Err(format!("unknown argument: {}", other)),
        }
        i += 1;
    }
    Ok(args)
}

fn log_phase1_report(log: &Logger, report: &modules::BootReport) {
    log.log(&format!(
        "modules: post-fs-data phase done: activated={} removed={} disabled_skip={} degraded_skip={} mounts_ok={} mounts_failed={} mounts_new_skip={} props_set={} props_failed={} scripts={} scripts_failed={} timed_out={} budget_skip={}",
        report.activated,
        report.removed,
        report.skipped_disabled,
        report.skipped_degraded,
        report.mounts_ok,
        report.mounts_failed,
        report.mounts_skipped_new,
        report.props_set,
        report.props_failed,
        report.scripts_run,
        report.scripts_failed,
        report.scripts_timed_out,
        report.scripts_skipped_budget
    ));
}

/// The rescue check, sampled the same way in both hostings.
fn rescue_begin(ctx: &rescue::Ctx) -> rescue::PreModules {
    let vol = rescue::volume_down_held(
        Path::new(rescue::INPUT_DIR),
        rescue::VOLKEY_WINDOW,
        rescue::VOLKEY_POLL,
    );
    rescue::begin_post_fs_data(ctx, vol, now_secs(), Path::new(rescue::BOOT_ID_PATH))
}

/// `sovereignd --post-fs-data` (v0.9.0): init execs this at
/// post-fs-data and WAITS for it, so it must always end, and always
/// with exit 0 — a failure here must never be what stops boot. No
/// socket, no token, no pidfile: rescue check, then module phase 1
/// under the stage budget, then exit.
fn post_fs_data_main(args: &Args) -> ! {
    let _ = fs::create_dir_all(&args.state_dir);
    let _ = fs::set_permissions(&args.state_dir, fs::Permissions::from_mode(0o700));
    let log = Logger { path: args.state_dir.join("daemon.log") };
    let started = Instant::now();
    log.log(&format!("post-fs-data step starting (sovereignd {})", env!("CARGO_PKG_VERSION")));
    let dirs = args.rescue_dirs();
    let logf = |m: &str| log.log(m);
    let dir = dirs.select(&logf);
    let ctx = rescue::Ctx {
        dirs: &dirs,
        dir: &dir,
        engine_root: &args.state_dir,
        pstore: Some(Path::new(rescue::PSTORE_CONSOLE)),
        log: &logf,
    };
    let pre = rescue_begin(&ctx);
    let mut ledger = match modules::load_ledger(&args.state_dir, now_secs()) {
        modules::LedgerLoad::Missing(l) | modules::LedgerLoad::Loaded(l) => l,
        modules::LedgerLoad::CorruptRenamed(name) => {
            log.log(&format!("modules ledger corrupt; renamed to {}; the daemon re-adopts trees", name));
            modules::Ledger::default()
        }
    };
    let report = rescue::run_post_fs_data_modules(
        &ctx,
        &mut ledger,
        pre.run_modules,
        now_secs(),
        &modules::SystemBootExec,
        rescue::StageBudget::post_fs_data(started),
        &Instant::now,
    );
    log_phase1_report(&log, &report);
    log.log(&format!(
        "post-fs-data step done in {} ms",
        started.elapsed().as_millis()
    ));
    std::process::exit(0);
}

/// Claim the single-instance pidfile. Returns false if a live sovereignd
/// already owns it (§2: prove the PID is really the daemon before trusting).
fn claim_pidfile(pid_path: &Path) -> io::Result<bool> {
    for _ in 0..2 {
        match OpenOptions::new().write(true).create_new(true).open(pid_path) {
            Ok(mut f) => {
                let _ = writeln!(f, "{}", std::process::id());
                return Ok(true);
            }
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
                let owner: i32 = read_file_trimmed(pid_path)
                    .and_then(|s| s.parse().ok())
                    .unwrap_or(-1);
                let comm = if owner > 0 {
                    fs::read_to_string(format!("/proc/{}/comm", owner)).unwrap_or_default()
                } else {
                    String::new()
                };
                if comm.trim_start().starts_with("sovereignd") {
                    return Ok(false); // a live daemon owns it
                }
                // Stale: previous daemon died without cleanup. Take over.
                let _ = fs::remove_file(pid_path);
            }
            Err(e) => return Err(e),
        }
    }
    Ok(false)
}

/// The temp sibling used for an atomic shim install:
/// `<dir>/.<name>.installing` (for the destination /data/local/tmp/su
/// that is /data/local/tmp/.su.installing).
fn shim_temp_path(dst: &Path) -> PathBuf {
    let name = dst
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_else(|| "su".to_string());
    dst.with_file_name(format!(".{}.installing", name))
}

/// Copy `src` onto `dst` atomically: read the source, write a temp
/// sibling, chmod 0755, rename over the destination. The temp file is
/// removed again if any step fails. Returns the number of bytes copied.
fn install_shim(src: &Path, dst: &Path) -> io::Result<u64> {
    let tmp = shim_temp_path(dst);
    let result = (|| -> io::Result<u64> {
        let bytes = fs::read(src)?;
        fs::write(&tmp, &bytes)?;
        fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755))?;
        fs::rename(&tmp, dst)?;
        Ok(bytes.len() as u64)
    })();
    if result.is_err() {
        let _ = fs::remove_file(&tmp);
    }
    result
}

/// Startup shim install (Stage 3.1): up to 3 attempts, retrying only
/// on ENOENT (the destination directory may not exist yet while /data
/// is still coming up), 2 s between attempts, one log line per attempt.
/// Runs on a side thread; failure is never fatal to serving. The final
/// outcome is recorded in daemon state (Stage 3.2) so the `status`
/// verb can report it.
fn install_shim_with_retries(log: &Logger, dst: &str) -> ShimInstall {
    for attempt in 1..=3 {
        let src = SHIM_SRCS
            .iter()
            .copied()
            .find(|p| Path::new(p).exists())
            .unwrap_or(SHIM_SRCS[0]);
        match install_shim(Path::new(src), Path::new(dst)) {
            Ok(n) => {
                log.log(&format!(
                    "shim install: {} -> {} ({} bytes, attempt {})",
                    src, dst, n, attempt
                ));
                return ShimInstall::Installed(n);
            }
            Err(e) => {
                log.log(&format!(
                    "shim install attempt {} ({}): failed: {}",
                    attempt, dst, e
                ));
                if e.kind() != io::ErrorKind::NotFound || attempt == 3 {
                    return ShimInstall::Failed(e.to_string());
                }
                std::thread::sleep(Duration::from_secs(2));
            }
        }
    }
    unreachable!()
}

fn install_shim_at_startup(daemon: &Daemon) {
    let primary = install_shim_with_retries(&daemon.log, SHIM_DST);
    *daemon.shim_install.lock().unwrap() = primary;
    let local = install_shim_with_retries(&daemon.log, SHIM_DST_LOCAL);
    *daemon.shim_install_local.lock().unwrap() = local;
}

fn main() {
    // Files we create (socket, logs, token-adjacent state) start private (§5).
    unsafe {
        libc::umask(0o077);
        libc::signal(libc::SIGTERM, on_signal as libc::sighandler_t);
        libc::signal(libc::SIGINT, on_signal as libc::sighandler_t);
    }

    let args = match parse_args() {
        Ok(a) => a,
        Err(e) => {
            eprintln!("sovereignd: {}", e);
            std::process::exit(64);
        }
    };
    if args.post_fs_data {
        post_fs_data_main(&args);
    }

    if let Err(e) = fs::create_dir_all(&args.state_dir) {
        eprintln!("sovereignd: cannot create state dir: {}", e);
        std::process::exit(1);
    }
    let _ = fs::set_permissions(&args.state_dir, fs::Permissions::from_mode(0o700));

    let log = Logger { path: args.state_dir.join("daemon.log") };

    let pid_path = args.state_dir.join("sovereignd.pid");
    match claim_pidfile(&pid_path) {
        Ok(true) => {}
        Ok(false) => {
            log.log("another sovereignd instance is already running; exiting");
            std::process::exit(2);
        }
        Err(e) => {
            eprintln!("sovereignd: pidfile: {}", e);
            std::process::exit(1);
        }
    }

    // Token: generated on-device by the Core module's service.sh; the daemon
    // never invents one. Hex text on disk, >=128 bits of entropy required.
    let token_hex = match read_file_trimmed(&args.token_file) {
        Some(t) => t,
        None => {
            log.log("token file missing; refusing to start unauthenticated");
            let _ = fs::remove_file(&pid_path);
            std::process::exit(3);
        }
    };
    let token_key = match hex_decode(&token_hex) {
        Some(k) if k.len() >= 16 => k,
        _ => {
            log.log("token file invalid or too short (<128 bits); refusing to start");
            let _ = fs::remove_file(&pid_path);
            std::process::exit(3);
        }
    };

    // Rescue (v0.9.0). In systemless hosting init already ran
    // `--post-fs-data` this boot and the marker says so; otherwise
    // (vendor-seat hosting) the rescue check runs here, before the
    // degraded state is read, and module phase 1 runs on the boot
    // thread below.
    let rescue_dirs = args.rescue_dirs();
    let (rescue_dir, pfd_here) = {
        let logf = |m: &str| log.log(m);
        let dir = rescue_dirs.select(&logf);
        let pfd_here = if rescue::pfd_ran_this_boot(&rescue_dirs, Path::new(rescue::BOOT_ID_PATH)) {
            None
        } else {
            logf("rescue: no post-fs-data hook ran this boot; running the rescue check at daemon start");
            let ctx = rescue::Ctx {
                dirs: &rescue_dirs,
                dir: &dir,
                engine_root: &args.state_dir,
                pstore: Some(Path::new(rescue::PSTORE_CONSOLE)),
                log: &logf,
            };
            Some(rescue_begin(&ctx).run_modules)
        };
        (dir, pfd_here)
    };
    let legacy_degraded = args.state_dir.join("degraded").exists();
    if legacy_degraded {
        log.log("legacy Core-module degraded flag present; rescue-clear removes it");
    }
    let degraded = rescue::is_degraded(&rescue_dirs) || legacy_degraded;
    let hard_degraded = rescue::is_hard_degraded(&rescue_dirs);
    if hard_degraded {
        log.log("rescue: hard_degraded (Stage 2) — root is OFF this boot; serving status + rescue-clear only");
    }
    // Stock-Android hosting (v0.3.0): init may hand us a ready-made socket
    // via the rc `socket` option (ANDROID_SOCKET_<name> holds the fd). No
    // stock SELinux domain may create its own sock_file, so when the fd is
    // offered we adopt it; otherwise we bind the state-dir path as before
    // (module-hosted mode).
    // Abstract mode (v0.4.0): a socket name starting with '@' binds an
    // abstract-namespace socket - no filesystem node at all. Stock SELinux
    // grants every domain create/bind on its OWN unix sockets
    // (allow domain self unix_stream_socket ...), while creating a
    // sock_file is forbidden to daemon domains and init has no socket
    // type transition for unregistered services. Trade-off vs design SS3:
    // the filesystem-permission layer is given up in this hosting mode;
    // SO_PEERCRED (uid 0) + the HMAC token handshake still gate every
    // connection, and other domains still need connectto on ours.
    let (listener, socket_path, socket_borrowed) = if let Some(abs_name) =
        args.socket_name.strip_prefix('@')
    {
        let addr = match std::os::unix::net::SocketAddr::from_abstract_name(abs_name.as_bytes()) {
            Ok(a) => a,
            Err(e) => {
                log.log(&format!("abstract socket name invalid: {}", e));
                let _ = fs::remove_file(&pid_path);
                std::process::exit(1);
            }
        };
        let listener = match UnixListener::bind_addr(&addr) {
            Ok(l) => l,
            Err(e) => {
                log.log(&format!("abstract socket bind failed: {}", e));
                let _ = fs::remove_file(&pid_path);
                std::process::exit(1);
            }
        };
        log.log(&format!("listening on abstract socket @{}", abs_name));
        (listener, PathBuf::from(format!("@{}", abs_name)), true)
    } else {
        match std::env::var(format!("ANDROID_SOCKET_{}", args.socket_name)) {
            Ok(fd_str) if fd_str.parse::<i32>().is_ok() => {
                let fd = fd_str.parse::<i32>().unwrap();
                log.log("adopted init-provided socket (ANDROID_SOCKET)");
                let listener = unsafe { UnixListener::from_raw_fd(fd) };
                (
                    listener,
                    PathBuf::from(format!("/dev/socket/{}", args.socket_name)),
                    true,
                )
            }
            _ => {
                let path = args.state_dir.join(format!("{}.sock", args.socket_name));
                // We hold the pidfile, so a leftover socket file is stale by definition.
                let _ = fs::remove_file(&path);
                let listener = match UnixListener::bind(&path) {
                    Ok(l) => l,
                    Err(e) => {
                        log.log(&format!("socket bind failed: {}", e));
                        let _ = fs::remove_file(&pid_path);
                        std::process::exit(1);
                    }
                };
                let _ = fs::set_permissions(&path, fs::Permissions::from_mode(0o660));
                (listener, path, false)
            }
        }
    };
    let _ = listener.set_nonblocking(true);

    let daemon = std::sync::Arc::new(Daemon {
        state_dir: args.state_dir.clone(),
        socket_path: socket_path.clone(),
        socket_borrowed,
        pid_path: pid_path.clone(),
        log,
        token_key,
        degraded: AtomicBool::new(degraded),
        hard_degraded: AtomicBool::new(hard_degraded),
        rescue_dirs,
        rescue_dir,
        started: Instant::now(),
        shim_install: std::sync::Mutex::new(ShimInstall::Pending),
        shim_install_local: std::sync::Mutex::new(ShimInstall::Pending),
        grants: std::sync::Mutex::new(grants::GrantStore::default()),
        modules: std::sync::Mutex::new(modules::Ledger::default()),
        parked: std::sync::Mutex::new(HashMap::new()),
        next_grant_request: AtomicU64::new(1),
    });
    daemon.log.log(&format!(
        "sovereignd {} starting (protocol {}, mode={})",
        env!("CARGO_PKG_VERSION"),
        PROTOCOL_VERSION,
        if degraded { "degraded" } else { "full" }
    ));
    // Stage 3.5: load the grant store (fail-closed on corruption)
    // and prune grants whose app has been uninstalled.
    daemon.init_grants();
    // Module Engine (v0.7.0): load the module ledger, then run the
    // engine's boot sequence on a side thread — mounts and module
    // scripts must never delay the accept loop.
    daemon.init_modules();
    {
        let d = daemon.clone();
        std::thread::spawn(move || d.run_module_boot(pfd_here));
    }
    // Rescue (v0.9.0): reset the boot counter once the boot holds.
    {
        let d = daemon.clone();
        std::thread::spawn(move || d.watch_boot_ok());
    }

    // Stage 3.1: install the su shim where the adb shell can execute
    // it. A side thread, so a slow or absent /data never delays the
    // accept loop; install failures are logged, never fatal.
    {
        let d = daemon.clone();
        std::thread::spawn(move || install_shim_at_startup(&d));
    }

    // One thread per connection (Stage 3): an exec may run for two
    // minutes and must not starve status/ping on other connections.
    // The daemon's shared state is append-only log lines and files, so
    // an Arc is all the synchronization this needs.
    while !SHUTDOWN.load(Ordering::SeqCst) {
        match listener.accept() {
            Ok((stream, _addr)) => {
                let d = daemon.clone();
                std::thread::spawn(move || d.handle_client(stream));
            }
            Err(e) if e.kind() == io::ErrorKind::WouldBlock => {
                std::thread::sleep(Duration::from_millis(100));
            }
            Err(e) => {
                daemon.log.log(&format!("accept error: {}", e));
                std::thread::sleep(Duration::from_millis(100));
            }
        }
    }

    daemon.log.log("sovereignd shutting down");
    if !daemon.socket_borrowed {
        let _ = fs::remove_file(&daemon.socket_path);
    }
    // Only remove the pidfile if it is still ours.
    if read_file_trimmed(&daemon.pid_path).and_then(|s| s.parse::<u32>().ok())
        == Some(std::process::id())
    {
        let _ = fs::remove_file(&daemon.pid_path);
    }
}

// ---------------------------------------------------------------------------
// Tests — Spirit Link policy verbs, hermetic (temp state dirs, verbs driven
// through handle_command exactly as the socket layer calls them)
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::unix::fs::PermissionsExt as _;
    use std::sync::atomic::{AtomicU32, Ordering as AtomicOrdering};

    static COUNTER: AtomicU32 = AtomicU32::new(0);

    fn temp_state_dir(tag: &str) -> PathBuf {
        let n = COUNTER.fetch_add(1, AtomicOrdering::SeqCst);
        let dir = std::env::temp_dir().join(format!(
            "sovereignd-test-{}-{}-{}",
            std::process::id(),
            tag,
            n
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn make_daemon(dir: &Path, degraded: bool) -> Daemon {
        Daemon {
            state_dir: dir.to_path_buf(),
            socket_path: dir.join("sovereignd.sock"),
            socket_borrowed: false,
            pid_path: dir.join("sovereignd.pid"),
            log: Logger {
                path: dir.join("daemon.log"),
            },
            token_key: Vec::new(),
            degraded: AtomicBool::new(degraded),
            hard_degraded: AtomicBool::new(false),
            rescue_dirs: rescue::RescueDirs {
                primary: dir.join("metadata-sovereign"),
                fallback: dir.join("rescue"),
            },
            rescue_dir: dir.join("metadata-sovereign"),
            started: Instant::now(),
            shim_install: std::sync::Mutex::new(ShimInstall::Pending),
            shim_install_local: std::sync::Mutex::new(ShimInstall::Pending),
            grants: std::sync::Mutex::new(grants::GrantStore::default()),
            modules: std::sync::Mutex::new(modules::Ledger::default()),
            parked: std::sync::Mutex::new(HashMap::new()),
            next_grant_request: AtomicU64::new(1),
        }
    }

    fn cert_a() -> String {
        "a".repeat(64)
    }

    fn cert_b() -> String {
        "b".repeat(64)
    }

    /// A one-grant policy document, already in canonical serialized form.
    fn policy_json(package: &str, cert: &str, scopes: &[&str], dangerous: bool, mode: &str) -> String {
        let scopes_json = scopes
            .iter()
            .map(|s| format!("\"{}\"", s))
            .collect::<Vec<_>>()
            .join(",");
        format!(
            "{{\"version\":1,\"grants\":[{{\"package\":\"{}\",\"cert\":\"{}\",\"scopes\":[{}],\"dangerous\":{},\"mode\":\"{}\",\"firstGranted\":1000,\"lastUsed\":0,\"connections\":0}}]}}",
            package, cert, scopes_json, dangerous, mode
        )
    }

    fn seed(d: &Daemon, json: &str) {
        let resp = d.handle_command(&format!("spirit-policy-write {}", json)).0;
        assert_eq!(resp, "ok written");
    }

    fn load(dir: &Path) -> policy::PolicyStore {
        match policy::load_store(dir) {
            policy::LoadResult::Loaded(s) => s,
            _ => panic!("store must load"),
        }
    }

    #[test]
    fn policy_read_missing_file_returns_empty_store() {
        let dir = temp_state_dir("read-missing");
        let d = make_daemon(&dir, false);
        let (resp, _) = d.handle_command("spirit-policy-read");
        assert_eq!(resp, "ok {\"version\":1,\"grants\":[]}");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn write_then_read_roundtrip() {
        let dir = temp_state_dir("roundtrip");
        let d = make_daemon(&dir, false);
        let json = policy_json(
            "com.example",
            &cert_a(),
            &["stats.read", "device.info"],
            false,
            "allow",
        );
        seed(&d, &json);
        let (resp, _) = d.handle_command("spirit-policy-read");
        assert_eq!(resp, format!("ok {}", json));
        let log = fs::read_to_string(dir.join("daemon.log")).unwrap();
        assert!(
            log.contains("spirit policy-write bytes=") && log.contains("result=ok"),
            "log: {}",
            log
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn valid_write_rotates_backup_and_sets_mode_0600() {
        let dir = temp_state_dir("bak");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.one", &cert_a(), &["stats.read"], false, "allow"),
        );
        seed(
            &d,
            &policy_json("com.two", &cert_b(), &["device.info"], false, "allow"),
        );
        let bak = fs::read_to_string(dir.join(policy::POLICY_BAK_FILE)).unwrap();
        assert!(bak.contains("com.one"), "bak: {}", bak);
        let cur = fs::read_to_string(dir.join(policy::POLICY_FILE)).unwrap();
        assert!(cur.contains("com.two"), "cur: {}", cur);
        let mode = fs::metadata(dir.join(policy::POLICY_FILE))
            .unwrap()
            .permissions()
            .mode()
            & 0o777;
        assert_eq!(mode, 0o600);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn malformed_write_rejected_and_previous_preserved() {
        let dir = temp_state_dir("bad-write");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        let before = fs::read_to_string(dir.join(policy::POLICY_FILE)).unwrap();

        let (resp, _) = d.handle_command("spirit-policy-write {not json");
        assert!(resp.starts_with("err invalid-policy"), "resp: {}", resp);

        // Syntactically fine JSON that violates the schema (uppercase cert)
        // is rejected the same way.
        let bad_cert = policy_json(
            "com.example",
            &"A".repeat(64),
            &["stats.read"],
            false,
            "allow",
        );
        let (resp2, _) = d.handle_command(&format!("spirit-policy-write {}", bad_cert));
        assert!(resp2.starts_with("err invalid-policy"), "resp: {}", resp2);

        let after = fs::read_to_string(dir.join(policy::POLICY_FILE)).unwrap();
        assert_eq!(before, after);
        let log = fs::read_to_string(dir.join("daemon.log")).unwrap();
        assert!(log.contains("result=invalid"), "log: {}", log);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_grant_success_updates_counters() {
        let dir = temp_state_dir("authz-ok");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "ok granted");

        let store = load(&dir);
        assert_eq!(store.grants.len(), 1);
        assert_eq!(store.grants[0].connections, 1);
        assert!(store.grants[0].last_used > 0, "lastUsed must be stamped");

        assert_eq!(d.handle_command(&cmd).0, "ok granted");
        let store = load(&dir);
        assert_eq!(store.grants[0].connections, 2);

        let log = fs::read_to_string(dir.join("daemon.log")).unwrap();
        assert!(
            log.contains("spirit authorize pkg=com.example scope=stats.read result=ok"),
            "log: {}",
            log
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_no_grant() {
        let dir = temp_state_dir("authz-nogrant");
        let d = make_daemon(&dir, false);
        // No store file at all.
        let cmd = format!("spirit-authorize com.unknown {} stats.read", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err no-grant");
        // Store exists, but holds a different package.
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        assert_eq!(d.handle_command(&cmd).0, "err no-grant");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_denied_mode_wins_over_cert() {
        let dir = temp_state_dir("authz-deny");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "deny"),
        );
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err denied");
        // Decision order: mode is checked before the certificate.
        let cmd_bad_cert = format!("spirit-authorize com.example {} stats.read", cert_b());
        assert_eq!(d.handle_command(&cmd_bad_cert).0, "err denied");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_cert_mismatch() {
        let dir = temp_state_dir("authz-cert");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_b());
        assert_eq!(d.handle_command(&cmd).0, "err cert-mismatch");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_scope_denied() {
        let dir = temp_state_dir("authz-scope");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        let cmd = format!("spirit-authorize com.example {} device.info", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err scope-denied");
        // Decision order: an unlisted dangerous scope is scope-denied,
        // not dangerous-scope (membership is checked first).
        let cmd2 = format!("spirit-authorize com.example {} shell.exec", cert_a());
        assert_eq!(d.handle_command(&cmd2).0, "err scope-denied");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_dangerous_scope_blocked_without_flag() {
        let dir = temp_state_dir("authz-danger-no");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["shell.exec"], false, "allow"),
        );
        let cmd = format!("spirit-authorize com.example {} shell.exec", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err dangerous-scope");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_dangerous_scope_allowed_with_flag() {
        let dir = temp_state_dir("authz-danger-yes");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["shell.exec"], true, "allow"),
        );
        let cmd = format!("spirit-authorize com.example {} shell.exec", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "ok granted");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn authorize_spirit_disabled_refusal() {
        let dir = temp_state_dir("authz-disabled");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        fs::write(dir.join(policy::DISABLED_FILE), b"").unwrap();
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err spirit-disabled");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn set_enabled_toggles_spirit_disabled() {
        let dir = temp_state_dir("set-enabled");
        let d = make_daemon(&dir, false);
        seed(
            &d,
            &policy_json("com.example", &cert_a(), &["stats.read"], false, "allow"),
        );
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_a());
        assert_eq!(d.handle_command("spirit-set-enabled 0").0, "ok enabled=0");
        assert_eq!(d.handle_command(&cmd).0, "err spirit-disabled");
        assert_eq!(d.handle_command("spirit-set-enabled 1").0, "ok enabled=1");
        assert_eq!(d.handle_command(&cmd).0, "ok granted");
        assert_eq!(d.handle_command("spirit-set-enabled 2").0, "err invalid-args");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn corrupt_store_read_and_authorize_fail_closed() {
        let dir = temp_state_dir("corrupt");
        let d = make_daemon(&dir, false);
        fs::write(dir.join(policy::POLICY_FILE), b"garbage{").unwrap();
        assert_eq!(d.handle_command("spirit-policy-read").0, "err policy-corrupt");
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err no-grant");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn degraded_mode_refuses_mutations_but_reads() {
        let dir = temp_state_dir("degraded");
        let d = make_daemon(&dir, true);
        let json = policy_json("com.example", &cert_a(), &["stats.read"], false, "allow");
        assert_eq!(
            d.handle_command(&format!("spirit-policy-write {}", json)).0,
            "err degraded-mode"
        );
        let cmd = format!("spirit-authorize com.example {} stats.read", cert_a());
        assert_eq!(d.handle_command(&cmd).0, "err degraded-mode");
        assert_eq!(d.handle_command("spirit-set-enabled 0").0, "err degraded-mode");
        // Reads still work in degraded mode.
        assert_eq!(
            d.handle_command("spirit-policy-read").0,
            "ok {\"version\":1,\"grants\":[]}"
        );
        let log = fs::read_to_string(dir.join("daemon.log")).unwrap();
        assert!(
            log.contains("spirit authorize pkg=com.example scope=stats.read result=degraded"),
            "log: {}",
            log
        );
        let _ = fs::remove_dir_all(&dir);
    }

    // ------------------------------------------------------------------
    // Stage 3: exec request validation + end-to-end over a socket pair
    // ------------------------------------------------------------------

    #[test]
    fn exec_request_parse_minimal() {
        let r = parse_exec_request("{\"argv\":[\"/system/bin/sh\",\"-c\",\"id\"]}").unwrap();
        assert_eq!(r.argv, vec!["/system/bin/sh", "-c", "id"]);
        assert_eq!(r.cwd, None);
        assert!(r.env.is_empty());
    }

    #[test]
    fn exec_request_parse_full() {
        let r = parse_exec_request(
            "{\"argv\":[\"/bin/echo\"],\"cwd\":\"/tmp\",\"env\":{\"A\":\"1\",\"B\":\"two\"}}",
        )
        .unwrap();
        assert_eq!(r.cwd.as_deref(), Some("/tmp"));
        assert_eq!(
            r.env,
            vec![
                ("A".to_string(), "1".to_string()),
                ("B".to_string(), "two".to_string())
            ]
        );
    }

    #[test]
    fn exec_request_parse_rejects_bad_shapes() {
        assert!(parse_exec_request("{}").is_err());
        assert!(parse_exec_request("{\"argv\":[]}").is_err());
        assert!(parse_exec_request("{\"argv\":[\"\"]}").is_err());
        assert!(parse_exec_request("{\"argv\":\"id\"}").is_err());
        assert!(parse_exec_request("{\"argv\":[1]}").is_err());
        assert!(parse_exec_request("{\"argv\":[\"/bin/true\"],\"cwd\":7}").is_err());
        assert!(parse_exec_request("{\"argv\":[\"/bin/true\"],\"env\":{\"A\":1}}").is_err());
        assert!(parse_exec_request("{\"argv\":[\"/bin/true\"],\"env\":[]}").is_err());
        assert!(parse_exec_request("not json").is_err());
    }

    #[test]
    fn exec_request_validate_cwd() {
        let dir = temp_state_dir("exec-cwd");
        let ok = parse_exec_request(&format!(
            "{{\"argv\":[\"/bin/true\"],\"cwd\":\"{}\"}}",
            dir.display()
        ))
        .unwrap();
        assert!(validate_exec_request(ok).is_ok());
        // Default (no cwd) validates too.
        let nocwd = parse_exec_request("{\"argv\":[\"/bin/true\"]}").unwrap();
        assert!(validate_exec_request(nocwd).is_ok());
        // A nonexistent path does not.
        let missing =
            parse_exec_request("{\"argv\":[\"/bin/true\"],\"cwd\":\"/definitely/not/a/real/dir\"}")
                .unwrap();
        assert!(validate_exec_request(missing).is_err());
        // Neither does a regular file.
        let f = dir.join("afile");
        fs::write(&f, b"x").unwrap();
        let filecwd = parse_exec_request(&format!(
            "{{\"argv\":[\"/bin/true\"],\"cwd\":\"{}\"}}",
            f.display()
        ))
        .unwrap();
        assert!(validate_exec_request(filecwd).is_err());
        let _ = fs::remove_dir_all(&dir);
    }

    /// Drive one authenticated session over a UnixStream::pair against a
    /// real Daemon. `script` runs the client side. Needs the test
    /// process to be uid 0 (the door admits only 0 / 2000); skipped
    /// otherwise.
    fn with_pair_session(
        tag: &str,
        degraded: bool,
        script: impl FnOnce(&mut UnixStream, &[u8]),
    ) {
        if unsafe { libc::getuid() } != 0 {
            return;
        }
        let dir = temp_state_dir(tag);
        let mut d = make_daemon(&dir, degraded);
        d.token_key = vec![0x42u8; 32];
        let key = d.token_key.clone();
        std::thread::scope(|s| {
            let (mut client, server) = UnixStream::pair().unwrap();
            client
                .set_read_timeout(Some(Duration::from_secs(15)))
                .unwrap();
            let handle = s.spawn(|| d.handle_client(server));
            script(&mut client, &key);
            drop(client);
            handle.join().unwrap();
        });
        let _ = fs::remove_dir_all(&dir);
    }

    fn pair_auth(client: &mut UnixStream, key: &[u8]) {
        let nonce_frame = read_frame(client, MAX_AUTH_FRAME).unwrap();
        let nonce_text = String::from_utf8(nonce_frame).unwrap();
        let nonce_hex = nonce_text.strip_prefix("nonce ").unwrap().trim();
        let nonce = hex_decode(nonce_hex).unwrap();
        let mac = hex_encode(&hmac_sha256(key, &nonce));
        write_frame(client, format!("auth {}", mac).as_bytes()).unwrap();
    }

    fn pair_exec(
        client: &mut UnixStream,
        json: &str,
        stdin_payload: &[u8],
    ) -> (Vec<u8>, Vec<u8>, String) {
        write_frame(client, format!("exec {}", json).as_bytes()).unwrap();
        write_frame(client, stdin_payload).unwrap();
        let mut out_all = Vec::new();
        let mut err_all = Vec::new();
        loop {
            let f = read_frame(client, MAX_STDIN_FRAME).unwrap();
            let text = String::from_utf8(f).unwrap();
            if let Some(rest) = text.strip_prefix("out ") {
                out_all.extend(b64::decode(rest).unwrap());
            } else if let Some(rest) = text.strip_prefix("err ") {
                match b64::decode(rest) {
                    Some(bytes) => err_all.extend(bytes),
                    None => return (out_all, err_all, text),
                }
            } else {
                return (out_all, err_all, text);
            }
        }
    }

    #[test]
    fn exec_end_to_end_stdout_stderr_exit_code() {
        with_pair_session("exec-e2e", false, |client, key| {
            pair_auth(client, key);
            let (out, err, terminal) = pair_exec(
                client,
                "{\"argv\":[\"/bin/sh\",\"-c\",\"echo hello-out; echo hello-err >&2; exit 7\"]}",
                b"",
            );
            assert_eq!(terminal, "exit 7");
            assert_eq!(String::from_utf8(out).unwrap(), "hello-out\n");
            assert_eq!(String::from_utf8(err).unwrap(), "hello-err\n");
        });
    }

    #[test]
    fn exec_end_to_end_stdin_is_delivered() {
        with_pair_session("exec-stdin", false, |client, key| {
            pair_auth(client, key);
            let (out, err, terminal) =
                pair_exec(client, "{\"argv\":[\"/bin/cat\"]}", b"hello-stdin");
            assert_eq!(terminal, "exit 0");
            assert_eq!(String::from_utf8(out).unwrap(), "hello-stdin");
            assert!(err.is_empty());
        });
    }

    #[test]
    fn exec_end_to_end_bad_request() {
        with_pair_session("exec-bad", false, |client, key| {
            pair_auth(client, key);
            let (_out, _err, terminal) = pair_exec(client, "{\"argv\":[]}", b"");
            assert_eq!(terminal, "err exec-bad-request");
        });
    }

    #[test]
    fn exec_in_degraded_mode_is_root_and_shell_only() {
        assert!(exec_allowed_in_degraded(PeerClass::Root));
        assert!(exec_allowed_in_degraded(PeerClass::Shell));
        assert!(!exec_allowed_in_degraded(PeerClass::App));
        assert!(!exec_allowed_in_degraded(PeerClass::Granted));
        assert!(!exec_allowed_in_degraded(PeerClass::Stranger));
    }

    #[test]
    fn exec_works_for_root_in_degraded_mode() {
        // A pair session's peer is this process: root when the
        // suite runs as uid 0 (skipped otherwise).
        with_pair_session("exec-degraded", true, |client, key| {
            pair_auth(client, key);
            let (_out, _err, terminal) =
                pair_exec(client, "{\"argv\":[\"/bin/true\"]}", b"");
            assert_eq!(terminal, "exit 0");
        });
    }

    #[test]
    fn get_log_tail_works_in_degraded_mode() {
        let dir = temp_state_dir("logtail-degraded");
        let d = make_daemon(&dir, true);
        d.log.log("line one");
        d.log.log("line two");
        let (resp, _) = d.handle_command("get-log-tail 1");
        assert!(resp.starts_with("ok "), "{}", resp);
        assert!(resp.contains("line two") && !resp.contains("line one"), "{}", resp);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn degraded_mode_allows_repair_verbs_but_not_installs() {
        let dir = temp_state_dir("degraded-repair");
        let staging = dir.join(modules::INCOMING_DIR).join("stage1");
        fs::create_dir_all(&staging).unwrap();
        fs::write(
            staging.join("module.prop"),
            "id=bad.mod\nname=Bad\nversion=1\nversionCode=1\n",
        )
        .unwrap();
        let d = make_daemon(&dir, false);
        d.init_modules();
        assert_eq!(d.handle_command("module-install stage1").0, "ok installed bad.mod");
        let d2 = make_daemon(&dir, true);
        d2.init_modules();
        assert_eq!(d2.handle_command("module-set-enabled bad.mod 0").0, "ok bad.mod enabled=0");
        assert_eq!(d2.handle_command("module-remove bad.mod").0, "ok bad.mod remove=pending");
        assert_eq!(d2.handle_command("module-unremove bad.mod").0, "ok bad.mod remove=cleared");
        fs::create_dir_all(dir.join(modules::INCOMING_DIR).join("stage2")).unwrap();
        assert_eq!(d2.handle_command("module-install stage2").0, "err degraded-mode");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn rescue_verbs_end_to_end() {
        let dir = temp_state_dir("rescue-verbs");
        for id in ["aaa", "bbb"] {
            let m = dir.join(modules::MODULES_DIR).join(id);
            fs::create_dir_all(&m).unwrap();
            fs::write(
                m.join("module.prop"),
                format!("id={}\nname={}\nversion=1\nversionCode=1\n", id, id),
            )
            .unwrap();
        }
        let d = make_daemon(&dir, false);
        d.init_modules();
        let (resp, _) = d.handle_command("rescue-status");
        assert!(resp.starts_with("ok {"), "{}", resp);
        assert!(resp.contains("\"degraded\":false"), "{}", resp);

        // Arm, then "reboot": the next boot's rescue check trips on
        // the flag and disables both modules.
        assert_eq!(d.handle_command("rescue-arm").0, "ok armed");
        assert!(d.handle_command("rescue-status").0.contains("\"skip_next_boot\":true"));
        let log = |_: &str| {};
        let ctx = d.rescue_ctx(&log);
        rescue::mark_step(&d.rescue_dir, "bbb", rescue::Stage::PostFsData).unwrap();
        let pre = rescue::pre_modules(&ctx, false, 5);
        assert!(!pre.run_modules);

        // Next daemon start: degraded; the legacy flag is set too.
        fs::write(dir.join("degraded"), b"").unwrap();
        let d2 = make_daemon(&dir, true);
        d2.init_modules();
        let (resp, _) = d2.handle_command("rescue-status");
        assert!(resp.contains("\"reason\":\"flag-file\""), "{}", resp);
        assert!(resp.contains("\"legacy_degraded\":true"), "{}", resp);
        assert_eq!(d2.handle_command("rescue-clear").0, "err invalid-args");
        assert_eq!(d2.handle_command("rescue-clear maybe").0, "err invalid-args");
        // bbb's breadcrumb made it the suspect: it stays off.
        assert!(resp.contains("\"suspect_id\":\"bbb\""), "{}", resp);
        assert_eq!(
            d2.handle_command("rescue-clear except-suspect").0,
            "ok cleared reenabled=aaa"
        );
        assert!(!modules::read_module_state(&dir, "bbb").unwrap().enabled);
        assert!(!d2.is_degraded());
        assert!(!dir.join("degraded").exists());
        assert!(!rescue::is_degraded(&d2.rescue_dirs));
        let (resp, _) = d2.handle_command("rescue-status");
        assert!(resp.contains("\"daemon_degraded\":false"), "{}", resp);
        // Out of degraded mode, installs are allowed again.
        assert_ne!(d2.handle_command("module-install nothing").0, "err degraded-mode");
        let _ = fs::remove_dir_all(&dir);
    }

    // --- Stage 3.1: shim self-install -------------------------------------

    #[test]
    fn shim_install_copies_bytes_and_mode() {
        let dir = temp_state_dir("shim-copy");
        let src = dir.join("vendor-su");
        let dst = dir.join("su");
        let payload: Vec<u8> = (0u8..=255).collect();
        fs::write(&src, &payload).unwrap();
        let n = install_shim(&src, &dst).unwrap();
        assert_eq!(n, payload.len() as u64);
        assert_eq!(fs::read(&dst).unwrap(), payload);
        let mode = fs::metadata(&dst).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o755);
        assert!(!shim_temp_path(&dst).exists(), "temp file must not remain");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn shim_local_copy_lands_where_root_checkers_look() {
        // v0.8.1: the second plant sits directly under /data/local,
        // the location RootTools-style existence tests check; the
        // shell copy stays in /data/local/tmp. Distinct dirs, so
        // the two installs' temp files can never collide.
        assert_eq!(SHIM_DST_LOCAL, "/data/local/su");
        assert_eq!(
            shim_temp_path(Path::new(SHIM_DST_LOCAL)),
            Path::new("/data/local/.su.installing")
        );
        assert_ne!(
            shim_temp_path(Path::new(SHIM_DST_LOCAL)),
            shim_temp_path(Path::new(SHIM_DST))
        );
    }

    #[test]
    fn shim_install_overwrites_existing_destination() {
        let dir = temp_state_dir("shim-overwrite");
        let src = dir.join("vendor-su");
        let dst = dir.join("su");
        fs::write(&src, b"new-shim").unwrap();
        fs::write(&dst, b"stale-shim-with-more-bytes").unwrap();
        let _ = fs::set_permissions(&dst, fs::Permissions::from_mode(0o644));
        let n = install_shim(&src, &dst).unwrap();
        assert_eq!(n, 8);
        assert_eq!(fs::read(&dst).unwrap(), b"new-shim");
        let mode = fs::metadata(&dst).unwrap().permissions().mode() & 0o777;
        assert_eq!(mode, 0o755);
        assert!(!shim_temp_path(&dst).exists(), "temp file must not remain");
        let _ = fs::remove_dir_all(&dir);
    }

    // --- Stage 3.2: shim install outcome in the status verb -----------

    #[test]
    fn status_reports_shim_install_outcome() {
        let dir = temp_state_dir("shim-status");
        let d = make_daemon(&dir, false);
        assert!(
            d.status_line().contains("shim_install=pending"),
            "fresh daemon must report a pending install: {}",
            d.status_line()
        );
        *d.shim_install.lock().unwrap() = ShimInstall::Installed(66347);
        assert!(d.status_line().contains("shim_install=ok:66347"));
        // v0.8.1: the /data/local plant reports on its own field.
        assert!(d.status_line().contains("shim_install_local=pending"));
        *d.shim_install_local.lock().unwrap() = ShimInstall::Installed(66347);
        assert!(d.status_line().contains("shim_install_local=ok:66347"));
        *d.shim_install.lock().unwrap() =
            ShimInstall::Failed("Permission denied (os error 13)".to_string());
        assert!(
            d.status_line()
                .contains("shim_install=failed:Permission_denied_(os_error_13)"),
            "failure must render the OS error without spaces: {}",
            d.status_line()
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn shim_install_missing_source_creates_nothing() {
        let dir = temp_state_dir("shim-missing");
        let src = dir.join("no-such-shim");
        let dst = dir.join("su");
        let err = install_shim(&src, &dst).unwrap_err();
        assert_eq!(err.kind(), io::ErrorKind::NotFound);
        assert!(!dst.exists());
        assert!(!shim_temp_path(&dst).exists());
        let _ = fs::remove_dir_all(&dir);
    }

    // ---- Stage 3.3: the packages.xml uid resolver (pure half) ----

    #[test]
    fn parse_package_uid_typical_snippet() {
        // Realistic packages.xml shape: attributes in the stock
        // order, the target package between two others.
        let xml = r#"<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<packages>
<package name="com.android.settings" codePath="/system/priv-app/Settings" userId="1000" version="35" />
<package name="com.sovereign.app" codePath="/data/app/~~x==/com.sovereign.app-y==/base.apk" nativeLibraryPath="/data/app/~~x==/com.sovereign.app-y==/lib" userId="10184" version="1" installer="com.android.vending" />
<package name="com.example.other" codePath="/data/app/~~z==/com.example.other-w==/base.apk" userId="10185" version="3" />
</packages>"#;
        assert_eq!(parse_package_uid(xml, "com.sovereign.app"), Some(10184));
    }

    #[test]
    fn parse_package_uid_attribute_order_independent() {
        // userId BEFORE name, extra attributes around both.
        let xml = r#"<packages><package userId="10201" version="7" name="com.sovereign.app" codePath="/data/app/q/base.apk" /></packages>"#;
        assert_eq!(parse_package_uid(xml, "com.sovereign.app"), Some(10201));
    }

    #[test]
    fn parse_package_uid_absent_package_is_none() {
        let xml = r#"<packages><package name="com.example.other" userId="10185" /></packages>"#;
        assert_eq!(parse_package_uid(xml, "com.sovereign.app"), None);
        assert_eq!(parse_package_uid("", "com.sovereign.app"), None);
        assert_eq!(parse_package_uid("<packages></packages>", "com.sovereign.app"), None);
    }

    #[test]
    fn parse_package_uid_malformed_is_none() {
        // Unterminated tag, missing userId, unquoted userId,
        // non-numeric userId, truncated quote — all must fail
        // closed with None, never a guessed uid.
        assert_eq!(
            parse_package_uid(r#"<package name="com.sovereign.app" userId="10184""#, "com.sovereign.app"),
            None
        );
        assert_eq!(
            parse_package_uid(r#"<package name="com.sovereign.app" />"#, "com.sovereign.app"),
            None
        );
        assert_eq!(
            parse_package_uid(r#"<package name="com.sovereign.app" userId=10184 />"#, "com.sovereign.app"),
            None
        );
        assert_eq!(
            parse_package_uid(r#"<package name="com.sovereign.app" userId="abc" />"#, "com.sovereign.app"),
            None
        );
        assert_eq!(parse_package_uid("not xml at all", "com.sovereign.app"), None);
    }

    #[test]
    fn parse_package_uid_never_returns_another_packages_uid() {
        // Two packages: the WRONG one first, carrying a uid the
        // resolver must not hand back for the Sovereign app; a
        // near-name package (com.sovereign.app2) must not match
        // either — the name comparison is exact.
        let xml = r#"<packages>
<package name="com.sovereign.app2" userId="10999" />
<package name="com.example.first" userId="10101" />
<package name="com.sovereign.app" userId="10184" />
</packages>"#;
        assert_eq!(parse_package_uid(xml, "com.sovereign.app"), Some(10184));
        assert_eq!(parse_package_uid(xml, "com.sovereign.app2"), Some(10999));
        // And when only the near-name exists, the app is absent.
        let xml2 = r#"<packages><package name="com.sovereign.app2" userId="10999" /></packages>"#;
        assert_eq!(parse_package_uid(xml2, "com.sovereign.app"), None);
    }

    #[test]
    fn parse_package_uid_distinguishes_beta_from_public() {
        // Stage 3.6: the beta build (com.sovereign.app.beta) is a
        // distinct package/uid and both must resolve independently,
        // with no prefix cross-matching between them.
        let xml = r#"<packages>
<package name="com.sovereign.app" userId="10344" />
<package name="com.sovereign.app.beta" userId="10458" />
</packages>"#;
        assert_eq!(parse_package_uid(xml, SOVEREIGN_APP_PACKAGE), Some(10344));
        assert_eq!(parse_package_uid(xml, SOVEREIGN_BETA_APP_PACKAGE), Some(10458));
        // A phone with ONLY the beta installed must not resolve the
        // public-app name off the beta's prefix (exact match only).
        let only_beta =
            r#"<packages><package name="com.sovereign.app.beta" userId="10458" /></packages>"#;
        assert_eq!(parse_package_uid(only_beta, SOVEREIGN_APP_PACKAGE), None);
        assert_eq!(
            parse_package_uid(only_beta, SOVEREIGN_BETA_APP_PACKAGE),
            Some(10458)
        );
    }

    // ---- Stage 3.4: the ABX (binary) packages.xml uid resolver ----

    /// A minimal ABX writer for fixtures, mirroring
    /// BinaryXmlSerializer / FastDataOutput for the constructs
    /// used here: an interned string is a u16 — 0xFFFF introduces
    /// a new string (followed by writeUTF: u16 length + bytes) and
    /// appends it to the pool; any other value is a pool index.
    struct AbxFixture {
        buf: Vec<u8>,
        pool: Vec<String>,
    }

    impl AbxFixture {
        fn new() -> AbxFixture {
            AbxFixture {
                buf: Vec::from(*b"ABX\0"),
                pool: Vec::new(),
            }
        }
        fn utf(&mut self, s: &str) {
            self.buf.extend_from_slice(&(s.len() as u16).to_be_bytes());
            self.buf.extend_from_slice(s.as_bytes());
        }
        fn interned(&mut self, s: &str) {
            if let Some(i) = self.pool.iter().position(|p| p == s) {
                self.buf.extend_from_slice(&(i as u16).to_be_bytes());
            } else {
                self.buf.extend_from_slice(&0xFFFFu16.to_be_bytes());
                self.utf(s);
                self.pool.push(s.to_string());
            }
        }
        fn start_document(&mut self) {
            self.buf.push(0x10); // START_DOCUMENT | TYPE_NULL
        }
        fn end_document(&mut self) {
            self.buf.push(0x11); // END_DOCUMENT | TYPE_NULL
        }
        fn start_tag(&mut self, name: &str) {
            self.buf.push(0x32); // START_TAG | TYPE_STRING_INTERNED
            self.interned(name);
        }
        fn end_tag(&mut self, name: &str) {
            self.buf.push(0x33); // END_TAG | TYPE_STRING_INTERNED
            self.interned(name);
        }
        fn attr_string(&mut self, name: &str, value: &str) {
            self.buf.push(0x2F); // ATTRIBUTE | TYPE_STRING
            self.interned(name);
            self.utf(value);
        }
        fn attr_string_interned(&mut self, name: &str, value: &str) {
            self.buf.push(0x3F); // ATTRIBUTE | TYPE_STRING_INTERNED
            self.interned(name);
            self.interned(value);
        }
        fn attr_int(&mut self, name: &str, value: i32) {
            self.buf.push(0x6F); // ATTRIBUTE | TYPE_INT
            self.interned(name);
            self.buf.extend_from_slice(&value.to_be_bytes());
        }
        fn attr_bool(&mut self, name: &str, value: bool) {
            // ATTRIBUTE | TYPE_BOOLEAN_TRUE / _FALSE (no payload)
            self.buf.push(if value { 0xCF } else { 0xDF });
            self.interned(name);
        }
        fn attr_bytes_hex(&mut self, name: &str, value: &[u8]) {
            self.buf.push(0x4F); // ATTRIBUTE | TYPE_BYTES_HEX
            self.interned(name);
            self.buf.extend_from_slice(&(value.len() as u16).to_be_bytes());
            self.buf.extend_from_slice(value);
        }
    }

    /// A realistic ABX registry: the target package is NOT the
    /// first element, its attributes are scrambled (userId ahead
    /// of name), the name value is interned on the target and a
    /// plain string on the other, and the stream carries payload
    /// shapes the walker must step over (booleans, byte arrays,
    /// child elements). A shared-user element carries a *name*
    /// equal to the target package and a userId of its own — the
    /// element name differs, so it must never match.
    fn abx_registry_fixture() -> Vec<u8> {
        let mut f = AbxFixture::new();
        f.start_document();
        f.start_tag("packages");
        // Wrong package first.
        f.start_tag("package");
        f.attr_string("name", "com.example.first");
        f.attr_int("userId", 10101);
        f.attr_string("codePath", "/data/app/~~a==/com.example.first-b==/base.apk");
        f.end_tag("package");
        // A shared-user wearing the target's name.
        f.start_tag("shared-user");
        f.attr_string("name", "com.sovereign.app");
        f.attr_int("userId", 1000);
        f.end_tag("shared-user");
        // The target: userId BEFORE name, name value interned,
        // extra typed attributes around both.
        f.start_tag("package");
        f.attr_bool("enabled", true);
        f.attr_int("userId", 10460);
        f.attr_string_interned("name", "com.sovereign.app");
        f.attr_bytes_hex("signature", &[0xDE, 0xAD, 0xBE, 0xEF]);
        f.start_tag("perms");
        f.attr_string("name", "android.permission.INTERNET");
        f.end_tag("perms");
        f.end_tag("package");
        f.end_tag("packages");
        f.end_document();
        f.buf
    }

    #[test]
    fn parse_package_uid_abx_extracts_uid() {
        let buf = abx_registry_fixture();
        assert_eq!(parse_package_uid_abx(&buf, "com.sovereign.app"), Some(10460));
        assert_eq!(parse_package_uid_abx(&buf, "com.example.first"), Some(10101));
    }

    #[test]
    fn parse_package_uid_abx_absent_package_is_none() {
        let buf = abx_registry_fixture();
        assert_eq!(parse_package_uid_abx(&buf, "com.absent.app"), None);
        // The near-name is not a match either: comparison is exact.
        assert_eq!(parse_package_uid_abx(&buf, "com.sovereign.app2"), None);
        assert_eq!(parse_package_uid_abx(&buf, "com.sovereign"), None);
    }

    #[test]
    fn parse_package_uid_abx_malformed_is_none() {
        // Empty, magic only, and wrong magic all fail closed.
        assert_eq!(parse_package_uid_abx(&[], "com.sovereign.app"), None);
        assert_eq!(parse_package_uid_abx(b"ABX\0", "com.sovereign.app"), None);
        assert_eq!(
            parse_package_uid_abx(b"abx\0\x10\x32", "com.sovereign.app"),
            None
        );
        // Truncated mid-integer: a complete registry cut two bytes
        // into the userId payload of an otherwise minimal document.
        let mut f = AbxFixture::new();
        f.start_document();
        f.start_tag("packages");
        f.start_tag("package");
        f.attr_string("name", "com.sovereign.app");
        f.attr_int("userId", 10460);
        let cut = f.buf.len() - 2;
        assert_eq!(parse_package_uid_abx(&f.buf[..cut], "com.sovereign.app"), None);
        // Truncated interned string: cut inside the root tag name.
        let full = abx_registry_fixture();
        assert_eq!(parse_package_uid_abx(&full[..10], "com.sovereign.app"), None);
        // A pool reference past the end of the pool.
        let mut bad = Vec::from(*b"ABX\0");
        bad.push(0x10); // START_DOCUMENT
        bad.push(0x32); // START_TAG | TYPE_STRING_INTERNED
        bad.extend_from_slice(&7u16.to_be_bytes()); // pool index 7, pool empty
        assert_eq!(parse_package_uid_abx(&bad, "com.sovereign.app"), None);
        // An attribute with no preceding start tag.
        let mut bad2 = Vec::from(*b"ABX\0");
        bad2.push(0x10);
        bad2.push(0x2F); // ATTRIBUTE | TYPE_STRING
        assert_eq!(parse_package_uid_abx(&bad2, "com.sovereign.app"), None);
    }

    #[test]
    fn parse_package_uid_abx_userid_may_be_a_string() {
        // Serializers that stringify numbers: same extraction.
        let mut f = AbxFixture::new();
        f.start_document();
        f.start_tag("packages");
        f.start_tag("package");
        f.attr_string("userId", "10314");
        f.attr_string("name", "com.sovereign.app");
        f.end_tag("package");
        f.end_tag("packages");
        f.end_document();
        assert_eq!(parse_package_uid_abx(&f.buf, "com.sovereign.app"), Some(10314));
    }

    #[test]
    fn decode_modified_utf8_handles_java_forms() {
        assert_eq!(decode_modified_utf8(b"package"), "package");
        // NUL travels as the two-byte form 0xC0 0x80.
        assert_eq!(decode_modified_utf8(&[0x61, 0xC0, 0x80, 0x62]), "a\0b");
        // A three-byte BMP character (€ = E2 82 AC).
        assert_eq!(decode_modified_utf8(&[0xE2, 0x82, 0xAC]), "€");
        // Astral characters arrive as a surrogate pair of
        // three-byte units (U+1F600 = ED A0 BD ED B8 80).
        assert_eq!(
            decode_modified_utf8(&[0xED, 0xA0, 0xBD, 0xED, 0xB8, 0x80]),
            "😀"
        );
        // Garbage degrades lossily, never panics.
        assert_eq!(decode_modified_utf8(&[0xFF, 0x61]), "\u{FFFD}a");
    }

    // ---- Stage 3.5: the Grants door (daemon half) ----

    fn cred_of(uid: u32) -> PeerCred {
        PeerCred { pid: 4242, uid }
    }

    fn id_request() -> ExecRequest {
        parse_exec_request("{\"argv\":[\"id\"]}").unwrap()
    }

    #[test]
    fn classify_root_and_shell_short_circuit() {
        let dir = temp_state_dir("classify-basic");
        let d = make_daemon(&dir, false);
        // Root and shell are decided on credentials alone and
        // never reach the app resolver or the grant store.
        assert_eq!(d.classify_peer(&cred_of(0)), PeerClass::Root);
        assert_eq!(d.classify_peer(&cred_of(SHELL_UID)), PeerClass::Shell);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn classify_granted_admission_stamps_counters() {
        let dir = temp_state_dir("classify-granted");
        let d = make_daemon(&dir, false);
        d.add_grant(10314, vec!["com.sovereignlabs.probe".to_string()]);
        assert_eq!(d.classify_peer(&cred_of(10314)), PeerClass::Granted);
        {
            let store = d.grants.lock().unwrap();
            assert_eq!(store.grants[0].uses, 1, "admission is a use");
            assert!(store.grants[0].last_used > 0);
        }
        // The stamp persisted into the daemon's state dir.
        match grants::load_store(&dir, now_secs()) {
            grants::LoadResult::Loaded(s) => assert_eq!(s.grants[0].uses, 1),
            _ => panic!("grant store must persist"),
        }
        // An unknown uid is a stranger. (The test environment has
        // no /data/system/packages.xml, so the app resolution
        // cannot claim it either.)
        assert_eq!(d.classify_peer(&cred_of(10999)), PeerClass::Stranger);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn module_verbs_admitted_for_app_peer_only() {
        // The module verbs are the app's own surface: the app
        // peer runs them, root trivially can, and no other non-root
        // class may.
        for verb in [
            "module-list",
            "module-install",
            "module-install-zip",
            "module-set-enabled",
            "module-remove",
            "module-unremove",
            "rescue-status",
            "rescue-clear",
            "rescue-arm",
        ] {
            assert!(is_module_verb(verb), "{} must be a module verb", verb);
            assert!(command_verb_allowed(verb, PeerClass::App));
            assert!(command_verb_allowed(verb, PeerClass::Root));
            assert!(!command_verb_allowed(verb, PeerClass::Granted));
            assert!(!command_verb_allowed(verb, PeerClass::Shell));
            assert!(!command_verb_allowed(verb, PeerClass::Stranger));
        }
        // Near-miss names are not module verbs.
        for verb in ["module", "modules-list", "module-installx", "module-install-zipx"] {
            assert!(!is_module_verb(verb));
        }
        // ping and status stay every admitted class's read-only proof of
        // life (status so the app can read mode= for the recovery UI); the
        // rest of the full verb set stays root-only.
        for class in [PeerClass::App, PeerClass::Granted, PeerClass::Shell] {
            assert!(command_verb_allowed("ping", class));
            assert!(command_verb_allowed("status", class));
            assert!(!command_verb_allowed("shutdown", class));
        }
    }

    #[test]
    fn park_refuses_second_request_per_uid() {
        let dir = temp_state_dir("park-one");
        let d = make_daemon(&dir, false);
        let req = id_request();
        let cred = cred_of(10314);
        let pkgs = vec!["com.sovereignlabs.probe".to_string()];
        assert!(d.park_request(&cred, &req, pkgs.clone()).is_ok());
        // Same uid again: one parked request per uid, no queue.
        assert!(d.park_request(&cred, &req, pkgs).is_err());
        // A different uid parks independently.
        assert!(d.park_request(&cred_of(10400), &req, Vec::new()).is_ok());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn module_engine_verbs_end_to_end() {
        let dir = temp_state_dir("module-verbs");
        // Stage a module tree the way the app does (incoming/<name>).
        let staging = dir.join(modules::INCOMING_DIR).join("stage1");
        fs::create_dir_all(&staging).unwrap();
        fs::write(
            staging.join("module.prop"),
            "id=verb.mod\nname=Verb Mod\nversion=1\nversionCode=1\n",
        )
        .unwrap();
        let d = make_daemon(&dir, false);
        d.init_modules();
        let (resp, _) = d.handle_command("module-install stage1");
        assert_eq!(resp, "ok installed verb.mod");
        let (resp, _) = d.handle_command("module-list");
        assert!(resp.contains("verb.mod"), "list: {}", resp);
        let (resp, _) = d.handle_command("module-set-enabled verb.mod 0");
        assert_eq!(resp, "ok verb.mod enabled=0");
        assert!(dir.join("modules/verb.mod/disable").exists());
        let (resp, _) = d.handle_command("module-remove verb.mod");
        assert_eq!(resp, "ok verb.mod remove=pending");
        // Degraded mode refuses mutation but still lists.
        let d2 = make_daemon(&dir, true);
        let (resp, _) = d2.handle_command("module-install stage1");
        assert_eq!(resp, "err degraded-mode");
        let (resp, _) = d2.handle_command("module-list");
        assert!(resp.starts_with("ok "));
    }

    #[test]
    fn module_install_zip_end_to_end() {
        use crate::zip::testutil::{build_zip, stored};
        let dir = temp_state_dir("module-zip-verbs");
        // The verb only accepts shared-storage paths; test builds
        // add a fake sdcard under the host temp dir.
        let shared = PathBuf::from(format!(
            "{}e2e-{}-{}",
            modules::test_shared_prefix(),
            std::process::id(),
            "zip"
        ));
        let _ = fs::remove_dir_all(&shared);
        fs::create_dir_all(&shared).unwrap();
        let prop = "id=zip.mod\nname=Zip Mod\nversion=1\nversionCode=1\n";
        // Wrapped-folder layout: prop inside a single folder.
        let zip = build_zip(&[
            stored("bundle/module.prop", prop.as_bytes()),
            stored("bundle/service.sh", b"#!/bin/sh\n"),
        ]);
        let zip_path = shared.join("zip.mod.zip");
        fs::write(&zip_path, &zip).unwrap();
        let d = make_daemon(&dir, false);
        d.init_modules();
        let cmd = format!("module-install-zip {}", zip_path.to_string_lossy());
        let (resp, _) = d.handle_command(&cmd);
        assert_eq!(resp, "ok installed zip.mod");
        assert!(dir.join("modules/zip.mod/service.sh").exists());
        let (resp, _) = d.handle_command("module-list");
        assert!(resp.contains("zip.mod"), "list: {}", resp);
        // A zip outside shared storage is refused by the gate,
        // even though the file exists and is well-formed.
        let stray = dir.join("stray.zip");
        fs::write(&stray, &zip).unwrap();
        let (resp, _) = d.handle_command(&format!(
            "module-install-zip {}",
            stray.to_string_lossy()
        ));
        assert!(resp.starts_with("err "), "gate resp: {}", resp);
        assert!(resp.contains("shared storage"), "gate resp: {}", resp);
        // Degraded mode refuses the mutation.
        let d2 = make_daemon(&dir, true);
        let (resp, _) = d2.handle_command(&cmd);
        assert_eq!(resp, "err degraded-mode");
        let _ = fs::remove_dir_all(&shared);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn verdict_delivery_and_no_such_request() {
        let dir = temp_state_dir("verdict");
        let d = make_daemon(&dir, false);
        let req = id_request();
        let parked = d
            .park_request(
                &cred_of(10314),
                &req,
                vec!["com.sovereignlabs.probe".to_string()],
            )
            .unwrap();
        // grant-pending lists it with the fields the prompt needs.
        let pending = d.handle_grant_command("grant-pending");
        assert!(pending.starts_with("ok ["), "pending: {}", pending);
        assert!(pending.contains("\"id\":1"), "pending: {}", pending);
        assert!(pending.contains("\"uid\":10314"), "pending: {}", pending);
        assert!(pending.contains("\"argv\":[\"id\"]"), "pending: {}", pending);
        // Malformed verdicts are invalid-args, never a verdict.
        assert_eq!(d.handle_grant_command("grant-verdict 1 maybe"), "err invalid-args");
        assert_eq!(d.handle_grant_command("grant-verdict x deny"), "err invalid-args");
        assert_eq!(d.handle_grant_command("grant-verdict 1"), "err invalid-args");
        // An unknown (or expired) id is its own answer.
        assert_eq!(
            d.handle_grant_command("grant-verdict 99 deny"),
            "err no-such-request"
        );
        // A real verdict lands in the waiting slot...
        assert_eq!(
            d.handle_grant_command("grant-verdict 1 deny"),
            "ok verdict=deny id=1"
        );
        assert_eq!(
            parked.wait_verdict(Duration::from_secs(1)),
            Some(GrantVerdict::Deny)
        );
        // ...and the first verdict wins: a late second answer
        // cannot flip it.
        parked.deliver(GrantVerdict::Always);
        assert_eq!(
            parked.wait_verdict(Duration::from_secs(1)),
            Some(GrantVerdict::Deny)
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn verdict_once_and_always_tokens() {
        let dir = temp_state_dir("verdict-tokens");
        let d = make_daemon(&dir, false);
        let req = id_request();
        let p1 = d.park_request(&cred_of(10314), &req, Vec::new()).unwrap();
        assert_eq!(
            d.handle_grant_command("grant-verdict 1 once"),
            "ok verdict=once id=1"
        );
        assert_eq!(
            p1.wait_verdict(Duration::from_secs(1)),
            Some(GrantVerdict::Once)
        );
        d.unpark(1);
        let p2 = d.park_request(&cred_of(10314), &req, Vec::new()).unwrap();
        assert_eq!(
            d.handle_grant_command("grant-verdict 2 always"),
            "ok verdict=always id=2"
        );
        assert_eq!(
            p2.wait_verdict(Duration::from_secs(1)),
            Some(GrantVerdict::Always)
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn client_gone_sees_a_live_peer_and_a_dead_one() {
        let (a, b) = UnixStream::pair().unwrap();
        assert!(!client_gone(&a), "live silent peer must read as present");
        drop(b);
        assert!(client_gone(&a), "closed peer must read as gone");
    }

    #[test]
    fn watched_wait_reaps_when_the_client_leaves() {
        let dir = temp_state_dir("watched-reap");
        let d = make_daemon(&dir, false);
        let req = id_request();
        let parked = d.park_request(&cred_of(10314), &req, Vec::new()).unwrap();
        let (daemon_side, client_side) = UnixStream::pair().unwrap();
        let leaver = std::thread::spawn(move || {
            std::thread::sleep(Duration::from_millis(150));
            drop(client_side);
        });
        let started = Instant::now();
        let outcome = parked.wait_verdict_watching(Duration::from_secs(30), &daemon_side);
        assert_eq!(outcome, WaitOutcome::ClientGone);
        assert!(
            started.elapsed() < Duration::from_secs(10),
            "reap must be prompt, took {:?}",
            started.elapsed()
        );
        leaver.join().unwrap();
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn watched_wait_verdict_still_wins_and_timeout_still_fires() {
        let dir = temp_state_dir("watched-verdict");
        let d = make_daemon(&dir, false);
        let req = id_request();
        let parked = d.park_request(&cred_of(10314), &req, Vec::new()).unwrap();
        let (daemon_side, _client_side) = UnixStream::pair().unwrap();
        parked.deliver(GrantVerdict::Deny);
        assert_eq!(
            parked.wait_verdict_watching(Duration::from_secs(5), &daemon_side),
            WaitOutcome::Verdict(GrantVerdict::Deny)
        );
        d.unpark(parked.id);
        let parked2 = d.park_request(&cred_of(10314), &req, Vec::new()).unwrap();
        assert_eq!(
            parked2.wait_verdict_watching(Duration::from_millis(300), &daemon_side),
            WaitOutcome::Timeout
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn revoke_removes_grant_and_denies_parked() {
        let dir = temp_state_dir("revoke");
        let d = make_daemon(&dir, false);
        d.add_grant(10314, vec!["com.sovereignlabs.probe".to_string()]);
        assert_eq!(d.handle_grant_command("grants-revoke nope"), "err invalid-args");
        assert_eq!(d.handle_grant_command("grants-revoke 10314"), "ok revoked=1");
        assert!(!d.grants.lock().unwrap().has_grant(10314));
        assert_eq!(d.handle_grant_command("grants-revoke 10314"), "ok revoked=0");
        // A parked request from a uid revoked mid-question denies
        // with the revocation instead of waiting out the timeout.
        let req = id_request();
        let parked = d.park_request(&cred_of(10400), &req, Vec::new()).unwrap();
        d.add_grant(10400, vec!["com.late".to_string()]);
        assert_eq!(d.handle_grant_command("grants-revoke 10400"), "ok revoked=1");
        assert_eq!(
            parked.wait_verdict(Duration::from_secs(1)),
            Some(GrantVerdict::Deny)
        );
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn grants_list_and_history_verbs_render_the_store() {
        let dir = temp_state_dir("list-history");
        let d = make_daemon(&dir, false);
        assert_eq!(d.handle_grant_command("grants-list"), "ok []");
        assert_eq!(d.handle_grant_command("grants-history"), "ok []");
        d.add_grant(10314, vec!["com.sovereignlabs.probe".to_string()]);
        d.record_decision(
            10314,
            "com.sovereignlabs.probe",
            &["id".to_string()],
            grants::VERDICT_ALWAYS,
        );
        let list = d.handle_grant_command("grants-list");
        assert!(list.contains("\"uid\":10314"), "list: {}", list);
        assert!(list.contains("com.sovereignlabs.probe"), "list: {}", list);
        let hist = d.handle_grant_command("grants-history");
        assert!(hist.contains("\"verdict\":\"always\""), "history: {}", hist);
        assert!(hist.contains("\"argv\":[\"id\"]"), "history: {}", hist);
        assert!(dir.join(grants::GRANTS_FILE).exists(), "decisions persist");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reverse_resolver_text_collects_all_packages_for_uid() {
        // Two packages share the target uid (the shared-uid
        // principal); both names come back, in registry order.
        let xml = r#"<packages>
<package name="com.example.first" userId="10101" />
<package name="com.sovereign.app" userId="10460" />
<package name="com.sovereign.helper" userId="10460" />
<package name="com.example.last" userId="10102" />
</packages>"#;
        assert_eq!(
            parse_packages_for_uid(xml, 10460),
            Some(vec![
                "com.sovereign.app".to_string(),
                "com.sovereign.helper".to_string()
            ])
        );
        assert_eq!(parse_packages_for_uid(xml, 10999), Some(Vec::new()));
        // An unterminated package tag makes the read untrusted.
        assert_eq!(
            parse_packages_for_uid("<packages><package name=\"x\" userId=\"1\"", 1),
            None
        );
    }

    #[test]
    fn reverse_resolver_abx_collects_shared_uid_packages() {
        let buf = abx_registry_fixture();
        assert_eq!(
            parse_packages_for_uid_abx(&buf, 10460),
            Some(vec!["com.sovereign.app".to_string()])
        );
        assert_eq!(
            parse_packages_for_uid_abx(&buf, 10101),
            Some(vec!["com.example.first".to_string()])
        );
        assert_eq!(parse_packages_for_uid_abx(&buf, 10999), Some(Vec::new()));
        // A truncated stream is untrusted, never a partial answer.
        let cut = buf.len() - 3;
        assert_eq!(parse_packages_for_uid_abx(&buf[..cut], 10460), None);
    }

    // --- v0.8.0: OTA survival verbs (groundwork) ----------------------

    #[test]
    fn ota_stage_verbs_round_trip_through_handle_command() {
        let dir = temp_state_dir("ota-verbs");
        let d = make_daemon(&dir, false);
        let payload: Vec<u8> = (0..50_000u32).map(|i| (i % 241) as u8).collect();
        let sha = hex_encode(&sha256::sha256(&payload));
        let (resp, _) = d.handle_command(&format!(
            "stage-file-begin vendor.img {} {}",
            payload.len(),
            sha
        ));
        assert_eq!(resp, format!("ok staging vendor.img size={}", payload.len()));
        // Chunks land through the same core the binary chunk
        // handler calls.
        let n = ota::append_chunk(&dir, "vendor.img", &payload[..20_000]).unwrap();
        assert_eq!(n, 20_000);
        let (resp, _) = d.handle_command("stage-file-status vendor.img");
        assert_eq!(
            resp,
            format!(
                "ok staging vendor.img received=20000 size={} sha256={}",
                payload.len(),
                sha
            )
        );
        ota::append_chunk(&dir, "vendor.img", &payload[20_000..]).unwrap();
        let (resp, _) = d.handle_command("stage-file-finish vendor.img");
        assert_eq!(
            resp,
            format!(
                "ok staged vendor.img size={} sha256={}",
                payload.len(),
                sha
            )
        );
        let (resp, _) = d.handle_command("stage-file-status vendor.img");
        assert_eq!(
            resp,
            format!(
                "ok staged vendor.img size={} sha256={}",
                payload.len(),
                sha
            )
        );
        // The write verb refuses cleanly on this VM: the staged
        // name exists, but /dev/block/by-name/vendor_b does not —
        // an honest io refusal, never a claim of success. (The
        // guardrail chain itself is unit-tested in ota.rs against
        // temp-file partitions.)
        let (resp, _) = d.handle_command("write-vendor-image vendor.img b");
        assert!(resp.starts_with("err ota-"), "write resp: {}", resp);
        // Abort clears the staged file and its sidecar.
        let (resp, _) = d.handle_command("stage-file-abort vendor.img");
        assert_eq!(resp, "ok aborted vendor.img");
        let (resp, _) = d.handle_command("stage-file-status vendor.img");
        assert_eq!(resp, "err ota-not-found");
    }

    #[test]
    fn ota_verbs_refuse_in_degraded_mode_and_bad_args() {
        let dir = temp_state_dir("ota-degraded");
        let d = make_daemon(&dir, true);
        let sha = "a".repeat(64);
        let (resp, _) = d.handle_command(&format!(
            "stage-file-begin vendor.img 100 {}",
            sha
        ));
        assert_eq!(resp, "err degraded-mode");
        let (resp, _) = d.handle_command("write-vendor-image vendor.img b");
        assert_eq!(resp, "err degraded-mode");
        let d = make_daemon(&dir, false);
        let (resp, _) = d.handle_command("stage-file-begin vendor.img notanumber x");
        assert_eq!(resp, "err invalid-args");
        let (resp, _) = d.handle_command("stage-file-begin ../escape 100 x");
        assert_eq!(resp, "err ota-invalid-name");
        let (resp, _) = d.handle_command("write-vendor-image vendor.img c");
        assert_eq!(resp, "err invalid-args");
        let (resp, _) = d.handle_command("write-vendor-image never-staged.img b");
        assert_eq!(resp, "err ota-not-staged");
    }
}
