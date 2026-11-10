#!/usr/bin/env python3
"""Attempt 19: Stage A.3 policy - exactly ONE change vs 18, the
policy bytes. Attempt 18 BOOTED, the A.2 self-socket grant
carried sovereignd past socket creation, and the Leg A shim
install finally ran - but su still did not answer: the daemon
died where it spawns the command child. Bugreport-a18's ONLY
sovereignd process-class denials were `denied { fork }` (x158)
and `denied { signal }` (x316), both scontext=tcontext=
sovereignd - no denial of any other class has ever been
observed for sovereignd in any bugreport (a15/a17/a18). A
first attempt-19 draft mirrored vold's ENTIRE self-rule
closure (14 entries incl. vold's full capability set, a
lockdown grant, uevent-netlink and keyring classes) and was
stopped at its sanity gate as far beyond the evidence; this
build is the evidence-led rescope. Stage A.3 is Stage A.2 plus
exactly one avtab entry:
allow sovereignd sovereignd:process
{ fork sigchld sigstop signull getsched setsched getsession
getpgid setpgid getcap setcap getattr setexec setfscreate
setrlimit signal sigkill }
(vold's measured (vold, vold, process) self set - stock datum
0x00277F35 - PLUS signal, the observed denial, PLUS sigkill,
a disclosed judgment addition since the daemon's core job
includes killing its own session children; composed against
this file's class table, datum 0x00277F7D) - a NEW key (the
only sovereignd self entry in A.2 is the unix_stream_socket
one), inserted through policypatch's merge path; avtab nel
62389 (A.2's 62388 + 1), zero duplicate keys under the crate's
raw-bytes gate and the independent bench parser. Everything
else is attempt 18 unchanged: the /etc/sovereign dir stamp,
daemon v0.5.2, su shim and token identical, rc identical to
18 except the attempt-number header. Emits the family-format
binary patch vs stock (u32 count; per run: u64 offset, u32
len, bytes; diff at 4096-block granularity, consecutive
differing blocks coalesced) and self-verifies the patch by
re-applying it to pristine stock in memory."""

import struct, subprocess, shutil, hashlib, pathlib
WS = pathlib.Path("/home/hatch/workspace/sovereign")
STOCK = WS/"recon/2026-10-24/images/vendor.img"
OUT = WS/"test-images/sovereign_attempt19_vendor.img"
PATCH_OUT = WS/"test-images/attempt19-vendor.patch"
DAEMON = WS/"daemon/sovereignd-aarch64-musl-v0.5.2"
SU = WS/"sushim/target/aarch64-unknown-linux-musl/release/su"
POLICY = WS/"policypatch/out/precompiled_sepolicy.stageA3"
DAEMON_SHA = "d6fe52b9816cb2b92ae11b0b095d22752554588aa9bc3eb3a03a77881fca71ab"
SU_SHA = "663a504976d25fca3b7bb6cebb18ba814c9634e54666654f8a493379a81461c3"
POLICY_SHA = "eba1771bd3466a8542410046530ebcb97b90a552af7378b45a788ae6bac7558d"
for p, want in ((DAEMON, DAEMON_SHA), (SU, SU_SHA), (POLICY, POLICY_SHA)):
    got = hashlib.sha256(p.read_bytes()).hexdigest()
    assert got == want, f"payload hash mismatch {p}: {got}"
    print(f"payload OK: {p.name} {p.stat().st_size} bytes sha256 {got}")
LABEL_RC = b"u:object_r:vendor_configs_file:s0"; LABEL_BIN = b"u:object_r:sovereignd_exec:s0"
LABEL_SU = b"u:object_r:vendor_file:s0"
RC_TEXT = """# Sovereign Phase 3 - attempt 19 (Track V: vendor partition seat)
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
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a19").mkdir(exist_ok=True)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a19/sovereign.rc").write_text(RC_TEXT)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a19/token").write_text(TOKEN_HEX + "\n")
shutil.copyfile(STOCK, OUT)
dbg = (
 "write /home/hatch/workspace/sovereign/.scratch-a19/sovereign.rc /etc/init/sovereign.rc\n"
 f"write {DAEMON} /bin/sovereignd\n"
 f"write {SU} /bin/su\n"
 "mkdir /etc/sovereign\n"
 "write /home/hatch/workspace/sovereign/.scratch-a19/token /etc/sovereign/token\n"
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
# --- gate: policy bytes inside the built image must hash to the Stage A.3 file
dumped = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a19/policy-from-image.bin")
subprocess.run(["debugfs","-R",f"dump /etc/selinux/precompiled_sepolicy {dumped}",str(OUT)], capture_output=True, text=True)
got_pol = hashlib.sha256(dumped.read_bytes()).hexdigest()
assert got_pol == POLICY_SHA, f"policy in image mismatch: {got_pol}"
print(f"policy in image OK: {dumped.stat().st_size} bytes sha256 {got_pol}")
r = subprocess.run(["e2fsck","-fn",str(OUT)], capture_output=True, text=True)
ok = (r.returncode == 0)
print("e2fsck exit:", r.returncode, "| clean" if ok else "| PROBLEM")
assert ok
built = open(OUT,"rb").read()
h = hashlib.sha256(built).hexdigest()
print("attempt19 vendor:", len(built), "bytes  sha256", h)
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
