//! Minimal base64 (RFC 4648, standard alphabet, with padding), written
//! for the Stage 3 `exec` verb's stdio streaming frames. Original code;
//! no external crates — the daemon's dependency list stays at exactly
//! one (`libc`). Copied verbatim into the su shim crate (sovereign-su).

const ALPHABET: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

#[allow(dead_code)] // used by the daemon; the su shim copy of this file only decodes
pub fn encode(data: &[u8]) -> String {
    let mut out = String::with_capacity((data.len() + 2) / 3 * 4);
    for chunk in data.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = *chunk.get(1).unwrap_or(&0) as u32;
        let b2 = *chunk.get(2).unwrap_or(&0) as u32;
        let n = (b0 << 16) | (b1 << 8) | b2;
        out.push(ALPHABET[(n >> 18) as usize & 63] as char);
        out.push(ALPHABET[(n >> 12) as usize & 63] as char);
        out.push(if chunk.len() > 1 {
            ALPHABET[(n >> 6) as usize & 63] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            ALPHABET[n as usize & 63] as char
        } else {
            '='
        });
    }
    out
}

#[allow(dead_code)] // used by the su shim copy of this file; the daemon only encodes
fn sextet(c: u8) -> Option<u32> {
    match c {
        b'A'..=b'Z' => Some((c - b'A') as u32),
        b'a'..=b'z' => Some((c - b'a') as u32 + 26),
        b'0'..=b'9' => Some((c - b'0') as u32 + 52),
        b'+' => Some(62),
        b'/' => Some(63),
        _ => None,
    }
}

/// Strict decode: length must be a multiple of 4, only alphabet bytes,
/// `=` padding only as the final one or two bytes. Anything else is
/// rejected — callers rely on this to tell a stderr chunk frame apart
/// from a plain-text `err ...` protocol frame.
#[allow(dead_code)] // used by the su shim copy of this file; the daemon only encodes
pub fn decode(text: &str) -> Option<Vec<u8>> {
    let bytes = text.as_bytes();
    if bytes.len() % 4 != 0 {
        return None;
    }
    let mut out = Vec::with_capacity(bytes.len() / 4 * 3);
    let groups = bytes.len() / 4;
    for (i, group) in bytes.chunks(4).enumerate() {
        let last = i + 1 == groups;
        let pad = group.iter().filter(|&&c| c == b'=').count();
        if pad > 0 && (!last || pad > 2 || group[..4 - pad].contains(&b'=')) {
            return None;
        }
        let mut n: u32 = 0;
        for (j, &c) in group.iter().enumerate() {
            if c == b'=' {
                n <<= 6;
            } else {
                if j >= 4 - pad && pad > 0 {
                    return None;
                }
                n = (n << 6) | sextet(c)?;
            }
        }
        out.push((n >> 16) as u8);
        if pad < 2 {
            out.push((n >> 8) as u8);
        }
        if pad < 1 {
            out.push(n as u8);
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip() {
        for data in [
            &b""[..],
            b"f",
            b"fo",
            b"foo",
            b"foob",
            b"fooba",
            b"foobar",
            &[0u8, 1, 2, 250, 251, 252, 253, 254, 255][..],
        ] {
            let enc = encode(data);
            assert_eq!(decode(&enc).as_deref(), Some(data), "enc: {}", enc);
        }
        assert_eq!(encode(b"foobar"), "Zm9vYmFy");
        assert_eq!(encode(b"f"), "Zg==");
        assert_eq!(encode(b"fo"), "Zm8=");
    }

    #[test]
    fn decode_rejects_non_base64() {
        // Protocol error strings must never decode as a chunk.
        assert_eq!(decode("exec-bad-request"), None);
        assert_eq!(decode("degraded-mode"), None);
        assert_eq!(decode("auth-failed"), None);
        assert_eq!(decode("forbidden"), None);
        assert_eq!(decode("Zg="), None);
        assert_eq!(decode("Z==="), None);
        assert_eq!(decode("Zg==Zg=="), None);
    }
}
