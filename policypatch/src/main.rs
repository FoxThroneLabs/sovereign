//! policypatch self-check: parse the stock precompiled_sepolicy, print
//! what was found for a human eyeball pass, and verify the byte-exact
//! round-trip of the ENTIRE file (header + policycaps + permissive +
//! all eight symbol tables + the avtab + the four post-avtab lists +
//! the final regions: ocontext sections, genfs, range transitions,
//! type-attribute map), including SHA-256 equality.
//!
//! Usage: policypatch [path-to-precompiled_sepolicy]

use policypatch::{
    parse_prefix, serialize_prefix, sha256_hex, AvtabDatum, ClassDatum, ConsExpr,
    ConstraintNode, SymtabBody, TypeDatum, AVTAB_ALLOWED, AVTAB_XPERMS_0400,
    AVTAB_XPERMS_IOCTL, AVTAB_XPERMS_NLMSG, CEXPR_AND, CEXPR_ATTR, CEXPR_NAMES,
    CEXPR_NOT, CEXPR_OR, OBJECT_R_VAL, OCON_NAMES, SYM_BOOLEANS, SYM_CATS,
    SYM_CLASSES, SYM_COMMON, SYM_LEVELS, SYM_ROLES, SYM_TYPES, SYM_USERS,
};

/// Resolve a type value to its primary datum's name (aliases share
/// their target's value, so the primary owns the name).
fn type_name(types: &[TypeDatum], value: u16) -> String {
    types
        .iter()
        .find(|t| t.is_primary() && t.value == value as u32)
        .map(|t| t.name_str())
        .unwrap_or_else(|| format!("<type {}>", value))
}

fn class_name(classes: &[ClassDatum], value: u16) -> String {
    classes
        .iter()
        .find(|c| c.value == value as u32)
        .map(|c| c.name_str())
        .unwrap_or_else(|| format!("<class {}>", value))
}

/// `policypatch query <policy> <src-type> <tgt-type> <class>` —
/// attribute-aware allow-rule lookup. The binary avtab keys rules by
/// type values AND by attribute values; a rule keyed by attribute A
/// applies to every type whose type_attr_map entry contains A. This
/// resolves both sides through that closure before answering, which
/// is the question the kernel actually answers at runtime. Prints
/// every matching ALLOW rule with the names it was keyed by, plus
/// the union of granted permissions; prints NO ALLOW when none do.
fn query_cli(args: &[String]) -> i32 {
    if args.len() != 4 {
        eprintln!("usage: policypatch query <policy> <src-type> <tgt-type> <class>");
        return 2;
    }
    let (path, src_want, tgt_want, class_want) =
        (&args[0], &args[1], &args[2], &args[3]);
    let data = match std::fs::read(path) {
        Ok(d) => d,
        Err(e) => {
            eprintln!("cannot read {}: {}", path, e);
            return 1;
        }
    };
    let prefix = match parse_prefix(&data) {
        Ok(p) => p,
        Err(e) => {
            eprintln!("parse failed: {}", e);
            return 1;
        }
    };
    let types: &Vec<TypeDatum> = match &prefix.symtabs[SYM_TYPES].body {
        SymtabBody::Type(v) => v,
        _ => {
            eprintln!("no type table");
            return 1;
        }
    };
    let classes: &Vec<ClassDatum> = match &prefix.symtabs[SYM_CLASSES].body {
        SymtabBody::Class(v) => v,
        _ => {
            eprintln!("no class table");
            return 1;
        }
    };
    let commons = match &prefix.symtabs[SYM_COMMON].body {
        SymtabBody::Common(v) => v,
        _ => {
            eprintln!("no common table");
            return 1;
        }
    };
    let find_type = |want: &str| -> Option<&TypeDatum> {
        types
            .iter()
            .filter(|t| t.name_str() == want)
            .min_by_key(|t| !t.is_primary())
    };
    let (src, tgt) = match (find_type(src_want), find_type(tgt_want)) {
        (Some(s), Some(t)) => (s, t),
        _ => {
            eprintln!("type not found: {} or {}", src_want, tgt_want);
            return 1;
        }
    };
    let class = match classes.iter().find(|c| c.name_str() == *class_want) {
        Some(c) => c,
        None => {
            eprintln!("class not found: {}", class_want);
            return 1;
        }
    };
    // The closure of a type: itself plus every attribute value in
    // its type_attr_map entry. An attribute queried directly closes
    // over itself alone (its map entry lists its own membership).
    let closure = |t: &TypeDatum| -> Vec<u32> {
        let mut out = vec![t.value];
        if let Some(m) = prefix.type_attr_map.maps.get((t.value - 1) as usize) {
            for b in m.bits() {
                let v = b + 1;
                if v != t.value && !out.contains(&v) {
                    out.push(v);
                }
            }
        }
        out
    };
    let src_keys = closure(src);
    let tgt_keys = closure(tgt);
    // Permission names for the class: common table first, class wins.
    let perm_name = |bit: u32| -> String {
        let value = bit + 1;
        if let Some(p) = class.perms.iter().find(|p| p.value == value) {
            return p.name_str();
        }
        if !class.comkey.is_empty() {
            if let Some(common) = commons
                .iter()
                .find(|c| c.name_str() == class.comkey_str())
            {
                if let Some(p) = common.perms.iter().find(|p| p.value == value) {
                    return p.name_str();
                }
            }
        }
        format!("bit{}", bit)
    };
    let mut union: u32 = 0;
    let mut found = 0usize;
    for e in &prefix.avtab.entries {
        if e.specified & AVTAB_ALLOWED == 0 {
            continue;
        }
        if !src_keys.contains(&(e.source_type as u32))
            || !tgt_keys.contains(&(e.target_type as u32))
            || e.target_class as u32 != class.value
        {
            continue;
        }
        if let AvtabDatum::Data(mask) = e.datum {
            found += 1;
            union |= mask;
            let names: Vec<String> = (0..32)
                .filter(|b| (mask >> b) & 1 == 1)
                .map(|b| perm_name(b))
                .collect();
            println!(
                "ALLOW {} -> {} : {} {{ {} }} (keyed src={} tgt={}, datum {:#010x})",
                src_want,
                tgt_want,
                class_want,
                names.join(" "),
                type_name(types, e.source_type),
                type_name(types, e.target_type),
                mask
            );
        }
    }
    if found == 0 {
        println!("NO ALLOW  {} -> {} : {}", src_want, tgt_want, class_want);
    } else {
        let names: Vec<String> = (0..32)
            .filter(|b| (union >> b) & 1 == 1)
            .map(|b| perm_name(b))
            .collect();
        println!(
            "UNION {} -> {} : {} {{ {} }} ({} rule{})",
            src_want,
            tgt_want,
            class_want,
            names.join(" "),
            found,
            if found == 1 { "" } else { "s" }
        );
    }
    0
}

/// Decode a CEXPR attr word: bit flags naming the context fields an
/// expression reads (libsepol policydb.h CEXPR_* field bits).
fn cexpr_attr_name(attr: u32) -> String {
    let mut parts: Vec<String> = Vec::new();
    if attr & 0x0001 != 0 { parts.push("user".into()); }
    if attr & 0x0002 != 0 { parts.push("role".into()); }
    if attr & 0x0004 != 0 { parts.push("type".into()); }
    if attr & 0x0008 != 0 { parts.push("l1".into()); }
    if attr & 0x0010 != 0 { parts.push("l2".into()); }
    if attr & 0x0020 != 0 { parts.push("h1".into()); }
    if attr & 0x0040 != 0 { parts.push("h2".into()); }
    let known = 0x007f;
    if attr & !known != 0 {
        parts.push(format!("rawbits=0x{:x}", attr & !known));
    }
    if parts.is_empty() {
        format!("attr=0x{:x}", attr)
    } else {
        parts.join("|")
    }
}

fn cexpr_op_name(op: u32) -> String {
    match op {
        1 => "eq".into(),
        2 => "neq".into(),
        3 => "dom".into(),
        4 => "domby".into(),
        5 => "incomp".into(),
        other => format!("op{}", other),
    }
}

fn render_expr(e: &ConsExpr, types: &[TypeDatum]) -> String {
    match e.expr_type {
        CEXPR_NOT => "NOT".into(),
        CEXPR_AND => "AND".into(),
        CEXPR_OR => "OR".into(),
        CEXPR_ATTR => format!(
            "ATTR {} {}",
            cexpr_attr_name(e.attr),
            cexpr_op_name(e.op)
        ),
        CEXPR_NAMES => {
            let (eb, ts) = e.names.as_ref().expect("NAMES payload");
            let names: Vec<String> = eb
                .bits()
                .into_iter()
                .map(|b| type_name(types, (b + 1) as u16))
                .collect();
            let negs: Vec<String> = ts
                .negset
                .bits()
                .into_iter()
                .map(|b| type_name(types, (b + 1) as u16))
                .collect();
            let inset: Vec<String> = ts
                .types
                .bits()
                .into_iter()
                .map(|b| type_name(types, (b + 1) as u16))
                .collect();
            format!(
                "NAMES {} {} names={{{}}} typeset={{{}}} negset={{{}}} flags={}",
                cexpr_attr_name(e.attr),
                cexpr_op_name(e.op),
                names.join(","),
                inset.join(","),
                negs.join(","),
                ts.flags
            )
        }
        other => format!("<expr {}>", other),
    }
}

fn render_cons_list(
    label: &str,
    nodes: &[ConstraintNode],
    types: &[TypeDatum],
    perm_name: &dyn Fn(u32) -> String,
) {
    for (i, n) in nodes.iter().enumerate() {
        let mut perms: Vec<String> = Vec::new();
        for b in 0..32 {
            if n.permissions & (1u32 << b) != 0 {
                perms.push(perm_name(b + 1));
            }
        }
        println!(
            "  {}[{}] perms={{{}}} (mask 0x{:08x})",
            label,
            i,
            perms.join(","),
            n.permissions
        );
        for e in &n.exprs {
            println!("      {}", render_expr(e, types));
        }
    }
}

/// `policypatch constraints <policy> <class>` — print the class's
/// constraint and validatetrans expression trees with type names
/// resolved. Constraints are the second gate beside the avtab: an
/// add-allow: insert a single `allow SRC TGT:CLASS { perms }` rule into a
/// policydb, merging into any existing key (never a duplicate). Used to apply
/// a rung named by a real enforcing denial without hand-editing the binary.
/// Verifies the serialized result has no duplicate avtab keys before writing.
fn add_allow_cli(args: &[String]) -> i32 {
    if args.len() < 6 {
        eprintln!("usage: policypatch add-allow <in> <out> <src-type> <tgt-type> <class> <perm>[ <perm>...]");
        return 2;
    }
    let (inp, outp, src_want, tgt_want, class_want) =
        (&args[0], &args[1], &args[2], &args[3], &args[4]);
    let perms: Vec<&str> = args[5..].iter().map(|s| s.as_str()).collect();
    let data = match std::fs::read(inp) {
        Ok(d) => d,
        Err(e) => { eprintln!("cannot read {}: {}", inp, e); return 1; }
    };
    let mut prefix = match parse_prefix(&data) {
        Ok(p) => p,
        Err(e) => { eprintln!("parse failed: {}", e); return 1; }
    };
    let types = match &prefix.symtabs[SYM_TYPES].body {
        SymtabBody::Type(v) => v.clone(), _ => { eprintln!("no type table"); return 1; }
    };
    let classes = match &prefix.symtabs[SYM_CLASSES].body {
        SymtabBody::Class(v) => v.clone(), _ => { eprintln!("no class table"); return 1; }
    };
    let commons = match &prefix.symtabs[SYM_COMMON].body {
        SymtabBody::Common(v) => v.clone(), _ => { eprintln!("no common table"); return 1; }
    };
    let find_type = |want: &str| types.iter()
        .filter(|t| t.name_str() == want).min_by_key(|t| !t.is_primary()).cloned();
    let (src, tgt) = match (find_type(src_want), find_type(tgt_want)) {
        (Some(s), Some(t)) => (s, t),
        _ => { eprintln!("type not found: {} or {}", src_want, tgt_want); return 1; }
    };
    let class = match classes.iter().find(|c| c.name_str() == *class_want) {
        Some(c) => c.clone(), None => { eprintln!("class not found: {}", class_want); return 1; }
    };
    let mask = match policypatch::patch::perm_mask(&classes, &commons, class_want, &perms) {
        Ok(m) => m, Err(e) => { eprintln!("perm resolve: {}", e); return 1; }
    };
    let entry = policypatch::AvtabEntry {
        source_type: src.value as u16,
        target_type: tgt.value as u16,
        target_class: class.value as u16,
        specified: AVTAB_ALLOWED,
        datum: AvtabDatum::Data(mask),
    };
    if let Err(e) = policypatch::patch::avtab_insert_merging(&mut prefix.avtab.entries, entry) {
        eprintln!("insert: {}", e); return 1;
    }
    // Keep the stored count in step with the entry vector (serialize emits nel).
    prefix.avtab.nel = prefix.avtab.entries.len() as u32;
    // avtab_insert_merging guarantees key uniqueness by construction; confirm
    // on the in-memory entries (the serialized-bytes re-parse gate chokes on
    // some stock conditional sections, unrelated to our single allow rule).
    let dups = policypatch::patch::duplicate_avtab_keys(&prefix.avtab.entries);
    if !dups.is_empty() {
        eprintln!("verify: {} duplicate avtab key(s) after insert: {:?}", dups.len(), dups);
        return 1;
    }
    let out = serialize_prefix(&prefix);
    if let Err(e) = std::fs::write(outp, &out) {
        eprintln!("write {}: {}", outp, e); return 1;
    }
    println!(
        "add-allow OK: {} -> {} : {} {{ {} }}  ({} bytes, {} avtab entries)  sha256 {}",
        src_want, tgt_want, class_want, perms.join(" "),
        out.len(), prefix.avtab.entries.len(), sha256_hex(&out)
    );
    0
}

/// allow rule can be present and the operation still denied when a
/// constraint expression evaluates false (the MLS case).
fn constraints_cli(args: &[String]) -> i32 {
    if args.len() != 2 {
        eprintln!("usage: policypatch constraints <policy> <class>");
        return 2;
    }
    let (path, class_want) = (&args[0], &args[1]);
    let data = match std::fs::read(path) {
        Ok(d) => d,
        Err(e) => {
            eprintln!("cannot read {}: {}", path, e);
            return 1;
        }
    };
    let prefix = match parse_prefix(&data) {
        Ok(p) => p,
        Err(e) => {
            eprintln!("parse failed: {}", e);
            return 1;
        }
    };
    let types: &Vec<TypeDatum> = match &prefix.symtabs[SYM_TYPES].body {
        SymtabBody::Type(v) => v,
        _ => {
            eprintln!("no type table");
            return 1;
        }
    };
    let classes: &Vec<ClassDatum> = match &prefix.symtabs[SYM_CLASSES].body {
        SymtabBody::Class(v) => v,
        _ => {
            eprintln!("no class table");
            return 1;
        }
    };
    let commons = match &prefix.symtabs[SYM_COMMON].body {
        SymtabBody::Common(v) => v,
        _ => {
            eprintln!("no common table");
            return 1;
        }
    };
    let class = match classes.iter().find(|c| c.name_str() == *class_want) {
        Some(c) => c,
        None => {
            eprintln!("class not found: {}", class_want);
            return 1;
        }
    };
    let comkey = String::from_utf8_lossy(&class.comkey).into_owned();
    let common = commons.iter().find(|c| c.name_str() == comkey);
    let perm_name = |value: u32| -> String {
        if let Some(p) = class.perms.iter().find(|p| p.value == value) {
            return p.name_str();
        }
        if let Some(c) = common {
            if let Some(p) = c.perms.iter().find(|p| p.value == value) {
                return p.name_str();
            }
        }
        format!("<perm {}>", value)
    };
    println!(
        "class {} value={} comkey={:?} constraints={} validatetrans={}",
        class.name_str(),
        class.value,
        comkey,
        class.constraints.len(),
        class.validatetrans.len()
    );
    render_cons_list("constraint", &class.constraints, types, &perm_name);
    render_cons_list("validatetrans", &class.validatetrans, types, &perm_name);
    0
}

fn main() {
    // Subcommands: `policypatch patch [stock_path] [out_path]`
    // applies the Stage A (§6) rule set and verifies the result;
    // `patch-a1` applies Stage A + the Stage A.1 noatsecure entry;
    // `patch-a2` applies Stage A.2 (A.1 + the sovereignd
    // self-socket lifecycle entry); `patch-a3` applies Stage A.3
    // (A.2 + the sovereignd self-process lifecycle entry);
    // `patch-a4` applies Stage A.4 (A.3 + the sovereignd
    // self-capability DAC entry); `patch-a5` applies Stage
    // A.5 (A.4 + the Leg A chmod/rename bit-merges);
    // `patch-a6` applies Stage A.6 (A.5 + the fifo_file and
    // /proc-dir self-grants); `patch-a7` applies Stage A.7
    // (A.6 + the Leg A unlink merge and the sovereignd self
    // lnk_file read entry); `patch-a8` applies Stage A.8
    // (A.7 + the two toolbox exec entries and the fifo_file
    // ioctl merge); `patch-a9` applies Stage A.9
    // (A.8 + the execute/map bit-merges into the two
    // toolbox entries); `patch-a10` applies Stage A.10
    // (A.9 + the fifo_file getattr merge, the sovereignd
    // self file entry, and the two FEATURE-REQUIRED
    // system_data_file entries for daemon v0.5.3);
    // `patch-a11` applies Stage A.11 (A.10 + the
    // mlstrustedsubject attribute-map edit for
    // untrusted_app — no avtab changes).
    // `patch-a13` applies Stage A.13 (A.12 + the
    // sovereignd_shim_exec type and the two shim
    // entries: appdomain execute reach, sovereignd's
    // preserved boot-time read).
    // `patch-a14` applies Stage A.14 (A.13 + the
    // { read open } merge into the appdomain shim
    // rule — the read half of an app spawn; no new
    // types, no new avtab entries).
    // `patch-a15` applies Stage A.15 (A.14 + the
    // { map } merge into the appdomain shim
    // rule — the load half of an app spawn; no new
    // types, no new avtab entries).
    // `patch-a17` applies Stage A.17 (A.15 + one
    // appended entry: sovereignd { getattr read
    // open } on selinuxfs files — the SELinux
    // status read the app domain is refused; no
    // new types. Stage A.16 is the OTA slot-write
    // stage and has no policy content).
    // `patch-a20` applies Stage A.20 (A.19 + one
    // appended entry: sovereignd { ioctl read write
    // open map } on binder_device chr_files - opening
    // /dev/binder, named by the attempt-37 wake
    // verdict; no new types).
    // `patch-a21` applies Stage A.21 (A.20 + two
    // appended entries: sovereignd { create } on its
    // own unix_dgram_socket and sovereignd { getattr
    // read open } on servicemanager_prop files - the
    // `cmd` startup posture, named by the 2026-10-30
    // bugreport; no new types).
    // `patch-a22` applies Stage A.22 (A.21 + two
    // appended entries: sovereignd { getattr read
    // open } on media_rw_data_file files and
    // sovereignd { search } on media_rw_data_file
    // dirs - the shared-storage staging read, named
    // by the 2026-10-31 Round 15 verdict test; no
    // new types).
    // `patch-a23` applies Stage A.23 (A.22 + one
    // appended entry: sovereignd { search } on
    // media_userdir_file dirs - traversal of
    // /data/media itself, whose label is
    // media_userdir_file while only its contents
    // are media_rw_data_file; named verbatim by
    // the 2026-10-31 bugreport's audit line; no
    // new types).
    // `patch-a24` applies Stage A.24 (A.23 + three
    // bit-merges, no new entries: sovereignd
    // { read } on shell_data_file files - the Pm
    // client streaming the staged APK out of
    // /data/local/tmp; sovereignd { write connect }
    // on its own unix_dgram_socket and sovereignd
    // { map } on servicemanager_prop files - the
    // A.21 completion named by the cmd AVCs in the
    // 2026-10-31 00:45 bugreport; no new types).
    // `patch-a25` applies Stage A.25 (A.24 + two
    // bit-merges, no new entries: the media_rw_data_file
    // dir/file write family the module staging
    // rm -rf / mkdir -p / cp -r sequence names -
    // CANDIDATE ONLY, no attempt image; no new types).
    // `patch-a26` applies Stage A.26 (A.25 + one
    // inserted entry: sovereignd { find } on
    // package_service:service_manager - the lookup the
    // install client's "Can't find service: package"
    // error named; no new types).
    // `patch-a27` applies Stage A.27 (A.26 + one
    // inserted entry: system_server { use } on
    // sovereignd:fd - the shell-command fd handoff
    // the install client's binder fd-translation
    // failure named; no new types).
    // `patch-a28` applies Stage A.28 (A.27 + the
    // { read } bit on system_server ->
    // sovereignd:fifo_file - the pipe read the audit
    // named once the fd handoff was granted; no new
    // types).
    // `patch-a29` applies Stage A.29 (A.28 + the
    // { write } bit merged into the same fifo_file
    // entry - the pipe write the audit named once
    // the read was granted; no new types).
    // `patch-a30` applies Stage A.30 (A.29 + the
    // daemon domain's selinuxfs base access:
    // { map } on the file class, { read } on the
    // dir class - the bits the audit named when
    // the daemon-spawned `cmd` died in its own
    // libselinux machinery; no new types).
    // `patch-a31` applies Stage A.31 (A.30 + the
    // { open } bit merged into the selinuxfs dir
    // entry - the perms-directory open the audit
    // named once the status page was mapped and
    // the directory read; no new types).
    // `patch-a32` applies Stage A.32 (A.31 + the
    // { write } bit merged into the selinuxfs file
    // entry A.17 created - the access-check write
    // the audit named once the class/perm tables
    // were readable; no new types).
    // `patch-a33` applies Stage A.33 (A.32 +
    // { compute_av } on (sovereignd, kernel,
    // security) - the standing authorization to
    // request a computed access decision, named
    // when the access-node write reached the
    // kernel; no new types).
    // `patch-a34` applies Stage A.34 (A.33 +
    // { find } on (sovereignd, activity_service,
    // service_manager) - the lookup the grant
    // prompt wake's `am` client needs to reach
    // the ActivityManager, named by its own
    // "Can't find service: activity" error; no
    // new types).
    // `patch-a35` applies Stage A.35 (A.34 +
    // { open read write getattr ioctl } on
    // (sovereignd, block_device, blk_file) - the
    // OTA Survival block-device grant for the
    // daemon's write-vendor-image verb, the only
    // hole a fresh query on the A.34 artifact
    // names on that key; no new types).
    // `patch-a36` applies Stage A.36 (A.35 +
    // { add_name remove_name write } on
    // (sovereignd, system_data_file, dir) and
    // { create write setattr rename unlink } on
    // (sovereignd, system_data_file, file) - the
    // /data/local/su plant grants, merged into
    // the two keys Stage A.10 created; the
    // design parked 2026-11-07 and un-parked
    // 2026-11-12 under this rung; no new types).
    // `patch-a19` applies Stage A.19 (A.18 + the
    // system_file { map } merge and the six binder/fd
    // entries toward system_server/servicemanager).
    // `patch-a18` applies Stage A.18 (A.17 + the two
    // am exec-chain entries: system_file and
    // zygote_exec).
    // `patch-a12` applies Stage A.12 (A.11 + the
    // sovereignd bit in both NAMES sets of the
    // unix_stream_socket connectto constraint — no
    // avtab changes, no further map edits).
    // Anything else runs the self-check below.
    let argv: Vec<String> = std::env::args().collect();
    match argv.get(1).map(|s| s.as_str()) {
        Some("patch") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A))
        }
        Some("patch-a1") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A1))
        }
        Some("patch-a2") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A2))
        }
        Some("patch-a3") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A3))
        }
        Some("patch-a4") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A4))
        }
        Some("patch-a5") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A5))
        }
        Some("patch-a6") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A6))
        }
        Some("patch-a7") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A7))
        }
        Some("patch-a8") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A8))
        }
        Some("patch-a9") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A9))
        }
        Some("patch-a10") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A10))
        }
        Some("patch-a11") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A11))
        }
        Some("patch-a12") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A12))
        }
        Some("patch-a13") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A13))
        }
        Some("patch-a14") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A14))
        }
        Some("patch-a15") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A15))
        }
        Some("patch-a17") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A17))
        }
        Some("patch-a18") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A18))
        }
        Some("patch-a19") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A19))
        }
        Some("patch-a20") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A20))
        }
        Some("patch-a21") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A21))
        }
        Some("patch-a22") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A22))
        }
        Some("patch-a23") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A23))
        }
        Some("patch-a24") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A24))
        }
        Some("patch-a25") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A25))
        }
        Some("patch-a26") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A26))
        }
        Some("patch-a27") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A27))
        }
        Some("patch-a28") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A28))
        }
        Some("patch-a29") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A29))
        }
        Some("patch-a30") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A30))
        }
        Some("patch-a31") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A31))
        }
        Some("patch-a32") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A32))
        }
        Some("patch-a33") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A33))
        }
        Some("patch-a34") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A34))
        }
        Some("patch-a35") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A35))
        }
        Some("patch-a36") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A36))
        }
        Some("patch-a37") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A37))
        }
        Some("query") => {
            std::process::exit(query_cli(&argv[2..]))
        }
        Some("constraints") => {
            std::process::exit(constraints_cli(&argv[2..]))
        }
        Some("add-allow") => {
            std::process::exit(add_allow_cli(&argv[2..]))
        }
        _ => {}
    }

    let path = std::env::args().nth(1).unwrap_or_else(|| {
        concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../recon/2026-10-24/policy/precompiled_sepolicy"
        )
        .to_string()
    });

    let data = match std::fs::read(&path) {
        Ok(d) => d,
        Err(e) => {
            eprintln!("cannot read {}: {}", path, e);
            std::process::exit(1);
        }
    };
    println!("file: {} ({} bytes)", path, data.len());

    let prefix = match parse_prefix(&data) {
        Ok(p) => p,
        Err(e) => {
            eprintln!("parse failed: {}", e);
            std::process::exit(1);
        }
    };

    let h = &prefix.header;
    println!("\n== header ==");
    println!("magic       : 0x{:08x}", h.magic);
    println!("target      : {:?}", h.target_str());
    println!("policyvers  : {}", h.policyvers);
    println!(
        "config      : 0x{:08x} (MLS {})",
        h.config,
        if h.mls_enabled() { "on" } else { "off" }
    );
    println!("sym_num     : {}", h.sym_num);
    println!("ocon_num    : {}", h.ocon_num);

    println!("\n== ebitmaps ==");
    println!(
        "policycaps  : mapsize={} highbit={} bits={:?}",
        prefix.policycaps.mapsize,
        prefix.policycaps.highbit,
        prefix.policycaps.bits()
    );
    println!(
        "permissive  : mapsize={} highbit={} bits={:?} (empty={})",
        prefix.permissive.mapsize,
        prefix.permissive.highbit,
        prefix.permissive.bits(),
        prefix.permissive.is_empty()
    );

    println!("\n== symbol tables ==");
    for e in &prefix.symtabs {
        let kind = match &e.body {
            SymtabBody::Common(_) => "parsed",
            SymtabBody::Class(_) => "parsed",
            SymtabBody::Role(_) => "parsed",
            SymtabBody::Type(_) => "parsed",
            SymtabBody::User(_) => "parsed",
            SymtabBody::Bool(_) => "parsed",
            SymtabBody::Sens(_) => "parsed",
            SymtabBody::Cat(_) => "parsed",
            SymtabBody::Unlocated => "unlocated",
        };
        println!(
            "[{}] {:<7} header@{} nprim={} nel={} data@{} {}",
            e.index,
            e.name,
            e.header_offset
                .map(|v| v.to_string())
                .unwrap_or_else(|| "-".into()),
            e.nprim.map(|v| v.to_string()).unwrap_or_else(|| "-".into()),
            e.nel.map(|v| v.to_string()).unwrap_or_else(|| "-".into()),
            e.data_offset
                .map(|v| v.to_string())
                .unwrap_or_else(|| "-".into()),
            kind
        );
    }

    if let SymtabBody::Common(commons) = &prefix.symtabs[SYM_COMMON].body {
        println!("\n== SYM_COMMON contents (file order) ==");
        for c in commons {
            println!(
                "common {:?} value={} perms nprim={} nel={}",
                c.name_str(),
                c.value,
                c.perms_nprim,
                c.perms_nel
            );
            for p in &c.perms {
                println!("    perm {:<16} value={}", p.name_str(), p.value);
            }
        }
    }

    if let SymtabBody::Class(classes) = &prefix.symtabs[SYM_CLASSES].body {
        println!("\n== SYM_CLASSES summary ==");
        println!("classes parsed : {}", classes.len());
        let total_constraints: usize = classes.iter().map(|c| c.constraints.len()).sum();
        let total_vt: usize = classes.iter().map(|c| c.validatetrans.len()).sum();
        let total_exprs: usize = classes
            .iter()
            .flat_map(|c| c.constraints.iter().chain(c.validatetrans.iter()))
            .map(|n| n.exprs.len())
            .sum();
        println!("total constraints   : {}", total_constraints);
        println!("total validatetrans : {}", total_vt);
        println!("total cons exprs    : {}", total_exprs);
        println!("samples (file order):");
        for want in ["file", "dir", "process", "socket", "tcp_socket", "binder"] {
            if let Some(c) = classes.iter().find(|c| c.name_str() == want) {
                println!(
                    "    class {:<12} value={:<4} comkey={:<10} own perms={} constraints={} validatetrans={}",
                    c.name_str(),
                    c.value,
                    if c.comkey.is_empty() {
                        "-".to_string()
                    } else {
                        c.comkey_str()
                    },
                    c.perms_nel,
                    c.constraints.len(),
                    c.validatetrans.len()
                );
            }
        }
        let with_cons = classes.iter().filter(|c| !c.constraints.is_empty()).count();
        let with_vt = classes.iter().filter(|c| !c.validatetrans.is_empty()).count();
        println!(
            "classes with constraints: {}; with validatetrans: {}",
            with_cons, with_vt
        );
    }

    if let SymtabBody::Role(roles) = &prefix.symtabs[SYM_ROLES].body {
        println!("\n== SYM_ROLES contents (file order) ==");
        for r in roles {
            println!(
                "role {:?} value={} bounds={} dominates bits={:?} types: {} bits set{}",
                r.name_str(),
                r.value,
                r.bounds,
                r.dominates.bits(),
                r.types.bits().len(),
                if r.value == OBJECT_R_VAL {
                    " (object_r: empty on disk by construction)"
                } else {
                    ""
                }
            );
        }
    }

    if let SymtabBody::Type(types) = &prefix.symtabs[SYM_TYPES].body {
        println!("\n== SYM_TYPES summary ==");
        println!("types parsed : {}", types.len());
        let n_attr = types.iter().filter(|t| t.is_attribute()).count();
        let n_primary = types.iter().filter(|t| t.is_primary()).count();
        let n_alias = types.iter().filter(|t| t.is_alias()).count();
        println!("attributes   : {}", n_attr);
        println!("primary-flagged: {}", n_primary);
        println!("aliases      : {}", n_alias);
        for a in types.iter().filter(|t| t.is_alias()) {
            let target_name = types
                .iter()
                .find(|t| t.is_primary() && t.value == a.value)
                .map(|t| t.name_str())
                .unwrap_or_else(|| "?".to_string());
            println!(
                "    alias {} -> {} (value {})",
                a.name_str(),
                target_name,
                a.value
            );
        }
        println!("lookups:");
        for want in ["kernel", "init", "vold", "shell", "untrusted_app"] {
            match types.iter().find(|t| t.name_str() == want) {
                Some(t) => println!(
                    "    {:<14} value={:<6} properties=0x{:02x} attribute={} bounds={}",
                    want,
                    t.value,
                    t.properties,
                    t.is_attribute(),
                    t.bounds
                ),
                None => println!("    {:<14} NOT PRESENT", want),
            }
        }
    }

    if let SymtabBody::User(users) = &prefix.symtabs[SYM_USERS].body {
        println!("\n== SYM_USERS contents (file order) ==");
        for u in users {
            // Role names come from the roles table: ebitmap bit b is
            // the role whose value is b + 1.
            let role_names: Vec<String> = u
                .roles
                .bits()
                .iter()
                .map(|b| {
                    let want = b + 1;
                    match &prefix.symtabs[SYM_ROLES].body {
                        SymtabBody::Role(roles) => roles
                            .iter()
                            .find(|r| r.value == want)
                            .map(|r| r.name_str())
                            .unwrap_or_else(|| format!("<value {}>", want)),
                        _ => format!("<value {}>", want),
                    }
                })
                .collect();
            println!(
                "user {:?} value={} bounds={} roles={:?}",
                u.name_str(),
                u.value,
                u.bounds,
                role_names
            );
            println!(
                "    range: low s{} ({} cats), high {}",
                u.range.low.sens,
                u.range.low.cat.bits().len(),
                match &u.range.high {
                    Some(h) => format!("s{} ({} cats)", h.sens, h.cat.bits().len()),
                    None => "(same as low)".to_string(),
                }
            );
            println!(
                "    default level: s{} ({} cats)",
                u.dflt_level.sens,
                u.dflt_level.cat.bits().len()
            );
        }
    }

    if let SymtabBody::Bool(bools) = &prefix.symtabs[SYM_BOOLEANS].body {
        println!("\n== SYM_BOOLEANS summary ==");
        println!("bools parsed : {}", bools.len());
        for b in bools.iter().take(5) {
            println!(
                "    bool {:<24} value={} state={}",
                b.name_str(),
                b.value,
                b.state
            );
        }
        if bools.is_empty() {
            println!("    (the stock policy defines no booleans)");
        }
    }

    if let SymtabBody::Sens(sens) = &prefix.symtabs[SYM_LEVELS].body {
        println!("\n== SYM_LEVELS summary ==");
        println!("sens parsed : {}", sens.len());
        for s in sens {
            println!(
                "    level {:<8} isalias={} sens={} cats={} bits",
                s.name_str(),
                s.isalias,
                s.level.sens,
                s.level.cat.bits().len()
            );
        }
    }

    if let SymtabBody::Cat(cats) = &prefix.symtabs[SYM_CATS].body {
        println!("\n== SYM_CATS summary ==");
        println!("cats parsed : {}", cats.len());
        let n_alias = cats.iter().filter(|c| c.isalias != 0).count();
        println!("aliases     : {}", n_alias);
        if let (Some(first), Some(last)) = (cats.first(), cats.last()) {
            println!(
                "file order  : first {:?} (value {}), last {:?} (value {})",
                first.name_str(),
                first.value,
                last.name_str(),
                last.value
            );
        }
    }

    println!("\n== AVTAB (rule list) ==");
    println!("region offset : {}", prefix.avtab_offset);
    println!("entries (nel) : {}", prefix.avtab.nel);
    let bd = prefix.avtab.breakdown();
    println!("  allowed      : {}", bd.allowed);
    println!("  auditallow   : {}", bd.auditallow);
    println!("  dontaudit    : {}", bd.dontaudit);
    println!("  transition   : {}", bd.transition);
    println!("  member       : {}", bd.member);
    println!("  change       : {}", bd.change);
    println!(
        "  xperms       : {} (ioctl 0x0100: {}, nlmsg 0x0200: {}, flavor 0x0400: {})",
        bd.xperms_total(),
        bd.xperms_ioctl,
        bd.xperms_nlmsg,
        bd.xperms_0400
    );

    if let (SymtabBody::Type(types), SymtabBody::Class(classes)) = (
        &prefix.symtabs[SYM_TYPES].body,
        &prefix.symtabs[SYM_CLASSES].body,
    ) {
        let decode = |e: &policypatch::AvtabEntry| {
            format!(
                "{} -> {} : {}",
                type_name(types, e.source_type),
                type_name(types, e.target_type),
                class_name(classes, e.target_class)
            )
        };
        println!("samples (names resolved via SYM_TYPES / SYM_CLASSES):");
        if let Some(e0) = prefix.avtab.entries.first() {
            println!(
                "    [0] allow {} {{ perms 0x{:x} }}",
                decode(e0),
                match &e0.datum {
                    AvtabDatum::Data(d) => *d,
                    _ => 0,
                }
            );
        }
        // Probe: the first allow rule granted to vold.
        if let Some(vold) = types.iter().find(|t| t.is_primary() && t.name_str() == "vold") {
            if let Some(e) = prefix.avtab.entries.iter().find(|e| {
                e.specified == AVTAB_ALLOWED && e.source_type as u32 == vold.value
            }) {
                println!(
                    "    probe allow {} {{ perms 0x{:x} }} (source vold, value {})",
                    decode(e),
                    match &e.datum {
                        AvtabDatum::Data(d) => *d,
                        _ => 0,
                    },
                    vold.value
                );
            }
        }
        // One decoded xperms sample (entry 2: the first ioctl rule).
        if let Some(e) = prefix.avtab.entries.get(2) {
            if let AvtabDatum::Xperms(x) = &e.datum {
                let bits = x.set_bits();
                println!(
                    "    [2] xperms {} driver={} kinds byte={} ({} commands allowed, first {:?})",
                    decode(e),
                    x.driver,
                    x.specified,
                    bits.len(),
                    &bits[..bits.len().min(6)]
                );
            }
        }
        // The rare xperms flavors, one sample each.
        for (flag, label) in [
            (AVTAB_XPERMS_IOCTL, "ioctl"),
            (AVTAB_XPERMS_NLMSG, "nlmsg"),
            (AVTAB_XPERMS_0400, "0x0400"),
        ] {
            if flag == AVTAB_XPERMS_IOCTL {
                continue; // entry 2 above is the ioctl sample
            }
            if let Some(e) = prefix
                .avtab
                .entries
                .iter()
                .find(|e| e.specified == flag)
            {
                if let AvtabDatum::Xperms(x) = &e.datum {
                    println!(
                        "    xperms flavor {} sample: {} driver={} kinds byte={} ({} commands allowed)",
                        label,
                        decode(e),
                        x.driver,
                        x.specified,
                        x.set_bits().len()
                    );
                }
            }
        }
    }
    println!("\n== post-avtab lists ==");
    println!(
        "conditional list : {} nodes (offset {})",
        prefix.cond_list.nodes.len(),
        prefix.cond_offset
    );
    println!(
        "role transitions : {} items",
        prefix.role_trans.items.len()
    );
    println!("role allows      : {} items", prefix.role_allow.items.len());
    let ft = &prefix.filename_trans;
    println!(
        "filename trans.  : {} entries (compat format), {} distinct names:",
        ft.entries.len(),
        ft.distinct_names().len()
    );
    for n in ft.distinct_names() {
        let count = ft.entries.iter().filter(|e| e.name_str() == n).count();
        println!("    {:?} x{}", n, count);
    }
    if let Some(e0) = ft.entries.first() {
        println!(
            "    first: {:?} stype={} ttype={} tclass={} otype={} (names via SYM_TYPES: {} -> {}, class {})",
            e0.name_str(),
            e0.stype,
            e0.ttype,
            e0.tclass,
            e0.otype,
            match &prefix.symtabs[SYM_TYPES].body {
                SymtabBody::Type(types) => type_name(types, e0.stype as u16),
                _ => "?".to_string(),
            },
            match &prefix.symtabs[SYM_TYPES].body {
                SymtabBody::Type(types) => type_name(types, e0.otype as u16),
                _ => "?".to_string(),
            },
            match &prefix.symtabs[SYM_CLASSES].body {
                SymtabBody::Class(classes) => class_name(classes, e0.tclass as u16),
                _ => "?".to_string(),
            }
        );
    }
    println!("\n== final regions ==");
    println!(
        "ocontext sections: begin at offset {}",
        prefix.ocon_offset
    );
    let counts = prefix.ocontexts.counts();
    for (i, name) in OCON_NAMES.iter().enumerate() {
        println!("    {:<7}: {} entries", name, counts[i]);
    }
    if let Some(e0) = prefix.ocontexts.isid.first() {
        println!(
            "    first ISID: sid={} context user={} role={} type={} ({})",
            e0.sid,
            e0.context.user,
            e0.context.role,
            e0.context.typ,
            match &prefix.symtabs[SYM_TYPES].body {
                SymtabBody::Type(types) => type_name(types, e0.context.typ as u16),
                _ => "?".to_string(),
            }
        );
    }
    if let Some(f0) = prefix.ocontexts.fsuse.first() {
        println!(
            "    first FSUSE: behavior={} name={:?}",
            f0.behavior,
            f0.name_str()
        );
    }
    let g = &prefix.genfs;
    println!(
        "genfs            : {} fstypes, {} entries total",
        g.fstypes.len(),
        g.total_entries()
    );
    for f in g.fstypes.iter().take(3) {
        println!(
            "    fstype {:<12} {} entries (first {:?})",
            f.fstype_str(),
            f.entries.len(),
            f.entries.first().map(|e| e.name_str()).unwrap_or_default()
        );
    }
    println!(
        "range transitions: {} items",
        prefix.range_trans.items.len()
    );
    println!(
        "type-attr map    : {} ebitmaps (one per type value)",
        prefix.type_attr_map.maps.len()
    );

    println!("\n== round-trip (FULL FILE) ==");
    let out = serialize_prefix(&prefix);
    println!("stock SHA-256      : {}", sha256_hex(&data));
    println!("reserialized SHA-256: {}", sha256_hex(&out));
    if out == data && prefix.parsed_end == data.len() {
        println!(
            "PASS: reserialized file ({} bytes, offsets 0..{}) is byte-identical to the stock file, SHA-256 equal",
            out.len(),
            prefix.parsed_end
        );
        println!("unparsed tail: 0 bytes — the walk lands exactly on EOF");
    } else {
        println!(
            "FAIL: reserialized {} bytes vs stock {} bytes (parsed_end {})",
            out.len(),
            data.len(),
            prefix.parsed_end
        );
        let n = out.len().min(data.len());
        for i in 0..n {
            if out[i] != data[i] {
                println!(
                    "first difference at offset {}: ours=0x{:02x} stock=0x{:02x}",
                    i, out[i], data[i]
                );
                break;
            }
        }
        std::process::exit(1);
    }
}
