//! su — the Sovereign su shim (crate `sovereign-su`, Stage 3).
//!
//! Original code. This binary is a CLIENT: it owns no privilege of its
//! own. It presents the classic `su` command surface, packages the
//! request, and hands it to sovereignd over the daemon's authenticated
//! socket (SO_PEERCRED + HMAC token handshake — see sovereignd's
//! main.rs). The daemon runs the command as root and streams the stdio
//! back; this shim prints it live and exits with the remote exit code.
//!
//! Surface covered (everything runs as root; a user token is accepted
//! and ignored, exactly like the surface callers expect):
//!   su -c <cmd> [user]      su <user> -c <cmd>      su -c <cmd...>
//!   su | su - | su --login | su <user>   -> an interactive request is
//!   mapped to /system/bin/sh with this process's stdin delivered as
//!   one payload (the daemon's exec protocol is command/response;
//!   there is no TTY forwarding in this revision).
//!
//! Environment overrides (used by tests and recovery shells):
//!   SOVEREIGN_SOCKET      '@name' = abstract socket, else a fs path
//!                         (default: @sovereignd)
//!   SOVEREIGN_TOKEN_FILE  token hex file (default:
//!                         /dev/sovereign/token)

mod b64;
mod sha256;

use sha256::{hex_decode, hex_encode, hmac_sha256};
use std::env;
use std::fs;
use std::io::{self, IsTerminal, Read, Write};
#[cfg(target_os = "linux")]
use std::os::linux::net::SocketAddrExt as _;
#[cfg(target_os = "android")]
use std::os::android::net::SocketAddrExt as _;
use std::os::unix::net::{SocketAddr, UnixStream};

const MAX_FRAME: usize = 1024 * 1024;
const MAX_STDIN_FRAME: usize = 1024 * 1024;
const DEFAULT_SOCKET: &str = "@sovereignd";
const DEFAULT_TOKEN_FILE: &str = "/dev/sovereign/token";
const SHELL: &str = "/system/bin/sh";

// ---------------------------------------------------------------------------
// Framing: 4-byte big-endian length + payload (same wire as sovereignd)
// ---------------------------------------------------------------------------

fn write_frame(stream: &mut UnixStream, payload: &[u8]) -> io::Result<()> {
    let len = payload.len() as u32;
    stream.write_all(&len.to_be_bytes())?;
    stream.write_all(payload)?;
    stream.flush()
}

fn read_frame(stream: &mut UnixStream) -> io::Result<Vec<u8>> {
    let mut len_buf = [0u8; 4];
    stream.read_exact(&mut len_buf)?;
    let len = u32::from_be_bytes(len_buf) as usize;
    if len > MAX_FRAME {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "frame too large",
        ));
    }
    let mut buf = vec![0u8; len];
    stream.read_exact(&mut buf)?;
    Ok(buf)
}

// ---------------------------------------------------------------------------
// Argument surface
// ---------------------------------------------------------------------------

/// Join the tokens after `-c` into the one command string `sh -c` will
/// run. One token is the string itself; two tokens whose first contains
/// a space are `<cmd> <user>` (the user is dropped); anything else is
/// the split form `su -c ls -la` and is joined with spaces.
fn join_command(rest: &[String]) -> String {
    match rest.len() {
        0 => String::new(),
        1 => rest[0].clone(),
        2 if rest[0].contains(' ') => rest[0].clone(),
        _ => rest.join(" "),
    }
}

/// Map the su surface to the daemon argv: [shell, "-c", cmd] or [shell].
fn parse_args(args: &[String]) -> Vec<String> {
    let mut shell = SHELL.to_string();
    let mut i = 0;
    while i < args.len() {
        match args[i].as_str() {
            "-c" => {
                let cmd = join_command(&args[i + 1..]);
                return vec![shell, "-c".to_string(), cmd];
            }
            "-s" => {
                if i + 1 < args.len() {
                    shell = args[i + 1].clone();
                    i += 2;
                    continue;
                }
                i += 1;
            }
            // Login/preserve-environment spellings: accepted, same shell.
            "-" | "-l" | "--login" | "-m" | "-p" | "--preserve-environment" => i += 1,
            // First bare token is the user name; root is the only
            // identity the daemon serves, so it is accepted and ignored.
            _ => i += 1,
        }
    }
    vec![shell]
}

// ---------------------------------------------------------------------------
// Request JSON (hand-built; the daemon parses it with a strict parser,
// so escaping here must be exact)
// ---------------------------------------------------------------------------

fn json_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 2);
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => out.push_str(&format!("\\u{:04x}", c as u32)),
            c => out.push(c),
        }
    }
    out
}

fn build_exec_json(argv: &[String], cwd: Option<&str>) -> String {
    let mut out = String::from("{\"argv\":[");
    for (i, a) in argv.iter().enumerate() {
        if i > 0 {
            out.push(',');
        }
        out.push('"');
        out.push_str(&json_escape(a));
        out.push('"');
    }
    out.push(']');
    if let Some(c) = cwd {
        out.push_str(",\"cwd\":\"");
        out.push_str(&json_escape(c));
        out.push('"');
    }
    out.push('}');
    out
}

// ---------------------------------------------------------------------------
// Daemon session
// ---------------------------------------------------------------------------

fn connect() -> io::Result<UnixStream> {
    let target = env::var("SOVEREIGN_SOCKET").unwrap_or_else(|_| DEFAULT_SOCKET.to_string());
    if let Some(name) = target.strip_prefix('@') {
        let addr = SocketAddr::from_abstract_name(name.as_bytes())
            .map_err(|e| io::Error::new(io::ErrorKind::InvalidInput, e))?;
        UnixStream::connect_addr(&addr)
    } else {
        UnixStream::connect(&target)
    }
}

/// The terminal `exit ...` frame's payload -> this process's exit code.
fn parse_exit(rest: &str) -> i32 {
    let rest = rest.trim();
    if rest == "timeout" {
        return 124;
    }
    if let Some(sig) = rest.strip_prefix("signal") {
        let n: i32 = sig.trim().parse().unwrap_or(0);
        return if n > 0 { 128 + n } else { 128 };
    }
    rest.parse::<i32>().unwrap_or(1)
}

fn real_main() -> i32 {
    let args: Vec<String> = env::args().skip(1).collect();
    let argv = parse_args(&args);

    let token_path =
        env::var("SOVEREIGN_TOKEN_FILE").unwrap_or_else(|_| DEFAULT_TOKEN_FILE.to_string());
    let token_hex = match fs::read_to_string(&token_path) {
        Ok(t) => t.trim().to_string(),
        Err(_) => {
            eprintln!("su: cannot read token file {}", token_path);
            return 1;
        }
    };
    let key = match hex_decode(&token_hex) {
        Some(k) if k.len() >= 16 => k,
        _ => {
            eprintln!("su: invalid token in {}", token_path);
            return 1;
        }
    };

    // stdin is delivered to the daemon as one payload, read to EOF
    // first (the wire protocol's shape). Capped at the daemon's cap.
    // The read runs only when stdin is NOT a terminal: on a real
    // terminal EOF never arrives, so an interactive `su` would wait
    // forever before even connecting (the attempt-21 hang). A
    // terminal caller gets an empty payload; pipes and files keep
    // the preload exactly as before.
    let mut stdin_payload = Vec::new();
    if !io::stdin().is_terminal() {
        let stdin = io::stdin();
        let mut lock = stdin.lock();
        let _ = lock
            .by_ref()
            .take((MAX_STDIN_FRAME + 1) as u64)
            .read_to_end(&mut stdin_payload);
        stdin_payload.truncate(MAX_STDIN_FRAME);
    }
    let cwd = env::current_dir()
        .ok()
        .map(|p| p.to_string_lossy().into_owned());

    let mut stream = match connect() {
        Ok(s) => s,
        Err(_) => {
            eprintln!("su: sovereignd unreachable");
            return 1;
        }
    };

    // Handshake: expect `nonce <hex>`, answer `auth <HMAC(token,nonce)>`.
    // A refusal arrives as a plain `err ...` frame in the nonce's place.
    let nonce_frame = match read_frame(&mut stream) {
        Ok(f) => f,
        Err(_) => {
            eprintln!("su: sovereignd unreachable");
            return 1;
        }
    };
    let nonce_text = String::from_utf8_lossy(&nonce_frame).to_string();
    if nonce_text.starts_with("err ") || nonce_text == "err" {
        eprintln!("su: {}", nonce_text);
        return 1;
    }
    let nonce = match nonce_text
        .strip_prefix("nonce ")
        .map(str::trim)
        .and_then(hex_decode)
    {
        Some(n) => n,
        None => {
            eprintln!("su: sovereignd unreachable");
            return 1;
        }
    };
    let mac = hex_encode(&hmac_sha256(&key, &nonce));
    // From here a write can race a daemon refusal (bad auth, forbidden):
    // ignore write errors and let the reply frame say what happened.
    let _ = write_frame(&mut stream, format!("auth {}", mac).as_bytes());
    let json = build_exec_json(&argv, cwd.as_deref());
    let _ = write_frame(&mut stream, format!("exec {}", json).as_bytes());
    let _ = write_frame(&mut stream, &stdin_payload);

    let stdout = io::stdout();
    let stderr = io::stderr();
    loop {
        let frame = match read_frame(&mut stream) {
            Ok(f) => f,
            Err(_) => {
                eprintln!("su: connection closed by sovereignd");
                return 1;
            }
        };
        let text = String::from_utf8_lossy(&frame).to_string();
        if let Some(rest) = text.strip_prefix("exit ") {
            return parse_exit(rest);
        }
        if let Some(rest) = text.strip_prefix("out ") {
            match b64::decode(rest) {
                Some(bytes) => {
                    let mut w = stdout.lock();
                    let _ = w.write_all(&bytes);
                    let _ = w.flush();
                }
                None => {
                    eprintln!("su: protocol error");
                    return 1;
                }
            }
            continue;
        }
        if let Some(rest) = text.strip_prefix("err ") {
            match b64::decode(rest) {
                // A base64 payload after `err ` is a stderr chunk.
                Some(bytes) => {
                    let mut w = stderr.lock();
                    let _ = w.write_all(&bytes);
                    let _ = w.flush();
                }
                // Anything else is a protocol error frame, verbatim.
                None => {
                    eprintln!("su: {}", text);
                    return 1;
                }
            }
            continue;
        }
        if text.starts_with("err") {
            eprintln!("su: {}", text);
            return 1;
        }
        eprintln!("su: protocol error");
        return 1;
    }
}

fn main() {
    std::process::exit(real_main());
}

#[cfg(test)]
mod tests {
    use super::*;

    fn v(args: &[&str]) -> Vec<String> {
        args.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn parse_dash_c_single_string() {
        assert_eq!(
            parse_args(&v(&["-c", "id"])),
            vec![SHELL.to_string(), "-c".to_string(), "id".to_string()]
        );
    }

    #[test]
    fn parse_dash_c_with_trailing_user() {
        assert_eq!(
            parse_args(&v(&["-c", "echo hi", "root"])),
            vec![SHELL.to_string(), "-c".to_string(), "echo hi".to_string()]
        );
    }

    #[test]
    fn parse_user_before_dash_c() {
        assert_eq!(
            parse_args(&v(&["root", "-c", "id"])),
            vec![SHELL.to_string(), "-c".to_string(), "id".to_string()]
        );
    }

    #[test]
    fn parse_dash_c_split_form_joins() {
        assert_eq!(
            parse_args(&v(&["-c", "ls", "-la", "/data"])),
            vec![
                SHELL.to_string(),
                "-c".to_string(),
                "ls -la /data".to_string()
            ]
        );
    }

    #[test]
    fn parse_bare_forms_are_a_shell() {
        assert_eq!(parse_args(&v(&[])), vec![SHELL.to_string()]);
        assert_eq!(parse_args(&v(&["-"])), vec![SHELL.to_string()]);
        assert_eq!(parse_args(&v(&["--login"])), vec![SHELL.to_string()]);
        assert_eq!(parse_args(&v(&["root"])), vec![SHELL.to_string()]);
    }

    #[test]
    fn json_escaping_is_exact() {
        assert_eq!(json_escape("a\"b\\c\nd"), "a\\\"b\\\\c\\nd");
        assert_eq!(
            build_exec_json(&v(&["/system/bin/sh", "-c", "echo \"x\""]), Some("/")),
            "{\"argv\":[\"/system/bin/sh\",\"-c\",\"echo \\\"x\\\"\"],\"cwd\":\"/\"}"
        );
    }

    #[test]
    fn exit_parsing() {
        assert_eq!(parse_exit("0"), 0);
        assert_eq!(parse_exit("7"), 7);
        assert_eq!(parse_exit("signal 9"), 137);
        assert_eq!(parse_exit("signal"), 128);
        assert_eq!(parse_exit("timeout"), 124);
    }
}
