"""Attempt 32: Stage A.15 policy (A.14 + { map }
merged into the appdomain shim rule), daemon v0.5.4
and everything else from attempt 31 UNCHANGED.
Attempt 31 BOOTED on Stage A.14 and its su verdict
passed (uid=0, context sovereignd) - Sovereign's own
root was never in question. But the A.14 ACCEPTANCE
test, the beta root probe re-run, still failed -
with a NEW failure mode: error=13 is gone (the
A.14 { read open } grant works; the app spawn now
reaches execve), but the probe recorded exit 139
with empty output: the shim dies with SIGSEGV
before running a single instruction. The
attempt-31 bugreport census (bugreport-a31) names
the cause: the ONLY denial touching the shim
(ino 3189, scontext untrusted_app, timed at the
probe's run) is { map } on /vendor/bin/su. The
shim is a static ET_EXEC (non-PIE) musl ELF, so
the kernel loads it by mmap'ing its segments
directly from the file - and SELinux's map
permission gates exactly that file-backed
executable mapping. With execute but no map,
execve starts and the load dies EACCES before
the entry point: no userspace, no output, no
tombstone. Shell spawns never saw it because the
shell domain already holds map on the file.
Stage A.15 widens that ONE datum by exactly
{ map }: a merge into the same avtab entry
(policypatch verifies it against stock with
checks (a)-(f) plus (i), confinement vs A.14 =
that datum and nothing else; avtab stays 62,400,
the file stays A.14-sized, and the shipped A.14
file still regenerates byte-identical,
088f852b...). The daemon stays v0.5.4, the shim
binary is unchanged and keeps its
sovereignd_shim_exec label, and so do the
/etc/sovereign dir stamp and the token; rc
identical to 31 except the attempt-number header.
Emits the family-format binary patch vs stock (u32
count; per run: u64 offset, u32 len, bytes; diff at
4096-block granularity, consecutive differing blocks
coalesced) and self-verifies the patch by
re-applying it to pristine stock in memory."""


import struct, subprocess, shutil, hashlib, pathlib
WS = pathlib.Path("/home/hatch/workspace/sovereign")
STOCK = WS/"recon/2026-10-24/images/vendor.img"
OUT = WS/"test-images/sovereign_attempt32_vendor.img"
PATCH_OUT = WS/"test-images/attempt32-vendor.patch"
DAEMON = WS/"daemon/sovereignd-aarch64-musl-v0.5.4"
SU = WS/"sushim/target/aarch64-unknown-linux-musl/release/su"
POLICY = WS/"policypatch/out/precompiled_sepolicy.stageA15"
DAEMON_SHA = "284296b5f6456790f8e9e477c4c9b65556e50084de0f7064be095cc9c86f83c3"
SU_SHA = "9590759a7cf357251fc36823daab8ac4553aadf1404515668a5f96219c635ffe"
POLICY_SHA = "9fcc2a95002086dea6d2a6d197b8c2d90647ca1745ce1463947dad606a979a76"
for p, want in ((DAEMON, DAEMON_SHA), (SU, SU_SHA), (POLICY, POLICY_SHA)):
    got = hashlib.sha256(p.read_bytes()).hexdigest()
    assert got == want, f"payload hash mismatch {p}: {got}"
    print(f"payload OK: {p.name} {p.stat().st_size} bytes sha256 {got}")
LABEL_RC = b"u:object_r:vendor_configs_file:s0"; LABEL_BIN = b"u:object_r:sovereignd_exec:s0"
LABEL_SU = b"u:object_r:sovereignd_shim_exec:s0"
RC_TEXT = """# Sovereign Phase 3 - attempt 32 (Track V: vendor partition seat)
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
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a32").mkdir(exist_ok=True)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a32/sovereign.rc").write_text(RC_TEXT)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a32/token").write_text(TOKEN_HEX + "\n")
shutil.copyfile(STOCK, OUT)
dbg = (
 "write /home/hatch/workspace/sovereign/.scratch-a32/sovereign.rc /etc/init/sovereign.rc\n"
 f"write {DAEMON} /bin/sovereignd\n"
 f"write {SU} /bin/su\n"
 "mkdir /etc/sovereign\n"
 "write /home/hatch/workspace/sovereign/.scratch-a32/token /etc/sovereign/token\n"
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
# --- gate: policy bytes inside the built image must hash to the Stage A.15 file
dumped = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a32/policy-from-image.bin")
subprocess.run(["debugfs","-R",f"dump /etc/selinux/precompiled_sepolicy {dumped}",str(OUT)], capture_output=True, text=True)
got_pol = hashlib.sha256(dumped.read_bytes()).hexdigest()
assert got_pol == POLICY_SHA, f"policy in image mismatch: {got_pol}"
print(f"policy in image OK: {dumped.stat().st_size} bytes sha256 {got_pol}")
chk = subprocess.run(["python3","/home/hatch/workspace/.scratch/a16diag/avtab_check.py",str(dumped)], capture_output=True, text=True)
assert "no duplicate avtab keys" in chk.stdout, chk.stdout[-500:]
print("avtab_check on policy from image: no duplicate avtab keys")
dumped_bin = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a32/daemon-from-image.bin")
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
print("attempt32 vendor:", len(built), "bytes  sha256", h)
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
