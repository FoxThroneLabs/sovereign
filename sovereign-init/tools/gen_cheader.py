#!/usr/bin/env python3
"""Embed a binary file as a C byte array header.

Usage: gen_cheader.py <input-file> <symbol> <output-header.h>

Emits:
    unsigned char <symbol>[] = { ... };
    unsigned int  <symbol>_len = <N>;

Used to bake the A.37 sepolicy (symbol sov_sepolicy) and the sovereignd
binary (symbol sov_daemon) into sovereign_init.c so PID-1 init is fully
self-contained. Deterministic output (no timestamps) so builds are
reproducible and the header diffs cleanly.
"""
import sys


def main() -> int:
    if len(sys.argv) != 4:
        sys.stderr.write(
            "usage: gen_cheader.py <input-file> <symbol> <output-header.h>\n")
        return 2
    src, sym, out = sys.argv[1], sys.argv[2], sys.argv[3]
    with open(src, "rb") as f:
        data = f.read()
    lines = [f"/* generated from {src} ({len(data)} bytes) by gen_cheader.py */"]
    lines.append(f"unsigned char {sym}[] = {{")
    # 12 bytes per line, lowercase hex, trailing comma (valid C).
    row = []
    body = []
    for i, b in enumerate(data):
        row.append(f"0x{b:02x}")
        if len(row) == 12:
            body.append("  " + ", ".join(row) + ",")
            row = []
    if row:
        body.append("  " + ", ".join(row) + ",")
    lines.extend(body)
    lines.append("};")
    lines.append(f"unsigned int {sym}_len = {len(data)};")
    with open(out, "w") as f:
        f.write("\n".join(lines) + "\n")
    print(f"wrote {out}: {sym}[{len(data)}]")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
