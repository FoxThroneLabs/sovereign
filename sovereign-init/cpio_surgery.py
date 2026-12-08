#!/usr/bin/env python3
"""
cpio newc surgery for Sovereign attempt 60 (our own tool).

Edits an uncompressed initramfs cpio WITHOUT extracting it, so device
nodes and every other entry stay byte-identical (no root/mknod needed):

  - renames the "init" entry to "init.real"
  - inserts a new "init" entry carrying our shim binary (mode 0755, uid/gid 0)

Usage: cpio_surgery.py <in.cpio> <our_init_binary> <out.cpio>
"""
import sys, os

MAGIC = b"070701"

def rd(f, n):
    b = f.read(n)
    if len(b) != n:
        raise EOFError("short read")
    return b

def read_entries(data):
    """Return list of dicts: {fields:[13 ints], name:bytes, data:bytes}."""
    entries, off = [], 0
    while True:
        if data[off:off+6] != MAGIC:
            raise ValueError(f"bad magic at {off}: {data[off:off+6]!r}")
        hdr = data[off:off+110]
        fields = [int(hdr[6+i*8:6+i*8+8], 16) for i in range(13)]
        namesize = fields[11]
        filesize = fields[6]
        name_off = off + 110
        name = data[name_off:name_off+namesize-1]  # strip trailing NUL
        # name padded so that (110 + namesize) rounds to 4
        data_off = name_off + namesize
        data_off = (data_off + 3) & ~3
        body = data[data_off:data_off+filesize]
        next_off = data_off + filesize
        next_off = (next_off + 3) & ~3
        entries.append({"fields": fields, "name": name, "data": body})
        off = next_off
        if name == b"TRAILER!!!":
            break
    return entries

def write_entry(out, fields, name, body):
    namesize = len(name) + 1
    f = list(fields)
    f[11] = namesize
    f[6] = len(body)
    out.append(MAGIC)
    out.append(b"".join(b"%08X" % (x & 0xFFFFFFFF) for x in f))
    out.append(name + b"\0")
    pad = (-(110 + namesize)) & 3
    out.append(b"\0" * pad)
    out.append(body)
    pad = (-len(body)) & 3
    out.append(b"\0" * pad)

def main():
    inp, binpath, outp = sys.argv[1], sys.argv[2], sys.argv[3]
    data = open(inp, "rb").read()
    our = open(binpath, "rb").read()
    entries = read_entries(data)

    max_ino = max(e["fields"][0] for e in entries if e["name"] != b"TRAILER!!!")

    renamed = False
    for e in entries:
        if e["name"] == b"init":
            e["name"] = b"init.real"
            renamed = True
    if not renamed:
        sys.exit("ERROR: no /init entry found to rename")

    # new /init entry: mode 0100755, uid 0, gid 0, nlink 1, mtime 0
    new_fields = [max_ino + 1, 0o100755, 0, 0, 1, 0, len(our), 0, 0, 0, 0, 0, 0]
    new_entry = {"fields": new_fields, "name": b"init", "data": our}

    # insert our init just before TRAILER
    out_entries = [e for e in entries if e["name"] != b"TRAILER!!!"]
    out_entries.append(new_entry)
    out_entries.append(next(e for e in entries if e["name"] == b"TRAILER!!!"))

    out = []
    for e in out_entries:
        write_entry(out, e["fields"], e["name"], e["data"])
    blob = b"".join(out)
    # cpio archives are padded to a 512-byte block boundary conventionally;
    # the kernel doesn't require it, but match typical ramdisk alignment.
    pad = (-len(blob)) & 511
    blob += b"\0" * pad
    open(outp, "wb").write(blob)
    print(f"OK: renamed init->init.real, injected our init ({len(our)} bytes); "
          f"entries {len(entries)}->{len(out_entries)}, out {len(blob)} bytes")

if __name__ == "__main__":
    main()
