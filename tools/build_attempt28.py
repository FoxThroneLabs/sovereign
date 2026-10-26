#!/usr/bin/env python3
"""Attempt 28: Stage A.12 policy, daemon v0.5.3 UNCHANGED,
on attempt 27 - ONE payload change (the policy bytes)
plus the rc attempt header, nothing else. Attempt 27
BOOTED on A.11 and its script verdict passed, but the
app still read not rooted: with the app chain rebuilt
end to end (RootProviders v4 socket proof, RootShell
graduated to SovereignSu, the soTimeout-before-connect
bug fixed in v4.1) the knock reached connect and died
with EACCES - "exec failed: io: Permission denied" in
the SovereignSu logcat (2026-10-26 13:45) - and the
daemon log showed the connection never arrived. The
A.11 blob itself was exonerated: regenerated locally
it reproduces the pinned hash 08ca2551... byte-exactly,
its avtab allow and its type_attr_map edit both
present and correct. The remaining gate is the
constraint the binary carries on unix_stream_socket:
its connectto node (permissions mask 0x00200000) is
(level-eq) OR (t1 in NAMES) OR (t2 in NAMES), where
both NAMES sets are the mlstrustedsubject expansion
FROZEN into the class datum at stock compile time (65
types; shell among them, which is why the Leg B shell
knock always passed). Constraint evaluation reads
those stored sets; it does not consult the forward
type-attribute map, so A.11's map edit can never
satisfy the node. Stage A.12 edits the node itself:
both NAMES sets gain exactly the sovereignd bit
(bit 3225) - the daemon joins the constraint's own
trusted-peer set for connectto. A.12 vs A.11 at the
byte level: +24 bytes (1,154,996 total) - the gained
bit's ebitmap node (startbit 3200) was new to both
NAMES sets, 12 bytes each; the avtab is
byte-identical, nel stays 62,398, zero duplicate
keys under the crate's raw-bytes gate, and verify
check (g) pins A.12 = A.11 + this one edit
structurally. The daemon stays v0.5.3, the shim
stays sushim 0.1.1, and so do the /etc/sovereign dir
stamp and the token; rc identical to 27 except the
attempt-number header. Emits the family-format
binary patch vs stock (u32 count; per run: u64
offset, u32 len, bytes; diff at 4096-block
granularity, consecutive differing blocks coalesced)
and self-verifies the patch by re-applying it to
pristine stock in memory."""


import struct, subprocess, shutil, hashlib, pathlib
WS = pathlib.Path("/home/hatch/workspace/sovereign")
STOCK = WS/"recon/2026-10-24/images/vendor.img"
OUT = WS/"test-images/sovereign_attempt28_vendor.img"
PATCH_OUT = WS/"test-images/attempt28-vendor.patch"
DAEMON = WS/"daemon/sovereignd-aarch64-musl-v0.5.3"
SU = WS/"sushim/target/aarch64-unknown-linux-musl/release/su"
POLICY = WS/"policypatch/out/precompiled_sepolicy.stageA12"
DAEMON_SHA = "c3fdb9ad622c7836f9ce87075d146e70236169bbc4adc16518bb88a6378cd36a"
SU_SHA = "9590759a7cf357251fc36823daab8ac4553aadf1404515668a5f96219c635ffe"
POLICY_SHA = "b60055b444180639c5266cdcf989d6a7e81b7930063eafa7d6e28dec699f2f7b"
for p, want in ((DAEMON, DAEMON_SHA), (SU, SU_SHA), (POLICY, POLICY_SHA)):
    got = hashlib.sha256(p.read_bytes()).hexdigest()
    assert got == want, f"payload hash mismatch {p}: {got}"
    print(f"payload OK: {p.name} {p.stat().st_size} bytes sha256 {got}")
LABEL_RC = b"u:object_r:vendor_configs_file:s0"; LABEL_BIN = b"u:object_r:sovereignd_exec:s0"
LABEL_SU = b"u:object_r:vendor_file:s0"
RC_TEXT = """# Sovereign Phase 3 - attempt 28 (Track V: vendor partition seat)
# sovereignd: Sovereign's root daemon, started by init from /vendor.

on boot
    start sovereignd

service sovereignd /vendor/bin/sovereignd --socket @sovereignd --state-dir /data/misc/vold/sovereign --token-file /vendor/etc/sovereign/token
    class main
    user root
    group root
    disabled
"""
TOKEN_HEX = (WS/"daemon/test-token-a11f.txt").read_text().strip()
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a28").mkdir(exist_ok=True)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a28/sovereign.rc").write_text(RC_TEXT)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a28/token").write_text(TOKEN_HEX + "\n")
shutil.copyfile(STOCK, OUT)
dbg = (
 "write /home/hatch/workspace/sovereign/.scratch-a28/sovereign.rc /etc/init/sovereign.rc\n"
 f"write {DAEMON} /bin/sovereignd\n"
 f"write {SU} /bin/su\n"
 "mkdir /etc/sovereign\n"
 "write /home/hatch/workspace/sovereign/.scratch-a28/token /etc/sovereign/token\n"
 "rm /etc/selinux/precompiled_sepolicy\n"
 f"write {POLICY} /etc/selinux/precompiled_sepolicy\n"
 "sif /etc/init/sovereign.rc mode 0100644\n"
 "sif /etc/init/sovereign.rc uid 0\n"
 "sif /etc/init/sovereign.rc gid 0\n"
 "sif /bin/sovereignd mode 0100755\n"
 "sif /bin/sovereignd uid 0\n"
 "sif /bin/sovereignd gid 2000\n"
 "sif /bin/su mode 0100755\n"
 "sif /bin/su uid 0\n"
 "sif /bin/su gid 2000\n"
 "sif /etc/sovereign/token mode 0100444\n"
 "sif /etc/sovereign/token uid 0\n"
 "sif /etc/sovereign/token gid 0\n"
 "sif /etc/selinux/precompiled_sepolicy mode 0100644\n"
 "sif /etc/selinux/precompiled_sepolicy uid 0\n"
 "sif /etc/selinux/precompiled_sepolicy gid 0\n"
)
subprocess.run(["debugfs","-w",str(OUT)], input=dbg, text=True, check=True, capture_output=True)
def stat_ino(p):
    r = subprocess.run(["debugfs","-R",f"stat {p}",str(OUT)], capture_output=True, text=True)
    for line in r.stdout.splitlines():
        if line.startswith("Inode:"):
            return int(line.split()[1])
    raise SystemExit(f"no inode for {p}")
img = bytearray(open(OUT,"rb").read())
sb = img[1024:2048]
block = 1024 << struct.unpack_from("<I", sb, 24)[0]
ipg, = struct.unpack_from("<I", sb, 40)
isz, = struct.unpack_from("<H", sb, 88)
def inode_off(ino):
    g=(ino-1)//ipg; i=(ino-1)%ipg
    gd = img[block+g*32:block+g*32+32]; it, = struct.unpack_from("<I", gd, 8)
    return it*block + i*isz
def r4(n): return (n + 3) & ~3
def stamp(ino, label):
    o = inode_off(ino)
    raw = img[o:o+isz]
    extra, = struct.unpack_from("<H", raw, 128)
    assert extra == 32, extra
    hdr = 128 + extra; name = b"selinux"; value = label + b"\x00"
    ifirst = hdr + 4
    region = isz - ifirst
    voff = region - r4(len(value))
    entry_len = 16 + ((len(name)+3) & ~3)
    assert voff >= entry_len and voff + r4(len(value)) == region, (ino, voff)
    val_abs = ifirst + voff
    img[o+hdr:o+isz] = b"\x00" * (isz - hdr)
    struct.pack_into("<I", img, o+hdr, 0xEA020000)
    e = o + ifirst
    struct.pack_into("<BBHIH", img, e, len(name), 6, voff, 0, len(value))
    img[e+16:e+16+len(name)] = name
    img[o+val_abs:o+val_abs+len(value)] = value
    print(f"  inode {ino}: label {label.decode()} voff={voff} OK")
i_rc = stat_ino("/etc/init/sovereign.rc"); i_bin = stat_ino("/bin/sovereignd"); i_tok = stat_ino("/etc/sovereign/token"); i_su = stat_ino("/bin/su"); i_pol = stat_ino("/etc/selinux/precompiled_sepolicy"); i_dir = stat_ino("/etc/sovereign")
print(f"inodes: rc={i_rc} bin={i_bin} token={i_tok} su={i_su} policy={i_pol} dir={i_dir}  rc bytes={len(RC_TEXT)}")
stamp(i_rc, LABEL_RC); stamp(i_bin, LABEL_BIN); stamp(i_tok, LABEL_RC); stamp(i_su, LABEL_SU); stamp(i_pol, LABEL_RC); stamp(i_dir, LABEL_RC)
open(OUT,"wb").write(img)
# --- gate: policy bytes inside the built image must hash to the Stage A.12 file
dumped = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a28/policy-from-image.bin")
subprocess.run(["debugfs","-R",f"dump /etc/selinux/precompiled_sepolicy {dumped}",str(OUT)], capture_output=True, text=True)
got_pol = hashlib.sha256(dumped.read_bytes()).hexdigest()
assert got_pol == POLICY_SHA, f"policy in image mismatch: {got_pol}"
print(f"policy in image OK: {dumped.stat().st_size} bytes sha256 {got_pol}")
chk = subprocess.run(["python3","/home/hatch/workspace/.scratch/a16diag/avtab_check.py",str(dumped)], capture_output=True, text=True)
assert "no duplicate avtab keys" in chk.stdout, chk.stdout[-500:]
print("avtab_check on policy from image: no duplicate avtab keys")
dumped_bin = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a28/daemon-from-image.bin")
subprocess.run(["debugfs","-R",f"dump /bin/sovereignd {dumped_bin}",str(OUT)], capture_output=True, text=True)
got_bin = hashlib.sha256(dumped_bin.read_bytes()).hexdigest()
assert got_bin == DAEMON_SHA, f"daemon in image mismatch: {got_bin}"
print(f"daemon in image OK: {dumped_bin.stat().st_size} bytes sha256 {got_bin}")
r = subprocess.run(["e2fsck","-fn",str(OUT)], capture_output=True, text=True)
ok = (r.returncode == 0)
print("e2fsck exit:", r.returncode, "| clean" if ok else "| PROBLEM")
assert ok
built = open(OUT,"rb").read()
h = hashlib.sha256(built).hexdigest()
print("attempt28 vendor:", len(built), "bytes  sha256", h)
# --- binary patch vs stock: 4096-block diff, runs coalesced (family format)
stock = open(STOCK,"rb").read()
assert len(stock) == len(built)
BS = 4096
runs = []
run_start = None
for off in range(0, len(stock), BS):
    diff = stock[off:off+BS] != built[off:off+BS]
    if diff and run_start is None:
        run_start = off
    elif not diff and run_start is not None:
        runs.append((run_start, off - run_start)); run_start = None
if run_start is not None:
    runs.append((run_start, len(stock) - run_start))
out = bytearray(struct.pack("<I", len(runs)))
for off, ln in runs:
    out += struct.pack("<QI", off, ln); out += built[off:off+ln]
PATCH_OUT.write_bytes(bytes(out))
ph = hashlib.sha256(bytes(out)).hexdigest()
nblocks = sum(ln // BS for _, ln in runs)
print(f"patch: {len(out)} bytes  sha256 {ph}  runs={len(runs)} blocks={nblocks}")
# --- self-verify: apply the patch to pristine stock, compare hashes
img2 = bytearray(stock)
pos = 4
count, = struct.unpack_from("<I", out, 0)
for _ in range(count):
    off, ln = struct.unpack_from("<QI", out, pos); pos += 12
    img2[off:off+ln] = out[pos:pos+ln]; pos += ln
h2 = hashlib.sha256(bytes(img2)).hexdigest()
print("patch re-apply sha256:", h2, "| matches built image:", h2 == h)
assert h2 == h
