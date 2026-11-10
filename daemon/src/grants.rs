//! The Grants door store (Stage 3.5, daemon v0.6.0) — see
//! design/grants-door-design.md §1. Original code.
//!
//! The persisted half of the Grants door: which uids the owner has
//! given a standing root key, plus the capped audit history of
//! every prompt decision. The file lives at
//! `<state-dir>/grants.json`, is written only by the daemon, and is
//! replaced atomically (temp sibling, mode 0600, fsync, rename) so
//! a power cut mid-write can never corrupt the key list. A file
//! that fails to parse or violates the schema is renamed aside to
//! `grants.json.bad-<ts>` and the daemon starts with an EMPTY list:
//! the failure direction is closed (nobody granted), never open.
//!
//! Records carry package NAMES only. Packages.xml has no labels;
//! resolving a uid to a display label is the app's job, app-side.
//!
//! Schema (version 1):
//!   { "version": 1,
//!     "grants":  [ { "uid": 10314, "packages": ["com.example"],
//!                    "granted_at": 1760000000, "last_used": 0,
//!                    "uses": 0 } ],
//!     "history": [ { "ts": 1760000000, "uid": 10314,
//!                    "package": "com.example", "argv": ["id"],
//!                    "verdict": "allow-once" } ] }
//! History verdicts are exactly: allow-once | always | deny |
//! timeout. One-shot ("allow once") grants are memory-only in the
//! daemon proper and never appear here.

use crate::json::Json;
use std::fs::{self, File};
use std::io::{self, Write};
use std::os::unix::fs::PermissionsExt;
use std::path::Path;

pub const GRANTS_FILE: &str = "grants.json";
pub const GRANTS_TMP_FILE: &str = "grants.json.tmp";
pub const HISTORY_CAP: usize = 100;

pub const VERDICT_ALLOW_ONCE: &str = "allow-once";
pub const VERDICT_ALWAYS: &str = "always";
pub const VERDICT_DENY: &str = "deny";
pub const VERDICT_TIMEOUT: &str = "timeout";
pub const VERDICT_CLIENT_GONE: &str = "client-gone";
const VERDICTS: [&str; 5] = [
    VERDICT_ALLOW_ONCE,
    VERDICT_ALWAYS,
    VERDICT_DENY,
    VERDICT_TIMEOUT,
    VERDICT_CLIENT_GONE,
];

#[derive(Debug, Clone, PartialEq)]
pub struct GrantRecord {
    pub uid: u32,
    pub packages: Vec<String>,
    pub granted_at: i64,
    pub last_used: i64,
    pub uses: u64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct HistoryEntry {
    pub ts: i64,
    pub uid: u32,
    pub package: String,
    pub argv: Vec<String>,
    pub verdict: String,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct GrantStore {
    pub grants: Vec<GrantRecord>,
    pub history: Vec<HistoryEntry>,
}

impl GrantStore {
    pub fn has_grant(&self, uid: u32) -> bool {
        self.grants.iter().any(|g| g.uid == uid)
    }

    /// Stamp an admission as a use of the grant. Returns false
    /// when the uid holds no grant (the caller treats that as
    /// "not granted", not as an error).
    pub fn touch(&mut self, uid: u32, now: i64) -> bool {
        match self.grants.iter_mut().find(|g| g.uid == uid) {
            Some(g) => {
                g.last_used = now;
                g.uses += 1;
                true
            }
            None => false,
        }
    }

    /// Insert a fresh grant, or refresh an existing one (a new
    /// "Always" decision replaces the package list and re-stamps
    /// granted_at; the use counters survive a refresh).
    pub fn add_grant(&mut self, uid: u32, packages: Vec<String>, now: i64) {
        match self.grants.iter_mut().find(|g| g.uid == uid) {
            Some(g) => {
                g.packages = packages;
                g.granted_at = now;
                g.last_used = now;
            }
            None => self.grants.push(GrantRecord {
                uid,
                packages,
                granted_at: now,
                last_used: now,
                uses: 0,
            }),
        }
    }

    /// Remove a grant. Returns true when one existed.
    pub fn revoke(&mut self, uid: u32) -> bool {
        let before = self.grants.len();
        self.grants.retain(|g| g.uid != uid);
        self.grants.len() != before
    }

    /// Append a decision to the audit history, keeping only the
    /// most recent HISTORY_CAP entries (FIFO).
    pub fn push_history(&mut self, entry: HistoryEntry) {
        self.history.push(entry);
        if self.history.len() > HISTORY_CAP {
            let excess = self.history.len() - HISTORY_CAP;
            self.history.drain(..excess);
        }
    }
}

// ---------------------------------------------------------------------------
// Serialization
// ---------------------------------------------------------------------------

fn grant_to_json(g: &GrantRecord) -> Json {
    Json::Object(vec![
        ("uid".to_string(), Json::Int(g.uid as i64)),
        (
            "packages".to_string(),
            Json::Array(g.packages.iter().cloned().map(Json::Str).collect()),
        ),
        ("granted_at".to_string(), Json::Int(g.granted_at)),
        ("last_used".to_string(), Json::Int(g.last_used)),
        ("uses".to_string(), Json::Int(g.uses as i64)),
    ])
}

fn history_to_json(e: &HistoryEntry) -> Json {
    Json::Object(vec![
        ("ts".to_string(), Json::Int(e.ts)),
        ("uid".to_string(), Json::Int(e.uid as i64)),
        ("package".to_string(), Json::Str(e.package.clone())),
        (
            "argv".to_string(),
            Json::Array(e.argv.iter().cloned().map(Json::Str).collect()),
        ),
        ("verdict".to_string(), Json::Str(e.verdict.clone())),
    ])
}

pub fn grants_to_json(store: &GrantStore) -> Json {
    Json::Array(store.grants.iter().map(grant_to_json).collect())
}

pub fn history_array_to_json(store: &GrantStore) -> Json {
    Json::Array(store.history.iter().map(history_to_json).collect())
}

pub fn store_to_json(store: &GrantStore) -> Json {
    Json::Object(vec![
        ("version".to_string(), Json::Int(1)),
        ("grants".to_string(), grants_to_json(store)),
        ("history".to_string(), history_array_to_json(store)),
    ])
}

// ---------------------------------------------------------------------------
// Parsing / validation (the daemon reads back only what it wrote;
// anything else is corruption and must fail closed)
// ---------------------------------------------------------------------------

fn json_uid(v: &Json) -> Option<u32> {
    match v.as_int() {
        Some(n) if n >= 0 && n <= u32::MAX as i64 => Some(n as u32),
        _ => None,
    }
}

fn json_string_list(v: &Json) -> Option<Vec<String>> {
    v.as_array()?
        .iter()
        .map(|item| item.as_str().map(str::to_string))
        .collect()
}

pub fn validate_store_json(text: &str) -> Result<GrantStore, String> {
    let root = Json::parse(text).map_err(|e| format!("parse: {}", e))?;
    if root.get("version").and_then(Json::as_int) != Some(1) {
        return Err("version must be 1".to_string());
    }
    let grants_json = root
        .get("grants")
        .and_then(Json::as_array)
        .ok_or("grants must be an array")?;
    let mut grants = Vec::with_capacity(grants_json.len());
    for item in grants_json {
        let uid = item
            .get("uid")
            .and_then(json_uid)
            .ok_or("grant uid missing or out of range")?;
        if grants.iter().any(|g: &GrantRecord| g.uid == uid) {
            return Err(format!("duplicate grant uid {}", uid));
        }
        let packages = item
            .get("packages")
            .and_then(json_string_list)
            .ok_or("grant packages must be a string array")?;
        let granted_at = item
            .get("granted_at")
            .and_then(Json::as_int)
            .ok_or("grant granted_at must be an integer")?;
        let last_used = item
            .get("last_used")
            .and_then(Json::as_int)
            .ok_or("grant last_used must be an integer")?;
        let uses_raw = item
            .get("uses")
            .and_then(Json::as_int)
            .ok_or("grant uses must be an integer")?;
        if uses_raw < 0 {
            return Err("grant uses must be non-negative".to_string());
        }
        grants.push(GrantRecord {
            uid,
            packages,
            granted_at,
            last_used,
            uses: uses_raw as u64,
        });
    }
    // History is audit, not authority: a missing history reads as
    // empty (older or hand-trimmed files stay loadable), but a
    // present one must be well-formed.
    let mut history = Vec::new();
    if let Some(hist_json) = root.get("history") {
        let items = hist_json
            .as_array()
            .ok_or("history must be an array")?;
        for item in items {
            let ts = item
                .get("ts")
                .and_then(Json::as_int)
                .ok_or("history ts must be an integer")?;
            let uid = item
                .get("uid")
                .and_then(json_uid)
                .ok_or("history uid missing or out of range")?;
            let package = item
                .get("package")
                .and_then(Json::as_str)
                .ok_or("history package must be a string")?
                .to_string();
            let argv = item
                .get("argv")
                .and_then(json_string_list)
                .ok_or("history argv must be a string array")?;
            let verdict = item
                .get("verdict")
                .and_then(Json::as_str)
                .ok_or("history verdict must be a string")?;
            if !VERDICTS.contains(&verdict) {
                return Err(format!("unknown history verdict {}", verdict));
            }
            history.push(HistoryEntry {
                ts,
                uid,
                package,
                argv,
                verdict: verdict.to_string(),
            });
        }
        if history.len() > HISTORY_CAP {
            let excess = history.len() - HISTORY_CAP;
            history.drain(..excess);
        }
    }
    Ok(GrantStore { grants, history })
}

// ---------------------------------------------------------------------------
// Load / save
// ---------------------------------------------------------------------------

pub enum LoadResult {
    /// No store file yet: a fresh, empty store.
    Missing(GrantStore),
    /// Parsed and schema-valid.
    Loaded(GrantStore),
    /// Present but unreadable or invalid: the file was renamed
    /// aside to the returned name and the daemon must start EMPTY.
    CorruptRenamed(String),
}

fn rename_bad(state_dir: &Path, now_secs: i64) -> String {
    let name = format!("{}.bad-{}", GRANTS_FILE, now_secs);
    let _ = fs::rename(state_dir.join(GRANTS_FILE), state_dir.join(&name));
    name
}

pub fn load_store(state_dir: &Path, now_secs: i64) -> LoadResult {
    let text = match fs::read_to_string(state_dir.join(GRANTS_FILE)) {
        Ok(t) => t,
        Err(e) if e.kind() == io::ErrorKind::NotFound => {
            return LoadResult::Missing(GrantStore::default());
        }
        Err(_) => return LoadResult::CorruptRenamed(rename_bad(state_dir, now_secs)),
    };
    match validate_store_json(&text) {
        Ok(store) => LoadResult::Loaded(store),
        Err(_) => LoadResult::CorruptRenamed(rename_bad(state_dir, now_secs)),
    }
}

/// Replace the store file atomically: write the temp sibling
/// (mode 0600), fsync, rename over the live file — the same
/// discipline as the Spirit Link policy store.
pub fn save_store(state_dir: &Path, store: &GrantStore) -> io::Result<()> {
    let path = state_dir.join(GRANTS_FILE);
    let tmp = state_dir.join(GRANTS_TMP_FILE);
    let text = store_to_json(store).to_compact_string();
    {
        let mut f = File::create(&tmp)?;
        f.write_all(text.as_bytes())?;
        let _ = fs::set_permissions(&tmp, fs::Permissions::from_mode(0o600));
        let _ = f.sync_all();
    }
    fs::rename(&tmp, &path)
}

// ---------------------------------------------------------------------------
// Startup pruning
// ---------------------------------------------------------------------------

/// Drop grants whose uid no longer resolves to any installed
/// package (the app was uninstalled; standing keys must not
/// outlive their app). The resolver answers per uid: Some(list)
/// is a trustworthy registry read — an empty list prunes, a
/// non-empty list also REFRESHES the stored package names;
/// None means the registry could not be trusted this time, and
/// the grant is KEPT — pruning on a guess could revoke a
/// legitimate key, and the failure direction stays closed
/// without ever being destructive. Returns the pruned uids.
pub fn prune_unresolvable(
    store: &mut GrantStore,
    resolve: &dyn Fn(u32) -> Option<Vec<String>>,
) -> Vec<u32> {
    let mut pruned = Vec::new();
    let mut kept = Vec::with_capacity(store.grants.len());
    for mut g in std::mem::take(&mut store.grants) {
        match resolve(g.uid) {
            Some(pkgs) if !pkgs.is_empty() => {
                g.packages = pkgs;
                kept.push(g);
            }
            Some(_) => pruned.push(g.uid),
            None => kept.push(g),
        }
    }
    store.grants = kept;
    pruned
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU32, Ordering as AtomicOrdering};

    static COUNTER: AtomicU32 = AtomicU32::new(0);

    fn temp_dir(tag: &str) -> PathBuf {
        let n = COUNTER.fetch_add(1, AtomicOrdering::SeqCst);
        let dir = std::env::temp_dir().join(format!(
            "sovereignd-grants-test-{}-{}-{}",
            std::process::id(),
            tag,
            n
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn sample_store() -> GrantStore {
        let mut s = GrantStore::default();
        s.add_grant(10314, vec!["com.sovereignlabs.probe".to_string()], 1000);
        s.add_grant(
            10460,
            vec!["com.sovereign.app".to_string(), "com.sovereign.helper".to_string()],
            2000,
        );
        assert!(s.touch(10314, 3000));
        s.push_history(HistoryEntry {
            ts: 3000,
            uid: 10314,
            package: "com.sovereignlabs.probe".to_string(),
            argv: vec!["id".to_string()],
            verdict: VERDICT_ALWAYS.to_string(),
        });
        s.push_history(HistoryEntry {
            ts: 4000,
            uid: 10999,
            package: String::new(),
            argv: vec!["su".to_string(), "-c".to_string(), "id".to_string()],
            verdict: VERDICT_TIMEOUT.to_string(),
        });
        s
    }

    #[test]
    fn store_roundtrip_through_disk() {
        let dir = temp_dir("roundtrip");
        let store = sample_store();
        save_store(&dir, &store).unwrap();
        // Mode 0600 intent on the live file.
        let mode = fs::metadata(dir.join(GRANTS_FILE))
            .unwrap()
            .permissions()
            .mode()
            & 0o777;
        assert_eq!(mode, 0o600);
        assert!(!dir.join(GRANTS_TMP_FILE).exists(), "temp file must not remain");
        match load_store(&dir, 9999) {
            LoadResult::Loaded(loaded) => assert_eq!(loaded, store),
            LoadResult::Missing(_) => panic!("store must load, not report missing"),
            LoadResult::CorruptRenamed(n) => panic!("store must load, not corrupt ({})", n),
        }
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn missing_file_loads_empty() {
        let dir = temp_dir("missing");
        match load_store(&dir, 9999) {
            LoadResult::Missing(s) => {
                assert!(s.grants.is_empty() && s.history.is_empty());
            }
            _ => panic!("absent file must be Missing"),
        }
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn corrupt_file_renamed_and_starts_empty() {
        let dir = temp_dir("corrupt");
        fs::write(dir.join(GRANTS_FILE), b"garbage{").unwrap();
        match load_store(&dir, 4242) {
            LoadResult::CorruptRenamed(name) => {
                assert_eq!(name, "grants.json.bad-4242");
                assert!(!dir.join(GRANTS_FILE).exists(), "bad file must move aside");
                assert_eq!(
                    fs::read(dir.join(&name)).unwrap(),
                    b"garbage{",
                    "evidence preserved under the bad name"
                );
            }
            _ => panic!("garbage must be CorruptRenamed"),
        }
        // Afterwards the daemon's fresh start is a clean Missing.
        match load_store(&dir, 5555) {
            LoadResult::Missing(s) => assert!(s.grants.is_empty()),
            _ => panic!("post-rename load must be Missing"),
        }
        // Syntactically fine JSON that violates the schema is
        // corruption too (wrong version).
        fs::write(dir.join(GRANTS_FILE), b"{\"version\":2,\"grants\":[]}").unwrap();
        match load_store(&dir, 7777) {
            LoadResult::CorruptRenamed(name) => assert_eq!(name, "grants.json.bad-7777"),
            _ => panic!("schema violation must be CorruptRenamed"),
        }
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn validate_rejects_bad_shapes() {
        assert!(validate_store_json("{}").is_err());
        assert!(validate_store_json("{\"version\":1}").is_err());
        assert!(validate_store_json(
            "{\"version\":1,\"grants\":[{\"uid\":-3,\"packages\":[],\"granted_at\":0,\"last_used\":0,\"uses\":0}]}"
        )
        .is_err());
        // Duplicate uid keys are corruption, not two grants.
        assert!(validate_store_json(
            "{\"version\":1,\"grants\":[\
             {\"uid\":7,\"packages\":[],\"granted_at\":0,\"last_used\":0,\"uses\":0},\
             {\"uid\":7,\"packages\":[],\"granted_at\":0,\"last_used\":0,\"uses\":0}]}"
        )
        .is_err());
        // uses must be a non-negative integer.
        assert!(validate_store_json(
            "{\"version\":1,\"grants\":[{\"uid\":7,\"packages\":[],\"granted_at\":0,\"last_used\":0,\"uses\":\"three\"}]}"
        )
        .is_err());
        // History verdicts come from the closed token set.
        assert!(validate_store_json(
            "{\"version\":1,\"grants\":[],\"history\":[{\"ts\":0,\"uid\":7,\"package\":\"\",\"argv\":[],\"verdict\":\"maybe\"}]}"
        )
        .is_err());
        // The empty store is valid.
        let ok = validate_store_json("{\"version\":1,\"grants\":[],\"history\":[]}").unwrap();
        assert!(ok.grants.is_empty() && ok.history.is_empty());
    }

    #[test]
    fn history_cap_is_fifo() {
        let mut s = GrantStore::default();
        for i in 0..(HISTORY_CAP as i64 + 5) {
            s.push_history(HistoryEntry {
                ts: i,
                uid: 1,
                package: String::new(),
                argv: Vec::new(),
                verdict: VERDICT_DENY.to_string(),
            });
        }
        assert_eq!(s.history.len(), HISTORY_CAP);
        // Entries 0..=4 were evicted; the oldest survivor is ts=5.
        assert_eq!(s.history.first().unwrap().ts, 5);
        assert_eq!(s.history.last().unwrap().ts, HISTORY_CAP as i64 + 4);
    }

    #[test]
    fn prune_drops_unresolvable_keeps_untrusted_reads() {
        let mut s = GrantStore::default();
        s.add_grant(111, vec!["com.stale.name".to_string()], 100);
        s.add_grant(222, vec!["com.gone".to_string()], 100);
        s.add_grant(333, vec!["com.unreadable".to_string()], 100);
        let resolve = |uid: u32| -> Option<Vec<String>> {
            match uid {
                111 => Some(vec!["com.current.name".to_string()]),
                222 => Some(Vec::new()),
                _ => None,
            }
        };
        let pruned = prune_unresolvable(&mut s, &resolve);
        assert_eq!(pruned, vec![222]);
        assert_eq!(s.grants.len(), 2);
        // A live resolution refreshes the stored package names.
        let g111 = s.grants.iter().find(|g| g.uid == 111).unwrap();
        assert_eq!(g111.packages, vec!["com.current.name".to_string()]);
        // An untrusted read (None) never prunes.
        assert!(s.has_grant(333));
    }

    #[test]
    fn revoke_and_touch_semantics() {
        let mut s = GrantStore::default();
        assert!(!s.touch(1, 10));
        assert!(!s.revoke(1));
        s.add_grant(1, vec!["com.a".to_string()], 10);
        assert!(s.touch(1, 20));
        assert_eq!(s.grants[0].uses, 1);
        assert_eq!(s.grants[0].last_used, 20);
        // A refresh keeps the counters but re-stamps the grant.
        s.add_grant(1, vec!["com.b".to_string()], 30);
        assert_eq!(s.grants.len(), 1);
        assert_eq!(s.grants[0].uses, 1);
        assert_eq!(s.grants[0].granted_at, 30);
        assert!(s.revoke(1));
        assert!(!s.has_grant(1));
    }
}
