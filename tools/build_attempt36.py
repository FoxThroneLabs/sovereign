"""Attempt 36: Stage A.18 policy on the attempt-35
image; the daemon (v0.6.1), the shim, the token
and everything else are UNCHANGED from attempt 35
(the running build: Green Terminal shipped,
Grants acceptance passed, Home reads SOVEREINED).
Attempt 36 changes exactly one payload: the
SELinux policy.

Stage A.18 is two rules - the grant-prompt wake's
exec chain, named verbatim by sovereignd v0.6.1's
captured logging on the attempt-35 phone
(2026-10-29 01:11 EDT): a probe grant parked
cleanly, then "grant wake: id=1 am spawn failed:
Permission denied (os error 13)", and the request
rode out its 60 s to the honest timeout-deny.
The spawn dies at bprm: /system/bin/am is a
script typed system_file (plat catch-all) and
sovereignd holds NO system_file:file rule at all
(query-pinned against the shipped A.17 policy);
app_process64 (zygote_exec), which the script
execs next, is likewise rule-less - while the
middle link, the /system/bin/sh interpreter
(shell_exec), already carries a sovereignd-keyed
full exec set, proven by every daemon exec that
runs sh. A.18 adds exactly the two missing file
halves: allow sovereignd system_file:file
{ getattr read open execute execute_no_trans }
(the script: bprm's execute checks plus the
interpreter's read; no map - a script is read,
never mapped) and allow sovereignd
zygote_exec:file { getattr read open execute
execute_no_trans map } (app_process64, in the
shim's proven A.13+A.14+A.15 exec-bundle shape).
Avtab 62,401 -> 62,403, policy +24 bytes.
Nothing else in the policy moves: policypatch
check (k) pins A.18 == A.17 plus exactly those
two inserted entries, the A.17 regeneration
through the same code still reproduces the
shipped e5ed907d... byte-for-byte, and the full
48-test suite passes. What app_process does
after it loads is deliberately NOT granted here:
if the binder call into system_server is
refused, v0.6.1's captured stdout/stderr says
so on the next park and names the next stage.

Payload hashes are COMPUTED from the files at
build time and asserted against the pinned
ground truth for all three payloads (the Stage
A.18 policy, the v0.6.1 daemon, the shim) -
never hand-typed into the image. Emits the
family-format binary patch vs stock (u32
count; per run: u64 offset, u32 len, bytes;
diff at 4096-block granularity, consecutive
differing blocks coalesced) and self-verifies
the patch by re-applying it to pristine stock
in memory."""


import struct, subprocess, shutil, hashlib, pathlib
WS = pathlib.Path("/home/hatch/workspace/sovereign")
STOCK = WS/"recon/2026-10-24/images/vendor.img"
OUT = WS/"test-images/sovereign_attempt36_vendor.img"
PATCH_OUT = WS/"test-images/attempt36-vendor.patch"
DAEMON = WS/"daemon/sovereignd-aarch64-musl-v0.6.1"
SU = WS/"sushim/target/aarch64-unknown-linux-musl/release/su"
POLICY = WS/"policypatch/out/precompiled_sepolicy.stageA18"
# Ground truth for the three payloads: the Stage A.18 policy
# (this attempt's one change), the v0.6.1 daemon and the
# v0.5.4-era shim (both byte-identical to attempt 35's).
# The build computes the real hashes from the files and
# refuses to proceed if any of them drifted.
POLICY_SHA_PINNED = "f6d43a7cb693b2e8c4d2e5d51e4b397343cd64639e9d5cb99208b2cd959519df"
DAEMON_SHA_PINNED = "ae0fb457cc7daa0d898a7bb3e798c383b06234f7ca4f5c43134dad743dfe2400"
SU_SHA_PINNED = "9590759a7cf357251fc36823daab8ac4553aadf1404515668a5f96219c635ffe"
DAEMON_SHA = hashlib.sha256(DAEMON.read_bytes()).hexdigest()
SU_SHA = hashlib.sha256(SU.read_bytes()).hexdigest()
POLICY_SHA = hashlib.sha256(POLICY.read_bytes()).hexdigest()
assert POLICY_SHA == POLICY_SHA_PINNED, f"policy payload drifted: {POLICY_SHA}"
assert DAEMON_SHA == DAEMON_SHA_PINNED, f"daemon payload drifted: {DAEMON_SHA}"
assert SU_SHA == SU_SHA_PINNED, f"su payload drifted: {SU_SHA}"
for p, got in ((DAEMON, DAEMON_SHA), (SU, SU_SHA), (POLICY, POLICY_SHA)):
    print(f"payload OK: {p.name} {p.stat().st_size} bytes sha256 {got}")
LABEL_RC = b"u:object_r:vendor_configs_file:s0"; LABEL_BIN = b"u:object_r:sovereignd_exec:s0"
LABEL_SU = b"u:object_r:sovereignd_shim_exec:s0"
RC_TEXT = """# Sovereign Phase 3 - attempt 36 (Track V: vendor partition seat)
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
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a36").mkdir(exist_ok=True)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a36/sovereign.rc").write_text(RC_TEXT)
pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a36/token").write_text(TOKEN_HEX + "\n")
shutil.copyfile(STOCK, OUT)
dbg = (
 "write /home/hatch/workspace/sovereign/.scratch-a36/sovereign.rc /etc/init/sovereign.rc\n"
 f"write {DAEMON} /bin/sovereignd\n"
 f"write {SU} /bin/su\n"
 "mkdir /etc/sovereign\n"
 "write /home/hatch/workspace/sovereign/.scratch-a36/token /etc/sovereign/token\n"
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
# --- gate: policy bytes inside the built image must hash to the Stage A.18 file
dumped = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a36/policy-from-image.bin")
subprocess.run(["debugfs","-R",f"dump /etc/selinux/precompiled_sepolicy {dumped}",str(OUT)], capture_output=True, text=True)
got_pol = hashlib.sha256(dumped.read_bytes()).hexdigest()
assert got_pol == POLICY_SHA, f"policy in image mismatch: {got_pol}"
print(f"policy in image OK: {dumped.stat().st_size} bytes sha256 {got_pol}")
chk = subprocess.run(["python3","/home/hatch/workspace/.scratch/a16diag/avtab_check.py",str(dumped)], capture_output=True, text=True)
assert "no duplicate avtab keys" in chk.stdout, chk.stdout[-500:]
print("avtab_check on policy from image: no duplicate avtab keys")
dumped_bin = pathlib.Path("/home/hatch/workspace/sovereign/.scratch-a36/daemon-from-image.bin")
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
print("attempt36 vendor:", len(built), "bytes  sha256", h)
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
