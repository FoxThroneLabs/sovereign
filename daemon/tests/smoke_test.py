import hashlib, hmac, os, socket, struct, subprocess, sys, tempfile, time

DAEMON = os.environ.get("SOVEREIGND", os.path.join(os.path.dirname(__file__), "..", "target", "release", "sovereignd"))
state = tempfile.mkdtemp(prefix="sovtest-")
token = os.urandom(32)
token_file = os.path.join(state, "token")
with open(token_file, "w") as f:
    f.write(token.hex())
# boot-state's attempts= is rescue's counter (v0.9.0): with no
# post-fs-data hook, the daemon's own rescue check makes it 1.

proc = subprocess.Popen([DAEMON, "--socket", "sovereignd", "--token-file", token_file,
                         "--state-dir", state],
                        stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
sock_path = os.path.join(state, "sovereignd.sock")

def frame_send(s, payload: bytes):
    s.sendall(struct.pack(">I", len(payload)) + payload)

def frame_recv(s) -> bytes:
    hdr = b""
    while len(hdr) < 4:
        chunk = s.recv(4 - len(hdr))
        if not chunk:
            raise ConnectionError("eof on header")
        hdr += chunk
    (n,) = struct.unpack(">I", hdr)
    data = b""
    while len(data) < n:
        chunk = s.recv(n - len(data))
        if not chunk:
            raise ConnectionError("eof on body")
        data += chunk
    return data

def session(cmd: bytes, key: bytes) -> bytes:
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(5)
    s.connect(sock_path)
    nonce_msg = frame_recv(s).decode()
    assert nonce_msg.startswith("nonce "), nonce_msg
    nonce = bytes.fromhex(nonce_msg.split()[1])
    tag = hmac.new(key, nonce, hashlib.sha256).hexdigest()
    frame_send(s, f"auth {tag}".encode())
    frame_send(s, cmd)
    resp = frame_recv(s)
    s.close()
    return resp

try:
    for _ in range(50):
        if os.path.exists(sock_path):
            break
        time.sleep(0.1)
    assert os.path.exists(sock_path), "socket never appeared"
    mode = oct(os.stat(sock_path).st_mode & 0o777)
    print("socket mode:", mode)
    assert mode == "0o660", mode

    r = session(b"status", token)
    print("status ->", r.decode())
    import re
    cargo_toml = os.path.join(os.path.dirname(__file__), "..", "Cargo.toml")
    with open(cargo_toml) as f:
        expected_version = re.search(r'^version\s*=\s*"([^"]+)"', f.read(), re.M).group(1)
    assert r.startswith(("ok version=" + expected_version + " protocol=1 mode=full").encode()), r

    r = session(b"ping", token)
    print("ping ->", r.decode())
    assert r == b"ok pong"

    r = session(b"boot-state", token)
    print("boot-state ->", r.decode())
    assert r == b"ok attempts=1 degraded=false"

    r = session(b"rm -rf /", token)
    print("shell-attempt ->", r.decode())
    assert r == b"err unknown-command"

    # wrong token must fail: daemon answers err and hangs up, no command read
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(5)
    s.connect(sock_path)
    nonce_msg = frame_recv(s).decode()
    nonce = bytes.fromhex(nonce_msg.split()[1])
    bad_tag = hmac.new(os.urandom(32), nonce, hashlib.sha256).hexdigest()
    frame_send(s, f"auth {bad_tag}".encode())
    bad = frame_recv(s)
    s.close()
    print("wrong-token ->", bad.decode())
    assert bad == b"err auth-failed"

    r = session(b"get-log-tail 3", token)
    print("log-tail ->", r.decode()[:120], "...")
    assert r.startswith(b"ok ")

    r = session(b"shutdown", token)
    print("shutdown ->", r.decode())
    assert r == b"ok bye"
    rc = proc.wait(timeout=5)
    print("daemon exit code:", rc)
    assert rc == 0
    assert not os.path.exists(sock_path), "socket not cleaned up"
    print("SMOKE TEST: ALL PASS")
finally:
    if proc.poll() is None:
        proc.kill()
    print(open(os.path.join(state, "daemon.log")).read())
