//! policypatch — Sovereign's SELinux binary policydb (policy version 30)
//! parser/serializer.
//!
//! Session-1 scope (the round-trip oracle): parse and re-serialize,
//! byte-exactly, the policydb header, the policycaps and permissive
//! ebitmaps, and the complete SYM_COMMON symbol table of Android's stock
//! `precompiled_sepolicy`. The SYM_CLASSES table header (nprim/nel +
//! offsets) is also read; its datums and the remaining six tables are
//! recorded as placeholders until their datum framing lands in a later
//! session.
//!
//! Framing follows the public SELinux reference implementation's writers
//! (libsepol `write.c`): every multi-byte integer is little-endian, and
//! symbol datums appear in the file in hashtab iteration order, which
//! this parser preserves verbatim so serialization reproduces the exact
//! original byte stream.
//!
//! Original code; no libsepol source is used at build or run time.

#![forbid(unsafe_code)]

/// POLICYDB_MAGIC from the reference implementation.
pub const POLICYDB_MAGIC: u32 = 0xf97c_ff8c;
/// POLICYDB_CONFIG_MLS bit in the header config word.
pub const POLICYDB_CONFIG_MLS: u32 = 0x0000_0001;
/// MAPSIZE written by ebitmap_write on 64-bit platforms.
pub const EBITMAP_MAPSIZE: u32 = 64;

/// Symbol table indices, in file order (SYM_* in the reference headers).
pub const SYM_COMMON: usize = 0;
pub const SYM_CLASSES: usize = 1;
pub const SYMTAB_NAMES: [&str; 8] = [
    "common", "class", "role", "type", "user", "bool", "level", "cat",
];

pub type PResult<T> = Result<T, String>;

// ---------------------------------------------------------------------------
// Byte cursor reader / writer
// ---------------------------------------------------------------------------

/// Little-endian cursor over an immutable byte slice.
pub struct Reader<'a> {
    buf: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    pub fn new(buf: &'a [u8]) -> Self {
        Reader { buf, pos: 0 }
    }

    pub fn pos(&self) -> usize {
        self.pos
    }

    pub fn remaining(&self) -> usize {
        self.buf.len() - self.pos
    }

    pub fn bytes(&mut self, n: usize) -> PResult<&'a [u8]> {
        if self.remaining() < n {
            return Err(format!(
                "unexpected EOF at offset {}: need {} bytes, {} remain",
                self.pos,
                n,
                self.remaining()
            ));
        }
        let s = &self.buf[self.pos..self.pos + n];
        self.pos += n;
        Ok(s)
    }

    pub fn u32(&mut self) -> PResult<u32> {
        let b = self.bytes(4)?;
        Ok(u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    pub fn u64(&mut self) -> PResult<u64> {
        let b = self.bytes(8)?;
        Ok(u64::from_le_bytes([
            b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7],
        ]))
    }

    /// Length-prefixed byte string (u32 length, then raw bytes) — the
    /// shape used for the header target string and datum names.
    pub fn len_string(&mut self) -> PResult<Vec<u8>> {
        let len = self.u32()? as usize;
        Ok(self.bytes(len)?.to_vec())
    }
}

/// Growable little-endian byte writer; the mirror image of [`Reader`].
#[derive(Default)]
pub struct Writer {
    buf: Vec<u8>,
}

impl Writer {
    pub fn new() -> Self {
        Writer { buf: Vec::new() }
    }

    pub fn len(&self) -> usize {
        self.buf.len()
    }

    pub fn is_empty(&self) -> bool {
        self.buf.is_empty()
    }

    pub fn u32(&mut self, v: u32) {
        self.buf.extend_from_slice(&v.to_le_bytes());
    }

    pub fn u64(&mut self, v: u64) {
        self.buf.extend_from_slice(&v.to_le_bytes());
    }

    pub fn bytes(&mut self, b: &[u8]) {
        self.buf.extend_from_slice(b);
    }

    pub fn len_string(&mut self, b: &[u8]) {
        self.u32(b.len() as u32);
        self.bytes(b);
    }

    pub fn into_vec(self) -> Vec<u8> {
        self.buf
    }
}

// ---------------------------------------------------------------------------
// ebitmap (write.c: ebitmap_write)
//   MAPSIZE u32, highbit u32, node count u32,
//   then per node { startbit u32, map u64 }
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct EbitmapNode {
    pub startbit: u32,
    pub map: u64,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Ebitmap {
    /// Stored verbatim (expected EBITMAP_MAPSIZE = 64).
    pub mapsize: u32,
    pub highbit: u32,
    pub nodes: Vec<EbitmapNode>,
}

impl Ebitmap {
    pub fn parse(r: &mut Reader) -> PResult<Ebitmap> {
        let mapsize = r.u32()?;
        let highbit = r.u32()?;
        let count = r.u32()? as usize;
        let mut nodes = Vec::with_capacity(count);
        for _ in 0..count {
            let startbit = r.u32()?;
            let map = r.u64()?;
            nodes.push(EbitmapNode { startbit, map });
        }
        Ok(Ebitmap {
            mapsize,
            highbit,
            nodes,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.mapsize);
        w.u32(self.highbit);
        w.u32(self.nodes.len() as u32);
        for n in &self.nodes {
            w.u32(n.startbit);
            w.u64(n.map);
        }
    }

    pub fn is_empty(&self) -> bool {
        self.nodes.iter().all(|n| n.map == 0)
    }

    /// All set bit positions, ascending.
    pub fn bits(&self) -> Vec<u32> {
        let mut out = Vec::new();
        for n in &self.nodes {
            for b in 0..64u32 {
                if (n.map >> b) & 1 == 1 {
                    out.push(n.startbit + b);
                }
            }
        }
        out
    }
}

// ---------------------------------------------------------------------------
// policydb header (write.c: policydb_write, POLICY_KERN path)
//   magic u32, target-string length u32, target-string bytes,
//   policyvers u32, config u32, sym_num u32, ocon_num u32
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Header {
    pub magic: u32,
    pub target: Vec<u8>,
    pub policyvers: u32,
    /// Stored verbatim; bit 0 is POLICYDB_CONFIG_MLS. (The stock file's
    /// word is 0xc0000001 — preserved exactly on round-trip.)
    pub config: u32,
    pub sym_num: u32,
    pub ocon_num: u32,
}

impl Header {
    pub fn parse(r: &mut Reader) -> PResult<Header> {
        let magic = r.u32()?;
        if magic != POLICYDB_MAGIC {
            return Err(format!(
                "bad policydb magic at offset 0: got 0x{:08x}, expected 0x{:08x}",
                magic, POLICYDB_MAGIC
            ));
        }
        let target = r.len_string()?;
        let policyvers = r.u32()?;
        let config = r.u32()?;
        let sym_num = r.u32()?;
        let ocon_num = r.u32()?;
        Ok(Header {
            magic,
            target,
            policyvers,
            config,
            sym_num,
            ocon_num,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.magic);
        w.len_string(&self.target);
        w.u32(self.policyvers);
        w.u32(self.config);
        w.u32(self.sym_num);
        w.u32(self.ocon_num);
    }

    pub fn mls_enabled(&self) -> bool {
        self.config & POLICYDB_CONFIG_MLS != 0
    }

    pub fn target_str(&self) -> String {
        String::from_utf8_lossy(&self.target).into_owned()
    }
}

// ---------------------------------------------------------------------------
// perm datum (write.c: perm_write)
//   name length u32, value u32, name bytes
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PermDatum {
    pub value: u32,
    pub name: Vec<u8>,
}

impl PermDatum {
    pub fn parse(r: &mut Reader) -> PResult<PermDatum> {
        let len = r.u32()? as usize;
        let value = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        Ok(PermDatum { value, name })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.value);
        w.bytes(&self.name);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

// ---------------------------------------------------------------------------
// common datum (write.c: common_write)
//   name length u32, value u32, permissions.nprim u32,
//   permissions.nel u32, name bytes, then nel perm datums
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CommonDatum {
    pub value: u32,
    pub perms_nprim: u32,
    /// Stored verbatim; equals perms.len() in a well-formed file.
    pub perms_nel: u32,
    pub name: Vec<u8>,
    pub perms: Vec<PermDatum>,
}

impl CommonDatum {
    pub fn parse(r: &mut Reader) -> PResult<CommonDatum> {
        let len = r.u32()? as usize;
        let value = r.u32()?;
        let perms_nprim = r.u32()?;
        let perms_nel = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        let mut perms = Vec::with_capacity(perms_nel as usize);
        for _ in 0..perms_nel {
            perms.push(PermDatum::parse(r)?);
        }
        Ok(CommonDatum {
            value,
            perms_nprim,
            perms_nel,
            name,
            perms,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.value);
        w.u32(self.perms_nprim);
        w.u32(self.perms_nel);
        w.bytes(&self.name);
        for p in &self.perms {
            p.write(w);
        }
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }

    pub fn perm(&self, name: &str) -> Option<&PermDatum> {
        self.perms.iter().find(|p| p.name == name.as_bytes())
    }
}

// ---------------------------------------------------------------------------
// Symbol tables
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SymtabBody {
    /// Fully parsed (SYM_COMMON in this milestone).
    Common(Vec<CommonDatum>),
    /// Header read; datum span not yet walked (SYM_CLASSES).
    RawSpan,
    /// Header not yet locatable — an earlier table's datums must be
    /// walked first (SYM_ROLES .. SYM_CATS in this milestone).
    Unlocated,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SymtabEntry {
    pub index: usize,
    pub name: &'static str,
    /// Offset of the (nprim, nel) header; None while unlocated.
    pub header_offset: Option<usize>,
    pub nprim: Option<u32>,
    pub nel: Option<u32>,
    /// Offset of the first datum byte; None while unlocated.
    pub data_offset: Option<usize>,
    pub body: SymtabBody,
}

impl SymtabEntry {
    fn unlocated(index: usize) -> SymtabEntry {
        SymtabEntry {
            index,
            name: SYMTAB_NAMES[index],
            header_offset: None,
            nprim: None,
            nel: None,
            data_offset: None,
            body: SymtabBody::Unlocated,
        }
    }
}

// ---------------------------------------------------------------------------
// The parsed prefix: header + policycaps + permissive + SYM_COMMON (+ the
// SYM_CLASSES header). serialize_prefix() reproduces
// original[..parsed_end] byte-for-byte.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PolicyPrefix {
    pub header: Header,
    pub policycaps: Ebitmap,
    pub permissive: Ebitmap,
    pub symtabs: Vec<SymtabEntry>,
    /// Offset just past the last fully serialized byte — i.e. the
    /// SYM_CLASSES header offset, end of the round-tripped span.
    pub parsed_end: usize,
    /// Offset where the unparsed tail begins (SYM_CLASSES first datum).
    pub tail_offset: usize,
}

pub fn parse_prefix(buf: &[u8]) -> PResult<PolicyPrefix> {
    let mut r = Reader::new(buf);

    let header = Header::parse(&mut r)?;
    if header.sym_num as usize != SYMTAB_NAMES.len() {
        return Err(format!(
            "unexpected sym_num {} (this parser knows {})",
            header.sym_num,
            SYMTAB_NAMES.len()
        ));
    }

    // POLICY_KERN + SELinux + policyvers < POLICYDB_VERSION_NEVERAUDIT:
    // exactly two ebitmaps follow the header (policycaps, permissive_map).
    // A neveraudit ebitmap exists only at much newer versions; the stock
    // v30 file's layout (symtab header at offset 68) confirms its absence.
    let policycaps = Ebitmap::parse(&mut r)?;
    let permissive = Ebitmap::parse(&mut r)?;

    let mut symtabs: Vec<SymtabEntry> = (0..SYMTAB_NAMES.len())
        .map(SymtabEntry::unlocated)
        .collect();

    // SYM_COMMON — fully parsed.
    let common_header_offset = r.pos();
    let common_nprim = r.u32()?;
    let common_nel = r.u32()?;
    let common_data_offset = r.pos();
    let mut commons = Vec::with_capacity(common_nel as usize);
    for _ in 0..common_nel {
        commons.push(CommonDatum::parse(&mut r)?);
    }
    symtabs[SYM_COMMON] = SymtabEntry {
        index: SYM_COMMON,
        name: SYMTAB_NAMES[SYM_COMMON],
        header_offset: Some(common_header_offset),
        nprim: Some(common_nprim),
        nel: Some(common_nel),
        data_offset: Some(common_data_offset),
        body: SymtabBody::Common(commons),
    };

    let parsed_end = r.pos();

    // SYM_CLASSES — header only; datums are a raw span for now. Walking
    // them needs class framing (constraints/validatetrans/defaults),
    // which is a later milestone; tables after it stay Unlocated.
    let class_header_offset = r.pos();
    let class_nprim = r.u32()?;
    let class_nel = r.u32()?;
    let class_data_offset = r.pos();
    symtabs[SYM_CLASSES] = SymtabEntry {
        index: SYM_CLASSES,
        name: SYMTAB_NAMES[SYM_CLASSES],
        header_offset: Some(class_header_offset),
        nprim: Some(class_nprim),
        nel: Some(class_nel),
        data_offset: Some(class_data_offset),
        body: SymtabBody::RawSpan,
    };

    Ok(PolicyPrefix {
        header,
        policycaps,
        permissive,
        symtabs,
        parsed_end,
        tail_offset: class_data_offset,
    })
}

/// Re-serialize everything parse_prefix fully parsed: header, policycaps,
/// permissive, and the SYM_COMMON table (header + datums).
pub fn serialize_prefix(p: &PolicyPrefix) -> Vec<u8> {
    let mut w = Writer::new();
    p.header.write(&mut w);
    p.policycaps.write(&mut w);
    p.permissive.write(&mut w);
    let common = &p.symtabs[SYM_COMMON];
    w.u32(common.nprim.expect("common nprim parsed"));
    w.u32(common.nel.expect("common nel parsed"));
    match &common.body {
        SymtabBody::Common(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_COMMON body must be fully parsed"),
    }
    w.into_vec()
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

    /// The session-1 oracle: the parsed prefix re-serializes to the
    /// original file's bytes, exactly.
    #[test]
    fn roundtrip_prefix_matches_stock_bytes() {
        let data = stock_policy();
        assert_eq!(data.len(), 1_154_543, "unexpected stock policy size");
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let out = serialize_prefix(&prefix);
        assert_eq!(out.len(), prefix.parsed_end);
        assert_eq!(
            out,
            data[..prefix.parsed_end],
            "reserialized prefix differs from the stock bytes"
        );
        // The class header sits exactly at the end of the parsed span.
        assert_eq!(
            prefix.symtabs[SYM_CLASSES].header_offset,
            Some(prefix.parsed_end)
        );
        assert_eq!(prefix.tail_offset, prefix.parsed_end + 8);
    }

    #[test]
    fn header_fields_match_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let h = &prefix.header;
        assert_eq!(h.magic, 0xf97c_ff8c);
        assert_eq!(h.target_str(), "SE Linux");
        assert_eq!(h.policyvers, 30);
        assert_eq!(h.config, 0xc000_0001);
        assert!(h.mls_enabled());
        assert_eq!(h.sym_num, 8);
        assert_eq!(h.ocon_num, 7);
    }

    #[test]
    fn ebitmaps_match_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        assert_eq!(prefix.policycaps.mapsize, EBITMAP_MAPSIZE);
        assert_eq!(prefix.policycaps.bits(), vec![0, 1, 2, 5, 9, 12]);
        assert_eq!(prefix.permissive.mapsize, EBITMAP_MAPSIZE);
        assert!(prefix.permissive.is_empty());
        assert_eq!(prefix.permissive.bits(), Vec::<u32>::new());
    }

    #[test]
    fn common_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_COMMON];
        assert_eq!(entry.header_offset, Some(68));
        assert_eq!(entry.nprim, Some(5));
        assert_eq!(entry.nel, Some(5));
        let commons = match &entry.body {
            SymtabBody::Common(c) => c,
            other => panic!("SYM_COMMON not fully parsed: {:?}", other),
        };
        assert_eq!(commons.len(), 5);
        // First common in file order is "socket" (proven layout).
        let socket = &commons[0];
        assert_eq!(socket.name_str(), "socket");
        assert_eq!(socket.value, 3);
        assert_eq!(socket.perms_nprim, 21);
        assert_eq!(socket.perms_nel, 21);
        assert_eq!(socket.perms.len(), 21);
        // Proven perm values from the offset-chain analysis.
        assert_eq!(socket.perm("getattr").map(|p| p.value), Some(5));
        assert_eq!(socket.perm("create").map(|p| p.value), Some(4));
        assert_eq!(socket.perm("relabelfrom").map(|p| p.value), Some(8));
        // Every common's stored nel agrees with its datum count.
        for c in commons {
            assert_eq!(c.perms.len() as u32, c.perms_nel, "common {}", c.name_str());
        }
    }

    #[test]
    fn later_tables_are_placeholders() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        // SYM_CLASSES: header located, datums a raw span.
        let class = &prefix.symtabs[SYM_CLASSES];
        assert_eq!(class.body, SymtabBody::RawSpan);
        assert!(class.nprim.is_some() && class.nel.is_some());
        // SYM_ROLES..SYM_CATS cannot be located until class datums are
        // walked; they must be honest unlocated placeholders.
        for e in &prefix.symtabs[SYM_CLASSES + 1..] {
            assert_eq!(e.body, SymtabBody::Unlocated, "table {}", e.name);
            assert_eq!(e.header_offset, None);
        }
    }

    #[test]
    fn synthetic_ebitmap_roundtrip() {
        let eb = Ebitmap {
            mapsize: EBITMAP_MAPSIZE,
            highbit: 130,
            nodes: vec![
                EbitmapNode {
                    startbit: 0,
                    map: 0b1011,
                },
                EbitmapNode {
                    startbit: 128,
                    map: 0b10,
                },
            ],
        };
        let mut w = Writer::new();
        eb.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = Ebitmap::parse(&mut r).expect("ebitmap parse failed");
        assert_eq!(back, eb);
        assert_eq!(r.pos(), bytes.len());
        assert_eq!(back.bits(), vec![0, 1, 3, 129]);
    }

    #[test]
    fn synthetic_common_roundtrip() {
        let c = CommonDatum {
            value: 3,
            perms_nprim: 2,
            perms_nel: 2,
            name: b"socket".to_vec(),
            perms: vec![
                PermDatum {
                    value: 4,
                    name: b"create".to_vec(),
                },
                PermDatum {
                    value: 5,
                    name: b"getattr".to_vec(),
                },
            ],
        };
        let mut w = Writer::new();
        c.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = CommonDatum::parse(&mut r).expect("common parse failed");
        assert_eq!(back, c);
        assert_eq!(r.pos(), bytes.len());
    }
}
