//! Stage A patch: appends the Sovereign rule set (POLICY_ENGINE_STUDY
//! §6) to a parsed stock policydb, producing the patched policy.
//!
//! The mutation strategy is the study's sanctioned one — append-only
//! symbol allocation and append-only rule insertion; no existing
//! datum, entry or byte-run is modified or removed, with exactly two
//! in-place exceptions, both bit-sets inside existing ebitmaps:
//! role `r`'s types ebitmap gains the `sovereignd` bit (the §6
//! "one role-membership edit"), and that is all. (The type-attribute
//! map needs no edits to existing entries at all: this binary format
//! stores only the forward direction — each type's own attribute set
//! — and readers derive attribute member sets at load; the two new
//! types simply append two new forward maps.)
//!
//! Rule insertion follows the kernel's avtab key semantics: a new
//! entry whose (source, target, class, specified) key collides with
//! an entry already inserted is MERGED into it (permission bits
//! OR'd), never appended as a duplicate — the kernel rejects a
//! policy carrying two entries for one key at load time. Every spec
//! key in this rule set involves a freshly allocated type, so a
//! merge can only ever land on an entry this same patch inserted,
//! never on a stock entry; the verifier's confinement check treats
//! any change to the stock prefix as fatal, keeping that honest.
//!
//! Leg 0 of the study (the Stage B selinuxfs / kernel:security
//! grants) is deliberately NOT implemented here: it is Stage B
//! territory and collides with an absolute neverallow.
//!
//! Everything is resolved by name against the parsed policy at run
//! time — no type, class or permission value is hardcoded — so a
//! policy whose layout differs from expectations fails loudly
//! instead of producing a quietly wrong file.

use crate::{
    parse_prefix, serialize_prefix, sha256_hex, AvtabDatum, AvtabEntry, ClassDatum,
    CommonDatum, ConstraintNode, Ebitmap, EbitmapNode, PolicyPrefix,
    SymtabBody, TypeDatum, AVTAB_ALLOWED, AVTAB_AV_MASK, AVTAB_TRANSITION,
    CEXPR_NAMES, EBITMAP_MAPSIZE, SYM_CLASSES, SYM_COMMON, SYM_ROLES, SYM_TYPES,
    TYPEDATUM_PROPERTY_PRIMARY,
};

type PResult<T> = Result<T, String>;

// ---------------------------------------------------------------------------
// Name resolution against a parsed policy
// ---------------------------------------------------------------------------

fn sym_types(p: &PolicyPrefix) -> PResult<&Vec<TypeDatum>> {
    match &p.symtabs[SYM_TYPES].body {
        SymtabBody::Type(t) => Ok(t),
        _ => Err("SYM_TYPES body is not fully parsed".to_string()),
    }
}

fn sym_types_mut(p: &mut PolicyPrefix) -> PResult<&mut Vec<TypeDatum>> {
    match &mut p.symtabs[SYM_TYPES].body {
        SymtabBody::Type(t) => Ok(t),
        _ => Err("SYM_TYPES body is not fully parsed".to_string()),
    }
}

fn sym_classes(p: &PolicyPrefix) -> PResult<&Vec<ClassDatum>> {
    match &p.symtabs[SYM_CLASSES].body {
        SymtabBody::Class(c) => Ok(c),
        _ => Err("SYM_CLASSES body is not fully parsed".to_string()),
    }
}

fn sym_classes_mut(p: &mut PolicyPrefix) -> PResult<&mut Vec<ClassDatum>> {
    match &mut p.symtabs[SYM_CLASSES].body {
        SymtabBody::Class(c) => Ok(c),
        _ => Err("SYM_CLASSES body is not fully parsed".to_string()),
    }
}

fn sym_commons(p: &PolicyPrefix) -> PResult<&Vec<CommonDatum>> {
    match &p.symtabs[SYM_COMMON].body {
        SymtabBody::Common(c) => Ok(c),
        _ => Err("SYM_COMMON body is not fully parsed".to_string()),
    }
}

/// The primary datum owning `name` (aliases share their target's
/// value and own no value, so resolution is by primary datum).
pub fn type_value(types: &[TypeDatum], name: &str) -> PResult<u32> {
    types
        .iter()
        .find(|t| t.is_primary() && t.name_str() == name)
        .map(|t| t.value)
        .ok_or_else(|| format!("type {:?} not found in SYM_TYPES", name))
}

pub fn type_name(types: &[TypeDatum], value: u32) -> String {
    types
        .iter()
        .find(|t| t.is_primary() && t.value == value)
        .map(|t| t.name_str())
        .unwrap_or_else(|| format!("<type {}>", value))
}

pub fn class_value(classes: &[ClassDatum], name: &str) -> PResult<u32> {
    classes
        .iter()
        .find(|c| c.name_str() == name)
        .map(|c| c.value)
        .ok_or_else(|| format!("class {:?} not found in SYM_CLASSES", name))
}

pub fn class_name(classes: &[ClassDatum], value: u32) -> String {
    classes
        .iter()
        .find(|c| c.value == value)
        .map(|c| c.name_str())
        .unwrap_or_else(|| format!("<class {}>", value))
}

/// The value of one permission within a class's effective permission
/// space: the common's perms (via the class's comkey) followed by the
/// class's own perms. Stored perm values are already the combined
/// values, so this is a plain lookup in the union.
pub fn perm_value(
    classes: &[ClassDatum],
    commons: &[CommonDatum],
    class: &str,
    perm: &str,
) -> PResult<u32> {
    let c = classes
        .iter()
        .find(|c| c.name_str() == class)
        .ok_or_else(|| format!("class {:?} not found", class))?;
    if let Some(p) = c.perm(perm) {
        return Ok(p.value);
    }
    if !c.comkey.is_empty() {
        let common = commons
            .iter()
            .find(|k| k.name == c.comkey)
            .ok_or_else(|| format!("class {:?}: comkey {:?} not found", class, c.comkey_str()))?;
        if let Some(p) = common.perm(perm) {
            return Ok(p.value);
        }
    }
    Err(format!(
        "perm {:?} not found in class {:?} (own perms + comkey {:?})",
        perm,
        class,
        c.comkey_str()
    ))
}

/// An avtab permission bitmask from permission names: bit (value-1)
/// per permission, as the binary format encodes allow datums.
pub fn perm_mask(
    classes: &[ClassDatum],
    commons: &[CommonDatum],
    class: &str,
    perms: &[&str],
) -> PResult<u32> {
    let mut mask = 0u32;
    for perm in perms {
        let v = perm_value(classes, commons, class, perm)?;
        if v < 1 || v > 32 {
            return Err(format!(
                "perm {:?} in class {:?} has value {} — outside the u32 mask space",
                perm, class, v
            ));
        }
        mask |= 1u32 << (v - 1);
    }
    Ok(mask)
}

/// Decode an avtab allow datum back to permission names (ascending
/// perm value), for reports and presence checks.
pub fn decode_mask(
    classes: &[ClassDatum],
    commons: &[CommonDatum],
    class: &str,
    mask: u32,
) -> Vec<String> {
    let c = match classes.iter().find(|c| c.name_str() == class) {
        Some(c) => c,
        None => return vec![format!("<class {:?} missing>", class)],
    };
    let mut all: Vec<(u32, String)> = Vec::new();
    if !c.comkey.is_empty() {
        if let Some(k) = commons.iter().find(|k| k.name == c.comkey) {
            for p in &k.perms {
                all.push((p.value, p.name_str()));
            }
        }
    }
    for p in &c.perms {
        all.push((p.value, p.name_str()));
    }
    all.sort();
    all.iter()
        .filter(|(v, _)| *v >= 1 && *v <= 32 && mask & (1u32 << (v - 1)) != 0)
        .map(|(_, n)| n.clone())
        .collect()
}

// ---------------------------------------------------------------------------
// Ebitmap bit surgery (mirrors the file's stored conventions: nodes at
// multiples of 64, highbit = last node's startbit + 64, 0 when empty)
// ---------------------------------------------------------------------------

/// Set one bit, inserting its 64-bit node in sorted position if the
/// node does not exist yet.
pub fn ebitmap_set_bit(eb: &mut Ebitmap, bit: u32) {
    let startbit = bit / 64 * 64;
    let word = bit % 64;
    match eb.nodes.iter_mut().find(|n| n.startbit == startbit) {
        Some(n) => {
            n.map |= 1u64 << word;
        }
        None => {
            let at = eb
                .nodes
                .iter()
                .position(|n| n.startbit > startbit)
                .unwrap_or(eb.nodes.len());
            eb.nodes.insert(
                at,
                EbitmapNode {
                    startbit,
                    map: 1u64 << word,
                },
            );
        }
    }
    let want_high = eb.nodes.last().map(|n| n.startbit + 64).unwrap_or(0);
    if eb.highbit < want_high {
        eb.highbit = want_high;
    }
}

/// Build an ebitmap from a set of bit positions, in the file's
/// stored shape.
pub fn ebitmap_from_bits(bits: &[u32]) -> Ebitmap {
    let mut eb = Ebitmap {
        mapsize: EBITMAP_MAPSIZE,
        highbit: 0,
        nodes: Vec::new(),
    };
    for &b in bits {
        ebitmap_set_bit(&mut eb, b);
    }
    eb
}

// ---------------------------------------------------------------------------
// Avtab insertion with the kernel's key-collision semantics, and the
// duplicate-key gate over serialized output
// ---------------------------------------------------------------------------

/// The identity under which two avtab entries collide — what
/// avtab_insert (and with it the kernel's policydb reader) keys on:
/// the (source, target, class, specified) tuple. For xperms entries
/// the identity additionally includes the datum's rule-kind byte and
/// driver byte: entries that differ only in the driver are separate
/// legal entries (the stock policy carries hundreds of such groups),
/// while same-subtype, same-driver xperms for one key are one entry.
pub fn avtab_identity(e: &AvtabEntry) -> (u16, u16, u16, u16, Option<(u8, u8)>) {
    match &e.datum {
        AvtabDatum::Data(_) => (
            e.source_type,
            e.target_type,
            e.target_class,
            e.specified,
            None,
        ),
        AvtabDatum::Xperms(x) => (
            e.source_type,
            e.target_type,
            e.target_class,
            e.specified,
            Some((x.specified, x.driver)),
        ),
    }
}

/// Insert `entry` into `entries`, merging on key collision instead
/// of appending a duplicate. The kernel rejects a policy whose avtab
/// carries two entries for one key — avtab_insert fails and the
/// whole policy load fails with it (the attempt-16 boot failure: the
/// Stage A.1 noatsecure spec appended a second (init, sovereignd,
/// process) datum beside the §6 one). Merging follows .te
/// semantics: permission datums are OR'd together; xperms sharing a
/// subtype and driver OR their bitmaps; a type-kind datum
/// (transition/member/change — an opaque type value, not a mask)
/// merges only with an identical value and errors otherwise, rather
/// than guessing which rule should win.
pub fn avtab_insert_merging(entries: &mut Vec<AvtabEntry>, entry: AvtabEntry) -> PResult<()> {
    let ident = avtab_identity(&entry);
    let existing = match entries.iter_mut().find(|e| avtab_identity(e) == ident) {
        Some(e) => e,
        None => {
            entries.push(entry);
            return Ok(());
        }
    };
    match (&mut existing.datum, &entry.datum) {
        (AvtabDatum::Data(have), AvtabDatum::Data(want)) => {
            if entry.specified & AVTAB_AV_MASK != 0 {
                *have |= *want;
            } else if have != want {
                return Err(format!(
                    "avtab key collision (src={} tgt={} cls={} spec=0x{:04x}) between \
                     incompatible type-rule datums {} and {} — refusing to guess",
                    entry.source_type, entry.target_type, entry.target_class,
                    entry.specified, have, want
                ));
            }
        }
        (AvtabDatum::Xperms(have), AvtabDatum::Xperms(want)) => {
            for i in 0..8 {
                have.perms[i] |= want.perms[i];
            }
        }
        _ => {
            return Err(format!(
                "avtab key collision (src={} tgt={} cls={} spec=0x{:04x}) across \
                 datum kinds — refusing to guess",
                entry.source_type, entry.target_type, entry.target_class, entry.specified
            ));
        }
    }
    Ok(())
}

/// Every avtab identity occurring more than once in `entries`, with
/// its occurrence count — the duplicate-key gate's evidence.
pub fn duplicate_avtab_keys(
    entries: &[AvtabEntry],
) -> Vec<((u16, u16, u16, u16, Option<(u8, u8)>), usize)> {
    let mut counts: Vec<((u16, u16, u16, u16, Option<(u8, u8)>), usize)> = Vec::new();
    for e in entries {
        let id = avtab_identity(e);
        match counts.iter_mut().find(|(k, _)| *k == id) {
            Some((_, n)) => *n += 1,
            None => counts.push((id, 1)),
        }
    }
    counts.retain(|(_, n)| *n > 1);
    counts
}

/// The duplicate-key gate: re-parse a serialized policy from its raw
/// bytes and assert its avtab holds zero duplicate keys under the
/// kernel's criterion. (The stock policy passes: its xperms groups
/// differ by driver and are distinct identities.)
pub fn assert_no_duplicate_avtab_keys(bytes: &[u8]) -> PResult<()> {
    let p = parse_prefix(bytes)?;
    let dups = duplicate_avtab_keys(&p.avtab.entries);
    if dups.is_empty() {
        Ok(())
    } else {
        Err(format!(
            "duplicate avtab keys in serialized policy: {:?}",
            dups
        ))
    }
}

// ---------------------------------------------------------------------------
// The §6 rule set, as data (names only — every value is resolved)
// ---------------------------------------------------------------------------

struct AllowSpec {
    source: &'static str,
    target: &'static str,
    class: &'static str,
    perms: &'static [&'static str],
}

struct TransSpec {
    source: &'static str,
    target: &'static str,
    class: &'static str,
    /// Name of the type the transition lands on.
    new_type: &'static str,
}

/// §6 allows, in the study's textual order (startup, housekeeping,
/// Leg A, Leg B, Leg C, Leg D).
fn allow_specs() -> Vec<AllowSpec> {
    vec![
        // ---- startup: mirror of the init->vold machinery ----
        AllowSpec { source: "init", target: "sovereignd_exec", class: "file",
            perms: &["read", "open", "getattr", "map", "execute"] },
        AllowSpec { source: "init", target: "sovereignd", class: "process",
            perms: &["transition", "siginh", "rlimitinh"] },
        AllowSpec { source: "sovereignd", target: "sovereignd_exec", class: "file",
            perms: &["entrypoint", "read", "open", "getattr", "map", "execute"] },
        // ---- daemon housekeeping ----
        AllowSpec { source: "sovereignd", target: "vendor_configs_file", class: "file",
            perms: &["read", "open", "getattr", "map"] },
        AllowSpec { source: "sovereignd", target: "vold_data_file", class: "dir",
            perms: &["create", "open", "read", "write", "getattr", "setattr",
                     "add_name", "remove_name", "search", "rename", "reparent"] },
        AllowSpec { source: "sovereignd", target: "vold_data_file", class: "file",
            perms: &["create", "open", "read", "write", "getattr", "setattr",
                     "rename", "unlink", "map", "lock", "append", "ioctl",
                     "watch", "watch_reads"] },
        // ---- Leg A: install the shim ----
        AllowSpec { source: "sovereignd", target: "vendor_file", class: "file",
            perms: &["read", "open", "getattr"] },
        AllowSpec { source: "sovereignd", target: "shell_data_file", class: "dir",
            perms: &["write", "add_name", "search", "getattr"] },
        AllowSpec { source: "sovereignd", target: "shell_data_file", class: "file",
            perms: &["create", "open", "write", "getattr"] },
        // ---- Leg B: shell callers ----
        AllowSpec { source: "shell", target: "sovereignd", class: "unix_stream_socket",
            perms: &["connectto"] },
        // ---- Leg C: the app ----
        AllowSpec { source: "untrusted_app", target: "sovereignd", class: "unix_stream_socket",
            perms: &["connectto"] },
        // ---- Leg D: spawned root shells stay in-domain ----
        // §6 carries this line for the dedicated domain (it mirrors
        // vold's existing grant); without it the NEW type would have
        // no shell_exec access at all.
        AllowSpec { source: "sovereignd", target: "shell_exec", class: "file",
            perms: &["read", "open", "getattr", "map", "execute", "execute_no_trans"] },
    ]
}

/// Stage A.1 (attempt 16): exactly one allow beyond §6 — the
/// noatsecure grant on the init -> sovereignd process transition.
/// Exit-3 forensics on attempt 15 showed init logging
/// `avc: denied { noatsecure }` on every sovereignd start (the
/// daemon's own exit was the token-dir label, a separate fix); this
/// clears the denial. Nothing else changes vs Stage A.
///
/// The spec's key (init, sovereignd, process) is the §6 process
/// entry's key, so on insertion it MERGES into that entry's datum
/// (0x00500002 | noatsecure 0x00080000 = 0x00580002) — it does not
/// become a second entry. The first A.1 cut appended it as one and
/// attempt 16 never booted: the kernel rejects duplicate avtab keys
/// at policy load.
fn a1_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "init", target: "sovereignd", class: "process",
        perms: &["noatsecure"] }]
}

/// Stage A.2 (attempt 18): exactly one allow beyond Stage A.1 —
/// the daemon's lifecycle permissions on its OWN stream socket.
///
/// Attempt 17 forensics (bugreport-a17): the dir-label fix carried
/// the daemon past its token gate (init exit code changed 3 -> 1;
/// 60 starts, 60 exits, all status 1), and the ONLY sovereignd
/// AVC in the entire report was `denied { create }` with
/// scontext=u:r:sovereignd, tcontext=u:r:sovereignd,
/// tclass=unix_stream_socket — the daemon reaches socket
/// creation and SELinux refuses it a socket of its own, so the
/// bind never happens and the Leg A shim install (which runs on a
/// thread started after the bind) is never even attempted. §6
/// granted cross-domain connectto (Legs B/C) but never the
/// mundane self-socket lifecycle; the denial stayed invisible
/// until the daemon lived long enough to create a socket.
///
/// The perm set is the AOSP create_stream_socket_perms
/// expansion, mapped onto THIS file's class table — verified
/// against the stock binary: class unix_stream_socket (value 25)
/// takes the `socket` common (values 1-21) plus its own
/// connectto (22); the macro set resolves to common values
/// 1,2,3,4,5,6,7,10,12,13,14,15,16,17,18,19,20, i.e. datum
/// 0x000FFA7F. name_bind (value 21 — a separate, sockfs-path
/// concern) and connectto (cross-domain client access, already
/// the Legs B/C shape) are deliberately NOT in the set.
const A2_SOCKET_PERMS: [&str; 17] = [
    "ioctl", "read", "write", "create", "getattr", "setattr", "lock", "append",
    "bind", "connect", "listen", "accept", "getopt", "setopt", "shutdown",
    "recvfrom", "sendto",
];

fn a2_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "sovereignd", target: "sovereignd",
        class: "unix_stream_socket", perms: &A2_SOCKET_PERMS[..] }]
}

/// Stage A.13's permission bundles. The app side is the
/// kernel's requirement for a transition-less exec of a
/// static binary: getattr (stat/exists probes), execute,
/// execute_no_trans — deliberately NO read and NO write:
/// an app may RUN the shim, never inspect or alter it.
/// The daemon side mirrors its existing vendor_file read
/// ({ read getattr open }, query-pinned against the A.12
/// policy) — sovereignd copies the shim to
/// /data/local/tmp at boot, and that read must survive
/// the relabel to the shim's own type.
const A13_APP_PERMS: [&str; 3] = ["getattr", "execute", "execute_no_trans"];
const A13_DAEMON_PERMS: [&str; 3] = ["read", "getattr", "open"];

fn a13_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "appdomain", target: "sovereignd_shim_exec",
            class: "file", perms: &A13_APP_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "sovereignd_shim_exec",
            class: "file", perms: &A13_DAEMON_PERMS[..] },
    ]
}

/// Stage A.14's single permission bundle: { read open } on
/// the SAME key as A.13's app-side shim rule. It is not a
/// second rule — the merge-on-collision append path ORs
/// these bits into A.13's entry, widening its datum from
/// { getattr execute execute_no_trans } to { getattr read
/// open execute execute_no_trans }. Why read must ride
/// along with execute is recorded at apply_stage_a14.
const A14_APP_PERMS: [&str; 2] = ["read", "open"];

fn a14_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "appdomain", target: "sovereignd_shim_exec",
        class: "file", perms: &A14_APP_PERMS[..] }]
}

/// Stage A.15's single permission bundle: { map } on
/// the SAME key as A.13/A.14's app-side shim rule. It
/// is not a second rule — the merge-on-collision
/// append path ORs this bit into the widened entry,
/// taking its datum from { getattr read open execute
/// execute_no_trans } to { getattr read open execute
/// execute_no_trans map }. Why map must ride along
/// with execute for a static binary is recorded at
/// apply_stage_a15.
const A15_APP_PERMS: [&str; 1] = ["map"];

fn a15_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "appdomain", target: "sovereignd_shim_exec",
        class: "file", perms: &A15_APP_PERMS[..] }]
}

/// Stage A.17's single permission bundle: { getattr
/// read open } for sovereignd on selinuxfs files —
/// the SELinux status read (the enforce node under
/// /sys/fs/selinux that toybox getenforce opens).
/// It is a NEW entry, not a merge: no sovereignd-keyed
/// selinuxfs:file entry exists in the A.15 policy —
/// the daemon today reaches the file with only the
/// domain-wide { getattr } every domain carries
/// (query-pinned against the A.15 policy), which is
/// exactly the posture untrusted_app is refused in.
/// Path traversal needs NO new grant: rootfs, sysfs
/// and selinuxfs dir { search } already reach the
/// daemon through the same domain-keyed baselines
/// (query-pinned), and shell — whose getenforce
/// works — succeeds on its own keyed { read open }
/// over the identical path. Why this grant must
/// exist at all is recorded at apply_stage_a17.
const A17_FILE_PERMS: [&str; 3] = ["getattr", "read", "open"];

fn a17_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "sovereignd", target: "selinuxfs",
        class: "file", perms: &A17_FILE_PERMS[..] }]
}

/// Stage A.18's two permission bundles: the exec
/// chain for /system/bin/am, named verbatim by the
/// daemon's own log on the attempt-35 phone
/// (2026-10-29 01:11 EDT, sovereignd v0.6.1):
/// "grant wake: id=1 am spawn failed: Permission
/// denied (os error 13)". The wake's Command::new
/// ("/system/bin/am") died at spawn — the daemon
/// could not exec am at all. Query-pinned against
/// the shipped A.17 policy, sovereignd holds NO
/// file rule on system_file (am's type, via the
/// /system(/.*)? catch-all in plat_file_contexts)
/// and NO file rule on zygote_exec (app_process64's
/// type) — while its shell_exec rule already
/// carries the full exec set { read getattr map
/// execute open execute_no_trans } keyed directly
/// on sovereignd, which is why /system/bin/sh runs
/// under the daemon today and the interpreter link
/// needs nothing. Path traversal needs nothing
/// either: system_file dir { search } reaches the
/// daemon through the domain baseline (query-
/// pinned). What is missing is exactly the two
/// file halves of the chain:
/// - system_file { getattr read open execute
///   execute_no_trans }: bprm's checks on the
///   script itself (execute + execute_no_trans,
///   no transition being defined) and the
///   interpreter's read of the script (read open).
///   NO map: a script is read, never mapped.
/// - zygote_exec { getattr read open execute
///   execute_no_trans map }: sh — running in
///   sovereignd — execs app_process64; the set is
///   the exec bundle this ladder has proven three
///   times on the shim (A.13 execute + A.14 read/
///   open + A.15 map), carried on a stock type.
/// Both are NEW entries keyed on sovereignd; the
/// reasoning for the stage as a whole is recorded
/// at apply_stage_a18.
const A18_SYSTEM_FILE_PERMS: [&str; 5] =
    ["getattr", "read", "open", "execute", "execute_no_trans"];
const A18_ZYGOTE_EXEC_PERMS: [&str; 6] =
    ["getattr", "read", "open", "execute", "execute_no_trans", "map"];

fn a18_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "system_file",
            class: "file", perms: &A18_SYSTEM_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "zygote_exec",
            class: "file", perms: &A18_ZYGOTE_EXEC_PERMS[..] },
    ]
}

/// Stage A.19's permission bundles: the runtime
/// half of the am wake — what app_process needs
/// once it can be exec'd at all. Built AHEAD of
/// the attempt-36 verdict, from the one working
/// template the stock policy carries: shell runs
/// `am start` every day, and its posture is
/// query-pinned against the shipped A.18 policy:
/// - shell's system_file UNION carries { map }
///   (sovereignd post-A.18 does not): the runtime
///   mmaps the jars it loads (am.jar above all) —
///   a merge of one bit into A.18's entry, the
///   A.14/A.15 pattern.
/// - shell's binder reach is attribute-keyed
///   (appdomain -> binderservicedomain /
///   servicemanager, and back); sovereignd is in
///   neither attribute and holds NO binder or fd
///   rule toward system_server or servicemanager
///   at all (query-pinned: NO ALLOW on all four
///   pairs). The daemon gets the binder_call
///   shape keyed on itself, exactly as shell's
///   union resolves: { call transfer } both
///   directions to both peers, plus fd { use }
///   toward both (a transaction's reply can
///   carry fds the caller must be able to use).
/// If the attempt-36 park names a different wall
/// first, this stage is re-scoped before it ever
/// ships — a pre-build is not a commitment.
const A19_SYSTEM_FILE_PERMS: [&str; 1] = ["map"];
const A19_BINDER_PERMS: [&str; 2] = ["call", "transfer"];
const A19_FD_PERMS: [&str; 1] = ["use"];

fn a19_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "system_file",
            class: "file", perms: &A19_SYSTEM_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "system_server",
            class: "binder", perms: &A19_BINDER_PERMS[..] },
        AllowSpec { source: "system_server", target: "sovereignd",
            class: "binder", perms: &A19_BINDER_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "servicemanager",
            class: "binder", perms: &A19_BINDER_PERMS[..] },
        AllowSpec { source: "servicemanager", target: "sovereignd",
            class: "binder", perms: &A19_BINDER_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "system_server",
            class: "fd", perms: &A19_FD_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "servicemanager",
            class: "fd", perms: &A19_FD_PERMS[..] },
    ]
}

/// Stage A.20's single permission bundle: opening
/// /dev/binder itself - the wall the attempt-37
/// park named verbatim (support bundle
/// sovereign-support-20261029-0145, 2026-10-29
/// 01:45 EDT). With A.18's exec chain and A.19's
/// runtime posture in place, the wake line moved
/// two rungs in one test: am now spawns and
/// app_process loads and runs to binder init, then
/// dies - "Binder driver '/dev/binder' could not
/// be opened. Error: 13 (Permission denied) ...
/// Fatal signal 6 (SIGABRT)". Query-pinned against
/// the shipped A.19 policy: sovereignd holds NO
/// ALLOW at all on binder_device:chr_file (not
/// even the dev_type-keyed { getattr } shell
/// carries), while shell's own keyed binder rule -
/// the binder_use posture of the one domain that
/// opens this driver successfully every day -
/// carries { ioctl read write open map } among its
/// wider set. This stage grants exactly that core
/// binder_use set, keyed on sovereignd, and
/// nothing else: the extra bits shell's rule also
/// carries (getattr lock append watch watch_reads)
/// are NOT named by the failure and stay out until
/// a denial names one - the ladder's evidence-led
/// minimal-delta rule. The key is NEW, so this
/// appends exactly one entry. Path traversal needs
/// nothing new either: the wake reached the open()
/// call itself, which proves the /dev path already
/// resolves for the daemon. Reasoning for the
/// stage as a whole is recorded at
/// apply_stage_a20.
const A20_BINDER_DEVICE_PERMS: [&str; 5] =
    ["ioctl", "read", "write", "open", "map"];

fn a20_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "sovereignd", target: "binder_device",
        class: "chr_file", perms: &A20_BINDER_DEVICE_PERMS[..] }]
}

/// Stage A.21's two permission bundles: the startup
/// posture of every `cmd` process the daemon spawns -
/// named verbatim by the founder-captured bugreport
/// of 2026-10-30 19:48 (bugreport-panther
/// CP3A.261005.002.A1-2026-10-30-19-48-44). Of the
/// 4,996 AVC denials in that report, 4,914 are exactly
/// these two, repeated for every daemon-run `cmd`
/// invocation (the Spy Cam / Spy Catch netpolicy
/// toggles are the standing callers):
///   avc: denied { create } for scontext=u:r:sovereignd:s0
///        tcontext=u:r:sovereignd:s0
///        tclass=unix_dgram_socket (2,870x)
///   avc: denied { read } for
///        name="u:object_r:servicemanager_prop:s0"
///        scontext=u:r:sovereignd:s0
///        tcontext=u:object_r:servicemanager_prop:s0
///        tclass=file (2,044x)
/// A `cmd` process opens its logging datagram socket
/// and reads the servicemanager property file before
/// it can speak binder (A.19/A.20 gave it the binder
/// reach itself); under the sovereignd domain both
/// startup steps are refused, so every such call
/// spams the audit log and starts degraded. This
/// stage grants exactly the two named permissions -
/// { create } on the domain's OWN datagram sockets
/// (self-keyed, the A.3 shape), and the file-read set
/// { getattr read open } on servicemanager_prop, the
/// same read posture Stage A.17 granted on selinuxfs.
/// No other perms are named by any denial and none
/// are granted - the ladder's evidence-led
/// minimal-delta rule. Both keys are NEW (no earlier
/// stage names unix_dgram_socket or
/// servicemanager_prop), so this appends exactly two
/// entries. Reasoning for the stage as a whole is
/// recorded at apply_stage_a21.
const A21_DGRAM_PERMS: [&str; 1] = ["create"];
const A21_SERVICEMANAGER_PROP_PERMS: [&str; 3] =
    ["getattr", "read", "open"];

fn a21_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "sovereignd",
            class: "unix_dgram_socket", perms: &A21_DGRAM_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "servicemanager_prop",
            class: "file", perms: &A21_SERVICEMANAGER_PROP_PERMS[..] },
    ]
}

/// Stage A.22's two permission bundles: the daemon's
/// read of shared-storage files through the
/// /data/media twin path - named by the Round 15
/// verdict test in support bundle
/// sovereign-support-20261031-0005 (2026-10-31
/// 00:03-00:04 EDT). Round 15 staged Root App Store
/// installs from the twin path to escape the FUSE
/// /sdcard wall, and its daemon log shows both copy
/// attempts dying exit 1:
///   cp "/data/media/0/Download/Sovereign/com.machiav3lli.backup.apk"
///       /data/local/tmp/sovereign-install.apk -> exit 1
/// while the app itself parsed that same APK at the
/// same minute (PackageParsing, app-log.txt) - the
/// file exists and is valid; only the daemon is
/// refused. Query-pinned against the shipped A.21
/// policy: sovereignd holds NO ALLOW on
/// media_rw_data_file, sdcardfs or fuse file classes.
/// Files under /data/media carry media_rw_data_file;
/// the twin path changed the spelling, not the label.
/// This stage grants exactly the read the staging
/// copy needs - { getattr read open } on
/// media_rw_data_file files, the A.17/A.21 file-read
/// posture - plus { search } on media_rw_data_file
/// directories for the path traversal (the /data leg
/// already rides the standing system_data_file dir
/// search). NO write, NO other class; the same grant
/// also unblocks the module engine's staging reads,
/// which stage module zips from the same tree (same
/// label, same wall, never device-proven). Both keys
/// are NEW, so this appends exactly two entries.
/// Reasoning for the stage as a whole is recorded at
/// apply_stage_a22.
const A22_MEDIA_FILE_PERMS: [&str; 3] = ["getattr", "read", "open"];
const A22_MEDIA_DIR_PERMS: [&str; 1] = ["search"];

fn a22_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "media_rw_data_file",
            class: "file", perms: &A22_MEDIA_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "media_rw_data_file",
            class: "dir", perms: &A22_MEDIA_DIR_PERMS[..] },
    ]
}

/// Stage A.23 (attempt 43): exactly one allow beyond
/// Stage A.22 - traversal of /data/media itself.
/// The 2026-10-31 00:45 bugreport's audit window holds
/// the denial verbatim (00:28:10, comm="cp"): sovereignd
/// denied { search } on media_userdir_file:dir at the
/// "media" component. plat_file_contexts line 534:
/// /data/media is media_userdir_file; only its
/// CONTENTS (/data/media/.*) are media_rw_data_file -
/// the label A.22 granted search on. Every staging
/// path therefore died at the first component: A.22's
/// read of the contents was unreachable, and the
/// ladder (Round 19) showed ls refused even at
/// /data/media itself while CapEff proved
/// DAC_OVERRIDE + DAC_READ_SEARCH + SYS_ADMIN all
/// effective - DAC was never this wall. This stage
/// grants exactly { search } on media_userdir_file
/// directories: traversal only, no listing, no other
/// class. The key is NEW, so this appends exactly
/// one entry. Reasoning for the stage as a whole is
/// recorded at apply_stage_a23.
const A23_USERDIR_DIR_PERMS: [&str; 1] = ["search"];

fn a23_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "media_userdir_file",
            class: "dir", perms: &A23_USERDIR_DIR_PERMS[..] },
    ]
}

/// Stage A.24's three permission bundles: ALL bit-merges
/// into existing entries, NO new avtab entries - the
/// Root App Store pm fix plus the A.21 completion.
///
/// Delta (a) - the pm hang fix. The Pm app_process
/// client runs in the sovereignd domain and streams the
/// staged APK out of /data/local/tmp into the install
/// session; that read is checked against the
/// (sovereignd, shell_data_file, file) entry the ladder
/// built for the Leg A shim install (section 6 { write
/// create getattr open } + A.5 { setattr rename } +
/// A.7 { unlink } - datum 0x0004283C, query-pinned
/// against the shipped A.23 policy), which carries NO
/// read. The denial for this same class was AVC-proven
/// at 02:04 on 2026-10-31, and the hang mechanism was
/// identified 2026-10-31 03:04: pm waits forever on a
/// stream its own domain may not read. This merge adds
/// exactly { read } to that entry.
///
/// Delta (b) - the A.21 completion. A.21 granted the
/// `cmd` startup posture named by the 2026-10-30
/// report ({ create } on the domain's own datagram
/// socket, { getattr read open } on
/// servicemanager_prop:file), but the 2026-10-31
/// 00:45 bugreport (br-1031) shows the same `cmd`
/// processes still denied on exactly the NEXT bits of
/// those same two operations, repeated hundreds of
/// times in its audit window - the distinct cmd AVC
/// kinds in that report are exactly:
///   avc: denied { write } for scontext=u:r:sovereignd:s0
///        tcontext=u:r:sovereignd:s0
///        tclass=unix_dgram_socket
///   avc: denied { connect } for scontext=u:r:sovereignd:s0
///        tcontext=u:r:sovereignd:s0
///        tclass=unix_dgram_socket
///   avc: denied { map } for
///        path="/dev/__properties__/u:object_r:servicemanager_prop:s0"
///        scontext=u:r:sovereignd:s0
///        tcontext=u:object_r:servicemanager_prop:s0
///        tclass=file
/// (writing to and connecting the logging datagram
/// socket, and mmap-ing the property file area - the
/// property read A.21 granted cannot complete without
/// map on this Android build.) This merge adds exactly
/// { write connect } to A.21's datagram entry and
/// exactly { map } to A.21's servicemanager_prop entry.
/// No other perms are named by any cmd denial in that
/// report and none are granted.
///
/// All three specs reuse existing keys, so insertion
/// MERGES: the avtab stays at 62,415 entries and the
/// file stays at Stage A.23's size. Reasoning for the
/// stage as a whole is recorded at apply_stage_a24.
const A24_SHELL_FILE_PERMS: [&str; 1] = ["read"];
const A24_DGRAM_PERMS: [&str; 2] = ["write", "connect"];
const A24_SERVICEMANAGER_PROP_PERMS: [&str; 1] = ["map"];

fn a24_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "shell_data_file", class: "file",
            perms: &A24_SHELL_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "sovereignd",
            class: "unix_dgram_socket", perms: &A24_DGRAM_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "servicemanager_prop",
            class: "file", perms: &A24_SERVICEMANAGER_PROP_PERMS[..] },
    ]
}

/// Stage A.25's two permission bundles: the Module
/// Store staging write wall - CANDIDATE ONLY (policy
/// artifact, no attempt image; the module grants get
/// their own verdict after the app-install verdict
/// lands). Named by the daemon log in support bundle
/// sovereign-support-20261031-0257 (2026-10-31
/// 06:56:27): module staging runs, in the sovereignd
/// domain,
///   rm -rf /data/media/0/Sovereign/module-stage/sovereign-core
///     && mkdir -p /data/media/0/Sovereign/module-stage/sovereign-core
///     && cp -r /data/user/0/com.sovereign.app/cache/module-unpack ...
/// and fails exit 1. Everything under /data/media/0
/// carries media_rw_data_file, on which A.22 granted
/// sovereignd read posture only ({ getattr read open }
/// on files, { search } on dirs) - the staging tree
/// cannot be created, populated or cleared under it.
/// The perms below are exactly what those three
/// commands exercise on that label, no more:
///   dir += { getattr write add_name remove_name
///     create rmdir }: stat + traversal bookkeeping
///     (getattr), directory-content modification
///     (write with add_name for mkdir -p / cp -r
///     creating entries, remove_name for rm -rf
///     clearing them), mkdir's own create, and rm's
///     rmdir. { search } already rides A.22.
///   file += { create write unlink }: cp -r creates
///     and writes the staged files; rm -rf unlinks
///     them. { getattr read open } already ride A.22.
/// NOT granted, because no staging command names
/// them: rename, reparent, setattr, append, lock,
/// ioctl, watch - they stay out until a denial or a
/// command line names one, the ladder's rule. Both
/// specs reuse A.22's keys, so insertion MERGES: the
/// avtab stays at 62,415 entries and the file stays
/// at Stage A.24's size. Reasoning for the stage as
/// a whole is recorded at apply_stage_a25.
const A25_MEDIA_DIR_PERMS: [&str; 6] =
    ["getattr", "write", "add_name", "remove_name", "create", "rmdir"];
const A25_MEDIA_FILE_PERMS: [&str; 3] = ["create", "write", "unlink"];

fn a25_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "media_rw_data_file",
            class: "dir", perms: &A25_MEDIA_DIR_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "media_rw_data_file",
            class: "file", perms: &A25_MEDIA_FILE_PERMS[..] },
    ]
}

/// Stage A.26's single permission bundle: the package
/// service lookup. Named verbatim by the device: with
/// Stage A.24 live (attempt 44), the Root App Store's
/// install tap stopped hanging and failed in about a
/// second, and the app's own failure toast (founder
/// screenshot, 2026-10-31 16:49) reads "Install did
/// not confirm: cmd: Can't find service: package".
/// The daemon-side install client - the `cmd`/`pm`
/// app_process running in the sovereignd domain -
/// resolves the PackageManager through servicemanager
/// before it can open a session, and sovereignd has
/// never held a service_manager allow on any service
/// type, so the lookup itself is denied and the
/// client exits 20. The type is pinned against the
/// shipped policy's own symbol table: the A.24 binary
/// carries exactly one package-service type,
/// package_service (there is no
/// package_manager_service). This stage inserts
/// exactly ONE new entry: allow sovereignd
/// package_service:service_manager { find } - a new
/// key, so the avtab grows by one entry to 62,416.
/// NOT granted, because nothing has named them: find
/// on any other service (installd is spoken to by
/// system_server, not by this client; a further
/// missing lookup will name itself the same way this
/// one did), and add/remove on service_manager, which
/// belong to service publishers, not consumers.
const A26_PACKAGE_SERVICE_PERMS: [&str; 1] = ["find"];

fn a26_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "package_service",
            class: "service_manager", perms: &A26_PACKAGE_SERVICE_PERMS[..] },
    ]
}

/// Stage A.27's single permission bundle: the
/// shell-command fd handoff. Named verbatim by the
/// device: with Stage A.26 live (attempt 45), the
/// install client FOUND the package service and its
/// shell-command transaction then died inside the
/// binder driver - kernel: "translate fd failed",
/// BR_FAILED_REPLY with -EPERM - and the audit line
/// (bugreport-attempt45, 2026-11-01 01:56:30, audit
/// serial 439) reads: avc denied { use } for
/// comm="cmd" on a pipe fd, scontext=system_server
/// tcontext=sovereignd tclass=fd. The receiver is
/// system_server: its binder thread must USE the
/// stdin/stdout/stderr pipe fds the `cmd` process
/// (running in the sovereignd domain, under the
/// daemon's exec harness) carries in the
/// shell-command parcel, and the fds belong to
/// sovereignd. `cmd package` streams all shell I/O
/// through those fds, so without this grant the
/// driver refuses the fd translation and the call
/// never lands - the client surfaces it as "Failed
/// transaction (2147483646)". This stage inserts
/// exactly ONE new entry: allow system_server
/// sovereignd:fd { use }. NOT granted, because
/// nothing has named them: fd use in the reverse
/// direction (sovereignd using other domains' fds),
/// and the same report's unrelated sovereignd
/// denials (app_process reads of
/// userdebug_or_eng_prop, cut on proc_uptime, ls
/// search on adb_data_file) - those belong to other
/// flows and stay out until their own verdicts name
/// them, the ladder's rule.
const A27_FD_PERMS: [&str; 1] = ["use"];

fn a27_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "system_server", target: "sovereignd",
            class: "fd", perms: &A27_FD_PERMS[..] },
    ]
}

/// Stage A.28's single permission bundle: reading
/// the shell-command pipe. Named verbatim by the
/// device: with Stage A.27 live (attempt 46), the
/// fd { use } denial is GONE - system_server may
/// hold the `cmd` process's pipe fds - and the
/// transaction now dies one check later, at audit
/// serial 473 (bugreport-attempt46, 2026-11-01
/// 01:30:14): avc denied { read } for comm="cmd" on
/// a pipe, scontext=system_server tcontext=
/// sovereignd tclass=fifo_file. Holding an fd and
/// reading the pipe behind it are separate checks;
/// the shell command's output stream is exactly
/// that read. This stage grants exactly the named
/// permission: allow system_server
/// sovereignd:fifo_file { read }. NOT granted,
/// because nothing has named them: { write } on the
/// same pipes (the stdin direction - if a later
/// flow needs it, its denial will name it, the
/// ladder's rule), { open } (pipes arrive already
/// open, by fd passing), and the report's unrelated
/// sovereignd denials (app_process prop reads, ls
/// on adb_data_file, cut on proc_uptime), which
/// belong to other flows.
const A28_FIFO_PERMS: [&str; 1] = ["read"];

fn a28_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "system_server", target: "sovereignd",
            class: "fifo_file", perms: &A28_FIFO_PERMS[..] },
    ]
}

/// Stage A.29's single permission bundle: writing
/// the shell-command pipe. Named verbatim by the
/// device: with Stage A.28 live (attempt 47), the
/// fifo_file { read } denial is GONE - system_server
/// may read the `cmd` process's pipes - and the
/// transaction now dies at the return stream, at
/// audit serials 142, 398 and 461
/// (bugreport-attempt47, 2026-11-01): avc denied
/// { write } for comm="cmd" on a pipe,
/// scontext=system_server tcontext=sovereignd
/// tclass=fifo_file. A shell command is a two-way
/// stream: the service reads the request and writes
/// its output and result back through fds the
/// client owns; A.28 opened the first direction
/// and this stage opens the second. The bit MERGES
/// into A.28's (system_server, sovereignd,
/// fifo_file) entry, whose datum becomes
/// { read write }; the avtab count does not change.
/// NOT granted, because nothing has named them:
/// any further class or direction (the install
/// session's own steps run inside system_server
/// once the shell command lands; if a later denial
/// names more, it gets its own stage, the ladder's
/// rule) and the report's unrelated sovereignd
/// denials (app_process prop reads, ls on
/// adb_data_file, cut on proc_uptime).
const A29_FIFO_PERMS: [&str; 1] = ["write"];

fn a29_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "system_server", target: "sovereignd",
            class: "fifo_file", perms: &A29_FIFO_PERMS[..] },
    ]
}

/// Stage A.30's two permission bits: the daemon
/// domain's access to selinuxfs itself. Named
/// verbatim by the device: with Stage A.29 live
/// (attempt 48), the entire A.26-A.29 family is
/// SILENT - the package service find, the fd
/// handoff and both pipe directions are granted -
/// and the install's failure signature changed
/// (exit 2 -> exit 255) because the transaction
/// now gets through and the `cmd` process the
/// DAEMON spawns dies in its own libselinux
/// machinery, at the tap instant (audits 147/148,
/// bugreport-attempt48, 2026-11-01): avc denied
/// { map } for comm="cmd" on /sys/fs/selinux/status
/// and avc denied { read } for comm="cmd" on the
/// selinuxfs "perms" directory, both
/// scontext=sovereignd tcontext=selinuxfs. Stock
/// domains inherit this access from the platform's
/// base domain grants; sovereignd is a bare type
/// with no attribute inheritance, so the base
/// grants surface one audit line at a time.
/// EXACTLY the two named bits: { map } on the
/// selinuxfs file class (the status page the
/// runtime mmaps) and { read } on the selinuxfs
/// dir class (the perms directory the runtime
/// enumerates to resolve class/perm names).
/// The file-class companions { getattr read
/// open } are NOT this stage's doing - Stage A.17
/// granted them in October for the daemon's own
/// enforcing-status read, and A.30's { map } bit
/// merges into that same entry. NOT granted by
/// A.30, because nothing has named them: write
/// access to
/// selinuxfs of any kind (the daemon never sets
/// policy state), and the report's unrelated
/// sovereignd denials (app_process prop reads,
/// ls on adb_data_file, cut on proc_uptime).
const A30_FILE_PERMS: [&str; 1] = ["map"];
const A30_DIR_PERMS: [&str; 1] = ["read"];

fn a30_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "selinuxfs",
            class: "file", perms: &A30_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "selinuxfs",
            class: "dir", perms: &A30_DIR_PERMS[..] },
    ]
}

/// Stage A.31's single permission bit: opening the
/// selinuxfs perms directory. Named verbatim by
/// the device: with Stage A.30 live (attempt 49),
/// the status-page { map } and perms-dir { read }
/// denials are both GONE, and exactly one denial
/// remains at the tap instant (audit 381,
/// bugreport-attempt49, 2026-11-01): avc denied
/// { open } for comm="cmd" on
/// /sys/fs/selinux/class/file/perms,
/// scontext=sovereignd tcontext=selinuxfs
/// tclass=dir. The runtime's class/perm walk is a
/// staircase - map the status page, read the
/// directory, open the directory, then read the
/// perm entries inside - and each tread is its
/// own check. The bit MERGES into A.30's
/// (sovereignd, selinuxfs, dir) entry, whose datum
/// becomes { read open }; the avtab count does
/// not change. NOT granted, because nothing has
/// named them: { write } on selinuxfs of any
/// class (the access-check node is a candidate
/// future tread - if the walk reaches it, its
/// own audit line will say so) and the report's
/// unrelated sovereignd denials (app_process prop
/// reads, ls on adb_data_file, cut on proc_uptime).
const A31_DIR_PERMS: [&str; 1] = ["open"];

fn a31_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "selinuxfs",
            class: "dir", perms: &A31_DIR_PERMS[..] },
    ]
}

/// Stage A.32's single permission bit: writing the
/// selinuxfs access-check node. Named verbatim by
/// the device: with Stage A.31 live (attempt 50),
/// the whole class/perm staircase is climbed -
/// status page mapped, perms directory read and
/// opened, entries read - and exactly one denial
/// remains at the tap instant (audit 359,
/// bugreport-attempt50, 2026-11-01): avc denied
/// { write } for comm="cmd" on name="access",
/// scontext=sovereignd tcontext=selinuxfs
/// tclass=file. Having resolved the tables, the
/// runtime performs the access check itself, and
/// the check is a WRITE to /sys/fs/selinux/access.
/// The bit MERGES into the (sovereignd, selinuxfs,
/// file) entry Stage A.17 created, whose datum
/// becomes { getattr read open map write }; the
/// avtab count does not change. The write reaches
/// only the access node semantics - the kernel
/// computes an allowed mask from the query; this
/// grant cannot set policy state (the policy-load
/// and setenforce nodes are separate operations
/// gated by their own checks, none named here).
/// NOT granted, because nothing has named them:
/// any other selinuxfs operation, and the
/// report's unrelated sovereignd denials
/// (app_process prop reads, ls on adb_data_file,
/// cut on proc_uptime).
const A32_FILE_PERMS: [&str; 1] = ["write"];

fn a32_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "selinuxfs",
            class: "file", perms: &A32_FILE_PERMS[..] },
    ]
}

/// Stage A.33's single permission bit: asking the
/// kernel's security server to compute an access
/// decision at all. Named verbatim by the device:
/// with Stage A.32 live (attempt 51), the
/// access-node { write } denial is GONE - the
/// query now reaches the kernel - and exactly one
/// denial remains at the tap instant (audit 392,
/// bugreport-attempt51, 2026-11-01): avc denied
/// { compute_av } for comm="cmd",
/// scontext=sovereignd tcontext=kernel
/// tclass=security. The security class's
/// compute_av is the standing authorization to
/// REQUEST a computed decision; stock domains
/// that perform access checks carry it from the
/// platform's base grants, and sovereignd, a bare
/// type, does not. The grant authorizes asking -
/// the answer is still computed from the policy's
/// allow rules, so this bit alone permits
/// nothing the policy otherwise denies. New key
/// (no prior sovereignd -> kernel entry exists in
/// the ladder): an insertion; the avtab grows by
/// one to 62,420. NOT granted, because nothing
/// has named them: the security class's other
/// operations (compute_create, compute_relabel,
/// compute_user, setenforce, setbool, setsecparam,
/// setcheckreqprot, read_policy, load_policy,
/// validate_trans) - several of those are
/// policy-administration powers this domain must
/// never hold, and each would need its own audit
/// line and its own founder-visible stage - and
/// the report's unrelated sovereignd denials
/// (app_process prop reads, ls on adb_data_file,
/// cut on proc_uptime).
const A33_SECURITY_PERMS: [&str; 1] = ["compute_av"];

fn a33_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "kernel",
            class: "security", perms: &A33_SECURITY_PERMS[..] },
    ]
}

/// Stage A.34's single permission: finding the
/// activity service through servicemanager. Named
/// verbatim by the device: with Stage A.33 live
/// (attempt 52), a stranger app's root request
/// parks correctly in sovereignd and the daemon
/// tries to wake the grant prompt with
/// `/system/bin/am start -n
/// com.sovereign.app/.GrantPromptActivity` - and
/// the wake dies in the client: daemon log,
/// support bundle sovereign-support-20261107-0015
/// (2026-11-07 05:12:38 UTC): grant wake: id=1 am
/// status=exit status: 20, stderr "cmd: Can't
/// find service: activity". The `am` process runs
/// in the sovereignd domain and resolves the
/// ActivityManager through servicemanager before
/// it can start anything; sovereignd holds a
/// service_manager { find } on package_service
/// (Stage A.26, which made the install client's
/// identical lookup work) but has never held one
/// on activity_service, so this lookup is denied
/// and the client exits 20, the parked request
/// times out at 60 s (silence = deny), and the
/// owner never sees the prompt. The type is
/// pinned against the shipped policy's own
/// symbol table: the A.33 binary carries exactly
/// one activity-service type, activity_service.
/// This stage inserts exactly ONE new entry:
/// allow sovereignd
/// activity_service:service_manager { find } - a
/// new key, so the avtab grows by one entry to
/// 62,421. NOT granted, because nothing has named
/// them: find on any other service, and
/// add/remove on service_manager, which belong
/// to service publishers, not consumers. If the
/// `am` transaction then names a binder
/// permission against system_server, that denial
/// gets its own stage the same way this one did.
const A34_ACTIVITY_SERVICE_PERMS: [&str; 1] = ["find"];

fn a34_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "activity_service",
            class: "service_manager", perms: &A34_ACTIVITY_SERVICE_PERMS[..] },
    ]
}

/// Stage A.35 (OTA Survival): the block-device
/// grant for the daemon's `write-vendor-image`
/// verb (daemon/src/ota.rs, shipped code-only in
/// sovereignd v0.8.0). The verb writes a staged,
/// hash-verified vendor image to the NON-running
/// slot's vendor partition at
/// /dev/block/by-name/vendor_<slot> and proves
/// the write by full readback hash; without a
/// policy grant the partition open fails closed
/// on-device, which is the state the code has
/// shipped in until this rung. The target type
/// is pinned from the device's own file_contexts
/// (vendor recon, 2026-10-24): no vendor-specific
/// block type exists - the plat catch-all
/// /dev/block(/.*)? rules the vendor node as
/// block_device, and vendor_block_device is not
/// a type in this policy. A fresh query on the
/// Stage A.34 artifact names blk_file as the
/// ONLY hole: sovereignd already holds
/// block_device:lnk_file and device:dir { search }
/// (the traversal legs), and NO ALLOW at all on
/// block_device:blk_file. This stage adds exactly
/// ONE spec: allow sovereignd block_device:blk_file
/// { open read write getattr ioctl } - the perms
/// trimmed to ota.rs's actual write path:
/// File::open for target size (open, getattr via
/// metadata, ioctl for BLKGETSIZE64 when metadata
/// reports 0), the OpenOptions write-open (open,
/// write), and the File::open readback (open,
/// read). NOT granted, because the write path
/// never uses them: lock, setattr, append, create
/// and every other blk_file perm; no other target,
/// no other class, NO new types.
const A35_BLOCK_DEVICE_PERMS: [&str; 5] =
    ["open", "read", "write", "getattr", "ioctl"];

fn a35_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "block_device",
            class: "blk_file", perms: &A35_BLOCK_DEVICE_PERMS[..] },
    ]
}

/// Stage A.36 (su plant, un-parked 2026-11-12):
/// the two system_data_file grants the daemon's
/// /data/local/su plant has been missing since
/// Attempt 55. This is the design first recorded
/// 2026-11-07 under the A.35 number and parked
/// the same night when A.35 went to OTA Survival
/// instead; the founder un-parked it 2026-11-12
/// under this rung, on his word. Evidence chain:
/// Attempt 55's daemon (v0.8.1) tried to plant
/// its second su copy at /data/local/su at boot
/// and failed with "Permission denied (os error
/// 13)" in its own log; the on-device label audit
/// named why - /data/local is system_data_file
/// while /data/local/tmp is shell_data_file, and
/// sovereignd's standing system_data_file access
/// (the A.10 packages.xml resolver entries) is
/// dir { search } and file { read getattr open }
/// only: traverse and read, never create. The
/// plant itself already exists in the daemon
/// (temp sibling, chmod 0755, rename over the
/// destination), and the planted file inherits
/// system_data_file, which is all the design
/// asks of it: fixed-path root checkers stat the
/// plant, and a granted exec runs via PATH to
/// /vendor/bin/su, where the A.13-A.15 door
/// stands - appdomain holds { read getattr map }
/// on system_data_file:file and NO execute (the
/// same Nov 7 query), so the plant is a beacon,
/// never an exec target. This stage adds exactly
/// TWO specs, both MERGING into the two A.10
/// keys - no new avtab entries:
///   sovereignd system_data_file:dir
///     { add_name remove_name write } - create
///     and remove the plant inside /data/local.
///   sovereignd system_data_file:file
///     { create write setattr rename unlink } -
///     write the temp sibling, chmod it, rename
///     it over the destination, replace it on
///     later boots.
/// NOT granted: any read-side widening, execute
/// on either key, every other class or target;
/// NO new types. SELinux has no path scoping,
/// so the grants are type-wide by construction -
/// accepted 2026-11-07 when these exact grants
/// were first approved: they extend sovereignd
/// only, and sovereignd is already the device's
/// root authority.
const A36_SYSDATA_DIR_PERMS: [&str; 3] =
    ["add_name", "remove_name", "write"];
const A36_SYSDATA_FILE_PERMS: [&str; 5] =
    ["create", "write", "setattr", "rename", "unlink"];

fn a36_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "system_data_file", class: "dir",
            perms: &A36_SYSDATA_DIR_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "system_data_file", class: "file",
            perms: &A36_SYSDATA_FILE_PERMS[..] },
    ]
}

/// Stage A.37 (grants-door completion, from attempt 59, 2026-11-23):
/// the base `untrusted_app` was granted the connectto doorbell to
/// sovereignd in A.1's ladder (Leg C), but modern apps run in the
/// VERSIONED app domains, which never inherited it. Root Checker's su
/// was denied `{ connectto }` in untrusted_app_34. This adds the same
/// one grant to each versioned domain. See policypatch/STAGE-A37-spec.md.
fn a37_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "untrusted_app_25", target: "sovereignd",
            class: "unix_stream_socket", perms: &["connectto"] },
        AllowSpec { source: "untrusted_app_27", target: "sovereignd",
            class: "unix_stream_socket", perms: &["connectto"] },
        AllowSpec { source: "untrusted_app_29", target: "sovereignd",
            class: "unix_stream_socket", perms: &["connectto"] },
        AllowSpec { source: "untrusted_app_30", target: "sovereignd",
            class: "unix_stream_socket", perms: &["connectto"] },
        AllowSpec { source: "untrusted_app_32", target: "sovereignd",
            class: "unix_stream_socket", perms: &["connectto"] },
        AllowSpec { source: "untrusted_app_34", target: "sovereignd",
            class: "unix_stream_socket", perms: &["connectto"] },
    ]
}

/// Stage A.3 (attempt 19): exactly one allow beyond Stage A.2 —
/// the daemon's lifecycle permissions on its OWN processes.
///
/// Attempt 18 forensics (bugreport-a18): the A.2 self-socket grant
/// carried sovereignd past socket creation, and the shim install
/// (Leg A) finally ran — and the daemon then died where it spawns
/// the command child: the ONLY sovereignd process-class denials
/// in the report were `denied { fork }` (x158) and
/// `denied { signal }` (x316), both scontext=tcontext=sovereignd.
/// A first A.3 draft mirrored vold's ENTIRE self-rule closure
/// (14 entries incl. vold's full capability set, a lockdown grant,
/// uevent-netlink and keyring classes); the measured delta was far
/// beyond the evidence and the run stopped at its sanity gate.
/// This rescope follows the house method — evidence-led minimal
/// deltas: the ONLY sovereignd self:process denial class ever
/// observed in any bugreport (a15/a17/a18) is { fork, signal }.
///
/// The set is vold's measured (vold, vold, process) grant — datum
/// 0x00277f35 in the stock file, verified against this binary's
/// class table (class process has no comkey; values fork=1,
/// sigchld=3, sigstop=5, signull=6, getsched=9, setsched=10,
/// getsession=11, getpgid=12, setpgid=13, getcap=14, setcap=15,
/// getattr=17, setexec=18, setfscreate=19, setrlimit=22) — PLUS
/// signal (value 7; the observed denial) PLUS sigkill (value 4;
/// a disclosed judgment addition: the daemon's core job includes
/// killing its own session children). Nothing else: the other
/// classes from the stopped draft (capability, lockdown,
/// netlink_kobject_uevent, key, ...) stay out until a log names
/// them. Composed datum 0x00277F7D. The key (sovereignd,
/// sovereignd, process) is NEW — sovereignd's only self entry in
/// A.2 is the unix_stream_socket one — so this appends exactly
/// one entry; it does NOT touch the (init, sovereignd, process)
/// entry carrying transition+siginh+rlimitinh+noatsecure.
const A3_PROCESS_PERMS: [&str; 17] = [
    "fork", "sigchld", "sigstop", "signull", "getsched", "setsched",
    "getsession", "getpgid", "setpgid", "getcap", "setcap", "getattr",
    "setexec", "setfscreate", "setrlimit", "signal", "sigkill",
];

fn a3_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "sovereignd", target: "sovereignd",
        class: "process", perms: &A3_PROCESS_PERMS[..] }]
}

/// Stage A.4 (attempt 20): exactly one allow beyond Stage A.3 —
/// the daemon's DAC-override rights on its OWN capability set.
///
/// Attempt 19 forensics (bugreport-a19 + live probes): the A.3
/// self-process grant made sovereignd STABLE for the first time
/// in its own domain — one start, no exits, init reports the
/// service [running], pidof returns the boot pid. The ENTIRE
/// report then contains exactly two sovereignd AVCs, both
/// `denied { dac_override }` with scontext=tcontext=sovereignd,
/// tclass=capability — no file-class denials (the §6 Leg A
/// shell_data_file grants are correct), no socket or process
/// denials. And /data/local/tmp holds no su and no
/// .su.installing residue: the Leg A shim install died at its
/// first write. The install creates /data/local/tmp/.su
/// .installing in a shell-owned directory (drwxrwx--x); the
/// daemon runs as uid 0, but the SELinux capability class gates
/// CAP_DAC_OVERRIDE separately from the file rules, so the
/// create fails EACCES before a single byte lands — the file
/// rules pass; the capability layer stops it.
///
/// The set is exactly the two DAC bits: dac_override (the
/// observed denial) and dac_read_search (a disclosed judgment
/// addition — the inseparable sibling for root file access:
/// any file operation that needs the write-side override
/// family reaches for the read-side twin next). Everything
/// else in the capability class — sys_admin, sys_ptrace,
/// net_admin, mknod, chown, fowner, kill, ... — stays OUT
/// until a log names it; the stopped full-closure draft's
/// vold-parity capability datum (0x08AC103F, 12 names) is
/// deliberately NOT mirrored. Composed against this file's
/// class table (class capability has no comkey; values
/// dac_override=2, dac_read_search=3), datum 0x00000006. The
/// key (sovereignd, sovereignd, capability) is NEW —
/// sovereignd's A.3 self entries are the unix_stream_socket
/// and process ones — so this appends exactly one entry.
const A4_CAP_PERMS: [&str; 2] = ["dac_override", "dac_read_search"];

fn a4_allow_specs() -> Vec<AllowSpec> {
    vec![AllowSpec { source: "sovereignd", target: "sovereignd",
        class: "capability", perms: &A4_CAP_PERMS[..] }]
}

/// Stage A.5 (attempt 21): NO new entries — two bit-merges into
/// the §6 Leg A entries, completing the shim install's syscall
/// sequence.
///
/// Attempt 20 forensics (founder's live probes, 2026-10-25
/// 17:28): the A.4 DAC grant unblocked the install's write —
/// the daemon stays up (one start, pidof answers) and
/// /data/local/tmp/.su.installing EXISTS at the exact shim
/// size (397,984 bytes, root-owned) — but it still wears mode
/// 0600 and its temp name: the install sequence (read
/// /vendor/bin/su -> write .su.installing -> chmod 0755 ->
/// rename to su) died AT the chmod, before the rename.
///
/// Step-0 oracle dump of the shipped A.4 file (this crate,
/// 2026-10-25) shows the state the merges start from:
///   (sovereignd, shell_data_file, file) datum 0x0004001C
///     = { write create getattr open } — setattr ABSENT
///   (sovereignd, shell_data_file, dir) datum 0x12000014
///     = { write getattr add_name search } — remove_name
///     ABSENT (add_name already present from §6)
/// So the chmod has no grant to land on, and the rename behind
/// it was never audited either.
///
/// The merges are exactly the checks the kernel will run on
/// OUR OWN known code sequence — nothing more:
///   file += { setattr, rename }: chmod(2) is a file setattr
///     check; rename(2) checks file rename on the moved inode.
///   dir += { remove_name }: rename(2) checks dir remove_name
///     on the source name and dir add_name on the destination
///     name — same directory here, and add_name is already in
///     the §6 grant, so only remove_name is missing.
/// Both specs reuse the §6 Leg A keys, so insertion MERGES
/// into those entries (avtab_insert_merging): the avtab count
/// does not move (62,390) and the file does not grow. This is
/// not parity mirroring — every added bit is named by a
/// specific syscall in the daemon's fixed install sequence.
const A5_FILE_PERMS: [&str; 2] = ["setattr", "rename"];
const A5_DIR_PERMS: [&str; 1] = ["remove_name"];

fn a5_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "shell_data_file", class: "file",
            perms: &A5_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "shell_data_file", class: "dir",
            perms: &A5_DIR_PERMS[..] },
    ]
}

/// Stage A.6 (attempt 22): exactly two allows beyond Stage A.5 —
/// the sovereignd self-grants the first live su sessions proved
/// the session machinery needs: its own pipes (fifo_file) and
/// /proc traversal (dir search).
///
/// Attempt 21 forensics (bugreport-a21b, pulled 2026-10-25
/// 17:59, covering the first live su sessions): the session
/// path works structurally — the daemon accepted the shim,
/// authed it, spawned `sh` in the sovereignd domain
/// (exec_no_trans), and the shim faithfully relayed the
/// daemon's terminal exit frame: EXIT=127, no output. The
/// ENTIRE report holds exactly two sovereign denial kinds:
///   denied { read } scontext=tcontext=sovereignd
///     tclass=fifo_file (x18) — the daemon's pump threads
///     reading the child's pipes (path=pipe:[...]);
///   denied { search } scontext=tcontext=sovereignd
///     tclass=dir (x33) — /proc/<pid> dirs (dev=proc), the
///     session actors walking /proc.
/// No other sovereign AVCs exist. The output never flowed
/// because the pumps could not read the pipes, and the child
/// died at 127 before producing any.
///
/// fifo_file { read write }: read is the observed denial.
/// write is a disclosed sibling: the child runs in this same
/// domain (exec_no_trans) and writes its output into these
/// same pipes — zero write denials were observed only because
/// the child died at 127 before producing output. No other
/// fifo bits. dir { search } is exactly the observed /proc
/// traversal; read/open/getattr are NOT added — no log names
/// them. Both keys are NEW (sovereignd's A.5 self entries are
/// the unix_stream_socket, process and capability ones), so
/// both inserts APPEND: nel 62,390 -> 62,392, file +24 bytes.
const A6_FIFO_PERMS: [&str; 2] = ["read", "write"];
const A6_DIR_PERMS: [&str; 1] = ["search"];

fn a6_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "sovereignd", class: "fifo_file",
            perms: &A6_FIFO_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "sovereignd", class: "dir",
            perms: &A6_DIR_PERMS[..] },
    ]
}

/// Stage A.7 (attempt 23): exactly two changes beyond Stage
/// A.6 — one bit-merge into an existing entry and one new
/// entry, both named verbatim by bugreport-a22 (pulled
/// 2026-10-25 18:20; the full census holds exactly TWO
/// sovereign denial kinds, nothing else):
///
///   denied { read } scontext=tcontext=sovereignd
///     tclass=lnk_file (x49), comm="sh" — targets
///     /proc/self/fd/<n> and /proc/self/exe. The dynamic
///     linker in session children readlinks those paths
///     while resolving libraries (live warnings on attempt
///     22: "unable to get realpath for the library" for
///     libc/libdl/libm/libc++/libnetd_client), and the
///     session's `id` died as "inaccessible or not found"
///     with NO execute-class AVC anywhere in the report —
///     the readlink failure is the prime suspect for the
///     exec death.
///   denied { unlink } scontext=sovereignd
///     tcontext=shell_data_file tclass=file (x4),
///     comm="sovereignd" at boot — targets "su" and
///     ".su.installing": the daemon's shim-install REPLACE
///     path (an older shim already installed) unlinks
///     before rewriting and is refused. The a22 image
///     carries sushim 0.1.1 while the phone's installed
///     copy may still be 0.1.0 because of this.
///
/// The changes are exactly those two:
///   file += { unlink }: this spec carries the §6 Leg A
///     key, so it MERGES into that entry — its A.5/A.6
///     datum 0x0004203C gains exactly the unlink bit
///     (file common unlink=12 -> 0x00000800; absent from
///     0x0004203C — asserted against the A.6 policy by the
///     regression test before the merge is trusted).
///   (sovereignd, sovereignd, lnk_file) { read }: a NEW
///     entry — lnk_file takes the `file` common, so read=2
///     composes datum 0x00000002. Read is the only
///     observed denial; no other lnk bits are added.
/// NO execute grants (none were denied) and no other bits:
/// the avtab gains exactly one entry (62,392 -> 62,393)
/// and the file grows by exactly 12 bytes over A.6.
const A7_FILE_PERMS: [&str; 1] = ["unlink"];
const A7_LNK_PERMS: [&str; 1] = ["read"];

fn a7_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "shell_data_file", class: "file",
            perms: &A7_FILE_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "sovereignd", class: "lnk_file",
            perms: &A7_LNK_PERMS[..] },
    ]
}

/// Stage A.8 (attempt 24): exactly three changes beyond Stage
/// A.7 — two NEW entries and one bit-merge, all named verbatim
/// by bugreport-a23 (pulled 2026-10-25 18:53; the full census
/// holds exactly THREE sovereign denial kinds, the daemon
/// started once and runs, and there are NO install denials —
/// A.7's unlink merge closed the replace path):
///
///   denied { getattr } scontext=sovereignd
///     tcontext=toolbox_exec tclass=file (x8),
///     path=/system/bin/toybox, comm="sh" — the session
///     shell stats the toybox binary during its PATH search
///     for `id`; denied, it never reaches execve. This is
///     the wall behind "id: inaccessible or not found", now
///     the ONLY line in the verdict output (A.7's lnk_file
///     grant already cleared the linker spam).
///   denied { getattr } scontext=sovereignd
///     tcontext=vendor_toolbox_exec tclass=file (x8),
///     path=/vendor/bin/toybox_vendor — the same PATH search
///     walking /vendor/bin (the daemon's session PATH is
///     /product/bin:/apex/com.android.runtime/bin:/system/bin:
///     /system/xbin:/vendor/bin, read from the daemon source).
///   denied { ioctl } scontext=tcontext=sovereignd
///     tclass=fifo_file (x16), ioctlcmd=0x5401 (TCGETS) on
///     the session pipes, comm="sh" — the shell probes
///     whether its stdio is a terminal.
///
/// The changes are exactly those three:
///   (sovereignd, toolbox_exec, file) and
///   (sovereignd, vendor_toolbox_exec, file), each
///   { getattr read open execute_no_trans }: getattr is the
///   observed denial; read/open/execute_no_trans are the
///   disclosed exec-half of the same operation — the shell
///   stats the binary for exactly one reason, to run it, and
///   a getattr-only grant would move the wall one syscall
///   later. The set mirrors the exec core of Leg D's grant
///   on shell_exec (which additionally carries map and
///   execute for the daemon's own direct spawn; neither is
///   added here — no log names them on the toolbox path).
///   Both keys are NEW (no A.7 entry targets either toolbox
///   type from sovereignd), so both inserts APPEND.
///   fifo_file += { ioctl }: this spec carries the A.6 self
///   key, so it MERGES into that entry — its A.6/A.7 datum
///   0x00000006 { read write } gains exactly the ioctl bit
///   (fifo_file takes the `file` common, ioctl=1 ->
///   0x00000001; absent from 0x00000006 — asserted against
///   the A.7 policy by the regression test before the merge
///   is trusted).
/// NO other bits — in particular no system_file grants
/// (nothing named them): the avtab gains exactly two
/// entries (62,393 -> 62,395) and the file grows by exactly
/// 24 bytes over A.7.
const A8_TOOLBOX_PERMS: [&str; 4] = ["getattr", "read", "open", "execute_no_trans"];
const A8_FIFO_PERMS: [&str; 1] = ["ioctl"];

fn a8_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "toolbox_exec", class: "file",
            perms: &A8_TOOLBOX_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "vendor_toolbox_exec", class: "file",
            perms: &A8_TOOLBOX_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "sovereignd", class: "fifo_file",
            perms: &A8_FIFO_PERMS[..] },
    ]
}

/// Stage A.9 (attempt 25): exactly two changes beyond Stage
/// A.8 — both bit-merges into existing entries, both named
/// verbatim by bugreport-a24 (pulled 2026-10-25 ~21:37; the
/// full census holds exactly ONE sovereign denial kind,
/// nothing else — A.8's getattr fix and fifo ioctl merge
/// both landed, the daemon started once and runs, and there
/// are NO install denials):
///
///   denied { execute } scontext=sovereignd
///     tcontext=toolbox_exec tclass=file, name="toybox",
///     comm="sh" — the session shell found toybox in its
///     PATH search (A.8's getattr worked) and the execve
///     itself was refused.
///   denied { execute } scontext=sovereignd
///     tcontext=vendor_toolbox_exec tclass=file,
///     name="toybox_vendor", comm="sh" — the same execve
///     on the /vendor/bin leg of the search.
///
/// Attempt 24's verdict line moved exactly as the A.8 design
/// predicted it could: attempt 23's "id: inaccessible or
/// not found" (died at getattr, before execve) became
/// attempt 24's "id: can't execute: Permission denied"
/// (reached execve, refused there). file { execute } is
/// the bit execve requires beyond execute_no_trans.
///
/// The changes are exactly those two merges:
///   toolbox_exec entry += { execute map } and
///   vendor_toolbox_exec entry += { execute map }: both
///   specs carry the A.8 keys, so they MERGE into those
///   entries — each datum 0x02040012 { read getattr open
///   execute_no_trans } gains exactly those two bits
///   (0x00004400; absent from 0x02040012 — asserted against
///   the A.8 policy by the regression test before the
///   merge is trusted), becoming 0x02044412, identical in
///   value to Leg D's (sovereignd, shell_exec, file)
///   datum. execute is the observed denial; map is the
///   disclosed exec sibling — execve of a dynamically
///   linked binary requires the linker to mmap the file,
///   and Leg D carries map for exactly that reason. A
///   merge without map would risk moving the wall one
///   syscall later, the failure shape A.8's own doc
///   warned about for getattr-only grants.
/// NO new entries and no other bits: the avtab stays at
/// 62,395 entries and the file stays at Stage A.8's size.
const A9_TOOLBOX_PERMS: [&str; 2] = ["execute", "map"];

fn a9_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "toolbox_exec", class: "file",
            perms: &A9_TOOLBOX_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "vendor_toolbox_exec", class: "file",
            perms: &A9_TOOLBOX_PERMS[..] },
    ]
}

/// Stage A.10 (attempt 26): exactly four changes beyond Stage
/// A.9 — one bit-merge and three new entries. The first two
/// are named verbatim by bugreport-a25 (pulled 2026-10-25
/// ~22:02; the FULL census of the WINNING attempt-25 build
/// holds exactly TWO sovereign denial kinds, nothing else —
/// the ladder's step-3 verdict `su -c id` already answers
/// uid=0(root), and these two denials are the only marks
/// left on the session path):
///
///   denied { read } scontext=tcontext=sovereignd
///     tclass=file, name="current", dev=proc, comm="id" —
///     the session's `id` reading /proc/self/attr/current
///     (a proc file labeled with the process's OWN domain
///     type) to print its context= field; refused, toybox
///     prints "context=?" in an otherwise perfect verdict.
///   denied { getattr } scontext=tcontext=sovereignd
///     tclass=fifo_file, path="pipe:[...]", comm="id" —
///     the same `id` fstat-ing its own stdout session pipe;
///     the A.6/A.8 fifo datum { ioctl read write } never
///     carried getattr. Output was unaffected (read/write
///     held), but every future session command stats its
///     pipes and some tools are less forgiving than `id`.
///
/// The changes for those two:
///   fifo_file += { getattr }: this spec carries the A.6
///     self key, so it MERGES into that entry — its
///     A.8/A.9 datum 0x00000007 { ioctl read write } gains
///     exactly the getattr bit (fifo_file takes the `file`
///     common, getattr composes 0x00000010 in this file's
///     table; absent from 0x00000007 — asserted against
///     the A.9 policy by the regression test before the
///     merge is trusted), becoming 0x00000017.
///   (sovereignd, sovereignd, file) { read getattr open }:
///     a NEW entry (datum 0x00040012, composed) — the
///     daemon domain's access to files labeled with its
///     own type, /proc/self/attr/current being the named
///     case. The key is NEW (sovereignd's A.9 self entries
///     cover unix_stream_socket, process, capability,
///     fifo_file, dir and lnk_file — never the plain file
///     class), so the insert APPENDS.
///
/// The remaining two entries are FEATURE-REQUIRED for
/// daemon v0.5.3 (the step-4 app door — NOT log-named;
/// disclosed here as feature work, the same standing the
/// A.3 sigkill / A.4 dac_read_search / A.6 write / A.8
/// exec-half sibling additions hold): v0.5.3 resolves the
/// Sovereign app's uid at connection time by reading
/// /data/system/packages.xml FRESH on every app-peer
/// connection. Step-0 inspection of the shipped A.9 file
/// (this crate, 2026-10-25) finds ZERO sovereignd ->
/// system_data_file entries of any class, so both halves
/// of the read are missing and both are added, exactly:
///   (sovereignd, system_data_file, dir) { search } —
///     FEATURE-REQUIRED (v0.5.3 packages.xml resolver):
///     traverse /data/system to reach the file.
///   (sovereignd, system_data_file, file)
///     { read getattr open } — FEATURE-REQUIRED (v0.5.3
///     packages.xml resolver): read packages.xml itself.
/// Nothing broader: no write, no other system_data_file
/// access, and no other target type.
/// Net shape: three appends and one merge — the avtab
/// gains exactly three entries (62,395 -> 62,398) and the
/// file grows by exactly 36 bytes over A.9.
const A10_FIFO_PERMS: [&str; 1] = ["getattr"];
const A10_SELF_FILE_PERMS: [&str; 3] = ["read", "getattr", "open"];
const A10_SYSDATA_DIR_PERMS: [&str; 1] = ["search"];
const A10_SYSDATA_FILE_PERMS: [&str; 3] = ["read", "getattr", "open"];

fn a10_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "sovereignd", class: "fifo_file",
            perms: &A10_FIFO_PERMS[..] },
        AllowSpec { source: "sovereignd", target: "sovereignd", class: "file",
            perms: &A10_SELF_FILE_PERMS[..] },
        // FEATURE-REQUIRED (daemon v0.5.3 packages.xml
        // resolver — see the stage doc above).
        AllowSpec { source: "sovereignd", target: "system_data_file", class: "dir",
            perms: &A10_SYSDATA_DIR_PERMS[..] },
        // FEATURE-REQUIRED (daemon v0.5.3 packages.xml
        // resolver — see the stage doc above).
        AllowSpec { source: "sovereignd", target: "system_data_file", class: "file",
            perms: &A10_SYSDATA_FILE_PERMS[..] },
    ]
}

/// Which cumulative stage a patch / verify run targets: Stage A
/// (§6 only), Stage A.1 (§6 + the noatsecure merge), Stage A.2
/// (A.1 + the sovereignd self-socket lifecycle entry), Stage
/// A.3 (A.2 + the sovereignd self-process lifecycle entry),
/// Stage A.4 (A.3 + the sovereignd self-capability DAC entry),
/// or Stage A.5 (A.4 + the Leg A chmod/rename bit-merges — no
/// new avtab entries), or Stage A.6 (A.5 + the fifo_file and
/// /proc-dir self-grants the first live sessions named), or
/// Stage A.7 (A.6 + the Leg A unlink merge and the sovereignd
/// self lnk_file read entry bugreport-a22 named), or Stage A.8
/// (A.7 + the two toolbox exec entries and the fifo_file ioctl
/// merge bugreport-a23 named), or Stage A.9 (A.8 + the
/// execute/map bit-merges into the two toolbox entries
/// bugreport-a24 named — no new avtab entries), or Stage
/// A.10 (A.9 + the fifo_file getattr merge and the
/// sovereignd self file entry bugreport-a25 named, plus
/// the two FEATURE-REQUIRED system_data_file entries
/// daemon v0.5.3's packages.xml resolver reads through —
/// three new avtab entries in all), or Stage A.11
/// (A.10 + the mlstrustedsubject attribute-map edit for
/// untrusted_app bugreport-a26b named — NO avtab
/// changes; see the A.11 section below), or Stage A.12
/// (A.11 + the sovereignd bit set into both NAMES sets
/// of the unix_stream_socket connectto constraint the
/// shipped A.11 policy's on-device failure named — NO
/// avtab changes, NO further map edits; see the A.12
/// section below).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stage {
    A,
    A1,
    A2,
    A3,
    A4,
    A5,
    A6,
    A7,
    A8,
    A9,
    A10,
    A11,
    A12,
    A13,
    A14,
    A15,
    // Stage A.16 is NOT a policypatch stage: the
    // number belongs to the OTA slot-write stage
    // (daemon-side, no policy content). The policy
    // ladder steps from A.15 straight to A.17.
    A17,
    A18,
    A19,
    A20,
    A21,
    A22,
    A23,
    A24,
    A25,
    A26,
    A27,
    A28,
    A29,
    A30,
    A31,
    A32,
    A33,
    A34,
    A35,
    A36,
    A37,
}

impl Stage {
    fn includes_a1(self) -> bool {
        matches!(self, Stage::A1 | Stage::A2 | Stage::A3 | Stage::A4 | Stage::A5 | Stage::A6 | Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a2(self) -> bool {
        matches!(self, Stage::A2 | Stage::A3 | Stage::A4 | Stage::A5 | Stage::A6 | Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a3(self) -> bool {
        matches!(self, Stage::A3 | Stage::A4 | Stage::A5 | Stage::A6 | Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a4(self) -> bool {
        matches!(self, Stage::A4 | Stage::A5 | Stage::A6 | Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a5(self) -> bool {
        matches!(self, Stage::A5 | Stage::A6 | Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a6(self) -> bool {
        matches!(self, Stage::A6 | Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a7(self) -> bool {
        matches!(self, Stage::A7 | Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a8(self) -> bool {
        matches!(self, Stage::A8 | Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a9(self) -> bool {
        matches!(self, Stage::A9 | Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a10(self) -> bool {
        matches!(self, Stage::A10 | Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a11(self) -> bool {
        matches!(self, Stage::A11 | Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a12(self) -> bool {
        matches!(self, Stage::A12 | Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a13(self) -> bool {
        matches!(self, Stage::A13 | Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a14(self) -> bool {
        matches!(self, Stage::A14 | Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a15(self) -> bool {
        matches!(self, Stage::A15 | Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a17(self) -> bool {
        matches!(self, Stage::A17 | Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a18(self) -> bool {
        matches!(self, Stage::A18 | Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a19(self) -> bool {
        matches!(self, Stage::A19 | Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a20(self) -> bool {
        matches!(self, Stage::A20 | Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a21(self) -> bool {
        matches!(self, Stage::A21 | Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a22(self) -> bool {
        matches!(self, Stage::A22 | Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a23(self) -> bool {
        matches!(self, Stage::A23 | Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a24(self) -> bool {
        matches!(self, Stage::A24 | Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a25(self) -> bool {
        matches!(self, Stage::A25 | Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a26(self) -> bool {
        matches!(self, Stage::A26 | Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a27(self) -> bool {
        matches!(self, Stage::A27 | Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a28(self) -> bool {
        matches!(self, Stage::A28 | Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a29(self) -> bool {
        matches!(self, Stage::A29 | Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a30(self) -> bool {
        matches!(self, Stage::A30 | Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a31(self) -> bool {
        matches!(self, Stage::A31 | Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a32(self) -> bool {
        matches!(self, Stage::A32 | Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a33(self) -> bool {
        matches!(self, Stage::A33 | Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a34(self) -> bool {
        matches!(self, Stage::A34 | Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a35(self) -> bool {
        matches!(self, Stage::A35 | Stage::A36 | Stage::A37)
    }
    fn includes_a36(self) -> bool {
        matches!(self, Stage::A36 | Stage::A37)
    }
    fn includes_a37(self) -> bool {
        matches!(self, Stage::A37)
    }
    /// Label for verification reports.
    fn specs_label(self) -> &'static str {
        match self {
            Stage::A => "§6",
            Stage::A1 => "§6 + Stage A.1",
            Stage::A2 => "§6 + Stage A.1 + Stage A.2",
            Stage::A3 => "§6 + Stage A.1 + Stage A.2 + Stage A.3",
            Stage::A4 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4",
            Stage::A5 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5",
            Stage::A6 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6",
            Stage::A7 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7",
            Stage::A8 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8",
            Stage::A9 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9",
            Stage::A10 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10",
            Stage::A11 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11",
            Stage::A12 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12",
            Stage::A13 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13",
            Stage::A14 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14",
            Stage::A15 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15",
            Stage::A17 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17",
            Stage::A18 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18",
            Stage::A19 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19",
            Stage::A20 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20",
            Stage::A21 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21",
            Stage::A22 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22",
            Stage::A23 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23",
            Stage::A24 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24",
            Stage::A25 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25",
            Stage::A26 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26",
            Stage::A27 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27",
            Stage::A28 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28",
            Stage::A29 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29",
            Stage::A30 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30",
            Stage::A31 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31",
            Stage::A32 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32",
            Stage::A33 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32 + Stage A.33",
            Stage::A34 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32 + Stage A.33 + Stage A.34",
            Stage::A35 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32 + Stage A.33 + Stage A.34 + Stage A.35",
            Stage::A36 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32 + Stage A.33 + Stage A.34 + Stage A.35 + Stage A.36",
            Stage::A37 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32 + Stage A.33 + Stage A.34 + Stage A.35 + Stage A.36 + Stage A.37",
        }
    }
    /// Success banner for the patch CLI.
    fn banner(self) -> &'static str {
        match self {
            Stage::A => "STAGE A PATCH VERIFIED",
            Stage::A1 => "STAGE A.1 PATCH VERIFIED",
            Stage::A2 => "STAGE A.2 PATCH VERIFIED",
            Stage::A3 => "STAGE A.3 PATCH VERIFIED",
            Stage::A4 => "STAGE A.4 PATCH VERIFIED",
            Stage::A5 => "STAGE A.5 PATCH VERIFIED",
            Stage::A6 => "STAGE A.6 PATCH VERIFIED",
            Stage::A7 => "STAGE A.7 PATCH VERIFIED",
            Stage::A8 => "STAGE A.8 PATCH VERIFIED",
            Stage::A9 => "STAGE A.9 PATCH VERIFIED",
            Stage::A10 => "STAGE A.10 PATCH VERIFIED",
            Stage::A11 => "STAGE A.11 PATCH VERIFIED",
            Stage::A12 => "STAGE A.12 PATCH VERIFIED",
            Stage::A13 => "STAGE A.13 PATCH VERIFIED",
            Stage::A14 => "STAGE A.14 PATCH VERIFIED",
            Stage::A15 => "STAGE A.15 PATCH VERIFIED",
            Stage::A17 => "STAGE A.17 PATCH VERIFIED",
            Stage::A18 => "STAGE A.18 PATCH VERIFIED",
            Stage::A19 => "STAGE A.19 PATCH VERIFIED",
            Stage::A20 => "STAGE A.20 PATCH VERIFIED",
            Stage::A21 => "STAGE A.21 PATCH VERIFIED",
            Stage::A22 => "STAGE A.22 PATCH VERIFIED",
            Stage::A23 => "STAGE A.23 PATCH VERIFIED",
            Stage::A24 => "STAGE A.24 PATCH VERIFIED",
            Stage::A25 => "STAGE A.25 PATCH VERIFIED",
            Stage::A26 => "STAGE A.26 PATCH VERIFIED",
            Stage::A27 => "STAGE A.27 PATCH VERIFIED",
            Stage::A28 => "STAGE A.28 PATCH VERIFIED",
            Stage::A29 => "STAGE A.29 PATCH VERIFIED",
            Stage::A30 => "STAGE A.30 PATCH VERIFIED",
            Stage::A31 => "STAGE A.31 PATCH VERIFIED",
            Stage::A32 => "STAGE A.32 PATCH VERIFIED",
            Stage::A33 => "STAGE A.33 PATCH VERIFIED",
            Stage::A34 => "STAGE A.34 PATCH VERIFIED",
            Stage::A35 => "STAGE A.35 PATCH VERIFIED",
            Stage::A36 => "STAGE A.36 PATCH VERIFIED",
            Stage::A37 => "STAGE A.37 PATCH VERIFIED",
        }
    }
    /// Default output file name under policypatch/out/.
    fn out_name(self) -> &'static str {
        match self {
            Stage::A => "precompiled_sepolicy.stageA",
            Stage::A1 => "precompiled_sepolicy.stageA1",
            Stage::A2 => "precompiled_sepolicy.stageA2",
            Stage::A3 => "precompiled_sepolicy.stageA3",
            Stage::A4 => "precompiled_sepolicy.stageA4",
            Stage::A5 => "precompiled_sepolicy.stageA5",
            Stage::A6 => "precompiled_sepolicy.stageA6",
            Stage::A7 => "precompiled_sepolicy.stageA7",
            Stage::A8 => "precompiled_sepolicy.stageA8",
            Stage::A9 => "precompiled_sepolicy.stageA9",
            Stage::A10 => "precompiled_sepolicy.stageA10",
            Stage::A11 => "precompiled_sepolicy.stageA11",
            Stage::A12 => "precompiled_sepolicy.stageA12",
            Stage::A13 => "precompiled_sepolicy.stageA13",
            Stage::A14 => "precompiled_sepolicy.stageA14",
            Stage::A15 => "precompiled_sepolicy.stageA15",
            Stage::A17 => "precompiled_sepolicy.stageA17",
            Stage::A18 => "precompiled_sepolicy.stageA18",
            Stage::A19 => "precompiled_sepolicy.stageA19",
            Stage::A20 => "precompiled_sepolicy.stageA20",
            Stage::A21 => "precompiled_sepolicy.stageA21",
            Stage::A22 => "precompiled_sepolicy.stageA22",
            Stage::A23 => "precompiled_sepolicy.stageA23",
            Stage::A24 => "precompiled_sepolicy.stageA24",
            Stage::A25 => "precompiled_sepolicy.stageA25",
            Stage::A26 => "precompiled_sepolicy.stageA26",
            Stage::A27 => "precompiled_sepolicy.stageA27",
            Stage::A28 => "precompiled_sepolicy.stageA28",
            Stage::A29 => "precompiled_sepolicy.stageA29",
            Stage::A30 => "precompiled_sepolicy.stageA30",
            Stage::A31 => "precompiled_sepolicy.stageA31",
            Stage::A32 => "precompiled_sepolicy.stageA32",
            Stage::A33 => "precompiled_sepolicy.stageA33",
            Stage::A34 => "precompiled_sepolicy.stageA34",
            Stage::A35 => "precompiled_sepolicy.stageA35",
            Stage::A36 => "precompiled_sepolicy.stageA36",
            Stage::A37 => "precompiled_sepolicy.stageA37",
        }
    }
}

/// §6 type transitions, in the study's order.
fn trans_specs() -> Vec<TransSpec> {
    vec![
        TransSpec { source: "init", target: "sovereignd_exec", class: "process",
            new_type: "sovereignd" },
        TransSpec { source: "sovereignd", target: "shell_data_file", class: "file",
            new_type: "shell_data_file" },
    ]
}

/// Attributes the new types join (§6 type/typeattribute lines):
/// sovereignd ∈ {domain, mlstrustedsubject};
/// sovereignd_exec ∈ {exec_type, file_type, vendor_file_type}.
const SOVEREIGND_ATTRS: [&str; 2] = ["domain", "mlstrustedsubject"];
const SOVEREIGND_EXEC_ATTRS: [&str; 3] = ["exec_type", "file_type", "vendor_file_type"];

/// Stage A.13's type joins the same attribute set as
/// sovereignd_exec: an exec-typed vendor file. The set is
/// the daemon binary's own — the shim is a peer executable
/// in the vendor image, not app data.
const SOVEREIGND_SHIM_EXEC_ATTRS: [&str; 3] = SOVEREIGND_EXEC_ATTRS;

/// A human-readable description of everything apply_stage_a changed,
/// with all names decoded.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct StageAChanges {
    pub sovereignd_value: u32,
    pub sovereignd_exec_value: u32,
    /// Decoded lines, e.g. "allow shell sovereignd:unix_stream_socket { connectto }".
    pub added_rules: Vec<String>,
    pub types_before: (u32, u32),
    pub types_after: (u32, u32),
    pub avtab_before: usize,
    pub avtab_after: usize,
}

/// The next value an append-only allocation must take: nprim + 1.
/// (Primary values own 1..=nprim completely; an append extends the
/// space by exactly one at the end.)
pub fn next_type_value(type_nprim: u32) -> u32 {
    type_nprim + 1
}

/// Apply the §6 Stage A set (plus the Stage A.1 noatsecure entry
/// when `include_a1`) to a parsed policy, in place. Thin wrapper
/// over `apply_stage`; see it for the mutation list.
pub fn apply_stage_a(p: &mut PolicyPrefix, include_a1: bool) -> PResult<StageAChanges> {
    apply_stage(p, if include_a1 { Stage::A1 } else { Stage::A })
}

/// Apply the Stage A.2 set (§6 + Stage A.1 + the self-socket
/// lifecycle entry) to a parsed policy, in place.
pub fn apply_stage_a2(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A2)
}

/// Apply the Stage A.3 set (Stage A.2 + the self-process
/// lifecycle entry) to a parsed policy, in place.
pub fn apply_stage_a3(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A3)
}

/// Apply the Stage A.4 set (Stage A.3 + the self-capability
/// DAC entry) to a parsed policy, in place.
pub fn apply_stage_a4(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A4)
}

/// Apply the Stage A.5 set (Stage A.4 + the Leg A chmod/rename
/// bit-merges) to a parsed policy, in place. The two A.5 specs
/// carry the §6 Leg A keys, so they merge into those entries:
/// the avtab gains no entries and the file does not grow.
pub fn apply_stage_a5(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A5)
}

/// Apply the Stage A.6 set (Stage A.5 + the fifo_file and dir
/// self-grants) to a parsed policy, in place. Both A.6 keys are
/// new, so both inserts append: the avtab gains exactly two
/// entries and the file grows by exactly 24 bytes over A.5.
pub fn apply_stage_a6(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A6)
}

/// Apply the Stage A.7 set (Stage A.6 + the Leg A unlink
/// bit-merge and the sovereignd self lnk_file read entry) to
/// a parsed policy, in place. The file spec reuses the §6
/// Leg A key, so it merges; the lnk_file key is new, so it
/// appends: the avtab gains exactly one entry and the file
/// grows by exactly 12 bytes over A.6.
pub fn apply_stage_a7(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A7)
}

/// Apply the Stage A.8 set (Stage A.7 + the two toolbox exec
/// entries and the fifo_file ioctl bit-merge) to a parsed
/// policy, in place. The toolbox keys are new, so both append;
/// the fifo spec reuses the A.6 self key, so it merges: the
/// avtab gains exactly two entries and the file grows by
/// exactly 24 bytes over A.7.
pub fn apply_stage_a8(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A8)
}

/// Apply the Stage A.9 set (Stage A.8 + the execute/map
/// bit-merges into the two toolbox entries) to a parsed
/// policy, in place. Both A.9 specs carry the A.8 toolbox
/// keys, so both merge: the avtab gains no entries and the
/// file does not grow over A.8.
pub fn apply_stage_a9(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A9)
}

/// Apply the Stage A.10 set (Stage A.9 + the fifo_file
/// getattr bit-merge, the sovereignd self file entry, and
/// the two FEATURE-REQUIRED system_data_file entries for
/// daemon v0.5.3's packages.xml resolver) to a parsed
/// policy, in place. The fifo spec reuses the A.6 self
/// key, so it merges; the other three keys are new, so
/// they append: the avtab gains exactly three entries
/// and the file grows by exactly 36 bytes over A.9.
pub fn apply_stage_a10(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A10)
}

/// Stage A.11 (attempt 27): NO avtab changes at all — one
/// attribute-map edit, named verbatim by bugreport-a26b
/// (pulled 2026-10-26 ~00:01; the FULL census of the
/// attempt-26 build holds exactly ONE sovereign denial
/// kind, and it is the step-4 app door's first knock):
///
///   denied { connectto } scontext=u:r:untrusted_app:s0:
///     c58,c257,c512,c768 tcontext=u:r:sovereignd:s0
///     tclass=unix_stream_socket, comm="DefaultDispatch",
///     path=00736F7665726569676E64 ("\0sovereignd") — the
///     Sovereign app connecting to the daemon's abstract
///     socket, refused at the kernel.
///
/// A direct avtab query of the shipped A.10 file (this
/// crate) proves the TE half is already in place: the
/// allow entry (untrusted_app -> sovereignd :
/// unix_stream_socket, datum 0x00200000 = connectto)
/// exists, identical in shape to shell's working grant.
/// The refusal is MLS, not TE: the app's context carries
/// categories (s0:c58,c257,c512,c768) while the daemon
/// sits at plain s0, and the MLS constraint on
/// cross-category unix_stream_socket access exempts
/// only subjects carrying mlstrustedsubject. Stage A
/// (§6) assigned that attribute to sovereignd alone;
/// the original Leg C design always required it for the
/// app side too — that half was never built.
///
/// The change is exactly the missing half:
///   typeattribute untrusted_app mlstrustedsubject
/// — the forward type-attribute map of the EXISTING
/// type untrusted_app gains exactly the
/// mlstrustedsubject bit. No new types, no avtab
/// entries, no merges, no other map touched; the avtab
/// stays at 62,398 entries and the file grows only if
/// the gained bit's ebitmap node is new to the app map.
pub fn apply_stage_a11(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A11)
}

/// The permissions mask of the one constraint node
/// Stage A.12 edits: class unix_stream_socket, the
/// `connectto` permission alone (value 22 in that
/// class's effective permission space, bit 21).
/// Resolved by name at apply time and asserted against
/// this constant — never trusted blind.
const A12_CONNECTTO_MASK: u32 = 0x0020_0000;

/// The NAMES type sets of the unix_stream_socket
/// connectto constraint node in a parsed policy, as bit
/// lists in node-expression order — the exact structure
/// Stage A.12 edits. Errs unless the class carries
/// exactly one node with the connectto mask, the shape
/// both the apply edit and its verification stand on.
pub fn connectto_constraint_names_sets(p: &PolicyPrefix) -> PResult<Vec<Vec<u32>>> {
    let classes = sym_classes(p)?;
    let uss = classes
        .iter()
        .find(|c| c.name_str() == "unix_stream_socket")
        .ok_or("class unix_stream_socket not found in SYM_CLASSES")?;
    let nodes: Vec<&ConstraintNode> = uss
        .constraints
        .iter()
        .filter(|n| n.permissions == A12_CONNECTTO_MASK)
        .collect();
    if nodes.len() != 1 {
        return Err(format!(
            "unix_stream_socket carries {} constraint nodes with the connectto \
             mask 0x{:08x}, expected exactly 1",
            nodes.len(),
            A12_CONNECTTO_MASK
        ));
    }
    let mut sets = Vec::new();
    for e in &nodes[0].exprs {
        if e.expr_type == CEXPR_NAMES {
            let (eb, _) = e
                .names
                .as_ref()
                .ok_or("CEXPR_NAMES expr without a names payload")?;
            sets.push(eb.bits());
        }
    }
    Ok(sets)
}

/// The Stage A.12 confinement predicate over one class
/// list pair: `after` must equal `before` class for
/// class, except unix_stream_socket — which must equal
/// `before` everywhere except its connectto constraint
/// node, whose CEXPR_NAMES type sets must be `before`'s
/// sets plus exactly the sovereignd bit (TypeSet
/// payloads, expr headers, and every other node
/// structurally unchanged). Run against STOCK in verify
/// check (c) and against the in-memory Stage A.11
/// policy in check (g); A.11 never touches constraints,
/// so the two baselines agree there.
fn check_a12_classes_delta(
    before: &[ClassDatum],
    after: &[ClassDatum],
    sovereignd: u32,
) -> PResult<()> {
    if before.len() != after.len() {
        return Err("SYM_CLASSES datum count changed".to_string());
    }
    let bit = sovereignd - 1;
    for (x, y) in before.iter().zip(after.iter()) {
        if x.name_str() != "unix_stream_socket" {
            if x != y {
                return Err(format!("class {} changed", x.name_str()));
            }
            continue;
        }
        if x.value != y.value
            || x.perms_nprim != y.perms_nprim
            || x.perms_nel != y.perms_nel
            || x.name != y.name
            || x.comkey != y.comkey
            || x.perms != y.perms
            || x.validatetrans != y.validatetrans
            || x.default_user != y.default_user
            || x.default_role != y.default_role
            || x.default_range != y.default_range
            || x.default_type != y.default_type
        {
            return Err(
                "class unix_stream_socket changed outside its constraints".to_string(),
            );
        }
        if x.constraints.len() != y.constraints.len() {
            return Err("class unix_stream_socket constraint count changed".to_string());
        }
        let mut nodes = 0usize;
        for (nx, ny) in x.constraints.iter().zip(y.constraints.iter()) {
            if nx.permissions != A12_CONNECTTO_MASK {
                if nx != ny {
                    return Err(format!(
                        "class unix_stream_socket constraint node (mask 0x{:08x}) changed",
                        nx.permissions
                    ));
                }
                continue;
            }
            nodes += 1;
            if ny.permissions != nx.permissions || nx.exprs.len() != ny.exprs.len() {
                return Err("connectto constraint node shape changed".to_string());
            }
            let mut names_seen = 0usize;
            for (ex, ey) in nx.exprs.iter().zip(ny.exprs.iter()) {
                if ex.expr_type != CEXPR_NAMES {
                    if ex != ey {
                        return Err(
                            "connectto constraint non-NAMES expr changed".to_string(),
                        );
                    }
                    continue;
                }
                names_seen += 1;
                if ey.expr_type != CEXPR_NAMES || ex.attr != ey.attr || ex.op != ey.op {
                    return Err(
                        "connectto constraint NAMES expr header changed".to_string(),
                    );
                }
                let (xb, xts) = ex
                    .names
                    .as_ref()
                    .ok_or("before NAMES expr without a names payload")?;
                let (yb, yts) = ey
                    .names
                    .as_ref()
                    .ok_or("after NAMES expr without a names payload")?;
                if xts != yts {
                    return Err("connectto constraint NAMES type set changed".to_string());
                }
                let xbits = xb.bits();
                if xbits.contains(&bit) {
                    return Err(
                        "the before connectto NAMES set already carries the sovereignd \
                         bit; the Stage A.12 gain would be a no-op"
                            .to_string(),
                    );
                }
                let mut want = xbits.clone();
                want.push(bit);
                want.sort_unstable();
                if yb.bits() != want {
                    return Err(
                        "connectto constraint NAMES set is not the before set plus \
                         exactly the sovereignd bit"
                            .to_string(),
                    );
                }
            }
            if names_seen != 2 {
                return Err(format!(
                    "connectto constraint node carries {} CEXPR_NAMES exprs, \
                     expected exactly 2",
                    names_seen
                ));
            }
        }
        if nodes != 1 {
            return Err(format!(
                "expected exactly one connectto constraint node in class \
                 unix_stream_socket, found {}",
                nodes
            ));
        }
    }
    Ok(())
}

/// Stage A.12 (attempt 28): NO avtab changes and NO
/// further attribute-map edits — one constraint edit,
/// named by the on-device failure of the shipped Stage
/// A.11 policy (2026-10-26): with the A.11 blob verified
/// byte-exact against the A.11 builder's pinned hash
/// (08ca2551…), the app chain rebuilt end to end and
/// Stage A.11's map edit confirmed present in the blob,
/// the app's knock STILL died at connect with EACCES
/// ("io: Permission denied") and the daemon log shows
/// the connection never arrived — the kernel refused it
/// before the daemon could see it.
///
/// The remaining gate is the constraint the binary
/// itself carries on unix_stream_socket (dumped from
/// the shipped blob with this crate's `constraints`
/// subcommand). Its connectto node (permissions mask
/// 0x00200000) reads:
///
///   ( level-eq ) OR ( t1 in NAMES ) OR ( t2 in NAMES )
///
/// where both NAMES sets are the expansion of
/// mlstrustedsubject FROZEN into the class datum at
/// stock compile time — 65 platform types, shell among
/// them (shell's Leg B knock passes on exactly this),
/// untrusted_app and sovereignd not. Constraint
/// evaluation reads those stored sets; it does NOT
/// consult the forward type-attribute map, so Stage
/// A.11's map edit — correct in itself, and kept — can
/// never satisfy this node. A.12 edits the node
/// itself: both NAMES sets gain exactly the sovereignd
/// bit, admitting the daemon as a trusted socket peer
/// for connectto. The avtab allow (Leg C) still decides
/// WHO may knock; this edit only stops the constraint
/// from refusing a peer the avtab already admitted.
/// No other class, node, or expr is touched; the avtab
/// stays at 62,398 entries and the file grows only if
/// the gained bit's ebitmap node is new to a NAMES set.
pub fn apply_stage_a12(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A12)
}

/// Stage A.13 (attempt 30): the Grants door's policy
/// half, named by the beta root probe's on-device
/// evidence (2026-10-27 ~01:35). A stranger app can
/// CONNECT to @sovereignd today — the daemon refuses it
/// fast ("err root-or-shell-only") — and can SEE
/// /vendor/bin/su, but execve dies with error=13: no app
/// domain may execute the shim while it wears the
/// generic vendor_file type. This stage gives the shim
/// its own exec type, sovereignd_shim_exec (the same
/// attribute set sovereignd_exec carries), and exactly
/// two allow entries: appdomain may execute it without
/// a domain transition — the caller keeps its own
/// domain and uid, so the daemon's SO_PEERCRED gate
/// still names the real caller — and sovereignd keeps
/// the read it already had on vendor_file, for the
/// boot-time shim install. The image builder relabels
/// /bin/su to the new type. The MLS file constraint on
/// { read, getattr, execute } needs no edit: an app's
/// categorized level dominates the shim file's plain
/// s0, the same route its getattr already passes by
/// (constraint dump, this crate, 2026-10-27). NO root
/// is granted to anyone by this stage: the daemon's
/// uid gate stays the only membership proof; A.13 only
/// lets an app REACH the gate.
pub fn apply_stage_a13(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A13)
}

/// Stage A.14 (attempt 31): the read half of the shim
/// launch, named by the attempt-30 bugreport census
/// (bugreport-a30, 2026-10-27 ~02:36). A.13's acceptance
/// run reproduced error=13 EXACTLY, and the census
/// explains why: of 211 denials in the report, the only
/// { execute } denial is unrelated shell/idmap2 noise —
/// every denial touching the shim (ino 3189) is { read }
/// or { read open }, two of them from the probe's own
/// coroutine threads at its post-reboot run. On this
/// Android build an app's process spawn OPENS the target
/// binary for read before execve is ever attempted
/// (the ProcessBuilder / posix_spawn path), so A.13's
/// execute-only grant — getattr, execute,
/// execute_no_trans, deliberately NO read — is never
/// reached: the spawn dies at the open with EACCES.
/// getprop and getenforce ran fine in the same probe
/// because system binary types are app-readable. This
/// stage widens A.13's app-side datum by exactly
/// { read open } — a merge into the same avtab entry,
/// not a new one. The shim binary holds no secrets
/// (the token is a separate file), so app-readability
/// is the same posture every system binary carries.
/// NOTHING else changes: no new types, no new entries,
/// the daemon's gate unchanged — A.14 only lets an
/// app's spawn survive long enough to REACH it.
pub fn apply_stage_a14(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A14)
}

/// Stage A.15 (attempt 32): the load half of the shim
/// launch, named by the attempt-31 bugreport census
/// (bugreport-a31, 2026-10-27 ~03:40). A.14's
/// acceptance run cleared the read/open gate — the
/// spawn now reaches execve — but the probe still
/// recorded exit 139 with empty output, and the
/// census names why: the ONLY shim denial in the
/// report is { map }, comm="su",
/// path="/vendor/bin/su" (ino 3189), scontext
/// untrusted_app, at the probe's run. The shim is a
/// static ET_EXEC (non-PIE) ELF, so the kernel loads
/// it by mmap'ing its segments directly from the
/// file — and SELinux's map permission gates exactly
/// that file-backed executable mapping. With execute
/// but no map, execve starts and the load dies
/// EACCES before the entry point ever runs: a
/// SIGSEGV with no userspace, no output, no
/// tombstone. Shell spawns never saw it because the
/// shell domain already holds map on the file. This
/// stage widens A.14's app-side datum by exactly
/// { map } — a merge into the same avtab entry, not
/// a new one. NOTHING else changes: no new types, no
/// new entries, the daemon's gate unchanged — A.15
/// only lets the kernel finish loading a shim an
/// app has spawned.
pub fn apply_stage_a15(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A15)
}

/// Stage A.17 (attempt 34): the SELinux status read
/// for the daemon, named by the app's Root Check
/// evidence on the attempt-33 phone (2026-10-28
/// 11:48 EDT). Sovereign's Home SELinux row has read
/// "Unknown" since the daemon graduated: the
/// app-side reader (toybox getenforce in the
/// untrusted_app domain) RUNS but the kernel refuses
/// it the status — the Root Check screen's own basis
/// line quotes it verbatim: "getenforce: Couldn't
/// get enforcing status: Permission denied". Asking
/// the daemon instead fails identically today,
/// because sovereignd reaches selinuxfs files with
/// only the domain-wide { getattr } baseline — the
/// same refused posture (both query-pinned against
/// the shipped A.15 policy). The path itself needs
/// nothing: rootfs, sysfs and selinuxfs dir
/// { search } already reach every domain, sovereignd
/// included. What is missing is exactly the file
/// half shell's own keyed rule carries for its
/// working getenforce: { read open } (its datum also
/// carries write-side perms the daemon has no
/// business holding). This stage adds ONE entry —
/// allow sovereignd selinuxfs:file { getattr read
/// open } — so the daemon can open and read the
/// enforce node and the app can ask it, over the
/// channel everything else already proves. NO new
/// types, NO other entries, the daemon binary and
/// its uid gate unchanged; the app grants NOTHING
/// new — untrusted_app's posture is untouched.
/// (Stage A.16 is the OTA slot-write stage:
/// daemon-side, no policy content, hence the step
/// from A.15 to A.17 in this ladder.)
pub fn apply_stage_a17(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A17)
}

/// Stage A.18 (attempt 36): the grant-prompt wake's
/// exec chain. sovereignd v0.6.1's captured logging
/// ended a month of guessing in one line on the
/// attempt-35 phone (2026-10-29 01:11 EDT): a probe
/// grant parked cleanly, then "grant wake: id=1 am
/// spawn failed: Permission denied (os error 13)" —
/// and the request rode out its 60 s to the honest
/// timeout-deny. The failure is at the spawn itself:
/// the daemon's Command::new("/system/bin/am") is
/// refused by the bprm checks before am exists.
/// Query-pinned against the shipped A.17 policy:
/// sovereignd holds NO system_file:file rule at all
/// (am is a script typed system_file by the plat
/// catch-all) and NO zygote_exec:file rule
/// (app_process64's type, the binary am's script
/// execs next) — while the middle link, the
/// /system/bin/sh interpreter (shell_exec), already
/// carries a sovereignd-keyed full exec set, proven
/// in production by every daemon exec that runs sh.
/// This stage adds exactly TWO entries, both keyed
/// on sovereignd: system_file { getattr read open
/// execute execute_no_trans } (the script: bprm's
/// execute checks plus the interpreter's read) and
/// zygote_exec { getattr read open execute
/// execute_no_trans map } (app_process64, in the
/// shim's proven exec-bundle shape). NO new types,
/// NO other entries; nothing here speaks to what
/// app_process does after it loads — if the binder
/// call into system_server is refused, v0.6.1's
/// captured stdout/stderr will say so on the next
/// park, and that refusal names the next stage.
pub fn apply_stage_a18(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A18)
}

/// Stage A.19 (attempt 37): the runtime half of
/// the grant-prompt wake — app_process's jar maps
/// and its binder call into the system. Built
/// AHEAD of the attempt-36 verdict under the
/// founder's pipeline order (2026-10-29): while
/// attempt 36 flashes, the next rung is already
/// on the bench. The shape is not guessed: shell
/// performs this exact operation daily, and its
/// working posture is query-pinned against the
/// A.18 policy — system_file UNION with { map }
/// (the runtime mmaps am.jar; sovereignd's A.18
/// entry lacks the bit), binder { call transfer }
/// to system_server and servicemanager in both
/// directions (shell's are attribute-keyed
/// through appdomain/binderservicedomain, which
/// sovereignd is not a member of; the daemon's
/// own pairs are NO ALLOW across the board), and
/// fd { use } toward both peers. A.19 therefore
/// merges exactly { map } into A.18's system_file
/// entry (the A.14/A.15 merge pattern) and adds
/// six sovereignd-keyed binder/fd entries. NO new
/// types, NO other entries. If the attempt-36
/// park names a different wall first, this stage
/// is re-scoped before it ships: a pre-build is
/// a bench artifact, not a commitment.
pub fn apply_stage_a19(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A19)
}

/// Stage A.20 (attempt 38): opening /dev/binder -
/// the last door the wake ladder has named. The
/// attempt-37 park verdict (support bundle
/// sovereign-support-20261029-0145) proved two
/// rungs in one test: A.18's exec chain works
/// (am spawns; the spawn-failure line is gone)
/// and A.19's posture carried app_process through
/// load to binder init - where it aborted:
/// "Binder driver '/dev/binder' could not be
/// opened. Error: 13 (Permission denied)". The
/// daemon domain simply has no rule on the binder
/// device node: query-pinned against the shipped
/// A.19 policy, sovereignd -> binder_device on
/// chr_file is NO ALLOW, while shell - the working
/// template for this whole wake - opens the same
/// node under its binder_use rule. This stage
/// adds exactly ONE entry, allow sovereignd
/// binder_device:chr_file { ioctl read write open
/// map } - the binder_use core set: open is the
/// named failure, read/write/ioctl are how every
/// binder transaction moves, map is how the
/// driver shares its buffers. NO new types, NO
/// other entries; shell's wider extras on the
/// same rule stay out until a denial names one.
/// The safety shape held through the failure, as
/// designed: the request rode its 60 s to the
/// honest timeout-deny and nothing was granted.
pub fn apply_stage_a20(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A20)
}

/// Stage A.21 (attempt 40): the `cmd` startup posture.
/// Every process the daemon spawns through the stock
/// `cmd` tool begins by opening its logging datagram
/// socket and reading the servicemanager property
/// file; the sovereignd domain refused both, so each
/// call opened with a pair of AVC denials and started
/// degraded. Named verbatim by the founder-captured
/// bugreport of 2026-10-30 19:48: of 4,996 denials in
/// the report, 4,914 are exactly these two -
/// { create } on sovereignd's own unix_dgram_socket
/// (2,870x) and { read } on servicemanager_prop:file
/// (2,044x). This stage adds exactly TWO entries:
/// allow sovereignd sovereignd:unix_dgram_socket
/// { create } and allow sovereignd
/// servicemanager_prop:file { getattr read open } -
/// the A.17 file-read posture. NO new types, NO other
/// entries; socket perms beyond create (bind,
/// connect, ...) are NOT named by any denial and stay
/// out until one names them.
pub fn apply_stage_a21(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A21)
}

/// Stage A.22 (attempt 41): shared-storage read for
/// staging. Round 15 moved Root App Store install
/// staging to the /data/media/0 twin path to escape
/// the FUSE wall, and the verdict test (support
/// bundle sovereign-support-20261031-0005) showed
/// the daemon's copy of the twin path still dying
/// exit 1 while the app parsed the same APK fine:
/// the file was never the problem - its label is.
/// Files under /data/media carry media_rw_data_file,
/// a type sovereignd has never held a single allow
/// on (query-pinned: NO ALLOW on media_rw_data_file,
/// sdcardfs and fuse alike). This stage adds exactly
/// TWO entries: allow sovereignd
/// media_rw_data_file:file { getattr read open } and
/// allow sovereignd media_rw_data_file:dir
/// { search } - read and traversal only, NO write.
/// The module engine's staging reads ride the same
/// grant (same tree, same label, same wall). NO new
/// types, NO other entries.
pub fn apply_stage_a22(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A22)
}

/// Stage A.23: Stage A.22 plus the media_userdir_file
/// traversal grant (see a23_allow_specs).
pub fn apply_stage_a23(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A23)
}

/// Stage A.24 (attempt 44): the Root App Store pm fix
/// plus the A.21 completion - three bit-merges and
/// nothing else. The Pm app_process client, running in
/// the sovereignd domain, streams the staged APK from
/// /data/local/tmp into the install session, and the
/// entry that governs that file - (sovereignd,
/// shell_data_file, file), datum 0x0004283C in the
/// shipped A.23 policy - carries no { read }, so the
/// install hangs. And the 2026-10-31 00:45 bugreport
/// shows every daemon-spawned `cmd` still denied on
/// { write } and { connect } on its own
/// unix_dgram_socket and on { map } on
/// servicemanager_prop:file - the exact bits A.21's
/// { create } / { getattr read open } grants stop one
/// syscall short of. This stage merges exactly those
/// bits into those three existing entries: NO new
/// types, NO new entries, the avtab stays at 62,415
/// and the file stays at Stage A.23's size.
pub fn apply_stage_a24(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A24)
}

/// Stage A.25 (CANDIDATE - policy artifact only, no
/// attempt image is built on it): the Module Store
/// staging write wall. A.22 gave sovereignd read-only
/// posture on media_rw_data_file, and the module
/// engine's staging sequence - rm -rf, mkdir -p,
/// cp -r INTO /data/media/0/Sovereign/module-stage/ -
/// is all writes on that label, so it dies exit 1
/// (bundle sovereign-support-20261031-0257). This
/// stage merges exactly the write family those three
/// commands exercise into A.22's two entries: NO new
/// types, NO new entries, the avtab stays at 62,415
/// and the file stays at Stage A.24's size. It ships
/// in no image until the app-install verdict lands
/// and the module grants get their own verdict.
pub fn apply_stage_a25(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A25)
}

/// Stage A.26 (attempt 45): the package-service
/// lookup. Exactly one entry beyond Stage A.25 -
/// (sovereignd, package_service, service_manager)
/// carrying { find } - the grant the install client's
/// own error named ("cmd: Can't find service:
/// package", 2026-10-31 16:49, with A.24 live). One
/// inserted entry: the avtab grows to 62,416. NO new
/// types, NO other entries. This is the stage that
/// takes the A.25 module-staging candidate into a
/// shipped image for the first time; the two flows
/// are disjoint (app install vs module staging), so
/// each verdict stays attributable to its own grant.
pub fn apply_stage_a26(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A26)
}
/// Stage A.27 (attempt 46): the shell-command fd
/// handoff. Exactly one entry beyond Stage A.26 -
/// (system_server, sovereignd, fd) carrying { use } -
/// the grant the binder driver named when the
/// install client's shell-command transaction failed
/// fd translation under A.26 ("translate fd failed";
/// audit 439 in bugreport-attempt45, 2026-11-01).
/// One inserted entry: the avtab grows to 62,417.
/// NO new types, NO other entries.
pub fn apply_stage_a27(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A27)
}
/// Stage A.28 (attempt 47): reading the
/// shell-command pipe. Exactly one permission
/// beyond Stage A.27 - (system_server, sovereignd,
/// fifo_file) carrying { read } - the grant the
/// audit named when, with the fd handoff granted,
/// system_server still could not read the cmd
/// process's pipes (audit 473 in
/// bugreport-attempt46, 2026-11-01). Whether this
/// lands as an inserted entry or a merge into an
/// existing (system_server, sovereignd, fifo_file)
/// key is decided by the policy itself; the unit
/// test and check (u) pin whichever shape is true.
pub fn apply_stage_a28(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A28)
}
/// Stage A.29 (attempt 48): writing the
/// shell-command pipe. Exactly one permission bit
/// beyond Stage A.28 - { write } merged into the
/// (system_server, sovereignd, fifo_file) entry
/// A.28 inserted (its datum becomes { read write })
/// - the grant the audit named when, with the pipe
/// read granted, system_server still could not
/// write the shell command's output back through
/// the client's pipes (audits 142/398/461 in
/// bugreport-attempt47, 2026-11-01). A merge, not
/// an insertion: the avtab stays at 62,418 entries.
/// NO new types, NO other entries.
pub fn apply_stage_a29(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A29)
}
/// Stage A.30 (attempt 49): the daemon domain's
/// own access to selinuxfs. Exactly two permission
/// bits beyond Stage A.29 - { map } on
/// (sovereignd, selinuxfs, file) and { read } on
/// (sovereignd, selinuxfs, dir) - the bits the
/// audit named when, with the binder and pipe
/// layers fully granted, the daemon-spawned `cmd`
/// process died in its own libselinux machinery
/// (audits 147/148 in bugreport-attempt48,
/// 2026-11-01). Base grants every stock domain
/// inherits; sovereignd, a bare type, earns them
/// by name. NO new types.
pub fn apply_stage_a30(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A30)
}
/// Stage A.31 (attempt 50): opening the selinuxfs
/// perms directory. Exactly one permission bit
/// beyond Stage A.30 - { open } merged into the
/// (sovereignd, selinuxfs, dir) entry A.30 inserted
/// (its datum becomes { read open }) - the grant
/// the audit named when, with the status page
/// mapped and the directory read, the runtime's
/// class/perm walk died opening the directory
/// itself (audit 381 in bugreport-attempt49,
/// 2026-11-01). A merge, not an insertion: the
/// avtab stays at 62,419 entries. NO new types,
/// NO other entries.
pub fn apply_stage_a31(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A31)
}
/// Stage A.32 (attempt 51): writing the selinuxfs
/// access-check node. Exactly one permission bit
/// beyond Stage A.31 - { write } merged into the
/// (sovereignd, selinuxfs, file) entry Stage A.17
/// created (its datum becomes { getattr read open
/// map write }) - the grant the audit named when,
/// with the class/perm tables fully readable, the
/// runtime's access check itself was refused a
/// write to /sys/fs/selinux/access (audit 359 in
/// bugreport-attempt50, 2026-11-01). A merge, not
/// an insertion: the avtab stays at 62,419
/// entries. NO new types, NO other entries.
pub fn apply_stage_a32(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A32)
}
/// Stage A.33 (attempt 52): asking the security
/// server for a decision. Exactly one permission
/// bit beyond Stage A.32 - { compute_av } on the
/// new key (sovereignd, kernel, security) - the
/// grant the audit named when the access-node
/// write reached the kernel and the security
/// server refused to compute for an unauthorized
/// caller (audit 392 in bugreport-attempt51,
/// 2026-11-01). An insertion: the avtab grows to
/// 62,420 entries. NO new types, NO other entries.
pub fn apply_stage_a33(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A33)
}
/// Stage A.34 (attempt 54): the activity-service
/// lookup. Exactly one entry beyond Stage A.33 -
/// (sovereignd, activity_service, service_manager)
/// carrying { find } - the grant the grant-prompt
/// wake's own error named ("cmd: Can't find
/// service: activity", daemon log in support
/// bundle sovereign-support-20261107-0015,
/// 2026-11-07). One inserted entry: the avtab
/// grows to 62,421. NO new types, NO other
/// entries.
pub fn apply_stage_a34(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A34)
}
/// Stage A.35 (OTA Survival): the block-device
/// grant for write-vendor-image. Exactly one
/// permission set beyond Stage A.34 -
/// { open read write getattr ioctl } on
/// (sovereignd, block_device, blk_file) - the
/// grant the daemon's OTA write path has been
/// missing since its v0.8.0 code shipped (fresh
/// query on the A.34 artifact: NO ALLOW on that
/// key, while block_device:lnk_file and
/// device:dir { search } already stand). The
/// shape of the delta (new key vs merged entry)
/// is pinned structurally by check (bb) in the
/// verifier, not assumed here. NO new types, NO
/// other entries.
pub fn apply_stage_a35(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A35)
}

/// Stage A.36 (su plant): the /data/local/su
/// plant grants. Exactly two permission sets
/// beyond Stage A.35 - { add_name remove_name
/// write } on (sovereignd, system_data_file,
/// dir) and { create write setattr rename
/// unlink } on (sovereignd, system_data_file,
/// file) - both merging into the two entries
/// Stage A.10 created, which carry only the
/// A.10 read-side bits ({ search } and
/// { read getattr open }): the create half
/// Attempt 55's boot plant died on. The shape
/// of the delta (pure merge, no new entries)
/// is pinned structurally by check (cc) in
/// the verifier, not assumed here. NO new
/// types, NO other entries.
pub fn apply_stage_a36(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A36)
}

/// Apply a cumulative stage's rule set to a parsed policy, in
/// place.
///
/// Mutations, exhaustively:
/// 1. SYM_TYPES: two appended primary datums (sovereignd,
///    sovereignd_exec) with fresh end-of-table values; nprim/nel
///    each += 2. Stage A.13 appends a third datum
///    (sovereignd_shim_exec) and each count += 3 instead.
/// 2. SYM_ROLES: role `r`'s types ebitmap gains the sovereignd bit.
/// 3. Type-attribute map: two appended forward maps for the new
///    types (three at Stage A.13). (continued)
///    types (their attribute sets, including the self bit every
///    stock map carries). Existing maps are NOT touched — member
///    sets are derived by readers at load. Stage A.11 is the one
///    exception inside the map: it edits the existing
///    untrusted_app forward map in place, adding exactly the
///    mlstrustedsubject bit (see the Stage A.11 section at
///    `apply_stage_a11`). Stage A.12 adds a second in-place
///    exception, outside the map: it edits the
///    unix_stream_socket connectto constraint node's NAMES
///    ebitmaps in place, adding exactly the sovereignd bit to
///    each (see the Stage A.12 section at `apply_stage_a12`).
/// 4. Avtab: the stage's allow and type_transition entries,
///    inserted with merge-on-key-collision (see
///    `avtab_insert_merging`) — a spec whose key an earlier spec
///    already claimed ORs its datum into that entry instead of
///    appending a duplicate.
///
/// Stock-content offsets recorded in the PolicyPrefix become stale;
/// serialization does not use them.
fn apply_stage(p: &mut PolicyPrefix, stage: Stage) -> PResult<StageAChanges> {
    // ---- resolve everything against the stock layout first ----
    let (types_nprim, types_nel) = {
        let e = &p.symtabs[SYM_TYPES];
        (
            e.nprim.ok_or("SYM_TYPES nprim missing")?,
            e.nel.ok_or("SYM_TYPES nel missing")?,
        )
    };
    let sovereignd = next_type_value(types_nprim);
    let sovereignd_exec = sovereignd + 1;
    let sovereignd_shim_exec = sovereignd_exec + 1;
    // Stage A.13 allocates a third type; every earlier
    // stage must keep allocating exactly two so its
    // output stays byte-identical to the shipped files.
    let n_new_types: u32 = if stage.includes_a13() { 3 } else { 2 };

    // Stage A.11's edit targets two stock types; resolve their
    // values now, against the stock layout (appends below do not
    // move existing values).
    let (untrusted_app, mlstrustedsubject) = {
        let types = sym_types(p)?;
        (
            type_value(types, "untrusted_app")?,
            type_value(types, "mlstrustedsubject")?,
        )
    };

    let new_avtab: Vec<AvtabEntry> = {
        let types = sym_types(p)?;
        let classes = sym_classes(p)?;
        let commons = sym_commons(p)?;
        // The new types are not in the table yet; resolve their
        // names to the freshly allocated values via a shim lookup.
        let resolve_type = |name: &str| -> PResult<u32> {
            match name {
                "sovereignd" => Ok(sovereignd),
                "sovereignd_exec" => Ok(sovereignd_exec),
                "sovereignd_shim_exec" => Ok(sovereignd_shim_exec),
                other => type_value(types, other),
            }
        };
        let mut entries = Vec::new();
        let mut specs = allow_specs();
        if stage.includes_a1() {
            specs.extend(a1_allow_specs());
        }
        if stage.includes_a2() {
            specs.extend(a2_allow_specs());
        }
        if stage.includes_a3() {
            specs.extend(a3_allow_specs());
        }
        if stage.includes_a4() {
            specs.extend(a4_allow_specs());
        }
        if stage.includes_a5() {
            specs.extend(a5_allow_specs());
        }
        if stage.includes_a6() {
            specs.extend(a6_allow_specs());
        }
        if stage.includes_a7() {
            specs.extend(a7_allow_specs());
        }
        if stage.includes_a8() {
            specs.extend(a8_allow_specs());
        }
        if stage.includes_a9() {
            specs.extend(a9_allow_specs());
        }
        if stage.includes_a10() {
            specs.extend(a10_allow_specs());
        }
        if stage.includes_a13() {
            specs.extend(a13_allow_specs());
        }
        if stage.includes_a14() {
            specs.extend(a14_allow_specs());
        }
        if stage.includes_a15() {
            specs.extend(a15_allow_specs());
        }
        if stage.includes_a17() {
            specs.extend(a17_allow_specs());
        }
        if stage.includes_a18() {
            specs.extend(a18_allow_specs());
        }
        if stage.includes_a19() {
            specs.extend(a19_allow_specs());
        }
        if stage.includes_a20() {
            specs.extend(a20_allow_specs());
        }
        if stage.includes_a21() {
            specs.extend(a21_allow_specs());
        }
        if stage.includes_a22() {
            specs.extend(a22_allow_specs());
        }
        if stage.includes_a23() {
            specs.extend(a23_allow_specs());
        }
        if stage.includes_a24() {
            specs.extend(a24_allow_specs());
        }
        if stage.includes_a25() {
            specs.extend(a25_allow_specs());
        }
        if stage.includes_a26() {
            specs.extend(a26_allow_specs());
        }
        if stage.includes_a27() {
            specs.extend(a27_allow_specs());
        }
        if stage.includes_a28() {
            specs.extend(a28_allow_specs());
        }
        if stage.includes_a29() {
            specs.extend(a29_allow_specs());
        }
        if stage.includes_a30() {
            specs.extend(a30_allow_specs());
        }
        if stage.includes_a31() {
            specs.extend(a31_allow_specs());
        }
        if stage.includes_a32() {
            specs.extend(a32_allow_specs());
        }
        if stage.includes_a33() {
            specs.extend(a33_allow_specs());
        }
        if stage.includes_a34() {
            specs.extend(a34_allow_specs());
        }
        if stage.includes_a35() {
            specs.extend(a35_allow_specs());
        }
        if stage.includes_a36() {
            specs.extend(a36_allow_specs());
        }
        if stage.includes_a37() {
            specs.extend(a37_allow_specs());
        }
        for spec in specs.iter() {
            entries.push(AvtabEntry {
                source_type: resolve_type(spec.source)? as u16,
                target_type: resolve_type(spec.target)? as u16,
                target_class: class_value(classes, spec.class)? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(classes, commons, spec.class, spec.perms)?),
            });
        }
        for spec in trans_specs() {
            entries.push(AvtabEntry {
                source_type: resolve_type(spec.source)? as u16,
                target_type: resolve_type(spec.target)? as u16,
                target_class: class_value(classes, spec.class)? as u16,
                specified: AVTAB_TRANSITION,
                datum: AvtabDatum::Data(resolve_type(spec.new_type)?),
            });
        }
        entries
    };

    let sovereignd_map = {
        let types = sym_types(p)?;
        let mut bits: Vec<u32> = SOVEREIGND_ATTRS
            .iter()
            .map(|a| type_value(types, a).map(|v| v - 1))
            .collect::<PResult<Vec<u32>>>()?;
        bits.push(sovereignd - 1); // self bit, as on every stock map
        ebitmap_from_bits(&bits)
    };
    let sovereignd_exec_map = {
        let types = sym_types(p)?;
        let mut bits: Vec<u32> = SOVEREIGND_EXEC_ATTRS
            .iter()
            .map(|a| type_value(types, a).map(|v| v - 1))
            .collect::<PResult<Vec<u32>>>()?;
        bits.push(sovereignd_exec - 1);
        ebitmap_from_bits(&bits)
    };
    let sovereignd_shim_exec_map = {
        let types = sym_types(p)?;
        let mut bits: Vec<u32> = SOVEREIGND_SHIM_EXEC_ATTRS
            .iter()
            .map(|a| type_value(types, a).map(|v| v - 1))
            .collect::<PResult<Vec<u32>>>()?;
        bits.push(sovereignd_shim_exec - 1);
        ebitmap_from_bits(&bits)
    };

    // ---- mutate ----
    // 1. SYM_TYPES appends + header counts.
    {
        let types = sym_types_mut(p)?;
        types.push(TypeDatum {
            value: sovereignd,
            properties: TYPEDATUM_PROPERTY_PRIMARY,
            bounds: 0,
            name: b"sovereignd".to_vec(),
        });
        types.push(TypeDatum {
            value: sovereignd_exec,
            properties: TYPEDATUM_PROPERTY_PRIMARY,
            bounds: 0,
            name: b"sovereignd_exec".to_vec(),
        });
        if stage.includes_a13() {
            types.push(TypeDatum {
                value: sovereignd_shim_exec,
                properties: TYPEDATUM_PROPERTY_PRIMARY,
                bounds: 0,
                name: b"sovereignd_shim_exec".to_vec(),
            });
        }
    }
    {
        let e = &mut p.symtabs[SYM_TYPES];
        e.nprim = Some(types_nprim + n_new_types);
        e.nel = Some(types_nel + n_new_types);
    }

    // 2. Role `r` gains the sovereignd bit in its types ebitmap.
    match &mut p.symtabs[SYM_ROLES].body {
        SymtabBody::Role(roles) => {
            let r = roles
                .iter_mut()
                .find(|r| r.name_str() == "r")
                .ok_or("role \"r\" not found in SYM_ROLES")?;
            ebitmap_set_bit(&mut r.types, sovereignd - 1);
        }
        _ => return Err("SYM_ROLES body is not fully parsed".to_string()),
    }

    // 3. Type-attribute map: append the two forward maps.
    p.type_attr_map.maps.push(sovereignd_map);
    p.type_attr_map.maps.push(sovereignd_exec_map);
    if stage.includes_a13() {
        p.type_attr_map.maps.push(sovereignd_shim_exec_map);
    }

    // 3b. Stage A.11: the existing untrusted_app forward map
    // gains exactly the mlstrustedsubject bit — the MLS half
    // of Leg C (see the Stage A.11 section). In place: no map
    // is appended, removed, or reordered for this.
    if stage.includes_a11() {
        ebitmap_set_bit(
            &mut p.type_attr_map.maps[(untrusted_app - 1) as usize],
            mlstrustedsubject - 1,
        );
    }

    // 4. Avtab inserts (merge on key collision — see the helper).
    let avtab_before = p.avtab.entries.len();
    for e in new_avtab.iter().cloned() {
        avtab_insert_merging(&mut p.avtab.entries, e)?;
    }
    p.avtab.nel = p.avtab.entries.len() as u32;

    // 4b. Stage A.12: the unix_stream_socket connectto
    // constraint node's two NAMES type sets gain the
    // sovereignd bit — in place inside the class datum
    // (see the Stage A.12 section at `apply_stage_a12`).
    // The connectto mask is resolved by name and asserted
    // against the recorded constant, like every other
    // value in this patcher.
    if stage.includes_a12() {
        let connectto_mask = {
            let classes = sym_classes(p)?;
            let commons = sym_commons(p)?;
            let m = perm_mask(classes, commons, "unix_stream_socket", &["connectto"])?;
            if m != A12_CONNECTTO_MASK {
                return Err(format!(
                    "unix_stream_socket connectto resolves to mask 0x{:08x}, \
                     expected 0x{:08x}",
                    m, A12_CONNECTTO_MASK
                ));
            }
            m
        };
        let classes = sym_classes_mut(p)?;
        let uss = classes
            .iter_mut()
            .find(|c| c.name_str() == "unix_stream_socket")
            .ok_or("class unix_stream_socket not found in SYM_CLASSES")?;
        let mut nodes: Vec<&mut ConstraintNode> = uss
            .constraints
            .iter_mut()
            .filter(|n| n.permissions == connectto_mask)
            .collect();
        if nodes.len() != 1 {
            return Err(format!(
                "unix_stream_socket carries {} constraint nodes with the \
                 connectto mask, expected exactly 1",
                nodes.len()
            ));
        }
        let node = nodes.pop().expect("length checked above");
        let mut names_seen = 0usize;
        for e in node.exprs.iter_mut() {
            if e.expr_type == CEXPR_NAMES {
                names_seen += 1;
                let (eb, _ts) = e
                    .names
                    .as_mut()
                    .ok_or("CEXPR_NAMES expr without a names payload")?;
                ebitmap_set_bit(eb, sovereignd - 1);
            }
        }
        if names_seen != 2 {
            return Err(format!(
                "connectto constraint node carries {} CEXPR_NAMES exprs, \
                 expected exactly 2",
                names_seen
            ));
        }
    }

    // ---- describe ----
    let mut added_rules = describe_entries(p, &new_avtab)?;
    if stage.includes_a11() {
        added_rules.push("typeattribute untrusted_app mlstrustedsubject".to_string());
    }
    if stage.includes_a12() {
        added_rules.push(
            "constrain unix_stream_socket connectto: sovereignd joins both NAMES sets"
                .to_string(),
        );
    }
    Ok(StageAChanges {
        sovereignd_value: sovereignd,
        sovereignd_exec_value: sovereignd_exec,
        added_rules,
        types_before: (types_nprim, types_nel),
        types_after: (types_nprim + n_new_types, types_nel + n_new_types),
        avtab_before,
        avtab_after: p.avtab.entries.len(),
    })
}

/// Decode avtab entries to .te-style lines using a policy's tables
/// (works on the patched policy, where the new types have names).
pub fn describe_entries(p: &PolicyPrefix, entries: &[AvtabEntry]) -> PResult<Vec<String>> {
    let types = sym_types(p)?;
    let classes = sym_classes(p)?;
    let commons = sym_commons(p)?;
    let mut out = Vec::new();
    for e in entries {
        let src = type_name(types, e.source_type as u32);
        let tgt = type_name(types, e.target_type as u32);
        let cls = class_name(classes, e.target_class as u32);
        match (e.specified, &e.datum) {
            (AVTAB_ALLOWED, AvtabDatum::Data(mask)) => {
                let perms = decode_mask(classes, commons, &cls, *mask);
                out.push(format!(
                    "allow {} {}:{} {{ {} }}",
                    src,
                    tgt,
                    cls,
                    perms.join(" ")
                ));
            }
            (AVTAB_TRANSITION, AvtabDatum::Data(new)) => {
                out.push(format!(
                    "type_transition {} {}:{} {}",
                    src,
                    tgt,
                    cls,
                    type_name(types, *new)
                ));
            }
            _ => out.push(format!(
                "<entry src={} tgt={} cls={} spec=0x{:x}>",
                src, tgt, cls, e.specified
            )),
        }
    }
    Ok(out)
}

// ---------------------------------------------------------------------------
// Verification: stock bytes vs patched bytes, checks (a)-(e)
// ---------------------------------------------------------------------------

fn fail<T>(msg: impl Into<String>) -> PResult<T> {
    Err(msg.into())
}

/// Run the full Stage A verification against the stock and patched
/// byte strings. When `expect_a1` is true the patched policy must
/// additionally carry the Stage A.1 noatsecure bit — merged into the
/// §6 (init, sovereignd, process) datum, so the net avtab growth is
/// 14 entries for both variants (15 specs, one merge). Returns
/// human-readable PASS lines; Err describes the first failed check
/// precisely.
pub fn verify_stage_a(stock: &[u8], patched: &[u8], expect_a1: bool) -> PResult<Vec<String>> {
    verify_stage(stock, patched, if expect_a1 { Stage::A1 } else { Stage::A })
}

/// Run the full verification for a Stage A.2 patched policy: the
/// Stage A.1 content plus exactly one further avtab entry (the
/// sovereignd self-socket lifecycle grant, a NEW key), so the net
/// avtab growth over stock is 15 entries (17 specs, one merge).
pub fn verify_stage_a2(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A2)
}

/// Run the full verification for a Stage A.3 patched policy: the
/// Stage A.2 content plus exactly one further avtab entry (the
/// sovereignd self-process lifecycle grant, a NEW key), so the net
/// avtab growth over stock is 16 entries (18 specs, one merge).
pub fn verify_stage_a3(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A3)
}

/// Run the full verification for a Stage A.4 patched policy: the
/// Stage A.3 content plus exactly one further avtab entry (the
/// sovereignd self-capability DAC grant, a NEW key), so the net
/// avtab growth over stock is 17 entries (19 specs, one merge).
pub fn verify_stage_a4(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A4)
}

/// Run the full verification for a Stage A.5 patched policy: the
/// Stage A.4 content with two further specs whose keys are the
/// §6 Leg A keys, so both MERGE into existing entries (the
/// chmod/rename completion) — the net avtab growth over stock
/// stays 17 entries (21 specs, three merges) and the file is
/// exactly Stage A.4's size.
pub fn verify_stage_a5(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A5)
}

/// Run the full verification for a Stage A.6 patched policy: the
/// Stage A.5 content plus exactly two further avtab entries (the
/// sovereignd self fifo_file grant and the self dir-search grant,
/// both NEW keys), so the net avtab growth over stock is 19
/// entries (23 specs, three merges).
pub fn verify_stage_a6(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A6)
}

/// Run the full verification for a Stage A.7 patched policy: the
/// Stage A.6 content plus two further specs — the Leg A file
/// unlink spec, which MERGES into the §6 entry, and the
/// sovereignd self lnk_file read spec, a NEW key — so the net
/// avtab growth over stock rises by exactly one entry over
/// Stage A.6 and the file grows by exactly 12 bytes over A.6.
pub fn verify_stage_a7(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A7)
}

/// Run the full verification for a Stage A.8 patched policy: the
/// Stage A.7 content plus three further specs — the two toolbox
/// exec specs (toolbox_exec and vendor_toolbox_exec, both NEW
/// keys, so both append) and the fifo_file ioctl spec, which
/// MERGES into the A.6 self entry — so the net avtab growth over
/// stock rises by exactly two entries over Stage A.7 and the
/// file grows by exactly 24 bytes over A.7.
pub fn verify_stage_a8(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A8)
}

/// Run the full verification for a Stage A.9 patched policy: the
/// Stage A.8 content plus two further specs — the toolbox_exec
/// and vendor_toolbox_exec { execute map } specs, both of which
/// MERGE into the A.8 entries — so the net avtab growth over
/// stock is unchanged from Stage A.8 and the file is exactly
/// Stage A.8's size.
pub fn verify_stage_a9(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A9)
}

/// Run the full verification for a Stage A.10 patched policy: the
/// Stage A.9 content plus four further specs — the fifo_file
/// getattr spec, which MERGES into the A.6 self entry, and the
/// sovereignd self file spec plus the two FEATURE-REQUIRED
/// system_data_file specs (dir search; file read/getattr/open),
/// all NEW keys — so the net avtab growth over stock rises by
/// exactly three entries over Stage A.9 and the file grows by
/// exactly 36 bytes over A.9.
pub fn verify_stage_a10(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A10)
}

/// Run the full verification for a Stage A.11 patched policy:
/// the Stage A.10 content plus exactly one attribute-map
/// edit — the forward type-attribute map of the EXISTING
/// type untrusted_app gains the mlstrustedsubject bit
/// (the MLS half of Leg C, named by bugreport-a26b's
/// connectto denial). NO avtab specs are added: the net
/// avtab growth over stock is Stage A.10's, the avtab
/// stays at 62,398 entries, and the file grows over
/// A.10 only if the gained bit's ebitmap node is new to
/// the app map.
pub fn verify_stage_a11(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A11)
}

/// Run the full verification for a Stage A.12 patched
/// policy: the Stage A.11 content plus exactly one
/// constraint edit — both NAMES type sets of the
/// unix_stream_socket connectto constraint node gain
/// the sovereignd bit, admitting the daemon as a
/// trusted peer inside the frozen compile-time
/// mlstrustedsubject expansion that Stage A.11's
/// attribute-map edit could never reach. NO avtab
/// specs and NO further attribute-map edits: the net
/// avtab growth over stock is Stage A.10's, the avtab
/// stays at 62,398 entries, and the file grows over
/// A.11 only if the gained bit's ebitmap node is new
/// to a NAMES set. Beyond the standard checks, check
/// (g) pins the whole policy against the in-memory
/// Stage A.11 policy structurally.
pub fn verify_stage_a12(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A12)
}

/// Run the full verification for a Stage A.13 patched
/// policy: the Stage A.12 content plus exactly one
/// further type (sovereignd_shim_exec, the su shim's
/// own exec type, carrying sovereignd_exec's attribute
/// set) and exactly two further avtab entries — the
/// appdomain execute reach and sovereignd's preserved
/// boot-time read, both NEW keys — so the net avtab
/// growth over stock rises by exactly two entries over
/// Stage A.12 and SYM_TYPES grows by three datums over
/// stock in total.
pub fn verify_stage_a13(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A13)
}

/// Run the full verification for a Stage A.14 patched
/// policy: the Stage A.13 content with exactly one
/// datum widened — the (appdomain, sovereignd_shim_exec,
/// file) entry gains { read open }, the read half of an
/// app spawn that A.13's execute-only grant never let
/// it reach (bugreport-a30 census: every shim denial
/// was { read } / { read open }, none { execute }). NO
/// new types and NO new entries: SYM_TYPES stays at
/// A.13's three-over-stock and the avtab stays at
/// 62,400. Beyond the standard checks, check (h) pins
/// the whole policy against the in-memory Stage A.13
/// policy structurally.
pub fn verify_stage_a14(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A14)
}

/// Run the full verification for a Stage A.15 patched
/// policy: the Stage A.14 content with exactly one
/// datum widened further — the (appdomain,
/// sovereignd_shim_exec, file) entry gains { map },
/// the load permission a static binary's segment
/// mapping requires (bugreport-a31 census: the only
/// shim denial left was { map }, comm="su" on
/// /vendor/bin/su, and the spawn died at load with
/// SIGSEGV before its entry point). NO new types and
/// NO new entries: SYM_TYPES stays at A.13's
/// three-over-stock and the avtab stays at 62,400.
/// Beyond the standard checks, check (i) pins the
/// whole policy against the in-memory Stage A.14
/// policy structurally.
pub fn verify_stage_a15(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A15)
}

/// Run the full verification for a Stage A.17 patched
/// policy: the Stage A.15 content plus exactly one
/// inserted entry — (sovereignd, selinuxfs, file)
/// carrying { getattr read open }, the SELinux status
/// read the app-domain reader is refused on-device
/// ("getenforce: Couldn't get enforcing status:
/// Permission denied", Root Check basis line,
/// 2026-10-28). NO new types: SYM_TYPES stays at
/// A.13's three-over-stock; the avtab grows by
/// exactly one entry, to 62,401. Beyond the standard
/// checks, check (j) pins the whole policy against
/// the in-memory Stage A.15 policy structurally.
pub fn verify_stage_a17(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A17)
}

/// Run the full verification for a Stage A.18 patched
/// policy: the Stage A.17 content plus exactly two
/// inserted entries — (sovereignd, system_file, file)
/// carrying { getattr read open execute
/// execute_no_trans } and (sovereignd, zygote_exec,
/// file) carrying { getattr read open execute
/// execute_no_trans map } — the am exec chain the
/// daemon's captured wake failure named ("am spawn
/// failed: Permission denied (os error 13)",
/// 2026-10-29). NO new types: SYM_TYPES stays at
/// A.13's three-over-stock; the avtab grows by
/// exactly two entries, to 62,403. Beyond the
/// standard checks, check (k) pins the whole policy
/// against the in-memory Stage A.17 policy
/// structurally.
pub fn verify_stage_a18(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A18)
}

/// Run the full verification for a Stage A.19 patched
/// policy: the Stage A.18 content with exactly one
/// datum widened — (sovereignd, system_file, file)
/// gains { map }, the jar-mapping bit shell's
/// working am posture carries — plus exactly six
/// inserted entries: the binder_call shape between
/// sovereignd and system_server / servicemanager
/// ({ call transfer } in both directions to both
/// peers, fd { use } toward both). NO new types:
/// SYM_TYPES stays at A.13's three-over-stock; the
/// avtab grows by exactly six entries, to 62,409.
/// Beyond the standard checks, check (l) pins the
/// whole policy against the in-memory Stage A.18
/// policy structurally.
pub fn verify_stage_a19(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A19)
}

/// Run the full verification for a Stage A.20 patched
/// policy: the Stage A.19 content plus exactly one
/// inserted entry - (sovereignd, binder_device,
/// chr_file) carrying { ioctl read write open map },
/// the binder_use core set for opening /dev/binder,
/// named by the attempt-37 wake verdict ("Binder
/// driver '/dev/binder' could not be opened.
/// Error: 13", 2026-10-29). NO new types: SYM_TYPES
/// stays at A.13's three-over-stock; the avtab grows
/// by exactly one entry, to 62,410. Beyond the
/// standard checks, check (m) pins the whole policy
/// against the in-memory Stage A.19 policy
/// structurally.
pub fn verify_stage_a20(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A20)
}

/// Run the full verification for a Stage A.21 patched
/// policy: the Stage A.20 content plus exactly two
/// inserted entries - (sovereignd, sovereignd,
/// unix_dgram_socket) carrying { create }, and
/// (sovereignd, servicemanager_prop, file) carrying
/// { getattr read open } - the `cmd` startup posture
/// named by the 2026-10-30 bugreport (4,914 of its
/// 4,996 denials). NO new types: SYM_TYPES stays at
/// A.13's three-over-stock; the avtab grows by
/// exactly two entries, to 62,412. Beyond the
/// standard checks, check (n) pins the whole policy
/// against the in-memory Stage A.20 policy
/// structurally.
pub fn verify_stage_a21(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A21)
}

/// Run the full verification for a Stage A.22 patched
/// policy: the Stage A.21 content plus exactly two
/// inserted entries - (sovereignd,
/// media_rw_data_file, file) carrying { getattr read
/// open }, and (sovereignd, media_rw_data_file, dir)
/// carrying { search } - the shared-storage staging
/// read named by the Round 15 verdict test
/// (2026-10-31). NO new types: SYM_TYPES stays at
/// A.13's three-over-stock; the avtab grows by
/// exactly two entries, to 62,414. Beyond the
/// standard checks, check (o) pins the whole policy
/// against the in-memory Stage A.21 policy
/// structurally.
pub fn verify_stage_a22(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A22)
}

pub fn verify_stage_a23(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A23)
}

/// Run the full verification for a Stage A.24 patched
/// policy: the Stage A.23 content with exactly three
/// datums widened - (sovereignd, shell_data_file, file)
/// gains { read } (the Pm client's stream of the staged
/// APK out of /data/local/tmp), (sovereignd,
/// sovereignd, unix_dgram_socket) gains { write
/// connect } and (sovereignd, servicemanager_prop,
/// file) gains { map } (the A.21 completion, named
/// verbatim by the cmd AVCs in the 2026-10-31 00:45
/// bugreport). NO new types and NO new entries:
/// SYM_TYPES stays at A.13's three-over-stock, the
/// avtab stays at 62,415 and the file stays at Stage
/// A.23's size. Beyond the standard checks, check (q)
/// pins the whole policy against the in-memory Stage
/// A.23 policy structurally.
pub fn verify_stage_a24(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A24)
}

/// Run the full verification for a Stage A.25 patched
/// policy: the Stage A.24 content with exactly two
/// datums widened - (sovereignd, media_rw_data_file,
/// dir) gains { getattr write add_name remove_name
/// create rmdir } and (sovereignd, media_rw_data_file,
/// file) gains { create write unlink }, the module
/// staging write family the rm -rf / mkdir -p /
/// cp -r sequence in bundle
/// sovereign-support-20261031-0257 names. NO new types
/// and NO new entries: the avtab stays at 62,415 and
/// the file stays at Stage A.24's size. Beyond the
/// standard checks, check (r) pins the whole policy
/// against the in-memory Stage A.24 policy
/// structurally.
pub fn verify_stage_a25(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A25)
}

/// Run the full verification for a Stage A.26 patched
/// policy: the Stage A.25 content plus exactly one
/// inserted entry - (sovereignd, package_service,
/// service_manager) carrying { find } - the
/// servicemanager lookup the daemon-side install
/// client was denied ("cmd: Can't find service:
/// package"). NO new types: SYM_TYPES stays at
/// A.13's three-over-stock; the avtab grows by
/// exactly one entry, to 62,416. Beyond the standard
/// checks, check (s) pins the whole policy against
/// the in-memory Stage A.25 policy structurally.
pub fn verify_stage_a26(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A26)
}
/// Run the full verification for a Stage A.27 patched
/// policy: the Stage A.26 content plus exactly one
/// inserted entry - (system_server, sovereignd, fd)
/// carrying { use } - the fd handoff the binder
/// driver demanded when the install client's
/// shell-command transaction failed fd translation
/// ("translate fd failed"; bugreport-attempt45).
/// NO new types: SYM_TYPES stays at A.13's
/// three-over-stock; the avtab grows by exactly one
/// entry, to 62,417. Beyond the standard checks,
/// check (t) pins the whole policy against the
/// in-memory Stage A.26 policy structurally.
pub fn verify_stage_a27(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A27)
}
/// Run the full verification for a Stage A.28 patched
/// policy: the Stage A.27 content plus exactly the
/// one named permission - (system_server, sovereignd,
/// fifo_file) carrying { read } - the pipe read the
/// audit demanded once the fd handoff was granted
/// (bugreport-attempt46). NO new types: SYM_TYPES
/// stays at A.13's three-over-stock. Beyond the
/// standard checks, check (u) pins the whole policy
/// against the in-memory Stage A.27 policy
/// structurally: identical except the avtab carries
/// the { read } bit on that one key, whether by
/// insertion or by merge.
pub fn verify_stage_a28(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A28)
}
/// Run the full verification for a Stage A.29 patched
/// policy: the Stage A.28 content plus exactly the
/// one named permission bit - { write } merged into
/// (system_server, sovereignd, fifo_file), whose
/// datum becomes { read write } - the pipe write the
/// audit demanded once the pipe read was granted
/// (bugreport-attempt47). NO new types: SYM_TYPES
/// stays at A.13's three-over-stock; the avtab count
/// does not change (62,418). Beyond the standard
/// checks, check (v) pins the whole policy against
/// the in-memory Stage A.28 policy structurally:
/// identical except that one datum gains { write }.
pub fn verify_stage_a29(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A29)
}
/// Run the full verification for a Stage A.30 patched
/// policy: the Stage A.29 content plus exactly the
/// two named permission bits - { map } on
/// (sovereignd, selinuxfs, file) and { read } on
/// (sovereignd, selinuxfs, dir), the daemon domain's
/// selinuxfs access the audit demanded once the
/// binder/pipe layers were granted
/// (bugreport-attempt48). NO new types: SYM_TYPES
/// stays at A.13's three-over-stock. Beyond the
/// standard checks, check (w) pins the whole policy
/// against the in-memory Stage A.29 policy
/// structurally: identical except those two keys
/// gain their one bit each.
pub fn verify_stage_a30(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A30)
}
/// Run the full verification for a Stage A.31 patched
/// policy: the Stage A.30 content plus exactly the
/// one named permission bit - { open } merged into
/// (sovereignd, selinuxfs, dir), whose datum becomes
/// { read open } - the directory open the audit
/// demanded once the status page was mapped and
/// the directory read (bugreport-attempt49). NO new
/// types: SYM_TYPES stays at A.13's three-over-stock;
/// the avtab count does not change (62,419). Beyond
/// the standard checks, check (x) pins the whole
/// policy against the in-memory Stage A.30 policy
/// structurally: identical except that one datum
/// gains { open }.
pub fn verify_stage_a31(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A31)
}
/// Run the full verification for a Stage A.32 patched
/// policy: the Stage A.31 content plus exactly the
/// one named permission bit - { write } merged into
/// (sovereignd, selinuxfs, file), whose datum
/// becomes { getattr read open map write } - the
/// access-check write the audit demanded once the
/// class/perm tables were readable
/// (bugreport-attempt50). NO new types: SYM_TYPES
/// stays at A.13's three-over-stock; the avtab
/// count does not change (62,419). Beyond the
/// standard checks, check (y) pins the whole policy
/// against the in-memory Stage A.31 policy
/// structurally: identical except that one datum
/// gains { write }.
pub fn verify_stage_a32(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A32)
}
/// Run the full verification for a Stage A.33 patched
/// policy: the Stage A.32 content plus exactly the
/// one named permission bit - { compute_av } on the
/// new key (sovereignd, kernel, security), the
/// standing authorization to request a computed
/// access decision, demanded once the access-node
/// write reached the kernel (bugreport-attempt51).
/// NO new types: SYM_TYPES stays at A.13's
/// three-over-stock; the avtab grows by the one
/// inserted entry to 62,420. Beyond the standard
/// checks, check (z) pins the whole policy against
/// the in-memory Stage A.32 policy structurally:
/// identical except that one inserted entry.
pub fn verify_stage_a33(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A33)
}
/// Run the full verification for a Stage A.34 patched
/// policy: the Stage A.33 content plus exactly the
/// one named permission - { find } on the new key
/// (sovereignd, activity_service, service_manager),
/// the lookup the grant-prompt wake's `am` client
/// needs to reach the ActivityManager, named by its
/// own error with A.33 live (support bundle
/// sovereign-support-20261107-0015). NO new types:
/// SYM_TYPES stays at A.13's three-over-stock; the
/// avtab grows by the one inserted entry to 62,421.
/// Beyond the standard checks, check (aa) pins the
/// whole policy against the in-memory Stage A.33
/// policy structurally: identical except that one
/// inserted entry.
pub fn verify_stage_a34(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A34)
}
/// Run the full verification for a Stage A.35 patched
/// policy: the Stage A.34 content plus exactly the
/// one named permission set - { open read write
/// getattr ioctl } on (sovereignd, block_device,
/// blk_file), the block-device grant the daemon's
/// OTA Survival write-vendor-image verb needs to
/// open the non-running slot's vendor partition
/// (ota.rs; a fresh query on the A.34 artifact
/// returned NO ALLOW on this key, the only hole -
/// lnk_file and the device dir search already
/// stand). NO new types: SYM_TYPES stays at A.13's
/// three-over-stock. Beyond the standard checks,
/// check (bb) pins the whole policy against the
/// in-memory Stage A.34 policy structurally:
/// identical except that one key carrying exactly
/// those five perms (shape-aware: a new entry or
/// the five bits merged into an existing one).
pub fn verify_stage_a35(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A35)
}

pub fn verify_stage_a36(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A36)
}

fn verify_stage(stock: &[u8], patched: &[u8], stage: Stage) -> PResult<Vec<String>> {
    let mut lines: Vec<String> = Vec::new();
    // Net avtab growth, set by check (b) once the expected tail is
    // folded through the merge; consumed by the confinement diff.
    let added_entries: usize;
    let sp = parse_prefix(stock)?;
    let pp = parse_prefix(patched)?;

    // (a) self-oracle: patched parses and re-serializes to itself.
    let reser = serialize_prefix(&pp);
    if reser != patched {
        return fail("(a) patched policy does not re-serialize to itself");
    }
    lines.push(format!(
        "(a) PASS self-oracle: patched parses and re-serializes byte-identically ({} bytes, sha256 {})",
        patched.len(),
        sha256_hex(patched)
    ));

    // Expected allocation, from the stock baseline.
    let (s_nprim, s_nel) = (
        sp.symtabs[SYM_TYPES].nprim.unwrap(),
        sp.symtabs[SYM_TYPES].nel.unwrap(),
    );
    let sovereignd = next_type_value(s_nprim);
    let sovereignd_exec = sovereignd + 1;
    let sovereignd_shim_exec = sovereignd_exec + 1;
    let n_new_types: u32 = if stage.includes_a13() { 3 } else { 2 };

    // (b) semantic presence in the patched policy.
    {
        let types = sym_types(&pp)?;
        if type_value(types, "sovereignd")? != sovereignd {
            return fail("(b) sovereignd has the wrong value in the patched policy");
        }
        if type_value(types, "sovereignd_exec")? != sovereignd_exec {
            return fail("(b) sovereignd_exec has the wrong value in the patched policy");
        }
        for (name, attrs) in [
            ("sovereignd", &SOVEREIGND_ATTRS[..]),
            ("sovereignd_exec", &SOVEREIGND_EXEC_ATTRS[..]),
        ] {
            let v = type_value(types, name)?;
            let mut want: Vec<u32> = attrs
                .iter()
                .map(|a| type_value(types, a).map(|x| x - 1))
                .collect::<PResult<Vec<u32>>>()?;
            want.push(v - 1); // self bit
            want.sort();
            let got = pp.type_attr_map.maps[(v - 1) as usize].bits();
            if got != want {
                return fail(format!(
                    "(b) type_attr_map for {} is {:?}, expected attribute bits {:?}",
                    name, got, want
                ));
            }
        }
        lines.push(format!(
            "(b) PASS new types: sovereignd={} sovereignd_exec={} (primary datums, bounds 0); \
             type_attr_map[sovereignd] = {{domain, mlstrustedsubject, self}}, \
             type_attr_map[sovereignd_exec] = {{exec_type, file_type, vendor_file_type, self}}",
            sovereignd, sovereignd_exec
        ));
    }
    if stage.includes_a13() {
        // Stage A.13's type content, checked against the
        // patched tables: sovereignd_shim_exec must sit
        // at the third allocated value, carrying exactly
        // the exec-type attribute set (the same three
        // attributes sovereignd_exec carries) plus its
        // self bit. The stage's two allow entries are
        // pinned by the spec-presence fold below, like
        // every other stage's.
        let types = sym_types(&pp)?;
        if type_value(types, "sovereignd_shim_exec")? != sovereignd_shim_exec {
            return fail("(b) sovereignd_shim_exec has the wrong value in the patched policy");
        }
        let mut want: Vec<u32> = SOVEREIGND_SHIM_EXEC_ATTRS
            .iter()
            .map(|a| type_value(types, a).map(|x| x - 1))
            .collect::<PResult<Vec<u32>>>()?;
        want.push(sovereignd_shim_exec - 1); // self bit
        want.sort();
        let got = pp.type_attr_map.maps[(sovereignd_shim_exec - 1) as usize].bits();
        if got != want {
            return fail(format!(
                "(b) type_attr_map for sovereignd_shim_exec is {:?}, expected attribute bits {:?}",
                got, want
            ));
        }
        lines.push(format!(
            "(b) PASS Stage A.13: sovereignd_shim_exec={} (primary datum, bounds 0); \
             type_attr_map[sovereignd_shim_exec] = {{exec_type, file_type, vendor_file_type, self}} — \
             the su shim's own exec type; appdomain gains execute-only reach and \
             sovereignd keeps its boot-time read (the Grants door's policy half)",
            sovereignd_shim_exec
        ));
    }
    if stage == Stage::A14 {
        // Stage A.14's whole content, checked the way the
        // query subcommand answers it: close untrusted_app
        // and sovereignd_shim_exec over their attribute
        // maps, union every ALLOW datum keyed into that
        // closure for class file, and require exactly one
        // rule carrying exactly the five permissions —
        // A.13's execute reach plus the { read open } the
        // spawn opens require (bugreport-a30 census).
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let closure = |v: u32| -> Vec<u32> {
            let mut out = vec![v];
            if let Some(mp) = pp.type_attr_map.maps.get((v - 1) as usize) {
                for b in mp.bits() {
                    let x = b + 1;
                    if x != v && !out.contains(&x) {
                        out.push(x);
                    }
                }
            }
            out
        };
        let src_keys = closure(type_value(types, "untrusted_app")?);
        let tgt_keys = closure(type_value(types, "sovereignd_shim_exec")?);
        let file_cls = class_value(classes, "file")?;
        let mut union: u32 = 0;
        let mut rules = 0usize;
        for e in &pp.avtab.entries {
            if e.specified == AVTAB_ALLOWED
                && src_keys.contains(&(e.source_type as u32))
                && tgt_keys.contains(&(e.target_type as u32))
                && e.target_class as u32 == file_cls
            {
                if let AvtabDatum::Data(mask) = e.datum {
                    rules += 1;
                    union |= mask;
                }
            }
        }
        let want = perm_mask(
            classes,
            commons,
            "file",
            &["getattr", "read", "open", "execute", "execute_no_trans"],
        )?;
        if rules != 1 || union != want {
            return fail(format!(
                "(b) Stage A.14 union for untrusted_app -> sovereignd_shim_exec:file is                  {:#010x} across {} rule(s), expected {:#010x} across exactly 1",
                union, rules, want
            ));
        }
        lines.push(format!(
            "(b) PASS Stage A.14: untrusted_app -> sovereignd_shim_exec:file union =              {{ getattr read open execute execute_no_trans }} (datum {:#010x}, 1 rule,              keyed src=appdomain) — A.13's execute reach plus the read/open the app              spawn opens first (bugreport-a30: every shim denial was {{ read }} or              {{ read open }}; none was {{ execute }})",
            union
        ));
    }
    if stage.includes_a15() {
        // Stage A.15's whole content, checked the way
        // the query subcommand answers it: the same
        // closure union as Stage A.14's check must now
        // carry exactly six permissions — A.14's five
        // plus the { map } the kernel needs in order to
        // load a static binary's segments straight from
        // its file at exec (bugreport-a31 census: the
        // only shim denial left was { map }).
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let closure = |v: u32| -> Vec<u32> {
            let mut out = vec![v];
            if let Some(mp) = pp.type_attr_map.maps.get((v - 1) as usize) {
                for b in mp.bits() {
                    let x = b + 1;
                    if x != v && !out.contains(&x) {
                        out.push(x);
                    }
                }
            }
            out
        };
        let src_keys = closure(type_value(types, "untrusted_app")?);
        let tgt_keys = closure(type_value(types, "sovereignd_shim_exec")?);
        let file_cls = class_value(classes, "file")?;
        let mut union: u32 = 0;
        let mut rules = 0usize;
        for e in &pp.avtab.entries {
            if e.specified == AVTAB_ALLOWED
                && src_keys.contains(&(e.source_type as u32))
                && tgt_keys.contains(&(e.target_type as u32))
                && e.target_class as u32 == file_cls
            {
                if let AvtabDatum::Data(mask) = e.datum {
                    rules += 1;
                    union |= mask;
                }
            }
        }
        let want = perm_mask(
            classes,
            commons,
            "file",
            &["getattr", "read", "open", "execute", "execute_no_trans", "map"],
        )?;
        if rules != 1 || union != want {
            return fail(format!(
                "(b) Stage A.15 union for untrusted_app -> sovereignd_shim_exec:file is                  {:#010x} across {} rule(s), expected {:#010x} across exactly 1",
                union, rules, want
            ));
        }
        lines.push(format!(
            "(b) PASS Stage A.15: untrusted_app -> sovereignd_shim_exec:file union =              {{ getattr read open execute execute_no_trans map }} (datum {:#010x}, 1 rule,              keyed src=appdomain) — A.14's five plus the {{ map }} the kernel needs to load a static              binary's segments straight from its file (bugreport-a31 census: the only              shim denial left was {{ map }} — the spawn died at load, before              its entry point)",
            union
        ));
    }
    if stage.includes_a17() {
        // Stage A.17's whole content, checked two ways.
        // Exact-key: exactly one entry keyed
        // (sovereignd, selinuxfs, file) — the stage's
        // new rule — carrying exactly { getattr read
        // open }. Kernel's-eye: the closure union for
        // sovereignd -> selinuxfs on class file (the
        // domain-keyed { getattr } baseline resolves
        // into sovereignd's closure) must equal the
        // same three permissions, no more — the read
        // the app domain is refused ("Couldn't get
        // enforcing status: Permission denied") and
        // nothing beyond it.
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let sov = type_value(types, "sovereignd")?;
        let sfs = type_value(types, "selinuxfs")?;
        let file_cls = class_value(classes, "file")?;
        // Later stages extend this very key: Stage
        // A.30 adds { map } (the status page is
        // mmap'd, not just read) and Stage A.32 adds
        // { write } (the access-check node). The
        // expected datum is the highest extension
        // the stage under verification includes;
        // before A.30 it must be exactly A.17's
        // three.
        let want = if stage.includes_a32() {
            perm_mask(classes, commons, "file",
                &["getattr", "read", "open", "map", "write"])?
        } else if stage.includes_a30() {
            perm_mask(classes, commons, "file", &["getattr", "read", "open", "map"])?
        } else {
            perm_mask(classes, commons, "file", &["getattr", "read", "open"])?
        };
        let want_label = if stage.includes_a32() {
            "{ getattr read open map write }"
        } else if stage.includes_a30() {
            "{ getattr read open map }"
        } else {
            "{ getattr read open }"
        };
        let mut exact = 0usize;
        for e in &pp.avtab.entries {
            if e.specified == AVTAB_ALLOWED
                && e.source_type as u32 == sov
                && e.target_type as u32 == sfs
                && e.target_class as u32 == file_cls
            {
                exact += 1;
                match e.datum {
                    AvtabDatum::Data(mask) if mask == want => {}
                    _ => {
                        return fail(format!(
                            "(b) Stage A.17 entry (sovereignd, selinuxfs, file) carries a datum other than {} ({:#010x})",
                            want_label, want
                        ))
                    }
                }
            }
        }
        if exact != 1 {
            return fail(format!(
                "(b) Stage A.17 exact-key entries (sovereignd, selinuxfs, file): found {}, expected exactly 1",
                exact
            ));
        }
        let closure = |v: u32| -> Vec<u32> {
            let mut out = vec![v];
            if let Some(mp) = pp.type_attr_map.maps.get((v - 1) as usize) {
                for b in mp.bits() {
                    let x = b + 1;
                    if x != v && !out.contains(&x) {
                        out.push(x);
                    }
                }
            }
            out
        };
        let src_keys = closure(sov);
        let tgt_keys = closure(sfs);
        let mut union: u32 = 0;
        for e in &pp.avtab.entries {
            if e.specified == AVTAB_ALLOWED
                && src_keys.contains(&(e.source_type as u32))
                && tgt_keys.contains(&(e.target_type as u32))
                && e.target_class as u32 == file_cls
            {
                if let AvtabDatum::Data(mask) = e.datum {
                    union |= mask;
                }
            }
        }
        if union != want {
            return fail(format!(
                "(b) Stage A.17 closure union for sovereignd -> selinuxfs:file is {:#010x}, expected exactly {:#010x} ({})",
                union, want, want_label
            ));
        }
        lines.push(format!(
            "(b) PASS Stage A.17: sovereignd -> selinuxfs:file = {} \
             (1 entry keyed src=sovereignd, datum {:#010x}; closure union identical — \
             the domain-wide {{ getattr }} baseline plus exactly the status read; \
             path traversal already rides the domain-keyed dir {{ search }} baselines) — \
             the read the app domain is refused on-device (Root Check, 2026-10-28: \
             \"Couldn't get enforcing status: Permission denied\")",
            want_label, want
        ));
    }
    if stage.includes_a11() {
        // Stage A.11's whole content, checked against STOCK:
        // untrusted_app's forward map in the patched policy
        // must be the stock map's attribute set plus exactly
        // the mlstrustedsubject bit — and the bit must be a
        // genuine gain (absent from the stock map), or the
        // stage would be a no-op wearing a costume.
        let s_types = sym_types(&sp)?;
        let ua = type_value(s_types, "untrusted_app")?;
        let mls = type_value(s_types, "mlstrustedsubject")?;
        let s_bits = sp.type_attr_map.maps[(ua - 1) as usize].bits();
        if s_bits.contains(&(mls - 1)) {
            return fail(
                "(b) stock untrusted_app already carries mlstrustedsubject; \
                 the Stage A.11 gain would be a no-op",
            );
        }
        let mut want = s_bits.clone();
        want.push(mls - 1);
        want.sort_unstable();
        let got = pp.type_attr_map.maps[(ua - 1) as usize].bits();
        if got != want {
            return fail(format!(
                "(b) type_attr_map[untrusted_app] gained {:?}, expected exactly the \
                 mlstrustedsubject bit {} on top of the stock set",
                got.iter().filter(|b| !s_bits.contains(b)).collect::<Vec<_>>(),
                mls - 1
            ));
        }
        lines.push(format!(
            "(b) PASS Stage A.11: type_attr_map[untrusted_app] (type {}) = stock attribute \
             set + mlstrustedsubject (bit {}) — the MLS half of Leg C; this stage adds \
             no avtab entries",
            ua,
            mls - 1
        ));
    }
    if stage.includes_a12() {
        // Stage A.12's whole content, checked directly:
        // the stock connectto constraint node's two NAMES
        // sets must lack the sovereignd bit (else the
        // stage is a no-op wearing a costume) and the
        // patched node's sets must both carry it. The
        // full confinement — nothing else in any
        // constraint tree moved — is checks (c) and (g).
        let s_sets = connectto_constraint_names_sets(&sp)?;
        if s_sets.len() != 2 {
            return fail(format!(
                "(b) stock connectto constraint node carries {} NAMES sets, \
                 expected exactly 2",
                s_sets.len()
            ));
        }
        for s in &s_sets {
            if s.contains(&(sovereignd - 1)) {
                return fail(
                    "(b) stock connectto NAMES set already carries sovereignd; \
                     the Stage A.12 gain would be a no-op",
                );
            }
        }
        let p_sets = connectto_constraint_names_sets(&pp)?;
        if p_sets.len() != 2 {
            return fail(format!(
                "(b) patched connectto constraint node carries {} NAMES sets, \
                 expected exactly 2",
                p_sets.len()
            ));
        }
        for s in &p_sets {
            if !s.contains(&(sovereignd - 1)) {
                return fail("(b) patched connectto NAMES set lacks the sovereignd bit");
            }
        }
        lines.push(format!(
            "(b) PASS Stage A.12: unix_stream_socket connectto constraint NAMES sets \
             ({} types each in stock) both gain sovereignd (bit {}) — the daemon joins \
             the constraint's frozen trusted-peer expansion; this stage adds no avtab \
             entries and no further attribute-map edits",
            s_sets[0].len(),
            sovereignd - 1
        ));
    }
    {
        // Every §6 entry must be present in the patched avtab,
        // rebuilt from the specs against the PATCHED tables (an
        // independent resolution from the one that mutated).
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let resolve = |n: &str| type_value(types, n);
        let mut expected: Vec<AvtabEntry> = Vec::new();
        let mut all_specs = allow_specs();
        if stage.includes_a1() {
            all_specs.extend(a1_allow_specs());
        }
        if stage.includes_a2() {
            all_specs.extend(a2_allow_specs());
        }
        if stage.includes_a3() {
            all_specs.extend(a3_allow_specs());
        }
        if stage.includes_a4() {
            all_specs.extend(a4_allow_specs());
        }
        if stage.includes_a5() {
            all_specs.extend(a5_allow_specs());
        }
        if stage.includes_a6() {
            all_specs.extend(a6_allow_specs());
        }
        if stage.includes_a7() {
            all_specs.extend(a7_allow_specs());
        }
        if stage.includes_a8() {
            all_specs.extend(a8_allow_specs());
        }
        if stage.includes_a9() {
            all_specs.extend(a9_allow_specs());
        }
        if stage.includes_a10() {
            all_specs.extend(a10_allow_specs());
        }
        if stage.includes_a13() {
            all_specs.extend(a13_allow_specs());
        }
        if stage.includes_a14() {
            all_specs.extend(a14_allow_specs());
        }
        if stage.includes_a15() {
            all_specs.extend(a15_allow_specs());
        }
        if stage.includes_a17() {
            all_specs.extend(a17_allow_specs());
        }
        if stage.includes_a18() {
            all_specs.extend(a18_allow_specs());
        }
        if stage.includes_a19() {
            all_specs.extend(a19_allow_specs());
        }
        if stage.includes_a20() {
            all_specs.extend(a20_allow_specs());
        }
        if stage.includes_a21() {
            all_specs.extend(a21_allow_specs());
        }
        if stage.includes_a22() {
            all_specs.extend(a22_allow_specs());
        }
        if stage.includes_a23() {
            all_specs.extend(a23_allow_specs());
        }
        if stage.includes_a24() {
            all_specs.extend(a24_allow_specs());
        }
        if stage.includes_a25() {
            all_specs.extend(a25_allow_specs());
        }
        if stage.includes_a26() {
            all_specs.extend(a26_allow_specs());
        }
        if stage.includes_a27() {
            all_specs.extend(a27_allow_specs());
        }
        if stage.includes_a28() {
            all_specs.extend(a28_allow_specs());
        }
        if stage.includes_a29() {
            all_specs.extend(a29_allow_specs());
        }
        if stage.includes_a30() {
            all_specs.extend(a30_allow_specs());
        }
        if stage.includes_a31() {
            all_specs.extend(a31_allow_specs());
        }
        if stage.includes_a32() {
            all_specs.extend(a32_allow_specs());
        }
        if stage.includes_a33() {
            all_specs.extend(a33_allow_specs());
        }
        if stage.includes_a34() {
            all_specs.extend(a34_allow_specs());
        }
        if stage.includes_a35() {
            all_specs.extend(a35_allow_specs());
        }
        if stage.includes_a36() {
            all_specs.extend(a36_allow_specs());
        }
        if stage.includes_a37() {
            all_specs.extend(a37_allow_specs());
        }
        for spec in all_specs.iter() {
            expected.push(AvtabEntry {
                source_type: resolve(spec.source)? as u16,
                target_type: resolve(spec.target)? as u16,
                target_class: class_value(classes, spec.class)? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(classes, commons, spec.class, spec.perms)?),
            });
        }
        for spec in trans_specs() {
            expected.push(AvtabEntry {
                source_type: resolve(spec.source)? as u16,
                target_type: resolve(spec.target)? as u16,
                target_class: class_value(classes, spec.class)? as u16,
                specified: AVTAB_TRANSITION,
                datum: AvtabDatum::Data(resolve(spec.new_type)?),
            });
        }
        // Fold the spec-level list through the same
        // merge-on-collision insertion the patcher performs: the
        // A.1 noatsecure spec lands IN the §6 (init, sovereignd,
        // process) datum, so presence is checked against the folded
        // (binary-level) entries, and the fold's length is the net
        // avtab growth the confinement diff must account for.
        let mut folded: Vec<AvtabEntry> = Vec::new();
        for e in expected.iter().cloned() {
            avtab_insert_merging(&mut folded, e)?;
        }
        added_entries = folded.len();
        let expected = folded;
        for e in &expected {
            if !pp.avtab.entries.contains(e) {
                return fail(format!("(b) expected avtab entry missing: {:?}", e));
            }
        }
        let decoded = describe_entries(&pp, &expected)?;
        lines.push(format!(
            "(b) PASS all {} {} avtab entries present in the patched policy:",
            expected.len(),
            stage.specs_label()
        ));
        for d in &decoded {
            lines.push(format!("      {}", d));
        }
    }

    // (c) confinement diff.
    {
        if sp.header != pp.header || sp.policycaps != pp.policycaps || sp.permissive != pp.permissive {
            return fail("(c) header/policycaps/permissive changed");
        }
        for idx in 0..sp.symtabs.len() {
            let (a, b) = (&sp.symtabs[idx], &pp.symtabs[idx]);
            match idx {
                SYM_TYPES => {
                    if b.nprim != Some(s_nprim + n_new_types) || b.nel != Some(s_nel + n_new_types) {
                        return fail(format!(
                            "(c) SYM_TYPES header counts are not stock + {}",
                            n_new_types
                        ));
                    }
                    let (st, pt) = (sym_types(&sp)?, sym_types(&pp)?);
                    if pt.len() != st.len() + n_new_types as usize || pt[..st.len()] != st[..] {
                        return fail("(c) SYM_TYPES body is not the stock body plus the stage appends");
                    }
                    let d1 = &pt[st.len()];
                    let d2 = &pt[st.len() + 1];
                    if d1.name_str() != "sovereignd"
                        || d1.value != sovereignd
                        || d1.properties != TYPEDATUM_PROPERTY_PRIMARY
                        || d1.bounds != 0
                        || d2.name_str() != "sovereignd_exec"
                        || d2.value != sovereignd_exec
                        || d2.properties != TYPEDATUM_PROPERTY_PRIMARY
                        || d2.bounds != 0
                    {
                        return fail("(c) appended type datums differ from the §6 expectation");
                    }
                    if stage.includes_a13() {
                        let d3 = &pt[st.len() + 2];
                        if d3.name_str() != "sovereignd_shim_exec"
                            || d3.value != sovereignd_shim_exec
                            || d3.properties != TYPEDATUM_PROPERTY_PRIMARY
                            || d3.bounds != 0
                        {
                            return fail("(c) appended sovereignd_shim_exec datum differs from the Stage A.13 expectation");
                        }
                    }
                }
                SYM_ROLES => {
                    if a.nprim != b.nprim || a.nel != b.nel {
                        return fail("(c) SYM_ROLES header counts changed");
                    }
                    let (sr, pr) = match (&a.body, &b.body) {
                        (SymtabBody::Role(x), SymtabBody::Role(y)) => (x, y),
                        _ => return fail("(c) SYM_ROLES body shape changed"),
                    };
                    if sr.len() != pr.len() {
                        return fail("(c) SYM_ROLES datum count changed");
                    }
                    for (x, y) in sr.iter().zip(pr.iter()) {
                        if x.name_str() != "r" {
                            if x != y {
                                return fail(format!("(c) role {} changed", x.name_str()));
                            }
                            continue;
                        }
                        if x.value != y.value || x.bounds != y.bounds || x.name != y.name
                            || x.dominates != y.dominates
                        {
                            return fail("(c) role r changed outside its types ebitmap");
                        }
                        let (xb, yb) = (x.types.bits(), y.types.bits());
                        let added: Vec<u32> =
                            yb.iter().filter(|b| !xb.contains(b)).cloned().collect();
                        let removed: Vec<u32> =
                            xb.iter().filter(|b| !yb.contains(b)).cloned().collect();
                        if added != vec![sovereignd - 1] || !removed.is_empty() {
                            return fail(format!(
                                "(c) role r types diff is +{:?} -{:?}, expected +[{}] only",
                                added,
                                removed,
                                sovereignd - 1
                            ));
                        }
                    }
                }
                SYM_CLASSES if stage.includes_a12() => {
                    // Stage A.12's one in-place exception
                    // lives inside this table: the
                    // unix_stream_socket class datum's
                    // connectto constraint. The predicate
                    // pins every other class, and every
                    // other part of that class, to stock.
                    if a.nprim != b.nprim || a.nel != b.nel {
                        return fail("(c) SYM_CLASSES header counts changed");
                    }
                    let (sc, pc) = match (&a.body, &b.body) {
                        (SymtabBody::Class(x), SymtabBody::Class(y)) => (x, y),
                        _ => return fail("(c) SYM_CLASSES body shape changed"),
                    };
                    if let Err(e) = check_a12_classes_delta(sc, pc, sovereignd) {
                        return fail(format!("(c) {}", e));
                    }
                }
                _ => {
                    if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                        return fail(format!("(c) symbol table {} changed", a.name));
                    }
                }
            }
        }
        lines.push(format!(
            "(c) PASS symbol tables: only SYM_TYPES (+{} datums, counts {}/{} -> {}/{}) \
             and role r's types ebitmap (+sovereignd bit){} differ",
            n_new_types, s_nprim, s_nel, s_nprim + n_new_types, s_nel + n_new_types,
            if stage.includes_a12() {
                " and the unix_stream_socket connectto constraint (Stage A.12)"
            } else {
                ""
            }
        ));

        if pp.avtab.nel != sp.avtab.nel + added_entries as u32
            || pp.avtab.entries.len() != sp.avtab.entries.len() + added_entries
            || pp.avtab.entries[..sp.avtab.entries.len()] != sp.avtab.entries[..]
        {
            return fail(format!(
                "(c) avtab is not the stock avtab plus {} appended entries",
                added_entries
            ));
        }
        if sp.cond_list != pp.cond_list
            || sp.role_trans != pp.role_trans
            || sp.role_allow != pp.role_allow
            || sp.filename_trans != pp.filename_trans
            || sp.ocontexts != pp.ocontexts
            || sp.genfs != pp.genfs
            || sp.range_trans != pp.range_trans
        {
            return fail("(c) a post-avtab region changed");
        }
        if pp.type_attr_map.maps.len() != sp.type_attr_map.maps.len() + n_new_types as usize {
            return fail("(c) type_attr_map is not the stock maps plus the stage appends");
        }
        // Prefix maps must be stock-identical — with ONE
        // exception at Stage A.11: the untrusted_app map,
        // whose exact patched content check (b) already
        // pinned (stock set + the mlstrustedsubject bit).
        let ua_idx = if stage.includes_a11() {
            Some((type_value(sym_types(&sp)?, "untrusted_app")? - 1) as usize)
        } else {
            None
        };
        for (i, (a, b)) in sp
            .type_attr_map
            .maps
            .iter()
            .zip(pp.type_attr_map.maps.iter())
            .enumerate()
        {
            if Some(i) == ua_idx {
                continue;
            }
            if a != b {
                return fail(format!(
                    "(c) type_attr_map entry {} changed (only the two appends{} may differ)",
                    i,
                    if stage.includes_a11() {
                        " and the Stage A.11 untrusted_app map"
                    } else {
                        ""
                    }
                ));
            }
        }
        lines.push(format!(
            "(c) PASS avtab = stock + {} appends; cond/role/filename/ocon/genfs/range regions \
             identical; type_attr_map = stock maps untouched + {} appends{}{}",
            added_entries,
            n_new_types,
            if stage.includes_a11() {
                ", plus the Stage A.11 in-place untrusted_app map edit"
            } else {
                ""
            },
            if stage.includes_a12() {
                ", plus the Stage A.12 in-place connectto constraint edit"
            } else {
                ""
            }
        ));

        // Byte-delta accounting: every differing region, sized.
        use crate::Writer;
        let mut w = Writer::new();
        let pt = sym_types(&pp)?;
        for d in pt[pt.len() - n_new_types as usize..].iter() {
            d.write(&mut w);
        }
        let types_growth = w.len();
        let avtab_growth = added_entries * 12; // 4 x u16 key + u32 datum per entry
        let mut w2 = Writer::new();
        for mp in pp.type_attr_map.maps[pp.type_attr_map.maps.len() - n_new_types as usize..].iter() {
            mp.write(&mut w2);
        }
        let tam_growth = {
            let mut g = w2.len();
            if stage.includes_a11() {
                // The in-place untrusted_app map edit can
                // also grow the region (a gained ebitmap
                // node serializes to 12 bytes); setting a
                // bit never shrinks a map.
                let idx = (type_value(sym_types(&sp)?, "untrusted_app")? - 1) as usize;
                let mut wa = Writer::new();
                sp.type_attr_map.maps[idx].write(&mut wa);
                let mut wb = Writer::new();
                pp.type_attr_map.maps[idx].write(&mut wb);
                g += wb.len() - wa.len();
            }
            g
        };
        let cons_growth = if stage.includes_a12() {
            // The in-place connectto constraint edit can
            // also grow the file (a gained ebitmap node
            // serializes to 12 bytes, per NAMES set);
            // setting a bit never shrinks a datum.
            let sx = sym_classes(&sp)?
                .iter()
                .find(|c| c.name_str() == "unix_stream_socket")
                .ok_or("(c) stock class unix_stream_socket missing")?;
            let px = sym_classes(&pp)?
                .iter()
                .find(|c| c.name_str() == "unix_stream_socket")
                .ok_or("(c) patched class unix_stream_socket missing")?;
            let mut wa = Writer::new();
            sx.write(&mut wa);
            let mut wb = Writer::new();
            px.write(&mut wb);
            wb.len() - wa.len()
        } else {
            0
        };
        let delta = patched.len() as i64 - stock.len() as i64;
        if delta != (types_growth + avtab_growth + tam_growth + cons_growth) as i64 {
            return fail(format!(
                "(c) size delta {} does not equal the accounted growth {} (types {} + avtab {} + type_attr_map {} + constraints {}; role r bit was in-place)",
                delta,
                types_growth + avtab_growth + tam_growth + cons_growth,
                types_growth,
                avtab_growth,
                tam_growth,
                cons_growth
            ));
        }
        lines.push(format!(
            "(c) PASS size delta +{} bytes = SYM_TYPES +{} (datums at stock offset 50623+, \
             shifting later regions), avtab +{} (appended at stock end-of-avtab 966179), \
             type_attr_map +{} (appended at EOF){}; role r bit in-place (+0)",
            delta,
            types_growth,
            avtab_growth,
            tam_growth,
            if stage.includes_a12() {
                format!(
                    ", constraints +{} (in-place unix_stream_socket datum growth)",
                    cons_growth
                )
            } else {
                String::new()
            }
        ));
    }

    // (d) neverallow spot-check: Stage B territory stays untouched.
    // Stage A.33 is the one sanctioned exception: it appends
    // exactly one security-class entry - { compute_av } on
    // (sovereignd, kernel, security), the request authorization
    // the audit named - which is not a Stage B power (the
    // load_policy / read_policy / setenforce scan below stays
    // absolute at every stage).
    {
        let classes = sym_classes(&pp)?;
        let sec = class_value(classes, "security")?;
        let count_in = |p: &PolicyPrefix| {
            p.avtab
                .entries
                .iter()
                .filter(|e| e.target_class as u32 == sec)
                .count()
        };
        let want_sec = count_in(&sp) + if stage.includes_a33() { 1 } else { 0 };
        if want_sec != count_in(&pp) {
            return fail("(d) the set of security-class avtab entries changed");
        }
        for e in &sp.avtab.entries {
            if e.target_class as u32 == sec
                && pp
                    .avtab
                    .entries
                    .iter()
                    .filter(|x| *x == e)
                    .count()
                    != sp.avtab.entries.iter().filter(|x| *x == e).count()
            {
                return fail("(d) a security-class avtab entry changed multiplicity");
            }
        }
        // None of the appended entries (the avtab tail) touches the
        // security class or decodes to a Stage B permission - with
        // the single Stage A.33 exception, matched exactly.
        let types_d = sym_types(&pp)?;
        let sov_d = type_value(types_d, "sovereignd")? as u16;
        let kern_d = type_value(types_d, "kernel")? as u16;
        let cav_d = perm_mask(classes, sym_commons(&pp)?, "security", &["compute_av"])?;
        let mut a33_seen = 0usize;
        let added = &pp.avtab.entries[sp.avtab.entries.len()..];
        for e in added {
            if e.target_class as u32 == sec {
                let is_a33 = stage.includes_a33()
                    && e.source_type == sov_d
                    && e.target_type == kern_d
                    && e.specified == AVTAB_ALLOWED
                    && matches!(e.datum, AvtabDatum::Data(m) if m == cav_d);
                if is_a33 {
                    a33_seen += 1;
                    if a33_seen > 1 {
                        return fail("(d) more than one appended Stage A.33 security entry");
                    }
                } else {
                    return fail("(d) an appended entry targets the security class");
                }
            }
            if e.specified == AVTAB_ALLOWED {
                if let AvtabDatum::Data(mask) = e.datum {
                    let cls = class_name(classes, e.target_class as u32);
                    for perm in decode_mask(classes, sym_commons(&pp)?, &cls, mask) {
                        if ["load_policy", "read_policy", "setenforce"].contains(&perm.as_str()) {
                            return fail(format!("(d) appended entry grants {}", perm));
                        }
                    }
                }
            }
        }
        if stage.includes_a33() && a33_seen != 1 {
            return fail("(d) the Stage A.33 security entry is missing from the appended tail");
        }
        if stage.includes_a33() {
            lines.push(
                "(d) PASS neverallow spot-check: security-class entries identical to stock \
                 plus Stage A.33's single sanctioned { compute_av } grant on \
                 (sovereignd, kernel, security); no appended rule grants load_policy, \
                 read_policy or setenforce (Leg 0 absent, as specified)"
                    .to_string(),
            );
        } else {
            lines.push(
                "(d) PASS neverallow spot-check: security-class entries identical to stock; \
                 no appended rule touches kernel:security, load_policy, read_policy or setenforce \
                 (Leg 0 absent, as specified)"
                    .to_string(),
            );
        }
    }

    // (e) existing-content preservation (multiset inclusion).
    {
        use std::collections::HashMap;
        let mut counts: HashMap<String, usize> = HashMap::new();
        for e in &pp.avtab.entries {
            *counts.entry(format!("{:?}", e)).or_default() += 1;
        }
        for e in &sp.avtab.entries {
            let k = format!("{:?}", e);
            match counts.get_mut(&k) {
                Some(n) if *n > 0 => *n -= 1,
                _ => return fail("(e) a stock avtab entry is missing from the patched policy"),
            }
        }
        let (st, pt) = (sym_types(&sp)?, sym_types(&pp)?);
        for t in st {
            if !pt.contains(t) {
                return fail(format!("(e) stock type {:?} missing from patched", t.name_str()));
            }
        }
        lines.push(format!(
            "(e) PASS preservation: all {} stock avtab entries and all {} stock type datums \
             present unchanged in the patched policy (multiset inclusion); all other regions \
             proven value-equal in (c), so every stock context is preserved",
            sp.avtab.entries.len(),
            st.len()
        ));
    }

    // (f) duplicate-key gate: a fresh parse of the written bytes
    // must find zero duplicate avtab keys under the kernel's
    // criterion — a policy carrying one is rejected whole at load
    // (the attempt-16 failure this gate now stands against).
    assert_no_duplicate_avtab_keys(patched).map_err(|e| format!("(f) {}", e))?;
    lines.push(format!(
        "(f) PASS duplicate-key gate: fresh parse of the written bytes finds zero \
         duplicate avtab keys among {} entries (kernel avtab_insert criterion; \
         xperms identity includes subtype + driver)",
        pp.avtab.entries.len()
    ));

    // (g) Stage A.12 confinement against the in-memory
    // Stage A.11 policy: A.12 must be A.11 plus exactly
    // the connectto constraint edit — header, avtab,
    // type-attribute maps, symbol tables, and every
    // post-avtab region identical, and every constraint
    // tree identical except the one node's two NAMES
    // sets, each exactly the A.11 set plus the
    // sovereignd bit.
    if stage == Stage::A12 {
        let mut a11 = parse_prefix(stock)?;
        apply_stage(&mut a11, Stage::A11)?;
        if a11.header != pp.header
            || a11.policycaps != pp.policycaps
            || a11.permissive != pp.permissive
        {
            return fail("(g) header/policycaps/permissive differ from Stage A.11");
        }
        if a11.avtab.nel != pp.avtab.nel || a11.avtab.entries != pp.avtab.entries {
            return fail("(g) avtab differs from Stage A.11");
        }
        if a11.type_attr_map != pp.type_attr_map {
            return fail("(g) type_attr_map differs from Stage A.11");
        }
        for idx in 0..a11.symtabs.len() {
            let (a, b) = (&a11.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel {
                return fail(format!(
                    "(g) symbol table {} header counts differ from Stage A.11",
                    a.name
                ));
            }
            if idx == SYM_CLASSES {
                let (ac, pc) = match (&a.body, &b.body) {
                    (SymtabBody::Class(x), SymtabBody::Class(y)) => (x, y),
                    _ => return fail("(g) SYM_CLASSES body shape changed"),
                };
                if let Err(e) = check_a12_classes_delta(ac, pc, sovereignd) {
                    return fail(format!("(g) {}", e));
                }
            } else if a.body != b.body {
                return fail(format!(
                    "(g) symbol table {} differs from Stage A.11",
                    a.name
                ));
            }
        }
        if a11.cond_list != pp.cond_list
            || a11.role_trans != pp.role_trans
            || a11.role_allow != pp.role_allow
            || a11.filename_trans != pp.filename_trans
            || a11.ocontexts != pp.ocontexts
            || a11.genfs != pp.genfs
            || a11.range_trans != pp.range_trans
        {
            return fail("(g) a post-avtab region differs from Stage A.11");
        }
        lines.push(
            "(g) PASS Stage A.12 vs Stage A.11: avtab, type_attr_map, symbol tables and \
             post-avtab regions identical; every constraint tree identical except the \
             unix_stream_socket connectto node's two NAMES sets, each exactly the \
             Stage A.11 set plus the sovereignd bit"
                .to_string(),
        );
    }

    // (h) Stage A.14 confinement against the in-memory
    // Stage A.13 policy: A.14 must be A.13 plus exactly
    // one widened datum — the (appdomain,
    // sovereignd_shim_exec, file) entry gaining exactly
    // { read open } — with header, symbol tables,
    // type-attribute maps, the avtab's length and every
    // other entry, and every post-avtab region identical.
    if stage == Stage::A14 {
        let mut a13 = parse_prefix(stock)?;
        apply_stage(&mut a13, Stage::A13)?;
        if a13.header != pp.header
            || a13.policycaps != pp.policycaps
            || a13.permissive != pp.permissive
        {
            return fail("(h) header/policycaps/permissive differ from Stage A.13");
        }
        if a13.avtab.nel != pp.avtab.nel
            || a13.avtab.entries.len() != pp.avtab.entries.len()
        {
            return fail(
                "(h) avtab length differs from Stage A.13 (A.14 must merge, never append)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let appdomain = type_value(types, "appdomain")?;
        let shim = type_value(types, "sovereignd_shim_exec")?;
        let file_cls = class_value(classes, "file")?;
        let widen = perm_mask(classes, commons, "file", &["read", "open"])?;
        let mut diffs = 0usize;
        for (x, y) in a13.avtab.entries.iter().zip(pp.avtab.entries.iter()) {
            if x == y {
                continue;
            }
            diffs += 1;
            if avtab_identity(x) != avtab_identity(y)
                || x.source_type as u32 != appdomain
                || x.target_type as u32 != shim
                || x.target_class as u32 != file_cls
                || x.specified != AVTAB_ALLOWED
            {
                return fail(
                    "(h) an avtab entry other than the appdomain shim rule differs                      from Stage A.13",
                );
            }
            match (&x.datum, &y.datum) {
                (AvtabDatum::Data(a), AvtabDatum::Data(b)) => {
                    if a & widen != 0 {
                        return fail(
                            "(h) Stage A.13's shim datum already carries read/open;                              the Stage A.14 gain would be a no-op",
                        );
                    }
                    if *b != (*a | widen) {
                        return fail(format!(
                            "(h) shim datum widened {:#010x} -> {:#010x}, expected                              exactly +{{ read open }} ({:#010x})",
                            a, b, widen
                        ));
                    }
                }
                _ => {
                    return fail("(h) the differing avtab entry is not a permission datum")
                }
            }
        }
        if diffs != 1 {
            return fail(format!(
                "(h) {} avtab entries differ from Stage A.13, expected exactly 1",
                diffs
            ));
        }
        if a13.type_attr_map != pp.type_attr_map {
            return fail("(h) type_attr_map differs from Stage A.13");
        }
        for idx in 0..a13.symtabs.len() {
            let (a, b) = (&a13.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(h) symbol table {} differs from Stage A.13",
                    a.name
                ));
            }
        }
        if a13.cond_list != pp.cond_list
            || a13.role_trans != pp.role_trans
            || a13.role_allow != pp.role_allow
            || a13.filename_trans != pp.filename_trans
            || a13.ocontexts != pp.ocontexts
            || a13.genfs != pp.genfs
            || a13.range_trans != pp.range_trans
        {
            return fail("(h) a post-avtab region differs from Stage A.13");
        }
        lines.push(
            "(h) PASS Stage A.14 vs Stage A.13: header, symbol tables, type_attr_map              and post-avtab regions identical; avtab identical except exactly one              entry — (appdomain, sovereignd_shim_exec, file) — whose datum gains              exactly { read open } and nothing else (a merge: entry count unchanged)"
                .to_string(),
        );
    }

    // (i) Stage A.15 confinement against the in-memory
    // Stage A.14 policy: A.15 must be A.14 plus exactly
    // one widened datum — the (appdomain,
    // sovereignd_shim_exec, file) entry gaining exactly
    // { map } — with header, symbol tables,
    // type-attribute maps, the avtab's length and every
    // other entry, and every post-avtab region identical.
    if stage == Stage::A15 {
        let mut a14 = parse_prefix(stock)?;
        apply_stage(&mut a14, Stage::A14)?;
        if a14.header != pp.header
            || a14.policycaps != pp.policycaps
            || a14.permissive != pp.permissive
        {
            return fail("(i) header/policycaps/permissive differ from Stage A.14");
        }
        if a14.avtab.nel != pp.avtab.nel
            || a14.avtab.entries.len() != pp.avtab.entries.len()
        {
            return fail(
                "(i) avtab length differs from Stage A.14 (A.15 must merge, never append)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let appdomain = type_value(types, "appdomain")?;
        let shim = type_value(types, "sovereignd_shim_exec")?;
        let file_cls = class_value(classes, "file")?;
        let widen = perm_mask(classes, commons, "file", &["map"])?;
        let mut diffs = 0usize;
        for (x, y) in a14.avtab.entries.iter().zip(pp.avtab.entries.iter()) {
            if x == y {
                continue;
            }
            diffs += 1;
            if avtab_identity(x) != avtab_identity(y)
                || x.source_type as u32 != appdomain
                || x.target_type as u32 != shim
                || x.target_class as u32 != file_cls
                || x.specified != AVTAB_ALLOWED
            {
                return fail(
                    "(i) an avtab entry other than the appdomain shim rule differs from Stage A.14",
                );
            }
            match (&x.datum, &y.datum) {
                (AvtabDatum::Data(a), AvtabDatum::Data(b)) => {
                    if a & widen != 0 {
                        return fail(
                            "(i) Stage A.14's shim datum already carries map; the Stage A.15 gain would be a no-op",
                        );
                    }
                    if *b != (*a | widen) {
                        return fail(format!(
                            "(i) shim datum widened {:#010x} -> {:#010x}, expected exactly +{{ map }} ({:#010x})",
                            a, b, widen
                        ));
                    }
                }
                _ => {
                    return fail("(i) the differing avtab entry is not a permission datum")
                }
            }
        }
        if diffs != 1 {
            return fail(format!(
                "(i) {} avtab entries differ from Stage A.14, expected exactly 1",
                diffs
            ));
        }
        if a14.type_attr_map != pp.type_attr_map {
            return fail("(i) type_attr_map differs from Stage A.14");
        }
        for idx in 0..a14.symtabs.len() {
            let (a, b) = (&a14.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(i) symbol table {} differs from Stage A.14",
                    a.name
                ));
            }
        }
        if a14.cond_list != pp.cond_list
            || a14.role_trans != pp.role_trans
            || a14.role_allow != pp.role_allow
            || a14.filename_trans != pp.filename_trans
            || a14.ocontexts != pp.ocontexts
            || a14.genfs != pp.genfs
            || a14.range_trans != pp.range_trans
        {
            return fail("(i) a post-avtab region differs from Stage A.14");
        }
        lines.push(
            "(i) PASS Stage A.15 vs Stage A.14: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except exactly one entry — (appdomain, sovereignd_shim_exec, file) — whose datum gains exactly { map } and nothing else (a merge: entry count unchanged)"
                .to_string(),
        );
    }

    // (j) Stage A.17 confinement against the in-memory
    // Stage A.15 policy: A.17 must be A.15 plus exactly
    // one INSERTED avtab entry — (sovereignd,
    // selinuxfs, file) carrying { getattr read open }
    // — with header, symbol tables, type-attribute
    // maps, every earlier avtab entry, and every
    // post-avtab region identical.
    if stage == Stage::A17 {
        let mut a15 = parse_prefix(stock)?;
        apply_stage(&mut a15, Stage::A15)?;
        if a15.header != pp.header
            || a15.policycaps != pp.policycaps
            || a15.permissive != pp.permissive
        {
            return fail("(j) header/policycaps/permissive differ from Stage A.15");
        }
        if pp.avtab.entries.len() != a15.avtab.entries.len() + 1
            || pp.avtab.nel != a15.avtab.nel + 1
        {
            return fail(
                "(j) avtab length differs from Stage A.15 (A.17 must add exactly one entry)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entry = AvtabEntry {
            source_type: type_value(types, "sovereignd")? as u16,
            target_type: type_value(types, "selinuxfs")? as u16,
            target_class: class_value(classes, "file")? as u16,
            specified: AVTAB_ALLOWED,
            datum: AvtabDatum::Data(perm_mask(
                classes,
                commons,
                "file",
                &["getattr", "read", "open"],
            )?),
        };
        // The avtab's appended block is key-ordered, so
        // the new entry lands among A.15's tail entries
        // rather than strictly last: pin A.17 as A.15
        // with exactly this one entry inserted, every
        // other entry identical and in identical order.
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        match stripped.iter().position(|e| *e == want_entry) {
            Some(pos) => {
                stripped.remove(pos);
            }
            None => {
                return fail(
                    "(j) the (sovereignd, selinuxfs, file) { getattr read open } entry is missing",
                )
            }
        }
        if stripped != a15.avtab.entries {
            return fail(
                "(j) removing the A.17 entry does not reproduce the Stage A.15 avtab exactly",
            );
        }
        if a15.type_attr_map != pp.type_attr_map {
            return fail("(j) type_attr_map differs from Stage A.15");
        }
        for idx in 0..a15.symtabs.len() {
            let (a, b) = (&a15.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(j) symbol table {} differs from Stage A.15",
                    a.name
                ));
            }
        }
        if a15.cond_list != pp.cond_list
            || a15.role_trans != pp.role_trans
            || a15.role_allow != pp.role_allow
            || a15.filename_trans != pp.filename_trans
            || a15.ocontexts != pp.ocontexts
            || a15.genfs != pp.genfs
            || a15.range_trans != pp.range_trans
        {
            return fail("(j) a post-avtab region differs from Stage A.15");
        }
        lines.push(
            "(j) PASS Stage A.17 vs Stage A.15: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly one inserted entry — (sovereignd, selinuxfs, file) { getattr read open } — and nothing else"
                .to_string(),
        );
    }

    // (k) Stage A.18 confinement against the in-memory
    // Stage A.17 policy: A.18 must be A.17 plus exactly
    // two INSERTED avtab entries — (sovereignd,
    // system_file, file) carrying { getattr read open
    // execute execute_no_trans } and (sovereignd,
    // zygote_exec, file) carrying { getattr read open
    // execute execute_no_trans map } — with header,
    // symbol tables, type-attribute maps, every
    // earlier avtab entry, and every post-avtab region
    // identical.
    if stage == Stage::A18 {
        let mut a17 = parse_prefix(stock)?;
        apply_stage(&mut a17, Stage::A17)?;
        if a17.header != pp.header
            || a17.policycaps != pp.policycaps
            || a17.permissive != pp.permissive
        {
            return fail("(k) header/policycaps/permissive differ from Stage A.17");
        }
        if pp.avtab.entries.len() != a17.avtab.entries.len() + 2
            || pp.avtab.nel != a17.avtab.nel + 2
        {
            return fail(
                "(k) avtab length differs from Stage A.17 (A.18 must add exactly two entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entries = [
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "system_file")? as u16,
                target_class: class_value(classes, "file")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "file",
                    &["getattr", "read", "open", "execute", "execute_no_trans"],
                )?),
            },
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "zygote_exec")? as u16,
                target_class: class_value(classes, "file")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "file",
                    &["getattr", "read", "open", "execute", "execute_no_trans", "map"],
                )?),
            },
        ];
        // The avtab's appended block is key-ordered, so
        // the new entries land among A.17's tail entries
        // rather than strictly last: pin A.18 as A.17
        // with exactly these two entries inserted,
        // every other entry identical and in identical
        // order.
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in want_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail(
                        "(k) an A.18 entry — (sovereignd, system_file, file) { getattr read open execute execute_no_trans } or (sovereignd, zygote_exec, file) { getattr read open execute execute_no_trans map } — is missing",
                    )
                }
            }
        }
        if stripped != a17.avtab.entries {
            return fail(
                "(k) removing the A.18 entries does not reproduce the Stage A.17 avtab exactly",
            );
        }
        if a17.type_attr_map != pp.type_attr_map {
            return fail("(k) type_attr_map differs from Stage A.17");
        }
        for idx in 0..a17.symtabs.len() {
            let (a, b) = (&a17.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(k) symbol table {} differs from Stage A.17",
                    a.name
                ));
            }
        }
        if a17.cond_list != pp.cond_list
            || a17.role_trans != pp.role_trans
            || a17.role_allow != pp.role_allow
            || a17.filename_trans != pp.filename_trans
            || a17.ocontexts != pp.ocontexts
            || a17.genfs != pp.genfs
            || a17.range_trans != pp.range_trans
        {
            return fail("(k) a post-avtab region differs from Stage A.17");
        }
        lines.push(
            "(k) PASS Stage A.18 vs Stage A.17: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly two inserted entries — (sovereignd, system_file, file) { getattr read open execute execute_no_trans } and (sovereignd, zygote_exec, file) { getattr read open execute execute_no_trans map } — and nothing else"
                .to_string(),
        );
    }

    // (l) Stage A.19 confinement against the in-memory
    // Stage A.18 policy: A.19 must be A.18 with exactly
    // one datum widened — (sovereignd, system_file,
    // file) gains { map } — plus exactly six INSERTED
    // avtab entries (binder { call transfer } in both
    // directions to system_server and servicemanager,
    // fd { use } on both peers), with header, symbol
    // tables, type-attribute maps, every other avtab
    // entry, and every post-avtab region identical.
    if stage == Stage::A19 {
        let mut a18 = parse_prefix(stock)?;
        apply_stage(&mut a18, Stage::A18)?;
        if a18.header != pp.header
            || a18.policycaps != pp.policycaps
            || a18.permissive != pp.permissive
        {
            return fail("(l) header/policycaps/permissive differ from Stage A.18");
        }
        if pp.avtab.entries.len() != a18.avtab.entries.len() + 6
            || pp.avtab.nel != a18.avtab.nel + 6
        {
            return fail(
                "(l) avtab length differs from Stage A.18 (A.19 must add exactly six entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let entry = |src: &str, tgt: &str, cls: &str, perms: &[&str]| -> PResult<AvtabEntry> {
            Ok(AvtabEntry {
                source_type: type_value(types, src)? as u16,
                target_type: type_value(types, tgt)? as u16,
                target_class: class_value(classes, cls)? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(classes, commons, cls, perms)?),
            })
        };
        let new_entries = [
            entry("sovereignd", "system_server", "binder", &["call", "transfer"])?,
            entry("system_server", "sovereignd", "binder", &["call", "transfer"])?,
            entry("sovereignd", "servicemanager", "binder", &["call", "transfer"])?,
            entry("servicemanager", "sovereignd", "binder", &["call", "transfer"])?,
            entry("sovereignd", "system_server", "fd", &["use"])?,
            entry("sovereignd", "servicemanager", "fd", &["use"])?,
        ];
        let orig_sf = entry(
            "sovereignd",
            "system_file",
            "file",
            &["getattr", "read", "open", "execute", "execute_no_trans"],
        )?;
        let wide_sf = entry(
            "sovereignd",
            "system_file",
            "file",
            &["getattr", "read", "open", "execute", "execute_no_trans", "map"],
        )?;
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in new_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail("(l) an A.19 binder/fd entry is missing")
                }
            }
        }
        match stripped.iter().position(|e| *e == wide_sf) {
            Some(pos) => {
                stripped[pos] = orig_sf;
            }
            None => {
                return fail(
                    "(l) the widened (sovereignd, system_file, file) entry is missing",
                )
            }
        }
        if stripped != a18.avtab.entries {
            return fail(
                "(l) undoing the A.19 delta does not reproduce the Stage A.18 avtab exactly",
            );
        }
        if a18.type_attr_map != pp.type_attr_map {
            return fail("(l) type_attr_map differs from Stage A.18");
        }
        for idx in 0..a18.symtabs.len() {
            let (a, b) = (&a18.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(l) symbol table {} differs from Stage A.18",
                    a.name
                ));
            }
        }
        if a18.cond_list != pp.cond_list
            || a18.role_trans != pp.role_trans
            || a18.role_allow != pp.role_allow
            || a18.filename_trans != pp.filename_trans
            || a18.ocontexts != pp.ocontexts
            || a18.genfs != pp.genfs
            || a18.range_trans != pp.range_trans
        {
            return fail("(l) a post-avtab region differs from Stage A.18");
        }
        lines.push(
            "(l) PASS Stage A.19 vs Stage A.18: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except exactly one widened entry — (sovereignd, system_file, file) gains { map } — plus exactly six inserted entries — binder { call transfer } both directions to system_server and servicemanager, fd { use } on both peers — and nothing else"
                .to_string(),
        );
    }

    // (m) Stage A.20 confinement against the in-memory
    // Stage A.19 policy: A.20 must be A.19 plus exactly
    // one INSERTED avtab entry - (sovereignd,
    // binder_device, chr_file) carrying { ioctl read
    // write open map } - with header, symbol tables,
    // type-attribute maps, every earlier avtab entry,
    // and every post-avtab region identical.
    if stage == Stage::A20 {
        let mut a19 = parse_prefix(stock)?;
        apply_stage(&mut a19, Stage::A19)?;
        if a19.header != pp.header
            || a19.policycaps != pp.policycaps
            || a19.permissive != pp.permissive
        {
            return fail("(m) header/policycaps/permissive differ from Stage A.19");
        }
        if pp.avtab.entries.len() != a19.avtab.entries.len() + 1
            || pp.avtab.nel != a19.avtab.nel + 1
        {
            return fail(
                "(m) avtab length differs from Stage A.19 (A.20 must add exactly one entry)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entry = AvtabEntry {
            source_type: type_value(types, "sovereignd")? as u16,
            target_type: type_value(types, "binder_device")? as u16,
            target_class: class_value(classes, "chr_file")? as u16,
            specified: AVTAB_ALLOWED,
            datum: AvtabDatum::Data(perm_mask(
                classes,
                commons,
                "chr_file",
                &["ioctl", "read", "write", "open", "map"],
            )?),
        };
        // The avtab's appended block is key-ordered, so
        // the new entry lands among A.19's tail entries
        // rather than strictly last: pin A.20 as A.19
        // with exactly this one entry inserted, every
        // other entry identical and in identical order.
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        match stripped.iter().position(|e| *e == want_entry) {
            Some(pos) => {
                stripped.remove(pos);
            }
            None => {
                return fail(
                    "(m) the (sovereignd, binder_device, chr_file) { ioctl read write open map } entry is missing",
                )
            }
        }
        if stripped != a19.avtab.entries {
            return fail(
                "(m) removing the A.20 entry does not reproduce the Stage A.19 avtab exactly",
            );
        }
        if a19.type_attr_map != pp.type_attr_map {
            return fail("(m) type_attr_map differs from Stage A.19");
        }
        for idx in 0..a19.symtabs.len() {
            let (a, b) = (&a19.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(m) symbol table {} differs from Stage A.19",
                    a.name
                ));
            }
        }
        if a19.cond_list != pp.cond_list
            || a19.role_trans != pp.role_trans
            || a19.role_allow != pp.role_allow
            || a19.filename_trans != pp.filename_trans
            || a19.ocontexts != pp.ocontexts
            || a19.genfs != pp.genfs
            || a19.range_trans != pp.range_trans
        {
            return fail("(m) a post-avtab region differs from Stage A.19");
        }
        lines.push(
            "(m) PASS Stage A.20 vs Stage A.19: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly one inserted entry - (sovereignd, binder_device, chr_file) { ioctl read write open map } - and nothing else"
                .to_string(),
        );
    }

    // (n) Stage A.21 confinement against the in-memory
    // Stage A.20 policy: A.21 must be A.20 plus exactly
    // two INSERTED avtab entries - (sovereignd,
    // sovereignd, unix_dgram_socket) carrying { create }
    // and (sovereignd, servicemanager_prop, file)
    // carrying { getattr read open } - with header,
    // symbol tables, type-attribute maps, every earlier
    // avtab entry, and every post-avtab region
    // identical.
    if stage == Stage::A21 {
        let mut a20 = parse_prefix(stock)?;
        apply_stage(&mut a20, Stage::A20)?;
        if a20.header != pp.header
            || a20.policycaps != pp.policycaps
            || a20.permissive != pp.permissive
        {
            return fail("(n) header/policycaps/permissive differ from Stage A.20");
        }
        if pp.avtab.entries.len() != a20.avtab.entries.len() + 2
            || pp.avtab.nel != a20.avtab.nel + 2
        {
            return fail(
                "(n) avtab length differs from Stage A.20 (A.21 must add exactly two entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entries = [
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "sovereignd")? as u16,
                target_class: class_value(classes, "unix_dgram_socket")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "unix_dgram_socket",
                    &["create"],
                )?),
            },
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "servicemanager_prop")? as u16,
                target_class: class_value(classes, "file")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "file",
                    &["getattr", "read", "open"],
                )?),
            },
        ];
        // The avtab's appended block is key-ordered, so
        // the new entries land among A.20's tail entries
        // rather than strictly last: pin A.21 as A.20
        // with exactly these two entries inserted, every
        // other entry identical and in identical order.
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in want_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail(
                        "(n) a Stage A.21 entry is missing ((sovereignd, sovereignd, unix_dgram_socket) { create } or (sovereignd, servicemanager_prop, file) { getattr read open })",
                    )
                }
            }
        }
        if stripped != a20.avtab.entries {
            return fail(
                "(n) removing the A.21 entries does not reproduce the Stage A.20 avtab exactly",
            );
        }
        if a20.type_attr_map != pp.type_attr_map {
            return fail("(n) type_attr_map differs from Stage A.20");
        }
        for idx in 0..a20.symtabs.len() {
            let (a, b) = (&a20.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(n) symbol table {} differs from Stage A.20",
                    a.name
                ));
            }
        }
        if a20.cond_list != pp.cond_list
            || a20.role_trans != pp.role_trans
            || a20.role_allow != pp.role_allow
            || a20.filename_trans != pp.filename_trans
            || a20.ocontexts != pp.ocontexts
            || a20.genfs != pp.genfs
            || a20.range_trans != pp.range_trans
        {
            return fail("(n) a post-avtab region differs from Stage A.20");
        }
        lines.push(
            "(n) PASS Stage A.21 vs Stage A.20: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly two inserted entries - (sovereignd, sovereignd, unix_dgram_socket) { create } and (sovereignd, servicemanager_prop, file) { getattr read open } - and nothing else"
                .to_string(),
        );
    }

    // (o) Stage A.22 confinement against the in-memory
    // Stage A.21 policy: A.22 must be A.21 plus exactly
    // two INSERTED avtab entries - (sovereignd,
    // media_rw_data_file, file) carrying { getattr read
    // open } and (sovereignd, media_rw_data_file, dir)
    // carrying { search } - with header, symbol tables,
    // type-attribute maps, every earlier avtab entry,
    // and every post-avtab region identical.
    if stage == Stage::A22 {
        let mut a21 = parse_prefix(stock)?;
        apply_stage(&mut a21, Stage::A21)?;
        if a21.header != pp.header
            || a21.policycaps != pp.policycaps
            || a21.permissive != pp.permissive
        {
            return fail("(o) header/policycaps/permissive differ from Stage A.21");
        }
        if pp.avtab.entries.len() != a21.avtab.entries.len() + 2
            || pp.avtab.nel != a21.avtab.nel + 2
        {
            return fail(
                "(o) avtab length differs from Stage A.21 (A.22 must add exactly two entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entries = [
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "media_rw_data_file")? as u16,
                target_class: class_value(classes, "file")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "file",
                    &["getattr", "read", "open"],
                )?),
            },
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "media_rw_data_file")? as u16,
                target_class: class_value(classes, "dir")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "dir",
                    &["search"],
                )?),
            },
        ];
        // The avtab's appended block is key-ordered, so
        // the new entries land among A.21's tail entries
        // rather than strictly last: pin A.22 as A.21
        // with exactly these two entries inserted, every
        // other entry identical and in identical order.
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in want_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail(
                        "(o) a Stage A.22 entry is missing ((sovereignd, media_rw_data_file, file) { getattr read open } or (sovereignd, media_rw_data_file, dir) { search })",
                    )
                }
            }
        }
        if stripped != a21.avtab.entries {
            return fail(
                "(o) removing the A.22 entries does not reproduce the Stage A.21 avtab exactly",
            );
        }
        if a21.type_attr_map != pp.type_attr_map {
            return fail("(o) type_attr_map differs from Stage A.21");
        }
        for idx in 0..a21.symtabs.len() {
            let (a, b) = (&a21.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(o) symbol table {} differs from Stage A.21",
                    a.name
                ));
            }
        }
        if a21.cond_list != pp.cond_list
            || a21.role_trans != pp.role_trans
            || a21.role_allow != pp.role_allow
            || a21.filename_trans != pp.filename_trans
            || a21.ocontexts != pp.ocontexts
            || a21.genfs != pp.genfs
            || a21.range_trans != pp.range_trans
        {
            return fail("(o) a post-avtab region differs from Stage A.21");
        }
        lines.push(
            "(o) PASS Stage A.22 vs Stage A.21: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly two inserted entries - (sovereignd, media_rw_data_file, file) { getattr read open } and (sovereignd, media_rw_data_file, dir) { search } - and nothing else"
                .to_string(),
        );
    }

    if stage == Stage::A23 {
        let mut a22 = parse_prefix(stock)?;
        apply_stage(&mut a22, Stage::A22)?;
        if a22.header != pp.header
            || a22.policycaps != pp.policycaps
            || a22.permissive != pp.permissive
        {
            return fail("(p) header/policycaps/permissive differ from Stage A.22");
        }
        if pp.avtab.entries.len() != a22.avtab.entries.len() + 1
            || pp.avtab.nel != a22.avtab.nel + 1
        {
            return fail(
                "(p) avtab length differs from Stage A.22 (A.23 must add exactly one entry)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entries = [
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "media_userdir_file")? as u16,
                target_class: class_value(classes, "dir")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "dir",
                    &["search"],
                )?),
            },
        ];
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in want_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail(
                        "(p) the Stage A.23 entry is missing ((sovereignd, media_userdir_file, dir) { search })",
                    )
                }
            }
        }
        if stripped != a22.avtab.entries {
            return fail(
                "(p) removing the A.23 entry does not reproduce the Stage A.22 avtab exactly",
            );
        }
        if a22.type_attr_map != pp.type_attr_map {
            return fail("(p) type_attr_map differs from Stage A.22");
        }
        for idx in 0..a22.symtabs.len() {
            let (a, b) = (&a22.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(p) symbol table {} differs from Stage A.22",
                    a.name
                ));
            }
        }
        if a22.cond_list != pp.cond_list
            || a22.role_trans != pp.role_trans
            || a22.role_allow != pp.role_allow
            || a22.filename_trans != pp.filename_trans
            || a22.ocontexts != pp.ocontexts
            || a22.genfs != pp.genfs
            || a22.range_trans != pp.range_trans
        {
            return fail("(p) a post-avtab region differs from Stage A.22");
        }
        lines.push(
            "(p) PASS Stage A.23 vs Stage A.22: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly one inserted entry - (sovereignd, media_userdir_file, dir) { search } - and nothing else"
                .to_string(),
        );
    }

    // (q) Stage A.24 confinement against the in-memory
    // Stage A.23 policy: A.24 must be A.23 with exactly
    // three datums widened and nothing else -
    // (sovereignd, shell_data_file, file) gains { read },
    // (sovereignd, sovereignd, unix_dgram_socket) gains
    // { write connect }, and (sovereignd,
    // servicemanager_prop, file) gains { map } - with
    // header, symbol tables, type-attribute maps, the
    // avtab LENGTH, every other avtab entry, and every
    // post-avtab region identical.
    if stage == Stage::A24 {
        let mut a23 = parse_prefix(stock)?;
        apply_stage(&mut a23, Stage::A23)?;
        if a23.header != pp.header
            || a23.policycaps != pp.policycaps
            || a23.permissive != pp.permissive
        {
            return fail("(q) header/policycaps/permissive differ from Stage A.23");
        }
        if pp.avtab.entries.len() != a23.avtab.entries.len()
            || pp.avtab.nel != a23.avtab.nel
        {
            return fail(
                "(q) avtab length differs from Stage A.23 (A.24 must add exactly zero entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let entry = |src: &str, tgt: &str, cls: &str, perms: &[&str]| -> PResult<AvtabEntry> {
            Ok(AvtabEntry {
                source_type: type_value(types, src)? as u16,
                target_type: type_value(types, tgt)? as u16,
                target_class: class_value(classes, cls)? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(classes, commons, cls, perms)?),
            })
        };
        // (original A.23 entry, widened A.24 entry) pairs.
        let widenings = [
            (
                entry("sovereignd", "shell_data_file", "file",
                    &["write", "create", "getattr", "setattr", "unlink", "rename", "open"])?,
                entry("sovereignd", "shell_data_file", "file",
                    &["write", "create", "getattr", "setattr", "unlink", "rename", "open", "read"])?,
            ),
            (
                entry("sovereignd", "sovereignd", "unix_dgram_socket",
                    &["create"])?,
                entry("sovereignd", "sovereignd", "unix_dgram_socket",
                    &["create", "write", "connect"])?,
            ),
            (
                entry("sovereignd", "servicemanager_prop", "file",
                    &["getattr", "read", "open"])?,
                entry("sovereignd", "servicemanager_prop", "file",
                    &["getattr", "read", "open", "map"])?,
            ),
        ];
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for (orig, wide) in widenings.iter() {
            match stripped.iter().position(|e| e == wide) {
                Some(pos) => {
                    stripped[pos] = orig.clone();
                }
                None => {
                    return fail(
                        "(q) a widened Stage A.24 entry is missing ((sovereignd, shell_data_file, file) + { read }, (sovereignd, sovereignd, unix_dgram_socket) + { write connect }, or (sovereignd, servicemanager_prop, file) + { map })",
                    )
                }
            }
        }
        if stripped != a23.avtab.entries {
            return fail(
                "(q) undoing the A.24 widenings does not reproduce the Stage A.23 avtab exactly",
            );
        }
        if a23.type_attr_map != pp.type_attr_map {
            return fail("(q) type_attr_map differs from Stage A.23");
        }
        for idx in 0..a23.symtabs.len() {
            let (a, b) = (&a23.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(q) symbol table {} differs from Stage A.23",
                    a.name
                ));
            }
        }
        if a23.cond_list != pp.cond_list
            || a23.role_trans != pp.role_trans
            || a23.role_allow != pp.role_allow
            || a23.filename_trans != pp.filename_trans
            || a23.ocontexts != pp.ocontexts
            || a23.genfs != pp.genfs
            || a23.range_trans != pp.range_trans
        {
            return fail("(q) a post-avtab region differs from Stage A.23");
        }
        lines.push(
            "(q) PASS Stage A.24 vs Stage A.23: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical in length and order except exactly three widened entries - (sovereignd, shell_data_file, file) gains { read }, (sovereignd, sovereignd, unix_dgram_socket) gains { write connect }, (sovereignd, servicemanager_prop, file) gains { map } - and nothing else"
                .to_string(),
        );
    }

    // (r) Stage A.25 confinement against the in-memory
    // Stage A.24 policy: A.25 must be A.24 with exactly
    // two datums widened and nothing else -
    // (sovereignd, media_rw_data_file, dir) gains
    // { getattr write add_name remove_name create
    // rmdir } and (sovereignd, media_rw_data_file,
    // file) gains { create write unlink } - with
    // header, symbol tables, type-attribute maps, the
    // avtab LENGTH, every other avtab entry, and every
    // post-avtab region identical.
    if stage == Stage::A25 {
        let mut a24 = parse_prefix(stock)?;
        apply_stage(&mut a24, Stage::A24)?;
        if a24.header != pp.header
            || a24.policycaps != pp.policycaps
            || a24.permissive != pp.permissive
        {
            return fail("(r) header/policycaps/permissive differ from Stage A.24");
        }
        if pp.avtab.entries.len() != a24.avtab.entries.len()
            || pp.avtab.nel != a24.avtab.nel
        {
            return fail(
                "(r) avtab length differs from Stage A.24 (A.25 must add exactly zero entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let entry = |src: &str, tgt: &str, cls: &str, perms: &[&str]| -> PResult<AvtabEntry> {
            Ok(AvtabEntry {
                source_type: type_value(types, src)? as u16,
                target_type: type_value(types, tgt)? as u16,
                target_class: class_value(classes, cls)? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(classes, commons, cls, perms)?),
            })
        };
        let widenings = [
            (
                entry("sovereignd", "media_rw_data_file", "dir",
                    &["search"])?,
                entry("sovereignd", "media_rw_data_file", "dir",
                    &["search", "getattr", "write", "add_name", "remove_name", "create", "rmdir"])?,
            ),
            (
                entry("sovereignd", "media_rw_data_file", "file",
                    &["getattr", "read", "open"])?,
                entry("sovereignd", "media_rw_data_file", "file",
                    &["getattr", "read", "open", "create", "write", "unlink"])?,
            ),
        ];
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for (orig, wide) in widenings.iter() {
            match stripped.iter().position(|e| e == wide) {
                Some(pos) => {
                    stripped[pos] = orig.clone();
                }
                None => {
                    return fail(
                        "(r) a widened Stage A.25 entry is missing ((sovereignd, media_rw_data_file, dir) + { getattr write add_name remove_name create rmdir } or (sovereignd, media_rw_data_file, file) + { create write unlink })",
                    )
                }
            }
        }
        if stripped != a24.avtab.entries {
            return fail(
                "(r) undoing the A.25 widenings does not reproduce the Stage A.24 avtab exactly",
            );
        }
        if a24.type_attr_map != pp.type_attr_map {
            return fail("(r) type_attr_map differs from Stage A.24");
        }
        for idx in 0..a24.symtabs.len() {
            let (a, b) = (&a24.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(r) symbol table {} differs from Stage A.24",
                    a.name
                ));
            }
        }
        if a24.cond_list != pp.cond_list
            || a24.role_trans != pp.role_trans
            || a24.role_allow != pp.role_allow
            || a24.filename_trans != pp.filename_trans
            || a24.ocontexts != pp.ocontexts
            || a24.genfs != pp.genfs
            || a24.range_trans != pp.range_trans
        {
            return fail("(r) a post-avtab region differs from Stage A.24");
        }
        lines.push(
            "(r) PASS Stage A.25 vs Stage A.24: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical in length and order except exactly two widened entries - (sovereignd, media_rw_data_file, dir) gains { getattr write add_name remove_name create rmdir }, (sovereignd, media_rw_data_file, file) gains { create write unlink } - and nothing else"
                .to_string(),
        );
    }

    // (s) Stage A.26 confinement against the in-memory
    // Stage A.25 policy: A.26 must be A.25 with exactly
    // one entry inserted - (sovereignd, package_service,
    // service_manager) carrying { find }, the
    // servicemanager lookup named by the install
    // client's "Can't find service: package" failure -
    // with header, symbol tables, type-attribute maps,
    // every other avtab entry, and every post-avtab
    // region identical.
    if stage == Stage::A26 {
        let mut a25 = parse_prefix(stock)?;
        apply_stage(&mut a25, Stage::A25)?;
        if a25.header != pp.header
            || a25.policycaps != pp.policycaps
            || a25.permissive != pp.permissive
        {
            return fail("(s) header/policycaps/permissive differ from Stage A.25");
        }
        if pp.avtab.entries.len() != a25.avtab.entries.len() + 1
            || pp.avtab.nel != a25.avtab.nel + 1
        {
            return fail(
                "(s) avtab length differs from Stage A.25 (A.26 must add exactly one entry)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entries = [
            AvtabEntry {
                source_type: type_value(types, "sovereignd")? as u16,
                target_type: type_value(types, "package_service")? as u16,
                target_class: class_value(classes, "service_manager")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "service_manager",
                    &["find"],
                )?),
            },
        ];
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in want_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail(
                        "(s) the Stage A.26 entry is missing ((sovereignd, package_service, service_manager) { find })",
                    )
                }
            }
        }
        if stripped != a25.avtab.entries {
            return fail(
                "(s) removing the A.26 entry does not reproduce the Stage A.25 avtab exactly",
            );
        }
        if a25.type_attr_map != pp.type_attr_map {
            return fail("(s) type_attr_map differs from Stage A.25");
        }
        for idx in 0..a25.symtabs.len() {
            let (a, b) = (&a25.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(s) symbol table {} differs from Stage A.25",
                    a.name
                ));
            }
        }
        if a25.cond_list != pp.cond_list
            || a25.role_trans != pp.role_trans
            || a25.role_allow != pp.role_allow
            || a25.filename_trans != pp.filename_trans
            || a25.ocontexts != pp.ocontexts
            || a25.genfs != pp.genfs
            || a25.range_trans != pp.range_trans
        {
            return fail("(s) a post-avtab region differs from Stage A.25");
        }
        lines.push(
            "(s) PASS Stage A.26 vs Stage A.25: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly one inserted entry - (sovereignd, package_service, service_manager) { find } - and nothing else"
                .to_string(),
        );
    }

    // (t) Stage A.27 confinement against the in-memory
    // Stage A.26 policy: A.27 must be A.26 with exactly
    // one entry inserted - (system_server, sovereignd,
    // fd) carrying { use }, the fd handoff named by
    // the install client's binder fd-translation
    // failure ("translate fd failed", audit 439 in
    // bugreport-attempt45) - with header, symbol
    // tables, type-attribute maps, every other avtab
    // entry, and every post-avtab region identical.
    if stage == Stage::A27 {
        let mut a26 = parse_prefix(stock)?;
        apply_stage(&mut a26, Stage::A26)?;
        if a26.header != pp.header
            || a26.policycaps != pp.policycaps
            || a26.permissive != pp.permissive
        {
            return fail("(t) header/policycaps/permissive differ from Stage A.26");
        }
        if pp.avtab.entries.len() != a26.avtab.entries.len() + 1
            || pp.avtab.nel != a26.avtab.nel + 1
        {
            return fail(
                "(t) avtab length differs from Stage A.26 (A.27 must add exactly one entry)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let want_entries = [
            AvtabEntry {
                source_type: type_value(types, "system_server")? as u16,
                target_type: type_value(types, "sovereignd")? as u16,
                target_class: class_value(classes, "fd")? as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(perm_mask(
                    classes,
                    commons,
                    "fd",
                    &["use"],
                )?),
            },
        ];
        let mut stripped: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for want in want_entries.iter() {
            match stripped.iter().position(|e| e == want) {
                Some(pos) => {
                    stripped.remove(pos);
                }
                None => {
                    return fail(
                        "(t) the Stage A.27 entry is missing ((system_server, sovereignd, fd) { use })",
                    )
                }
            }
        }
        if stripped != a26.avtab.entries {
            return fail(
                "(t) removing the A.27 entry does not reproduce the Stage A.26 avtab exactly",
            );
        }
        if a26.type_attr_map != pp.type_attr_map {
            return fail("(t) type_attr_map differs from Stage A.26");
        }
        for idx in 0..a26.symtabs.len() {
            let (a, b) = (&a26.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(t) symbol table {} differs from Stage A.26",
                    a.name
                ));
            }
        }
        if a26.cond_list != pp.cond_list
            || a26.role_trans != pp.role_trans
            || a26.role_allow != pp.role_allow
            || a26.filename_trans != pp.filename_trans
            || a26.ocontexts != pp.ocontexts
            || a26.genfs != pp.genfs
            || a26.range_trans != pp.range_trans
        {
            return fail("(t) a post-avtab region differs from Stage A.26");
        }
        lines.push(
            "(t) PASS Stage A.27 vs Stage A.26: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical plus exactly one inserted entry - (system_server, sovereignd, fd) { use } - and nothing else"
                .to_string(),
        );
    }

    // (u) Stage A.28 confinement against the in-memory
    // Stage A.27 policy: A.28 must be A.27 with exactly
    // the one named permission added - the { read }
    // bit on (system_server, sovereignd, fifo_file),
    // the pipe read named by audit 473 in
    // bugreport-attempt46 - with header, symbol
    // tables, type-attribute maps, every other avtab
    // entry, and every post-avtab region identical.
    // The bit lands either as one inserted entry (the
    // key did not exist) or merged into an existing
    // entry's datum; both shapes are pinned here by
    // construction: removing the key's entry and, if
    // its datum held more than { read }, re-inserting
    // it with { read } cleared must reproduce the
    // A.27 avtab exactly.
    if stage == Stage::A28 {
        let mut a27 = parse_prefix(stock)?;
        apply_stage(&mut a27, Stage::A27)?;
        if a27.header != pp.header
            || a27.policycaps != pp.policycaps
            || a27.permissive != pp.permissive
        {
            return fail("(u) header/policycaps/permissive differ from Stage A.27");
        }
        if pp.avtab.entries.len() != a27.avtab.entries.len()
            && pp.avtab.entries.len() != a27.avtab.entries.len() + 1
        {
            return fail(
                "(u) avtab length differs from Stage A.27 by more than one entry (A.28 may only insert the one fifo_file entry or merge into it)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "system_server")? as u16;
        let tgt = type_value(types, "sovereignd")? as u16;
        let cls = class_value(classes, "fifo_file")? as u16;
        let read_mask = perm_mask(classes, commons, "fifo_file", &["read"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(u) duplicate (system_server, sovereignd, fifo_file) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & read_mask == 0 {
                        return fail(
                            "(u) the (system_server, sovereignd, fifo_file) entry does not carry { read }",
                        );
                    }
                    let rest = mask & !read_mask;
                    if rest != 0 {
                        let mut back = e.clone();
                        back.datum = AvtabDatum::Data(rest);
                        stripped.push(back);
                    }
                } else {
                    return fail("(u) the fifo_file entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(u) the Stage A.28 entry is missing ((system_server, sovereignd, fifo_file) { read })",
            );
        }
        if stripped != a27.avtab.entries {
            return fail(
                "(u) removing the A.28 permission does not reproduce the Stage A.27 avtab exactly",
            );
        }
        if a27.type_attr_map != pp.type_attr_map {
            return fail("(u) type_attr_map differs from Stage A.27");
        }
        for idx in 0..a27.symtabs.len() {
            let (a, b) = (&a27.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(u) symbol table {} differs from Stage A.27",
                    a.name
                ));
            }
        }
        if a27.cond_list != pp.cond_list
            || a27.role_trans != pp.role_trans
            || a27.role_allow != pp.role_allow
            || a27.filename_trans != pp.filename_trans
            || a27.ocontexts != pp.ocontexts
            || a27.genfs != pp.genfs
            || a27.range_trans != pp.range_trans
        {
            return fail("(u) a post-avtab region differs from Stage A.27");
        }
        lines.push(
            "(u) PASS Stage A.28 vs Stage A.27: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except the { read } bit on (system_server, sovereignd, fifo_file) - and nothing else"
                .to_string(),
        );
    }

    // (v) Stage A.29 confinement against the in-memory
    // Stage A.28 policy: A.29 must be A.28 with exactly
    // the one named permission bit added - { write }
    // on (system_server, sovereignd, fifo_file), the
    // pipe write named by audits 142/398/461 in
    // bugreport-attempt47 - with header, symbol
    // tables, type-attribute maps, every other avtab
    // entry, and every post-avtab region identical.
    // The bit merges into A.28's existing entry (the
    // datum becomes { read write }), so the avtab
    // length must NOT change; stripping the { write }
    // bit back out must reproduce the A.28 avtab
    // exactly.
    if stage == Stage::A29 {
        let mut a28 = parse_prefix(stock)?;
        apply_stage(&mut a28, Stage::A28)?;
        if a28.header != pp.header
            || a28.policycaps != pp.policycaps
            || a28.permissive != pp.permissive
        {
            return fail("(v) header/policycaps/permissive differ from Stage A.28");
        }
        if pp.avtab.entries.len() != a28.avtab.entries.len()
            || pp.avtab.nel != a28.avtab.nel
        {
            return fail(
                "(v) avtab length differs from Stage A.28 (A.29 is a merge and must not add entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "system_server")? as u16;
        let tgt = type_value(types, "sovereignd")? as u16;
        let cls = class_value(classes, "fifo_file")? as u16;
        let write_mask = perm_mask(classes, commons, "fifo_file", &["write"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(v) duplicate (system_server, sovereignd, fifo_file) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & write_mask == 0 {
                        return fail(
                            "(v) the (system_server, sovereignd, fifo_file) entry does not carry { write }",
                        );
                    }
                    let rest = mask & !write_mask;
                    if rest == 0 {
                        return fail(
                            "(v) the entry carries ONLY { write } - Stage A.28's { read } bit was lost",
                        );
                    }
                    let mut back = e.clone();
                    back.datum = AvtabDatum::Data(rest);
                    stripped.push(back);
                } else {
                    return fail("(v) the fifo_file entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(v) the Stage A.29 entry is missing ((system_server, sovereignd, fifo_file) { write })",
            );
        }
        if stripped != a28.avtab.entries {
            return fail(
                "(v) removing the A.29 permission bit does not reproduce the Stage A.28 avtab exactly",
            );
        }
        if a28.type_attr_map != pp.type_attr_map {
            return fail("(v) type_attr_map differs from Stage A.28");
        }
        for idx in 0..a28.symtabs.len() {
            let (a, b) = (&a28.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(v) symbol table {} differs from Stage A.28",
                    a.name
                ));
            }
        }
        if a28.cond_list != pp.cond_list
            || a28.role_trans != pp.role_trans
            || a28.role_allow != pp.role_allow
            || a28.filename_trans != pp.filename_trans
            || a28.ocontexts != pp.ocontexts
            || a28.genfs != pp.genfs
            || a28.range_trans != pp.range_trans
        {
            return fail("(v) a post-avtab region differs from Stage A.28");
        }
        lines.push(
            "(v) PASS Stage A.29 vs Stage A.28: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except the { write } bit merged into (system_server, sovereignd, fifo_file), whose datum is now { read write } - and nothing else"
                .to_string(),
        );
    }

    // (w) Stage A.30 confinement against the in-memory
    // Stage A.29 policy: A.30 must be A.29 with exactly
    // the two named permission bits added - { map } on
    // (sovereignd, selinuxfs, file) and { read } on
    // (sovereignd, selinuxfs, dir), the daemon domain's
    // selinuxfs access named by audits 147/148 in
    // bugreport-attempt48 - with header, symbol tables,
    // type-attribute maps, every other avtab entry,
    // and every post-avtab region identical. Each key
    // is handled insert-or-merge: stripping its bit
    // back out (and dropping the entry if nothing
    // remains) must reproduce the A.29 avtab exactly.
    if stage == Stage::A30 {
        let mut a29 = parse_prefix(stock)?;
        apply_stage(&mut a29, Stage::A29)?;
        if a29.header != pp.header
            || a29.policycaps != pp.policycaps
            || a29.permissive != pp.permissive
        {
            return fail("(w) header/policycaps/permissive differ from Stage A.29");
        }
        if pp.avtab.entries.len() < a29.avtab.entries.len()
            || pp.avtab.entries.len() > a29.avtab.entries.len() + 2
        {
            return fail("(w) avtab length moved by more than Stage A.30's two keys");
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "selinuxfs")? as u16;
        let file_cls = class_value(classes, "file")? as u16;
        let dir_cls = class_value(classes, "dir")? as u16;
        let map_mask = perm_mask(classes, commons, "file", &["map"])?;
        let read_mask = perm_mask(classes, commons, "dir", &["read"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let (mut seen_file, mut seen_dir) = (false, false);
        for e in pp.avtab.entries.iter() {
            let strip_mask = if e.source_type == src && e.target_type == tgt
                && e.specified == AVTAB_ALLOWED && e.target_class == file_cls {
                if seen_file {
                    return fail("(w) duplicate (sovereignd, selinuxfs, file) entries");
                }
                seen_file = true;
                Some(map_mask)
            } else if e.source_type == src && e.target_type == tgt
                && e.specified == AVTAB_ALLOWED && e.target_class == dir_cls {
                if seen_dir {
                    return fail("(w) duplicate (sovereignd, selinuxfs, dir) entries");
                }
                seen_dir = true;
                Some(read_mask)
            } else {
                None
            };
            match strip_mask {
                None => stripped.push(e.clone()),
                Some(bit) => {
                    if let &AvtabDatum::Data(mask) = &e.datum {
                        if mask & bit == 0 {
                            stripped.push(e.clone());
                        } else {
                            let rest = mask & !bit;
                            if rest != 0 {
                                let mut back = e.clone();
                                back.datum = AvtabDatum::Data(rest);
                                stripped.push(back);
                            }
                        }
                    } else {
                        return fail("(w) an A.30 key's entry is not a plain allow datum");
                    }
                }
            }
        }
        if !seen_file || !seen_dir {
            return fail("(w) a Stage A.30 entry is missing (selinuxfs file { map } / dir { read })");
        }
        if stripped != a29.avtab.entries {
            return fail(
                "(w) removing the A.30 permission bits does not reproduce the Stage A.29 avtab exactly",
            );
        }
        if a29.type_attr_map != pp.type_attr_map {
            return fail("(w) type_attr_map differs from Stage A.29");
        }
        for idx in 0..a29.symtabs.len() {
            let (a, b) = (&a29.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(w) symbol table {} differs from Stage A.29",
                    a.name
                ));
            }
        }
        if a29.cond_list != pp.cond_list
            || a29.role_trans != pp.role_trans
            || a29.role_allow != pp.role_allow
            || a29.filename_trans != pp.filename_trans
            || a29.ocontexts != pp.ocontexts
            || a29.genfs != pp.genfs
            || a29.range_trans != pp.range_trans
        {
            return fail("(w) a post-avtab region differs from Stage A.29");
        }
        lines.push(
            "(w) PASS Stage A.30 vs Stage A.29: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except { map } on (sovereignd, selinuxfs, file) and { read } on (sovereignd, selinuxfs, dir) - and nothing else"
                .to_string(),
        );
    }

    // (x) Stage A.31 confinement against the in-memory
    // Stage A.30 policy: A.31 must be A.30 with exactly
    // the one named permission bit added - { open } on
    // (sovereignd, selinuxfs, dir), the perms-directory
    // open named by audit 381 in bugreport-attempt49 -
    // with header, symbol tables, type-attribute maps,
    // every other avtab entry, and every post-avtab
    // region identical. The bit merges into A.30's
    // existing entry (the datum becomes { read open }),
    // so the avtab length must NOT change; stripping
    // the { open } bit back out must reproduce the
    // A.30 avtab exactly.
    if stage == Stage::A31 {
        let mut a30 = parse_prefix(stock)?;
        apply_stage(&mut a30, Stage::A30)?;
        if a30.header != pp.header
            || a30.policycaps != pp.policycaps
            || a30.permissive != pp.permissive
        {
            return fail("(x) header/policycaps/permissive differ from Stage A.30");
        }
        if pp.avtab.entries.len() != a30.avtab.entries.len()
            || pp.avtab.nel != a30.avtab.nel
        {
            return fail(
                "(x) avtab length differs from Stage A.30 (A.31 is a merge and must not add entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "selinuxfs")? as u16;
        let cls = class_value(classes, "dir")? as u16;
        let open_mask = perm_mask(classes, commons, "dir", &["open"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(x) duplicate (sovereignd, selinuxfs, dir) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & open_mask == 0 {
                        return fail(
                            "(x) the (sovereignd, selinuxfs, dir) entry does not carry { open }",
                        );
                    }
                    let rest = mask & !open_mask;
                    if rest == 0 {
                        return fail(
                            "(x) the entry carries ONLY { open } - Stage A.30's { read } bit was lost",
                        );
                    }
                    let mut back = e.clone();
                    back.datum = AvtabDatum::Data(rest);
                    stripped.push(back);
                } else {
                    return fail("(x) the selinuxfs dir entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(x) the Stage A.31 entry is missing ((sovereignd, selinuxfs, dir) { open })",
            );
        }
        if stripped != a30.avtab.entries {
            return fail(
                "(x) removing the A.31 permission bit does not reproduce the Stage A.30 avtab exactly",
            );
        }
        if a30.type_attr_map != pp.type_attr_map {
            return fail("(x) type_attr_map differs from Stage A.30");
        }
        for idx in 0..a30.symtabs.len() {
            let (a, b) = (&a30.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(x) symbol table {} differs from Stage A.30",
                    a.name
                ));
            }
        }
        if a30.cond_list != pp.cond_list
            || a30.role_trans != pp.role_trans
            || a30.role_allow != pp.role_allow
            || a30.filename_trans != pp.filename_trans
            || a30.ocontexts != pp.ocontexts
            || a30.genfs != pp.genfs
            || a30.range_trans != pp.range_trans
        {
            return fail("(x) a post-avtab region differs from Stage A.30");
        }
        lines.push(
            "(x) PASS Stage A.31 vs Stage A.30: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except the { open } bit merged into (sovereignd, selinuxfs, dir), whose datum is now { read open } - and nothing else"
                .to_string(),
        );
    }

    // (y) Stage A.32 confinement against the in-memory
    // Stage A.31 policy: A.32 must be A.31 with exactly
    // the one named permission bit added - { write } on
    // (sovereignd, selinuxfs, file), the access-check
    // write named by audit 359 in bugreport-attempt50 -
    // with header, symbol tables, type-attribute maps,
    // every other avtab entry, and every post-avtab
    // region identical. The bit merges into the entry
    // Stage A.17 created (the datum becomes
    // { getattr read open map write }), so the avtab
    // length must NOT change; stripping the { write }
    // bit back out must reproduce the A.31 avtab
    // exactly.
    if stage == Stage::A32 {
        let mut a31 = parse_prefix(stock)?;
        apply_stage(&mut a31, Stage::A31)?;
        if a31.header != pp.header
            || a31.policycaps != pp.policycaps
            || a31.permissive != pp.permissive
        {
            return fail("(y) header/policycaps/permissive differ from Stage A.31");
        }
        if pp.avtab.entries.len() != a31.avtab.entries.len()
            || pp.avtab.nel != a31.avtab.nel
        {
            return fail(
                "(y) avtab length differs from Stage A.31 (A.32 is a merge and must not add entries)",
            );
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "selinuxfs")? as u16;
        let cls = class_value(classes, "file")? as u16;
        let write_mask = perm_mask(classes, commons, "file", &["write"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(y) duplicate (sovereignd, selinuxfs, file) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & write_mask == 0 {
                        return fail(
                            "(y) the (sovereignd, selinuxfs, file) entry does not carry { write }",
                        );
                    }
                    let rest = mask & !write_mask;
                    if rest == 0 {
                        return fail(
                            "(y) the entry carries ONLY { write } - the A.17/A.30 bits were lost",
                        );
                    }
                    let mut back = e.clone();
                    back.datum = AvtabDatum::Data(rest);
                    stripped.push(back);
                } else {
                    return fail("(y) the selinuxfs file entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(y) the Stage A.32 entry is missing ((sovereignd, selinuxfs, file) { write })",
            );
        }
        if stripped != a31.avtab.entries {
            return fail(
                "(y) removing the A.32 permission bit does not reproduce the Stage A.31 avtab exactly",
            );
        }
        if a31.type_attr_map != pp.type_attr_map {
            return fail("(y) type_attr_map differs from Stage A.31");
        }
        for idx in 0..a31.symtabs.len() {
            let (a, b) = (&a31.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(y) symbol table {} differs from Stage A.31",
                    a.name
                ));
            }
        }
        if a31.cond_list != pp.cond_list
            || a31.role_trans != pp.role_trans
            || a31.role_allow != pp.role_allow
            || a31.filename_trans != pp.filename_trans
            || a31.ocontexts != pp.ocontexts
            || a31.genfs != pp.genfs
            || a31.range_trans != pp.range_trans
        {
            return fail("(y) a post-avtab region differs from Stage A.31");
        }
        lines.push(
            "(y) PASS Stage A.32 vs Stage A.31: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except the { write } bit merged into (sovereignd, selinuxfs, file), whose datum is now { getattr read open map write } - and nothing else"
                .to_string(),
        );
    }

    // (z) Stage A.33 confinement against the in-memory
    // Stage A.32 policy: A.33 must be A.32 with exactly
    // the one named permission bit added - { compute_av }
    // on (sovereignd, kernel, security), the request
    // authorization named by audit 392 in
    // bugreport-attempt51 - with header, symbol tables,
    // type-attribute maps, every other avtab entry, and
    // every post-avtab region identical. The key is new
    // to the ladder (an insertion is expected), but the
    // check is written insert-or-merge: stripping the
    // bit back out (and dropping the entry if nothing
    // remains) must reproduce the A.32 avtab exactly.
    if stage == Stage::A33 {
        let mut a32 = parse_prefix(stock)?;
        apply_stage(&mut a32, Stage::A32)?;
        if a32.header != pp.header
            || a32.policycaps != pp.policycaps
            || a32.permissive != pp.permissive
        {
            return fail("(z) header/policycaps/permissive differ from Stage A.32");
        }
        if pp.avtab.entries.len() < a32.avtab.entries.len()
            || pp.avtab.entries.len() > a32.avtab.entries.len() + 1
        {
            return fail("(z) avtab length moved by more than Stage A.33's one key");
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "kernel")? as u16;
        let cls = class_value(classes, "security")? as u16;
        let cav_mask = perm_mask(classes, commons, "security", &["compute_av"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(z) duplicate (sovereignd, kernel, security) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & cav_mask == 0 {
                        return fail(
                            "(z) the (sovereignd, kernel, security) entry does not carry { compute_av }",
                        );
                    }
                    let rest = mask & !cav_mask;
                    if rest != 0 {
                        let mut back = e.clone();
                        back.datum = AvtabDatum::Data(rest);
                        stripped.push(back);
                    }
                } else {
                    return fail("(z) the security entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(z) the Stage A.33 entry is missing ((sovereignd, kernel, security) { compute_av })",
            );
        }
        if stripped != a32.avtab.entries {
            return fail(
                "(z) removing the A.33 permission bit does not reproduce the Stage A.32 avtab exactly",
            );
        }
        if a32.type_attr_map != pp.type_attr_map {
            return fail("(z) type_attr_map differs from Stage A.32");
        }
        for idx in 0..a32.symtabs.len() {
            let (a, b) = (&a32.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(z) symbol table {} differs from Stage A.32",
                    a.name
                ));
            }
        }
        if a32.cond_list != pp.cond_list
            || a32.role_trans != pp.role_trans
            || a32.role_allow != pp.role_allow
            || a32.filename_trans != pp.filename_trans
            || a32.ocontexts != pp.ocontexts
            || a32.genfs != pp.genfs
            || a32.range_trans != pp.range_trans
        {
            return fail("(z) a post-avtab region differs from Stage A.32");
        }
        lines.push(
            "(z) PASS Stage A.33 vs Stage A.32: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except { compute_av } on (sovereignd, kernel, security) - and nothing else"
                .to_string(),
        );
    }
    if stage == Stage::A34 {
        let mut a33 = parse_prefix(stock)?;
        apply_stage(&mut a33, Stage::A33)?;
        if a33.header != pp.header
            || a33.policycaps != pp.policycaps
            || a33.permissive != pp.permissive
        {
            return fail("(aa) header/policycaps/permissive differ from Stage A.33");
        }
        if pp.avtab.entries.len() != a33.avtab.entries.len() + 1 {
            return fail("(aa) avtab length is not Stage A.33's plus its one key");
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "activity_service")? as u16;
        let cls = class_value(classes, "service_manager")? as u16;
        let find_mask = perm_mask(classes, commons, "service_manager", &["find"])?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(aa) duplicate (sovereignd, activity_service, service_manager) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask != find_mask {
                        return fail(
                            "(aa) the (sovereignd, activity_service, service_manager) entry does not carry exactly { find }",
                        );
                    }
                } else {
                    return fail("(aa) the service_manager entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(aa) the Stage A.34 entry is missing ((sovereignd, activity_service, service_manager) { find })",
            );
        }
        if stripped != a33.avtab.entries {
            return fail(
                "(aa) removing the A.34 entry does not reproduce the Stage A.33 avtab exactly",
            );
        }
        if a33.type_attr_map != pp.type_attr_map {
            return fail("(aa) type_attr_map differs from Stage A.33");
        }
        for idx in 0..a33.symtabs.len() {
            let (a, b) = (&a33.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(aa) symbol table {} differs from Stage A.33",
                    a.name
                ));
            }
        }
        if a33.cond_list != pp.cond_list
            || a33.role_trans != pp.role_trans
            || a33.role_allow != pp.role_allow
            || a33.filename_trans != pp.filename_trans
            || a33.ocontexts != pp.ocontexts
            || a33.genfs != pp.genfs
            || a33.range_trans != pp.range_trans
        {
            return fail("(aa) a post-avtab region differs from Stage A.33");
        }
        lines.push(
            "(aa) PASS Stage A.34 vs Stage A.33: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except { find } on (sovereignd, activity_service, service_manager) - and nothing else"
                .to_string(),
        );
    }
    // (bb) Stage A.35 vs Stage A.34, shape-aware: the
    // (sovereignd, block_device, blk_file) key may be a
    // NEW entry or an existing entry the stage's five
    // bits merge into - either way, stripping exactly
    // those five bits back out (and dropping the entry
    // if nothing remains) must reproduce the A.34 avtab
    // exactly.
    if stage == Stage::A35 {
        let mut a34 = parse_prefix(stock)?;
        apply_stage(&mut a34, Stage::A34)?;
        if a34.header != pp.header
            || a34.policycaps != pp.policycaps
            || a34.permissive != pp.permissive
        {
            return fail("(bb) header/policycaps/permissive differ from Stage A.34");
        }
        if pp.avtab.entries.len() < a34.avtab.entries.len()
            || pp.avtab.entries.len() > a34.avtab.entries.len() + 1
        {
            return fail("(bb) avtab length moved by more than Stage A.35's one key");
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "block_device")? as u16;
        let cls = class_value(classes, "blk_file")? as u16;
        let want_mask = perm_mask(
            classes,
            commons,
            "blk_file",
            &["open", "read", "write", "getattr", "ioctl"],
        )?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.target_class == cls && e.specified == AVTAB_ALLOWED
            {
                if found {
                    return fail("(bb) duplicate (sovereignd, block_device, blk_file) entries");
                }
                found = true;
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & want_mask != want_mask {
                        return fail(
                            "(bb) the (sovereignd, block_device, blk_file) entry does not carry { open read write getattr ioctl }",
                        );
                    }
                    let rest = mask & !want_mask;
                    if rest != 0 {
                        let mut back = e.clone();
                        back.datum = AvtabDatum::Data(rest);
                        stripped.push(back);
                    }
                } else {
                    return fail("(bb) the blk_file entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found {
            return fail(
                "(bb) the Stage A.35 entry is missing ((sovereignd, block_device, blk_file) { open read write getattr ioctl })",
            );
        }
        if stripped != a34.avtab.entries {
            return fail(
                "(bb) removing the A.35 permissions does not reproduce the Stage A.34 avtab exactly",
            );
        }
        if a34.type_attr_map != pp.type_attr_map {
            return fail("(bb) type_attr_map differs from Stage A.34");
        }
        for idx in 0..a34.symtabs.len() {
            let (a, b) = (&a34.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(bb) symbol table {} differs from Stage A.34",
                    a.name
                ));
            }
        }
        if a34.cond_list != pp.cond_list
            || a34.role_trans != pp.role_trans
            || a34.role_allow != pp.role_allow
            || a34.filename_trans != pp.filename_trans
            || a34.ocontexts != pp.ocontexts
            || a34.genfs != pp.genfs
            || a34.range_trans != pp.range_trans
        {
            return fail("(bb) a post-avtab region differs from Stage A.34");
        }
        lines.push(
            "(bb) PASS Stage A.35 vs Stage A.34: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except { open read write getattr ioctl } on (sovereignd, block_device, blk_file) - and nothing else"
                .to_string(),
        );
    }

    // (cc) Stage A.36 vs Stage A.35, merge-shaped:
    // the two (sovereignd, system_data_file) keys
    // Stage A.10 created gain exactly the stage's
    // bits - { add_name remove_name write } on dir,
    // { create write setattr rename unlink } on
    // file. The avtab must NOT grow (pure merge),
    // and stripping exactly those bits back out
    // must reproduce the A.35 avtab exactly.
    if stage == Stage::A36 {
        let mut a35 = parse_prefix(stock)?;
        apply_stage(&mut a35, Stage::A35)?;
        if a35.header != pp.header
            || a35.policycaps != pp.policycaps
            || a35.permissive != pp.permissive
        {
            return fail("(cc) header/policycaps/permissive differ from Stage A.35");
        }
        if pp.avtab.entries.len() != a35.avtab.entries.len() {
            return fail("(cc) avtab length is not Stage A.35's - Stage A.36 is a pure merge, no new entries");
        }
        let types = sym_types(&pp)?;
        let classes = sym_classes(&pp)?;
        let commons = sym_commons(&pp)?;
        let src = type_value(types, "sovereignd")? as u16;
        let tgt = type_value(types, "system_data_file")? as u16;
        let dir_cls = class_value(classes, "dir")? as u16;
        let file_cls = class_value(classes, "file")? as u16;
        let dir_want = perm_mask(
            classes,
            commons,
            "dir",
            &["add_name", "remove_name", "write"],
        )?;
        let file_want = perm_mask(
            classes,
            commons,
            "file",
            &["create", "write", "setattr", "rename", "unlink"],
        )?;
        let mut stripped: Vec<AvtabEntry> = Vec::new();
        let mut found_dir = false;
        let mut found_file = false;
        for e in pp.avtab.entries.iter() {
            if e.source_type == src && e.target_type == tgt
                && e.specified == AVTAB_ALLOWED
                && (e.target_class == dir_cls || e.target_class == file_cls)
            {
                let is_dir = e.target_class == dir_cls;
                let want = if is_dir { dir_want } else { file_want };
                if is_dir {
                    if found_dir {
                        return fail("(cc) duplicate (sovereignd, system_data_file, dir) entries");
                    }
                    found_dir = true;
                } else {
                    if found_file {
                        return fail("(cc) duplicate (sovereignd, system_data_file, file) entries");
                    }
                    found_file = true;
                }
                if let &AvtabDatum::Data(mask) = &e.datum {
                    if mask & want != want {
                        return fail(
                            "(cc) a (sovereignd, system_data_file) entry does not carry the Stage A.36 permissions",
                        );
                    }
                    let rest = mask & !want;
                    if rest != 0 {
                        let mut back = e.clone();
                        back.datum = AvtabDatum::Data(rest);
                        stripped.push(back);
                    }
                } else {
                    return fail("(cc) a system_data_file entry is not a plain allow datum");
                }
            } else {
                stripped.push(e.clone());
            }
        }
        if !found_dir || !found_file {
            return fail(
                "(cc) a Stage A.36 entry is missing ((sovereignd, system_data_file) dir/file grants)",
            );
        }
        if stripped != a35.avtab.entries {
            return fail(
                "(cc) removing the A.36 permissions does not reproduce the Stage A.35 avtab exactly",
            );
        }
        if a35.type_attr_map != pp.type_attr_map {
            return fail("(cc) type_attr_map differs from Stage A.35");
        }
        for idx in 0..a35.symtabs.len() {
            let (a, b) = (&a35.symtabs[idx], &pp.symtabs[idx]);
            if a.nprim != b.nprim || a.nel != b.nel || a.body != b.body {
                return fail(format!(
                    "(cc) symbol table {} differs from Stage A.35",
                    a.name
                ));
            }
        }
        if a35.cond_list != pp.cond_list
            || a35.role_trans != pp.role_trans
            || a35.role_allow != pp.role_allow
            || a35.filename_trans != pp.filename_trans
            || a35.ocontexts != pp.ocontexts
            || a35.genfs != pp.genfs
            || a35.range_trans != pp.range_trans
        {
            return fail("(cc) a post-avtab region differs from Stage A.35");
        }
        lines.push(
            "(cc) PASS Stage A.36 vs Stage A.35: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except { add_name remove_name write } on (sovereignd, system_data_file, dir) and { create write setattr rename unlink } on (sovereignd, system_data_file, file) - and nothing else"
                .to_string(),
        );
    }

    Ok(lines)
}

// ---------------------------------------------------------------------------
// CLI: policypatch patch [stock_path] [out_path]        (Stage A)
//      policypatch patch-a1 [stock_path] [out_path]     (Stage A + A.1)
//      policypatch patch-a2 [stock_path] [out_path]     (Stage A.2)
//      policypatch patch-a3 [stock_path] [out_path]     (Stage A.3)
//      policypatch patch-a4 [stock_path] [out_path]     (Stage A.4)
//      policypatch patch-a5 [stock_path] [out_path]     (Stage A.5)
//      policypatch patch-a6 [stock_path] [out_path]     (Stage A.6)
//      policypatch patch-a7 [stock_path] [out_path]     (Stage A.7)
//      policypatch patch-a8 [stock_path] [out_path]     (Stage A.8)
//      policypatch patch-a9 [stock_path] [out_path]     (Stage A.9)
//      policypatch patch-a10 [stock_path] [out_path]    (Stage A.10)
//      policypatch patch-a11 [stock_path] [out_path]    (Stage A.11)
//      policypatch patch-a12 [stock_path] [out_path]    (Stage A.12)
//      policypatch patch-a13 [stock_path] [out_path]    (Stage A.13)
//      policypatch patch-a14 [stock_path] [out_path]    (Stage A.14)
//      policypatch patch-a15 [stock_path] [out_path]    (Stage A.15)
//      policypatch patch-a17 [stock_path] [out_path]    (Stage A.17)
//      policypatch patch-a18 [stock_path] [out_path]    (Stage A.18)
//      policypatch patch-a19 [stock_path] [out_path]    (Stage A.19)
//      policypatch patch-a20 [stock_path] [out_path]    (Stage A.20)
//      policypatch patch-a21 [stock_path] [out_path]    (Stage A.21)
//      policypatch patch-a22 [stock_path] [out_path]    (Stage A.22)
//      policypatch patch-a23 [stock_path] [out_path]    (Stage A.23)
//      policypatch patch-a24 [stock_path] [out_path]    (Stage A.24)
//      policypatch patch-a25 [stock_path] [out_path]    (Stage A.25)
//      policypatch patch-a26 [stock_path] [out_path]    (Stage A.26)
//      policypatch patch-a27 [stock_path] [out_path]    (Stage A.27)
//      policypatch patch-a28 [stock_path] [out_path]    (Stage A.28)
//      policypatch patch-a29 [stock_path] [out_path]    (Stage A.29)
//      policypatch patch-a30 [stock_path] [out_path]    (Stage A.30)
//      policypatch patch-a31 [stock_path] [out_path]    (Stage A.31)
//      policypatch patch-a32 [stock_path] [out_path]    (Stage A.32)
//      policypatch patch-a33 [stock_path] [out_path]    (Stage A.33)
//      policypatch patch-a34 [stock_path] [out_path]    (Stage A.34)
//      policypatch patch-a35 [stock_path] [out_path]    (Stage A.35)
//      policypatch patch-a36 [stock_path] [out_path]    (Stage A.36)
// ---------------------------------------------------------------------------

pub fn patch_cli(args: &[String], stage: Stage) -> i32 {
    let stock_path = args.get(0).cloned().unwrap_or_else(|| {
        concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../recon/2026-10-24/policy/precompiled_sepolicy"
        )
        .to_string()
    });
    let out_path = args.get(1).cloned().unwrap_or_else(|| {
        format!(
            concat!(env!("CARGO_MANIFEST_DIR"), "/out/{}"),
            stage.out_name()
        )
    });

    let stock = match std::fs::read(&stock_path) {
        Ok(d) => d,
        Err(e) => {
            eprintln!("cannot read stock policy {}: {}", stock_path, e);
            return 1;
        }
    };
    println!("stock:   {} ({} bytes, sha256 {})", stock_path, stock.len(), sha256_hex(&stock));

    let mut policy = match parse_prefix(&stock) {
        Ok(p) => p,
        Err(e) => {
            eprintln!("stock parse failed: {}", e);
            return 1;
        }
    };
    let changes = match apply_stage(&mut policy, stage) {
        Ok(c) => c,
        Err(e) => {
            eprintln!("patch failed: {}", e);
            return 1;
        }
    };
    println!(
        "applied: sovereignd={} sovereignd_exec={}; SYM_TYPES {:?} -> {:?}; avtab {} -> {} entries",
        changes.sovereignd_value,
        changes.sovereignd_exec_value,
        changes.types_before,
        changes.types_after,
        changes.avtab_before,
        changes.avtab_after
    );

    let patched = serialize_prefix(&policy);
    if let Some(parent) = std::path::Path::new(&out_path).parent() {
        if !parent.as_os_str().is_empty() {
            if let Err(e) = std::fs::create_dir_all(parent) {
                eprintln!("cannot create {}: {}", parent.display(), e);
                return 1;
            }
        }
    }
    if let Err(e) = std::fs::write(&out_path, &patched) {
        eprintln!("cannot write {}: {}", out_path, e);
        return 1;
    }
    // Read the written file back: what is on disk is what gets verified.
    let on_disk = match std::fs::read(&out_path) {
        Ok(d) => d,
        Err(e) => {
            eprintln!("cannot re-read {}: {}", out_path, e);
            return 1;
        }
    };
    if on_disk != patched {
        eprintln!("written file does not match the serialized patch");
        return 1;
    }
    println!(
        "patched: {} ({} bytes, sha256 {})",
        out_path,
        on_disk.len(),
        sha256_hex(&on_disk)
    );

    match verify_stage(&stock, &on_disk, stage) {
        Ok(lines) => {
            for l in lines {
                println!("{}", l);
            }
            println!("{}", stage.banner());
            0
        }
        Err(e) => {
            eprintln!("VERIFICATION FAILED: {}", e);
            1
        }
    }
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;

    fn stock_policy() -> Vec<u8> {
        let path = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../recon/2026-10-24/policy/precompiled_sepolicy"
        );
        std::fs::read(path).expect("stock precompiled_sepolicy must be readable")
    }

    #[test]
    fn append_allocation_is_nprim_plus_one() {
        let data = stock_policy();
        let p = parse_prefix(&data).expect("parse");
        let nprim = p.symtabs[SYM_TYPES].nprim.unwrap();
        assert_eq!(nprim, 3225);
        assert_eq!(next_type_value(nprim), 3226);
        // The allocated values must be unowned in the stock table.
        let types = sym_types(&p).unwrap();
        assert!(types.iter().all(|t| t.value != 3226 && t.value != 3227));
    }

    #[test]
    fn ebitmap_bit_surgery_matches_file_conventions() {
        // Empty -> first node.
        let mut eb = ebitmap_from_bits(&[]);
        assert_eq!(eb.highbit, 0);
        assert!(eb.nodes.is_empty());
        ebitmap_set_bit(&mut eb, 0);
        assert_eq!(eb.nodes.len(), 1);
        assert_eq!(eb.highbit, 64);
        // Insert a far node: sorted position + highbit follows.
        ebitmap_set_bit(&mut eb, 3225);
        assert_eq!(eb.nodes.len(), 2);
        assert_eq!(eb.nodes[1].startbit, 3200);
        assert_eq!(eb.highbit, 3264);
        // Setting an existing bit changes nothing structurally.
        let before = eb.clone();
        ebitmap_set_bit(&mut eb, 3225);
        assert_eq!(eb, before);
        // from_bits reproduces every parsed stock ebitmap exactly:
        // bits -> rebuild -> same nodes, same highbit.
        let data = stock_policy();
        let p = parse_prefix(&data).expect("parse");
        let samples = [
            &p.policycaps,
            &p.type_attr_map.maps[1636], // vold's attribute set
            &p.type_attr_map.maps[2],    // domain's own map
        ];
        for eb in samples {
            let rebuilt = ebitmap_from_bits(&eb.bits());
            assert_eq!(&rebuilt, eb);
        }
    }

    #[test]
    fn perm_resolution_matches_measured_stock_grants() {
        // Anchors from the study §5, measured from this file: the
        // name-resolution path must reproduce them exactly.
        let data = stock_policy();
        let p = parse_prefix(&data).expect("parse");
        let types = sym_types(&p).unwrap();
        let classes = sym_classes(&p).unwrap();
        let commons = sym_commons(&p).unwrap();
        let (vold, shell_exec, init) = (
            type_value(types, "vold").unwrap(),
            type_value(types, "shell_exec").unwrap(),
            type_value(types, "init").unwrap(),
        );
        let file = class_value(classes, "file").unwrap();
        let find = |s: u32, t: u32, c: u32| {
            p.avtab
                .entries
                .iter()
                .find(|e| {
                    e.source_type as u32 == s
                        && e.target_type as u32 == t
                        && e.target_class as u32 == c
                        && e.specified == AVTAB_ALLOWED
                })
                .map(|e| match e.datum {
                    AvtabDatum::Data(m) => m,
                    _ => panic!("expected data datum"),
                })
                .expect("stock entry")
        };
        // vold -> shell_exec must cover the §5 set.
        let m = find(vold, shell_exec, file);
        let names = decode_mask(classes, commons, "file", m);
        for want in ["execute", "execute_no_trans", "read", "open", "getattr", "map"] {
            assert!(names.iter().any(|n| n == want), "missing {} in {:?}", want, names);
        }
        // init -> vold : process decodes to exactly the trio §6 mirrors.
        let proc = class_value(classes, "process").unwrap();
        let m = find(init, vold, proc);
        assert_eq!(
            decode_mask(classes, commons, "process", m),
            vec!["transition", "siginh", "rlimitinh"]
        );
        // And building that mask from names returns the same datum.
        assert_eq!(
            perm_mask(classes, commons, "process", &["transition", "siginh", "rlimitinh"])
                .unwrap(),
            m
        );
    }

    #[test]
    fn stage_a_patch_verifies_end_to_end() {
        let data = stock_policy();
        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a(&mut p, false).expect("apply");
        assert_eq!(changes.sovereignd_value, 3226);
        assert_eq!(changes.sovereignd_exec_value, 3227);
        assert_eq!(changes.added_rules.len(), 14);
        let patched = serialize_prefix(&p);
        assert_eq!(patched.len(), data.len() + 297);
        let lines = verify_stage_a(&data, &patched, false).expect("verify");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9); // (a) + (b)x2 + (c)x3 + (d) + (e) + (f)
        assert!(checks.iter().all(|l| l.contains("PASS")));
        // The patched policy still satisfies the parser's own
        // invariants (primary completeness over 1..=nprim etc.):
        // verify_stage_a already re-parsed it; assert the alias is
        // untouched.
        let pp = parse_prefix(&patched).expect("reparse");
        let types = sym_types(&pp).unwrap();
        let alias = types.iter().find(|t| t.is_alias()).expect("alias");
        assert_eq!(alias.name_str(), "rs_data_file");
        assert_eq!(alias.value, 1795);
    }

    #[test]
    fn stage_a1_adds_exactly_the_noatsecure_entry() {
        let data = stock_policy();
        // Stage A baseline, for the A.1 delta comparison.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(stage_a.len(), data.len() + 297);

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a(&mut p, true).expect("apply stage A.1");
        // Spec level the patch still describes 15 rules (14 §6 +
        // the A.1 noatsecure line) ...
        assert_eq!(changes.added_rules.len(), 15);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow init sovereignd:process { noatsecure }"));
        let patched = serialize_prefix(&p);
        // ... but binary level the noatsecure spec's key collides
        // with the §6 (init, sovereignd, process) entry and MERGES
        // into its datum, so the A.1 file is exactly Stage A's
        // length. (The pre-fix cut appended a second entry for the
        // key, +12 bytes; the kernel rejected the policy at load
        // and attempt 16 never booted.)
        assert_eq!(patched.len(), stage_a.len());
        let lines = verify_stage_a(&data, &patched, true).expect("verify a1");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // Exactly ONE (init, sovereignd, process, AVTAB_ALLOWED)
        // entry in the output, its datum the OR of the §6 mask and
        // the noatsecure bit: 0x00500002 | 0x00080000 = 0x00580002;
        // the avtab count is Stage A's 62,387, not 62,388.
        let pp = parse_prefix(&patched).expect("reparse");
        assert_eq!(pp.avtab.nel, 62_387);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let init = type_value(types, "init").unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let proc = class_value(classes, "process").unwrap();
        let hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == init
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == proc
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(hits.len(), 1, "exactly one entry for the merged key");
        let merged = perm_mask(
            classes,
            commons,
            "process",
            &["transition", "siginh", "rlimitinh", "noatsecure"],
        )
        .unwrap();
        assert_eq!(merged, 0x0058_0002);
        assert_eq!(hits[0].datum, AvtabDatum::Data(merged));

        // A.1 vs Stage A: identical symtabs and type-attr maps,
        // identical avtab length, and exactly one entry position
        // differs — the merged datum, 0x00500002 -> 0x00580002.
        let spa = parse_prefix(&stage_a).expect("parse stage A");
        assert_eq!(spa.avtab.nel, pp.avtab.nel);
        assert_eq!(spa.avtab.entries.len(), pp.avtab.entries.len());
        assert_eq!(spa.symtabs.len(), pp.symtabs.len());
        for idx in 0..spa.symtabs.len() {
            assert_eq!(spa.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(spa.type_attr_map, pp.type_attr_map);
        let diffs: Vec<usize> = (0..spa.avtab.entries.len())
            .filter(|&i| spa.avtab.entries[i] != pp.avtab.entries[i])
            .collect();
        assert_eq!(diffs.len(), 1);
        assert_eq!(spa.avtab.entries[diffs[0]].datum, AvtabDatum::Data(0x0050_0002));
        assert_eq!(pp.avtab.entries[diffs[0]].datum, AvtabDatum::Data(0x0058_0002));
    }

    #[test]
    fn duplicate_key_gate_rejects_a_naive_append() {
        // The gate passes the stock policy (its xperms groups differ
        // by driver — distinct identities, not duplicates) ...
        let data = stock_policy();
        assert_no_duplicate_avtab_keys(&data).expect("stock passes the gate");
        // ... and rejects the pre-fix failure shape, reproduced by
        // hand: the fixed A.1 policy plus the noatsecure rule pushed
        // as a second entry for the same key.
        let mut p = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p, true).expect("apply stage A.1");
        let dup = {
            let types = sym_types(&p).unwrap();
            let classes = sym_classes(&p).unwrap();
            let commons = sym_commons(&p).unwrap();
            AvtabEntry {
                source_type: type_value(types, "init").unwrap() as u16,
                target_type: type_value(types, "sovereignd").unwrap() as u16,
                target_class: class_value(classes, "process").unwrap() as u16,
                specified: AVTAB_ALLOWED,
                datum: AvtabDatum::Data(
                    perm_mask(classes, commons, "process", &["noatsecure"]).unwrap(),
                ),
            }
        };
        p.avtab.entries.push(dup);
        p.avtab.nel = p.avtab.entries.len() as u32;
        let broken = serialize_prefix(&p);
        let err = assert_no_duplicate_avtab_keys(&broken)
            .expect_err("gate must reject duplicate avtab keys");
        assert!(err.contains("duplicate avtab keys"), "{}", err);
        // The full verifier rejects the same bytes too (its
        // confinement diff trips on the extra entry before the
        // check-(f) gate is even reached).
        assert!(verify_stage_a(&data, &broken, true).is_err());
    }

    #[test]
    fn stage_a2_adds_exactly_the_self_socket_entry() {
        let data = stock_policy();
        // Baselines pinned to the shipped artifacts: regenerating
        // Stage A and the fixed Stage A.1 through the stage-
        // parameterized path must reproduce them byte-for-byte —
        // A.2 work must not perturb either.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a2(&mut p).expect("apply stage A.2");
        // Spec level: 16 described rules — the §6 set's 14 lines
        // (12 allows + 2 transitions) plus the A.1 noatsecure line
        // plus the A.2 self-socket line.
        assert_eq!(changes.added_rules.len(), 16);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r.starts_with("allow sovereignd sovereignd:unix_stream_socket")));
        let patched = serialize_prefix(&p);
        // The self-socket key is NEW: sovereignd is a freshly
        // allocated type, so no stock or §6/A.1 entry can already
        // hold (sovereignd, sovereignd, unix_stream_socket) — the
        // insert must APPEND, not merge, and the file grows by
        // exactly one 12-byte avtab entry over the fixed A.1.
        assert_eq!(patched.len(), stage_a1.len() + 12);
        assert_eq!(changes.avtab_after, 62_388);
        let lines = verify_stage_a2(&data, &patched).expect("verify a2");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // Exactly ONE (sovereignd, sovereignd, unix_stream_socket,
        // AVTAB_ALLOWED) entry, its datum the create_stream_socket
        // _perms set composed from THIS file's class table.
        let pp = parse_prefix(&patched).expect("reparse");
        assert_eq!(pp.avtab.nel, 62_388);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let uss = class_value(classes, "unix_stream_socket").unwrap();
        let hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == uss
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(hits.len(), 1, "exactly one self-socket entry");
        // Composed from the class table by name (socket common
        // values 1-7, 10, 12-20), the mask is 0x000FFA7F.
        let want = perm_mask(classes, commons, "unix_stream_socket", &A2_SOCKET_PERMS).unwrap();
        assert_eq!(want, 0x000F_FA7F);
        assert_eq!(hits[0].datum, AvtabDatum::Data(want));
        // Decoded back, the grant is exactly the macro set in
        // perm-value order — no name_bind, no connectto, no extra.
        let want_names: Vec<String> = A2_SOCKET_PERMS.iter().map(|s| s.to_string()).collect();
        assert_eq!(
            decode_mask(classes, commons, "unix_stream_socket", want),
            want_names
        );

        // A.2 vs A.1: symtabs and type-attr maps identical; the
        // avtab multiset differs by exactly the one self-socket
        // entry (proves an append, not a merge).
        let sp1 = parse_prefix(&stage_a1).expect("parse a1");
        assert_eq!(sp1.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp1.symtabs.len() {
            assert_eq!(sp1.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp1.type_attr_map, pp.type_attr_map);
        let mut rest: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for e in &sp1.avtab.entries {
            let pos = rest
                .iter()
                .position(|x| x == e)
                .expect("an A.1 entry is missing from the A.2 policy");
            rest.remove(pos);
        }
        assert_eq!(rest.len(), 1);
        assert_eq!(&rest[0], hits[0]);

        // The raw-bytes duplicate-key gate passes on the A.2
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.2 bytes");
    }

    #[test]
    fn stage_a3_adds_exactly_the_self_process_entry() {
        let data = stock_policy();
        // All three shipped baselines pinned: regenerating Stage
        // A, the fixed Stage A.1 and Stage A.2 through the stage-
        // parameterized path must reproduce them byte-for-byte —
        // A.3 work must not perturb any of them.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a3(&mut p).expect("apply stage A.3");
        // Spec level: 17 described rules — the A.2 set's 16 lines
        // plus the A.3 self-process line.
        assert_eq!(changes.added_rules.len(), 17);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r.starts_with("allow sovereignd sovereignd:process")));
        let patched = serialize_prefix(&p);
        // The self-process key is NEW (sovereignd's only A.2 self
        // entry is the unix_stream_socket one), so the insert
        // APPENDS: the file grows by exactly one 12-byte avtab
        // entry over Stage A.2 and the count reaches 62,389.
        assert_eq!(patched.len(), stage_a2.len() + 12);
        assert_eq!(changes.avtab_after, 62_389);
        let lines = verify_stage_a3(&data, &patched).expect("verify a3");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // Exactly ONE (sovereignd, sovereignd, process,
        // AVTAB_ALLOWED) entry, its datum the A.3 set composed
        // from THIS file's class table: vold's measured self set
        // (0x00277F35 — the stock (vold, vold, process) datum,
        // reproduced here from names) plus signal and sigkill.
        let pp = parse_prefix(&patched).expect("reparse");
        assert_eq!(pp.avtab.nel, 62_389);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let proc_cls = class_value(classes, "process").unwrap();
        let hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == proc_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(hits.len(), 1, "exactly one self-process entry");
        let vold = type_value(types, "vold").unwrap();
        let vold_datum = pp
            .avtab
            .entries
            .iter()
            .find(|e| {
                e.source_type as u32 == vold
                    && e.target_type as u32 == vold
                    && e.target_class as u32 == proc_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .map(|e| match e.datum {
                AvtabDatum::Data(d) => d,
                _ => panic!("expected a data datum"),
            })
            .expect("stock (vold, vold, process) entry");
        assert_eq!(vold_datum, 0x0027_7F35);
        let want = perm_mask(classes, commons, "process", &A3_PROCESS_PERMS).unwrap();
        assert_eq!(want, 0x0027_7F7D);
        assert_eq!(hits[0].datum, AvtabDatum::Data(want));
        // Decoded back, the grant is exactly the 17 names in
        // perm-value order (sigkill at value 4 precedes sigstop;
        // signal at value 7) — nothing more, nothing less.
        let want_names: Vec<String> = [
            "fork", "sigchld", "sigkill", "sigstop", "signull", "signal",
            "getsched", "setsched", "getsession", "getpgid", "setpgid",
            "getcap", "setcap", "getattr", "setexec", "setfscreate",
            "setrlimit",
        ]
        .iter()
        .map(|s| s.to_string())
        .collect();
        assert_eq!(
            decode_mask(classes, commons, "process", want),
            want_names
        );

        // A.3 vs A.2: identical symtabs and type-attr maps, and
        // the avtab multiset differs by exactly the one
        // self-process entry (an append, not a merge) — in
        // particular the (init, sovereignd, process) entry is
        // untouched by the A.3 insert.
        let sp2 = parse_prefix(&stage_a2).expect("parse a2");
        assert_eq!(sp2.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp2.symtabs.len() {
            assert_eq!(sp2.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp2.type_attr_map, pp.type_attr_map);
        let mut rest: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for e in &sp2.avtab.entries {
            let pos = rest
                .iter()
                .position(|x| x == e)
                .expect("an A.2 entry is missing from the A.3 policy");
            rest.remove(pos);
        }
        assert_eq!(rest.len(), 1);
        assert_eq!(&rest[0], hits[0]);

        // The raw-bytes duplicate-key gate passes on the A.3
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.3 bytes");
    }

    #[test]
    fn stage_a4_adds_exactly_the_self_capability_entry() {
        let data = stock_policy();
        // All four shipped baselines pinned: regenerating Stage
        // A, the fixed Stage A.1, Stage A.2 and Stage A.3 through
        // the stage-parameterized path must reproduce them
        // byte-for-byte — A.4 work must not perturb any of them.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a4(&mut p).expect("apply stage A.4");
        // Spec level: 18 described rules — the A.3 set's 17 lines
        // plus the A.4 self-capability line.
        assert_eq!(changes.added_rules.len(), 18);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:capability { dac_override dac_read_search }"));
        let patched = serialize_prefix(&p);
        // The self-capability key is NEW (sovereignd's A.3 self
        // entries are the unix_stream_socket and process ones),
        // so the insert APPENDS: the file grows by exactly one
        // 12-byte avtab entry over Stage A.3 and the count
        // reaches 62,390.
        assert_eq!(patched.len(), stage_a3.len() + 12);
        assert_eq!(changes.avtab_after, 62_390);
        let lines = verify_stage_a4(&data, &patched).expect("verify a4");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // Exactly ONE (sovereignd, sovereignd, capability,
        // AVTAB_ALLOWED) entry, its datum exactly the two DAC
        // bits composed from THIS file's class table: class
        // capability (no comkey) carries dac_override at value 2
        // and dac_read_search at value 3, so the mask is
        // 0x00000006 — and NOT any other bit of vold's 12-name
        // parity datum 0x08AC103F.
        let pp = parse_prefix(&patched).expect("reparse");
        assert_eq!(pp.avtab.nel, 62_390);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let cap_cls = class_value(classes, "capability").unwrap();
        let hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == cap_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(hits.len(), 1, "exactly one self-capability entry");
        let want = perm_mask(classes, commons, "capability", &A4_CAP_PERMS).unwrap();
        assert_eq!(want, 0x0000_0006);
        assert_eq!(hits[0].datum, AvtabDatum::Data(want));
        // Decoded back, the grant is exactly the two names in
        // perm-value order (dac_override=2 before
        // dac_read_search=3) — nothing more, nothing less.
        let want_names: Vec<String> = ["dac_override", "dac_read_search"]
            .iter()
            .map(|s| s.to_string())
            .collect();
        assert_eq!(
            decode_mask(classes, commons, "capability", want),
            want_names
        );

        // A.4 vs A.3: identical symtabs and type-attr maps, and
        // the avtab multiset differs by exactly the one
        // self-capability entry (an append, not a merge).
        let sp3 = parse_prefix(&stage_a3).expect("parse a3");
        assert_eq!(sp3.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp3.symtabs.len() {
            assert_eq!(sp3.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp3.type_attr_map, pp.type_attr_map);
        let mut rest: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for e in &sp3.avtab.entries {
            let pos = rest
                .iter()
                .position(|x| x == e)
                .expect("an A.3 entry is missing from the A.4 policy");
            rest.remove(pos);
        }
        assert_eq!(rest.len(), 1);
        assert_eq!(&rest[0], hits[0]);

        // The raw-bytes duplicate-key gate passes on the A.4
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.4 bytes");
    }

    #[test]
    fn stage_a5_merges_exactly_the_leg_a_bits() {
        let data = stock_policy();
        // All five shipped baselines pinned: regenerating Stage
        // A, the fixed Stage A.1, Stage A.2, Stage A.3 and Stage
        // A.4 through the stage-parameterized path must reproduce
        // them byte-for-byte — A.5 work must not perturb any.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );
        let mut p4 = parse_prefix(&data).expect("parse");
        apply_stage_a4(&mut p4).expect("apply stage A.4");
        let stage_a4 = serialize_prefix(&p4);
        assert_eq!(
            sha256_hex(&stage_a4),
            "2fcba8555fbe75d8a556419ca476aeed6ee4d06409826b324bd4937404432998"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a5(&mut p).expect("apply stage A.5");
        // Spec level: 20 described rules — the A.4 set's 18 lines
        // plus the two A.5 merge lines (described by their own
        // spec masks, not the merged results).
        assert_eq!(changes.added_rules.len(), 20);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd shell_data_file:file { setattr rename }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd shell_data_file:dir { remove_name }"));
        let patched = serialize_prefix(&p);
        // Both A.5 specs MERGE into the §6 Leg A entries, so the
        // file is exactly Stage A.4's size and the avtab count
        // does not move: 62,390, same as A.4.
        assert_eq!(patched.len(), stage_a4.len());
        assert_eq!(changes.avtab_after, 62_390);
        let lines = verify_stage_a5(&data, &patched).expect("verify a5");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // A.5 vs A.4, position by position: identical symtabs
        // and type-attr maps; the avtab has the same length and
        // differs at exactly TWO positions — the two Leg A
        // entries — where each new datum is old | added with
        // old & added == 0 (the merged bits were genuinely
        // absent, which is the Step-0 finding this stage rests
        // on: file { write create getattr open } 0x0004001C,
        // dir { write getattr add_name search } 0x12000014).
        let sp4 = parse_prefix(&stage_a4).expect("parse a4");
        let pp = parse_prefix(&patched).expect("reparse a5");
        assert_eq!(pp.avtab.nel, 62_390);
        assert_eq!(sp4.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp4.symtabs.len() {
            assert_eq!(sp4.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp4.type_attr_map, pp.type_attr_map);
        assert_eq!(sp4.avtab.entries.len(), pp.avtab.entries.len());
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let sdf = type_value(types, "shell_data_file").unwrap();
        let file_cls = class_value(classes, "file").unwrap();
        let dir_cls = class_value(classes, "dir").unwrap();
        // The added masks, composed from THIS file's class
        // tables: file setattr=6, rename=14 -> 0x00002020;
        // dir remove_name=27 -> 0x04000000.
        let added_file = perm_mask(classes, commons, "file", &A5_FILE_PERMS).unwrap();
        assert_eq!(added_file, 0x0000_2020);
        let added_dir = perm_mask(classes, commons, "dir", &A5_DIR_PERMS).unwrap();
        assert_eq!(added_dir, 0x0400_0000);
        let diffs: Vec<usize> = (0..sp4.avtab.entries.len())
            .filter(|&i| sp4.avtab.entries[i] != pp.avtab.entries[i])
            .collect();
        assert_eq!(diffs.len(), 2, "exactly the two Leg A entries change");
        let mut seen_file = false;
        let mut seen_dir = false;
        for &i in &diffs {
            let (old, new) = (&sp4.avtab.entries[i], &pp.avtab.entries[i]);
            // Same key, same rule kind — only the datum moved.
            assert_eq!(old.source_type, new.source_type);
            assert_eq!(old.target_type, new.target_type);
            assert_eq!(old.target_class, new.target_class);
            assert_eq!(old.specified, new.specified);
            assert_eq!(old.source_type as u32, sov);
            assert_eq!(old.target_type as u32, sdf);
            let (d_old, d_new) = match (&old.datum, &new.datum) {
                (AvtabDatum::Data(a), AvtabDatum::Data(b)) => (*a, *b),
                _ => panic!("expected data datums"),
            };
            if old.target_class as u32 == file_cls {
                seen_file = true;
                assert_eq!(d_old, 0x0004_001C);
                assert_eq!(d_old & added_file, 0, "file bits must be newly added");
                assert_eq!(d_old | added_file, d_new);
                assert_eq!(d_new, 0x0004_203C);
                assert_eq!(
                    decode_mask(classes, commons, "file", d_new),
                    vec!["write", "create", "getattr", "setattr", "rename", "open"]
                );
            } else if old.target_class as u32 == dir_cls {
                seen_dir = true;
                assert_eq!(d_old, 0x1200_0014);
                assert_eq!(d_old & added_dir, 0, "dir bit must be newly added");
                assert_eq!(d_old | added_dir, d_new);
                assert_eq!(d_new, 0x1600_0014);
                assert_eq!(
                    decode_mask(classes, commons, "dir", d_new),
                    vec!["write", "getattr", "add_name", "remove_name", "search"]
                );
            } else {
                panic!("unexpected entry changed at position {}", i);
            }
        }
        assert!(seen_file && seen_dir, "both Leg A entries must be the diffs");

        // The raw-bytes duplicate-key gate passes on the A.5
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.5 bytes");
    }

    #[test]
    fn stage_a6_adds_exactly_the_fifo_and_proc_dir_entries() {
        let data = stock_policy();
        // All six shipped baselines pinned: regenerating Stage
        // A, the fixed Stage A.1, Stage A.2, Stage A.3, Stage
        // A.4 and Stage A.5 through the stage-parameterized
        // path must reproduce them byte-for-byte — A.6 work
        // must not perturb any of them.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );
        let mut p4 = parse_prefix(&data).expect("parse");
        apply_stage_a4(&mut p4).expect("apply stage A.4");
        let stage_a4 = serialize_prefix(&p4);
        assert_eq!(
            sha256_hex(&stage_a4),
            "2fcba8555fbe75d8a556419ca476aeed6ee4d06409826b324bd4937404432998"
        );
        let mut p5 = parse_prefix(&data).expect("parse");
        apply_stage_a5(&mut p5).expect("apply stage A.5");
        let stage_a5 = serialize_prefix(&p5);
        assert_eq!(
            sha256_hex(&stage_a5),
            "63a14070422980fba8a57a76463435bbdc608ec11d53e594140527988d0c1c2f"
        );

        // Gate: both A.6 keys must be NEW in the A.5 policy —
        // sovereignd's A.5 self entries are the
        // unix_stream_socket, process and capability ones, so
        // neither (sovereignd, sovereignd, fifo_file) nor
        // (sovereignd, sovereignd, dir) may already exist. If
        // either did, the A.6 inserts would merge instead of
        // append and this stage's shape would be wrong.
        {
            let sp5 = parse_prefix(&stage_a5).expect("parse a5");
            let types = sym_types(&sp5).unwrap();
            let classes = sym_classes(&sp5).unwrap();
            let sov = type_value(types, "sovereignd").unwrap();
            let fifo_cls = class_value(classes, "fifo_file").unwrap();
            let dir_cls = class_value(classes, "dir").unwrap();
            for cls in [fifo_cls, dir_cls] {
                let hits = sp5
                    .avtab
                    .entries
                    .iter()
                    .filter(|e| {
                        e.source_type as u32 == sov
                            && e.target_type as u32 == sov
                            && e.target_class as u32 == cls
                            && e.specified == AVTAB_ALLOWED
                    })
                    .count();
                assert_eq!(hits, 0, "A.6 key must be new in A.5 (class {})", cls);
            }
        }

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a6(&mut p).expect("apply stage A.6");
        // Spec level: 22 described rules — the A.5 set's 20
        // lines plus the fifo_file and dir self-grants.
        assert_eq!(changes.added_rules.len(), 22);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:fifo_file { read write }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:dir { search }"));
        let patched = serialize_prefix(&p);
        // Both keys are NEW, so both inserts APPEND: the file
        // grows by exactly two 12-byte avtab entries over Stage
        // A.5 and the count reaches 62,392.
        assert_eq!(patched.len(), stage_a5.len() + 24);
        assert_eq!(changes.avtab_after, 62_392);
        let lines = verify_stage_a6(&data, &patched).expect("verify a6");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // Exactly ONE entry per A.6 key, each datum exactly the
        // composed set from THIS file's class tables:
        // fifo_file takes the `file` common: read=2, write=3,
        // so the mask is 0x00000006; dir carries search at
        // value 29, so the mask is 0x10000000.
        let pp = parse_prefix(&patched).expect("reparse");
        assert_eq!(pp.avtab.nel, 62_392);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let fifo_cls = class_value(classes, "fifo_file").unwrap();
        let dir_cls = class_value(classes, "dir").unwrap();
        let fifo_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == fifo_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(fifo_hits.len(), 1, "exactly one fifo_file entry");
        let fifo_hit = fifo_hits[0];
        let dir_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == dir_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(dir_hits.len(), 1, "exactly one dir entry");
        let dir_hit = dir_hits[0];
        let want_fifo = perm_mask(classes, commons, "fifo_file", &A6_FIFO_PERMS).unwrap();
        assert_eq!(want_fifo, 0x0000_0006);
        assert_eq!(fifo_hit.datum, AvtabDatum::Data(want_fifo));
        assert_eq!(
            decode_mask(classes, commons, "fifo_file", want_fifo),
            vec!["read", "write"]
        );
        let want_dir = perm_mask(classes, commons, "dir", &A6_DIR_PERMS).unwrap();
        assert_eq!(want_dir, 0x1000_0000);
        assert_eq!(dir_hit.datum, AvtabDatum::Data(want_dir));
        assert_eq!(
            decode_mask(classes, commons, "dir", want_dir),
            vec!["search"]
        );

        // A.6 vs A.5: identical symtabs and type-attr maps, and
        // the avtab multiset differs by exactly the two A.6
        // entries (appends, not merges).
        let sp5 = parse_prefix(&stage_a5).expect("parse a5");
        assert_eq!(sp5.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp5.symtabs.len() {
            assert_eq!(sp5.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp5.type_attr_map, pp.type_attr_map);
        let mut rest: Vec<AvtabEntry> = pp.avtab.entries.clone();
        for e in &sp5.avtab.entries {
            let pos = rest
                .iter()
                .position(|x| x == e)
                .expect("an A.5 entry is missing from the A.6 policy");
            rest.remove(pos);
        }
        assert_eq!(rest.len(), 2);
        assert!(rest.contains(fifo_hit));
        assert!(rest.contains(dir_hit));

        // The raw-bytes duplicate-key gate passes on the A.6
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.6 bytes");
    }

    #[test]
    fn stage_a7_merges_unlink_and_adds_the_lnk_file_entry() {
        let data = stock_policy();
        // All seven shipped baselines pinned: regenerating
        // Stage A, the fixed Stage A.1, Stage A.2, Stage A.3,
        // Stage A.4, Stage A.5 and Stage A.6 through the
        // stage-parameterized path must reproduce them
        // byte-for-byte — A.7 work must not perturb any.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );
        let mut p4 = parse_prefix(&data).expect("parse");
        apply_stage_a4(&mut p4).expect("apply stage A.4");
        let stage_a4 = serialize_prefix(&p4);
        assert_eq!(
            sha256_hex(&stage_a4),
            "2fcba8555fbe75d8a556419ca476aeed6ee4d06409826b324bd4937404432998"
        );
        let mut p5 = parse_prefix(&data).expect("parse");
        apply_stage_a5(&mut p5).expect("apply stage A.5");
        let stage_a5 = serialize_prefix(&p5);
        assert_eq!(
            sha256_hex(&stage_a5),
            "63a14070422980fba8a57a76463435bbdc608ec11d53e594140527988d0c1c2f"
        );
        let mut p6 = parse_prefix(&data).expect("parse");
        apply_stage_a6(&mut p6).expect("apply stage A.6");
        let stage_a6 = serialize_prefix(&p6);
        assert_eq!(
            sha256_hex(&stage_a6),
            "d6a062302f17bf03e3d41042cdf2bf68b3ef3682f19b7a66bc57bdee101d433a"
        );

        // The added masks, composed from THIS file's class
        // tables: file takes the `file` common with unlink=12,
        // so the mask is 0x00000800; lnk_file takes the same
        // common with read=2, so the mask is 0x00000002.
        let unlink_mask = {
            let sp6 = parse_prefix(&stage_a6).expect("parse a6");
            let classes = sym_classes(&sp6).unwrap();
            let commons = sym_commons(&sp6).unwrap();
            let m = perm_mask(classes, commons, "file", &A7_FILE_PERMS).unwrap();
            assert_eq!(m, 0x0000_0800);
            m
        };

        // Gates on the A.6 policy, checked BEFORE the merge
        // is trusted:
        // (1) the Leg A file entry exists exactly once, with
        //     the A.5 datum 0x0004203C, and the unlink bit is
        //     genuinely ABSENT from it — if it were already
        //     set, the merge would be a no-op and this
        //     stage's shape would be wrong;
        // (2) the (sovereignd, sovereignd, lnk_file) key is
        //     NEW in A.6 — if it already existed, the A.7
        //     insert would merge instead of append.
        {
            let sp6 = parse_prefix(&stage_a6).expect("parse a6");
            let types = sym_types(&sp6).unwrap();
            let classes = sym_classes(&sp6).unwrap();
            let sov = type_value(types, "sovereignd").unwrap();
            let sdf = type_value(types, "shell_data_file").unwrap();
            let file_cls = class_value(classes, "file").unwrap();
            let lnk_cls = class_value(classes, "lnk_file").unwrap();
            let file_hits: Vec<&AvtabEntry> = sp6
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == sdf
                        && e.target_class as u32 == file_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .collect();
            assert_eq!(file_hits.len(), 1, "exactly one Leg A file entry in A.6");
            let d6 = match &file_hits[0].datum {
                AvtabDatum::Data(d) => *d,
                _ => panic!("expected a data datum"),
            };
            assert_eq!(d6, 0x0004_203C);
            assert_eq!(d6 & unlink_mask, 0, "unlink bit must be absent in A.6");
            let lnk_hits = sp6
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == sov
                        && e.target_class as u32 == lnk_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .count();
            assert_eq!(lnk_hits, 0, "lnk_file key must be new in A.6");
        }

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a7(&mut p).expect("apply stage A.7");
        // Spec level: 24 described rules — the A.6 set's 22
        // lines plus the unlink merge line and the lnk_file
        // line (each described by its own spec mask).
        assert_eq!(changes.added_rules.len(), 24);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd shell_data_file:file { unlink }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:lnk_file { read }"));
        let patched = serialize_prefix(&p);
        // The file spec merges and the lnk_file spec appends:
        // the file grows by exactly one 12-byte avtab entry
        // over Stage A.6 and the count reaches 62,393.
        assert_eq!(patched.len(), stage_a6.len() + 12);
        assert_eq!(changes.avtab_after, 62_393);
        let lines = verify_stage_a7(&data, &patched).expect("verify a7");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // A.7's two landing spots, read back from the parsed
        // output:
        // (1) the Leg A file entry: datum is old | unlink
        //     with old & unlink == 0 (disjoint), i.e.
        //     0x0004203C | 0x00000800 = 0x0004283C, decoding
        //     to exactly the seven names;
        // (2) exactly ONE (sovereignd, sovereignd, lnk_file)
        //     entry, datum exactly the composed { read }.
        let pp = parse_prefix(&patched).expect("reparse a7");
        assert_eq!(pp.avtab.nel, 62_393);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let sdf = type_value(types, "shell_data_file").unwrap();
        let file_cls = class_value(classes, "file").unwrap();
        let lnk_cls = class_value(classes, "lnk_file").unwrap();
        let file_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sdf
                    && e.target_class as u32 == file_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(file_hits.len(), 1, "exactly one Leg A file entry in A.7");
        let d7 = match &file_hits[0].datum {
            AvtabDatum::Data(d) => *d,
            _ => panic!("expected a data datum"),
        };
        assert_eq!(0x0004_203Cu32 & unlink_mask, 0, "merge must be disjoint");
        assert_eq!(d7, 0x0004_203C | unlink_mask);
        assert_eq!(d7, 0x0004_283C);
        assert_eq!(
            decode_mask(classes, commons, "file", d7),
            vec!["write", "create", "getattr", "setattr", "unlink", "rename", "open"]
        );
        let lnk_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == lnk_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(lnk_hits.len(), 1, "exactly one lnk_file entry in A.7");
        let lnk_hit = lnk_hits[0];
        let want_lnk = perm_mask(classes, commons, "lnk_file", &A7_LNK_PERMS).unwrap();
        assert_eq!(want_lnk, 0x0000_0002);
        assert_eq!(lnk_hit.datum, AvtabDatum::Data(want_lnk));
        assert_eq!(
            decode_mask(classes, commons, "lnk_file", want_lnk),
            vec!["read"]
        );

        // A.7 vs A.6: identical symtabs and type-attr maps;
        // the avtab is A.6's entries with exactly ONE position
        // changed (the Leg A file entry, datum merged) plus
        // exactly ONE appended entry (the lnk_file grant).
        // Position note: apply_stage inserts the allow specs
        // in stage order and the two §6 type_transitions
        // LAST, so every stage's avtab ends with the two
        // transition entries and a stage's own appends sit
        // immediately before them — the lnk entry is at
        // A.6's old transition slot, not at the very end.
        let sp6 = parse_prefix(&stage_a6).expect("parse a6");
        assert_eq!(sp6.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp6.symtabs.len() {
            assert_eq!(sp6.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp6.type_attr_map, pp.type_attr_map);
        assert_eq!(pp.avtab.entries.len(), sp6.avtab.entries.len() + 1);
        // The two §6 transitions still close the avtab,
        // unchanged; the appended lnk entry sits immediately
        // before them.
        let n6 = sp6.avtab.entries.len();
        assert_eq!(pp.avtab.entries[pp.avtab.entries.len() - 2], sp6.avtab.entries[n6 - 2]);
        assert_eq!(pp.avtab.entries[pp.avtab.entries.len() - 1], sp6.avtab.entries[n6 - 1]);
        assert_eq!(pp.avtab.entries[n6 - 2], *lnk_hit);
        let diffs: Vec<usize> = (0..n6 - 2)
            .filter(|&i| sp6.avtab.entries[i] != pp.avtab.entries[i])
            .collect();
        assert_eq!(diffs.len(), 1, "exactly the Leg A file entry changes");
        let (old, new) = (&sp6.avtab.entries[diffs[0]], &pp.avtab.entries[diffs[0]]);
        assert_eq!(old.source_type, new.source_type);
        assert_eq!(old.target_type, new.target_type);
        assert_eq!(old.target_class, new.target_class);
        assert_eq!(old.specified, new.specified);
        assert_eq!(*new, *file_hits[0]);

        // The raw-bytes duplicate-key gate passes on the A.7
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.7 bytes");
    }

    #[test]
    fn stage_a8_adds_the_toolbox_entries_and_merges_ioctl() {
        let data = stock_policy();
        // All eight shipped baselines pinned: regenerating
        // Stage A, the fixed Stage A.1, Stage A.2, Stage A.3,
        // Stage A.4, Stage A.5, Stage A.6 and Stage A.7 through
        // the stage-parameterized path must reproduce them
        // byte-for-byte — A.8 work must not perturb any.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );
        let mut p4 = parse_prefix(&data).expect("parse");
        apply_stage_a4(&mut p4).expect("apply stage A.4");
        let stage_a4 = serialize_prefix(&p4);
        assert_eq!(
            sha256_hex(&stage_a4),
            "2fcba8555fbe75d8a556419ca476aeed6ee4d06409826b324bd4937404432998"
        );
        let mut p5 = parse_prefix(&data).expect("parse");
        apply_stage_a5(&mut p5).expect("apply stage A.5");
        let stage_a5 = serialize_prefix(&p5);
        assert_eq!(
            sha256_hex(&stage_a5),
            "63a14070422980fba8a57a76463435bbdc608ec11d53e594140527988d0c1c2f"
        );
        let mut p6 = parse_prefix(&data).expect("parse");
        apply_stage_a6(&mut p6).expect("apply stage A.6");
        let stage_a6 = serialize_prefix(&p6);
        assert_eq!(
            sha256_hex(&stage_a6),
            "d6a062302f17bf03e3d41042cdf2bf68b3ef3682f19b7a66bc57bdee101d433a"
        );
        let mut p7 = parse_prefix(&data).expect("parse");
        apply_stage_a7(&mut p7).expect("apply stage A.7");
        let stage_a7 = serialize_prefix(&p7);
        assert_eq!(
            sha256_hex(&stage_a7),
            "302c1151877f5e5dbf5c9b48ff6429f00b7554e57f71fa94ff881a3c992d9d40"
        );

        // The added masks, composed from THIS file's class
        // tables: the toolbox set composes datum 0x02040012,
        // decoding to exactly read/getattr/open/
        // execute_no_trans — Leg D's (sovereignd, shell_exec,
        // file) datum in A.7 is 0x02044412, and the toolbox
        // datum is exactly that minus the map and execute
        // bits no log names on the toolbox path. The fifo
        // ioctl mask is 0x00000001 (fifo_file takes the
        // `file` common, ioctl=1).
        let (toolbox_mask, ioctl_mask) = {
            let sp7 = parse_prefix(&stage_a7).expect("parse a7");
            let types = sym_types(&sp7).unwrap();
            let classes = sym_classes(&sp7).unwrap();
            let commons = sym_commons(&sp7).unwrap();
            let tb = perm_mask(classes, commons, "file", &A8_TOOLBOX_PERMS).unwrap();
            assert_eq!(tb, 0x0204_0012);
            assert_eq!(
                decode_mask(classes, commons, "file", tb),
                vec!["read", "getattr", "open", "execute_no_trans"]
            );
            let sov = type_value(types, "sovereignd").unwrap();
            let se = type_value(types, "shell_exec").unwrap();
            let file_cls = class_value(classes, "file").unwrap();
            let legd: Vec<&AvtabEntry> = sp7
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == se
                        && e.target_class as u32 == file_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .collect();
            assert_eq!(legd.len(), 1, "exactly one Leg D shell_exec entry in A.7");
            let legd_datum = match &legd[0].datum {
                AvtabDatum::Data(d) => *d,
                _ => panic!("expected a data datum"),
            };
            assert_eq!(legd_datum, 0x0204_4412);
            assert_eq!(
                decode_mask(classes, commons, "file", legd_datum & !tb),
                vec!["map", "execute"]
            );
            let fi = perm_mask(classes, commons, "fifo_file", &A8_FIFO_PERMS).unwrap();
            assert_eq!(fi, 0x0000_0001);
            (tb, fi)
        };

        // Gates on the A.7 policy, checked BEFORE the merge
        // is trusted:
        // (1) both toolbox keys are NEW in A.7 — if either
        //     already existed, its A.8 insert would merge
        //     instead of append;
        // (2) the (sovereignd, sovereignd, fifo_file) entry
        //     exists exactly once, with the A.6/A.7 datum
        //     0x00000006, and the ioctl bit is genuinely
        //     ABSENT from it — if it were already set, the
        //     merge would be a no-op and this stage's shape
        //     would be wrong.
        {
            let sp7 = parse_prefix(&stage_a7).expect("parse a7");
            let types = sym_types(&sp7).unwrap();
            let classes = sym_classes(&sp7).unwrap();
            let sov = type_value(types, "sovereignd").unwrap();
            let file_cls = class_value(classes, "file").unwrap();
            let fifo_cls = class_value(classes, "fifo_file").unwrap();
            for tname in ["toolbox_exec", "vendor_toolbox_exec"] {
                let t = type_value(types, tname).unwrap();
                let hits = sp7
                    .avtab
                    .entries
                    .iter()
                    .filter(|e| {
                        e.source_type as u32 == sov
                            && e.target_type as u32 == t
                            && e.target_class as u32 == file_cls
                            && e.specified == AVTAB_ALLOWED
                    })
                    .count();
                assert_eq!(hits, 0, "{} key must be new in A.7", tname);
            }
            let fifo_hits: Vec<&AvtabEntry> = sp7
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == sov
                        && e.target_class as u32 == fifo_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .collect();
            assert_eq!(fifo_hits.len(), 1, "exactly one fifo_file entry in A.7");
            let d7 = match &fifo_hits[0].datum {
                AvtabDatum::Data(d) => *d,
                _ => panic!("expected a data datum"),
            };
            assert_eq!(d7, 0x0000_0006);
            assert_eq!(d7 & ioctl_mask, 0, "ioctl bit must be absent in A.7");
        }

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a8(&mut p).expect("apply stage A.8");
        // Spec level: 27 described rules — the A.7 set's 24
        // lines plus the two toolbox lines and the fifo
        // ioctl merge line (each described by its own spec
        // mask).
        assert_eq!(changes.added_rules.len(), 27);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd toolbox_exec:file { read getattr open execute_no_trans }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd vendor_toolbox_exec:file { read getattr open execute_no_trans }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:fifo_file { ioctl }"));
        let patched = serialize_prefix(&p);
        // The two toolbox specs append and the fifo spec
        // merges: the file grows by exactly two 12-byte avtab
        // entries over Stage A.7 and the count reaches 62,395.
        assert_eq!(patched.len(), stage_a7.len() + 24);
        assert_eq!(changes.avtab_after, 62_395);
        let lines = verify_stage_a8(&data, &patched).expect("verify a8");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // A.8's three landing spots, read back from the
        // parsed output:
        // (1) exactly ONE entry per toolbox key, each datum
        //     exactly the composed toolbox mask;
        // (2) the fifo entry: datum is old | ioctl with
        //     old & ioctl == 0 (disjoint), i.e. 0x00000006 |
        //     0x00000001 = 0x00000007, decoding to exactly
        //     the three names.
        let pp = parse_prefix(&patched).expect("reparse a8");
        assert_eq!(pp.avtab.nel, 62_395);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let file_cls = class_value(classes, "file").unwrap();
        let fifo_cls = class_value(classes, "fifo_file").unwrap();
        let mut toolbox_hits: Vec<&AvtabEntry> = Vec::new();
        for tname in ["toolbox_exec", "vendor_toolbox_exec"] {
            let t = type_value(types, tname).unwrap();
            let hits: Vec<&AvtabEntry> = pp
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == t
                        && e.target_class as u32 == file_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .collect();
            assert_eq!(hits.len(), 1, "exactly one {} entry in A.8", tname);
            assert_eq!(hits[0].datum, AvtabDatum::Data(toolbox_mask));
            toolbox_hits.push(hits[0]);
        }
        assert_eq!(
            decode_mask(classes, commons, "file", toolbox_mask),
            vec!["read", "getattr", "open", "execute_no_trans"]
        );
        let fifo_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == fifo_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(fifo_hits.len(), 1, "exactly one fifo_file entry in A.8");
        let d8 = match &fifo_hits[0].datum {
            AvtabDatum::Data(d) => *d,
            _ => panic!("expected a data datum"),
        };
        assert_eq!(0x0000_0006u32 & ioctl_mask, 0, "merge must be disjoint");
        assert_eq!(d8, 0x0000_0006 | ioctl_mask);
        assert_eq!(d8, 0x0000_0007);
        assert_eq!(
            decode_mask(classes, commons, "fifo_file", d8),
            vec!["ioctl", "read", "write"]
        );

        // A.8 vs A.7: identical symtabs and type-attr maps;
        // the avtab is A.7's entries with exactly ONE position
        // changed (the fifo entry, datum merged) plus exactly
        // TWO appended entries, in spec order (the
        // toolbox_exec grant, then vendor_toolbox_exec).
        // Position note (same construction as every stage):
        // apply_stage inserts the allow specs in stage order
        // and the two §6 type_transitions LAST, so the
        // appended toolbox entries sit immediately before the
        // two transition entries that close the avtab.
        let sp7 = parse_prefix(&stage_a7).expect("parse a7");
        assert_eq!(sp7.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp7.symtabs.len() {
            assert_eq!(sp7.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp7.type_attr_map, pp.type_attr_map);
        assert_eq!(pp.avtab.entries.len(), sp7.avtab.entries.len() + 2);
        let n7 = sp7.avtab.entries.len();
        assert_eq!(pp.avtab.entries[pp.avtab.entries.len() - 2], sp7.avtab.entries[n7 - 2]);
        assert_eq!(pp.avtab.entries[pp.avtab.entries.len() - 1], sp7.avtab.entries[n7 - 1]);
        assert_eq!(pp.avtab.entries[n7 - 2], *toolbox_hits[0]);
        assert_eq!(pp.avtab.entries[n7 - 1], *toolbox_hits[1]);
        let diffs: Vec<usize> = (0..n7 - 2)
            .filter(|&i| sp7.avtab.entries[i] != pp.avtab.entries[i])
            .collect();
        assert_eq!(diffs.len(), 1, "exactly the fifo entry changes");
        let (old, new) = (&sp7.avtab.entries[diffs[0]], &pp.avtab.entries[diffs[0]]);
        assert_eq!(old.source_type, new.source_type);
        assert_eq!(old.target_type, new.target_type);
        assert_eq!(old.target_class, new.target_class);
        assert_eq!(old.specified, new.specified);
        assert_eq!(*new, *fifo_hits[0]);

        // The raw-bytes duplicate-key gate passes on the A.8
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.8 bytes");
    }

    #[test]
    fn stage_a9_merges_execute_and_map_into_the_toolbox_entries() {
        let data = stock_policy();
        // All nine shipped baselines pinned: regenerating
        // Stage A, the fixed Stage A.1, Stage A.2, Stage A.3,
        // Stage A.4, Stage A.5, Stage A.6, Stage A.7 and
        // Stage A.8 through the stage-parameterized path must
        // reproduce them byte-for-byte — A.9 work must not
        // perturb any.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );
        let mut p4 = parse_prefix(&data).expect("parse");
        apply_stage_a4(&mut p4).expect("apply stage A.4");
        let stage_a4 = serialize_prefix(&p4);
        assert_eq!(
            sha256_hex(&stage_a4),
            "2fcba8555fbe75d8a556419ca476aeed6ee4d06409826b324bd4937404432998"
        );
        let mut p5 = parse_prefix(&data).expect("parse");
        apply_stage_a5(&mut p5).expect("apply stage A.5");
        let stage_a5 = serialize_prefix(&p5);
        assert_eq!(
            sha256_hex(&stage_a5),
            "63a14070422980fba8a57a76463435bbdc608ec11d53e594140527988d0c1c2f"
        );
        let mut p6 = parse_prefix(&data).expect("parse");
        apply_stage_a6(&mut p6).expect("apply stage A.6");
        let stage_a6 = serialize_prefix(&p6);
        assert_eq!(
            sha256_hex(&stage_a6),
            "d6a062302f17bf03e3d41042cdf2bf68b3ef3682f19b7a66bc57bdee101d433a"
        );
        let mut p7 = parse_prefix(&data).expect("parse");
        apply_stage_a7(&mut p7).expect("apply stage A.7");
        let stage_a7 = serialize_prefix(&p7);
        assert_eq!(
            sha256_hex(&stage_a7),
            "302c1151877f5e5dbf5c9b48ff6429f00b7554e57f71fa94ff881a3c992d9d40"
        );
        let mut p8 = parse_prefix(&data).expect("parse");
        apply_stage_a8(&mut p8).expect("apply stage A.8");
        let stage_a8 = serialize_prefix(&p8);
        assert_eq!(
            sha256_hex(&stage_a8),
            "eaac03f5427dc769a835e74cb8448d489e88908225ede864671fd47bd92096ed"
        );

        // The added mask, composed from THIS file's class
        // tables: { execute map } composes datum 0x00004400,
        // decoding to exactly map/execute — precisely the
        // two bits Leg D's (sovereignd, shell_exec, file)
        // datum 0x02044412 carries beyond the A.8 toolbox
        // datum 0x02040012 (the latter asserted in the A.8
        // test; the disjointness is asserted below).
        let a9_mask = {
            let sp8 = parse_prefix(&stage_a8).expect("parse a8");
            let classes = sym_classes(&sp8).unwrap();
            let commons = sym_commons(&sp8).unwrap();
            let m = perm_mask(classes, commons, "file", &A9_TOOLBOX_PERMS).unwrap();
            assert_eq!(m, 0x0000_4400);
            assert_eq!(
                decode_mask(classes, commons, "file", m),
                vec!["map", "execute"]
            );
            m
        };
        assert_eq!(0x0204_0012u32 & a9_mask, 0, "merge must be disjoint");
        assert_eq!(0x0204_0012u32 | a9_mask, 0x0204_4412);

        // Gate on the A.8 policy, checked BEFORE the merge
        // is trusted: both toolbox keys exist in A.8 exactly
        // once each, with the A.8 datum 0x02040012 — if a
        // key were missing the A.9 insert would append
        // instead of merge, and if the datum already carried
        // either bit the merge would be a no-op; either way
        // this stage's shape would be wrong.
        {
            let sp8 = parse_prefix(&stage_a8).expect("parse a8");
            let types = sym_types(&sp8).unwrap();
            let classes = sym_classes(&sp8).unwrap();
            let sov = type_value(types, "sovereignd").unwrap();
            let file_cls = class_value(classes, "file").unwrap();
            for tname in ["toolbox_exec", "vendor_toolbox_exec"] {
                let t = type_value(types, tname).unwrap();
                let hits: Vec<&AvtabEntry> = sp8
                    .avtab
                    .entries
                    .iter()
                    .filter(|e| {
                        e.source_type as u32 == sov
                            && e.target_type as u32 == t
                            && e.target_class as u32 == file_cls
                            && e.specified == AVTAB_ALLOWED
                    })
                    .collect();
                assert_eq!(hits.len(), 1, "exactly one {} entry in A.8", tname);
                let d8 = match &hits[0].datum {
                    AvtabDatum::Data(d) => *d,
                    _ => panic!("expected a data datum"),
                };
                assert_eq!(d8, 0x0204_0012);
                assert_eq!(d8 & a9_mask, 0, "execute/map bits must be absent in A.8");
            }
        }

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a9(&mut p).expect("apply stage A.9");
        // Spec level: 29 described rules — the A.8 set's 27
        // lines plus the two toolbox merge lines (each
        // described by its own spec mask).
        assert_eq!(changes.added_rules.len(), 29);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd toolbox_exec:file { map execute }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd vendor_toolbox_exec:file { map execute }"));
        let patched = serialize_prefix(&p);
        // Both A.9 specs merge: the file is exactly Stage
        // A.8's size and the count stays 62,395.
        assert_eq!(patched.len(), stage_a8.len());
        assert_eq!(changes.avtab_after, 62_395);
        let lines = verify_stage_a9(&data, &patched).expect("verify a9");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // A.9's two landing spots, read back from the parsed
        // output: exactly ONE entry per toolbox key, each
        // datum exactly old | a9_mask = 0x02044412, decoding
        // to exactly the six names — the same value as
        // Leg D's shell_exec datum.
        let pp = parse_prefix(&patched).expect("reparse a9");
        assert_eq!(pp.avtab.nel, 62_395);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let file_cls = class_value(classes, "file").unwrap();
        let mut toolbox_hits: Vec<&AvtabEntry> = Vec::new();
        for tname in ["toolbox_exec", "vendor_toolbox_exec"] {
            let t = type_value(types, tname).unwrap();
            let hits: Vec<&AvtabEntry> = pp
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == t
                        && e.target_class as u32 == file_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .collect();
            assert_eq!(hits.len(), 1, "exactly one {} entry in A.9", tname);
            assert_eq!(hits[0].datum, AvtabDatum::Data(0x0204_4412));
            toolbox_hits.push(hits[0]);
        }
        assert_eq!(
            decode_mask(classes, commons, "file", 0x0204_4412),
            vec!["read", "getattr", "map", "execute", "open", "execute_no_trans"]
        );

        // A.9 vs A.8: identical symtabs and type-attr maps;
        // the avtab has the SAME length and differs at
        // exactly TWO positions — the two toolbox entries,
        // each datum merged in place. Position note (same
        // construction as every stage): the toolbox entries
        // sit immediately before the two §6 type_transition
        // entries that close the avtab, and the transitions
        // are unchanged.
        let sp8 = parse_prefix(&stage_a8).expect("parse a8");
        assert_eq!(sp8.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp8.symtabs.len() {
            assert_eq!(sp8.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp8.type_attr_map, pp.type_attr_map);
        assert_eq!(pp.avtab.entries.len(), sp8.avtab.entries.len());
        let n8 = sp8.avtab.entries.len();
        assert_eq!(pp.avtab.entries[n8 - 2], sp8.avtab.entries[n8 - 2]);
        assert_eq!(pp.avtab.entries[n8 - 1], sp8.avtab.entries[n8 - 1]);
        assert_eq!(pp.avtab.entries[n8 - 4], *toolbox_hits[0]);
        assert_eq!(pp.avtab.entries[n8 - 3], *toolbox_hits[1]);
        let diffs: Vec<usize> = (0..n8)
            .filter(|&i| sp8.avtab.entries[i] != pp.avtab.entries[i])
            .collect();
        assert_eq!(diffs, vec![n8 - 4, n8 - 3], "exactly the two toolbox entries change");
        for &i in &diffs {
            let (old, new) = (&sp8.avtab.entries[i], &pp.avtab.entries[i]);
            assert_eq!(old.source_type, new.source_type);
            assert_eq!(old.target_type, new.target_type);
            assert_eq!(old.target_class, new.target_class);
            assert_eq!(old.specified, new.specified);
        }

        // The raw-bytes duplicate-key gate passes on the A.9
        // output (also exercised as verify check (f) above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.9 bytes");
    }

    #[test]
    fn stage_a10_merges_getattr_and_adds_self_file_and_sysdata_entries() {
        let data = stock_policy();
        // All ten shipped baselines pinned: regenerating
        // Stage A, the fixed Stage A.1, Stage A.2 through
        // Stage A.9 through the stage-parameterized path
        // must reproduce them byte-for-byte — A.10 work
        // must not perturb any.
        let mut pa = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut pa, false).expect("apply stage A");
        let stage_a = serialize_prefix(&pa);
        assert_eq!(
            sha256_hex(&stage_a),
            "ee64ddae42b9e08a03b92a419954988b8c8910c489d2439ea711ffa3dbcaace4"
        );
        let mut p1 = parse_prefix(&data).expect("parse");
        apply_stage_a(&mut p1, true).expect("apply stage A.1");
        let stage_a1 = serialize_prefix(&p1);
        assert_eq!(
            sha256_hex(&stage_a1),
            "a268af8a5552c62d62caade3cc1ae9abadf76524579c6b590a27e7b9a7501e79"
        );
        let mut p2 = parse_prefix(&data).expect("parse");
        apply_stage_a2(&mut p2).expect("apply stage A.2");
        let stage_a2 = serialize_prefix(&p2);
        assert_eq!(
            sha256_hex(&stage_a2),
            "5ac3fffc18d45b164e3c8b022ed1907b932bf743f918df637829020651a8c38f"
        );
        let mut p3 = parse_prefix(&data).expect("parse");
        apply_stage_a3(&mut p3).expect("apply stage A.3");
        let stage_a3 = serialize_prefix(&p3);
        assert_eq!(
            sha256_hex(&stage_a3),
            "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
        );
        let mut p4 = parse_prefix(&data).expect("parse");
        apply_stage_a4(&mut p4).expect("apply stage A.4");
        let stage_a4 = serialize_prefix(&p4);
        assert_eq!(
            sha256_hex(&stage_a4),
            "2fcba8555fbe75d8a556419ca476aeed6ee4d06409826b324bd4937404432998"
        );
        let mut p5 = parse_prefix(&data).expect("parse");
        apply_stage_a5(&mut p5).expect("apply stage A.5");
        let stage_a5 = serialize_prefix(&p5);
        assert_eq!(
            sha256_hex(&stage_a5),
            "63a14070422980fba8a57a76463435bbdc608ec11d53e594140527988d0c1c2f"
        );
        let mut p6 = parse_prefix(&data).expect("parse");
        apply_stage_a6(&mut p6).expect("apply stage A.6");
        let stage_a6 = serialize_prefix(&p6);
        assert_eq!(
            sha256_hex(&stage_a6),
            "d6a062302f17bf03e3d41042cdf2bf68b3ef3682f19b7a66bc57bdee101d433a"
        );
        let mut p7 = parse_prefix(&data).expect("parse");
        apply_stage_a7(&mut p7).expect("apply stage A.7");
        let stage_a7 = serialize_prefix(&p7);
        assert_eq!(
            sha256_hex(&stage_a7),
            "302c1151877f5e5dbf5c9b48ff6429f00b7554e57f71fa94ff881a3c992d9d40"
        );
        let mut p8 = parse_prefix(&data).expect("parse");
        apply_stage_a8(&mut p8).expect("apply stage A.8");
        let stage_a8 = serialize_prefix(&p8);
        assert_eq!(
            sha256_hex(&stage_a8),
            "eaac03f5427dc769a835e74cb8448d489e88908225ede864671fd47bd92096ed"
        );
        let mut p9 = parse_prefix(&data).expect("parse");
        apply_stage_a9(&mut p9).expect("apply stage A.9");
        let stage_a9 = serialize_prefix(&p9);
        assert_eq!(
            sha256_hex(&stage_a9),
            "1aae136e4fd77e097ac3238d01591c80251eea21a92d2bce3c33bfcb222d38c0"
        );

        // The added masks, composed from THIS file's class
        // tables: fifo_file { getattr } composes 0x00000010
        // (fifo_file takes the `file` common); the self file
        // set { read getattr open } composes 0x00040012;
        // dir { search } composes 0x10000000; the
        // system_data_file file set is the same { read
        // getattr open } mask on the file class.
        let (getattr_mask, self_file_mask, sysdata_dir_mask) = {
            let sp9 = parse_prefix(&stage_a9).expect("parse a9");
            let classes = sym_classes(&sp9).unwrap();
            let commons = sym_commons(&sp9).unwrap();
            let g = perm_mask(classes, commons, "fifo_file", &A10_FIFO_PERMS).unwrap();
            assert_eq!(g, 0x0000_0010);
            let sf = perm_mask(classes, commons, "file", &A10_SELF_FILE_PERMS).unwrap();
            assert_eq!(sf, 0x0004_0012);
            assert_eq!(
                decode_mask(classes, commons, "file", sf),
                vec!["read", "getattr", "open"]
            );
            let sd = perm_mask(classes, commons, "dir", &A10_SYSDATA_DIR_PERMS).unwrap();
            assert_eq!(sd, 0x1000_0000);
            let sdf = perm_mask(classes, commons, "file", &A10_SYSDATA_FILE_PERMS).unwrap();
            assert_eq!(sdf, sf);
            (g, sf, sd)
        };
        assert_eq!(0x0000_0007u32 & getattr_mask, 0, "merge must be disjoint");
        assert_eq!(0x0000_0007u32 | getattr_mask, 0x0000_0017);

        // Gates on the A.9 policy, checked BEFORE the merge
        // is trusted:
        // (1) the (sovereignd, sovereignd, fifo_file) entry
        //     exists exactly once, with the A.8/A.9 datum
        //     0x00000007, and the getattr bit is genuinely
        //     ABSENT from it;
        // (2) the (sovereignd, sovereignd, file) key is NEW
        //     in A.9 — if it already existed, the A.10
        //     insert would merge instead of append;
        // (3) sovereignd -> system_data_file has NO entry
        //     of any class in A.9 (the Step-0 inspection
        //     this stage's FEATURE-REQUIRED additions rest
        //     on), so both A.10 system_data specs append.
        {
            let sp9 = parse_prefix(&stage_a9).expect("parse a9");
            let types = sym_types(&sp9).unwrap();
            let classes = sym_classes(&sp9).unwrap();
            let sov = type_value(types, "sovereignd").unwrap();
            let sdf = type_value(types, "system_data_file").unwrap();
            let fifo_cls = class_value(classes, "fifo_file").unwrap();
            let file_cls = class_value(classes, "file").unwrap();
            let fifo_hits: Vec<&AvtabEntry> = sp9
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == sov
                        && e.target_class as u32 == fifo_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .collect();
            assert_eq!(fifo_hits.len(), 1, "exactly one fifo_file entry in A.9");
            let d9 = match &fifo_hits[0].datum {
                AvtabDatum::Data(d) => *d,
                _ => panic!("expected a data datum"),
            };
            assert_eq!(d9, 0x0000_0007);
            assert_eq!(d9 & getattr_mask, 0, "getattr bit must be absent in A.9");
            let self_file_hits = sp9
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov
                        && e.target_type as u32 == sov
                        && e.target_class as u32 == file_cls
                        && e.specified == AVTAB_ALLOWED
                })
                .count();
            assert_eq!(self_file_hits, 0, "self file key must be new in A.9");
            let sysdata_hits = sp9
                .avtab
                .entries
                .iter()
                .filter(|e| {
                    e.source_type as u32 == sov && e.target_type as u32 == sdf
                })
                .count();
            assert_eq!(sysdata_hits, 0, "no sovereignd -> system_data_file entries in A.9");
        }

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a10(&mut p).expect("apply stage A.10");
        // Spec level: 33 described rules — the A.9 set's 29
        // lines plus the four A.10 lines (each described by
        // its own spec mask).
        assert_eq!(changes.added_rules.len(), 33);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:fifo_file { getattr }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd sovereignd:file { read getattr open }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd system_data_file:dir { search }"));
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "allow sovereignd system_data_file:file { read getattr open }"));
        let patched = serialize_prefix(&p);
        // The fifo spec merges and the other three append:
        // the file grows by exactly three 12-byte avtab
        // entries over Stage A.9 and the count reaches
        // 62,398.
        assert_eq!(patched.len(), stage_a9.len() + 36);
        assert_eq!(changes.avtab_after, 62_398);
        let lines = verify_stage_a10(&data, &patched).expect("verify a10");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 9);
        assert!(checks.iter().all(|l| l.contains("PASS")));

        // A.10's four landing spots, read back from the
        // parsed output:
        // (1) the fifo entry: datum is old | getattr with
        //     old & getattr == 0 (disjoint), i.e.
        //     0x00000007 | 0x00000010 = 0x00000017, decoding
        //     to exactly the four names;
        // (2) exactly ONE (sovereignd, sovereignd, file)
        //     entry, datum exactly the composed self-file
        //     mask 0x00040012;
        // (3) exactly ONE (sovereignd, system_data_file,
        //     dir) entry, datum exactly { search };
        // (4) exactly ONE (sovereignd, system_data_file,
        //     file) entry, datum exactly the composed
        //     { read getattr open } mask.
        let pp = parse_prefix(&patched).expect("reparse a10");
        assert_eq!(pp.avtab.nel, 62_398);
        let types = sym_types(&pp).unwrap();
        let classes = sym_classes(&pp).unwrap();
        let commons = sym_commons(&pp).unwrap();
        let sov = type_value(types, "sovereignd").unwrap();
        let sdf = type_value(types, "system_data_file").unwrap();
        let fifo_cls = class_value(classes, "fifo_file").unwrap();
        let file_cls = class_value(classes, "file").unwrap();
        let dir_cls = class_value(classes, "dir").unwrap();
        let fifo_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == fifo_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(fifo_hits.len(), 1, "exactly one fifo_file entry in A.10");
        let d10 = match &fifo_hits[0].datum {
            AvtabDatum::Data(d) => *d,
            _ => panic!("expected a data datum"),
        };
        assert_eq!(d10, 0x0000_0017);
        assert_eq!(
            decode_mask(classes, commons, "fifo_file", d10),
            vec!["ioctl", "read", "write", "getattr"]
        );
        let self_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sov
                    && e.target_class as u32 == file_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(self_hits.len(), 1, "exactly one self file entry in A.10");
        assert_eq!(self_hits[0].datum, AvtabDatum::Data(self_file_mask));
        let sd_dir_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sdf
                    && e.target_class as u32 == dir_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(sd_dir_hits.len(), 1, "exactly one system_data_file dir entry in A.10");
        assert_eq!(sd_dir_hits[0].datum, AvtabDatum::Data(sysdata_dir_mask));
        assert_eq!(
            decode_mask(classes, commons, "dir", sysdata_dir_mask),
            vec!["search"]
        );
        let sd_file_hits: Vec<&AvtabEntry> = pp
            .avtab
            .entries
            .iter()
            .filter(|e| {
                e.source_type as u32 == sov
                    && e.target_type as u32 == sdf
                    && e.target_class as u32 == file_cls
                    && e.specified == AVTAB_ALLOWED
            })
            .collect();
        assert_eq!(sd_file_hits.len(), 1, "exactly one system_data_file file entry in A.10");
        assert_eq!(sd_file_hits[0].datum, AvtabDatum::Data(self_file_mask));

        // A.10 vs A.9: identical symtabs and type-attr maps;
        // the avtab is A.9's entries with exactly ONE
        // position changed (the fifo entry, datum merged)
        // plus exactly THREE appended entries, in spec
        // order (the sovereignd self file grant, then the
        // FEATURE-REQUIRED system_data_file dir grant,
        // then the system_data_file file grant). Position
        // note (same construction as every stage):
        // apply_stage inserts the allow specs in stage
        // order and the two §6 type_transitions LAST, so
        // the appended A.10 entries sit immediately before
        // the two transition entries that close the avtab.
        let sp9 = parse_prefix(&stage_a9).expect("parse a9");
        assert_eq!(sp9.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp9.symtabs.len() {
            assert_eq!(sp9.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
        }
        assert_eq!(sp9.type_attr_map, pp.type_attr_map);
        assert_eq!(pp.avtab.entries.len(), sp9.avtab.entries.len() + 3);
        let n9 = sp9.avtab.entries.len();
        let n = pp.avtab.entries.len();
        assert_eq!(pp.avtab.entries[n - 2], sp9.avtab.entries[n9 - 2]);
        assert_eq!(pp.avtab.entries[n - 1], sp9.avtab.entries[n9 - 1]);
        assert_eq!(pp.avtab.entries[n9 - 2], *self_hits[0]);
        assert_eq!(pp.avtab.entries[n9 - 1], *sd_dir_hits[0]);
        assert_eq!(pp.avtab.entries[n9], *sd_file_hits[0]);
        let diffs: Vec<usize> = (0..n9 - 2)
            .filter(|&i| sp9.avtab.entries[i] != pp.avtab.entries[i])
            .collect();
        assert_eq!(diffs.len(), 1, "exactly the fifo entry changes");
        let (old, new) = (&sp9.avtab.entries[diffs[0]], &pp.avtab.entries[diffs[0]]);
        assert_eq!(old.source_type, new.source_type);
        assert_eq!(old.target_type, new.target_type);
        assert_eq!(old.target_class, new.target_class);
        assert_eq!(old.specified, new.specified);
        assert_eq!(*new, *fifo_hits[0]);

        // The raw-bytes duplicate-key gate passes on the
        // A.10 output (also exercised as verify check (f)
        // above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.10 bytes");
    }

    #[test]
    fn stage_a11_adds_mlstrustedsubject_to_untrusted_app_only() {
        let data = stock_policy();
        // The shipped A.10 baseline pinned: regenerating
        // Stage A.10 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.11
        // work must not perturb it (the A..A.9 baselines
        // are pinned by the A.10 test above).
        let mut p10 = parse_prefix(&data).expect("parse");
        apply_stage_a10(&mut p10).expect("apply stage A.10");
        let stage_a10 = serialize_prefix(&p10);
        assert_eq!(
            sha256_hex(&stage_a10),
            "135de1137c4dc23d307c6333bd6788b5ccc2c75dbf943ab326ac440b719a3e7e"
        );
        assert_eq!(stage_a10.len(), 1_154_972);

        // Gates on the STOCK policy, checked BEFORE the
        // edit is trusted:
        // (1) untrusted_app is the existing type value
        //     1606, and mlstrustedsubject resolves to a
        //     stock attribute type;
        // (2) the stock untrusted_app map does NOT carry
        //     the mlstrustedsubject bit — bugreport-a26b's
        //     denial is MLS, and a bit already present
        //     would make this stage a no-op.
        let (ua_val, mls_bit, stock_bits) = {
            let sp = parse_prefix(&data).expect("parse stock");
            let types = sym_types(&sp).unwrap();
            let ua = type_value(types, "untrusted_app").unwrap();
            assert_eq!(ua, 1606);
            let mls = type_value(types, "mlstrustedsubject").unwrap();
            let bits = sp.type_attr_map.maps[(ua - 1) as usize].bits();
            assert!(!bits.contains(&(mls - 1)), "stock map must lack the bit");
            (ua, mls - 1, bits)
        };

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a11(&mut p).expect("apply stage A.11");
        // Spec level: the A.10 set's 33 described lines
        // plus the one A.11 typeattribute line.
        assert_eq!(changes.added_rules.len(), 34);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "typeattribute untrusted_app mlstrustedsubject"));
        // NO avtab growth from this stage: the count is
        // A.10's 62,398.
        assert_eq!(changes.avtab_after, 62_398);
        let patched = serialize_prefix(&p);

        // File growth over A.10 is exactly the serialized
        // growth of the untrusted_app ebitmap (0 when the
        // gained bit's node already exists in the map,
        // else 12 bytes for the one gained node).
        let ua_growth = {
            use crate::Writer;
            let sp10 = parse_prefix(&stage_a10).expect("parse a10");
            let mut wa = Writer::new();
            sp10.type_attr_map.maps[(ua_val - 1) as usize].write(&mut wa);
            let pp0 = parse_prefix(&patched).expect("parse a11");
            let mut wb = Writer::new();
            pp0.type_attr_map.maps[(ua_val - 1) as usize].write(&mut wb);
            wb.len() - wa.len()
        };
        assert_eq!(patched.len(), stage_a10.len() + ua_growth);

        let lines = verify_stage_a11(&data, &patched).expect("verify a11");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 10);
        assert!(checks.iter().all(|l| l.contains("PASS")));
        assert!(checks.iter().any(|l| l.contains("Stage A.11")));

        // A.11 vs A.10, parsed: identical symtabs,
        // identical avtab (entries AND count), identical
        // post-avtab regions; the type-attribute map
        // differs at exactly ONE index — untrusted_app's
        // — and there by exactly the mlstrustedsubject
        // bit on top of A.10's set.
        let sp10 = parse_prefix(&stage_a10).expect("parse a10");
        let pp = parse_prefix(&patched).expect("reparse a11");
        assert_eq!(pp.avtab.nel, 62_398);
        assert_eq!(sp10.avtab.nel, pp.avtab.nel);
        assert_eq!(sp10.avtab.entries, pp.avtab.entries);
        assert_eq!(sp10.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp10.symtabs.len() {
            assert_eq!(sp10.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
            assert_eq!(sp10.symtabs[idx].nprim, pp.symtabs[idx].nprim);
            assert_eq!(sp10.symtabs[idx].nel, pp.symtabs[idx].nel);
        }
        assert_eq!(sp10.cond_list, pp.cond_list);
        assert_eq!(sp10.role_trans, pp.role_trans);
        assert_eq!(sp10.role_allow, pp.role_allow);
        assert_eq!(sp10.filename_trans, pp.filename_trans);
        assert_eq!(sp10.ocontexts, pp.ocontexts);
        assert_eq!(sp10.genfs, pp.genfs);
        assert_eq!(sp10.range_trans, pp.range_trans);
        assert_eq!(sp10.type_attr_map.maps.len(), pp.type_attr_map.maps.len());
        let diff_idx: Vec<usize> = (0..sp10.type_attr_map.maps.len())
            .filter(|&i| sp10.type_attr_map.maps[i] != pp.type_attr_map.maps[i])
            .collect();
        assert_eq!(diff_idx, vec![(ua_val - 1) as usize]);
        let mut want = stock_bits.clone();
        want.push(mls_bit);
        want.sort_unstable();
        assert_eq!(pp.type_attr_map.maps[(ua_val - 1) as usize].bits(), want);
        // A.10's untrusted_app map is the stock map (no
        // earlier stage touched it): the gain is measured
        // from the same baseline on both sides.
        assert_eq!(sp10.type_attr_map.maps[(ua_val - 1) as usize].bits(), stock_bits);

        // A.11 vs A.10 at the BYTE level: the avtab
        // regions are byte-identical (same offset in both
        // files — everything before the avtab is laid out
        // identically, and this stage adds no avtab
        // entries).
        assert_eq!(sp10.avtab_offset, pp.avtab_offset);
        let avtab_len = 62_398usize * 12;
        let off = sp10.avtab_offset as usize;
        assert_eq!(
            stage_a10[off..off + avtab_len],
            patched[off..off + avtab_len],
            "avtab regions must be byte-identical"
        );

        // The raw-bytes duplicate-key gate passes on the
        // A.11 output (also exercised as verify check (f)
        // above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.11 bytes");
    }

    #[test]
    fn stage_a12_adds_sovereignd_to_connectto_constraint_names_sets() {
        let data = stock_policy();
        // The shipped A.11 baseline pinned: regenerating
        // Stage A.11 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.12
        // work must not perturb it (the A..A.10 baselines
        // are pinned by the tests above).
        let mut p11 = parse_prefix(&data).expect("parse");
        apply_stage_a11(&mut p11).expect("apply stage A.11");
        let stage_a11 = serialize_prefix(&p11);
        assert_eq!(
            sha256_hex(&stage_a11),
            "08ca2551902eea3adf174bd2ac0b7c63f467005581f809d5fd53342dd9317720"
        );
        assert_eq!(stage_a11.len(), 1_154_972);

        // Gates on the STOCK policy, checked BEFORE the
        // edit is trusted:
        // (1) the connectto mask resolves by name to
        //     exactly 0x00200000 in unix_stream_socket's
        //     effective permission space;
        // (2) the class carries exactly one node with
        //     that mask, holding exactly two CEXPR_NAMES
        //     sets — the frozen mlstrustedsubject
        //     expansion, 65 types each, identical;
        // (3) neither set carries the sovereignd bit
        //     (3225) — the on-device denial says the
        //     daemon is not a trusted peer there yet,
        //     and a bit already present would make this
        //     stage a no-op.
        let sov_bit = {
            let sp = parse_prefix(&data).expect("parse stock");
            let classes = sym_classes(&sp).unwrap();
            let commons = sym_commons(&sp).unwrap();
            let m = perm_mask(classes, commons, "unix_stream_socket", &["connectto"]).unwrap();
            assert_eq!(m, 0x0020_0000);
            let sets = connectto_constraint_names_sets(&sp).unwrap();
            assert_eq!(sets.len(), 2);
            assert_eq!(sets[0].len(), 65);
            assert_eq!(sets[1].len(), 65);
            assert_eq!(sets[0], sets[1]);
            let sov = next_type_value(sp.symtabs[SYM_TYPES].nprim.unwrap());
            assert_eq!(sov, 3226);
            assert!(!sets[0].contains(&(sov - 1)), "stock NAMES sets must lack sovereignd");
            assert!(!sets[1].contains(&(sov - 1)), "stock NAMES sets must lack sovereignd");
            sov - 1
        };
        // The kernel-truth half of this test, on the
        // A.11 policy: A.11 never touches constraints, so
        // its connectto NAMES sets are the stock sets —
        // and the sovereignd assertion the A.12 block
        // below makes FAILS here. This is the whole
        // reason A.12 exists: the attribute A.11 set in
        // the type-attribute map is not what constraint
        // evaluation reads.
        {
            let sp11 = parse_prefix(&stage_a11).expect("parse a11");
            let sets11 = connectto_constraint_names_sets(&sp11).unwrap();
            assert_eq!(sets11.len(), 2);
            assert!(!sets11[0].contains(&sov_bit), "A.11 NAMES sets must still lack sovereignd");
            assert!(!sets11[1].contains(&sov_bit), "A.11 NAMES sets must still lack sovereignd");
            let sp0 = parse_prefix(&data).expect("parse stock");
            assert_eq!(sets11, connectto_constraint_names_sets(&sp0).unwrap());
        }

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a12(&mut p).expect("apply stage A.12");
        // Spec level: the A.11 set's 34 described lines
        // plus the one A.12 constrain line.
        assert_eq!(changes.added_rules.len(), 35);
        assert!(changes
            .added_rules
            .iter()
            .any(|r| r == "constrain unix_stream_socket connectto: sovereignd joins both NAMES sets"));
        // NO avtab growth from this stage either: the
        // count stays A.10's 62,398.
        assert_eq!(changes.avtab_after, 62_398);
        let patched = serialize_prefix(&p);

        // File growth over A.11 is exactly the serialized
        // growth of the unix_stream_socket class datum
        // (0 when the gained bit's ebitmap node already
        // exists in both NAMES sets, else 12 bytes per
        // gained node).
        let cons_growth = {
            use crate::Writer;
            let sp11 = parse_prefix(&stage_a11).expect("parse a11");
            let sx = sym_classes(&sp11)
                .unwrap()
                .iter()
                .find(|c| c.name_str() == "unix_stream_socket")
                .unwrap();
            let mut wa = Writer::new();
            sx.write(&mut wa);
            let pp0 = parse_prefix(&patched).expect("parse a12");
            let px = sym_classes(&pp0)
                .unwrap()
                .iter()
                .find(|c| c.name_str() == "unix_stream_socket")
                .unwrap();
            let mut wb = Writer::new();
            px.write(&mut wb);
            wb.len() - wa.len()
        };
        assert_eq!(patched.len(), stage_a11.len() + cons_growth);

        let lines = verify_stage_a12(&data, &patched).expect("verify a12");
        let checks: Vec<&String> = lines.iter().filter(|l| l.starts_with('(')).collect();
        assert_eq!(checks.len(), 12);
        assert!(checks.iter().all(|l| l.contains("PASS")));
        assert!(checks.iter().any(|l| l.contains("Stage A.12")));
        assert!(checks.iter().any(|l| l.starts_with("(g)")));

        // The kernel-truth assertion: in the A.12 output
        // BOTH connectto NAMES sets carry the sovereignd
        // bit, and each equals the A.11 set plus exactly
        // that bit — nothing else in either set moved.
        let pp = parse_prefix(&patched).expect("reparse a12");
        let sets12 = connectto_constraint_names_sets(&pp).unwrap();
        assert_eq!(sets12.len(), 2);
        let sp11 = parse_prefix(&stage_a11).expect("parse a11");
        let sets11 = connectto_constraint_names_sets(&sp11).unwrap();
        for i in 0..2 {
            assert!(sets12[i].contains(&sov_bit), "A.12 NAMES set {} must carry sovereignd", i);
            let mut want = sets11[i].clone();
            want.push(sov_bit);
            want.sort_unstable();
            assert_eq!(sets12[i], want);
        }

        // A.12 vs A.11, parsed: identical avtab (entries
        // AND count), identical type-attribute map,
        // identical post-avtab regions; symtab headers
        // identical everywhere, bodies identical except
        // SYM_CLASSES — and there only the
        // unix_stream_socket datum's constraints, pinned
        // by the same predicate verify checks (c)/(g)
        // run.
        assert_eq!(pp.avtab.nel, 62_398);
        assert_eq!(sp11.avtab.nel, pp.avtab.nel);
        assert_eq!(sp11.avtab.entries, pp.avtab.entries);
        assert_eq!(sp11.type_attr_map, pp.type_attr_map);
        assert_eq!(sp11.cond_list, pp.cond_list);
        assert_eq!(sp11.role_trans, pp.role_trans);
        assert_eq!(sp11.role_allow, pp.role_allow);
        assert_eq!(sp11.filename_trans, pp.filename_trans);
        assert_eq!(sp11.ocontexts, pp.ocontexts);
        assert_eq!(sp11.genfs, pp.genfs);
        assert_eq!(sp11.range_trans, pp.range_trans);
        assert_eq!(sp11.symtabs.len(), pp.symtabs.len());
        for idx in 0..sp11.symtabs.len() {
            assert_eq!(sp11.symtabs[idx].nprim, pp.symtabs[idx].nprim, "symtab {} counts differ", idx);
            assert_eq!(sp11.symtabs[idx].nel, pp.symtabs[idx].nel);
            if idx == SYM_CLASSES {
                let (ac, pc) = match (&sp11.symtabs[idx].body, &pp.symtabs[idx].body) {
                    (SymtabBody::Class(x), SymtabBody::Class(y)) => (x, y),
                    _ => panic!("SYM_CLASSES body shape changed"),
                };
                check_a12_classes_delta(ac, pc, sov_bit + 1).expect("a12 class delta");
            } else {
                assert_eq!(sp11.symtabs[idx].body, pp.symtabs[idx].body, "symtab {} differs", idx);
            }
        }

        // The raw-bytes duplicate-key gate passes on the
        // A.12 output (also exercised as verify check (f)
        // above).
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.12 bytes");
    }

    #[test]
    fn stage_a13_adds_the_app_executable_shim_type() {
        let data = stock_policy();
        // The shipped A.12 baseline pinned: regenerating
        // Stage A.12 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.13
        // work must not perturb it.
        let mut p12 = parse_prefix(&data).expect("parse");
        apply_stage_a12(&mut p12).expect("apply stage A.12");
        let stage_a12 = serialize_prefix(&p12);
        assert_eq!(
            sha256_hex(&stage_a12),
            "b60055b444180639c5266cdcf989d6a7e81b7930063eafa7d6e28dec699f2f7b"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a13(&mut p).expect("apply stage A.13");
        // A.12's 35 described lines (34 entries + the
        // constrain line) plus the stage's two entries.
        assert_eq!(changes.added_rules.len(), 37);
        assert!(changes.added_rules.iter().any(|r| r
            == "allow appdomain sovereignd_shim_exec:file { getattr execute execute_no_trans }"));
        assert!(changes.added_rules.iter().any(|r| r
            == "allow sovereignd sovereignd_shim_exec:file { read getattr open }"));
        // Three types over stock in total (3225/3226 ->
        // 3228/3229); the shim takes value 3228.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.13");
        // Avtab: A.12's 62,398 + exactly the two new keys.
        assert_eq!(pp.avtab.nel, 62_400);
        // The full verifier stands behind the stage.
        verify_stage_a13(&data, &patched).expect("verify stage A.13");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.13 bytes");
    }

    #[test]
    fn stage_a14_merges_read_open_into_the_shim_rule() {
        let data = stock_policy();
        // The shipped A.13 baseline pinned: regenerating
        // Stage A.13 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.14
        // work must not perturb it.
        let mut p13 = parse_prefix(&data).expect("parse");
        apply_stage_a13(&mut p13).expect("apply stage A.13");
        let stage_a13 = serialize_prefix(&p13);
        assert_eq!(
            sha256_hex(&stage_a13),
            "fc5689ebc190c2938f554037088d0e6b6c9502e84fbf7d398ae6a8177ed91347"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a14(&mut p).expect("apply stage A.14");
        // A.13's 37 described lines plus the stage's
        // single { read open } spec line — the merge
        // folds it into A.13's entry, so the avtab does
        // not grow even though the spec list does.
        assert_eq!(changes.added_rules.len(), 38);
        assert!(changes.added_rules.iter().any(|r| r
            == "allow appdomain sovereignd_shim_exec:file { read open }"));
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // A merge, not an append: exactly A.13-sized.
        assert_eq!(patched.len(), stage_a13.len());
        let pp = parse_prefix(&patched).expect("re-parse A.14");
        // Avtab unchanged in count: still 62,400.
        assert_eq!(pp.avtab.nel, 62_400);
        // The full verifier stands behind the stage,
        // including (h): A.14 == A.13 + that one datum.
        verify_stage_a14(&data, &patched).expect("verify stage A.14");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.14 bytes");
    }
    #[test]
    fn stage_a15_merges_map_into_the_shim_rule() {
        let data = stock_policy();
        // The shipped A.14 baseline pinned: regenerating
        // Stage A.14 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.15
        // work must not perturb it.
        let mut p14 = parse_prefix(&data).expect("parse");
        apply_stage_a14(&mut p14).expect("apply stage A.14");
        let stage_a14 = serialize_prefix(&p14);
        assert_eq!(
            sha256_hex(&stage_a14),
            "088f852bcc10cf25711b4b5537859d0c0a2bd8794b20b17221257f2ce10287cc"
        );
        // The earlier baselines stay pinned too.
        let mut p13 = parse_prefix(&data).expect("parse");
        apply_stage_a13(&mut p13).expect("apply stage A.13");
        assert_eq!(
            sha256_hex(&serialize_prefix(&p13)),
            "fc5689ebc190c2938f554037088d0e6b6c9502e84fbf7d398ae6a8177ed91347"
        );
        let mut p12 = parse_prefix(&data).expect("parse");
        apply_stage_a12(&mut p12).expect("apply stage A.12");
        assert_eq!(
            sha256_hex(&serialize_prefix(&p12)),
            "b60055b444180639c5266cdcf989d6a7e81b7930063eafa7d6e28dec699f2f7b"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a15(&mut p).expect("apply stage A.15");
        // A.14's 38 described lines plus the stage's
        // single { map } spec line — the merge folds it
        // into A.14's entry, so the avtab does not grow
        // even though the spec list does.
        assert_eq!(changes.added_rules.len(), 39);
        assert!(changes.added_rules.iter().any(|r| r
            == "allow appdomain sovereignd_shim_exec:file { map }"));
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // A merge, not an append: exactly A.14-sized.
        assert_eq!(patched.len(), stage_a14.len());
        let pp = parse_prefix(&patched).expect("re-parse A.15");
        // Avtab unchanged in count: still 62,400.
        assert_eq!(pp.avtab.nel, 62_400);
        // The full verifier stands behind the stage,
        // including (i): A.15 == A.14 + that one datum.
        verify_stage_a15(&data, &patched).expect("verify stage A.15");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.15 bytes");
    }
    #[test]
    fn stage_a17_appends_the_selinuxfs_status_read() {
        let data = stock_policy();
        // The shipped A.15 baseline pinned: regenerating
        // Stage A.15 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.17
        // work must not perturb the golden state.
        let mut p15 = parse_prefix(&data).expect("parse");
        apply_stage_a15(&mut p15).expect("apply stage A.15");
        let stage_a15 = serialize_prefix(&p15);
        assert_eq!(
            sha256_hex(&stage_a15),
            "9fcc2a95002086dea6d2a6d197b8c2d90647ca1745ce1463947dad606a979a76"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a17(&mut p).expect("apply stage A.17");
        // A.15's 39 described lines plus the stage's
        // single new-entry spec line.
        assert_eq!(changes.added_rules.len(), 40);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd selinuxfs:file { read getattr open }"));
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // An append, not a merge: exactly one avtab
        // entry (12 bytes) over A.15.
        assert_eq!(patched.len(), stage_a15.len() + 12);
        let pp = parse_prefix(&patched).expect("re-parse A.17");
        // Avtab grows by exactly one entry: 62,401.
        assert_eq!(pp.avtab.nel, 62_401);
        // The full verifier stands behind the stage,
        // including (j): A.17 == A.15 + that one entry.
        verify_stage_a17(&data, &patched).expect("verify stage A.17");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.17 bytes");
    }
    #[test]
    fn stage_a18_appends_the_am_exec_chain() {
        let data = stock_policy();
        // The shipped A.17 baseline pinned: regenerating
        // Stage A.17 through the stage-parameterized path
        // must still reproduce it byte-for-byte — A.18
        // work must not perturb the running build.
        let mut p17 = parse_prefix(&data).expect("parse");
        apply_stage_a17(&mut p17).expect("apply stage A.17");
        let stage_a17 = serialize_prefix(&p17);
        assert_eq!(
            sha256_hex(&stage_a17),
            "e5ed907d7794f8b3e177488ee1663f64b285c316812496064a159c75623c752a"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a18(&mut p).expect("apply stage A.18");
        // A.17's 40 described lines plus the stage's two
        // new-entry spec lines.
        assert_eq!(changes.added_rules.len(), 42, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_file:file { read getattr execute open execute_no_trans }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd zygote_exec:file { read getattr map execute open execute_no_trans }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // Two appends, not merges: exactly two avtab
        // entries (24 bytes) over A.17.
        assert_eq!(patched.len(), stage_a17.len() + 24);
        let pp = parse_prefix(&patched).expect("re-parse A.18");
        // Avtab grows by exactly two entries: 62,403.
        assert_eq!(pp.avtab.nel, 62_403);
        // The full verifier stands behind the stage,
        // including (k): A.18 == A.17 + those two entries.
        verify_stage_a18(&data, &patched).expect("verify stage A.18");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.18 bytes");
    }
    #[test]
    fn stage_a19_widens_system_file_and_adds_the_binder_call() {
        let data = stock_policy();
        // The shipped A.18 baseline pinned: regenerating
        // Stage A.18 must still reproduce it byte-for-byte.
        let mut p18 = parse_prefix(&data).expect("parse");
        apply_stage_a18(&mut p18).expect("apply stage A.18");
        let stage_a18 = serialize_prefix(&p18);
        assert_eq!(
            sha256_hex(&stage_a18),
            "f6d43a7cb693b2e8c4d2e5d51e4b397343cd64639e9d5cb99208b2cd959519df"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a19(&mut p).expect("apply stage A.19");
        // A.18's 42 described lines plus the stage's
        // seven spec lines (one merge, six new entries).
        assert_eq!(changes.added_rules.len(), 49, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_file:file { map }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_server:binder { call transfer }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd servicemanager:binder { call transfer }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_server:fd { use }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // Six appends (72 bytes) over A.18; the map
        // widening is a merge and does not grow the file.
        assert_eq!(patched.len(), stage_a18.len() + 72);
        let pp = parse_prefix(&patched).expect("re-parse A.19");
        // Avtab grows by exactly six entries: 62,409.
        assert_eq!(pp.avtab.nel, 62_409);
        // The full verifier stands behind the stage,
        // including (l): A.19 == A.18 + the widening
        // and the six entries.
        verify_stage_a19(&data, &patched).expect("verify stage A.19");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.19 bytes");
    }
    #[test]
    fn stage_a20_appends_the_binder_device_open() {
        let data = stock_policy();
        // The shipped A.19 baseline pinned: regenerating
        // Stage A.19 must still reproduce it byte-for-byte.
        let mut p19 = parse_prefix(&data).expect("parse");
        apply_stage_a19(&mut p19).expect("apply stage A.19");
        let stage_a19 = serialize_prefix(&p19);
        assert_eq!(
            sha256_hex(&stage_a19),
            "32ef9de4865586c3597b718321bbc23e5fb0bfc7e758072a5ecc161a09fa5b2c"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a20(&mut p).expect("apply stage A.20");
        // A.19's 49 described lines plus the stage's
        // single new-entry spec line.
        assert_eq!(changes.added_rules.len(), 50, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd binder_device:chr_file { ioctl read write map open }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // One append, not a merge: exactly one avtab
        // entry (12 bytes) over A.19.
        assert_eq!(patched.len(), stage_a19.len() + 12);
        let pp = parse_prefix(&patched).expect("re-parse A.20");
        // Avtab grows by exactly one entry: 62,410.
        assert_eq!(pp.avtab.nel, 62_410);
        // The full verifier stands behind the stage,
        // including (m): A.20 == A.19 + that one entry.
        verify_stage_a20(&data, &patched).expect("verify stage A.20");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.20 bytes");
    }
    #[test]
    fn stage_a21_appends_the_cmd_startup_posture() {
        let data = stock_policy();
        // The shipped A.20 baseline pinned: regenerating
        // Stage A.20 must still reproduce it byte-for-byte
        // (the hash the device itself reports for the
        // running attempt-39 policy).
        let mut p20 = parse_prefix(&data).expect("parse");
        apply_stage_a20(&mut p20).expect("apply stage A.20");
        let stage_a20 = serialize_prefix(&p20);
        assert_eq!(
            sha256_hex(&stage_a20),
            "998688482e1e79db992f3da087b2fcfb86ed816325d02f97968c12f9c09bf579"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a21(&mut p).expect("apply stage A.21");
        // A.20's 50 described lines plus the stage's two
        // new-entry spec lines.
        assert_eq!(changes.added_rules.len(), 52, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd sovereignd:unix_dgram_socket { create }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd servicemanager_prop:file { read getattr open }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // Two appends, not merges: exactly two avtab
        // entries (24 bytes) over A.20.
        assert_eq!(patched.len(), stage_a20.len() + 24);
        let pp = parse_prefix(&patched).expect("re-parse A.21");
        // Avtab grows by exactly two entries: 62,412.
        assert_eq!(pp.avtab.nel, 62_412);
        // The full verifier stands behind the stage,
        // including (n): A.21 == A.20 + those two entries.
        verify_stage_a21(&data, &patched).expect("verify stage A.21");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.21 bytes");
    }
    #[test]
    fn stage_a22_appends_the_media_staging_read() {
        let data = stock_policy();
        // The A.21 baseline pinned: regenerating Stage
        // A.21 must still reproduce it byte-for-byte.
        let mut p21 = parse_prefix(&data).expect("parse");
        apply_stage_a21(&mut p21).expect("apply stage A.21");
        let stage_a21 = serialize_prefix(&p21);
        assert_eq!(
            sha256_hex(&stage_a21),
            "1e2391bb71a97a4f08b0005d11cc18c49b23ce02818c827a3f2b4b6d9f8775cc"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a22(&mut p).expect("apply stage A.22");
        // A.21's 52 described lines plus the stage's two
        // new-entry spec lines.
        assert_eq!(changes.added_rules.len(), 54, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd media_rw_data_file:file { read getattr open }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd media_rw_data_file:dir { search }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // Two appends, not merges: exactly two avtab
        // entries (24 bytes) over A.21.
        assert_eq!(patched.len(), stage_a21.len() + 24);
        let pp = parse_prefix(&patched).expect("re-parse A.22");
        // Avtab grows by exactly two entries: 62,414.
        assert_eq!(pp.avtab.nel, 62_414);
        // The full verifier stands behind the stage,
        // including (o): A.22 == A.21 + those two entries.
        verify_stage_a22(&data, &patched).expect("verify stage A.22");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.22 bytes");
    }
    #[test]
    fn stage_a23_appends_the_media_userdir_traversal() {
        let data = stock_policy();
        // The A.22 baseline pinned: regenerating Stage
        // A.22 must still reproduce it byte-for-byte.
        let mut p22 = parse_prefix(&data).expect("parse");
        apply_stage_a22(&mut p22).expect("apply stage A.22");
        let stage_a22 = serialize_prefix(&p22);
        assert_eq!(
            sha256_hex(&stage_a22),
            "9c10728f02d08b3a4e29a4cfd61b97f470bfad4ec7d45c62048ebab1407cba34"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a23(&mut p).expect("apply stage A.23");
        // A.22's 54 described lines plus the stage's one
        // new-entry spec line.
        assert_eq!(changes.added_rules.len(), 55, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd media_userdir_file:dir { search }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // One append, not a merge: exactly one avtab
        // entry (12 bytes) over A.22.
        assert_eq!(patched.len(), stage_a22.len() + 12);
        let pp = parse_prefix(&patched).expect("re-parse A.23");
        // Avtab grows by exactly one entry: 62,415.
        assert_eq!(pp.avtab.nel, 62_415);
        // The full verifier stands behind the stage,
        // including (p): A.23 == A.22 + that one entry.
        verify_stage_a23(&data, &patched).expect("verify stage A.23");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.23 bytes");
    }
    #[test]
    fn stage_a24_merges_the_pm_read_and_the_cmd_completion() {
        let data = stock_policy();
        // The shipped A.23 baseline pinned: regenerating
        // Stage A.23 must still reproduce it byte-for-byte.
        let mut p23 = parse_prefix(&data).expect("parse");
        apply_stage_a23(&mut p23).expect("apply stage A.23");
        let stage_a23 = serialize_prefix(&p23);
        assert_eq!(
            sha256_hex(&stage_a23),
            "fa33c437f5fe938b67b527959e23023cac1a09245beeb39e8f6ec0b32d85ebed"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a24(&mut p).expect("apply stage A.24");
        // A.23's 55 described lines plus the stage's three
        // merge spec lines.
        assert_eq!(changes.added_rules.len(), 58, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd shell_data_file:file { read }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd sovereignd:unix_dgram_socket { write connect }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd servicemanager_prop:file { map }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // Three merges, not appends: the file is exactly
        // Stage A.23's size.
        assert_eq!(patched.len(), stage_a23.len());
        let pp = parse_prefix(&patched).expect("re-parse A.24");
        // Avtab stays at 62,415 entries.
        assert_eq!(pp.avtab.nel, 62_415);
        // The full verifier stands behind the stage,
        // including (q): A.24 == A.23 + the three widenings.
        verify_stage_a24(&data, &patched).expect("verify stage A.24");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.24 bytes");
    }
    #[test]
    fn stage_a25_merges_the_module_staging_write_family() {
        let data = stock_policy();
        // The A.24 baseline pinned: regenerating Stage
        // A.24 must still reproduce it byte-for-byte.
        let mut p24 = parse_prefix(&data).expect("parse");
        apply_stage_a24(&mut p24).expect("apply stage A.24");
        let stage_a24 = serialize_prefix(&p24);
        assert_eq!(
            sha256_hex(&stage_a24),
            "1f294e21d72d5e1fb0900f2b3eb9a8ad9a4b8ec2005a1180d28a170a9cf67c7d"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a25(&mut p).expect("apply stage A.25");
        // A.24's 58 described lines plus the stage's two
        // merge spec lines.
        assert_eq!(changes.added_rules.len(), 60, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd media_rw_data_file:dir { write create getattr add_name remove_name rmdir }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd media_rw_data_file:file { write create unlink }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // Two merges, not appends: the file is exactly
        // Stage A.24's size.
        assert_eq!(patched.len(), stage_a24.len());
        let pp = parse_prefix(&patched).expect("re-parse A.25");
        // Avtab stays at 62,415 entries.
        assert_eq!(pp.avtab.nel, 62_415);
        // The full verifier stands behind the stage,
        // including (r): A.25 == A.24 + the two widenings.
        verify_stage_a25(&data, &patched).expect("verify stage A.25");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.25 bytes");
    }
    #[test]
    fn stage_a26_inserts_the_package_service_find() {
        let data = stock_policy();
        // The A.25 baseline pinned: regenerating Stage
        // A.25 must still reproduce the candidate
        // artifact byte-for-byte.
        let mut p25 = parse_prefix(&data).expect("parse");
        apply_stage_a25(&mut p25).expect("apply stage A.25");
        let stage_a25 = serialize_prefix(&p25);
        assert_eq!(
            sha256_hex(&stage_a25),
            "f995172e75efefedc5ace2b5d9349987f180522977e7fdbd382604291367a4af"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a26(&mut p).expect("apply stage A.26");
        // A.25's 60 described lines plus the stage's one
        // inserted spec line.
        assert_eq!(changes.added_rules.len(), 61, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd package_service:service_manager { find }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.26");
        // One inserted entry, not a merge: the avtab
        // grows to 62,416.
        assert_eq!(pp.avtab.nel, 62_416);
        // The full verifier stands behind the stage,
        // including (s): A.26 == A.25 + the one entry.
        verify_stage_a26(&data, &patched).expect("verify stage A.26");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.26 bytes");
    }
    #[test]
    fn stage_a27_inserts_the_system_server_fd_use() {
        let data = stock_policy();
        // The A.26 baseline pinned: regenerating Stage
        // A.26 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p26 = parse_prefix(&data).expect("parse");
        apply_stage_a26(&mut p26).expect("apply stage A.26");
        let stage_a26 = serialize_prefix(&p26);
        assert_eq!(
            sha256_hex(&stage_a26),
            "f18e4c3f16d97397d9bc82f53d79882d2cdd83857c1e0c40a64d0c2e78ea8f75"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a27(&mut p).expect("apply stage A.27");
        // A.26's 61 described lines plus the stage's one
        // inserted spec line.
        assert_eq!(changes.added_rules.len(), 62, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow system_server sovereignd:fd { use }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.27");
        // One inserted entry, not a merge: the avtab
        // grows to 62,417.
        assert_eq!(pp.avtab.nel, 62_417);
        // The full verifier stands behind the stage,
        // including (t): A.27 == A.26 + the one entry.
        verify_stage_a27(&data, &patched).expect("verify stage A.27");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.27 bytes");
    }
    #[test]
    fn stage_a28_adds_the_pipe_read() {
        let data = stock_policy();
        // The A.27 baseline pinned: regenerating Stage
        // A.27 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p27 = parse_prefix(&data).expect("parse");
        apply_stage_a27(&mut p27).expect("apply stage A.27");
        let stage_a27 = serialize_prefix(&p27);
        assert_eq!(
            sha256_hex(&stage_a27),
            "63e68aa226dd8535edd91cfb291424cddded95539fe38d6f1f1c4596d1377cc7"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a28(&mut p).expect("apply stage A.28");
        // A.27's 62 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 63, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow system_server sovereignd:fifo_file { read }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // The full verifier stands behind the stage,
        // including (u): A.28 == A.27 + the { read } bit
        // on the one key, insert or merge.
        verify_stage_a28(&data, &patched).expect("verify stage A.28");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.28 bytes");
    }
    #[test]
    fn stage_a29_merges_the_pipe_write() {
        let data = stock_policy();
        // The A.28 baseline pinned: regenerating Stage
        // A.28 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p28 = parse_prefix(&data).expect("parse");
        apply_stage_a28(&mut p28).expect("apply stage A.28");
        let stage_a28 = serialize_prefix(&p28);
        assert_eq!(
            sha256_hex(&stage_a28),
            "69bc3446a652d137bab6e0216661e97d566fc40ad43c4fbf04964646b618ab6e"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a29(&mut p).expect("apply stage A.29");
        // A.28's 63 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 64, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow system_server sovereignd:fifo_file { write }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.29");
        // A merge, not an insertion: the avtab stays at
        // 62,418 entries and the file is exactly Stage
        // A.28's size.
        assert_eq!(pp.avtab.nel, 62_418);
        assert_eq!(patched.len(), stage_a28.len());
        // The full verifier stands behind the stage,
        // including (v): A.29 == A.28 + the { write }
        // bit on the one key.
        verify_stage_a29(&data, &patched).expect("verify stage A.29");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.29 bytes");
    }
    #[test]
    fn stage_a30_adds_the_selinuxfs_base_access() {
        let data = stock_policy();
        // The A.29 baseline pinned: regenerating Stage
        // A.29 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p29 = parse_prefix(&data).expect("parse");
        apply_stage_a29(&mut p29).expect("apply stage A.29");
        let stage_a29 = serialize_prefix(&p29);
        assert_eq!(
            sha256_hex(&stage_a29),
            "aabb16e0922989873ee2b3c3c12e3462bb74d361da1bea1151b1f39510d7bfa3"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a30(&mut p).expect("apply stage A.30");
        // A.29's 64 described lines plus this stage's
        // two spec lines.
        assert_eq!(changes.added_rules.len(), 66, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd selinuxfs:file { map }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd selinuxfs:dir { read }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        // The full verifier stands behind the stage,
        // including (w): A.30 == A.29 + the two bits.
        // (Runs before the entry-count assert so a
        // merge-shaped surprise still shows (w)'s
        // verdict in the output.)
        verify_stage_a30(&data, &patched).expect("verify stage A.30");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.30 bytes");
        let pp = parse_prefix(&patched).expect("re-parse A.30");
        // The file bit MERGES into Stage A.17's
        // existing (sovereignd, selinuxfs, file)
        // entry ({ getattr read open } -> + map);
        // the dir entry is new (A.17's dir { search }
        // rides a domain-keyed baseline, not an
        // exact key): 62,418 + 1.
        assert_eq!(pp.avtab.nel, 62_419);
        let _ = stage_a29;
    }
    #[test]
    fn stage_a31_merges_the_selinuxfs_dir_open() {
        let data = stock_policy();
        // The A.30 baseline pinned: regenerating Stage
        // A.30 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p30 = parse_prefix(&data).expect("parse");
        apply_stage_a30(&mut p30).expect("apply stage A.30");
        let stage_a30 = serialize_prefix(&p30);
        assert_eq!(
            sha256_hex(&stage_a30),
            "ccd2c3b198fb945cd2e4281bb0ac9a359b71f264fde619969d1ee55b81953e91"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a31(&mut p).expect("apply stage A.31");
        // A.30's 66 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 67, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd selinuxfs:dir { open }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.31");
        // A merge, not an insertion: the avtab stays at
        // 62,419 entries and the file is exactly Stage
        // A.30's size.
        assert_eq!(pp.avtab.nel, 62_419);
        assert_eq!(patched.len(), stage_a30.len());
        // The full verifier stands behind the stage,
        // including (x): A.31 == A.30 + the { open }
        // bit on the one key.
        verify_stage_a31(&data, &patched).expect("verify stage A.31");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.31 bytes");
    }
    #[test]
    fn stage_a32_merges_the_access_check_write() {
        let data = stock_policy();
        // The A.31 baseline pinned: regenerating Stage
        // A.31 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p31 = parse_prefix(&data).expect("parse");
        apply_stage_a31(&mut p31).expect("apply stage A.31");
        let stage_a31 = serialize_prefix(&p31);
        assert_eq!(
            sha256_hex(&stage_a31),
            "2c5a25cd8d0386d2ab86b481b432650c1b5b555b5b560d1bed593c5fb221603b"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a32(&mut p).expect("apply stage A.32");
        // A.31's 67 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 68, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd selinuxfs:file { write }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.32");
        // A merge, not an insertion: the avtab stays at
        // 62,419 entries and the file is exactly Stage
        // A.31's size.
        assert_eq!(pp.avtab.nel, 62_419);
        assert_eq!(patched.len(), stage_a31.len());
        // The full verifier stands behind the stage,
        // including (y): A.32 == A.31 + the { write }
        // bit on the one key, and (b) with its
        // A.32-aware expectation for that key.
        verify_stage_a32(&data, &patched).expect("verify stage A.32");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.32 bytes");
    }
    #[test]
    fn stage_a33_inserts_the_compute_av() {
        let data = stock_policy();
        // The A.32 baseline pinned: regenerating Stage
        // A.32 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p32 = parse_prefix(&data).expect("parse");
        apply_stage_a32(&mut p32).expect("apply stage A.32");
        let stage_a32 = serialize_prefix(&p32);
        assert_eq!(
            sha256_hex(&stage_a32),
            "8c1f17db84279082941227b01d8c0e394f39732b07b5101417e240f6b6f34815"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a33(&mut p).expect("apply stage A.33");
        // A.32's 68 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 69, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd kernel:security { compute_av }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.33");
        // A new key: the avtab grows by one entry.
        assert_eq!(pp.avtab.nel, 62_420);
        // The full verifier stands behind the stage,
        // including (z): A.33 == A.32 + the one entry.
        verify_stage_a33(&data, &patched).expect("verify stage A.33");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.33 bytes");
    }
    #[test]
    fn stage_a34_inserts_the_activity_service_find() {
        let data = stock_policy();
        // The A.33 baseline pinned: regenerating Stage
        // A.33 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p33 = parse_prefix(&data).expect("parse");
        apply_stage_a33(&mut p33).expect("apply stage A.33");
        let stage_a33 = serialize_prefix(&p33);
        assert_eq!(
            sha256_hex(&stage_a33),
            "99d8c89fa05cfcdbb17bf871ed13c2f1c6660999a62ede0a6f08733dfb42d552"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a34(&mut p).expect("apply stage A.34");
        // A.33's 69 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 70, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd activity_service:service_manager { find }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.34");
        // A new key: the avtab grows by one entry.
        assert_eq!(pp.avtab.nel, 62_421);
        // The full verifier stands behind the stage,
        // including (aa): A.34 == A.33 + the one entry.
        verify_stage_a34(&data, &patched).expect("verify stage A.34");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.34 bytes");
    }
    #[test]
    fn stage_a35_adds_the_ota_survival_block_device_grant() {
        let data = stock_policy();
        // The A.34 baseline pinned: regenerating Stage
        // A.34 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p34 = parse_prefix(&data).expect("parse");
        apply_stage_a34(&mut p34).expect("apply stage A.34");
        let stage_a34 = serialize_prefix(&p34);
        assert_eq!(
            sha256_hex(&stage_a34),
            "2e026e784315a4af85c0fe203d7afae29bd09170b1ecea6ed54340962370aad0"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a35(&mut p).expect("apply stage A.35");
        // A.34's 70 described lines plus the stage's one
        // spec line.
        assert_eq!(changes.added_rules.len(), 71, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd block_device:blk_file { ioctl read write getattr open }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.35");
        // A new key: the avtab grows by one entry
        // beyond A.34's 62,421.
        assert_eq!(pp.avtab.nel, 62_422);
        // The full verifier stands behind the stage,
        // including (bb): A.35 == A.34 + exactly the
        // five perms on the one key.
        verify_stage_a35(&data, &patched).expect("verify stage A.35");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.35 bytes");
    }
    #[test]
    fn stage_a36_adds_the_su_plant_system_data_file_grants() {
        let data = stock_policy();
        // The A.35 baseline pinned: regenerating Stage
        // A.35 must still reproduce the shipped
        // artifact byte-for-byte.
        let mut p35 = parse_prefix(&data).expect("parse");
        apply_stage_a35(&mut p35).expect("apply stage A.35");
        let stage_a35 = serialize_prefix(&p35);
        assert_eq!(
            sha256_hex(&stage_a35),
            "336edec3ac589d3d18b57af1b5387afe3123309c903e2b30801b079d06c5790d"
        );

        let mut p = parse_prefix(&data).expect("parse");
        let changes = apply_stage_a36(&mut p).expect("apply stage A.36");
        // A.35's 71 described lines plus the stage's
        // two spec lines.
        assert_eq!(changes.added_rules.len(), 73, "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_data_file:dir { write add_name remove_name }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_data_file:file { write create setattr unlink rename }"),
            "rules: {:?}", changes.added_rules);
        // No new types: the allocation is A.13's.
        assert_eq!(changes.types_after, (3228, 3229));
        let patched = serialize_prefix(&p);
        let pp = parse_prefix(&patched).expect("re-parse A.36");
        // A pure merge into the two A.10 keys: the
        // avtab does NOT grow beyond A.35's 62,422.
        assert_eq!(pp.avtab.nel, 62_422);
        // The full verifier stands behind the stage,
        // including (cc): stripping the two A.36
        // perm masks from the two system_data_file
        // keys reproduces the Stage A.35 avtab
        // exactly.
        verify_stage_a36(&data, &patched).expect("verify stage A.36");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.36 bytes");
    }
}
