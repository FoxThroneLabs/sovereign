//! OTA survival verbs (sovereignd v0.8.0 groundwork) — the daemon
//! half of OTA survival Option 2 (spec:
//! drawer/ota-survival-build-plan-2026-10-30.md, build sequence
//! part 1). Two verbs:
//!
//! - `stage-file`: the app streams a vendor image into the daemon's
//!   state dir in chunks (the 1 MiB exec-frame cap rules out pushing
//!   an 800 MB image through exec stdin). Begin declares the total
//!   size and SHA-256 up front; every chunk appends to a `.part`
//!   file; finish re-checks size AND full-file hash before the
//!   staged file is allowed to exist under its final name, and
//!   records the verified hash in a `.sha256` sidecar the write
//!   verb then stands on.
//! - `write-vendor-image`: writes a staged, hash-verified image to
//!   the NON-running slot's vendor partition. Gates run BEFORE the
//!   target is ever opened for writing, in this order: the running
//!   slot must be determinable and must differ from the target slot
//!   (hard refusal — a daemon that cannot tell which slot is live
//!   writes nothing); the staged file's hash must match its
//!   sidecar; the staged size must equal the partition size
//!   EXACTLY. Then: sequential write, fsync, close, re-open, FULL
//!   readback hash, compare. Any readback mismatch reports the
//!   slot UNPATCHED — never half-done silently. Every step is
//!   logged by the caller (main.rs) to daemon.log.
//!
//! Deliberately NOT here: a policy stage (the block_device grant
//! this write needs on-device is a separate, later rung — until it
//! lands, opening the partition fails closed with an io error and
//! the verb says so), slot detection for the app, and any app-side
//! wiring. This module is the guarded write path and nothing else.
//!
//! The core write function takes explicit paths, so the VM test
//! suite exercises the full guardrail chain against temp files
//! standing in for the partition.

use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};

use crate::sha256::{hex_encode, Sha256};

/// Subdirectory of the daemon state dir holding OTA staging.
pub const STAGE_DIR_NAME: &str = "ota-stage";
/// Largest image a staging session may declare (vendor images on
/// the target device are ~0.8 GB; 2 GiB leaves honest headroom
/// without letting a peer fill the disk by declaration alone).
pub const MAX_STAGED_SIZE: u64 = 2 * 1024 * 1024 * 1024;
/// Streaming buffer for hashing and the partition write (1 MiB).
const IO_BUFFER: usize = 1024 * 1024;

/// A staging session's declared shape, persisted in `<name>.meta`
/// next to the `.part` file so the session survives across the
/// one-connection-per-verb protocol.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StageMeta {
    pub total_size: u64,
    pub sha256_hex: String,
}

impl StageMeta {
    fn render(&self) -> String {
        format!("size={} sha256={}\n", self.total_size, self.sha256_hex)
    }

    fn parse(text: &str) -> Option<StageMeta> {
        let mut size: Option<u64> = None;
        let mut sha: Option<String> = None;
        for tok in text.split_whitespace() {
            if let Some(v) = tok.strip_prefix("size=") {
                size = v.parse().ok();
            } else if let Some(v) = tok.strip_prefix("sha256=") {
                sha = Some(v.to_string());
            }
        }
        match (size, sha) {
            (Some(total_size), Some(sha256_hex)) if valid_sha256_hex(&sha256_hex) => {
                Some(StageMeta { total_size, sha256_hex })
            }
            _ => None,
        }
    }
}

/// A stage name is a plain file name: no separators, no parent
/// references, no leading dot. Anything else is refused before it
/// touches the filesystem.
pub fn valid_stage_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 64
        && !name.starts_with('.')
        && !name.contains("..")
        && name
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-' || c == '_')
}

fn valid_sha256_hex(s: &str) -> bool {
    s.len() == 64
        && s.chars()
            .all(|c| c.is_ascii_digit() || ('a'..='f').contains(&c))
}

pub fn stage_dir(state_dir: &Path) -> PathBuf {
    state_dir.join(STAGE_DIR_NAME)
}

fn part_path(state_dir: &Path, name: &str) -> PathBuf {
    stage_dir(state_dir).join(format!("{}.part", name))
}

fn meta_path(state_dir: &Path, name: &str) -> PathBuf {
    stage_dir(state_dir).join(format!("{}.meta", name))
}

/// The final, hash-verified staged file.
pub fn staged_path(state_dir: &Path, name: &str) -> PathBuf {
    stage_dir(state_dir).join(name)
}

fn sidecar_path(state_dir: &Path, name: &str) -> PathBuf {
    stage_dir(state_dir).join(format!("{}.sha256", name))
}

/// Read a staging session's declared shape, if one is open.
pub fn read_stage_meta(state_dir: &Path, name: &str) -> Option<StageMeta> {
    let text = fs::read_to_string(meta_path(state_dir, name)).ok()?;
    StageMeta::parse(&text)
}

/// The hash a finished staging session verified, recorded by
/// `finish_stage` in the sidecar the write verb stands on.
pub fn read_staged_hash(state_dir: &Path, name: &str) -> Option<String> {
    let text = fs::read_to_string(sidecar_path(state_dir, name)).ok()?;
    let sha = text.trim().to_string();
    if valid_sha256_hex(&sha) {
        Some(sha)
    } else {
        None
    }
}

/// `stage-file-begin`: open a staging session. Any previous
/// session under the same name (finished or not) is discarded —
/// a begin is a restart, never an append onto unknown bytes.
pub fn begin_stage(
    state_dir: &Path,
    name: &str,
    total_size: u64,
    sha256_hex: &str,
) -> Result<StageMeta, String> {
    if !valid_stage_name(name) {
        return Err("err ota-invalid-name".to_string());
    }
    if total_size == 0 || total_size > MAX_STAGED_SIZE {
        return Err("err ota-invalid-size".to_string());
    }
    if !valid_sha256_hex(sha256_hex) {
        return Err("err ota-invalid-hash".to_string());
    }
    let dir = stage_dir(state_dir);
    fs::create_dir_all(&dir).map_err(|e| format!("err ota-io {}", e))?;
    let meta = StageMeta {
        total_size,
        sha256_hex: sha256_hex.to_string(),
    };
    // Fresh empty .part, then the meta that describes it.
    File::create(part_path(state_dir, name)).map_err(|e| format!("err ota-io {}", e))?;
    fs::write(meta_path(state_dir, name), meta.render())
        .map_err(|e| format!("err ota-io {}", e))?;
    let _ = fs::remove_file(staged_path(state_dir, name));
    let _ = fs::remove_file(sidecar_path(state_dir, name));
    Ok(meta)
}

/// Append one chunk to an open staging session; returns the new
/// received byte count. A chunk that would exceed the declared
/// total is refused whole — the session's byte count must never
/// pass its declaration.
pub fn append_chunk(state_dir: &Path, name: &str, bytes: &[u8]) -> Result<u64, String> {
    let meta = read_stage_meta(state_dir, name).ok_or("err ota-no-session")?;
    let part = part_path(state_dir, name);
    let current = fs::metadata(&part).map(|m| m.len()).unwrap_or(0);
    if current + bytes.len() as u64 > meta.total_size {
        return Err("err ota-chunk-overflow".to_string());
    }
    let mut f = OpenOptions::new()
        .append(true)
        .open(&part)
        .map_err(|e| format!("err ota-io {}", e))?;
    f.write_all(bytes).map_err(|e| format!("err ota-io {}", e))?;
    Ok(current + bytes.len() as u64)
}

/// `stage-file-finish`: the staged bytes earn their final name
/// only by matching the declaration exactly — size first, then a
/// full-file SHA-256 after an fsync. On any mismatch the session
/// stays open (the caller may abort or re-begin); nothing is
/// renamed into place.
pub fn finish_stage(state_dir: &Path, name: &str) -> Result<(u64, String), String> {
    let meta = read_stage_meta(state_dir, name).ok_or("err ota-no-session")?;
    let part = part_path(state_dir, name);
    let len = fs::metadata(&part)
        .map(|m| m.len())
        .map_err(|e| format!("err ota-io {}", e))?;
    if len != meta.total_size {
        return Err(format!(
            "err ota-size-mismatch staged={} declared={}",
            len, meta.total_size
        ));
    }
    {
        let f = File::open(&part).map_err(|e| format!("err ota-io {}", e))?;
        f.sync_all().map_err(|e| format!("err ota-io {}", e))?;
    }
    let got = hash_file(&part).map_err(|e| format!("err ota-io {}", e))?;
    if got != meta.sha256_hex {
        return Err("err ota-hash-mismatch".to_string());
    }
    fs::rename(&part, staged_path(state_dir, name))
        .map_err(|e| format!("err ota-io {}", e))?;
    fs::write(sidecar_path(state_dir, name), format!("{}\n", got))
        .map_err(|e| format!("err ota-io {}", e))?;
    let _ = fs::remove_file(meta_path(state_dir, name));
    Ok((len, got))
}

/// `stage-file-abort`: discard a session and any finished file
/// under the name. Idempotent.
pub fn abort_stage(state_dir: &Path, name: &str) -> Result<(), String> {
    if !valid_stage_name(name) {
        return Err("err ota-invalid-name".to_string());
    }
    let _ = fs::remove_file(part_path(state_dir, name));
    let _ = fs::remove_file(meta_path(state_dir, name));
    let _ = fs::remove_file(staged_path(state_dir, name));
    let _ = fs::remove_file(sidecar_path(state_dir, name));
    Ok(())
}

/// Stream a full-file SHA-256 (hex) without loading it in memory.
pub fn hash_file(path: &Path) -> io::Result<String> {
    let mut f = File::open(path)?;
    let mut h = Sha256::new();
    let mut buf = vec![0u8; IO_BUFFER];
    loop {
        let n = f.read(&mut buf)?;
        if n == 0 {
            break;
        }
        h.update(&buf[..n]);
    }
    Ok(hex_encode(&h.finalize()))
}

/// The running slot from a kernel cmdline: Pixel A/B devices carry
/// `androidboot.slot_suffix=_a` (or `_b`). Returns 'a' / 'b', or
/// None when the cmdline does not say — and None is a refusal
/// downstream, never a guess.
pub fn parse_slot_suffix(cmdline: &str) -> Option<char> {
    for tok in cmdline.split(|c: char| c.is_whitespace() || c == '\0') {
        if let Some(v) = tok.strip_prefix("androidboot.slot_suffix=") {
            let v = v.strip_prefix('_').unwrap_or(v);
            if v == "a" || v == "b" {
                return v.chars().next();
            }
            return None;
        }
    }
    None
}

/// The running slot of THIS device, from /proc/cmdline.
pub fn running_slot() -> Option<char> {
    let text = fs::read_to_string("/proc/cmdline").ok()?;
    parse_slot_suffix(&text)
}

/// The by-name partition node for a slot's vendor partition.
pub fn vendor_partition_path(slot: char) -> String {
    format!("/dev/block/by-name/vendor_{}", slot)
}

/// A target's size in bytes. Regular files report their length;
/// block devices report 0 through metadata, so fall back to
/// BLKGETSIZE64. Any failure is an io error — size is a gate, and
/// an unknown size never passes it.
fn target_size(path: &Path) -> io::Result<u64> {
    let f = File::open(path)?;
    let len = f.metadata()?.len();
    if len > 0 {
        return Ok(len);
    }
    #[cfg(target_os = "linux")]
    {
        use std::os::unix::io::AsRawFd;
        const BLKGETSIZE64: libc::c_ulong = 0x8008_1272;
        let mut size: u64 = 0;
        let rc = unsafe {
            libc::ioctl(
                f.as_raw_fd(),
                // musl declares ioctl's request as c_int, glibc as
                // c_ulong; `as _` lands the same bits on both.
                BLKGETSIZE64 as _,
                &mut size as *mut u64 as *mut libc::c_void,
            )
        };
        if rc == 0 && size > 0 {
            return Ok(size);
        }
    }
    Ok(0)
}

/// The guarded write at the heart of `write-vendor-image`, with
/// explicit paths so VM tests can stand temp files in for the
/// partition. Gates, in order, all BEFORE the target opens for
/// writing:
/// 1. `running` must be known and must differ from `target_slot`
///    (a same-slot or unknown-slot write is refused untouched).
/// 2. The staged file's full hash must equal `expected_sha256`.
/// 3. The staged size must equal the target size exactly.
/// Then the write itself: sequential copy, fsync, close, re-open,
/// full readback hash. A readback mismatch is reported as the
/// slot being UNPATCHED — the caller must never claim otherwise.
/// On success returns the readback hash (== expected).
pub fn write_image_to_target(
    staged: &Path,
    target: &Path,
    target_slot: char,
    running: Option<char>,
    expected_sha256: &str,
) -> Result<String, String> {
    // Gate 1: the running slot is never a target.
    match running {
        None => return Err("err ota-slot-unknown".to_string()),
        Some(r) if r == target_slot => {
            return Err("err ota-running-slot".to_string());
        }
        _ => {}
    }
    // Gate 2: the staged bytes are the verified bytes.
    let staged_hash = hash_file(staged).map_err(|e| format!("err ota-io {}", e))?;
    if staged_hash != expected_sha256 {
        return Err("err ota-staged-hash-mismatch".to_string());
    }
    // Gate 3: exact size — no truncation, no short image padded
    // out, ever.
    let staged_len = fs::metadata(staged)
        .map(|m| m.len())
        .map_err(|e| format!("err ota-io {}", e))?;
    let part_len = target_size(target).map_err(|e| format!("err ota-io {}", e))?;
    if staged_len != part_len {
        return Err(format!(
            "err ota-size-mismatch staged={} partition={}",
            staged_len, part_len
        ));
    }
    // Sequential write, then fsync before close.
    {
        let mut src = File::open(staged).map_err(|e| format!("err ota-io {}", e))?;
        let mut dst = OpenOptions::new()
            .write(true)
            .open(target)
            .map_err(|e| format!("err ota-io {}", e))?;
        let mut buf = vec![0u8; IO_BUFFER];
        loop {
            let n = src.read(&mut buf).map_err(|e| format!("err ota-io {}", e))?;
            if n == 0 {
                break;
            }
            dst.write_all(&buf[..n])
                .map_err(|e| format!("err ota-io {}", e))?;
        }
        dst.sync_all().map_err(|e| format!("err ota-io {}", e))?;
    }
    // Full readback verification: what is ON the target now must
    // hash to the staged image's hash, or the slot is UNPATCHED.
    let readback = hash_file(target).map_err(|e| format!("err ota-io {}", e))?;
    if readback != expected_sha256 {
        return Err(format!(
            "err ota-readback-mismatch slot={} status=UNPATCHED",
            target_slot
        ));
    }
    Ok(readback)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicU32, Ordering};

    static COUNTER: AtomicU32 = AtomicU32::new(0);

    fn temp_dir(tag: &str) -> PathBuf {
        let n = COUNTER.fetch_add(1, Ordering::SeqCst);
        let dir = std::env::temp_dir().join(format!(
            "sovereignd-ota-test-{}-{}-{}",
            std::process::id(),
            tag,
            n
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn sha_hex(data: &[u8]) -> String {
        hex_encode(&crate::sha256::sha256(data))
    }

    #[test]
    fn slot_suffix_parsing_is_strict() {
        assert_eq!(
            parse_slot_suffix("console=ttyS1 androidboot.slot_suffix=_b androidboot.hardware=panther"),
            Some('b')
        );
        assert_eq!(parse_slot_suffix("androidboot.slot_suffix=_a"), Some('a'));
        assert_eq!(parse_slot_suffix("androidboot.slot_suffix=a"), Some('a'));
        // Unknown or malformed values refuse, never guess.
        assert_eq!(parse_slot_suffix("androidboot.slot_suffix=_c"), None);
        assert_eq!(parse_slot_suffix("androidboot.slot_suffix="), None);
        assert_eq!(parse_slot_suffix("no slot info at all"), None);
        assert_eq!(vendor_partition_path('b'), "/dev/block/by-name/vendor_b");
    }

    #[test]
    fn stage_names_are_confined_to_plain_file_names() {
        assert!(valid_stage_name("vendor.img"));
        assert!(valid_stage_name("ota-2026-11_a"));
        assert!(!valid_stage_name(""));
        assert!(!valid_stage_name("../escape"));
        assert!(!valid_stage_name("a/b"));
        assert!(!valid_stage_name(".hidden"));
        assert!(!valid_stage_name("a..b"));
    }

    #[test]
    fn staging_round_trip_verifies_size_and_hash() {
        let dir = temp_dir("round-trip");
        let payload: Vec<u8> = (0..70_000u32).map(|i| (i % 251) as u8).collect();
        let sha = sha_hex(&payload);
        begin_stage(&dir, "vendor.img", payload.len() as u64, &sha).unwrap();
        // Two chunks, neither crossing the declared total.
        let n = append_chunk(&dir, "vendor.img", &payload[..30_000]).unwrap();
        assert_eq!(n, 30_000);
        let n = append_chunk(&dir, "vendor.img", &payload[30_000..]).unwrap();
        assert_eq!(n, 70_000);
        // One byte too many is refused whole.
        assert_eq!(
            append_chunk(&dir, "vendor.img", b"x"),
            Err("err ota-chunk-overflow".to_string())
        );
        let (len, got) = finish_stage(&dir, "vendor.img").unwrap();
        assert_eq!(len, 70_000);
        assert_eq!(got, sha);
        assert_eq!(fs::read(staged_path(&dir, "vendor.img")).unwrap(), payload);
        assert_eq!(read_staged_hash(&dir, "vendor.img").unwrap(), sha);
        // The session is closed: a second finish finds nothing.
        assert_eq!(
            finish_stage(&dir, "vendor.img"),
            Err("err ota-no-session".to_string())
        );
    }

    #[test]
    fn finish_refuses_a_short_or_corrupt_stage() {
        let dir = temp_dir("short");
        let payload = b"hello ota";
        begin_stage(&dir, "v.img", 100, &sha_hex(payload)).unwrap();
        append_chunk(&dir, "v.img", payload).unwrap();
        // Short of the declared size: refused, nothing renamed.
        match finish_stage(&dir, "v.img") {
            Err(e) => assert!(e.starts_with("err ota-size-mismatch"), "{}", e),
            Ok(_) => panic!("short stage must not finish"),
        }
        assert!(!staged_path(&dir, "v.img").exists());

        let dir = temp_dir("corrupt");
        begin_stage(&dir, "v.img", 4, &sha_hex(b"good")).unwrap();
        append_chunk(&dir, "v.img", b"baad").unwrap();
        assert_eq!(
            finish_stage(&dir, "v.img"),
            Err("err ota-hash-mismatch".to_string())
        );
        assert!(!staged_path(&dir, "v.img").exists());
    }

    #[test]
    fn write_refuses_the_running_slot_and_unknown_slot() {
        let dir = temp_dir("running-slot");
        let img = vec![7u8; 4096];
        let staged = dir.join("staged.img");
        fs::write(&staged, &img).unwrap();
        let target = dir.join("partition.bin");
        fs::write(&target, vec![0u8; 4096]).unwrap();
        let sha = sha_hex(&img);
        assert_eq!(
            write_image_to_target(&staged, &target, 'a', Some('a'), &sha),
            Err("err ota-running-slot".to_string())
        );
        assert_eq!(
            write_image_to_target(&staged, &target, 'b', None, &sha),
            Err("err ota-slot-unknown".to_string())
        );
        // Both refusals happen before the target is opened: the
        // partition stand-in is byte-untouched.
        assert_eq!(fs::read(&target).unwrap(), vec![0u8; 4096]);
    }

    #[test]
    fn write_refuses_size_and_hash_mismatch_before_writing() {
        let dir = temp_dir("gates");
        let img = vec![9u8; 4096];
        let staged = dir.join("staged.img");
        fs::write(&staged, &img).unwrap();
        let sha = sha_hex(&img);
        // Partition one byte short: exact-size gate fires.
        let target = dir.join("partition.bin");
        fs::write(&target, vec![0u8; 4095]).unwrap();
        match write_image_to_target(&staged, &target, 'b', Some('a'), &sha) {
            Err(e) => assert!(e.starts_with("err ota-size-mismatch"), "{}", e),
            Ok(_) => panic!("size mismatch must not write"),
        }
        assert_eq!(fs::read(&target).unwrap(), vec![0u8; 4095]);
        // Right size, wrong expected hash: staged-hash gate fires.
        let target = dir.join("partition2.bin");
        fs::write(&target, vec![0u8; 4096]).unwrap();
        assert_eq!(
            write_image_to_target(&staged, &target, 'b', Some('a'), &sha_hex(b"other")),
            Err("err ota-staged-hash-mismatch".to_string())
        );
        assert_eq!(fs::read(&target).unwrap(), vec![0u8; 4096]);
    }

    #[test]
    fn write_happy_path_lands_and_reads_back() {
        let dir = temp_dir("happy");
        let img: Vec<u8> = (0..100_000u32).map(|i| (i % 253) as u8).collect();
        let staged = dir.join("staged.img");
        fs::write(&staged, &img).unwrap();
        // The partition stand-in starts as same-size junk: the
        // write must replace every byte, and the readback hash
        // must be the staged image's.
        let target = dir.join("partition.bin");
        fs::write(&target, vec![0xEEu8; 100_000]).unwrap();
        let sha = sha_hex(&img);
        let readback =
            write_image_to_target(&staged, &target, 'b', Some('a'), &sha).unwrap();
        assert_eq!(readback, sha);
        assert_eq!(fs::read(&target).unwrap(), img);
    }
}
