//! policypatch self-check: parse the stock precompiled_sepolicy, print
//! what was found for a human eyeball pass, and verify the byte-exact
//! round-trip of the parsed prefix (header + policycaps + permissive +
//! SYM_COMMON).
//!
//! Usage: policypatch [path-to-precompiled_sepolicy]

use policypatch::{parse_prefix, serialize_prefix, SymtabBody, SYM_COMMON};

fn main() {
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
            SymtabBody::RawSpan => "raw-span (header only)",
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

    println!("\n== round-trip ==");
    let out = serialize_prefix(&prefix);
    let span = &data[..prefix.parsed_end];
    if out == span {
        println!(
            "PASS: reserialized prefix ({} bytes, offsets 0..{}) is byte-identical to the stock file",
            out.len(),
            prefix.parsed_end
        );
        println!(
            "unparsed tail: {} bytes starting at offset {} (SYM_CLASSES datums onward)",
            data.len() - prefix.tail_offset,
            prefix.tail_offset
        );
    } else {
        println!(
            "FAIL: reserialized {} bytes vs stock span {} bytes",
            out.len(),
            span.len()
        );
        let n = out.len().min(span.len());
        for i in 0..n {
            if out[i] != span[i] {
                println!(
                    "first difference at offset {}: ours=0x{:02x} stock=0x{:02x}",
                    i, out[i], span[i]
                );
                break;
            }
        }
        std::process::exit(1);
    }
}
