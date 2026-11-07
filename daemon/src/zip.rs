//! A small, self-contained ZIP reader (sovereignd v0.8.3) —
//! written for the Module Engine's daemon-side install path
//! (Attempt 57, Module v2). The daemon depends on libc alone;
//! a module zip is untrusted input from an app's hands, so this
//! reader is deliberately narrow and paranoid:
//!
//! - End-Of-Central-Directory + central directory parsing only;
//!   ZIP64 and multi-disk archives are refused, not guessed at.
//! - Compression methods 0 (stored) and 8 (deflate) only. The
//!   inflate below is a complete RFC 1951 decoder (stored,
//!   fixed-Huffman and dynamic-Huffman blocks; no preset
//!   dictionary; LZ77 distances that reach before the start of
//!   the output are errors, never wraps).
//! - Every entry's bytes are CRC-32 verified against the
//!   central directory before the caller sees them.
//! - Size sanity caps, checked against the DECLARED sizes
//!   before any decompression and again against the actual
//!   output: 256 MiB per entry, 512 MiB total, 4096 entries.
//! - Entry names are validated here, once, for every caller:
//!   no absolute paths, no `..` or `.` components, no empty
//!   components, no backslash separators, no NUL, UTF-8 only.
//!   A single bad name rejects the whole archive and nothing
//!   is extracted — validation happens entirely in memory
//!   before any caller writes a byte to disk.

pub const MAX_ENTRIES: usize = 4096;
pub const MAX_ENTRY_BYTES: u64 = 256 * 1024 * 1024;
pub const MAX_TOTAL_BYTES: u64 = 512 * 1024 * 1024;

#[derive(Debug, Clone, PartialEq)]
pub struct ZipEntry {
    pub name: String,
    pub is_dir: bool,
    /// Unix mode from the central directory's external
    /// attributes (0 when the creating system recorded none).
    pub mode: u32,
    pub data: Vec<u8>,
}

// ---------------------------------------------------------------------------
// CRC-32 (IEEE, reflected — the ZIP polynomial)
// ---------------------------------------------------------------------------

pub fn crc32(data: &[u8]) -> u32 {
    // Build the table per call: 256 entries of trivial math,
    // and this reader runs once per module install, not in a
    // hot loop.
    let mut table = [0u32; 256];
    for (i, slot) in table.iter_mut().enumerate() {
        let mut c = i as u32;
        for _ in 0..8 {
            c = if c & 1 != 0 {
                0xEDB8_8320 ^ (c >> 1)
            } else {
                c >> 1
            };
        }
        *slot = c;
    }
    let mut crc = 0xFFFF_FFFFu32;
    for &b in data {
        crc = table[((crc ^ b as u32) & 0xFF) as usize] ^ (crc >> 8);
    }
    crc ^ 0xFFFF_FFFF
}

// ---------------------------------------------------------------------------
// Entry-name validation — the zip-slip gate
// ---------------------------------------------------------------------------

pub fn validate_entry_name(name: &str) -> Result<(), String> {
    if name.is_empty() {
        return Err("zip entry with empty name".to_string());
    }
    if name.contains('\0') {
        return Err("zip entry name contains NUL".to_string());
    }
    if name.contains('\\') {
        return Err(format!("zip entry name uses backslash separator: {}", name));
    }
    if name.starts_with('/') {
        return Err(format!("zip entry name is absolute: {}", name));
    }
    let body = name.strip_suffix('/').unwrap_or(name);
    if body.is_empty() {
        return Err(format!("zip entry name is a bare root: {}", name));
    }
    for part in body.split('/') {
        if part.is_empty() {
            return Err(format!("zip entry name has an empty component: {}", name));
        }
        if part == ".." || part == "." {
            return Err(format!("zip entry name escapes its root: {}", name));
        }
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// Archive parsing
// ---------------------------------------------------------------------------

fn u16le(b: &[u8], off: usize) -> Result<u16, String> {
    let s = b
        .get(off..off + 2)
        .ok_or_else(|| "zip truncated".to_string())?;
    Ok(u16::from_le_bytes([s[0], s[1]]))
}

fn u32le(b: &[u8], off: usize) -> Result<u32, String> {
    let s = b
        .get(off..off + 4)
        .ok_or_else(|| "zip truncated".to_string())?;
    Ok(u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
}

struct CentralEntry {
    name: String,
    flags: u16,
    method: u16,
    crc: u32,
    comp_size: u32,
    uncomp_size: u32,
    mode: u32,
    local_off: u32,
}

/// Parse and fully decompress + verify an archive held in
/// memory. Validation of every name and every declared size
/// happens before the first byte is decompressed, and CRC
/// verification before the archive is returned, so a caller
/// that extracts the result entry-by-entry can still abort
/// cleanly: nothing here touches the filesystem at all.
pub fn read_archive(data: &[u8]) -> Result<Vec<ZipEntry>, String> {
    // Find the End-Of-Central-Directory record: it sits in
    // the last 64 KiB (max comment) + 22 bytes of the file.
    let scan = data.len().min(65_536 + 22);
    let start = data.len() - scan;
    let mut eocd: Option<usize> = None;
    for i in (start..data.len().saturating_sub(21)).rev() {
        if u32le(data, i) == Ok(0x0605_4b50) {
            eocd = Some(i);
            break;
        }
    }
    let eocd = eocd.ok_or_else(|| "not a zip archive (no end-of-central-directory)".to_string())?;
    if u16le(data, eocd + 4)? != 0 || u16le(data, eocd + 6)? != 0 {
        return Err("multi-disk zip archives are not supported".to_string());
    }
    let total = u16le(data, eocd + 10)? as usize;
    if total == 0xFFFF {
        return Err("zip64 archives are not supported".to_string());
    }
    if total > MAX_ENTRIES {
        return Err(format!("zip has too many entries ({})", total));
    }
    let cd_size = u32le(data, eocd + 12)?;
    let cd_off = u32le(data, eocd + 16)?;
    if cd_size == u32::MAX || cd_off == u32::MAX {
        return Err("zip64 archives are not supported".to_string());
    }
    let cd_end = (cd_off as usize)
        .checked_add(cd_size as usize)
        .filter(|&e| e <= data.len())
        .ok_or_else(|| "zip central directory out of bounds".to_string())?;

    // Pass 1: parse the central directory, validate every
    // name and every declared size BEFORE decompressing.
    let mut centrals: Vec<CentralEntry> = Vec::with_capacity(total);
    let mut p = cd_off as usize;
    let mut declared_total: u64 = 0;
    for _ in 0..total {
        if p >= cd_end || u32le(data, p)? != 0x0201_4b50 {
            return Err("zip central directory is malformed".to_string());
        }
        let flags = u16le(data, p + 8)?;
        let method = u16le(data, p + 10)?;
        let crc = u32le(data, p + 16)?;
        let comp_size = u32le(data, p + 20)?;
        let uncomp_size = u32le(data, p + 24)?;
        if comp_size == u32::MAX || uncomp_size == u32::MAX {
            return Err("zip64 archives are not supported".to_string());
        }
        if u16le(data, p + 34)? != 0 {
            return Err("multi-disk zip archives are not supported".to_string());
        }
        let ext_attrs = u32le(data, p + 38)?;
        let local_off = u32le(data, p + 42)?;
        let name_len = u16le(data, p + 28)? as usize;
        let extra_len = u16le(data, p + 30)? as usize;
        let comment_len = u16le(data, p + 32)? as usize;
        let name_start = p + 46;
        let name_end = name_start
            .checked_add(name_len)
            .filter(|&e| e <= data.len())
            .ok_or_else(|| "zip entry name out of bounds".to_string())?;
        let name_bytes = &data[name_start..name_end];
        let name = String::from_utf8(name_bytes.to_vec())
            .map_err(|_| "zip entry name is not UTF-8".to_string())?;
        validate_entry_name(&name)?;
        if centrals.iter().any(|c: &CentralEntry| c.name == name) {
            return Err(format!("zip has a duplicate entry: {}", name));
        }
        if flags & 0x0001 != 0 {
            return Err(format!("zip entry is encrypted: {}", name));
        }
        // Symlink entries never extract: a module tree has no
        // business pointing outside itself.
        let mode = ext_attrs >> 16;
        if mode & 0o170000 == 0o120000 {
            return Err(format!("zip entry is a symlink: {}", name));
        }
        if (uncomp_size as u64) > MAX_ENTRY_BYTES {
            return Err(format!(
                "zip entry exceeds the {} MiB size cap: {}",
                MAX_ENTRY_BYTES / (1024 * 1024),
                name
            ));
        }
        declared_total += uncomp_size as u64;
        if declared_total > MAX_TOTAL_BYTES {
            return Err(format!(
                "zip exceeds the {} MiB total size cap",
                MAX_TOTAL_BYTES / (1024 * 1024)
            ));
        }
        centrals.push(CentralEntry {
            name,
            flags,
            method,
            crc,
            comp_size,
            uncomp_size,
            mode,
            local_off,
        });
        p = name_end + extra_len + comment_len;
    }

    // Pass 2: locate each entry's data through its local
    // header, decompress, verify size and CRC.
    let mut out = Vec::with_capacity(centrals.len());
    for c in &centrals {
        let lp = c.local_off as usize;
        if u32le(data, lp)? != 0x0403_4b50 {
            return Err(format!("zip local header missing for {}", c.name));
        }
        let lname_len = u16le(data, lp + 26)? as usize;
        let lextra_len = u16le(data, lp + 28)? as usize;
        let data_start = lp + 30 + lname_len + lextra_len;
        let data_end = data_start
            .checked_add(c.comp_size as usize)
            .filter(|&e| e <= data.len())
            .ok_or_else(|| format!("zip entry data out of bounds: {}", c.name))?;
        let raw = &data[data_start..data_end];
        let is_dir = c.name.ends_with('/');
        let plain = if is_dir {
            Vec::new()
        } else {
            match c.method {
                0 => {
                    if c.comp_size != c.uncomp_size {
                        return Err(format!(
                            "stored zip entry has mismatched sizes: {}",
                            c.name
                        ));
                    }
                    raw.to_vec()
                }
                8 => inflate(raw, c.uncomp_size as usize)?,
                m => {
                    return Err(format!(
                        "zip entry uses unsupported compression method {}: {}",
                        m, c.name
                    ))
                }
            }
        };
        if plain.len() != c.uncomp_size as usize {
            return Err(format!(
                "zip entry decompressed to the wrong size: {}",
                c.name
            ));
        }
        if !is_dir && crc32(&plain) != c.crc {
            return Err(format!("zip entry CRC mismatch: {}", c.name));
        }
        let _ = c.flags;
        out.push(ZipEntry {
            name: c.name.clone(),
            is_dir,
            mode: c.mode,
            data: plain,
        });
    }
    Ok(out)
}

// ---------------------------------------------------------------------------
// Inflate (RFC 1951)
// ---------------------------------------------------------------------------

struct BitReader<'a> {
    data: &'a [u8],
    byte: usize,
    bit: u32,
}

impl<'a> BitReader<'a> {
    fn new(data: &'a [u8]) -> Self {
        BitReader {
            data,
            byte: 0,
            bit: 0,
        }
    }

    fn read_bits(&mut self, n: u32) -> Result<u32, String> {
        let mut v: u32 = 0;
        for i in 0..n {
            let b = self
                .data
                .get(self.byte)
                .ok_or_else(|| "deflate stream truncated".to_string())?;
            v |= (((b >> self.bit) & 1) as u32) << i;
            self.bit += 1;
            if self.bit == 8 {
                self.bit = 0;
                self.byte += 1;
            }
        }
        Ok(v)
    }

    fn align_byte(&mut self) {
        if self.bit != 0 {
            self.bit = 0;
            self.byte += 1;
        }
    }

    fn read_u16le_aligned(&mut self) -> Result<u16, String> {
        let lo = *self
            .data
            .get(self.byte)
            .ok_or_else(|| "deflate stream truncated".to_string())? as u16;
        let hi = *self
            .data
            .get(self.byte + 1)
            .ok_or_else(|| "deflate stream truncated".to_string())? as u16;
        self.byte += 2;
        Ok(lo | (hi << 8))
    }

    fn take_aligned(&mut self, n: usize) -> Result<&'a [u8], String> {
        let s = self
            .data
            .get(self.byte..self.byte + n)
            .ok_or_else(|| "deflate stream truncated".to_string())?;
        self.byte += n;
        Ok(s)
    }
}

struct Huffman {
    counts: [u16; 16],
    symbols: Vec<u16>,
}

impl Huffman {
    fn build(lengths: &[u8]) -> Result<Huffman, String> {
        let mut counts = [0u16; 16];
        for &l in lengths {
            if l > 15 {
                return Err("deflate code length over 15".to_string());
            }
            counts[l as usize] += 1;
        }
        counts[0] = 0;
        // Reject over-subscribed code sets; incomplete sets
        // are tolerated here and fail at decode time if a
        // missing code is actually referenced (the dynamic
        // distance table legitimately ships near-empty).
        let mut left: i32 = 1;
        for len in 1..16 {
            left <<= 1;
            left -= counts[len] as i32;
            if left < 0 {
                return Err("deflate huffman code over-subscribed".to_string());
            }
        }
        let mut offs = [0u16; 16];
        for len in 1..15 {
            offs[len + 1] = offs[len] + counts[len];
        }
        let total: usize = counts.iter().map(|&c| c as usize).sum();
        let mut symbols = vec![0u16; total];
        for (sym, &l) in lengths.iter().enumerate() {
            if l != 0 {
                symbols[offs[l as usize] as usize] = sym as u16;
                offs[l as usize] += 1;
            }
        }
        Ok(Huffman { counts, symbols })
    }

    fn decode(&self, r: &mut BitReader) -> Result<u16, String> {
        let mut code: i32 = 0;
        let mut first: i32 = 0;
        let mut index: i32 = 0;
        for len in 1..16 {
            code |= r.read_bits(1)? as i32;
            let count = self.counts[len] as i32;
            if code - first < count {
                let idx = (index + (code - first)) as usize;
                return self
                    .symbols
                    .get(idx)
                    .copied()
                    .ok_or_else(|| "deflate huffman decode out of range".to_string());
            }
            index += count;
            first = (first + count) << 1;
            code <<= 1;
        }
        Err("deflate huffman decode failed".to_string())
    }
}

const LENGTH_BASE: [u32; 29] = [
    3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131,
    163, 195, 227, 258,
];
const LENGTH_EXTRA: [u32; 29] = [
    0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
];
const DIST_BASE: [u32; 30] = [
    1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537,
    2049,
    3073, 4097, 6145, 8193, 12289, 16385, 24577,
];
const DIST_EXTRA: [u32; 30] = [
    0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13,
    13,
];

fn inflate(data: &[u8], expected: usize) -> Result<Vec<u8>, String> {
    let mut r = BitReader::new(data);
    let mut out: Vec<u8> = Vec::with_capacity(expected.min(1 << 20));
    loop {
        let bfinal = r.read_bits(1)?;
        let btype = r.read_bits(2)?;
        match btype {
            0 => {
                r.align_byte();
                let len = r.read_u16le_aligned()?;
                let nlen = r.read_u16le_aligned()?;
                if len ^ 0xFFFF != nlen {
                    return Err("deflate stored block length check failed".to_string());
                }
                let bytes = r.take_aligned(len as usize)?;
                if out.len() + bytes.len() > expected {
                    return Err("deflate output exceeds declared size".to_string());
                }
                out.extend_from_slice(bytes);
            }
            1 | 2 => {
                let (lit, dist) = if btype == 1 {
                    let mut lit_lengths = [0u8; 288];
                    for (i, l) in lit_lengths.iter_mut().enumerate() {
                        *l = match i {
                            0..=143 => 8,
                            144..=255 => 9,
                            256..=279 => 7,
                            _ => 8,
                        };
                    }
                    let dist_lengths = [5u8; 30];
                    (
                        Huffman::build(&lit_lengths)?,
                        Huffman::build(&dist_lengths)?,
                    )
                } else {
                    read_dynamic_tables(&mut r)?
                };
                loop {
                    let sym = lit.decode(&mut r)?;
                    match sym {
                        0..=255 => {
                            if out.len() + 1 > expected {
                                return Err(
                                    "deflate output exceeds declared size".to_string()
                                );
                            }
                            out.push(sym as u8);
                        }
                        256 => break,
                        257..=285 => {
                            let li = (sym - 257) as usize;
                            if li >= LENGTH_BASE.len() {
                                return Err("deflate bad length symbol".to_string());
                            }
                            let length = LENGTH_BASE[li]
                                + r.read_bits(LENGTH_EXTRA[li])?;
                            let dsym = dist.decode(&mut r)?;
                            if dsym as usize >= DIST_BASE.len() {
                                return Err("deflate bad distance symbol".to_string());
                            }
                            let distance = DIST_BASE[dsym as usize]
                                + r.read_bits(DIST_EXTRA[dsym as usize])?;
                            let distance = distance as usize;
                            if distance == 0 || distance > out.len() {
                                return Err("deflate distance too far back".to_string());
                            }
                            if out.len() + length as usize > expected {
                                return Err(
                                    "deflate output exceeds declared size".to_string()
                                );
                            }
                            let from = out.len() - distance;
                            for i in 0..length as usize {
                                let b = out[from + i];
                                out.push(b);
                            }
                        }
                        _ => return Err("deflate bad literal/length symbol".to_string()),
                    }
                }
            }
            _ => return Err("deflate reserved block type".to_string()),
        }
        if bfinal == 1 {
            break;
        }
    }
    Ok(out)
}

fn read_dynamic_tables(r: &mut BitReader) -> Result<(Huffman, Huffman), String> {
    const ORDER: [usize; 19] = [
        16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15,
    ];
    let hlit = r.read_bits(5)? as usize + 257;
    let hdist = r.read_bits(5)? as usize + 1;
    let hclen = r.read_bits(4)? as usize + 4;
    if hlit > 288 || hdist > 30 {
        return Err("deflate dynamic table too large".to_string());
    }
    let mut cl_lengths = [0u8; 19];
    for i in 0..hclen {
        cl_lengths[ORDER[i]] = r.read_bits(3)? as u8;
    }
    let cl = Huffman::build(&cl_lengths)?;
    let total = hlit + hdist;
    let mut lengths = vec![0u8; total];
    let mut i = 0;
    while i < total {
        let sym = cl.decode(r)?;
        match sym {
            0..=15 => {
                lengths[i] = sym as u8;
                i += 1;
            }
            16 => {
                if i == 0 {
                    return Err("deflate repeat with no previous length".to_string());
                }
                let prev = lengths[i - 1];
                let rep = 3 + r.read_bits(2)? as usize;
                if i + rep > total {
                    return Err("deflate repeat overruns the table".to_string());
                }
                for _ in 0..rep {
                    lengths[i] = prev;
                    i += 1;
                }
            }
            17 => {
                let rep = 3 + r.read_bits(3)? as usize;
                if i + rep > total {
                    return Err("deflate repeat overruns the table".to_string());
                }
                i += rep;
            }
            18 => {
                let rep = 11 + r.read_bits(7)? as usize;
                if i + rep > total {
                    return Err("deflate repeat overruns the table".to_string());
                }
                i += rep;
            }
            _ => return Err("deflate bad code-length symbol".to_string()),
        }
    }
    let lit = Huffman::build(&lengths[..hlit])?;
    let dist = Huffman::build(&lengths[hlit..])?;
    Ok((lit, dist))
}

// ---------------------------------------------------------------------------
// Test support: a minimal stored/raw zip writer
// ---------------------------------------------------------------------------

#[cfg(test)]
pub(crate) mod testutil {
    /// One entry for the test writer: (name, method, stored-or-
    /// compressed bytes, crc32 of the PLAIN bytes, plain size).
    /// For method 0 the bytes are the plain bytes themselves.
    pub struct RawEntry {
        pub name: String,
        pub method: u16,
        pub bytes: Vec<u8>,
        pub crc: u32,
        pub plain_size: u32,
    }

    pub fn stored(name: &str, plain: &[u8]) -> RawEntry {
        RawEntry {
            name: name.to_string(),
            method: 0,
            bytes: plain.to_vec(),
            crc: super::crc32(plain),
            plain_size: plain.len() as u32,
        }
    }

    pub fn build_zip(entries: &[RawEntry]) -> Vec<u8> {
        let mut out: Vec<u8> = Vec::new();
        let mut centrals: Vec<u8> = Vec::new();
        for e in entries {
            let local_off = out.len() as u32;
            let name = e.name.as_bytes();
            out.extend_from_slice(&0x0403_4b50u32.to_le_bytes());
            out.extend_from_slice(&20u16.to_le_bytes()); // version needed
            out.extend_from_slice(&0u16.to_le_bytes()); // flags
            out.extend_from_slice(&e.method.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes()); // time
            out.extend_from_slice(&0u16.to_le_bytes()); // date
            out.extend_from_slice(&e.crc.to_le_bytes());
            out.extend_from_slice(&(e.bytes.len() as u32).to_le_bytes());
            out.extend_from_slice(&e.plain_size.to_le_bytes());
            out.extend_from_slice(&(name.len() as u16).to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes()); // extra len
            out.extend_from_slice(name);
            out.extend_from_slice(&e.bytes);
            // central
            centrals.extend_from_slice(&0x0201_4b50u32.to_le_bytes());
            centrals.extend_from_slice(&20u16.to_le_bytes()); // made by
            centrals.extend_from_slice(&20u16.to_le_bytes()); // needed
            centrals.extend_from_slice(&0u16.to_le_bytes()); // flags
            centrals.extend_from_slice(&e.method.to_le_bytes());
            centrals.extend_from_slice(&0u16.to_le_bytes());
            centrals.extend_from_slice(&0u16.to_le_bytes());
            centrals.extend_from_slice(&e.crc.to_le_bytes());
            centrals.extend_from_slice(&(e.bytes.len() as u32).to_le_bytes());
            centrals.extend_from_slice(&e.plain_size.to_le_bytes());
            centrals.extend_from_slice(&(name.len() as u16).to_le_bytes());
            centrals.extend_from_slice(&0u16.to_le_bytes()); // extra
            centrals.extend_from_slice(&0u16.to_le_bytes()); // comment
            centrals.extend_from_slice(&0u16.to_le_bytes()); // disk
            centrals.extend_from_slice(&0u16.to_le_bytes()); // int attrs
            centrals.extend_from_slice(&0u32.to_le_bytes()); // ext attrs
            centrals.extend_from_slice(&local_off.to_le_bytes());
            centrals.extend_from_slice(name);
        }
        let cd_off = out.len() as u32;
        let cd_size = centrals.len() as u32;
        out.extend_from_slice(&centrals);
        out.extend_from_slice(&0x0605_4b50u32.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&cd_size.to_le_bytes());
        out.extend_from_slice(&cd_off.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out
    }

    pub fn hex_bytes(s: &str) -> Vec<u8> {
        (0..s.len())
            .step_by(2)
            .map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap())
            .collect()
    }
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::testutil::*;
    use super::*;

    #[test]
    fn crc32_known_vector() {
        assert_eq!(crc32(b"123456789"), 0xCBF4_3926);
        assert_eq!(crc32(b""), 0);
    }

    #[test]
    fn stored_round_trip() {
        let zip = build_zip(&[
            stored("module.prop", b"id=x\n"),
            stored("dir/file.txt", b"hello"),
            stored("dir/", b""),
        ]);
        let entries = read_archive(&zip).unwrap();
        assert_eq!(entries.len(), 3);
        assert_eq!(entries[0].name, "module.prop");
        assert_eq!(entries[0].data, b"id=x\n");
        assert_eq!(entries[1].data, b"hello");
        assert!(entries[2].is_dir);
    }

    /// Fixed-Huffman deflate fixture, generated with zlib
    /// (raw stream, level 9): payload is the sentence below
    /// repeated 6 times plus "0123456789" x10 — 580 bytes,
    /// CRC d134bcca.
    const FIXED_DEFLATE_HEX: &str = "0bce2f4b2d4acd4ccf53a8ca2c50284a4d4c492d5248494dcb492c495548cbac28292d4ab55228c9485548494ccdcdcf5328cd2b484cce2e56c8cd4f29cd4905e92a5628cacf2fd12dce4c49d553081e356f5099676068646c626a666e61493b1600";

    fn fixed_payload() -> Vec<u8> {
        let mut p = Vec::new();
        for _ in 0..6 {
            p.extend_from_slice(
                b"Sovereign zip reader deflate fixture: the daemon unpacks module zips root-side. ",
            );
        }
        for _ in 0..10 {
            p.extend_from_slice(b"0123456789");
        }
        p
    }

    #[test]
    fn deflate_fixed_huffman_round_trip() {
        let payload = fixed_payload();
        assert_eq!(payload.len(), 580);
        assert_eq!(crc32(&payload), 0xD134_BCCA);
        let zip = build_zip(&[RawEntry {
            name: "payload.txt".to_string(),
            method: 8,
            bytes: hex_bytes(FIXED_DEFLATE_HEX),
            crc: 0xD134_BCCA,
            plain_size: 580,
        }]);
        let entries = read_archive(&zip).unwrap();
        assert_eq!(entries[0].data, payload);
    }

    /// Dynamic-Huffman deflate fixture (zlib raw, level 9):
    /// 80 numbered lines of the sentence below joined by
    /// '\n' — 9,919 bytes, CRC f139c659.
    const DYNAMIC_DEFLATE_HEX: &str = "c5d44d4ec4300c40e13da7f0010035717e80db74544f89a08d946440bd3d597087b74b24db6ff7d939da25cbb27cc8f834e9f5c79a95fd946db5a39ed2c7ba5b97a36e8f6f93d16c7e5aade3a597cd9e654e97fb55ce5d6c3e2f39d7c3e466f7da4cca90df56c65c58a5cf91b97fbbc63c52652bfdebf5c9fedb0e6c7bb0ad603b80ed08b613d8ce60fb0d6cbf736d07bae640d71ce89a035d73a06b0e74cd81ae39d03507bae640d73ce89a075df3a06b1e74cd83ae79d0350fbae641d73ce89a075d53d035055d53d035055d53d035055d53d035055d53d035055d0ba06b01742d80ae05d0b500ba1640d702e85a005d0ba06b01742d82ae45d0b508ba1641d722e85a045d8ba06b11742d82ae45d0b504ba9640d712e85a025d4ba06b09742d81ae25d0b504ba9640d732e85a065dcba06b19742d83ae65d0b50cba9641d732e85a065cfb03";

    fn dynamic_payload() -> Vec<u8> {
        let lines: Vec<String> = (0..80)
            .map(|i| {
                format!(
                    "entry {:03}: the sovereign daemon stages module trees root-side, verifying every name before it writes a single byte to disk.",
                    i
                )
            })
            .collect();
        lines.join("\n").into_bytes()
    }

    #[test]
    fn deflate_dynamic_huffman_round_trip() {
        let payload = dynamic_payload();
        assert_eq!(payload.len(), 9919);
        assert_eq!(crc32(&payload), 0xF139_C659);
        let zip = build_zip(&[RawEntry {
            name: "big.txt".to_string(),
            method: 8,
            bytes: hex_bytes(DYNAMIC_DEFLATE_HEX),
            crc: 0xF139_C659,
            plain_size: 9919,
        }]);
        let entries = read_archive(&zip).unwrap();
        assert_eq!(entries[0].data, payload);
    }

    #[test]
    fn crc_mismatch_rejected() {
        let mut e = stored("a.txt", b"hello");
        e.crc ^= 0xFF;
        let zip = build_zip(&[e]);
        let err = read_archive(&zip).unwrap_err();
        assert!(err.contains("CRC mismatch"), "err: {}", err);
    }

    #[test]
    fn zip_slip_names_rejected() {
        for bad in [
            "../evil.txt",
            "a/../../evil.txt",
            "/absolute.txt",
            "a\\evil.txt",
            "a//b.txt",
            "./a.txt",
            "a/./b.txt",
        ] {
            let zip = build_zip(&[stored(bad, b"x")]);
            assert!(read_archive(&zip).is_err(), "name {:?} must reject", bad);
            assert!(validate_entry_name(bad).is_err());
        }
        // And a clean tree passes the name gate.
        assert!(validate_entry_name("mod/system/file.so").is_ok());
        assert!(validate_entry_name("mod/").is_ok());
    }

    #[test]
    fn declared_size_cap_rejected_before_decompression() {
        // Declared plain size over the per-entry cap, with a
        // tiny actual body: the reader must refuse on the
        // declaration alone.
        let e = RawEntry {
            name: "bomb.txt".to_string(),
            method: 0,
            bytes: b"x".to_vec(),
            crc: 0,
            plain_size: (MAX_ENTRY_BYTES + 1) as u32,
        };
        let zip = build_zip(&[e]);
        let err = read_archive(&zip).unwrap_err();
        assert!(err.contains("size cap"), "err: {}", err);
    }

    #[test]
    fn unsupported_method_rejected() {
        let e = RawEntry {
            name: "x.bin".to_string(),
            method: 99,
            bytes: b"zz".to_vec(),
            crc: crc32(b"zz"),
            plain_size: 2,
        };
        let zip = build_zip(&[e]);
        assert!(read_archive(&zip).is_err());
    }
}
