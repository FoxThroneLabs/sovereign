#!/usr/bin/env python3
"""Stage A.36 transform for policypatch (mirrors the apply_a35.py method).

Adds Stage A.36 to src/patch.rs and src/main.rs by exact-string
replacement, each with a strict expected occurrence count. Aborts
without writing if any count is off.

A.36 = A.35 + exactly two allow specs, both merging into the
sovereignd -> system_data_file keys Stage A.10 created:
  dir  { add_name remove_name write }
  file { create write setattr rename unlink }
No new types, no other specs.
"""

import sys

PATCH = "src/patch.rs"
MAIN = "src/main.rs"


def replace(text, old, new, count, label):
    found = text.count(old)
    if found != count:
        print(f"ABORT: {label}: expected {count} occurrence(s), found {found}")
        sys.exit(1)
    return text.replace(old, new)


def main():
    with open(PATCH, encoding="utf-8") as f:
        p = f.read()

    # 1. A.36 specs, inserted after a35_allow_specs().
    a35_specs_fn = """fn a35_allow_specs() -> Vec<AllowSpec> {
    vec![
        AllowSpec { source: "sovereignd", target: "block_device",
            class: "blk_file", perms: &A35_BLOCK_DEVICE_PERMS[..] },
    ]
}
"""
    a36_block = a35_specs_fn + """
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
"""
    p = replace(p, a35_specs_fn, a36_block, 1, "a36 specs")

    # 2. Stage enum: A36 after A35.
    p = replace(p, "    A34,\n    A35,\n}\n", "    A34,\n    A35,\n    A36,\n}\n",
                1, "stage enum")

    # 3. includes_a1..a34 lists gain A36 (33 lines end "| Stage::A35)").
    p = replace(p, "| Stage::A35)", "| Stage::A35 | Stage::A36)", 33,
                "includes lists")

    # 4. includes_a35 body + new includes_a36.
    old_inc35 = """    fn includes_a35(self) -> bool {
        matches!(self, Stage::A35)
    }
"""
    new_inc35 = """    fn includes_a35(self) -> bool {
        matches!(self, Stage::A35 | Stage::A36)
    }
    fn includes_a36(self) -> bool {
        matches!(self, Stage::A36)
    }
"""
    p = replace(p, old_inc35, new_inc35, 1, "includes_a35/a36")

    # 5. specs_label arm.
    a35_label_tail = 'Stage A.34 + Stage A.35",'
    p = replace(p, a35_label_tail, 'Stage A.34 + Stage A.35",\n'
                '            Stage::A36 => "§6 + Stage A.1 + Stage A.2 + Stage A.3 + Stage A.4 + Stage A.5 + Stage A.6 + Stage A.7 + Stage A.8 + Stage A.9 + Stage A.10 + Stage A.11 + Stage A.12 + Stage A.13 + Stage A.14 + Stage A.15 + Stage A.17 + Stage A.18 + Stage A.19 + Stage A.20 + Stage A.21 + Stage A.22 + Stage A.23 + Stage A.24 + Stage A.25 + Stage A.26 + Stage A.27 + Stage A.28 + Stage A.29 + Stage A.30 + Stage A.31 + Stage A.32 + Stage A.33 + Stage A.34 + Stage A.35 + Stage A.36",',
                1, "specs_label")

    # 6. banner arm.
    p = replace(p, '            Stage::A35 => "STAGE A.35 PATCH VERIFIED",',
                '            Stage::A35 => "STAGE A.35 PATCH VERIFIED",\n'
                '            Stage::A36 => "STAGE A.36 PATCH VERIFIED",',
                1, "banner")

    # 7. out_name arm.
    p = replace(p, '            Stage::A35 => "precompiled_sepolicy.stageA35",',
                '            Stage::A35 => "precompiled_sepolicy.stageA35",\n'
                '            Stage::A36 => "precompiled_sepolicy.stageA36",',
                1, "out_name")

    # 8. apply_stage_a36 wrapper after apply_stage_a35.
    old_apply35 = """pub fn apply_stage_a35(p: &mut PolicyPrefix) -> PResult<StageAChanges> {
    apply_stage(p, Stage::A35)
}
"""
    new_apply35 = old_apply35 + """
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
"""
    p = replace(p, old_apply35, new_apply35, 1, "apply_stage_a36")

    # 9a. stage_specs collection (apply path).
    old_specs = """        if stage.includes_a35() {
            specs.extend(a35_allow_specs());
        }
"""
    new_specs = old_specs + """        if stage.includes_a36() {
            specs.extend(a36_allow_specs());
        }
"""
    p = replace(p, old_specs, new_specs, 1, "stage_specs a36")

    # 9b. verifier expected-specs collection.
    old_all = """        if stage.includes_a35() {
            all_specs.extend(a35_allow_specs());
        }
"""
    new_all = old_all + """        if stage.includes_a36() {
            all_specs.extend(a36_allow_specs());
        }
"""
    p = replace(p, old_all, new_all, 1, "expected specs a36")

    # 10. verify_stage_a36 wrapper after verify_stage_a35.
    old_verify35 = """pub fn verify_stage_a35(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A35)
}
"""
    new_verify35 = old_verify35 + """
pub fn verify_stage_a36(stock: &[u8], patched: &[u8]) -> PResult<Vec<String>> {
    verify_stage(stock, patched, Stage::A36)
}
"""
    p = replace(p, old_verify35, new_verify35, 1, "verify_stage_a36")

    # 11. Verifier check (cc), inserted after check (bb), before Ok(lines).
    bb_tail = """        lines.push(
            "(bb) PASS Stage A.35 vs Stage A.34: header, symbol tables, type_attr_map and post-avtab regions identical; avtab identical except { open read write getattr ioctl } on (sovereignd, block_device, blk_file) - and nothing else"
                .to_string(),
        );
    }
"""
    cc_block = bb_tail + """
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
"""
    p = replace(p, bb_tail, cc_block, 1, "verifier check (cc)")

    # 12. CLI usage comment.
    p = replace(p, "//      policypatch patch-a35 [stock_path] [out_path]    (Stage A.35)\n",
                "//      policypatch patch-a35 [stock_path] [out_path]    (Stage A.35)\n"
                "//      policypatch patch-a36 [stock_path] [out_path]    (Stage A.36)\n",
                1, "cli comment")

    # 13. The A.36 test, appended after the A.35 test (last test in file).
    a35_test_tail = """        verify_stage_a35(&data, &patched).expect("verify stage A.35");
        assert_no_duplicate_avtab_keys(&patched).expect("gate (f) on A.35 bytes");
    }
}
"""
    a36_test = a35_test_tail[:-2] + """    #[test]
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
            r == "allow sovereignd system_data_file:dir { write add_name remove_name search }"),
            "rules: {:?}", changes.added_rules);
        assert!(changes.added_rules.iter().any(|r|
            r == "allow sovereignd system_data_file:file { read write create getattr setattr unlink rename open }"),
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
"""
    p = replace(p, a35_test_tail, a36_test, 1, "a36 test")

    with open(PATCH, "w", encoding="utf-8") as f:
        f.write(p)
    print("patch.rs transformed")

    with open(MAIN, encoding="utf-8") as f:
        m = f.read()

    # M1. main.rs doc comment for patch-a36.
    old_doc = """    // `patch-a35` applies Stage A.35 (A.34 +
    // { open read write getattr ioctl } on
    // (sovereignd, block_device, blk_file) - the
    // OTA Survival block-device grant for the
    // daemon's write-vendor-image verb, the only
    // hole a fresh query on the A.34 artifact
    // names on that key; no new types).
"""
    new_doc = old_doc + """    // `patch-a36` applies Stage A.36 (A.35 +
    // { add_name remove_name write } on
    // (sovereignd, system_data_file, dir) and
    // { create write setattr rename unlink } on
    // (sovereignd, system_data_file, file) - the
    // /data/local/su plant grants, merged into
    // the two keys Stage A.10 created; the
    // design parked 2026-11-07 and un-parked
    // 2026-11-12 under this rung; no new types).
"""
    m = replace(m, old_doc, new_doc, 1, "main.rs doc")

    # M2. main.rs dispatch arm.
    old_arm = """        Some("patch-a35") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A35))
        }
"""
    new_arm = old_arm + """        Some("patch-a36") => {
            std::process::exit(policypatch::patch::patch_cli(&argv[2..], policypatch::patch::Stage::A36))
        }
"""
    m = replace(m, old_arm, new_arm, 1, "main.rs dispatch")

    with open(MAIN, "w", encoding="utf-8") as f:
        f.write(m)
    print("main.rs transformed")


if __name__ == "__main__":
    main()
