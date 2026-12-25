"""Windows end-to-end smoke test. Copies artifacts into a disposable Chinese/space path.
Run after mvn package: python scripts/test-demo.py
Only starts/stops processes owned by its copied launcher; leaves evidence in the printed directory.
"""
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parent.parent
WORK = Path(tempfile.mkdtemp(prefix="Ripple 演示 smoke "))
shutil.copytree(ROOT, WORK, dirs_exist_ok=True,
                ignore=shutil.ignore_patterns(".git", ".ripple-demo", "target", "__pycache__"))
for role in ("server", "client"):
    target = WORK / f"ripple-{role}/target"
    target.mkdir()
    shutil.copy2(ROOT / f"ripple-{role}/target/ripple-{role}-publish.tar.gz", target)
held = []
for _ in range(4):
    s = socket.socket(); s.bind(("127.0.0.1", 0)); held.append(s)
ports = [s.getsockname()[1] for s in held]
for s in held:
    s.close()
BASE = {"server": f"http://127.0.0.1:{ports[2]}", "client": f"http://127.0.0.1:{ports[3]}"}
results = []

def run(action="start", expected=0, extra=()):
    args = ["cmd.exe", "/c", str(WORK / "start-demo.cmd"), action, "-NoBrowser"]
    for name, port in zip(("ServerApiPort", "ClientApiPort", "ServerUiPort", "ClientUiPort"), ports):
        args += [f"-{name}", str(port)]
    args += list(extra)
    # Windows PowerShell 5 children can inherit capture pipes. Use a file so a
    # detached Java process cannot keep communicate() waiting for pipe EOF.
    log = WORK / "launcher-test.log"
    with log.open("ab") as f:
        f.write(f"\n{action}:\n".encode())
        p = subprocess.run(args, cwd=os.environ["TEMP"], stdout=f, stderr=subprocess.STDOUT, timeout=120)
    assert p.returncode == expected, (p.returncode, log.read_text(errors="replace")[-5000:])
    return p

def request(role, path="/Runtime", data=None, expected=200):
    payload = urllib.parse.urlencode(data).encode() if data is not None else None
    try:
        with urllib.request.urlopen(BASE[role] + path, payload, timeout=10) as r:
            code, html = r.status, r.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        code, html = e.code, e.read().decode("utf-8")
    assert code == expected, (code, html[:500])
    return html

def form(role):
    html = request(role)
    return {key: re.search(r"name='" + key + r"' value='([^']+)'", html).group(1) for key in ("token", "revision")}

def wait_contains(role, text):
    until = time.monotonic() + 15
    while time.monotonic() < until:
        if text in request(role, "/Config/Get"):
            return
        time.sleep(.25)
    raise AssertionError(f"{role} did not receive {text}")

def check_rw(tag):
    request("client", "/Subscription/Add", {"applicationName": "课堂", "key": tag})
    time.sleep(.4)
    request("client", "/Config/Modify", {"applicationName": "课堂", "key": tag, "value": "client-write-" + tag})
    wait_contains("server", "client-write-" + tag)
    wait_contains("client", "client-write-" + tag)
    assert "课堂" in request("server", "/Config/Get")
    assert "课堂" in request("client", "/Config/Get")
    request("server", "/Config/Modify", {"applicationName": "课堂", "key": tag, "value": "server-write-" + tag})
    wait_contains("client", "server-write-" + tag)
    assert "data-key=" in request("client", "/Config/Modify")
    results.append(f"PASS {tag}: client -> server and server -> subscribed client, existing key picker")

try:
    run()
    state = json.loads((WORK / ".ripple-demo/processes.json").read_text(encoding="utf-8-sig"))
    for role in BASE:
        assert "运行配置选择" in request(role)
        assert "运行配置" in request(role, "/")
    rebound = urllib.request.Request(BASE["server"] + "/Runtime", headers={"Host": "attacker.invalid"})
    try:
        urllib.request.urlopen(rebound, timeout=10)
        raise AssertionError("Untrusted Host accepted")
    except urllib.error.HTTPError as e:
        assert e.code == 403
    results.append("PASS two valid Jetty pages, home navigation, script path with spaces and Chinese")
    run()
    assert state == json.loads((WORK / ".ripple-demo/processes.json").read_text(encoding="utf-8-sig"))
    results.append("PASS repeated start preserves exactly two process identities")
    check_rw("legacy")
    request("server", data={"token": "wrong"}, expected=403)
    for change in ({"ripple.sync.mode": "evil"}, {"ripple.wire.frameCompression": "true"},
                   {"demo.server.backend": "pm"}, {"storageLocation": "C:/escape"}):
        request("server", data={**form("server"), **change}, expected=400)
    request("client", data={**form("client"), "ripple.sync.mode": "batch"}, expected=400)
    results.append("PASS CSRF token, enums, compression dependency, PM dependency, role and path allowlists")
    stale = form("client")
    request("server", data={**form("server"), "demo.server.backend": "dir", "ripple.wire.packedFrame": "true",
                            "ripple.wire.frameCompression": "true", "ripple.wire.compact": "true",
                            "ripple.sync.mode": "batch", "ripple.delivery.mode": "ordered"})
    request("client", data={**stale, "demo.client.backend": "memory"}, expected=400)
    request("client", data={**form("client"), "demo.client.backend": "memory"})
    assert "待重启" in request("server") and "待重启" in request("client")
    results.append("PASS shared settings persistence, stale form protection, pending restart status")
    run("restart")
    for role in BASE:
        html = request(role)
        assert "待重启</td>" not in html
        assert "<td>true</td>" in html
    assert "<td>dir</td>" in request("server")
    assert "<td>memory</td>" in request("client")
    assert "<td>ordered</td>" in request("server") and "<td>batch</td>" in request("server")
    check_rw("packed-compact-compressed")
    request("server", data={**form("server"), "ripple.delivery.mode": "key-ordered"})
    run("restart")
    assert "<td>key-ordered</td>" in request("server")
    check_rw("key-ordered")
    results.append("PASS real startup reload: dir/memory, packed/compression/compact, batch, ordered and key-ordered")
    # Simulate PID reuse without ever targeting a different process: fake the stored token.
    sf = WORK / ".ripple-demo/processes.json"
    original = sf.read_bytes()
    state = json.loads(original.decode("utf-8-sig")); state[0]["token"] = "not-the-owner"
    sf.write_text(json.dumps(state), encoding="utf-8")
    run("stop", expected=1)
    request("server")  # Refusal left the owned service alive.
    sf.write_bytes(original)
    results.append("PASS mismatched process ownership refuses stop")
    run("stop")
    assert json.loads(sf.read_text(encoding="utf-8-sig")) == []
    occupied = socket.socket(); occupied.bind(("0.0.0.0", ports[0])); occupied.listen()
    try:
        run(expected=1)
    finally:
        occupied.close()
    assert json.loads(sf.read_text(encoding="utf-8-sig")) == []
    results.append("PASS stop releases ports; occupied port fails before spawning; no leftover demo processes")
    source = WORK / "ripple-common/src/main/java/ripple/common/config/DemoSettings.java"
    stamp = source.stat()
    os.utime(source, (time.time() + 120, time.time() + 120))
    try:
        run(expected=1, extra=("-Maven", str(WORK / "missing-maven.cmd")))
    finally:
        os.utime(source, ns=(stamp.st_atime_ns, stamp.st_mtime_ns))
    results.append("PASS stale source triggers build requirement instead of launching old artifacts")
    # Missing release artifact requires a rebuild. An explicit missing Maven
    # location must fail clearly instead of running a stale or partial package.
    archive = WORK / "ripple-client/target/ripple-client-publish.tar.gz"
    archive.rename(archive.with_suffix(".saved"))
    run(expected=1, extra=("-Maven", str(WORK / "missing-maven.cmd")))
    assert json.loads(sf.read_text(encoding="utf-8-sig")) == []
    results.append("PASS missing artifact and missing Maven produce a clear failure before starting")
finally:
    run("stop")
    (WORK / "smoke-results.txt").write_text("\n".join(results), encoding="utf-8")
    print("\n".join(results))
    print("Evidence directory:", WORK)
