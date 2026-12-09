//! The Module Engine (sovereignd v0.7.0) — clean-room support for
//! the Magisk-FORMAT module layout, implemented by Sovereign itself.
//! The format is a file layout (zip contents, module.prop, lifecycle
//! scripts), not Magisk code: nothing here is copied, linked, or
//! shelled out to Magisk. This replaces the app's old
//! `magisk --install-module` path on SOVEREINED devices.
//!
//! Layout (everything under the daemon's own state dir):
//!   <state>/modules/             installed module trees, by id
//!   <state>/modules-incoming/    staged trees awaiting install
//!   <state>/modules-trash/       replaced trees, purged at boot
//!   <state>/modules.json         the engine ledger (atomic writes)
//!   <module>/engine.log          per-module boot output (capped)
//!
//! The engine NEVER touches /data/adb/modules — that tree belongs
//! to foreign roots, and modules installed there keep working there.
//! Home/Throne counts read this ledger only.
//!
//! Boot sequence, in two phases (v0.9.0; rescue.rs decides first
//! whether modules run at all and supplies the hooks):
//!   Phase 1, post-fs-data (run_post_fs_data, blocks boot):
//!   1. purge trash; honor `remove` flags (tree deleted, ledger
//!      entry closed — no residue), also in degraded mode;
//!   2. degraded mode (rescue) skips ALL modules;
//!   3. per enabled module, in id order: merge system.prop via
//!      setprop, bind-mount the system/ overlay onto existing
//!      targets, run post-fs-data.sh under its time limit. Each step
//!      leaves a breadcrumb first.
//!   Phase 2, late start (run_service): service.sh, detached.
//! `.replace` directory markers and overlay files whose target does
//! not exist on a read-only partition are LOGGED limitations of v1,
//! never silently pretended away.
//!
//! Install discipline mirrors the spec's safety shape: a module is
//! staged to modules-incoming first and only moved into modules/
//! by the daemon after module.prop validates; activation happens
//! at the NEXT boot run, never mid-session.

use crate::json::Json;
use crate::rescue::{self, Stage};
use std::fs::{self, File};
use std::io::{self, Write};
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::time::Duration;

pub const MODULES_DIR: &str = "modules";
pub const INCOMING_DIR: &str = "modules-incoming";
pub const TRASH_DIR: &str = "modules-trash";
pub const LEDGER_FILE: &str = "modules.json";
pub const LEDGER_TMP_FILE: &str = "modules.json.tmp";
pub const ENGINE_LOG_CAP: usize = 64 * 1024;

// ---------------------------------------------------------------------------
// module.prop
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct ModuleProp {
    pub id: String,
    pub name: String,
    pub version: String,
    pub version_code: i64,
    pub author: String,
    pub description: String,
}

/// Module ids key directories and ledger rows, so the charset is
/// deliberately tight: letters, digits, dot, underscore, dash —
/// never a path separator, never leading dot/dash games.
pub fn valid_module_id(id: &str) -> bool {
    !id.is_empty()
        && id.len() <= 64
        && id != "."
        && id != ".."
        && !id.starts_with('.')
        && id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-')
}

pub fn parse_module_prop(text: &str) -> Result<ModuleProp, String> {
    let mut id = String::new();
    let mut name = String::new();
    let mut version = String::new();
    let mut version_code: i64 = 0;
    let mut author = String::new();
    let mut description = String::new();
    for raw in text.lines() {
        let line = raw.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let eq = match line.find('=') {
            Some(i) => i,
            None => continue,
        };
        let key = line[..eq].trim();
        let value = line[eq + 1..].trim().to_string();
        match key {
            "id" => id = value,
            "name" => name = value,
            "version" => version = value,
            "versionCode" => {
                version_code = value
                    .parse::<i64>()
                    .map_err(|_| "versionCode is not an integer".to_string())?;
                if version_code < 0 {
                    return Err("versionCode is negative".to_string());
                }
            }
            "author" => author = value,
            "description" => description = value,
            _ => {}
        }
    }
    if !valid_module_id(&id) {
        return Err("module.prop id missing or invalid".to_string());
    }
    if name.is_empty() {
        name = id.clone();
    }
    Ok(ModuleProp {
        id,
        name,
        version,
        version_code,
        author,
        description,
    })
}

// ---------------------------------------------------------------------------
// Ledger — same discipline as grants.rs: atomic replace, fail closed.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct LedgerEntry {
    pub id: String,
    pub name: String,
    pub version: String,
    pub version_code: i64,
    pub author: String,
    pub description: String,
    pub installed_at: i64,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Ledger {
    pub modules: Vec<LedgerEntry>,
}

impl Ledger {
    pub fn upsert(&mut self, prop: &ModuleProp, now: i64) {
        match self.modules.iter_mut().find(|m| m.id == prop.id) {
            Some(e) => {
                e.name = prop.name.clone();
                e.version = prop.version.clone();
                e.version_code = prop.version_code;
                e.author = prop.author.clone();
                e.description = prop.description.clone();
                e.installed_at = now;
            }
            None => self.modules.push(LedgerEntry {
                id: prop.id.clone(),
                name: prop.name.clone(),
                version: prop.version.clone(),
                version_code: prop.version_code,
                author: prop.author.clone(),
                description: prop.description.clone(),
                installed_at: now,
            }),
        }
    }

    pub fn remove(&mut self, id: &str) -> bool {
        let before = self.modules.len();
        self.modules.retain(|m| m.id != id);
        self.modules.len() != before
    }

    pub fn get(&self, id: &str) -> Option<&LedgerEntry> {
        self.modules.iter().find(|m| m.id == id)
    }
}

pub enum LedgerLoad {
    Missing(Ledger),
    Loaded(Ledger),
    CorruptRenamed(String),
}

fn entry_to_json(e: &LedgerEntry) -> Json {
    Json::Object(vec![
        ("id".to_string(), Json::Str(e.id.clone())),
        ("name".to_string(), Json::Str(e.name.clone())),
        ("version".to_string(), Json::Str(e.version.clone())),
        ("version_code".to_string(), Json::Int(e.version_code)),
        ("author".to_string(), Json::Str(e.author.clone())),
        ("description".to_string(), Json::Str(e.description.clone())),
        ("installed_at".to_string(), Json::Int(e.installed_at)),
    ])
}

pub fn ledger_to_json(ledger: &Ledger) -> Json {
    Json::Object(vec![
        ("version".to_string(), Json::Int(1)),
        (
            "modules".to_string(),
            Json::Array(ledger.modules.iter().map(entry_to_json).collect()),
        ),
    ])
}

pub fn validate_ledger_json(text: &str) -> Result<Ledger, String> {
    let root = Json::parse(text).map_err(|e| format!("parse: {}", e))?;
    if root.get("version").and_then(Json::as_int) != Some(1) {
        return Err("version must be 1".to_string());
    }
    let arr = root
        .get("modules")
        .and_then(Json::as_array)
        .ok_or("modules must be an array")?;
    let mut modules = Vec::new();
    for item in arr {
        let id = item
            .get("id")
            .and_then(Json::as_str)
            .ok_or("entry id missing")?;
        if !valid_module_id(id) {
            return Err("entry id invalid".to_string());
        }
        let get_s = |k: &str| {
            item.get(k)
                .and_then(Json::as_str)
                .unwrap_or("")
                .to_string()
        };
        modules.push(LedgerEntry {
            id: id.to_string(),
            name: get_s("name"),
            version: get_s("version"),
            version_code: item.get("version_code").and_then(Json::as_int).unwrap_or(0),
            author: get_s("author"),
            description: get_s("description"),
            installed_at: item
                .get("installed_at")
                .and_then(Json::as_int)
                .unwrap_or(0),
        });
    }
    Ok(Ledger { modules })
}

fn rename_bad_ledger(state_dir: &Path, now_secs: i64) -> String {
    let name = format!("{}.bad-{}", LEDGER_FILE, now_secs);
    let _ = fs::rename(state_dir.join(LEDGER_FILE), state_dir.join(&name));
    name
}

pub fn load_ledger(state_dir: &Path, now_secs: i64) -> LedgerLoad {
    let text = match fs::read_to_string(state_dir.join(LEDGER_FILE)) {
        Ok(t) => t,
        Err(e) if e.kind() == io::ErrorKind::NotFound => {
            return LedgerLoad::Missing(Ledger::default());
        }
        Err(_) => return LedgerLoad::CorruptRenamed(rename_bad_ledger(state_dir, now_secs)),
    };
    match validate_ledger_json(&text) {
        Ok(l) => LedgerLoad::Loaded(l),
        Err(_) => LedgerLoad::CorruptRenamed(rename_bad_ledger(state_dir, now_secs)),
    }
}

pub fn save_ledger(state_dir: &Path, ledger: &Ledger) -> io::Result<()> {
    let path = state_dir.join(LEDGER_FILE);
    let tmp = state_dir.join(LEDGER_TMP_FILE);
    let text = ledger_to_json(ledger).to_compact_string();
    {
        let mut f = File::create(&tmp)?;
        f.write_all(text.as_bytes())?;
        let _ = fs::set_permissions(&tmp, fs::Permissions::from_mode(0o600));
        let _ = f.sync_all();
    }
    fs::rename(&tmp, &path)
}

// ---------------------------------------------------------------------------
// On-disk module state
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq)]
pub struct ModuleState {
    pub prop: ModuleProp,
    pub enabled: bool,
    pub pending_remove: bool,
}

fn module_dir(root: &Path, id: &str) -> PathBuf {
    root.join(MODULES_DIR).join(id)
}

/// Read one installed module's state from its tree. None when the
/// tree is absent or its module.prop does not validate — a tree
/// the engine cannot identify is not a module it will run.
pub fn read_module_state(root: &Path, id: &str) -> Option<ModuleState> {
    if !valid_module_id(id) {
        return None;
    }
    let dir = module_dir(root, id);
    let text = fs::read_to_string(dir.join("module.prop")).ok()?;
    let prop = parse_module_prop(&text).ok()?;
    if prop.id != id {
        return None;
    }
    Some(ModuleState {
        enabled: !dir.join("disable").exists(),
        pending_remove: dir.join("remove").exists(),
        prop,
    })
}

/// All installed module ids, sorted (boot order = id order,
/// deterministic and identical on every device).
pub fn installed_ids(root: &Path) -> Vec<String> {
    let mut ids = Vec::new();
    if let Ok(rd) = fs::read_dir(root.join(MODULES_DIR)) {
        for e in rd.flatten() {
            if e.file_type().map(|t| t.is_dir()).unwrap_or(false) {
                if let Some(name) = e.file_name().to_str() {
                    if valid_module_id(name) && !name.starts_with('.') {
                        ids.push(name.to_string());
                    }
                }
            }
        }
    }
    ids.sort();
    ids
}

// ---------------------------------------------------------------------------
// Install / enable / remove — daemon verbs' filesystem half.
// ---------------------------------------------------------------------------

/// Move a staged tree from modules-incoming/<staging> into
/// modules/<prop.id> after validation. A replaced tree goes to
/// modules-trash (purged next boot), so an update never destroys
/// the copy that is live this boot before its replacement exists.
pub fn install_from_incoming(
    root: &Path,
    staging: &str,
    ledger: &mut Ledger,
    now: i64,
) -> Result<ModuleProp, String> {
    if !valid_module_id(staging) {
        return Err("bad staging name".to_string());
    }
    let src = root.join(INCOMING_DIR).join(staging);
    let text = fs::read_to_string(src.join("module.prop"))
        .map_err(|_| "staging tree has no readable module.prop".to_string())?;
    let prop = parse_module_prop(&text)?;
    // Lifecycle scripts and the prop itself must never arrive as
    // symlinks out of the tree; a staged symlink at the top level
    // is rejected rather than followed.
    for name in ["module.prop", "post-fs-data.sh", "service.sh", "system.prop"] {
        let p = src.join(name);
        if let Ok(md) = fs::symlink_metadata(&p) {
            if md.file_type().is_symlink() {
                return Err(format!("{} must not be a symlink", name));
            }
        }
    }
    let modules_root = root.join(MODULES_DIR);
    fs::create_dir_all(&modules_root).map_err(|e| format!("mkdir modules: {}", e))?;
    let dst = modules_root.join(&prop.id);
    if dst.exists() {
        let trash = root.join(TRASH_DIR);
        fs::create_dir_all(&trash).map_err(|e| format!("mkdir trash: {}", e))?;
        let grave = trash.join(format!("{}-{}", prop.id, now));
        if grave.exists() {
            let _ = fs::remove_dir_all(&grave);
        }
        fs::rename(&dst, &grave).map_err(|e| format!("retire old tree: {}", e))?;
    }
    fs::rename(&src, &dst).map_err(|e| format!("install move: {}", e))?;
    ledger.upsert(&prop, now);
    Ok(prop)
}


// ---------------------------------------------------------------------------
// Module v2 (v0.8.3, Attempt 57): daemon-side zip install.
// The app points at a zip in shared storage; the daemon reads,
// validates, and unpacks it root-side. This deletes the old
// app-side unpack + staging-copy chain, whose every link broke
// at least once (app-private cache the daemon cannot read,
// root-owned shared folders, missing stage-tree grants).
// ---------------------------------------------------------------------------

/// Shared-storage prefixes a module zip path may live under.
/// The app peer holds the module verbs; without this gate it
/// could point the root daemon at ANY file on the device and
/// learn from the error strings what exists there.
pub const SHARED_ZIP_PREFIXES: [&str; 3] = ["/data/media/0/", "/sdcard/", "/storage/emulated/0/"];

pub fn shared_zip_path_ok(path: &str) -> bool {
    if !path.starts_with('/') || !path.to_ascii_lowercase().ends_with(".zip") {
        return false;
    }
    if path.split('/').any(|c| c == ".." || c == ".") {
        return false;
    }
    SHARED_ZIP_PREFIXES.iter().any(|pre| path.starts_with(pre)) || test_shared_ok(path)
}

#[cfg(not(test))]
fn test_shared_ok(_path: &str) -> bool {
    false
}

/// Test builds only: a stand-in for shared storage under the host's
/// temp dir, so the zip-install tests run off-device. Production
/// builds never compile this in.
#[cfg(test)]
pub fn test_shared_prefix() -> String {
    format!(
        "{}/",
        std::env::temp_dir().join("sovereignd-fake-sdcard").display()
    )
}

#[cfg(test)]
fn test_shared_ok(path: &str) -> bool {
    path.starts_with(&test_shared_prefix())
}

static ZIP_STAGING_COUNTER: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);

/// Install a module directly from a zip file in shared
/// storage: gate the path, read + fully validate the archive
/// in memory (names, sizes, CRCs — see zip.rs), locate the
/// module tree (module.prop at the root, or inside exactly
/// one wrapping folder, mirroring the app's acceptance),
/// extract to a fresh staging dir under modules-incoming,
/// then hand off to install_from_incoming unchanged. Any
/// failure after the staging dir exists removes it.
pub fn install_zip_from_shared(
    root: &Path,
    path: &str,
    ledger: &mut Ledger,
    now: i64,
) -> Result<ModuleProp, String> {
    let path = path.trim();
    if !shared_zip_path_ok(path) {
        return Err("zip path is not in shared storage".to_string());
    }
    let bytes = fs::read(path).map_err(|e| format!("zip read failed: {}", e))?;
    let entries = crate::zip::read_archive(&bytes)?;
    // Locate the tree root inside the archive.
    let prefix: String = if entries.iter().any(|e| e.name == "module.prop") {
        String::new()
    } else {
        let mut tops: Vec<&str> = Vec::new();
        for e in &entries {
            if let Some((top, _)) = e.name.split_once('/') {
                if !tops.contains(&top) {
                    tops.push(top);
                }
            }
        }
        if tops.len() == 1 && entries.iter().any(|e| e.name == format!("{}/module.prop", tops[0])) {
            format!("{}/", tops[0])
        } else {
            return Err("staging tree has no readable module.prop".to_string());
        }
    };
    // Validate module.prop BEFORE writing anything to disk,
    // so a bad zip leaves no trace at all.
    let prop_entry = entries
        .iter()
        .find(|e| e.name == format!("{}module.prop", prefix.as_str()))
        .ok_or_else(|| "staging tree has no readable module.prop".to_string())?;
    let prop_text = String::from_utf8(prop_entry.data.clone())
        .map_err(|_| "module.prop is not UTF-8".to_string())?;
    let prop = parse_module_prop(&prop_text)?;
    if !valid_module_id(&prop.id) {
        return Err("bad module id".to_string());
    }
    // Stage into modules-incoming under a unique name that
    // install_from_incoming's staging-name check accepts.
    let n = ZIP_STAGING_COUNTER.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
    let staging = format!("zip-{}-{}-{}", std::process::id(), now, n);
    let stage_dir = root.join(INCOMING_DIR).join(&staging);
    let extract = (|| -> Result<(), String> {
        fs::create_dir_all(&stage_dir).map_err(|e| format!("mkdir staging: {}", e))?;
        for e in &entries {
            let rel = match e.name.strip_prefix(prefix.as_str()) {
                Some(r) => r,
                None => continue, // outside the wrapping folder: not part of the tree
            };
            if rel.is_empty() {
                continue;
            }
            let dest = stage_dir.join(rel);
            if e.is_dir {
                fs::create_dir_all(&dest).map_err(|e2| format!("mkdir {}: {}", rel, e2))?;
                continue;
            }
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e2| format!("mkdir parent: {}", e2))?;
            }
            fs::write(&dest, &e.data).map_err(|e2| format!("write {}: {}", rel, e2))?;
            if e.mode != 0 {
                let _ = fs::set_permissions(&dest, fs::Permissions::from_mode(e.mode & 0o777));
            }
        }
        Ok(())
    })();
    if let Err(e) = extract {
        let _ = fs::remove_dir_all(&stage_dir);
        return Err(e);
    }
    match install_from_incoming(root, &staging, ledger, now) {
        Ok(prop) => Ok(prop),
        Err(e) => {
            let _ = fs::remove_dir_all(&stage_dir);
            Err(e)
        }
    }
}

pub fn set_enabled(root: &Path, id: &str, enabled: bool) -> Result<(), String> {
    if !valid_module_id(id) {
        return Err("bad module id".to_string());
    }
    let dir = module_dir(root, id);
    if !dir.is_dir() {
        return Err("no such module".to_string());
    }
    let flag = dir.join("disable");
    if enabled {
        match fs::remove_file(&flag) {
            Ok(()) => Ok(()),
            Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(()),
            Err(e) => Err(format!("enable: {}", e)),
        }
    } else {
        fs::write(&flag, b"").map_err(|e| format!("disable: {}", e))
    }
}

/// Format semantics: removal is a flag honored at the next boot
/// run, never an instant delete — the running system may still
/// hold the module's mounts and scripts.
pub fn mark_remove(root: &Path, id: &str) -> Result<(), String> {
    if !valid_module_id(id) {
        return Err("bad module id".to_string());
    }
    let dir = module_dir(root, id);
    if !dir.is_dir() {
        return Err("no such module".to_string());
    }
    fs::write(dir.join("remove"), b"").map_err(|e| format!("mark remove: {}", e))
}

pub fn unmark_remove(root: &Path, id: &str) -> Result<(), String> {
    if !valid_module_id(id) {
        return Err("bad module id".to_string());
    }
    let dir = module_dir(root, id);
    if !dir.is_dir() {
        return Err("no such module".to_string());
    }
    match fs::remove_file(dir.join("remove")) {
        Ok(()) => Ok(()),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(()),
        Err(e) => Err(format!("unmark remove: {}", e)),
    }
}

// ---------------------------------------------------------------------------
// system.prop merging
// ---------------------------------------------------------------------------

fn valid_prop_key(key: &str) -> bool {
    !key.is_empty()
        && key.len() <= 64
        && key
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '_' || c == '-')
}

/// Parse a module system.prop into (key, value) pairs. Values are
/// capped at Android's PROP_VALUE_MAX (92); oversize or malformed
/// lines are counted as skipped, never truncated silently.
pub fn parse_system_prop(text: &str) -> (Vec<(String, String)>, usize) {
    let mut out = Vec::new();
    let mut skipped = 0usize;
    for raw in text.lines() {
        let line = raw.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        match line.find('=') {
            Some(eq) => {
                let key = line[..eq].trim().to_string();
                let value = line[eq + 1..].trim().to_string();
                if valid_prop_key(&key) && value.len() <= 92 && !value.contains('\n') {
                    out.push((key, value));
                } else {
                    skipped += 1;
                }
            }
            None => skipped += 1,
        }
    }
    (out, skipped)
}

// ---------------------------------------------------------------------------
// Overlay planning — where each system/ file wants to live.
// ---------------------------------------------------------------------------

/// Map a path relative to the module's system/ tree onto its
/// on-device target. Android exposes system/vendor, system/product
/// and system/system_ext as symlinks to separate partitions, and
/// the format's convention maps those subtrees to the partitions.
pub fn overlay_target(rel: &Path) -> Option<String> {
    let parts: Vec<String> = rel
        .components()
        .map(|c| c.as_os_str().to_string_lossy().to_string())
        .collect();
    if parts.is_empty() || parts.iter().any(|p| p == ".." || p == ".") {
        return None;
    }
    let first = parts[0].as_str();
    match first {
        "vendor" | "product" | "system_ext" | "odm" if parts.len() > 1 => {
            Some(format!("/{}", parts.join("/")))
        }
        _ => Some(format!("/system/{}", parts.join("/"))),
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct OverlayPlan {
    /// (absolute source, absolute target) bind mounts to attempt.
    pub mounts: Vec<(PathBuf, String)>,
    /// Directories carrying a .replace marker (v1 logs these as
    /// unsupported instead of pretending to replace contents).
    pub replace_dirs: Vec<String>,
}

fn walk_overlay(dir: &Path, base: &Path, plan: &mut OverlayPlan) {
    let mut entries: Vec<PathBuf> = match fs::read_dir(dir) {
        Ok(rd) => rd.flatten().map(|e| e.path()).collect(),
        Err(_) => return,
    };
    entries.sort();
    for path in entries {
        let name = path.file_name().unwrap_or_default().to_string_lossy().to_string();
        let ft = match fs::symlink_metadata(&path) {
            Ok(m) => m.file_type(),
            Err(_) => continue,
        };
        if ft.is_dir() {
            let rel = path.strip_prefix(base).unwrap_or(&path).to_path_buf();
            if path.join(".replace").exists() {
                if let Some(t) = overlay_target(&rel) {
                    plan.replace_dirs.push(t);
                }
                continue; // a replaced dir's contents are not walked in v1
            }
            walk_overlay(&path, base, plan);
        } else if name == ".replace" {
            continue; // the marker itself, handled by the parent check
        } else if ft.is_file() || ft.is_symlink() {
            let rel = path.strip_prefix(base).unwrap_or(&path).to_path_buf();
            if let Some(t) = overlay_target(&rel) {
                plan.mounts.push((path.clone(), t));
            }
        }
    }
}

pub fn plan_overlay(module_dir_path: &Path) -> OverlayPlan {
    let sysroot = module_dir_path.join("system");
    let mut plan = OverlayPlan {
        mounts: Vec::new(),
        replace_dirs: Vec::new(),
    };
    if sysroot.is_dir() {
        walk_overlay(&sysroot, &sysroot, &mut plan);
    }
    plan.mounts.sort();
    plan.replace_dirs.sort();
    plan
}

// ---------------------------------------------------------------------------
// Boot execution — side effects sit behind a trait so the whole
// sequence is hermetically testable; the system implementation is
// the only place mount(2)/setprop/sh are invoked.
// ---------------------------------------------------------------------------

/// How a time-limited lifecycle script ended.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct ScriptRun {
    pub timed_out: bool,
    pub exit_code: Option<i32>,
}

pub trait BootExec {
    fn mount_bind(&self, src: &Path, dst: &str) -> io::Result<()>;
    fn set_prop(&self, key: &str, value: &str) -> io::Result<()>;
    /// Run a lifecycle script for at most `limit` (then its whole
    /// process group is stopped), output appended to the module's
    /// engine.log.
    fn run_script(&self, script: &Path, module_dir: &Path, limit: Duration) -> io::Result<ScriptRun>;
    /// Start a lifecycle script without waiting (service.sh).
    fn run_script_detached(&self, script: &Path, module_dir: &Path) -> io::Result<()>;
}

/// What the rescue layer plugs into a boot run.
pub struct BootHooks<'a> {
    /// Called before each module step: the breadcrumb.
    pub step: &'a dyn Fn(&str, Stage),
    /// The time limit for the next post-fs-data.sh; None when the
    /// stage budget is spent and the script must be skipped.
    pub script_limit: &'a dyn Fn() -> Option<Duration>,
}

#[cfg(test)]
fn no_step(_id: &str, _stage: Stage) {}

#[cfg(test)]
fn default_script_limit() -> Option<Duration> {
    Some(rescue::PFD_SCRIPT_LIMIT)
}

#[cfg(test)]
impl BootHooks<'static> {
    /// No breadcrumbs, the plain per-script limit, no stage budget.
    pub fn none() -> BootHooks<'static> {
        BootHooks {
            step: &no_step,
            script_limit: &default_script_limit,
        }
    }
}

pub struct SystemBootExec;

impl BootExec for SystemBootExec {
    fn mount_bind(&self, src: &Path, dst: &str) -> io::Result<()> {
        use std::ffi::CString;
        let s = CString::new(src.to_string_lossy().as_bytes())
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "src nul"))?;
        let d = CString::new(dst.as_bytes())
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "dst nul"))?;
        let rc = unsafe {
            libc::mount(
                s.as_ptr(),
                d.as_ptr(),
                std::ptr::null(),
                libc::MS_BIND,
                std::ptr::null(),
            )
        };
        if rc == 0 {
            Ok(())
        } else {
            Err(io::Error::last_os_error())
        }
    }

    fn set_prop(&self, key: &str, value: &str) -> io::Result<()> {
        let out = std::process::Command::new("/system/bin/setprop")
            .arg(key)
            .arg(value)
            .output()?;
        if out.status.success() {
            Ok(())
        } else {
            Err(io::Error::new(
                io::ErrorKind::Other,
                format!("setprop exit {:?}", out.status.code()),
            ))
        }
    }

    fn run_script(&self, script: &Path, module_dir: &Path, limit: Duration) -> io::Result<ScriptRun> {
        let run = rescue::run_bounded(
            Path::new("/system/bin/sh"),
            script,
            module_dir,
            &module_dir.join("engine.log"),
            limit,
            rescue::PFD_KILL_GRACE,
        )?;
        Ok(ScriptRun {
            timed_out: run.timed_out,
            exit_code: run.exit_code,
        })
    }

    fn run_script_detached(&self, script: &Path, module_dir: &Path) -> io::Result<()> {
        let log = fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(module_dir.join("engine.log"))?;
        let err = log.try_clone()?;
        std::process::Command::new("/system/bin/sh")
            .arg(script)
            .env("MODDIR", module_dir)
            .env("SOVEREIGN_MODULE_ENGINE", "1")
            .stdin(std::process::Stdio::null())
            .stdout(std::process::Stdio::from(log))
            .stderr(std::process::Stdio::from(err))
            .spawn()?;
        Ok(())
    }
}

#[derive(Debug, Default, Clone, PartialEq)]
pub struct BootReport {
    pub removed: usize,
    pub activated: usize,
    pub skipped_disabled: usize,
    pub skipped_degraded: usize,
    pub mounts_ok: usize,
    pub mounts_failed: usize,
    pub mounts_skipped_new: usize,
    pub props_set: usize,
    pub props_failed: usize,
    pub scripts_run: usize,
    pub scripts_failed: usize,
    /// post-fs-data.sh scripts stopped at their time limit.
    pub scripts_timed_out: usize,
    /// post-fs-data.sh scripts not started: the stage budget was spent.
    pub scripts_skipped_budget: usize,
    /// (module id, timed out?) for every post-fs-data.sh that ran —
    /// the input to rescue's two-timeouts-in-a-row rule.
    pub pfd_outcomes: Vec<(String, bool)>,
}

fn append_engine_log(module_dir_path: &Path, text: &str) {
    let path = module_dir_path.join("engine.log");
    let mut existing = fs::read(&path).unwrap_or_default();
    if existing.len() > ENGINE_LOG_CAP {
        existing = existing[existing.len() - ENGINE_LOG_CAP / 2..].to_vec();
        let _ = fs::write(&path, &existing);
    }
    if let Ok(mut f) = fs::OpenOptions::new().create(true).append(true).open(&path) {
        let _ = f.write_all(text.as_bytes());
    }
}

/// Test convenience: the full boot run in one go (both phases back
/// to back), with no rescue hooks. Never fatal: every failure is counted in the report
/// and logged; a broken module must not stop the modules after it.
#[cfg(test)]
pub fn run_boot(
    root: &Path,
    degraded: bool,
    ledger: &mut Ledger,
    log: &dyn Fn(&str),
    exec: &dyn BootExec,
) -> BootReport {
    let hooks = BootHooks::none();
    let mut report = run_post_fs_data(root, degraded, ledger, log, exec, &hooks);
    let svc = run_service(root, degraded, log, exec, &hooks);
    report.scripts_run += svc.scripts_run;
    report.scripts_failed += svc.scripts_failed;
    report
}

/// Phase 1, at post-fs-data (blocks boot): purge trash, honor remove
/// flags (also in degraded mode), then per enabled module in id
/// order: system.prop, system/ overlay, post-fs-data.sh under its
/// time limit. Each step is announced through `hooks.step` first.
pub fn run_post_fs_data(
    root: &Path,
    degraded: bool,
    ledger: &mut Ledger,
    log: &dyn Fn(&str),
    exec: &dyn BootExec,
    hooks: &BootHooks,
) -> BootReport {
    let mut report = BootReport::default();
    let mut ledger_dirty = false;

    // Replaced trees from installs are purged first.
    let trash = root.join(TRASH_DIR);
    if trash.is_dir() {
        if let Ok(rd) = fs::read_dir(&trash) {
            for e in rd.flatten() {
                let p = e.path();
                if p.is_dir() {
                    let _ = fs::remove_dir_all(&p);
                } else {
                    let _ = fs::remove_file(&p);
                }
            }
        }
    }

    for id in installed_ids(root) {
        let dir = module_dir(root, &id);
        let state = match read_module_state(root, &id) {
            Some(s) => s,
            None => {
                log(&format!(
                    "modules: {} has no valid module.prop — left untouched, not run",
                    id
                ));
                continue;
            }
        };
        if state.pending_remove {
            match fs::remove_dir_all(&dir) {
                Ok(()) => {
                    if ledger.remove(&id) {
                        ledger_dirty = true;
                    }
                    report.removed += 1;
                    log(&format!("modules: {} removed (remove flag honored)", id));
                }
                Err(e) => log(&format!("modules: {} remove FAILED: {}", id, e)),
            }
            continue;
        }
        if degraded {
            report.skipped_degraded += 1;
            log(&format!(
                "modules: {} skipped — degraded mode disables all modules",
                id
            ));
            continue;
        }
        if !state.enabled {
            report.skipped_disabled += 1;
            continue;
        }
        report.activated += 1;

        // system.prop merge.
        (hooks.step)(&id, Stage::Props);
        if let Ok(text) = fs::read_to_string(dir.join("system.prop")) {
            let (pairs, skipped) = parse_system_prop(&text);
            if skipped > 0 {
                log(&format!(
                    "modules: {} system.prop: {} line(s) skipped as invalid",
                    id, skipped
                ));
            }
            for (k, v) in pairs {
                match exec.set_prop(&k, &v) {
                    Ok(()) => report.props_set += 1,
                    Err(e) => {
                        report.props_failed += 1;
                        log(&format!("modules: {} setprop {} failed: {}", id, k, e));
                    }
                }
            }
        }

        // system/ overlay.
        (hooks.step)(&id, Stage::Mounts);
        let plan = plan_overlay(&dir);
        for rd in &plan.replace_dirs {
            log(&format!(
                "modules: {} .replace dir {} NOT honored in engine v1 (logged limitation)",
                id, rd
            ));
        }
        for (src, dst) in &plan.mounts {
            if !Path::new(dst).exists() {
                report.mounts_skipped_new += 1;
                log(&format!(
                    "modules: {} overlay {} skipped — target does not exist on a read-only partition (v1 limitation)",
                    id, dst
                ));
                continue;
            }
            match exec.mount_bind(src, dst) {
                Ok(()) => report.mounts_ok += 1,
                Err(e) => {
                    report.mounts_failed += 1;
                    log(&format!("modules: {} mount {} failed: {}", id, dst, e));
                }
            }
        }

        // post-fs-data.sh, synchronously, under its time limit.
        let pfd = dir.join("post-fs-data.sh");
        if pfd.is_file() {
            let limit = match (hooks.script_limit)() {
                Some(l) => l,
                None => {
                    report.scripts_skipped_budget += 1;
                    log(&format!(
                        "modules: {} post-fs-data.sh SKIPPED — the post-fs-data time budget is spent",
                        id
                    ));
                    continue;
                }
            };
            (hooks.step)(&id, Stage::PostFsData);
            append_engine_log(&dir, "[post-fs-data]\n");
            match exec.run_script(&pfd, &dir, limit) {
                Ok(run) if run.timed_out => {
                    report.scripts_timed_out += 1;
                    report.pfd_outcomes.push((id.clone(), true));
                    log(&format!(
                        "modules: {} post-fs-data.sh TIMED OUT after {} ms and was stopped",
                        id,
                        limit.as_millis()
                    ));
                }
                Ok(run) => {
                    report.scripts_run += 1;
                    report.pfd_outcomes.push((id.clone(), false));
                    if run.exit_code != Some(0) {
                        log(&format!(
                            "modules: {} post-fs-data.sh exited {:?}",
                            id, run.exit_code
                        ));
                    }
                }
                Err(e) => {
                    report.scripts_failed += 1;
                    log(&format!("modules: {} post-fs-data.sh failed: {}", id, e));
                }
            }
        }
    }

    if ledger_dirty {
        if let Err(e) = save_ledger(root, ledger) {
            log(&format!("modules: ledger save after boot failed: {}", e));
        }
    }
    report
}

/// Phase 2, at late start (does not block boot): start every enabled
/// module's service.sh, detached, in id order. Skips are not counted
/// here — phase 1 already reported them.
pub fn run_service(
    root: &Path,
    degraded: bool,
    log: &dyn Fn(&str),
    exec: &dyn BootExec,
    hooks: &BootHooks,
) -> BootReport {
    let mut report = BootReport::default();
    if degraded {
        return report;
    }
    for id in installed_ids(root) {
        let state = match read_module_state(root, &id) {
            Some(s) => s,
            None => continue,
        };
        if state.pending_remove || !state.enabled {
            continue;
        }
        let dir = module_dir(root, &id);
        let svc = dir.join("service.sh");
        if !svc.is_file() {
            continue;
        }
        (hooks.step)(&id, Stage::ServiceStart);
        match exec.run_script_detached(&svc, &dir) {
            Ok(()) => report.scripts_run += 1,
            Err(e) => {
                report.scripts_failed += 1;
                log(&format!("modules: {} service.sh failed to start: {}", id, e));
            }
        }
    }
    report
}

// ---------------------------------------------------------------------------
// Listing for the module-list verb: ledger truth merged with the
// on-disk flags, rendered as compact JSON.
// ---------------------------------------------------------------------------

pub fn list_json(root: &Path, ledger: &Ledger) -> Json {
    let mut entries: Vec<Json> = Vec::new();
    for e in &ledger.modules {
        let (enabled, pending_remove) = match read_module_state(root, &e.id) {
            Some(s) => (s.enabled, s.pending_remove),
            None => (false, false),
        };
        entries.push(Json::Object(vec![
            ("id".to_string(), Json::Str(e.id.clone())),
            ("name".to_string(), Json::Str(e.name.clone())),
            ("version".to_string(), Json::Str(e.version.clone())),
            ("version_code".to_string(), Json::Int(e.version_code)),
            ("author".to_string(), Json::Str(e.author.clone())),
            ("description".to_string(), Json::Str(e.description.clone())),
            ("installed_at".to_string(), Json::Int(e.installed_at)),
            ("enabled".to_string(), Json::Bool(enabled)),
            ("pending_remove".to_string(), Json::Bool(pending_remove)),
            (
                "on_disk".to_string(),
                Json::Bool(module_dir(root, &e.id).is_dir()),
            ),
        ]));
    }
    Json::Object(vec![
        ("version".to_string(), Json::Int(1)),
        ("modules".to_string(), Json::Array(entries)),
    ])
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::cell::RefCell;
    use std::sync::atomic::{AtomicU32, Ordering as AtomicOrdering};

    static COUNTER: AtomicU32 = AtomicU32::new(0);

    fn temp_root(tag: &str) -> PathBuf {
        let n = COUNTER.fetch_add(1, AtomicOrdering::SeqCst);
        let dir = std::env::temp_dir().join(format!(
            "sovereignd-modules-test-{}-{}-{}",
            std::process::id(),
            tag,
            n
        ));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn stage_module(root: &Path, staging: &str, prop: &str) -> PathBuf {
        let dir = root.join(INCOMING_DIR).join(staging);
        fs::create_dir_all(&dir).unwrap();
        fs::write(dir.join("module.prop"), prop).unwrap();
        dir
    }

    const PROP: &str = "id=demo.mod\nname=Demo Mod\nversion=1.2\nversionCode=12\nauthor=Tester\ndescription=A demo\n";

    fn shared_zip_file(tag: &str, bytes: &[u8]) -> (PathBuf, String) {
        // The gate only admits shared-storage prefixes; test
        // builds add a fake sdcard under the host temp dir.
        let n = COUNTER.fetch_add(1, AtomicOrdering::SeqCst);
        let dir = PathBuf::from(format!(
            "{}zip-test-{}-{}-{}",
            test_shared_prefix(),
            std::process::id(),
            tag,
            n
        ));
        fs::create_dir_all(&dir).unwrap();
        let file = dir.join("mod.zip");
        fs::write(&file, bytes).unwrap();
        let path = file.to_string_lossy().to_string();
        (dir, path)
    }

    #[test]
    fn shared_zip_path_gate() {
        assert!(shared_zip_path_ok("/data/media/0/Download/mod.zip"));
        assert!(shared_zip_path_ok("/sdcard/mod.zip"));
        assert!(shared_zip_path_ok("/storage/emulated/0/mod.ZIP"));
        assert!(!shared_zip_path_ok("/data/local/tmp/mod.zip"));
        assert!(!shared_zip_path_ok("/vendor/etc/mod.zip"));
        assert!(!shared_zip_path_ok("sdcard/mod.zip"));
        assert!(!shared_zip_path_ok("/sdcard/mod.apk"));
        assert!(!shared_zip_path_ok("/sdcard/../vendor/mod.zip"));
        assert!(!shared_zip_path_ok("/data/media/0/./mod.zip"));
        // The test-only fake sdcard, and nothing else under temp.
        assert!(shared_zip_path_ok(&format!("{}x/mod.zip", test_shared_prefix())));
        assert!(!shared_zip_path_ok(&format!(
            "{}/mod.zip",
            std::env::temp_dir().display()
        )));
    }

    #[test]
    fn install_zip_with_prop_at_root() {
        use crate::zip::testutil::{build_zip, stored};
        let root = temp_root("zip-root");
        let zip = build_zip(&[
            stored("module.prop", PROP.as_bytes()),
            stored("service.sh", b"#!/bin/sh\nexit 0\n"),
        ]);
        let (shared_dir, path) = shared_zip_file("root", &zip);
        let mut ledger = Ledger::default();
        let prop = install_zip_from_shared(&root, &path, &mut ledger, 100).unwrap();
        assert_eq!(prop.id, "demo.mod");
        assert!(root.join(MODULES_DIR).join("demo.mod/service.sh").exists());
        // Staging was consumed by the install move.
        let incoming = root.join(INCOMING_DIR);
        assert_eq!(fs::read_dir(&incoming).map(|d| d.count()).unwrap_or(0), 0);
        let _ = fs::remove_dir_all(&shared_dir);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn install_zip_with_wrapping_folder() {
        use crate::zip::testutil::{build_zip, stored};
        let root = temp_root("zip-wrap");
        let zip = build_zip(&[
            stored("bundle/module.prop", PROP.as_bytes()),
            stored("bundle/system/file.bin", b"\x01\x02"),
            stored("stray.txt", b"not part of the tree"),
        ]);
        let (shared_dir, path) = shared_zip_file("wrap", &zip);
        let mut ledger = Ledger::default();
        let prop = install_zip_from_shared(&root, &path, &mut ledger, 100).unwrap();
        assert_eq!(prop.id, "demo.mod");
        assert!(root.join(MODULES_DIR).join("demo.mod/system/file.bin").exists());
        assert!(!root.join(MODULES_DIR).join("demo.mod/stray.txt").exists());
        let _ = fs::remove_dir_all(&shared_dir);
        let _ = fs::remove_dir_all(&root);
    }

    #[test]
    fn install_zip_slip_rejected_and_nothing_staged() {
        use crate::zip::testutil::{build_zip, stored};
        let root = temp_root("zip-slip");
        let zip = build_zip(&[
            stored("module.prop", PROP.as_bytes()),
            stored("../evil.sh", b"echo pwned\n"),
        ]);
        let (shared_dir, path) = shared_zip_file("slip", &zip);
        let mut ledger = Ledger::default();
        assert!(install_zip_from_shared(&root, &path, &mut ledger, 100).is_err());
        assert!(!root.join(MODULES_DIR).join("demo.mod").exists());
        let incoming = root.join(INCOMING_DIR);
        assert_eq!(fs::read_dir(&incoming).map(|d| d.count()).unwrap_or(0), 0);
        let _ = fs::remove_dir_all(&shared_dir);
        let _ = fs::remove_dir_all(&root);
    }

    #[derive(Default)]
    struct FakeExec {
        mounts: RefCell<Vec<String>>,
        props: RefCell<Vec<String>>,
        scripts: RefCell<Vec<String>>,
        detached: RefCell<Vec<String>>,
        fail_mounts: bool,
        /// Module dirs (by name) whose post-fs-data.sh "hangs".
        hang: Vec<&'static str>,
    }

    impl BootExec for FakeExec {
        fn mount_bind(&self, _src: &Path, dst: &str) -> io::Result<()> {
            if self.fail_mounts {
                return Err(io::Error::new(io::ErrorKind::PermissionDenied, "denied"));
            }
            self.mounts.borrow_mut().push(dst.to_string());
            Ok(())
        }
        fn set_prop(&self, key: &str, value: &str) -> io::Result<()> {
            self.props.borrow_mut().push(format!("{}={}", key, value));
            Ok(())
        }
        fn run_script(&self, script: &Path, md: &Path, _limit: Duration) -> io::Result<ScriptRun> {
            self.scripts
                .borrow_mut()
                .push(script.file_name().unwrap().to_string_lossy().to_string());
            let name = md.file_name().unwrap().to_string_lossy().to_string();
            Ok(ScriptRun {
                timed_out: self.hang.contains(&name.as_str()),
                exit_code: Some(0),
            })
        }
        fn run_script_detached(&self, script: &Path, _md: &Path) -> io::Result<()> {
            self.detached
                .borrow_mut()
                .push(script.file_name().unwrap().to_string_lossy().to_string());
            Ok(())
        }
    }

    #[test]
    fn prop_parsing_and_id_rules() {
        let p = parse_module_prop(PROP).unwrap();
        assert_eq!(p.id, "demo.mod");
        assert_eq!(p.version_code, 12);
        assert!(parse_module_prop("name=NoId\n").is_err());
        assert!(parse_module_prop("id=bad/id\n").is_err());
        assert!(parse_module_prop("id=../evil\n").is_err());
        assert!(parse_module_prop("id=ok\nversionCode=abc\n").is_err());
        assert!(valid_module_id("a.b-c_d9"));
        assert!(!valid_module_id(".hidden"));
        assert!(!valid_module_id(""));
    }

    #[test]
    fn ledger_roundtrip_and_corrupt_fails_closed() {
        let root = temp_root("ledger");
        let mut ledger = Ledger::default();
        let p = parse_module_prop(PROP).unwrap();
        ledger.upsert(&p, 42);
        save_ledger(&root, &ledger).unwrap();
        match load_ledger(&root, 99) {
            LedgerLoad::Loaded(l) => assert_eq!(l, ledger),
            _ => panic!("expected Loaded"),
        }
        fs::write(root.join(LEDGER_FILE), "{ not json").unwrap();
        match load_ledger(&root, 100) {
            LedgerLoad::CorruptRenamed(name) => {
                assert!(root.join(name).exists());
            }
            _ => panic!("expected CorruptRenamed"),
        }
        match load_ledger(&root, 101) {
            LedgerLoad::Missing(l) => assert!(l.modules.is_empty()),
            _ => panic!("expected Missing after rename-aside"),
        }
    }

    #[test]
    fn install_moves_tree_and_retires_old() {
        let root = temp_root("install");
        let mut ledger = Ledger::default();
        stage_module(&root, "stage1", PROP);
        let prop = install_from_incoming(&root, "stage1", &mut ledger, 10).unwrap();
        assert_eq!(prop.id, "demo.mod");
        assert!(root.join(MODULES_DIR).join("demo.mod/module.prop").exists());
        assert_eq!(ledger.modules.len(), 1);
        // Update: a second staged copy retires the first to trash.
        stage_module(&root, "stage2", PROP);
        install_from_incoming(&root, "stage2", &mut ledger, 20).unwrap();
        assert!(root
            .join(TRASH_DIR)
            .join("demo.mod-20/module.prop")
            .exists());
        assert_eq!(ledger.modules.len(), 1);
        assert_eq!(ledger.modules[0].installed_at, 20);
        // Bad staging name and missing prop are refused.
        assert!(install_from_incoming(&root, "../evil", &mut ledger, 30).is_err());
        assert!(install_from_incoming(&root, "ghost", &mut ledger, 30).is_err());
    }

    #[test]
    fn system_prop_parsing_caps_and_skips() {
        let (pairs, skipped) = parse_system_prop(
            "ro.demo.x=1\n# comment\nbad line\nro.ok = spaced \nro.toolong=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\n",
        );
        assert_eq!(pairs.len(), 2);
        assert_eq!(pairs[0], ("ro.demo.x".to_string(), "1".to_string()));
        assert_eq!(skipped, 2);
    }

    #[test]
    fn overlay_targets_map_partitions() {
        assert_eq!(
            overlay_target(Path::new("etc/hosts")).as_deref(),
            Some("/system/etc/hosts")
        );
        assert_eq!(
            overlay_target(Path::new("vendor/lib/x.so")).as_deref(),
            Some("/vendor/lib/x.so")
        );
        assert_eq!(
            overlay_target(Path::new("product/app/A.apk")).as_deref(),
            Some("/product/app/A.apk")
        );
        assert_eq!(overlay_target(Path::new("../evil")), None);
    }

    #[test]
    fn boot_run_full_cycle() {
        let root = temp_root("boot");
        let mut ledger = Ledger::default();
        // Module A: enabled, props + overlay file + both scripts.
        let a = stage_module(
            &root,
            "sa",
            "id=aaa\nname=A\nversion=1\nversionCode=1\n",
        );
        fs::write(a.join("system.prop"), "ro.aaa=1\n").unwrap();
        fs::create_dir_all(a.join("system/etc")).unwrap();
        // Bind-mount target must exist; use an existing file path so
        // the mapping resolves against the real fs (/etc/hostname
        // mapping would be /system/etc/... — instead point the plan
        // at a file the overlay maps to an existing target by using
        // vendor -> /vendor which does not exist on the test host,
        // so assert it is counted as skipped-new instead.
        fs::write(a.join("system/etc/demo.conf"), "x").unwrap();
        fs::write(a.join("post-fs-data.sh"), "echo hi").unwrap();
        fs::write(a.join("service.sh"), "echo svc").unwrap();
        install_from_incoming(&root, "sa", &mut ledger, 1).unwrap();
        // Module B: disabled.
        stage_module(&root, "sb", "id=bbb\nname=B\nversion=1\nversionCode=1\n");
        install_from_incoming(&root, "sb", &mut ledger, 2).unwrap();
        set_enabled(&root, "bbb", false).unwrap();
        // Module C: remove-flagged.
        stage_module(&root, "sc", "id=ccc\nname=C\nversion=1\nversionCode=1\n");
        install_from_incoming(&root, "sc", &mut ledger, 3).unwrap();
        mark_remove(&root, "ccc").unwrap();

        let exec = FakeExec::default();
        let logs: RefCell<Vec<String>> = RefCell::new(Vec::new());
        let report = run_boot(&root, false, &mut ledger, &|m| {
            logs.borrow_mut().push(m.to_string())
        }, &exec);
        assert_eq!(report.removed, 1);
        assert_eq!(report.activated, 1);
        assert_eq!(report.skipped_disabled, 1);
        assert_eq!(report.props_set, 1);
        assert_eq!(report.mounts_skipped_new, 1); // /system/etc/demo.conf absent on host
        assert_eq!(report.scripts_run, 2);
        assert_eq!(exec.scripts.borrow()[0], "post-fs-data.sh");
        assert_eq!(exec.detached.borrow()[0], "service.sh");
        assert!(ledger.get("ccc").is_none());
        assert!(!root.join(MODULES_DIR).join("ccc").exists());
        // engine.log got the post-fs-data section header.
        let elog = fs::read_to_string(root.join(MODULES_DIR).join("aaa/engine.log")).unwrap();
        assert!(elog.contains("[post-fs-data]"));
        assert_eq!(report.pfd_outcomes, vec![("aaa".to_string(), false)]);

        // Degraded mode: everything still installed is skipped.
        let report2 = run_boot(&root, true, &mut ledger, &|_| {}, &exec);
        assert_eq!(report2.skipped_degraded, 2);
        assert_eq!(report2.activated, 0);
    }

    #[test]
    fn phases_breadcrumbs_timeouts_and_budget() {
        let root = temp_root("phases");
        let mut ledger = Ledger::default();
        for (staging, id) in [("s1", "aaa"), ("s2", "bbb"), ("s3", "ccc")] {
            let d = stage_module(
                &root,
                staging,
                &format!("id={}\nname={}\nversion=1\nversionCode=1\n", id, id),
            );
            fs::write(d.join("post-fs-data.sh"), "true").unwrap();
            fs::write(d.join("service.sh"), "true").unwrap();
            install_from_incoming(&root, staging, &mut ledger, 1).unwrap();
        }
        let exec = FakeExec {
            hang: vec!["bbb"],
            ..FakeExec::default()
        };
        let crumbs: RefCell<Vec<String>> = RefCell::new(Vec::new());
        let step = |id: &str, st: Stage| crumbs.borrow_mut().push(format!("{} {}", id, st.as_str()));
        // Budget for exactly two scripts: ccc's is skipped.
        let left = RefCell::new(2u32);
        let limit = || {
            let mut l = left.borrow_mut();
            if *l == 0 {
                None
            } else {
                *l -= 1;
                Some(Duration::from_secs(10))
            }
        };
        let hooks = BootHooks {
            step: &step,
            script_limit: &limit,
        };
        let r = run_post_fs_data(&root, false, &mut ledger, &|_| {}, &exec, &hooks);
        assert_eq!(r.activated, 3);
        assert_eq!(r.scripts_run, 1);
        assert_eq!(r.scripts_timed_out, 1);
        assert_eq!(r.scripts_skipped_budget, 1);
        assert_eq!(
            r.pfd_outcomes,
            vec![("aaa".to_string(), false), ("bbb".to_string(), true)]
        );
        assert_eq!(
            crumbs.borrow()[..3],
            ["aaa props".to_string(), "aaa mounts".to_string(), "aaa post-fs-data".to_string()]
        );
        assert_eq!(crumbs.borrow().last().unwrap(), "ccc mounts");
        assert!(exec.detached.borrow().is_empty()); // service.sh waits for phase 2

        crumbs.borrow_mut().clear();
        set_enabled(&root, "ccc", false).unwrap();
        let s = run_service(&root, false, &|_| {}, &exec, &hooks);
        assert_eq!(s.scripts_run, 2);
        assert_eq!(
            *crumbs.borrow(),
            vec!["aaa service-start".to_string(), "bbb service-start".to_string()]
        );
        // Degraded: phase 2 starts nothing.
        assert_eq!(run_service(&root, true, &|_| {}, &exec, &hooks).scripts_run, 0);
    }

    #[test]
    fn enable_disable_remove_flags_roundtrip() {
        let root = temp_root("flags");
        let mut ledger = Ledger::default();
        stage_module(&root, "s1", PROP);
        install_from_incoming(&root, "s1", &mut ledger, 5).unwrap();
        assert!(read_module_state(&root, "demo.mod").unwrap().enabled);
        set_enabled(&root, "demo.mod", false).unwrap();
        assert!(!read_module_state(&root, "demo.mod").unwrap().enabled);
        set_enabled(&root, "demo.mod", true).unwrap();
        assert!(read_module_state(&root, "demo.mod").unwrap().enabled);
        mark_remove(&root, "demo.mod").unwrap();
        assert!(read_module_state(&root, "demo.mod").unwrap().pending_remove);
        unmark_remove(&root, "demo.mod").unwrap();
        assert!(!read_module_state(&root, "demo.mod").unwrap().pending_remove);
        assert!(set_enabled(&root, "ghost", true).is_err());
    }
}
