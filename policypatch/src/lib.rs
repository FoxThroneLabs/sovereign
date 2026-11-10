//! policypatch — Sovereign's SELinux binary policydb (policy version 30)
//! parser/serializer.
//!
//! Current scope (the round-trip oracle): parse and re-serialize,
//! byte-exactly, the ENTIRE policydb — the header, the policycaps
//! and permissive ebitmaps, and all eight symbol tables of Android's
//! stock `precompiled_sepolicy` — SYM_COMMON, SYM_CLASSES, SYM_ROLES,
//! SYM_TYPES, SYM_USERS, SYM_BOOLEANS, SYM_LEVELS (sens) and SYM_CATS
//! — including class constraints and validatetrans expressions and
//! the users' MLS ranges — the avtab, the rule list that follows the
//! symbol tables (62,373 entries in this file, xperms included), the
//! four post-avtab lists policydb_write emits next, in order: the
//! conditional list (empty here — the stock policy defines no
//! booleans), the role transitions (empty), the role allows (empty),
//! and the filename transitions (237 compat-format entries) — and
//! finally the ocontext sections (27 ISID + 21 FSUSE entries here),
//! the genfs region (24 fstypes, 792 entries), the range transitions
//! (empty) and the type-attribute map (one ebitmap per type value,
//! 3,225 of them). `parsed_end` equals the file length exactly: the
//! round-trip covers the whole file, and the oracle test also checks
//! SHA-256 equality of the reserialization.
//!
//! Region map of a v30 kernel policydb after the symbol tables, in
//! policydb_write order (write.c): avtab → conditional list → role
//! transitions → role allows → filename transitions → ocontext
//! sections (ocon_num of them) → genfs → range transitions →
//! type-attribute map. Note the range transitions come AFTER the
//! ocontext/genfs regions, not immediately after the filename
//! transitions.
//!
//! Framing follows the public SELinux reference implementation's writers
//! (libsepol `write.c`): every multi-byte integer is little-endian, and
//! symbol datums appear in the file in hashtab iteration order, which
//! this parser preserves verbatim so serialization reproduces the exact
//! original byte stream.
//!
//! Original code; no libsepol source is used at build or run time.

#![forbid(unsafe_code)]

pub mod patch;

/// POLICYDB_MAGIC from the reference implementation.
pub const POLICYDB_MAGIC: u32 = 0xf97c_ff8c;
/// POLICYDB_CONFIG_MLS bit in the header config word.
pub const POLICYDB_CONFIG_MLS: u32 = 0x0000_0001;
/// MAPSIZE written by ebitmap_write on 64-bit platforms.
pub const EBITMAP_MAPSIZE: u32 = 64;

/// Symbol table indices, in file order (SYM_* in the reference headers).
pub const SYM_COMMON: usize = 0;
pub const SYM_CLASSES: usize = 1;
pub const SYM_ROLES: usize = 2;
pub const SYM_TYPES: usize = 3;
pub const SYM_USERS: usize = 4;
pub const SYM_BOOLEANS: usize = 5;
pub const SYM_LEVELS: usize = 6;
pub const SYM_CATS: usize = 7;
pub const SYMTAB_NAMES: [&str; 8] = [
    "common", "class", "role", "type", "user", "bool", "level", "cat",
];

/// Constraint expression types (CEXPR_* in the reference headers).
/// Only CEXPR_NAMES carries a payload after the fixed 3-u32 expr header
/// (an ebitmap plus a type set); the rest are pure operators/attrs.
pub const CEXPR_NOT: u32 = 1;
pub const CEXPR_AND: u32 = 2;
pub const CEXPR_OR: u32 = 3;
pub const CEXPR_ATTR: u32 = 4;
pub const CEXPR_NAMES: u32 = 5;

/// AVTAB key "specified" bits (the reference avtab headers). A key's
/// specified selects the rule kind; in this v30 file every entry's
/// specified is exactly one bit.
pub const AVTAB_ALLOWED: u16 = 0x0001;
pub const AVTAB_AUDITALLOW: u16 = 0x0002;
/// The dontaudit kind (named AUDITDENY in the reference headers).
pub const AVTAB_AUDITDENY: u16 = 0x0004;
pub const AVTAB_AV_MASK: u16 = 0x0007;
pub const AVTAB_TRANSITION: u16 = 0x0010;
pub const AVTAB_MEMBER: u16 = 0x0020;
pub const AVTAB_CHANGE: u16 = 0x0040;
pub const AVTAB_TYPE_MASK: u16 = 0x0070;

/// Extended-permissions flavors in the key's specified. All three
/// carry the identical datum on the wire — an xperms specified byte, a
/// driver byte, and eight u32 bitmap words — and the reference
/// avtab_write_item tests them through a single AVTAB_XPERMS mask.
/// 0x0100 is the long-standing ioctl flavor (1,184 entries in this
/// file; the driver byte is the ioctl driver number). 0x0200 (4
/// entries: self-rules on a netlink socket class, driver 0) is the
/// nlmsg flavor. 0x0400 (3 entries, driver 84) is a third flavor the
/// fetched reference does not name; it is recorded as observed.
pub const AVTAB_XPERMS_IOCTL: u16 = 0x0100;
pub const AVTAB_XPERMS_NLMSG: u16 = 0x0200;
pub const AVTAB_XPERMS_0400: u16 = 0x0400;
pub const AVTAB_XPERMS_MASK: u16 = 0x0700;
/// Every specified bit this parser accepts; anything outside it means
/// the framing disagrees with the file, and parsing stops.
pub const AVTAB_SPECIFIED_KNOWN: u16 = 0x0777;

/// The xperms datum's own specified byte is a bitmask of these (an
/// allowed and an auditallow rule can share one bitmap: byte 3).
pub const AVTAB_XPERMS_ALLOWED: u8 = 0x01;
pub const AVTAB_XPERMS_AUDITALLOW: u8 = 0x02;
pub const AVTAB_XPERMS_DONTAUDIT: u8 = 0x04;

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

    pub fn u8(&mut self) -> PResult<u8> {
        Ok(self.bytes(1)?[0])
    }

    pub fn u16(&mut self) -> PResult<u16> {
        let b = self.bytes(2)?;
        Ok(u16::from_le_bytes([b[0], b[1]]))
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

    pub fn u8(&mut self, v: u8) {
        self.buf.push(v);
    }

    pub fn u16(&mut self, v: u16) {
        self.buf.extend_from_slice(&v.to_le_bytes());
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
// type set (write.c: type_set_write)
//   types ebitmap, negset ebitmap, flags u32
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TypeSet {
    pub types: Ebitmap,
    pub negset: Ebitmap,
    pub flags: u32,
}

impl TypeSet {
    pub fn parse(r: &mut Reader) -> PResult<TypeSet> {
        let types = Ebitmap::parse(r)?;
        let negset = Ebitmap::parse(r)?;
        let flags = r.u32()?;
        Ok(TypeSet {
            types,
            negset,
            flags,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        self.types.write(w);
        self.negset.write(w);
        w.u32(self.flags);
    }
}

// ---------------------------------------------------------------------------
// constraint expressions and nodes (write.c: write_cons_helper; the count
// prefix differs by call site: class datums store the constraints count
// in the datum header, validatetrans stores it inline before the list)
//   node: permissions u32, nexpr u32, then nexpr exprs
//   expr: expr_type u32, attr u32, op u32,
//         plus — only for CEXPR_NAMES — names ebitmap, type_names type set
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConsExpr {
    pub expr_type: u32,
    pub attr: u32,
    pub op: u32,
    /// Payload present iff expr_type == CEXPR_NAMES.
    pub names: Option<(Ebitmap, TypeSet)>,
}

impl ConsExpr {
    pub fn parse(r: &mut Reader) -> PResult<ConsExpr> {
        let at = r.pos();
        let expr_type = r.u32()?;
        let attr = r.u32()?;
        let op = r.u32()?;
        let names = match expr_type {
            CEXPR_NOT | CEXPR_AND | CEXPR_OR | CEXPR_ATTR => None,
            CEXPR_NAMES => {
                let eb = Ebitmap::parse(r)?;
                let ts = TypeSet::parse(r)?;
                Some((eb, ts))
            }
            other => {
                return Err(format!(
                    "unknown constraint expr_type {} at offset {} \
                     (framing disagrees with the spec; refusing to guess)",
                    other, at
                ));
            }
        };
        Ok(ConsExpr {
            expr_type,
            attr,
            op,
            names,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.expr_type);
        w.u32(self.attr);
        w.u32(self.op);
        if let Some((eb, ts)) = &self.names {
            eb.write(w);
            ts.write(w);
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ConstraintNode {
    pub permissions: u32,
    pub exprs: Vec<ConsExpr>,
}

impl ConstraintNode {
    pub fn parse(r: &mut Reader) -> PResult<ConstraintNode> {
        let permissions = r.u32()?;
        let nexpr = r.u32()? as usize;
        let mut exprs = Vec::with_capacity(nexpr);
        for _ in 0..nexpr {
            exprs.push(ConsExpr::parse(r)?);
        }
        Ok(ConstraintNode { permissions, exprs })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.permissions);
        w.u32(self.exprs.len() as u32);
        for e in &self.exprs {
            e.write(w);
        }
    }
}

fn parse_cons_list(r: &mut Reader, ncons: u32) -> PResult<Vec<ConstraintNode>> {
    let mut out = Vec::with_capacity(ncons as usize);
    for _ in 0..ncons {
        out.push(ConstraintNode::parse(r)?);
    }
    Ok(out)
}

fn write_cons_list(w: &mut Writer, nodes: &[ConstraintNode]) {
    for n in nodes {
        n.write(w);
    }
}

// ---------------------------------------------------------------------------
// class datum (write.c: class_write, POLICY_KERN path)
//   name length u32, comkey length u32, value u32, permissions.nprim u32,
//   permissions.nel u32 (0 when the class declares no perms of its own),
//   constraints count u32, name bytes, comkey bytes (if length > 0),
//   then nel perm datums, then the constraints list, then the
//   validatetrans count u32 and its list, then default_user /
//   default_role / default_range u32s, then default_type u32.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ClassDatum {
    pub value: u32,
    pub perms_nprim: u32,
    /// Stored verbatim; equals perms.len() in a well-formed file. Zero
    /// means the class uses its common's permission table wholesale.
    pub perms_nel: u32,
    pub name: Vec<u8>,
    /// The common this class draws shared permissions from; empty when
    /// the file stores no comkey (comkey length 0).
    pub comkey: Vec<u8>,
    pub perms: Vec<PermDatum>,
    pub constraints: Vec<ConstraintNode>,
    pub validatetrans: Vec<ConstraintNode>,
    pub default_user: u32,
    pub default_role: u32,
    /// Stored verbatim. (libsepol's writer may rewrite a GLBLUB value
    /// when emitting from in-memory structures at low policy versions;
    /// this parser round-trips the on-disk u32 exactly as stored.)
    pub default_range: u32,
    pub default_type: u32,
}

impl ClassDatum {
    pub fn parse(r: &mut Reader) -> PResult<ClassDatum> {
        let len = r.u32()? as usize;
        let len2 = r.u32()? as usize;
        let value = r.u32()?;
        let perms_nprim = r.u32()?;
        let perms_nel = r.u32()?;
        let ncons = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        let comkey = r.bytes(len2)?.to_vec();
        let mut perms = Vec::with_capacity(perms_nel as usize);
        for _ in 0..perms_nel {
            perms.push(PermDatum::parse(r)?);
        }
        let constraints = parse_cons_list(r, ncons)?;
        let nvt = r.u32()?;
        let validatetrans = parse_cons_list(r, nvt)?;
        let default_user = r.u32()?;
        let default_role = r.u32()?;
        let default_range = r.u32()?;
        let default_type = r.u32()?;
        Ok(ClassDatum {
            value,
            perms_nprim,
            perms_nel,
            name,
            comkey,
            perms,
            constraints,
            validatetrans,
            default_user,
            default_role,
            default_range,
            default_type,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.comkey.len() as u32);
        w.u32(self.value);
        w.u32(self.perms_nprim);
        w.u32(self.perms_nel);
        w.u32(self.constraints.len() as u32);
        w.bytes(&self.name);
        w.bytes(&self.comkey);
        for p in &self.perms {
            p.write(w);
        }
        write_cons_list(w, &self.constraints);
        w.u32(self.validatetrans.len() as u32);
        write_cons_list(w, &self.validatetrans);
        w.u32(self.default_user);
        w.u32(self.default_role);
        w.u32(self.default_range);
        w.u32(self.default_type);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }

    pub fn comkey_str(&self) -> String {
        String::from_utf8_lossy(&self.comkey).into_owned()
    }

    pub fn perm(&self, name: &str) -> Option<&PermDatum> {
        self.perms.iter().find(|p| p.name == name.as_bytes())
    }
}

// ---------------------------------------------------------------------------
// role datum (write.c: role_write, POLICY_KERN path)
//   name length u32, value u32, bounds u32, name bytes,
//   dominates ebitmap, then types ebitmap.
// For kernel policy the writer emits only the `types` ebitmap of the
// role's type set (negset/flags are not on disk), and for object_r it
// emits an empty ebitmap in place of the role's real type set. The
// parser stores both ebitmaps verbatim, so serialization reproduces
// the file exactly, object_r included.
// ---------------------------------------------------------------------------

/// The fixed value of the object_r role (OBJECT_R_VAL).
pub const OBJECT_R_VAL: u32 = 1;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RoleDatum {
    pub value: u32,
    pub bounds: u32,
    pub name: Vec<u8>,
    pub dominates: Ebitmap,
    /// The role's type set, reduced on disk to its types ebitmap.
    pub types: Ebitmap,
}

impl RoleDatum {
    pub fn parse(r: &mut Reader) -> PResult<RoleDatum> {
        let len = r.u32()? as usize;
        let value = r.u32()?;
        let bounds = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        let dominates = Ebitmap::parse(r)?;
        let types = Ebitmap::parse(r)?;
        Ok(RoleDatum {
            value,
            bounds,
            name,
            dominates,
            types,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.value);
        w.u32(self.bounds);
        w.bytes(&self.name);
        self.dominates.write(w);
        self.types.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

// ---------------------------------------------------------------------------
// type datum (write.c: type_write, POLICY_KERN path)
//   name length u32, value u32, properties u32, bounds u32, name bytes.
// The separate `primary` u32 and the trailing types ebitmap exist only
// in module (non-KERN) policy; for kernel policy the PRIMARY property
// bit carries the primary marker, and attribute member types live in
// the type_attr_map array — a later policydb region, not this table.
// ---------------------------------------------------------------------------

/// type datum property bits (TYPEDATUM_PROPERTY_* in the reference
/// headers). In a kernel policy only PRIMARY and ATTRIBUTE are set by
/// the writer; the rest are module-policy-only.
/// An alias datum is the one entry with no bits at all: its flavor is
/// TYPE_ALIAS in memory, its value is its target type's value, and the
/// kernel writer emits neither an ALIAS bit nor a value of its own.
pub const TYPEDATUM_PROPERTY_PRIMARY: u32 = 0x0000_0001;
pub const TYPEDATUM_PROPERTY_ATTRIBUTE: u32 = 0x0000_0002;
pub const TYPEDATUM_PROPERTY_ALIAS: u32 = 0x0000_0004;
pub const TYPEDATUM_PROPERTY_PERMISSIVE: u32 = 0x0000_0008;
pub const TYPEDATUM_PROPERTY_NEVERAUDIT: u32 = 0x0000_0010;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TypeDatum {
    pub value: u32,
    /// Stored verbatim; decode with the TYPEDATUM_PROPERTY_* bits.
    pub properties: u32,
    pub bounds: u32,
    pub name: Vec<u8>,
}

impl TypeDatum {
    pub fn parse(r: &mut Reader) -> PResult<TypeDatum> {
        let len = r.u32()? as usize;
        let value = r.u32()?;
        let properties = r.u32()?;
        let bounds = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        Ok(TypeDatum {
            value,
            properties,
            bounds,
            name,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.value);
        w.u32(self.properties);
        w.u32(self.bounds);
        w.bytes(&self.name);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }

    pub fn is_primary(&self) -> bool {
        self.properties & TYPEDATUM_PROPERTY_PRIMARY != 0
    }

    pub fn is_attribute(&self) -> bool {
        self.properties & TYPEDATUM_PROPERTY_ATTRIBUTE != 0
    }

    /// An alias: owns no value of its own (see the property-bits note).
    pub fn is_alias(&self) -> bool {
        !self.is_primary() && !self.is_attribute()
    }
}

// ---------------------------------------------------------------------------
// MLS level and range (write.c: mls_write_level, mls_write_range_helper)
//   level: sens u32, categories ebitmap.
//   range: count u32 (1 or 2), low level's sens u32, the high level's
//   sens u32 (only when count == 2), the low level's categories
//   ebitmap, the high level's categories ebitmap (count == 2 only).
// The writer collapses the range to one level when low == high in BOTH
// sens and categories; the reader re-expands it by copying, so a
// one-level range on disk means high == low semantically.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MlsLevel {
    pub sens: u32,
    pub cat: Ebitmap,
}

impl MlsLevel {
    pub fn parse(r: &mut Reader) -> PResult<MlsLevel> {
        let sens = r.u32()?;
        let cat = Ebitmap::parse(r)?;
        Ok(MlsLevel { sens, cat })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.sens);
        self.cat.write(w);
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MlsRange {
    pub low: MlsLevel,
    /// The high level, present on disk iff the stored count was 2.
    pub high: Option<MlsLevel>,
}

impl MlsRange {
    pub fn parse(r: &mut Reader) -> PResult<MlsRange> {
        let at = r.pos();
        let count = r.u32()?;
        if count != 1 && count != 2 {
            return Err(format!(
                "MLS range at offset {}: count {} is neither 1 nor 2 \
                 (framing disagrees with mls_read_range_helper; \
                 refusing to guess)",
                at, count
            ));
        }
        let low_sens = r.u32()?;
        let high_sens = if count == 2 { Some(r.u32()?) } else { None };
        let low_cat = Ebitmap::parse(r)?;
        let high = match high_sens {
            Some(sens) => Some(MlsLevel {
                sens,
                cat: Ebitmap::parse(r)?,
            }),
            None => None,
        };
        Ok(MlsRange {
            low: MlsLevel {
                sens: low_sens,
                cat: low_cat,
            },
            high,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        match &self.high {
            None => {
                w.u32(1);
                w.u32(self.low.sens);
                self.low.cat.write(w);
            }
            Some(high) => {
                w.u32(2);
                w.u32(self.low.sens);
                w.u32(high.sens);
                self.low.cat.write(w);
                high.cat.write(w);
            }
        }
    }
}

// ---------------------------------------------------------------------------
// user datum (write.c: user_write, POLICY_KERN path)
//   name length u32, value u32, bounds u32, name bytes, roles ebitmap,
//   MLS range (helper framing above), default MLS level.
// The module-policy branches (role_set_write for the roles, the
// semantic range/level helpers with their category-range lists) are
// never taken for a kernel policy and are not implemented.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct UserDatum {
    pub value: u32,
    pub bounds: u32,
    pub name: Vec<u8>,
    /// Role values minus one, as ebitmap bits (ebitmap bit b = the
    /// role whose value is b + 1).
    pub roles: Ebitmap,
    pub range: MlsRange,
    pub dflt_level: MlsLevel,
}

impl UserDatum {
    pub fn parse(r: &mut Reader) -> PResult<UserDatum> {
        let len = r.u32()? as usize;
        let value = r.u32()?;
        let bounds = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        let roles = Ebitmap::parse(r)?;
        let range = MlsRange::parse(r)?;
        let dflt_level = MlsLevel::parse(r)?;
        Ok(UserDatum {
            value,
            bounds,
            name,
            roles,
            range,
            dflt_level,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.value);
        w.u32(self.bounds);
        w.bytes(&self.name);
        self.roles.write(w);
        self.range.write(w);
        self.dflt_level.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

// ---------------------------------------------------------------------------
// bool datum (write.c: cond_write_bool, POLICY_KERN path)
//   value u32, state u32, name length u32, name bytes.
// Field order differs from the other symbol datums (value and state
// precede the length). The trailing flags u32 exists only in module
// policy and is never written for POLICY_KERN.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BoolDatum {
    pub value: u32,
    /// Stored verbatim: 0 = false, nonzero = true.
    pub state: u32,
    pub name: Vec<u8>,
}

impl BoolDatum {
    pub fn parse(r: &mut Reader) -> PResult<BoolDatum> {
        let value = r.u32()?;
        let state = r.u32()?;
        let len = r.u32()? as usize;
        let name = r.bytes(len)?.to_vec();
        Ok(BoolDatum { value, state, name })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.value);
        w.u32(self.state);
        w.u32(self.name.len() as u32);
        w.bytes(&self.name);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

// ---------------------------------------------------------------------------
// sens datum (SYM_LEVELS; write.c: sens_write)
//   name length u32, isalias u32, name bytes, MLS level.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SensDatum {
    /// Stored verbatim: nonzero marks an alias of another level.
    pub isalias: u32,
    pub name: Vec<u8>,
    pub level: MlsLevel,
}

impl SensDatum {
    pub fn parse(r: &mut Reader) -> PResult<SensDatum> {
        let len = r.u32()? as usize;
        let isalias = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        let level = MlsLevel::parse(r)?;
        Ok(SensDatum {
            isalias,
            name,
            level,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.isalias);
        w.bytes(&self.name);
        self.level.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

// ---------------------------------------------------------------------------
// cat datum (write.c: cat_write)
//   name length u32, value u32, isalias u32, name bytes.
// Neither the writer nor the reader emits any version-conditional
// trailer for cat datums at policy version 30 — the datum ends with
// the name (verified against both sides of the reference
// implementation).
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CatDatum {
    pub value: u32,
    /// Stored verbatim: nonzero marks an alias of another category.
    pub isalias: u32,
    pub name: Vec<u8>,
}

impl CatDatum {
    pub fn parse(r: &mut Reader) -> PResult<CatDatum> {
        let len = r.u32()? as usize;
        let value = r.u32()?;
        let isalias = r.u32()?;
        let name = r.bytes(len)?.to_vec();
        Ok(CatDatum {
            value,
            isalias,
            name,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.u32(self.value);
        w.u32(self.isalias);
        w.bytes(&self.name);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

// ---------------------------------------------------------------------------
// avtab — the rule list (write.c: avtab_write / avtab_write_item)
//   nel u32, then nel items in hashtab order.
//   item: source_type u16, target_type u16, target_class u16,
//         specified u16, then the datum:
//         - if specified & AVTAB_XPERMS_MASK: xperms — specified u8,
//           driver u8, perms[8] u32 (the 256-bit command bitmap)
//         - else: one u32 — a permission bitmask for the AV kinds
//           (allowed / auditallow / dontaudit), or the new type value
//           for the type kinds (transition / member / change)
//   The reader in the reference (avtab_read_item, mirrored by the
//   avrule xperms reader in policydb.c) confirms the same layout.
// ---------------------------------------------------------------------------

/// An extended-permissions datum: which rule kinds share the bitmap
/// (the AVTAB_XPERMS_* byte bitmask), the driver/protocol byte, and
/// the 256-bit bitmap of permitted command numbers (8 u32 words).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AvtabXperms {
    pub specified: u8,
    pub driver: u8,
    pub perms: [u32; 8],
}

impl AvtabXperms {
    pub fn parse(r: &mut Reader) -> PResult<AvtabXperms> {
        let specified = r.u8()?;
        let driver = r.u8()?;
        let mut perms = [0u32; 8];
        for word in perms.iter_mut() {
            *word = r.u32()?;
        }
        Ok(AvtabXperms {
            specified,
            driver,
            perms,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u8(self.specified);
        w.u8(self.driver);
        for word in self.perms.iter() {
            w.u32(*word);
        }
    }

    /// All set bit positions in the command bitmap, ascending.
    pub fn set_bits(&self) -> Vec<u32> {
        let mut out = Vec::new();
        for (i, word) in self.perms.iter().enumerate() {
            for b in 0..32u32 {
                if (word >> b) & 1 == 1 {
                    out.push(i as u32 * 32 + b);
                }
            }
        }
        out
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AvtabDatum {
    /// A plain u32: permission bitmask, or new type for type rules.
    Data(u32),
    /// An extended-permissions structure.
    Xperms(AvtabXperms),
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct AvtabEntry {
    pub source_type: u16,
    pub target_type: u16,
    pub target_class: u16,
    /// The rule-kind bit (AVTAB_*); selects the datum's shape.
    pub specified: u16,
    pub datum: AvtabDatum,
}

impl AvtabEntry {
    pub fn parse(r: &mut Reader, index: usize) -> PResult<AvtabEntry> {
        let at = r.pos();
        let source_type = r.u16()?;
        let target_type = r.u16()?;
        let target_class = r.u16()?;
        let specified = r.u16()?;
        if specified == 0 || specified & !AVTAB_SPECIFIED_KNOWN != 0 {
            return Err(format!(
                "avtab entry {} at offset {}: specified 0x{:04x} is zero \
                 or carries bits outside the known AVTAB_* set 0x{:04x} \
                 (framing disagrees with the file; refusing to guess)",
                index, at, specified, AVTAB_SPECIFIED_KNOWN
            ));
        }
        let datum = if specified & AVTAB_XPERMS_MASK != 0 {
            AvtabDatum::Xperms(AvtabXperms::parse(r)?)
        } else {
            AvtabDatum::Data(r.u32()?)
        };
        Ok(AvtabEntry {
            source_type,
            target_type,
            target_class,
            specified,
            datum,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u16(self.source_type);
        w.u16(self.target_type);
        w.u16(self.target_class);
        w.u16(self.specified);
        match &self.datum {
            AvtabDatum::Data(d) => w.u32(*d),
            AvtabDatum::Xperms(x) => x.write(w),
        }
    }

    pub fn is_xperms(&self) -> bool {
        matches!(self.datum, AvtabDatum::Xperms(_))
    }
}

/// Entry counts by rule kind, from the entries' specified bits.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct AvtabBreakdown {
    pub allowed: usize,
    pub auditallow: usize,
    /// dontaudit (AVTAB_AUDITDENY).
    pub dontaudit: usize,
    pub transition: usize,
    pub member: usize,
    pub change: usize,
    pub xperms_ioctl: usize,
    pub xperms_nlmsg: usize,
    pub xperms_0400: usize,
}

impl AvtabBreakdown {
    pub fn total(&self) -> usize {
        self.allowed
            + self.auditallow
            + self.dontaudit
            + self.transition
            + self.member
            + self.change
            + self.xperms_ioctl
            + self.xperms_nlmsg
            + self.xperms_0400
    }

    pub fn xperms_total(&self) -> usize {
        self.xperms_ioctl + self.xperms_nlmsg + self.xperms_0400
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Avtab {
    /// The stored entry count; equals entries.len() in a well-formed
    /// file (avtab_write emits a->nel, the live entry count — the
    /// avtab has no nprim/nel split like the symbol tables).
    pub nel: u32,
    pub entries: Vec<AvtabEntry>,
}

impl Avtab {
    pub fn parse(r: &mut Reader) -> PResult<Avtab> {
        let nel = r.u32()?;
        let mut entries = Vec::with_capacity(nel as usize);
        for i in 0..nel as usize {
            entries.push(AvtabEntry::parse(r, i)?);
        }
        Ok(Avtab { nel, entries })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.nel);
        for e in &self.entries {
            e.write(w);
        }
    }

    pub fn breakdown(&self) -> AvtabBreakdown {
        let mut b = AvtabBreakdown::default();
        for e in &self.entries {
            match e.specified {
                AVTAB_ALLOWED => b.allowed += 1,
                AVTAB_AUDITALLOW => b.auditallow += 1,
                AVTAB_AUDITDENY => b.dontaudit += 1,
                AVTAB_TRANSITION => b.transition += 1,
                AVTAB_MEMBER => b.member += 1,
                AVTAB_CHANGE => b.change += 1,
                AVTAB_XPERMS_IOCTL => b.xperms_ioctl += 1,
                AVTAB_XPERMS_NLMSG => b.xperms_nlmsg += 1,
                AVTAB_XPERMS_0400 => b.xperms_0400 += 1,
                // parse() rejects unknown bits, so a specified that
                // reaches here is a combination of known bits; this
                // file contains none, but count it by its parts
                // rather than dropping it silently.
                other => {
                    if other & AVTAB_ALLOWED != 0 {
                        b.allowed += 1;
                    }
                    if other & AVTAB_AUDITALLOW != 0 {
                        b.auditallow += 1;
                    }
                    if other & AVTAB_AUDITDENY != 0 {
                        b.dontaudit += 1;
                    }
                    if other & AVTAB_TRANSITION != 0 {
                        b.transition += 1;
                    }
                    if other & AVTAB_MEMBER != 0 {
                        b.member += 1;
                    }
                    if other & AVTAB_CHANGE != 0 {
                        b.change += 1;
                    }
                    if other & AVTAB_XPERMS_IOCTL != 0 {
                        b.xperms_ioctl += 1;
                    }
                    if other & AVTAB_XPERMS_NLMSG != 0 {
                        b.xperms_nlmsg += 1;
                    }
                    if other & AVTAB_XPERMS_0400 != 0 {
                        b.xperms_0400 += 1;
                    }
                }
            }
        }
        b
    }
}

// ---------------------------------------------------------------------------
// Post-avtab lists (write.c: policydb_write, POLICY_KERN path). In
// file order: conditional list, role transitions, role allows,
// filename transitions. (The ocontext sections, genfs, range
// transitions and the type-attribute map follow; they are not part
// of the parsed prefix yet.)
// ---------------------------------------------------------------------------

/// One boolean-expression atom of a conditional node (write.c:
/// cond_write_node). NOTE: a kernel-policy conditional expression is
/// a flat (expr_type, boolean) pair list — NOT the ConsExpr shape
/// used by class constraints/validatetrans: no operator payload and
/// no NAMES payload follows the pair. expr_type uses the CEXPR_*
/// values (NOT and ATTR carry the boolean's value in `boolean`; AND
/// and OR are pure operators and store 0 there).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CondExpr {
    pub expr_type: u32,
    /// The boolean's value (a SYM_BOOLEANS value) for NOT/ATTR exprs.
    pub boolean: u32,
}

impl CondExpr {
    pub fn parse(r: &mut Reader) -> PResult<CondExpr> {
        let at = r.pos();
        let expr_type = r.u32()?;
        let boolean = r.u32()?;
        if !(CEXPR_NOT..=CEXPR_NAMES).contains(&expr_type) {
            return Err(format!(
                "conditional expr at offset {}: expr_type {} outside \
                 the CEXPR_* range 1..=5 (framing disagrees with \
                 cond_write_node; refusing to guess)",
                at, expr_type
            ));
        }
        Ok(CondExpr { expr_type, boolean })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.expr_type);
        w.u32(self.boolean);
    }
}

/// One conditional rule block (write.c: cond_write_node, POLICY_KERN
/// path): current state u32, the boolean expression, then the true
/// and false rule lists. Each rule list is a count u32 followed by
/// that many avtab items in the exact avtab_write_item encoding
/// (cond_write_av_list) — the rules are stored inline here, not in
/// the main avtab. (The module-policy path writes avrule blocks and
/// a trailing flags u32 instead; never taken for a kernel policy.)
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CondNode {
    pub cur_state: u32,
    pub exprs: Vec<CondExpr>,
    pub true_list: Vec<AvtabEntry>,
    pub false_list: Vec<AvtabEntry>,
}

impl CondNode {
    pub fn parse(r: &mut Reader) -> PResult<CondNode> {
        let cur_state = r.u32()?;
        let nexpr = r.u32()? as usize;
        let mut exprs = Vec::with_capacity(nexpr);
        for _ in 0..nexpr {
            exprs.push(CondExpr::parse(r)?);
        }
        let true_list = parse_cond_av_list(r)?;
        let false_list = parse_cond_av_list(r)?;
        Ok(CondNode {
            cur_state,
            exprs,
            true_list,
            false_list,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.cur_state);
        w.u32(self.exprs.len() as u32);
        for e in &self.exprs {
            e.write(w);
        }
        write_cond_av_list(w, &self.true_list);
        write_cond_av_list(w, &self.false_list);
    }
}

fn parse_cond_av_list(r: &mut Reader) -> PResult<Vec<AvtabEntry>> {
    let n = r.u32()? as usize;
    let mut out = Vec::with_capacity(n);
    for i in 0..n {
        out.push(AvtabEntry::parse(r, i)?);
    }
    Ok(out)
}

fn write_cond_av_list(w: &mut Writer, list: &[AvtabEntry]) {
    w.u32(list.len() as u32);
    for e in list {
        e.write(w);
    }
}

/// The conditional list (write.c: cond_write_list): a count u32,
/// then that many cond nodes. Empty in any policy that defines no
/// booleans — including this stock file.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CondList {
    pub nodes: Vec<CondNode>,
}

impl CondList {
    pub fn parse(r: &mut Reader) -> PResult<CondList> {
        let n = r.u32()? as usize;
        let mut nodes = Vec::with_capacity(n);
        for _ in 0..n {
            nodes.push(CondNode::parse(r)?);
        }
        Ok(CondList { nodes })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.nodes.len() as u32);
        for n in &self.nodes {
            n.write(w);
        }
    }
}

/// One role transition (write.c: role_trans_write): role, type and
/// new_role u32s, then the class u32 (the class field is written for
/// every policy version this parser targets; it only disappears
/// below the role-trans-class version, far older than v30).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RoleTransItem {
    pub role: u32,
    pub typ: u32,
    pub new_role: u32,
    pub tclass: u32,
}

impl RoleTransItem {
    pub fn parse(r: &mut Reader) -> PResult<RoleTransItem> {
        let role = r.u32()?;
        let typ = r.u32()?;
        let new_role = r.u32()?;
        let tclass = r.u32()?;
        Ok(RoleTransItem {
            role,
            typ,
            new_role,
            tclass,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.role);
        w.u32(self.typ);
        w.u32(self.new_role);
        w.u32(self.tclass);
    }
}

/// The role transition list: a count u32, then that many items.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RoleTransList {
    pub items: Vec<RoleTransItem>,
}

impl RoleTransList {
    pub fn parse(r: &mut Reader) -> PResult<RoleTransList> {
        let n = r.u32()? as usize;
        let mut items = Vec::with_capacity(n);
        for _ in 0..n {
            items.push(RoleTransItem::parse(r)?);
        }
        Ok(RoleTransList { items })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.items.len() as u32);
        for i in &self.items {
            i.write(w);
        }
    }
}

/// One role allow pair (write.c: role_allow_write): the role that
/// may transition, and the role it may transition to.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RoleAllowItem {
    pub role: u32,
    pub new_role: u32,
}

impl RoleAllowItem {
    pub fn parse(r: &mut Reader) -> PResult<RoleAllowItem> {
        let role = r.u32()?;
        let new_role = r.u32()?;
        Ok(RoleAllowItem { role, new_role })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.role);
        w.u32(self.new_role);
    }
}

/// The role allow list: a count u32, then that many pairs.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RoleAllowList {
    pub items: Vec<RoleAllowItem>,
}

impl RoleAllowList {
    pub fn parse(r: &mut Reader) -> PResult<RoleAllowList> {
        let n = r.u32()? as usize;
        let mut items = Vec::with_capacity(n);
        for _ in 0..n {
            items.push(RoleAllowItem::parse(r)?);
        }
        Ok(RoleAllowList { items })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.items.len() as u32);
        for i in &self.items {
            i.write(w);
        }
    }
}

/// One filename transition, COMPAT encoding (write.c:
/// filename_write_one_compat / policydb.c:
/// filename_trans_read_one_compat). filename_trans_write selects
/// the compat writer whenever the policy version is below
/// POLICYDB_VERSION_COMP_FTRANS — which includes v30: each rule is
/// written expanded, one record per (name, source type) pair:
/// name length u32, name bytes, then stype, ttype, tclass and
/// otype u32s. (The compressed format — name once, then per-datum
/// stypes ebitmaps — only appears at the newer version.)
///
/// The bytes convict the compat choice for this file: read as the
/// compressed format, the first record's tclass would be 3159, far
/// outside the class space; read as compat, all 237 records keep
/// every field in range and the walk lands exactly on the first
/// ocontext section's count.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FilenameTransEntry {
    pub name: Vec<u8>,
    pub stype: u32,
    pub ttype: u32,
    pub tclass: u32,
    pub otype: u32,
}

impl FilenameTransEntry {
    pub fn parse(r: &mut Reader) -> PResult<FilenameTransEntry> {
        let len = r.u32()? as usize;
        let name = r.bytes(len)?.to_vec();
        let stype = r.u32()?;
        let ttype = r.u32()?;
        let tclass = r.u32()?;
        let otype = r.u32()?;
        Ok(FilenameTransEntry {
            name,
            stype,
            ttype,
            tclass,
            otype,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.name.len() as u32);
        w.bytes(&self.name);
        w.u32(self.stype);
        w.u32(self.ttype);
        w.u32(self.tclass);
        w.u32(self.otype);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

/// The filename transition list: a count u32 (the EXPANDED rule
/// count in compat mode — several entries can share one name),
/// then that many entries in file (hashtab) order.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FilenameTransList {
    pub entries: Vec<FilenameTransEntry>,
}

impl FilenameTransList {
    pub fn parse(r: &mut Reader) -> PResult<FilenameTransList> {
        let n = r.u32()? as usize;
        let mut entries = Vec::with_capacity(n);
        for _ in 0..n {
            entries.push(FilenameTransEntry::parse(r)?);
        }
        Ok(FilenameTransList { entries })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.entries.len() as u32);
        for e in &self.entries {
            e.write(w);
        }
    }

    /// Distinct names in first-appearance order.
    pub fn distinct_names(&self) -> Vec<String> {
        let mut out: Vec<String> = Vec::new();
        for e in &self.entries {
            let n = e.name_str();
            if !out.contains(&n) {
                out.push(n);
            }
        }
        out
    }
}

/// One range transition (write.c: range_write / range_write_helper):
/// source type, target type and target class u32s, then the MLS
/// range. In policydb_write order the range transition region sits
/// after the ocontext sections and genfs; the items are written as
/// a counted list (see RangeTransList below).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RangeTransItem {
    pub source_type: u32,
    pub target_type: u32,
    pub target_class: u32,
    pub range: MlsRange,
}

impl RangeTransItem {
    pub fn parse(r: &mut Reader) -> PResult<RangeTransItem> {
        let source_type = r.u32()?;
        let target_type = r.u32()?;
        let target_class = r.u32()?;
        let range = MlsRange::parse(r)?;
        Ok(RangeTransItem {
            source_type,
            target_type,
            target_class,
            range,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.source_type);
        w.u32(self.target_type);
        w.u32(self.target_class);
        self.range.write(w);
    }
}

// ---------------------------------------------------------------------------
// Security context (write.c: context_write, POLICY_KERN path)
//   user u32, role u32, type u32, then the MLS range (helper framing).
// The three values are symbol values (1-based) into SYM_USERS,
// SYM_ROLES and SYM_TYPES.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PolicyContext {
    pub user: u32,
    pub role: u32,
    pub typ: u32,
    pub range: MlsRange,
}

impl PolicyContext {
    pub fn parse(r: &mut Reader) -> PResult<PolicyContext> {
        let user = r.u32()?;
        let role = r.u32()?;
        let typ = r.u32()?;
        let range = MlsRange::parse(r)?;
        Ok(PolicyContext {
            user,
            role,
            typ,
            range,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.user);
        w.u32(self.role);
        w.u32(self.typ);
        self.range.write(w);
    }
}

// ---------------------------------------------------------------------------
// Ocontext sections (write.c: ocontext_write_selinux). Section order
// follows the OCON_* constants; a v30 SELinux kernel policydb has
// ocon_num == 7 sections. Each section is a count u32 followed by that
// many entries:
//   ISID : sid u32, context
//   FS   : name len + bytes, context[0], context[1]
//   PORT : protocol u32, low port u32, high port u32, context
//   NETIF: name len + bytes, context[0], context[1]
//   NODE : addr word, mask word, context — the words hold IPv4
//          addr/mask in network order and pass through the file
//          unconverted; they are stored here as the raw u32 words the
//          little-endian cursor reads, so writing reproduces the
//          exact bytes.
//   FSUSE: behavior u32, name len + bytes, context
//   NODE6: 4 addr words, 4 mask words (network order, same treatment
//          as NODE), context
// The ISID section's count omits any SID with no context assigned
// (the writer skips those); on disk the count is simply the number
// of entries present, which is what is stored here.
// ---------------------------------------------------------------------------

/// Ocontext section indices, in file order (OCON_* constants).
pub const OCON_ISID: usize = 0;
pub const OCON_FS: usize = 1;
pub const OCON_PORT: usize = 2;
pub const OCON_NETIF: usize = 3;
pub const OCON_NODE: usize = 4;
pub const OCON_FSUSE: usize = 5;
pub const OCON_NODE6: usize = 6;
pub const OCON_NAMES: [&str; 7] = [
    "isid", "fs", "port", "netif", "node", "fsuse", "node6",
];

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconIsid {
    pub sid: u32,
    pub context: PolicyContext,
}

impl OconIsid {
    pub fn parse(r: &mut Reader) -> PResult<OconIsid> {
        let sid = r.u32()?;
        let context = PolicyContext::parse(r)?;
        Ok(OconIsid { sid, context })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.sid);
        self.context.write(w);
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconFs {
    pub name: Vec<u8>,
    pub context0: PolicyContext,
    pub context1: PolicyContext,
}

impl OconFs {
    pub fn parse(r: &mut Reader) -> PResult<OconFs> {
        let name = r.len_string()?;
        let context0 = PolicyContext::parse(r)?;
        let context1 = PolicyContext::parse(r)?;
        Ok(OconFs {
            name,
            context0,
            context1,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.len_string(&self.name);
        self.context0.write(w);
        self.context1.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconPort {
    pub protocol: u32,
    pub low_port: u32,
    pub high_port: u32,
    pub context: PolicyContext,
}

impl OconPort {
    pub fn parse(r: &mut Reader) -> PResult<OconPort> {
        let protocol = r.u32()?;
        let low_port = r.u32()?;
        let high_port = r.u32()?;
        let context = PolicyContext::parse(r)?;
        Ok(OconPort {
            protocol,
            low_port,
            high_port,
            context,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.protocol);
        w.u32(self.low_port);
        w.u32(self.high_port);
        self.context.write(w);
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconNetif {
    pub name: Vec<u8>,
    pub context0: PolicyContext,
    pub context1: PolicyContext,
}

impl OconNetif {
    pub fn parse(r: &mut Reader) -> PResult<OconNetif> {
        let name = r.len_string()?;
        let context0 = PolicyContext::parse(r)?;
        let context1 = PolicyContext::parse(r)?;
        Ok(OconNetif {
            name,
            context0,
            context1,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.len_string(&self.name);
        self.context0.write(w);
        self.context1.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconNode {
    /// Raw word as stored (IPv4 address in network order).
    pub addr: u32,
    /// Raw word as stored (IPv4 mask in network order).
    pub mask: u32,
    pub context: PolicyContext,
}

impl OconNode {
    pub fn parse(r: &mut Reader) -> PResult<OconNode> {
        let addr = r.u32()?;
        let mask = r.u32()?;
        let context = PolicyContext::parse(r)?;
        Ok(OconNode { addr, mask, context })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.addr);
        w.u32(self.mask);
        self.context.write(w);
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconFsuse {
    pub behavior: u32,
    pub name: Vec<u8>,
    pub context: PolicyContext,
}

impl OconFsuse {
    pub fn parse(r: &mut Reader) -> PResult<OconFsuse> {
        let behavior = r.u32()?;
        let name = r.len_string()?;
        let context = PolicyContext::parse(r)?;
        Ok(OconFsuse {
            behavior,
            name,
            context,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.behavior);
        w.len_string(&self.name);
        self.context.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OconNode6 {
    /// Raw words as stored (IPv6 address in network order).
    pub addr: [u32; 4],
    /// Raw words as stored (IPv6 mask in network order).
    pub mask: [u32; 4],
    pub context: PolicyContext,
}

impl OconNode6 {
    pub fn parse(r: &mut Reader) -> PResult<OconNode6> {
        let mut addr = [0u32; 4];
        for a in addr.iter_mut() {
            *a = r.u32()?;
        }
        let mut mask = [0u32; 4];
        for m in mask.iter_mut() {
            *m = r.u32()?;
        }
        let context = PolicyContext::parse(r)?;
        Ok(OconNode6 { addr, mask, context })
    }

    pub fn write(&self, w: &mut Writer) {
        for a in self.addr.iter() {
            w.u32(*a);
        }
        for m in self.mask.iter() {
            w.u32(*m);
        }
        self.context.write(w);
    }
}

/// All ocon_num ocontext sections, in OCON_* order. Only the v30
/// SELinux set of seven sections is implemented; parse rejects any
/// other ocon_num rather than guessing section shapes.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Ocontexts {
    pub isid: Vec<OconIsid>,
    pub fs: Vec<OconFs>,
    pub port: Vec<OconPort>,
    pub netif: Vec<OconNetif>,
    pub node: Vec<OconNode>,
    pub fsuse: Vec<OconFsuse>,
    pub node6: Vec<OconNode6>,
}

impl Ocontexts {
    pub fn parse(r: &mut Reader, ocon_num: u32) -> PResult<Ocontexts> {
        if ocon_num as usize != OCON_NAMES.len() {
            return Err(format!(
                "ocon_num {} at the ocontext sections: this parser \
                 knows the {} SELinux v30 sections (framing would \
                 disagree; refusing to guess)",
                ocon_num,
                OCON_NAMES.len()
            ));
        }
        let mut out = Ocontexts::default();
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.isid.push(OconIsid::parse(r)?);
        }
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.fs.push(OconFs::parse(r)?);
        }
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.port.push(OconPort::parse(r)?);
        }
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.netif.push(OconNetif::parse(r)?);
        }
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.node.push(OconNode::parse(r)?);
        }
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.fsuse.push(OconFsuse::parse(r)?);
        }
        let n = r.u32()? as usize;
        for _ in 0..n {
            out.node6.push(OconNode6::parse(r)?);
        }
        Ok(out)
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.isid.len() as u32);
        for e in &self.isid {
            e.write(w);
        }
        w.u32(self.fs.len() as u32);
        for e in &self.fs {
            e.write(w);
        }
        w.u32(self.port.len() as u32);
        for e in &self.port {
            e.write(w);
        }
        w.u32(self.netif.len() as u32);
        for e in &self.netif {
            e.write(w);
        }
        w.u32(self.node.len() as u32);
        for e in &self.node {
            e.write(w);
        }
        w.u32(self.fsuse.len() as u32);
        for e in &self.fsuse {
            e.write(w);
        }
        w.u32(self.node6.len() as u32);
        for e in &self.node6 {
            e.write(w);
        }
    }

    /// Per-section entry counts, in OCON_* order.
    pub fn counts(&self) -> [usize; 7] {
        [
            self.isid.len(),
            self.fs.len(),
            self.port.len(),
            self.netif.len(),
            self.node.len(),
            self.fsuse.len(),
            self.node6.len(),
        ]
    }

    /// Every context in the sections, in file order (FS and NETIF
    /// contribute both of theirs). For cross-validation.
    pub fn contexts(&self) -> Vec<&PolicyContext> {
        let mut out = Vec::new();
        for e in &self.isid {
            out.push(&e.context);
        }
        for e in &self.fs {
            out.push(&e.context0);
            out.push(&e.context1);
        }
        for e in &self.port {
            out.push(&e.context);
        }
        for e in &self.netif {
            out.push(&e.context0);
            out.push(&e.context1);
        }
        for e in &self.node {
            out.push(&e.context);
        }
        for e in &self.fsuse {
            out.push(&e.context);
        }
        for e in &self.node6 {
            out.push(&e.context);
        }
        out
    }
}

// ---------------------------------------------------------------------------
// genfs (write.c: genfs_write)
//   fstype count u32, then per fstype: name len + bytes, entry
//   count u32, then per entry: path len + bytes, sclass u32,
//   context.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GenfsEntry {
    pub name: Vec<u8>,
    pub sclass: u32,
    pub context: PolicyContext,
}

impl GenfsEntry {
    pub fn parse(r: &mut Reader) -> PResult<GenfsEntry> {
        let name = r.len_string()?;
        let sclass = r.u32()?;
        let context = PolicyContext::parse(r)?;
        Ok(GenfsEntry {
            name,
            sclass,
            context,
        })
    }

    pub fn write(&self, w: &mut Writer) {
        w.len_string(&self.name);
        w.u32(self.sclass);
        self.context.write(w);
    }

    pub fn name_str(&self) -> String {
        String::from_utf8_lossy(&self.name).into_owned()
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GenfsFstype {
    pub fstype: Vec<u8>,
    pub entries: Vec<GenfsEntry>,
}

impl GenfsFstype {
    pub fn parse(r: &mut Reader) -> PResult<GenfsFstype> {
        let fstype = r.len_string()?;
        let n = r.u32()? as usize;
        let mut entries = Vec::with_capacity(n);
        for _ in 0..n {
            entries.push(GenfsEntry::parse(r)?);
        }
        Ok(GenfsFstype { fstype, entries })
    }

    pub fn write(&self, w: &mut Writer) {
        w.len_string(&self.fstype);
        w.u32(self.entries.len() as u32);
        for e in &self.entries {
            e.write(w);
        }
    }

    pub fn fstype_str(&self) -> String {
        String::from_utf8_lossy(&self.fstype).into_owned()
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Genfs {
    pub fstypes: Vec<GenfsFstype>,
}

impl Genfs {
    pub fn parse(r: &mut Reader) -> PResult<Genfs> {
        let n = r.u32()? as usize;
        let mut fstypes = Vec::with_capacity(n);
        for _ in 0..n {
            fstypes.push(GenfsFstype::parse(r)?);
        }
        Ok(Genfs { fstypes })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.fstypes.len() as u32);
        for f in &self.fstypes {
            f.write(w);
        }
    }

    /// Total genfs entries across all fstypes.
    pub fn total_entries(&self) -> usize {
        self.fstypes.iter().map(|f| f.entries.len()).sum()
    }
}

// ---------------------------------------------------------------------------
// Range transition list region (write.c: range_write)
//   count u32 (the range_tr hashtab's nel), then that many
//   RangeTransItem records in hashtab iteration order.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RangeTransList {
    pub items: Vec<RangeTransItem>,
}

impl RangeTransList {
    pub fn parse(r: &mut Reader) -> PResult<RangeTransList> {
        let n = r.u32()? as usize;
        let mut items = Vec::with_capacity(n);
        for _ in 0..n {
            items.push(RangeTransItem::parse(r)?);
        }
        Ok(RangeTransList { items })
    }

    pub fn write(&self, w: &mut Writer) {
        w.u32(self.items.len() as u32);
        for it in &self.items {
            it.write(w);
        }
    }
}

// ---------------------------------------------------------------------------
// Type-attribute map (policydb_write, final region): one ebitmap per
// type value — p_types.nprim ebitmaps, no count word. Type value v's
// bitmap (index v - 1) holds the attribute values the type belongs
// to. The file ends immediately after the last ebitmap.
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TypeAttrMap {
    pub maps: Vec<Ebitmap>,
}

impl TypeAttrMap {
    pub fn parse(r: &mut Reader, ntypes: usize) -> PResult<TypeAttrMap> {
        let mut maps = Vec::with_capacity(ntypes);
        for _ in 0..ntypes {
            maps.push(Ebitmap::parse(r)?);
        }
        Ok(TypeAttrMap { maps })
    }

    pub fn write(&self, w: &mut Writer) {
        for m in &self.maps {
            m.write(w);
        }
    }
}

// ---------------------------------------------------------------------------
// SHA-256 (FIPS 180-4), implemented from the standard so the oracle
// can state the reserialized file's hash without any external crate.
// ---------------------------------------------------------------------------

const SHA256_K: [u32; 64] = [
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1,
    0x923f82a4, 0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3,
    0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786,
    0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147,
    0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
    0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
    0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a,
    0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208,
    0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
];

/// Lowercase hex SHA-256 digest of `data`.
pub fn sha256_hex(data: &[u8]) -> String {
    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c,
        0x1f83d9ab, 0x5be0cd19,
    ];
    let bitlen = (data.len() as u64).wrapping_mul(8);
    let mut msg: Vec<u8> = Vec::with_capacity(data.len() + 72);
    msg.extend_from_slice(data);
    msg.push(0x80);
    while msg.len() % 64 != 56 {
        msg.push(0);
    }
    msg.extend_from_slice(&bitlen.to_be_bytes());
    let mut w = [0u32; 64];
    for block in msg.chunks_exact(64) {
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                block[4 * i],
                block[4 * i + 1],
                block[4 * i + 2],
                block[4 * i + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16]
                .wrapping_add(s0)
                .wrapping_add(w[i - 7])
                .wrapping_add(s1);
        }
        let (mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh) =
            (h[0], h[1], h[2], h[3], h[4], h[5], h[6], h[7]);
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let t1 = hh
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(SHA256_K[i])
                .wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let t2 = s0.wrapping_add(maj);
            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(t1);
            d = c;
            c = b;
            b = a;
            a = t1.wrapping_add(t2);
        }
        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
        h[5] = h[5].wrapping_add(f);
        h[6] = h[6].wrapping_add(g);
        h[7] = h[7].wrapping_add(hh);
    }
    let mut out = String::with_capacity(64);
    for v in h.iter() {
        out.push_str(&format!("{:08x}", v));
    }
    out
}

// ---------------------------------------------------------------------------
// Symbol tables
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SymtabBody {
    /// Fully parsed (SYM_COMMON).
    Common(Vec<CommonDatum>),
    /// Fully parsed (SYM_CLASSES).
    Class(Vec<ClassDatum>),
    /// Fully parsed (SYM_ROLES).
    Role(Vec<RoleDatum>),
    /// Fully parsed (SYM_TYPES).
    Type(Vec<TypeDatum>),
    /// Fully parsed (SYM_USERS).
    User(Vec<UserDatum>),
    /// Fully parsed (SYM_BOOLEANS).
    Bool(Vec<BoolDatum>),
    /// Fully parsed (SYM_LEVELS).
    Sens(Vec<SensDatum>),
    /// Fully parsed (SYM_CATS).
    Cat(Vec<CatDatum>),
    /// Header not yet locatable — an earlier table's datums must be
    /// walked first (no table remains in this state now that all
    /// eight are parsed; kept for future region work).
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
// The parsed policy: header + policycaps + permissive + all eight
// symbol tables + the avtab + the four post-avtab lists (conditional
// list, role transitions, role allows, filename transitions) + the
// final regions (ocontext sections, genfs, range transitions,
// type-attribute map). serialize_prefix() now reproduces the ENTIRE
// file byte-for-byte; parsed_end == the file length and the tail is
// empty. ("prefix" is kept in the names for continuity with the
// earlier milestones, when only a prefix was parsed.)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct PolicyPrefix {
    pub header: Header,
    pub policycaps: Ebitmap,
    pub permissive: Ebitmap,
    pub symtabs: Vec<SymtabEntry>,
    /// Offset of the avtab's nel word — the first post-symtab region,
    /// immediately after SYM_CATS.
    pub avtab_offset: usize,
    /// The rule list, fully parsed.
    pub avtab: Avtab,
    /// Offset of the conditional list's count word — the first
    /// post-avtab list, immediately after the avtab.
    pub cond_offset: usize,
    /// The conditional list (empty in this stock policy).
    pub cond_list: CondList,
    /// The role transitions (empty in this stock policy).
    pub role_trans: RoleTransList,
    /// The role allows (empty in this stock policy).
    pub role_allow: RoleAllowList,
    /// The filename transitions (237 compat entries here).
    pub filename_trans: FilenameTransList,
    /// Offset of the first ocontext section's count word — the end
    /// of the filename transitions.
    pub ocon_offset: usize,
    /// The ocontext sections (7 in this file).
    pub ocontexts: Ocontexts,
    /// The genfs region (24 fstypes, 792 entries here).
    pub genfs: Genfs,
    /// The range transition list region (empty here).
    pub range_trans: RangeTransList,
    /// The type-attribute map: one ebitmap per type value (3,225).
    pub type_attr_map: TypeAttrMap,
    /// Offset just past the last serialized byte. With the final
    /// regions parsed this equals the file length exactly.
    pub parsed_end: usize,
    /// Offset where the unparsed tail begins; equal to parsed_end
    /// and to the file length — the tail is empty.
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

    // SYM_CLASSES — fully parsed (header + all datums, in file order).
    let class_header_offset = r.pos();
    let class_nprim = r.u32()?;
    let class_nel = r.u32()?;
    let class_data_offset = r.pos();
    let mut classes = Vec::with_capacity(class_nel as usize);
    for _ in 0..class_nel {
        classes.push(ClassDatum::parse(&mut r)?);
    }
    symtabs[SYM_CLASSES] = SymtabEntry {
        index: SYM_CLASSES,
        name: SYMTAB_NAMES[SYM_CLASSES],
        header_offset: Some(class_header_offset),
        nprim: Some(class_nprim),
        nel: Some(class_nel),
        data_offset: Some(class_data_offset),
        body: SymtabBody::Class(classes),
    };

    // SYM_ROLES — fully parsed (header + all datums, in file order).
    // Kernel policy carries only real roles here: the writer skips
    // role attributes entirely for POLICY_KERN (their count is
    // deducted from the header by the writer's caller).
    let role_header_offset = r.pos();
    let role_nprim = r.u32()?;
    let role_nel = r.u32()?;
    let role_data_offset = r.pos();
    let mut roles = Vec::with_capacity(role_nel as usize);
    for i in 0..role_nel {
        let at = r.pos();
        let role = RoleDatum::parse(&mut r).map_err(|e| {
            format!("SYM_ROLES datum {} at offset {}: {}", i, at, e)
        })?;
        if role.value < 1 || role.value > role_nel {
            return Err(format!(
                "SYM_ROLES datum {} ({:?}) at offset {}: value {} outside 1..={}",
                i,
                role.name_str(),
                at,
                role.value,
                role_nel
            ));
        }
        roles.push(role);
    }
    {
        let mut seen = vec![false; role_nel as usize + 1];
        for role in &roles {
            if seen[role.value as usize] {
                return Err(format!(
                    "SYM_ROLES: duplicate value {} (role {:?})",
                    role.value,
                    role.name_str()
                ));
            }
            seen[role.value as usize] = true;
        }
    }
    symtabs[SYM_ROLES] = SymtabEntry {
        index: SYM_ROLES,
        name: SYMTAB_NAMES[SYM_ROLES],
        header_offset: Some(role_header_offset),
        nprim: Some(role_nprim),
        nel: Some(role_nel),
        data_offset: Some(role_data_offset),
        body: SymtabBody::Role(roles),
    };

    // SYM_TYPES — fully parsed (header + all datums, in file order).
    // Types, attributes and aliases share this one table.
    let type_header_offset = r.pos();
    let type_nprim = r.u32()?;
    let type_nel = r.u32()?;
    let type_data_offset = r.pos();
    let mut types = Vec::with_capacity((type_nel as usize).min(8192));
    for i in 0..type_nel {
        let at = r.pos();
        let typ = TypeDatum::parse(&mut r).map_err(|e| {
            format!("SYM_TYPES datum {} at offset {}: {}", i, at, e)
        })?;
        if typ.value < 1 || typ.value > type_nprim {
            return Err(format!(
                "SYM_TYPES datum {} ({:?}) at offset {}: value {} outside 1..={} (nprim)",
                i,
                typ.name_str(),
                at,
                typ.value,
                type_nprim
            ));
        }
        types.push(typ);
    }
    {
        // Value semantics in a kernel policy: PRIMARY datums own the
        // value space 1..=nprim, uniquely and completely. An alias
        // datum (neither PRIMARY nor ATTRIBUTE) owns no value — it
        // reuses its target's. Stock Android has exactly one alias
        // (rs_data_file -> app_exec_data_file, value 1795), which is
        // why nel exceeds nprim by one in this file.
        let mut seen = vec![false; type_nprim as usize + 1];
        let mut primary_count = 0u32;
        for typ in &types {
            if typ.is_primary() {
                if seen[typ.value as usize] {
                    return Err(format!(
                        "SYM_TYPES: duplicate primary value {} (type {:?})",
                        typ.value,
                        typ.name_str()
                    ));
                }
                seen[typ.value as usize] = true;
                primary_count += 1;
            }
        }
        if primary_count != type_nprim {
            return Err(format!(
                "SYM_TYPES: {} primary datums but nprim is {}",
                primary_count, type_nprim
            ));
        }
        for typ in &types {
            if !typ.is_primary() && !typ.is_attribute() && !seen[typ.value as usize] {
                return Err(format!(
                    "SYM_TYPES: alias {:?} points at value {} with no primary datum",
                    typ.name_str(),
                    typ.value
                ));
            }
        }
    }
    symtabs[SYM_TYPES] = SymtabEntry {
        index: SYM_TYPES,
        name: SYMTAB_NAMES[SYM_TYPES],
        header_offset: Some(type_header_offset),
        nprim: Some(type_nprim),
        nel: Some(type_nel),
        data_offset: Some(type_data_offset),
        body: SymtabBody::Type(types),
    };

    // SYM_USERS — fully parsed (header + all datums, in file order).
    let user_header_offset = r.pos();
    let user_nprim = r.u32()?;
    let user_nel = r.u32()?;
    let user_data_offset = r.pos();
    let mut users = Vec::with_capacity(user_nel as usize);
    for i in 0..user_nel {
        let at = r.pos();
        let user = UserDatum::parse(&mut r).map_err(|e| {
            format!("SYM_USERS datum {} at offset {}: {}", i, at, e)
        })?;
        if user.value < 1 || user.value > user_nprim {
            return Err(format!(
                "SYM_USERS datum {} ({:?}) at offset {}: value {} outside 1..={} (nprim)",
                i,
                user.name_str(),
                at,
                user.value,
                user_nprim
            ));
        }
        users.push(user);
    }
    symtabs[SYM_USERS] = SymtabEntry {
        index: SYM_USERS,
        name: SYMTAB_NAMES[SYM_USERS],
        header_offset: Some(user_header_offset),
        nprim: Some(user_nprim),
        nel: Some(user_nel),
        data_offset: Some(user_data_offset),
        body: SymtabBody::User(users),
    };

    // SYM_BOOLEANS — fully parsed (header + all datums, in file
    // order). The stock policy's table is empty; the framing is the
    // kernel cond_write_bool layout regardless of the count.
    let bool_header_offset = r.pos();
    let bool_nprim = r.u32()?;
    let bool_nel = r.u32()?;
    let bool_data_offset = r.pos();
    let mut bools = Vec::with_capacity(bool_nel as usize);
    for i in 0..bool_nel {
        let at = r.pos();
        let b = BoolDatum::parse(&mut r).map_err(|e| {
            format!("SYM_BOOLEANS datum {} at offset {}: {}", i, at, e)
        })?;
        if b.value < 1 || b.value > bool_nprim {
            return Err(format!(
                "SYM_BOOLEANS datum {} ({:?}) at offset {}: value {} outside 1..={} (nprim)",
                i,
                b.name_str(),
                at,
                b.value,
                bool_nprim
            ));
        }
        bools.push(b);
    }
    symtabs[SYM_BOOLEANS] = SymtabEntry {
        index: SYM_BOOLEANS,
        name: SYMTAB_NAMES[SYM_BOOLEANS],
        header_offset: Some(bool_header_offset),
        nprim: Some(bool_nprim),
        nel: Some(bool_nel),
        data_offset: Some(bool_data_offset),
        body: SymtabBody::Bool(bools),
    };

    // SYM_LEVELS (sens) — fully parsed (header + all datums, in file
    // order).
    let sens_header_offset = r.pos();
    let sens_nprim = r.u32()?;
    let sens_nel = r.u32()?;
    let sens_data_offset = r.pos();
    let mut sens = Vec::with_capacity(sens_nel as usize);
    for i in 0..sens_nel {
        let at = r.pos();
        let s = SensDatum::parse(&mut r).map_err(|e| {
            format!("SYM_LEVELS datum {} at offset {}: {}", i, at, e)
        })?;
        sens.push(s);
    }
    symtabs[SYM_LEVELS] = SymtabEntry {
        index: SYM_LEVELS,
        name: SYMTAB_NAMES[SYM_LEVELS],
        header_offset: Some(sens_header_offset),
        nprim: Some(sens_nprim),
        nel: Some(sens_nel),
        data_offset: Some(sens_data_offset),
        body: SymtabBody::Sens(sens),
    };

    // SYM_CATS — fully parsed (header + all datums, in file order).
    // The last symbol table: parsed_end lands where the post-symtab
    // regions begin.
    let cat_header_offset = r.pos();
    let cat_nprim = r.u32()?;
    let cat_nel = r.u32()?;
    let cat_data_offset = r.pos();
    let mut cats = Vec::with_capacity(cat_nel as usize);
    for i in 0..cat_nel {
        let at = r.pos();
        let c = CatDatum::parse(&mut r).map_err(|e| {
            format!("SYM_CATS datum {} at offset {}: {}", i, at, e)
        })?;
        if c.value < 1 || c.value > cat_nprim {
            return Err(format!(
                "SYM_CATS datum {} ({:?}) at offset {}: value {} outside 1..={} (nprim)",
                i,
                c.name_str(),
                at,
                c.value,
                cat_nprim
            ));
        }
        cats.push(c);
    }
    {
        // Category values own the space 1..=nprim; non-alias datums
        // must hold them uniquely (aliases reuse a target's value).
        let mut seen = vec![false; cat_nprim as usize + 1];
        for c in &cats {
            if c.isalias == 0 {
                if seen[c.value as usize] {
                    return Err(format!(
                        "SYM_CATS: duplicate non-alias value {} (cat {:?})",
                        c.value,
                        c.name_str()
                    ));
                }
                seen[c.value as usize] = true;
            }
        }
    }
    symtabs[SYM_CATS] = SymtabEntry {
        index: SYM_CATS,
        name: SYMTAB_NAMES[SYM_CATS],
        header_offset: Some(cat_header_offset),
        nprim: Some(cat_nprim),
        nel: Some(cat_nel),
        data_offset: Some(cat_data_offset),
        body: SymtabBody::Cat(cats),
    };

    // AVTAB — the rule list, the first post-symtab region. Framing
    // per avtab_write: one nel u32, then the items in file order.
    let avtab_offset = r.pos();
    let avtab = Avtab::parse(&mut r)?;
    if avtab.entries.len() as u64 != avtab.nel as u64 {
        return Err(format!(
            "avtab at offset {}: parsed {} entries but the header claims {}",
            avtab_offset,
            avtab.entries.len(),
            avtab.nel
        ));
    }
    // Cross-check the keys against the symbol tables: type values run
    // 1..=SYM_TYPES nprim (aliases reuse primary values, so no key can
    // exceed it), class values 1..=SYM_CLASSES nprim. A framing error
    // anywhere upstream would land a key outside these ranges.
    let type_nprim = symtabs[SYM_TYPES].nprim.expect("type nprim parsed");
    let class_nprim = symtabs[SYM_CLASSES].nprim.expect("class nprim parsed");
    for (i, e) in avtab.entries.iter().enumerate() {
        if e.source_type == 0
            || e.source_type as u32 > type_nprim
            || e.target_type == 0
            || e.target_type as u32 > type_nprim
            || e.target_class == 0
            || e.target_class as u32 > class_nprim
        {
            return Err(format!(
                "avtab entry {}: key ({}, {}, class {}) outside type \
                 1..={} / class 1..={} (framing disagrees with the file)",
                i, e.source_type, e.target_type, e.target_class, type_nprim, class_nprim
            ));
        }
    }

    // Post-avtab lists, in policydb_write order: conditional list,
    // role transitions, role allows, filename transitions.
    let cond_offset = r.pos();
    let cond_list = CondList::parse(&mut r)?;
    // Conditional exprs reference booleans by value; in a policy
    // with no booleans the list must be empty, and in any case no
    // expr may name a boolean outside 1..=bool nprim.
    let bool_nprim = symtabs[SYM_BOOLEANS].nprim.expect("bool nprim parsed");
    for (i, node) in cond_list.nodes.iter().enumerate() {
        for e in &node.exprs {
            if (e.expr_type == CEXPR_NOT || e.expr_type == CEXPR_ATTR)
                && (e.boolean == 0 || e.boolean > bool_nprim)
            {
                return Err(format!(
                    "cond node {}: expr names boolean {} outside \
                     1..={} (framing disagrees with the file)",
                    i, e.boolean, bool_nprim
                ));
            }
        }
    }
    let role_trans = RoleTransList::parse(&mut r)?;
    let role_nprim = symtabs[SYM_ROLES].nprim.expect("role nprim parsed");
    for (i, it) in role_trans.items.iter().enumerate() {
        if it.role == 0
            || it.role > role_nprim
            || it.new_role == 0
            || it.new_role > role_nprim
            || it.typ == 0
            || it.typ > type_nprim
            || it.tclass == 0
            || it.tclass > class_nprim
        {
            return Err(format!(
                "role_trans item {}: ({}, {}, new {}, class {}) outside \
                 role 1..={} / type 1..={} / class 1..={} (framing \
                 disagrees with the file)",
                i, it.role, it.typ, it.new_role, it.tclass, role_nprim,
                type_nprim, class_nprim
            ));
        }
    }
    let role_allow = RoleAllowList::parse(&mut r)?;
    for (i, it) in role_allow.items.iter().enumerate() {
        if it.role == 0
            || it.role > role_nprim
            || it.new_role == 0
            || it.new_role > role_nprim
        {
            return Err(format!(
                "role_allow item {}: ({}, {}) outside role 1..={} \
                 (framing disagrees with the file)",
                i, it.role, it.new_role, role_nprim
            ));
        }
    }
    let filename_trans = FilenameTransList::parse(&mut r)?;
    for (i, e) in filename_trans.entries.iter().enumerate() {
        if e.name.is_empty()
            || !e.name.iter().all(|b| (0x20..0x7f).contains(b))
            || e.stype == 0
            || e.stype > type_nprim
            || e.ttype == 0
            || e.ttype > type_nprim
            || e.tclass == 0
            || e.tclass > class_nprim
            || e.otype == 0
            || e.otype > type_nprim
        {
            return Err(format!(
                "filename_trans entry {} ({:?}): stype {} ttype {} \
                 tclass {} otype {} outside type 1..={} / class \
                 1..={} (framing disagrees with the file)",
                i,
                e.name_str(),
                e.stype,
                e.ttype,
                e.tclass,
                e.otype,
                type_nprim,
                class_nprim
            ));
        }
    }

    // The final regions, in policydb_write order: the ocontext
    // sections, genfs, the range transition list, and the
    // type-attribute map. The walk must land exactly on EOF.
    let ocon_offset = r.pos();
    let ocontexts = Ocontexts::parse(&mut r, header.ocon_num)?;
    // Cross-validate every ocontext and genfs context against the
    // symbol tables: a mis-framed context would blow these bounds
    // almost surely.
    let user_nprim = symtabs[SYM_USERS].nprim.expect("user nprim parsed");
    let check_context = |c: &PolicyContext, what: &str| -> PResult<()> {
        if c.user == 0
            || c.user > user_nprim
            || c.role == 0
            || c.role > role_nprim
            || c.typ == 0
            || c.typ > type_nprim
        {
            return Err(format!(
                "{}: context (user {}, role {}, type {}) outside \
                 user 1..={} / role 1..={} / type 1..={} (framing \
                 disagrees with the file)",
                what, c.user, c.role, c.typ, user_nprim, role_nprim,
                type_nprim
            ));
        }
        Ok(())
    };
    for (i, c) in ocontexts.contexts().iter().enumerate() {
        check_context(c, &format!("ocontext context {}", i))?;
    }
    let genfs = Genfs::parse(&mut r)?;
    for f in &genfs.fstypes {
        for (i, e) in f.entries.iter().enumerate() {
            check_context(
                &e.context,
                &format!("genfs {:?} entry {}", f.fstype_str(), i),
            )?;
            if e.sclass > class_nprim {
                return Err(format!(
                    "genfs {:?} entry {}: sclass {} outside class \
                     0..={} (framing disagrees with the file)",
                    f.fstype_str(),
                    i,
                    e.sclass,
                    class_nprim
                ));
            }
        }
    }
    let range_trans = RangeTransList::parse(&mut r)?;
    for (i, it) in range_trans.items.iter().enumerate() {
        if it.source_type == 0
            || it.source_type > type_nprim
            || it.target_type == 0
            || it.target_type > type_nprim
            || it.target_class == 0
            || it.target_class > class_nprim
        {
            return Err(format!(
                "range_trans item {}: ({}, {}, {}) outside type \
                 1..={} / class 1..={} (framing disagrees with \
                 the file)",
                i, it.source_type, it.target_type, it.target_class,
                type_nprim, class_nprim
            ));
        }
    }
    let type_attr_map = TypeAttrMap::parse(&mut r, type_nprim as usize)?;

    let parsed_end = r.pos();
    if parsed_end != buf.len() {
        return Err(format!(
            "parsed regions end at offset {} but the file is {} \
             bytes: {} unparsed trailing bytes remain (a region's \
             framing disagrees with the file)",
            parsed_end,
            buf.len(),
            buf.len() - parsed_end
        ));
    }

    Ok(PolicyPrefix {
        header,
        policycaps,
        permissive,
        symtabs,
        avtab_offset,
        avtab,
        cond_offset,
        cond_list,
        role_trans,
        role_allow,
        filename_trans,
        ocon_offset,
        ocontexts,
        genfs,
        range_trans,
        type_attr_map,
        parsed_end,
        tail_offset: parsed_end,
    })
}

/// Re-serialize everything parse_prefix parsed: header, policycaps,
/// permissive, all eight symbol tables (header + datums each), the
/// avtab (nel + items), the four post-avtab lists (conditional list,
/// role transitions, role allows, filename transitions), and the
/// final regions (ocontext sections, genfs, range transitions,
/// type-attribute map) — i.e. the entire file.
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
    let class = &p.symtabs[SYM_CLASSES];
    w.u32(class.nprim.expect("class nprim parsed"));
    w.u32(class.nel.expect("class nel parsed"));
    match &class.body {
        SymtabBody::Class(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_CLASSES body must be fully parsed"),
    }
    let role = &p.symtabs[SYM_ROLES];
    w.u32(role.nprim.expect("role nprim parsed"));
    w.u32(role.nel.expect("role nel parsed"));
    match &role.body {
        SymtabBody::Role(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_ROLES body must be fully parsed"),
    }
    let typ = &p.symtabs[SYM_TYPES];
    w.u32(typ.nprim.expect("type nprim parsed"));
    w.u32(typ.nel.expect("type nel parsed"));
    match &typ.body {
        SymtabBody::Type(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_TYPES body must be fully parsed"),
    }
    let user = &p.symtabs[SYM_USERS];
    w.u32(user.nprim.expect("user nprim parsed"));
    w.u32(user.nel.expect("user nel parsed"));
    match &user.body {
        SymtabBody::User(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_USERS body must be fully parsed"),
    }
    let booltab = &p.symtabs[SYM_BOOLEANS];
    w.u32(booltab.nprim.expect("bool nprim parsed"));
    w.u32(booltab.nel.expect("bool nel parsed"));
    match &booltab.body {
        SymtabBody::Bool(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_BOOLEANS body must be fully parsed"),
    }
    let sens = &p.symtabs[SYM_LEVELS];
    w.u32(sens.nprim.expect("sens nprim parsed"));
    w.u32(sens.nel.expect("sens nel parsed"));
    match &sens.body {
        SymtabBody::Sens(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_LEVELS body must be fully parsed"),
    }
    let cat = &p.symtabs[SYM_CATS];
    w.u32(cat.nprim.expect("cat nprim parsed"));
    w.u32(cat.nel.expect("cat nel parsed"));
    match &cat.body {
        SymtabBody::Cat(datums) => {
            for d in datums {
                d.write(&mut w);
            }
        }
        _ => panic!("SYM_CATS body must be fully parsed"),
    }
    p.avtab.write(&mut w);
    p.cond_list.write(&mut w);
    p.role_trans.write(&mut w);
    p.role_allow.write(&mut w);
    p.filename_trans.write(&mut w);
    p.ocontexts.write(&mut w);
    p.genfs.write(&mut w);
    p.range_trans.write(&mut w);
    p.type_attr_map.write(&mut w);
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

    /// THE FULL-FILE ORACLE: the parsed policy (all eight symbol
    /// tables, the avtab, the four post-avtab lists, and the final
    /// regions — ocontexts, genfs, range transitions, type-attribute
    /// map) re-serializes to the original file's bytes, exactly, all
    /// 1,154,543 of them, and the reserialization's SHA-256 equals
    /// the stock file's known digest.
    #[test]
    fn roundtrip_prefix_matches_stock_bytes() {
        let data = stock_policy();
        assert_eq!(data.len(), 1_154_543, "unexpected stock policy size");
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let out = serialize_prefix(&prefix);
        assert_eq!(out.len(), prefix.parsed_end);
        assert_eq!(out, data, "reserialized file differs from the stock bytes");
        assert_eq!(
            sha256_hex(&data),
            "01374546a9ff06961adfba7df3a081dce301bae8cde5b1b0fb9dffb84dae0e2e"
        );
        assert_eq!(sha256_hex(&out), sha256_hex(&data));
        // Table headers chain end to end: each table starts where the
        // previous one finished, SYM_CATS completes the symtab region
        // at offset 181969, the avtab runs to offset 966179, the
        // conditional/role lists occupy four zero count words, the
        // filename transitions end at offset 973412 where the
        // ocontext sections begin, and the final regions run to EOF.
        assert_eq!(prefix.symtabs[SYM_CLASSES].header_offset, Some(1698));
        assert_eq!(prefix.symtabs[SYM_ROLES].header_offset, Some(50142));
        assert_eq!(prefix.symtabs[SYM_USERS].header_offset, Some(165140));
        assert_eq!(prefix.symtabs[SYM_BOOLEANS].header_offset, Some(165429));
        assert_eq!(prefix.symtabs[SYM_LEVELS].header_offset, Some(165437));
        assert_eq!(prefix.symtabs[SYM_CATS].header_offset, Some(165663));
        assert_eq!(prefix.avtab_offset, 181_969);
        assert_eq!(prefix.cond_offset, 966_179);
        assert_eq!(prefix.ocon_offset, 973_412);
        assert_eq!(prefix.parsed_end, 1_154_543);
        assert_eq!(prefix.parsed_end, data.len());
        assert_eq!(prefix.tail_offset, prefix.parsed_end);
    }

    #[test]
    fn final_regions_match_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        // Ocontext sections, in OCON_* order: only ISID and FSUSE
        // are populated in this stock policy.
        let oc = &prefix.ocontexts;
        assert_eq!(oc.counts(), [27, 0, 0, 0, 0, 21, 0]);
        // ISID 1 is the kernel SID: user 1, role 2 ("r" in this
        // file's role table), type 880 (kernel). ISID 2 carries
        // role 1 (object_r) with the same kernel type.
        let isid0 = &oc.isid[0];
        assert_eq!(isid0.sid, 1);
        assert_eq!(isid0.context.user, 1);
        assert_eq!(isid0.context.role, 2);
        assert_eq!(isid0.context.typ, 880);
        let isid1 = &oc.isid[1];
        assert_eq!(isid1.sid, 2);
        assert_eq!(isid1.context.role, 1);
        assert_eq!(isid1.context.typ, 880);
        assert_eq!(oc.isid[26].sid, 27);
        assert_eq!(oc.isid[26].context.typ, 272);
        // FSUSE: behavior 1 (FSUSE_XATTR in the reference headers)
        // entries, starting with btrfs, all labeled type 338.
        let fs0 = &oc.fsuse[0];
        assert_eq!(fs0.behavior, 1);
        assert_eq!(fs0.name_str(), "btrfs");
        assert_eq!(fs0.context.typ, 338);
        assert_eq!(oc.fsuse[1].name_str(), "erofs");
        // Genfs: 24 fstypes, 792 entries total. The first fstype is
        // binder with 13 entries; its root entry is "/" with
        // sclass 0 and context type 343.
        let g = &prefix.genfs;
        assert_eq!(g.fstypes.len(), 24);
        assert_eq!(g.total_entries(), 792);
        let binder = &g.fstypes[0];
        assert_eq!(binder.fstype_str(), "binder");
        assert_eq!(binder.entries.len(), 13);
        assert_eq!(binder.entries[0].name_str(), "/");
        assert_eq!(binder.entries[0].sclass, 0);
        assert_eq!(binder.entries[0].context.typ, 343);
        assert_eq!(binder.entries[1].name_str(), "/binder");
        assert_eq!(binder.entries[1].context.typ, 240);
        // Range transitions: the stock policy has none (a bare zero
        // count word at offset 1039591).
        assert!(prefix.range_trans.items.is_empty());
        // Type-attribute map: one ebitmap per type value (nprim).
        assert_eq!(prefix.type_attr_map.maps.len(), 3225);
    }

    #[test]
    fn synthetic_final_regions_roundtrip() {
        let ctx = |typ: u32| PolicyContext {
            user: 1,
            role: 1,
            typ,
            range: MlsRange {
                low: MlsLevel {
                    sens: 1,
                    cat: Ebitmap {
                        mapsize: EBITMAP_MAPSIZE,
                        highbit: 0,
                        nodes: vec![],
                    },
                },
                high: None,
            },
        };
        let oc = Ocontexts {
            isid: vec![OconIsid {
                sid: 1,
                context: ctx(880),
            }],
            fs: vec![OconFs {
                name: b"/".to_vec(),
                context0: ctx(10),
                context1: ctx(11),
            }],
            port: vec![OconPort {
                protocol: 6,
                low_port: 80,
                high_port: 80,
                context: ctx(12),
            }],
            netif: vec![OconNetif {
                name: b"eth0".to_vec(),
                context0: ctx(13),
                context1: ctx(14),
            }],
            node: vec![OconNode {
                addr: 0x0100007f,
                mask: 0x00ffffff,
                context: ctx(15),
            }],
            fsuse: vec![OconFsuse {
                behavior: 1,
                name: b"ext4".to_vec(),
                context: ctx(16),
            }],
            node6: vec![OconNode6 {
                addr: [0x00000000, 0x00000000, 0x00000000, 0x01000000],
                mask: [0xffffffff, 0xffffffff, 0x00000000, 0x00000000],
                context: ctx(17),
            }],
        };
        let mut w = Writer::new();
        oc.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = Ocontexts::parse(&mut r, 7).expect("ocontexts parse failed");
        assert_eq!(back, oc);
        assert_eq!(r.pos(), bytes.len());
        assert_eq!(back.counts(), [1, 1, 1, 1, 1, 1, 1]);
        // A foreign ocon_num is refused, not guessed at.
        let mut r = Reader::new(&bytes);
        assert!(Ocontexts::parse(&mut r, 9).is_err());

        let genfs = Genfs {
            fstypes: vec![GenfsFstype {
                fstype: b"proc".to_vec(),
                entries: vec![
                    GenfsEntry {
                        name: b"/".to_vec(),
                        sclass: 0,
                        context: ctx(20),
                    },
                    GenfsEntry {
                        name: b"/sys".to_vec(),
                        sclass: 8,
                        context: ctx(21),
                    },
                ],
            }],
        };
        let mut w = Writer::new();
        genfs.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        assert_eq!(Genfs::parse(&mut r).expect("genfs parse"), genfs);
        assert_eq!(r.pos(), bytes.len());

        let rtl = RangeTransList {
            items: vec![RangeTransItem {
                source_type: 5,
                target_type: 6,
                target_class: 7,
                range: ctx(0).range.clone(),
            }],
        };
        let mut w = Writer::new();
        rtl.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        assert_eq!(
            RangeTransList::parse(&mut r).expect("range_trans parse"),
            rtl
        );
        assert_eq!(r.pos(), bytes.len());

        let tam = TypeAttrMap {
            maps: vec![
                Ebitmap {
                    mapsize: EBITMAP_MAPSIZE,
                    highbit: 64,
                    nodes: vec![EbitmapNode {
                        startbit: 0,
                        map: 0b101,
                    }],
                },
                Ebitmap {
                    mapsize: EBITMAP_MAPSIZE,
                    highbit: 0,
                    nodes: vec![],
                },
            ],
        };
        let mut w = Writer::new();
        tam.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        assert_eq!(
            TypeAttrMap::parse(&mut r, 2).expect("type_attr_map parse"),
            tam
        );
        assert_eq!(r.pos(), bytes.len());
    }

    #[test]
    fn sha256_known_vectors() {
        // FIPS 180-4 examples.
        assert_eq!(
            sha256_hex(b""),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn post_avtab_lists_match_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        // The stock policy defines no booleans, so the conditional
        // list is empty; there are no role transitions or role
        // allows either. All three regions are a single zero count
        // word each (offsets 966179, 966183, 966187).
        assert!(prefix.cond_list.nodes.is_empty());
        assert!(prefix.role_trans.items.is_empty());
        assert!(prefix.role_allow.items.is_empty());
        // Filename transitions: 237 compat-format entries sharing
        // just 6 distinct names (Android's anon-inode transitions).
        let ft = &prefix.filename_trans;
        assert_eq!(ft.entries.len(), 237);
        assert_eq!(ft.distinct_names().len(), 6);
        let e0 = &ft.entries[0];
        assert_eq!(e0.name_str(), "[wrapfd]");
        assert_eq!(e0.stype, 3159);
        assert_eq!(e0.ttype, 3159);
        assert_eq!(e0.tclass, 7);
        assert_eq!(e0.otype, 3162);
        let e2 = &ft.entries[2];
        assert_eq!(e2.name_str(), "[userfaultfd]");
        assert_eq!(e2.stype, 1575);
        assert_eq!(e2.otype, 2260);
        // Every entry's name is one of the six distinct names.
        for e in &ft.entries {
            assert!(ft.distinct_names().contains(&e.name_str()));
        }
    }

    #[test]
    fn synthetic_post_avtab_lists_roundtrip() {
        let allow = AvtabEntry {
            source_type: 10,
            target_type: 20,
            target_class: 6,
            specified: AVTAB_ALLOWED,
            datum: AvtabDatum::Data(0x3),
        };
        let cond = CondList {
            nodes: vec![CondNode {
                cur_state: 1,
                exprs: vec![
                    CondExpr {
                        expr_type: CEXPR_NOT,
                        boolean: 2,
                    },
                    CondExpr {
                        expr_type: CEXPR_ATTR,
                        boolean: 2,
                    },
                    CondExpr {
                        expr_type: CEXPR_AND,
                        boolean: 0,
                    },
                ],
                true_list: vec![allow.clone()],
                false_list: vec![],
            }],
        };
        let mut w = Writer::new();
        cond.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = CondList::parse(&mut r).expect("cond list parse failed");
        assert_eq!(back, cond);
        assert_eq!(r.pos(), bytes.len());

        let rt = RoleTransList {
            items: vec![RoleTransItem {
                role: 1,
                typ: 42,
                new_role: 2,
                tclass: 6,
            }],
        };
        let mut w = Writer::new();
        rt.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        assert_eq!(RoleTransList::parse(&mut r).expect("role_trans parse"), rt);
        assert_eq!(r.pos(), bytes.len());

        let ra = RoleAllowList {
            items: vec![RoleAllowItem {
                role: 1,
                new_role: 2,
            }],
        };
        let mut w = Writer::new();
        ra.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        assert_eq!(RoleAllowList::parse(&mut r).expect("role_allow parse"), ra);
        assert_eq!(r.pos(), bytes.len());

        let ft = FilenameTransList {
            entries: vec![
                FilenameTransEntry {
                    name: b"[wrapfd]".to_vec(),
                    stype: 3159,
                    ttype: 3159,
                    tclass: 7,
                    otype: 3162,
                },
                FilenameTransEntry {
                    name: b"[wrapfd]".to_vec(),
                    stype: 1588,
                    ttype: 1588,
                    tclass: 7,
                    otype: 1590,
                },
            ],
        };
        let mut w = Writer::new();
        ft.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = FilenameTransList::parse(&mut r).expect("filename parse failed");
        assert_eq!(back, ft);
        assert_eq!(r.pos(), bytes.len());
        assert_eq!(back.distinct_names(), vec!["[wrapfd]".to_string()]);

        // Range transition item (standalone type this milestone):
        // a two-level MLS range round-trips.
        let item = RangeTransItem {
            source_type: 100,
            target_type: 200,
            target_class: 6,
            range: MlsRange {
                low: MlsLevel {
                    sens: 1,
                    cat: Ebitmap {
                        mapsize: EBITMAP_MAPSIZE,
                        highbit: 64,
                        nodes: vec![EbitmapNode {
                            startbit: 0,
                            map: 0b1,
                        }],
                    },
                },
                high: None,
            },
        };
        let mut w = Writer::new();
        item.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        assert_eq!(RangeTransItem::parse(&mut r).expect("range item parse"), item);
        assert_eq!(r.pos(), bytes.len());
    }

    #[test]
    fn avtab_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let avtab = &prefix.avtab;
        // 0xf3a5 entries, every one accounted for by kind. There are
        // no member/change entries and no combined-specified keys in
        // this file; the xperms datum's own specified byte is 1
        // (allowed) 1,117 times and 3 (allowed|auditallow) 74 times.
        assert_eq!(avtab.nel, 62_373);
        assert_eq!(avtab.entries.len(), 62_373);
        let b = avtab.breakdown();
        assert_eq!(b.allowed, 57_746);
        assert_eq!(b.auditallow, 135);
        assert_eq!(b.dontaudit, 2_016);
        assert_eq!(b.transition, 1_285);
        assert_eq!(b.member, 0);
        assert_eq!(b.change, 0);
        assert_eq!(b.xperms_ioctl, 1_184);
        assert_eq!(b.xperms_nlmsg, 4);
        assert_eq!(b.xperms_0400, 3);
        assert_eq!(b.total(), 62_373);
        assert_eq!(b.xperms_total(), 1_191);

        let mut xspec1 = 0usize;
        let mut xspec3 = 0usize;
        for e in &avtab.entries {
            assert_ne!(e.specified, 0);
            assert_eq!(e.specified & !AVTAB_SPECIFIED_KNOWN, 0);
            if let AvtabDatum::Xperms(x) = &e.datum {
                assert!(e.is_xperms());
                match x.specified {
                    AVTAB_XPERMS_ALLOWED => xspec1 += 1,
                    3 => xspec3 += 1,
                    other => panic!("unexpected xperms specified byte {}", other),
                }
            }
        }
        assert_eq!(xspec1, 1_117);
        assert_eq!(xspec3, 74);

        // First entries, in file order: an allow on class file(6),
        // an allow on class 19, and the first ioctl xperms entry
        // (driver 137) on that same triple.
        let e0 = &avtab.entries[0];
        assert_eq!(
            (e0.source_type, e0.target_type, e0.target_class, e0.specified),
            (900, 680, 6, AVTAB_ALLOWED)
        );
        assert_eq!(e0.datum, AvtabDatum::Data(0x657));
        let e2 = &avtab.entries[2];
        assert_eq!(
            (e2.source_type, e2.target_type, e2.target_class, e2.specified),
            (1191, 1191, 19, AVTAB_XPERMS_IOCTL)
        );
        match &e2.datum {
            AvtabDatum::Xperms(x) => {
                assert_eq!(x.specified, AVTAB_XPERMS_ALLOWED);
                assert_eq!(x.driver, 137);
                assert!(!x.set_bits().is_empty());
            }
            other => panic!("entry 2 must be xperms, got {:?}", other),
        }
        // First type_transition: init(869) -> type 2518 on class
        // process(2), new type 2517.
        let t = avtab
            .entries
            .iter()
            .find(|e| e.specified == AVTAB_TRANSITION)
            .expect("stock policy must contain transitions");
        assert_eq!(
            (t.source_type, t.target_type, t.target_class),
            (869, 2518, 2)
        );
        assert_eq!(t.datum, AvtabDatum::Data(2517));
    }

    #[test]
    fn synthetic_avtab_roundtrip() {
        // One plain entry and one xperms entry of each flavor shape.
        let avtab = Avtab {
            nel: 3,
            entries: vec![
                AvtabEntry {
                    source_type: 10,
                    target_type: 20,
                    target_class: 6,
                    specified: AVTAB_ALLOWED,
                    datum: AvtabDatum::Data(0x657),
                },
                AvtabEntry {
                    source_type: 30,
                    target_type: 30,
                    target_class: 19,
                    specified: AVTAB_XPERMS_IOCTL,
                    datum: AvtabDatum::Xperms(AvtabXperms {
                        specified: AVTAB_XPERMS_ALLOWED,
                        driver: 137,
                        perms: [0x1, 0x8000_0000, 0, 0, 0, 0, 0, 0x4],
                    }),
                },
                AvtabEntry {
                    source_type: 40,
                    target_type: 50,
                    target_class: 2,
                    specified: AVTAB_TRANSITION,
                    datum: AvtabDatum::Data(49),
                },
            ],
        };
        let mut w = Writer::new();
        avtab.write(&mut w);
        let bytes = w.into_vec();
        // 4 (nel) + 12 (plain) + 42 (xperms) + 12 (plain).
        assert_eq!(bytes.len(), 70);
        let mut r = Reader::new(&bytes);
        let back = Avtab::parse(&mut r).expect("avtab parse failed");
        assert_eq!(back, avtab);
        assert_eq!(r.pos(), bytes.len());
        let b = back.breakdown();
        assert_eq!(b.allowed, 1);
        assert_eq!(b.transition, 1);
        assert_eq!(b.xperms_ioctl, 1);
        assert_eq!(b.total(), 3);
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
    fn class_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_CLASSES];
        assert_eq!(entry.header_offset, Some(1698));
        assert_eq!(entry.nprim, Some(108));
        assert_eq!(entry.nel, Some(108));
        assert_eq!(entry.data_offset, Some(1706));
        let classes = match &entry.body {
            SymtabBody::Class(c) => c,
            other => panic!("SYM_CLASSES not fully parsed: {:?}", other),
        };
        assert_eq!(classes.len(), 108);
        // Every class's stored nel agrees with its datum count, and its
        // value is a 1-based index unique within the table.
        let mut values: Vec<u32> = Vec::new();
        for c in classes {
            assert_eq!(c.perms.len() as u32, c.perms_nel, "class {}", c.name_str());
            assert!(c.value >= 1 && c.value <= 108, "class {}", c.name_str());
            assert!(!values.contains(&c.value), "dup value {}", c.value);
            values.push(c.value);
        }
        // Well-known classes must be present by name.
        for want in ["file", "dir", "process"] {
            assert!(
                classes.iter().any(|c| c.name_str() == want),
                "class {} missing",
                want
            );
        }
    }

    #[test]
    fn role_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_ROLES];
        assert_eq!(entry.header_offset, Some(50142));
        assert_eq!(entry.nprim, Some(2));
        assert_eq!(entry.nel, Some(2));
        assert_eq!(entry.data_offset, Some(50150));
        let roles = match &entry.body {
            SymtabBody::Role(r) => r,
            other => panic!("SYM_ROLES not fully parsed: {:?}", other),
        };
        assert_eq!(roles.len(), 2);
        // The stock Android policy carries exactly object_r and r.
        let object_r = roles
            .iter()
            .find(|r| r.name_str() == "object_r")
            .expect("object_r missing");
        assert_eq!(object_r.value, OBJECT_R_VAL);
        // The kernel writer substitutes an empty ebitmap for
        // object_r's type set, so that is what the file must hold.
        assert!(
            object_r.types.is_empty(),
            "object_r types ebitmap must be empty on disk"
        );
        let r_role = roles
            .iter()
            .find(|r| r.name_str() == "r")
            .expect("role r missing");
        assert_eq!(r_role.value, 2);
    }

    #[test]
    fn type_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_TYPES];
        assert_eq!(entry.header_offset, Some(50615));
        assert_eq!(entry.nprim, Some(3225));
        assert_eq!(entry.nel, Some(3226));
        assert_eq!(entry.data_offset, Some(50623));
        let types = match &entry.body {
            SymtabBody::Type(t) => t,
            other => panic!("SYM_TYPES not fully parsed: {:?}", other),
        };
        assert_eq!(types.len(), 3226);
        // PRIMARY datums own values 1..=nprim, uniquely and
        // completely (the parser enforces this too).
        let nprim = 3225usize;
        let mut seen = vec![false; nprim + 1];
        let mut primary_count = 0usize;
        for t in types {
            assert!(t.value >= 1 && t.value as usize <= nprim, "type {}", t.name_str());
            if t.is_primary() {
                assert!(!seen[t.value as usize], "dup primary value {}", t.value);
                seen[t.value as usize] = true;
                primary_count += 1;
            }
        }
        assert_eq!(primary_count, nprim);
        assert!(seen[1..].iter().all(|s| *s), "primary values must cover 1..=nprim");
        // A kernel-policy writer only ever sets the PRIMARY and
        // ATTRIBUTE property bits; any other bit means the framing
        // drifted somewhere upstream.
        for t in types {
            assert_eq!(
                t.properties
                    & !(TYPEDATUM_PROPERTY_PRIMARY | TYPEDATUM_PROPERTY_ATTRIBUTE),
                0,
                "type {} has unexpected properties 0x{:08x}",
                t.name_str(),
                t.properties
            );
        }
        // Stock breakdown: 3,010 plain primary types, 215 primary
        // attributes, and exactly one alias — rs_data_file, reusing
        // app_exec_data_file's value (that is why nel = nprim + 1).
        assert_eq!(types.iter().filter(|t| t.is_primary() && !t.is_attribute()).count(), 3010);
        assert_eq!(types.iter().filter(|t| t.is_attribute()).count(), 215);
        let aliases: Vec<&TypeDatum> = types.iter().filter(|t| t.is_alias()).collect();
        assert_eq!(aliases.len(), 1);
        assert_eq!(aliases[0].name_str(), "rs_data_file");
        let target = types
            .iter()
            .find(|t| t.name_str() == "app_exec_data_file")
            .expect("app_exec_data_file missing");
        assert_eq!(aliases[0].value, target.value);
        assert!(target.is_primary());
    }

    #[test]
    fn user_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_USERS];
        assert_eq!(entry.header_offset, Some(165140));
        assert_eq!(entry.nprim, Some(1));
        assert_eq!(entry.nel, Some(1));
        assert_eq!(entry.data_offset, Some(165148));
        let users = match &entry.body {
            SymtabBody::User(u) => u,
            other => panic!("SYM_USERS not fully parsed: {:?}", other),
        };
        assert_eq!(users.len(), 1);
        // The stock Android policy carries exactly one user: u.
        let u = &users[0];
        assert_eq!(u.name_str(), "u");
        assert_eq!(u.value, 1);
        assert_eq!(u.bounds, 0);
        // u's roles ebitmap holds exactly bit 1 — role value 2, "r".
        assert_eq!(u.roles.bits(), vec![1]);
        // The range is stored as two levels even though both sens
        // values are 1: the category sets differ (empty low, full
        // high), so the writer could not collapse them.
        assert_eq!(u.range.low.sens, 1);
        assert!(u.range.low.cat.is_empty());
        let high = u.range.high.as_ref().expect("stock range has a high level");
        assert_eq!(high.sens, 1);
        assert_eq!(high.cat.bits(), (0..1024).collect::<Vec<u32>>());
        // Default level: s0 with no categories.
        assert_eq!(u.dflt_level.sens, 1);
        assert!(u.dflt_level.cat.is_empty());
    }

    #[test]
    fn bool_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_BOOLEANS];
        assert_eq!(entry.header_offset, Some(165429));
        // The stock precompiled policy defines no booleans at all;
        // the table is a bare header.
        assert_eq!(entry.nprim, Some(0));
        assert_eq!(entry.nel, Some(0));
        assert_eq!(entry.data_offset, Some(165437));
        match &entry.body {
            SymtabBody::Bool(b) => assert!(b.is_empty()),
            other => panic!("SYM_BOOLEANS not fully parsed: {:?}", other),
        }
    }

    #[test]
    fn sens_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_LEVELS];
        assert_eq!(entry.header_offset, Some(165437));
        assert_eq!(entry.nprim, Some(1));
        assert_eq!(entry.nel, Some(1));
        assert_eq!(entry.data_offset, Some(165445));
        let sens = match &entry.body {
            SymtabBody::Sens(s) => s,
            other => panic!("SYM_LEVELS not fully parsed: {:?}", other),
        };
        assert_eq!(sens.len(), 1);
        // Exactly one sensitivity: s0, spanning every category.
        let s0 = &sens[0];
        assert_eq!(s0.name_str(), "s0");
        assert_eq!(s0.isalias, 0);
        assert_eq!(s0.level.sens, 1);
        assert_eq!(s0.level.cat.bits(), (0..1024).collect::<Vec<u32>>());
    }

    #[test]
    fn cat_table_matches_known_stock_values() {
        let data = stock_policy();
        let prefix = parse_prefix(&data).expect("parse_prefix failed");
        let entry = &prefix.symtabs[SYM_CATS];
        assert_eq!(entry.header_offset, Some(165663));
        assert_eq!(entry.nprim, Some(1024));
        assert_eq!(entry.nel, Some(1024));
        assert_eq!(entry.data_offset, Some(165671));
        let cats = match &entry.body {
            SymtabBody::Cat(c) => c,
            other => panic!("SYM_CATS not fully parsed: {:?}", other),
        };
        assert_eq!(cats.len(), 1024);
        // Every category is a plain (non-alias) datum named after its
        // zero-based index, with value = index + 1, and the values
        // cover 1..=1024 exactly.
        let mut seen = vec![false; 1025];
        for c in cats {
            assert_eq!(c.isalias, 0, "cat {}", c.name_str());
            assert_eq!(c.name_str(), format!("c{}", c.value - 1));
            assert!(!seen[c.value as usize], "dup cat value {}", c.value);
            seen[c.value as usize] = true;
        }
        assert!(seen[1..].iter().all(|s| *s));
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

    #[test]
    fn synthetic_class_roundtrip() {
        // A class with a comkey, one own perm, a constraint whose expr
        // list includes a CEXPR_NAMES payload, and a validatetrans node.
        let names_eb = Ebitmap {
            mapsize: EBITMAP_MAPSIZE,
            highbit: 64,
            nodes: vec![EbitmapNode {
                startbit: 0,
                map: 0b101,
            }],
        };
        let names_ts = TypeSet {
            types: Ebitmap {
                mapsize: EBITMAP_MAPSIZE,
                highbit: 64,
                nodes: vec![EbitmapNode {
                    startbit: 0,
                    map: 0b1,
                }],
            },
            negset: Ebitmap {
                mapsize: EBITMAP_MAPSIZE,
                highbit: 0,
                nodes: vec![],
            },
            flags: 0,
        };
        let c = ClassDatum {
            value: 7,
            perms_nprim: 30,
            perms_nel: 1,
            name: b"file".to_vec(),
            comkey: b"file".to_vec(),
            perms: vec![PermDatum {
                value: 30,
                name: b"relabelfrom".to_vec(),
            }],
            constraints: vec![ConstraintNode {
                permissions: 0x3,
                exprs: vec![
                    ConsExpr {
                        expr_type: CEXPR_ATTR,
                        attr: 1,
                        op: 1,
                        names: None,
                    },
                    ConsExpr {
                        expr_type: CEXPR_NAMES,
                        attr: 2,
                        op: 3,
                        names: Some((names_eb, names_ts)),
                    },
                    ConsExpr {
                        expr_type: CEXPR_AND,
                        attr: 0,
                        op: 0,
                        names: None,
                    },
                ],
            }],
            validatetrans: vec![ConstraintNode {
                permissions: 0x1,
                exprs: vec![ConsExpr {
                    expr_type: CEXPR_ATTR,
                    attr: 4,
                    op: 2,
                    names: None,
                }],
            }],
            default_user: 1,
            default_role: 2,
            default_range: 3,
            default_type: 1,
        };
        let mut w = Writer::new();
        c.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = ClassDatum::parse(&mut r).expect("class parse failed");
        assert_eq!(back, c);
        assert_eq!(r.pos(), bytes.len());
    }

    #[test]
    fn synthetic_role_roundtrip() {
        let role = RoleDatum {
            value: 2,
            bounds: 0,
            name: b"r".to_vec(),
            dominates: Ebitmap {
                mapsize: EBITMAP_MAPSIZE,
                highbit: 64,
                nodes: vec![EbitmapNode {
                    startbit: 0,
                    map: 0b10,
                }],
            },
            types: Ebitmap {
                mapsize: EBITMAP_MAPSIZE,
                highbit: 128,
                nodes: vec![
                    EbitmapNode {
                        startbit: 0,
                        map: 0b101,
                    },
                    EbitmapNode {
                        startbit: 64,
                        map: 0b1,
                    },
                ],
            },
        };
        let mut w = Writer::new();
        role.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = RoleDatum::parse(&mut r).expect("role parse failed");
        assert_eq!(back, role);
        assert_eq!(r.pos(), bytes.len());
    }

    #[test]
    fn synthetic_type_roundtrip() {
        // A plain primary type and an attribute, back to back.
        let plain = TypeDatum {
            value: 42,
            properties: TYPEDATUM_PROPERTY_PRIMARY,
            bounds: 0,
            name: b"vold".to_vec(),
        };
        let attrib = TypeDatum {
            value: 43,
            properties: TYPEDATUM_PROPERTY_ATTRIBUTE,
            bounds: 0,
            name: b"domain".to_vec(),
        };
        for t in [plain, attrib] {
            let mut w = Writer::new();
            t.write(&mut w);
            let bytes = w.into_vec();
            let mut r = Reader::new(&bytes);
            let back = TypeDatum::parse(&mut r).expect("type parse failed");
            assert_eq!(back, t);
            assert_eq!(r.pos(), bytes.len());
        }
    }

    #[test]
    fn synthetic_user_roundtrip() {
        let empty_cat = Ebitmap {
            mapsize: EBITMAP_MAPSIZE,
            highbit: 0,
            nodes: vec![],
        };
        let some_cat = Ebitmap {
            mapsize: EBITMAP_MAPSIZE,
            highbit: 128,
            nodes: vec![
                EbitmapNode {
                    startbit: 0,
                    map: 0b101,
                },
                EbitmapNode {
                    startbit: 64,
                    map: 0b1,
                },
            ],
        };
        // Both on-disk range shapes: collapsed (high == None) and
        // expanded (high present), mirroring the stock u's framing.
        for range in [
            MlsRange {
                low: MlsLevel {
                    sens: 1,
                    cat: empty_cat.clone(),
                },
                high: None,
            },
            MlsRange {
                low: MlsLevel {
                    sens: 1,
                    cat: empty_cat.clone(),
                },
                high: Some(MlsLevel {
                    sens: 1,
                    cat: some_cat.clone(),
                }),
            },
        ] {
            let u = UserDatum {
                value: 1,
                bounds: 0,
                name: b"u".to_vec(),
                roles: Ebitmap {
                    mapsize: EBITMAP_MAPSIZE,
                    highbit: 64,
                    nodes: vec![EbitmapNode {
                        startbit: 0,
                        map: 0b10,
                    }],
                },
                range,
                dflt_level: MlsLevel {
                    sens: 1,
                    cat: empty_cat.clone(),
                },
            };
            let mut w = Writer::new();
            u.write(&mut w);
            let bytes = w.into_vec();
            let mut r = Reader::new(&bytes);
            let back = UserDatum::parse(&mut r).expect("user parse failed");
            assert_eq!(back, u);
            assert_eq!(r.pos(), bytes.len());
        }
    }

    #[test]
    fn synthetic_bool_roundtrip() {
        let b = BoolDatum {
            value: 7,
            state: 1,
            name: b"audit_enforce".to_vec(),
        };
        let mut w = Writer::new();
        b.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = BoolDatum::parse(&mut r).expect("bool parse failed");
        assert_eq!(back, b);
        assert_eq!(r.pos(), bytes.len());
    }

    #[test]
    fn synthetic_sens_cat_roundtrip() {
        let s = SensDatum {
            isalias: 0,
            name: b"s0".to_vec(),
            level: MlsLevel {
                sens: 1,
                cat: Ebitmap {
                    mapsize: EBITMAP_MAPSIZE,
                    highbit: 64,
                    nodes: vec![EbitmapNode {
                        startbit: 0,
                        map: 0b11,
                    }],
                },
            },
        };
        let mut w = Writer::new();
        s.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = SensDatum::parse(&mut r).expect("sens parse failed");
        assert_eq!(back, s);
        assert_eq!(r.pos(), bytes.len());

        let c = CatDatum {
            value: 1024,
            isalias: 0,
            name: b"c1023".to_vec(),
        };
        let mut w = Writer::new();
        c.write(&mut w);
        let bytes = w.into_vec();
        let mut r = Reader::new(&bytes);
        let back = CatDatum::parse(&mut r).expect("cat parse failed");
        assert_eq!(back, c);
        assert_eq!(r.pos(), bytes.len());
    }
}
