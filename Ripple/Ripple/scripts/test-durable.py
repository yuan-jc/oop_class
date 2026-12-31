"""Loopback-only delivery test. Run after mvn package with Python 3.12+ and Java 21."""
import asyncio as aio
from contextlib import closing
from pathlib import Path
import os
import socket
import sqlite3
import struct
import subprocess
import tarfile
import tempfile
import time
import uuid
import sys

PACKED = "--packed" in sys.argv

ROOT = Path(__file__).resolve().parents[1]
RUN = Path(tempfile.mkdtemp(prefix="ripple-durable-"))
HOST = "127.0.0.1"
procs = {}
start = time.monotonic()


def log(msg):
    line = f"{time.monotonic()-start:.2f}s {msg}"
    print(line, flush=True)
    with (RUN/"events.txt").open("a", encoding="utf8") as out:
        print(line, file=out)


def free():
    with socket.socket() as s:
        s.bind((HOST, 0))
        return s.getsockname()[1]


def field(data):
    return struct.pack(">I", len(data)) + data


def wire(body):
    if PACKED:
        return struct.pack(">I", (body[0] << 20) + len(body) - 1) + body[1:]
    return field(body)


async def frame(r):
    header = await r.readexactly(4)
    raw = int.from_bytes(header, "big")
    n = raw & 0xfffff if PACKED else raw
    if not 0 < n <= 1048576:
        raise ValueError(n)
    content = await r.readexactly(n)
    body = bytes([(raw >> 20) & 31]) + content if PACKED else content
    return body, header + content, bool(raw & (1 << 25))


def query(who, sql, args=()):
    with closing(sqlite3.connect((RUN/f"{who}.sqlite").as_uri()+"?mode=ro", uri=True)) as db:
        return db.execute(sql, args).fetchall()


def audit(who):
    # Isolated test databases only. Count physical INSERTs even after history recycling.
    with closing(sqlite3.connect(RUN/f"{who}.sqlite", timeout=5)) as db, db:
        db.execute("create table inserted(mid text, v text)")
        db.execute("create trigger probe_log after insert on message begin "
                   "insert into inserted values(NEW.uuid, NEW.new_value); end")


def pending(who):
    return query(who, "select count(*) from delivery_outbox")[0][0]


def records(who):
    return query(who, "select mid,v from inserted order by mid")


async def wait(condition, label, timeout=30):
    end = time.monotonic() + timeout
    while not condition():
        for name, p in procs.items():
            if p.poll() is not None:
                raise RuntimeError(f"{name} exited, inspect {RUN}")
        if time.monotonic() > end:
            raise TimeoutError(label)
        await aio.sleep(.05)


class Link:
    def __init__(self, name, target):
        self.name = name
        self.target = target
        self.port = free()
        self.fault = None
        self.count = self.compressed = self.batches = 0
        self.live = set()
        self.server = None

    async def enable(self):
        self.server = await aio.start_server(self.accept, HOST, self.port)

    async def disable(self):
        if self.server:
            self.server.close()
        for s in list(self.live):
            s.close()
        if self.server:
            await aio.wait_for(self.server.wait_closed(), 4)
            self.server = None

    async def accept(self, r, w):
        self.live.add(w)
        up = None
        jobs = []
        try:
            back, up = await aio.open_connection(HOST, self.target)
            jobs = [aio.create_task(self.pipe(r, up, True)), aio.create_task(self.pipe(back, w, False))]
            done, _ = await aio.wait(jobs, return_when=aio.FIRST_COMPLETED)
            for job in done:
                job.result()
        except (OSError, aio.IncompleteReadError):
            pass
        finally:
            for job in jobs:
                job.cancel()
            await aio.gather(*jobs, return_exceptions=True)
            w.close()
            self.live.discard(w)
            if up:
                up.close()

    async def pipe(self, r, w, forward):
        while True:
            body, data, compressed = await frame(r)
            if forward and compressed:
                self.compressed += 1
            if forward and body[0] == 24:
                self.batches += 1
                if self.fault == "batch":
                    self.fault = None
                    w.write(data[:len(data)//2])
                    await w.drain()
                    log(f"cut batch of {body[1]} entries at {len(data)//2}/{len(data)} bytes")
                    return
            if forward and body[0] in (4, 10):
                self.count += 1
                if self.fault == "cut":
                    self.fault = None
                    w.write(data[:len(data)//2])
                    await w.drain()
                    log(f"{self.name} cut {len(data)//2}/{len(data)} bytes")
                    return
            if not forward and body[0] in (5, 11) and self.fault == "ack":
                self.fault = None
                log(f"{self.name} dropped response type={body[0]}")
                continue
            w.write(data)
            await w.drain()


def launch(name, args):
    module = "client" if name == "C" else "server"
    lib = RUN/module
    cp = os.pathsep.join(map(str, (lib/f"ripple-{module}.jar", lib/"lib"/"*",
                                   ROOT/"ripple-client/target/test-classes")))
    flags = ["-Dripple.wire.packedFrame=true", "-Dripple.wire.compact=true",
             "-Dripple.wire.frameCompression=true", "-Dripple.sync.mode=batch"] if PACKED else []
    cmd = ["java", *flags, "-cp", cp, "-Dio.netty.eventLoopThreads=2", "-Daddress="+HOST,
           "-Dripple.delivery.durable=true", "-Dripple.storage.backend=sqlite",
           "-Dripple.demo.enabled=true", "-DuiPort=0", f"-DstorageLocation={name}.sqlite"] + args
    with (RUN/f"{name}.log").open("wb") as out:
        procs[name] = subprocess.Popen(cmd, cwd=RUN, stdin=subprocess.PIPE,
                                      stdout=out, stderr=subprocess.STDOUT,
                                      creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))


def stop(name):
    process = procs.pop(name)
    process.kill()
    process.wait(timeout=10)
    process.stdin.close()


async def subscribe(port, callback):
    r, w = await aio.open_connection(HOST, port)
    token = uuid.uuid4().bytes if PACKED else field(str(uuid.uuid4()).encode())
    body = bytes([12]) + token + field(b"demo") + field(b"theme") + field(HOST.encode())
    w.write(wire(body + struct.pack(">I", callback)))
    await w.drain()
    assert (await aio.wait_for(frame(r), 4))[0] == bytes([13]) + token + b"\x01"
    w.close()


async def main():
    if not __debug__:
        raise RuntimeError("Run without -O to enable assertions")
    log(f"RUN={RUN} packed={PACKED}")
    for m in ("server", "client"):
        with tarfile.open(ROOT/f"ripple-{m}/target/ripple-{m}-publish.tar.gz") as archive:
            archive.extractall(RUN/m, filter="data")
    a, b, c = free(), free(), free()
    pub, peer, sub = Link("PUT", a), Link("peer", b), Link("subscriber", c)
    links = [pub, peer, sub]

    def server(name):
        ident, port, target = (1, a, peer.port) if name == "A" else (2, b, b)
        launch(name, [f"-Dripple.sync.batchPeers={HOST}:{target}", f"-Did={ident}", f"-DapiPort={port}", "-Dprotocol=star",
                      f"-Dnodes=1:{HOST}:{a},2:{HOST}:{target}", "ripple.server.Main"])

    def ready(name):
        text = (RUN/f"{name}.log").read_text(encoding="utf8", errors="replace")
        return ("PROBE READY" if name == "C" else "Ripple Server started") in text

    values = set()

    def send(value):
        values.add(value)
        procs["C"].stdin.write((value+"\n").encode())
        procs["C"].stdin.flush()

    expected = set()

    def seen(who):
        return set(query(who, "select mid from delivery_seen"))

    async def check(n):
        await wait(lambda: len(seen("A")) == n and not pending("C") and not pending("A")
                   and seen("A") == seen("B") == seen("C"), f"drain {n}")
        for name in "ABC":
            assert len(records(name)) == n
            assert (set(records(name)) - expected) == (set(records("A")) - expected)
        expected.update(records("A"))
        assert len(expected) == n and {val for mid, val in expected} == values
        log(f"PASS cumulative={n} same UUID + value on A/B/C, pending=0")

    try:
        for link in links:
            await link.enable()
        server("B")
        server("A")
        launch("C", ["ripple.client.DurableProbe", str(pub.port), str(c)])
        await wait(lambda: all(ready(x) for x in "ABC"), "startup")
        for name in "ABC":
            audit(name)
        await subscribe(a, sub.port)
        send("control")
        await check(1)
        for i, link in enumerate(links, 2):
            before = link.count
            link.fault = "cut"
            send(f"cut-{link.name}")
            await wait(lambda: link.fault is None, "cut")
            await check(i)
            assert link.count >= before+2
        for link in links:
            link.fault = "ack"
        send("lost-all-responses")
        await wait(lambda: all(l.fault is None for l in links), "lost responses")
        await check(5)
        await sub.disable()
        send("offline")
        await wait(lambda: len(seen("B")) == 6 and pending("A") == 1 and not pending("C"), "offline")
        assert len(seen("C")) == 5
        log("subscriber offline, A pending=1; killing A and reopening its database")
        stop("A")
        server("A")
        await wait(lambda: ready("A"), "reopen")
        await sub.enable()
        await check(6)
        send("after-restart")
        await check(7)
        await pub.disable()
        send("offline-publisher")
        await wait(lambda: pending("C") == 1, "publisher durable")
        stop("C")
        launch("C", ["ripple.client.DurableProbe", str(pub.port), str(c)])
        await wait(lambda: ready("C"), "client restart")
        await pub.enable()
        await check(8)
        log("PASS publisher restart, server restart, subscription restoration and ACK loss")
        if PACKED:
            send("x" * 1024)
            await check(9)
            assert sub.compressed and peer.compressed
            log(f"compressed peer={peer.compressed} subscriber={sub.compressed}")
            peer.fault = "batch"
            for i in range(16):
                send("burst-" + str(i))
            await wait(lambda: peer.fault is None, "truncated batch")
            await wait(lambda: len(seen("C")) == 25 and not pending("A") and not pending("C")
                       and seen("A") == seen("B") == seen("C"), "burst recovery")
            await check(25)
            log(f"PASS 25 unique IDs at A/B/C, batch frames={peer.batches}, pending=0")
    finally:
        for link in links:
            await link.disable()
        for name in list(procs):
            stop(name)


if __name__ == "__main__":
    aio.run(main())
