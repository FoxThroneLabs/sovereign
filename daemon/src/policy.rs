//! Spirit Link policy store (Stage 2). Original code, written from the
//! access-control design (`spirit-link-access-design.md`): default deny,
//! silence is deny, grants bound to (package, signing-cert hash), tier-3
//! ("dangerous") scopes gated behind an explicit per-app flag.
//!
//! The store lives at `<state-dir>/spirit-link-policy.json`. It is only
//! ever replaced as a whole: a candidate payload is parsed and
//! schema-validated first, then swapped in atomically (temp file +
//! rename, mode 0600), keeping the previous file as `.bak`. Authorization
//! decisions read the store fresh on every call and fail closed — a
//! missing or corrupt store proves no grant, so it authorizes nothing.

use crate::json::Json;
use std::fs::{self, File};
use std::io::{self, Write};
use std::os::unix::fs::PermissionsExt;
use std::path::Path;

pub const POLICY_FILE: &str = "spirit-link-policy.json";
pub const POLICY_BAK_FILE: &str = "spirit-link-policy.json.bak";
pub const POLICY_TMP_FILE: &str = "spirit-link-policy.json.tmp";
pub const DISABLED_FILE: &str = "spirit_disabled";
pub const EMPTY_STORE_JSON: &str = "{\"version\":1,\"grants\":[]}";

/// Tier-3 scopes from the design: always gated behind the record's
/// `dangerous` flag, even when the scope is listed in the grant.
pub const DANGEROUS_SCOPES: [&str; 3] = ["shell.exec", "modules.install", "power.control"];

#[derive(Debug, Clone, PartialEq)]
pub struct Grant {
    pub package: String,
    pub cert: String,
    pub scopes: Vec<String>,
    pub dangerous: bool,
    /// true when the record's mode is "deny" (a recorded refusal; it wins
    /// over every later check, per the spec's decision order).
    pub deny: bool,
    pub first_granted: i64,
    pub last_used: i64,
    pub connections: i64,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct PolicyStore {
    pub grants: Vec<Grant>,
}

// ---------------------------------------------------------------------------
// Schema validation (the only way a store ever comes into existence)
// ---------------------------------------------------------------------------

/// Parse + schema-validate a whole policy payload. On error returns a
/// short single-token reason for the `err invalid-policy <reason>` reply.
pub fn validate_policy_json(text: &str) -> Result<PolicyStore, String> {
    let value = Json::parse(text).map_err(|_| "not-json".to_string())?;
    store_from_json(&value)
}

fn store_from_json(value: &Json) -> Result<PolicyStore, String> {
    let obj = value
        .as_object()
        .ok_or_else(|| "root-not-object".to_string())?;
    for (k, _) in obj {
        if k != "version" && k != "grants" {
            return Err("unknown-field".to_string());
        }
    }
    match value.get("version") {
        None => return Err("missing-version".to_string()),
        Some(v) => {
            if v.as_int() != Some(1) {
                return Err("unsupported-version".to_string());
            }
        }
    }
    let grants_json = value
        .get("grants")
        .ok_or_else(|| "missing-grants".to_string())?;
    let grants_arr = grants_json
        .as_array()
        .ok_or_else(|| "grants-not-array".to_string())?;
    let mut grants: Vec<Grant> = Vec::new();
    for gj in grants_arr {
        let g = grant_from_json(gj)?;
        if grants.iter().any(|x| x.package == g.package) {
            return Err("duplicate-package".to_string());
        }
        grants.push(g);
    }
    Ok(PolicyStore { grants })
}

fn grant_from_json(value: &Json) -> Result<Grant, String> {
    let obj = value
        .as_object()
        .ok_or_else(|| "grant-not-object".to_string())?;
    const FIELDS: [&str; 8] = [
        "package",
        "cert",
        "scopes",
        "dangerous",
        "mode",
        "firstGranted",
        "lastUsed",
        "connections",
    ];
    for (k, _) in obj {
        if !FIELDS.contains(&k.as_str()) {
            return Err("unknown-field".to_string());
        }
    }
    let package = req_str(value, "package")?;
    if package.is_empty() {
        return Err("bad-package".to_string());
    }
    let cert = req_str(value, "cert")?;
    let cert_ok = cert.len() == 64
        && cert
            .bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b));
    if !cert_ok {
        return Err("bad-cert".to_string());
    }
    let scopes_json = value
        .get("scopes")
        .ok_or_else(|| "missing-scopes".to_string())?;
    let scopes_arr = scopes_json
        .as_array()
        .ok_or_else(|| "bad-scopes".to_string())?;
    let mut scopes = Vec::new();
    for s in scopes_arr {
        let s = s.as_str().ok_or_else(|| "bad-scopes".to_string())?;
        if s.is_empty() {
            return Err("bad-scopes".to_string());
        }
        scopes.push(s.to_string());
    }
    let dangerous = match value.get("dangerous") {
        None => return Err("missing-dangerous".to_string()),
        Some(v) => v.as_bool().ok_or_else(|| "bad-dangerous".to_string())?,
    };
    let deny = match value.get("mode") {
        None => return Err("missing-mode".to_string()),
        Some(v) => match v.as_str() {
            Some("allow") => false,
            Some("deny") => true,
            _ => return Err("bad-mode".to_string()),
        },
    };
    Ok(Grant {
        package: package.to_string(),
        cert: cert.to_string(),
        scopes,
        dangerous,
        deny,
        first_granted: req_nonneg_int(value, "firstGranted")?,
        last_used: req_nonneg_int(value, "lastUsed")?,
        connections: req_nonneg_int(value, "connections")?,
    })
}

fn req_str<'a>(value: &'a Json, key: &str) -> Result<&'a str, String> {
    match value.get(key) {
        None => Err(format!("missing-{}", key)),
        Some(v) => v.as_str().ok_or_else(|| format!("bad-{}", key)),
    }
}

fn req_nonneg_int(value: &Json, key: &str) -> Result<i64, String> {
    match value.get(key) {
        None => Err(format!("missing-{}", key)),
        Some(v) => match v.as_int() {
            Some(n) if n >= 0 => Ok(n),
            _ => Err(format!("bad-{}", key)),
        },
    }
}

// ---------------------------------------------------------------------------
// Serialization (canonical field order, matching the schema document)
// ---------------------------------------------------------------------------

pub fn store_to_json(store: &PolicyStore) -> Json {
    let grants = store
        .grants
        .iter()
        .map(|g| {
            Json::Object(vec![
                ("package".to_string(), Json::Str(g.package.clone())),
                ("cert".to_string(), Json::Str(g.cert.clone())),
                (
                    "scopes".to_string(),
                    Json::Array(g.scopes.iter().map(|s| Json::Str(s.clone())).collect()),
                ),
                ("dangerous".to_string(), Json::Bool(g.dangerous)),
                (
                    "mode".to_string(),
                    Json::Str(if g.deny { "deny" } else { "allow" }.to_string()),
                ),
                ("firstGranted".to_string(), Json::Int(g.first_granted)),
                ("lastUsed".to_string(), Json::Int(g.last_used)),
                ("connections".to_string(), Json::Int(g.connections)),
            ])
        })
        .collect();
    Json::Object(vec![
        ("version".to_string(), Json::Int(1)),
        ("grants".to_string(), Json::Array(grants)),
    ])
}

// ---------------------------------------------------------------------------
// File access
// ---------------------------------------------------------------------------

pub enum LoadResult {
    Missing,
    Loaded(PolicyStore),
    Corrupt,
}

pub fn load_store(state_dir: &Path) -> LoadResult {
    match fs::read_to_string(state_dir.join(POLICY_FILE)) {
        Ok(text) => match validate_policy_json(&text) {
            Ok(store) => LoadResult::Loaded(store),
            Err(_) => LoadResult::Corrupt,
        },
        Err(e) if e.kind() == io::ErrorKind::NotFound => LoadResult::Missing,
        Err(_) => LoadResult::Corrupt,
    }
}

/// For `spirit-policy-read`: the file's contents when present and valid,
/// the empty-store document when the file is missing, Err(()) when the
/// file is present but unusable (the verb maps that to policy-corrupt).
pub fn read_store_raw(state_dir: &Path) -> Result<String, ()> {
    match fs::read_to_string(state_dir.join(POLICY_FILE)) {
        Ok(text) => match validate_policy_json(&text) {
            Ok(_) => Ok(text.trim().to_string()),
            Err(_) => Err(()),
        },
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(EMPTY_STORE_JSON.to_string()),
        Err(_) => Err(()),
    }
}

/// Atomically replace the store: serialize to a temp file in the same
/// directory (mode 0600), then rename over the live file. When
/// `rotate_bak` is set, the previous live file is first copied to
/// `spirit-link-policy.json.bak`.
pub fn save_store(state_dir: &Path, store: &PolicyStore, rotate_bak: bool) -> io::Result<()> {
    let path = state_dir.join(POLICY_FILE);
    if rotate_bak && path.exists() {
        let _ = fs::copy(&path, state_dir.join(POLICY_BAK_FILE));
    }
    let tmp = state_dir.join(POLICY_TMP_FILE);
    {
        let mut f = File::create(&tmp)?;
        f.write_all(store_to_json(store).to_compact_string().as_bytes())?;
        let _ = fs::set_permissions(&tmp, fs::Permissions::from_mode(0o600));
        let _ = f.sync_all();
    }
    fs::rename(&tmp, &path)
}

// ---------------------------------------------------------------------------
// Authorization (spec decision order a–g; step a is the disabled flag)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AuthorizeOutcome {
    Granted,
    NoGrant,
    Denied,
    CertMismatch,
    ScopeDenied,
    DangerousScope,
    SpiritDisabled,
}

impl AuthorizeOutcome {
    pub fn reply(&self) -> &'static str {
        match self {
            AuthorizeOutcome::Granted => "ok granted",
            AuthorizeOutcome::NoGrant => "err no-grant",
            AuthorizeOutcome::Denied => "err denied",
            AuthorizeOutcome::CertMismatch => "err cert-mismatch",
            AuthorizeOutcome::ScopeDenied => "err scope-denied",
            AuthorizeOutcome::DangerousScope => "err dangerous-scope",
            AuthorizeOutcome::SpiritDisabled => "err spirit-disabled",
        }
    }

    pub fn log_token(&self) -> &'static str {
        match self {
            AuthorizeOutcome::Granted => "ok",
            AuthorizeOutcome::NoGrant => "no-grant",
            AuthorizeOutcome::Denied => "denied",
            AuthorizeOutcome::CertMismatch => "cert-mismatch",
            AuthorizeOutcome::ScopeDenied => "scope-denied",
            AuthorizeOutcome::DangerousScope => "dangerous-scope",
            AuthorizeOutcome::SpiritDisabled => "spirit-disabled",
        }
    }
}

/// Run one authorization decision against the on-disk store. On a grant,
/// the record's lastUsed/connections are updated and persisted (best
/// effort — a counter-write failure never reverses a decision).
pub fn authorize(
    state_dir: &Path,
    package: &str,
    cert: &str,
    scope: &str,
    now_ms: i64,
) -> AuthorizeOutcome {
    // a. Kill switch.
    if state_dir.join(DISABLED_FILE).exists() {
        return AuthorizeOutcome::SpiritDisabled;
    }
    // Missing or corrupt store: no grant can be proven — fail closed.
    let mut store = match load_store(state_dir) {
        LoadResult::Loaded(s) => s,
        _ => PolicyStore::default(),
    };
    // b. A record for the package must exist.
    let idx = match store.grants.iter().position(|g| g.package == package) {
        Some(i) => i,
        None => return AuthorizeOutcome::NoGrant,
    };
    {
        let g = &store.grants[idx];
        // c. A recorded denial wins over everything else.
        if g.deny {
            return AuthorizeOutcome::Denied;
        }
        // d. The grant is bound to the signing certificate.
        if g.cert != cert {
            return AuthorizeOutcome::CertMismatch;
        }
        // e. The requested scope must be part of the grant.
        if !g.scopes.iter().any(|s| s == scope) {
            return AuthorizeOutcome::ScopeDenied;
        }
        // f. Tier-3 scopes additionally need the dangerous flag.
        if DANGEROUS_SCOPES.contains(&scope) && !g.dangerous {
            return AuthorizeOutcome::DangerousScope;
        }
    }
    // g. Granted: stamp usage and persist.
    let g = &mut store.grants[idx];
    g.last_used = now_ms;
    g.connections = g.connections.saturating_add(1);
    let _ = save_store(state_dir, &store, false);
    AuthorizeOutcome::Granted
}
