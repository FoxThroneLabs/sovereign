//! sovereignd — Sovereign Alpha Core daemon, Stage 1.
//!
//! Original code, written from the Alpha Core daemon design doc
//! (`alpha-core-daemon-design.md`), which is the specification for this
//! program. Design rules implemented here, by section:
//!
//! - §2: single instance (O_EXCL pidfile + "is that PID really sovereignd"
//!   check before trusting it), stale-socket discipline, own log file.
//! - §3: filesystem Unix socket in a 0700 root-owned directory (never
//!   /dev/socket, never abstract), socket file 0660, SO_PEERCRED on every
//!   connection (uid must be 0), then a per-install token handshake:
//!   daemon sends a fresh nonce, client answers HMAC-SHA256(token, nonce)
//!   so the token itself never crosses the socket in reusable form.
//! - §5: allow-list protocol only — a fixed set of versioned verbs, length-
//!   framed, size-capped, read-timeouts, every request audit-logged. There
//!   is deliberately NO verb that runs a command or a shell.
//! - Rescue Guard contract: if the Core module's `degraded` flag file is
//!   present at start, the daemon runs in reduced mode (status/ping/
//!   boot-state/shutdown only) until the flag clears on a healthy boot.
//!
//! The launcher is the Sovereign Core module's service.sh:
//!   sovereignd --socket sovereignd --token-file /data/adb/sovereign/token
//! `--socket` is a NAME: the socket file is <state-dir>/<name>.sock.

mod sha256;

use sha256::{ct_eq, hex_decode, hex_encode, hmac_sha256};
use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Write};
use std::os::unix::fs::PermissionsExt;
use std::os::unix::io::AsRawFd;
use std::os::unix::net::{UnixListener, UnixStream};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

const PROTOCOL_VERSION: u32 = 1;
const DEFAULT_STATE_DIR: &str = "/data/adb/sovereign";
const MAX_AUTH_FRAME: usize = 4096;
const MAX_CMD_FRAME: usize = 65536;
const IO_TIMEOUT: Duration = Duration::from_secs(5);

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
// Daemon state
// ---------------------------------------------------------------------------

struct Daemon {
    state_dir: PathBuf,
    socket_path: PathBuf,
    pid_path: PathBuf,
    log: Logger,
    token_key: Vec<u8>,
    degraded: bool,
    started: Instant,
}

impl Daemon {
    fn boot_attempts(&self) -> Option<String> {
        read_file_trimmed(&self.state_dir.join("boot_attempts"))
    }

    fn status_line(&self) -> String {
        format!(
            "ok version={} protocol={} mode={} pid={} uptime_s={} boot_attempts={}",
            env!("CARGO_PKG_VERSION"),
            PROTOCOL_VERSION,
            if self.degraded { "degraded" } else { "full" },
            std::process::id(),
            self.started.elapsed().as_secs(),
            self.boot_attempts().unwrap_or_else(|| "unknown".to_string())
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
                    self.degraded
                ),
                true,
            ),
            "shutdown" => ("ok bye".to_string(), false),
            "get-log-tail" => {
                if self.degraded {
                    return ("err degraded-mode".to_string(), true);
                }
                let n: usize = arg.parse().unwrap_or(50).clamp(1, 200);
                let text = fs::read_to_string(self.state_dir.join("daemon.log"))
                    .unwrap_or_default();
                let lines: Vec<&str> = text.lines().collect();
                let start = lines.len().saturating_sub(n);
                (format!("ok {}", lines[start..].join("\n")), true)
            }
            "" => ("err empty-command".to_string(), true),
            _ => ("err unknown-command".to_string(), true),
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
        if cred.uid != 0 {
            self.log.log(&format!(
                "connection denied: uid={} pid={} (root-only)",
                cred.uid, cred.pid
            ));
            let _ = write_frame(&mut stream, b"err root-only");
            return;
        }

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
        let (response, keep_running) = self.handle_command(&cmd);
        self.log.log(&format!("cmd verb={} pid={}", verb, cred.pid));
        let _ = write_frame(&mut stream, response.as_bytes());
        if !keep_running {
            SHUTDOWN.store(true, Ordering::SeqCst);
        }
    }
}

// ---------------------------------------------------------------------------
// Startup
// ---------------------------------------------------------------------------

struct Args {
    socket_name: String,
    token_file: PathBuf,
    state_dir: PathBuf,
}

fn parse_args() -> Result<Args, String> {
    let mut args = Args {
        socket_name: "sovereignd".to_string(),
        token_file: PathBuf::from(DEFAULT_STATE_DIR).join("token"),
        state_dir: PathBuf::from(DEFAULT_STATE_DIR),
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
            "--version" => {
                println!("sovereignd {} protocol {}", env!("CARGO_PKG_VERSION"), PROTOCOL_VERSION);
                std::process::exit(0);
            }
            "--help" => {
                println!("usage: sovereignd [--socket NAME] [--token-file PATH] [--state-dir PATH]");
                std::process::exit(0);
            }
            other => return Err(format!("unknown argument: {}", other)),
        }
        i += 1;
    }
    Ok(args)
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

    let degraded = args.state_dir.join("degraded").exists();
    let socket_path = args.state_dir.join(format!("{}.sock", args.socket_name));
    // We hold the pidfile, so a leftover socket file is stale by definition.
    let _ = fs::remove_file(&socket_path);
    let listener = match UnixListener::bind(&socket_path) {
        Ok(l) => l,
        Err(e) => {
            log.log(&format!("socket bind failed: {}", e));
            let _ = fs::remove_file(&pid_path);
            std::process::exit(1);
        }
    };
    let _ = fs::set_permissions(&socket_path, fs::Permissions::from_mode(0o660));
    let _ = listener.set_nonblocking(true);

    let daemon = Daemon {
        state_dir: args.state_dir.clone(),
        socket_path: socket_path.clone(),
        pid_path: pid_path.clone(),
        log,
        token_key,
        degraded,
        started: Instant::now(),
    };
    daemon.log.log(&format!(
        "sovereignd {} starting (protocol {}, mode={})",
        env!("CARGO_PKG_VERSION"),
        PROTOCOL_VERSION,
        if degraded { "degraded" } else { "full" }
    ));

    while !SHUTDOWN.load(Ordering::SeqCst) {
        match listener.accept() {
            Ok((stream, _addr)) => daemon.handle_client(stream),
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
    let _ = fs::remove_file(&daemon.socket_path);
    // Only remove the pidfile if it is still ours.
    if read_file_trimmed(&daemon.pid_path).and_then(|s| s.parse::<u32>().ok())
        == Some(std::process::id())
    {
        let _ = fs::remove_file(&daemon.pid_path);
    }
}
