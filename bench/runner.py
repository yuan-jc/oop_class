"""在独立网络命名空间中调用 Ripple 发行包，输出可复核的带宽实验。

拓扑（每个服务端独立 netns）：
  subscriber-ns -- veth -- br0 -- veth -- server-1-ns
  publisher-ns  -- veth -- br0 -- veth -- server-2-ns / server-3-ns ...
客户端（发布者和所有订阅者）固定连接 server-1；server-1 负责向 server-2..N 复制。
所有服务端共享同一个二层网桥网络；抓包点只统计每个端点一次，避免重复计数。
"""
import argparse
import csv
import json
import math
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tarfile
import tempfile
import time
import traceback
import uuid

from capture import analyze_pcap, window_totals
from metrics import parse_bandwidth, summarize, time_series, validate
from support import (ARMS, arm_spec, code_identity, content_integrity, dependency_identity,
                     drain_complete, file_sha256, packed_frames, server_log_sizes,
                     server_log_warnings, tool_identity, wire_options)
from topology import Topology

HERE = Path(__file__).resolve().parent


def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def read_events(root, live=True):
    events = []
    for path in root.glob("*.jsonl"):
        lines = path.read_text(encoding="utf-8").splitlines(keepends=True)
        for index, line in enumerate(lines):
            if live and index == len(lines) - 1 and not line.endswith("\n"):
                continue
            try:
                event = json.loads(line)
                if not {"event", "seq", "id", "time"}.issubset(event) or not math.isfinite(event["time"]):
                    raise ValueError("缺少事件字段或时间无效")
                events.append(event)
            except (json.JSONDecodeError, TypeError, ValueError) as failure:
                raise ValueError(f"事件文件损坏：{path.name} 第 {index + 1} 行：{failure}") from failure
    return events


def write_csv(path, rows, fields):
    with path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=fields, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


class Experiment:
    def __init__(self, args, root):
        self.args, self.root = args, root
        self.processes, self.captures, self.files = [], [], []
        self.runtime = tempfile.TemporaryDirectory(prefix="ripple-2-4-bench-")
        self.database_root = Path(self.runtime.name) / "databases"
        self.database_root.mkdir()
        # 驱动事件、就绪标记和控制文件写在 Linux 临时文件系统，避免 /mnt/f 的逐行写入
        # 拖慢发送调度；结束时再复制到结果目录。
        self.control = Path(self.runtime.name) / "control"
        self.control.mkdir()
        token = uuid.uuid4().hex[:8]
        self.token = token
        self.topology = Topology(token, args.servers)
        self.server_nodes = ",".join(
            f"{index}:{address}:{13000 + index}"
            for index, address in enumerate(self.topology.server_ip, start=1)
        )
        # 受控实验拓扑：客户端只连接 server-1，server-1 仍按完整节点表复制到其他服务端。
        self.client_nodes = f"1:{self.topology.server_ip[0]}:13001"
        self.app = "bench_" + token
        self.config = dict(vars(args), run_id=root.name, clock="同一 WSL 系统时钟，Java Instant.now()",
                           latency_boundary="客户端业务处理器返回后；包含存储处理时间",
                           bandwidth_scope="server-1 到订阅者的共享下行；客户端固定连接 server-1",
                           protocol="hashing", client_topology=("clients pinned to server-1; "
                                                                "server-1 replicates to other servers"),
                           capture_points=("subscriber veth (both directions), publisher veth (both directions), "
                                           "each server veth egress to other servers"))
        self.config = {key: str(value) if isinstance(value, Path) else value
                       for key, value in self.config.items()}
        self.config["database_runtime_directory"] = str(self.database_root)
        self.config["driver_control_directory"] = str(self.control)
        self.config["server_nodes"] = self.server_nodes
        self.config["client_nodes"] = self.client_nodes
        self.config["arm"] = args.wire_arm
        self.config["arm_title"] = arm_spec(args.wire_arm)["title"]
        self.config["wire_properties"] = [
            value[2:] for value in wire_options(args.wire_arm)
        ]
        self.config["batch_peers"] = self.batch_peers()
        self.config.update(code_identity(args.ripple_root))
        self.config.update(tool_identity(HERE))
        self.config["jar_sha256"] = {}
        self.config["dependency_sha256"] = {}
        self.config["database_storage"] = ("storage backend=" + args.storage_backend
                                           + "；运行时使用 Linux 临时目录，结束后复制到结果目录 databases/")
        self.config["offload"] = {}

    def batch_peers(self):
        spec = arm_spec(self.args.wire_arm)
        if spec["sync"] != "batch":
            return {}
        result = {}
        for index, address in enumerate(self.topology.server_ip, start=1):
            peers = [f"{self.topology.server_ip[other - 1]}:{13000 + other}"
                     for other in range(1, self.args.servers + 1) if other != index]
            result[str(index)] = ",".join(peers)
        return result

    def server_options(self, index):
        peers = self.config["batch_peers"].get(str(index), "")
        return wire_options(self.args.wire_arm, peers)

    def command(self, argv, namespace=None, **kwargs):
        if namespace:
            argv = ["ip", "netns", "exec", namespace] + list(argv)
        return subprocess.run(argv, check=True, text=True, capture_output=True, **kwargs)

    def spawn(self, argv, namespace, name, capture=False):
        stream = (self.root / "logs" / (name + ".log")).open("w", encoding="utf-8")
        self.files.append(stream)
        process = subprocess.Popen(["ip", "netns", "exec", namespace] + list(argv), stdout=stream,
                                   stderr=subprocess.STDOUT, start_new_session=True,
                                   cwd=self.runtime.name)
        (self.captures if capture else self.processes).append((name, process))
        return process

    def check_alive(self):
        for name, process in self.processes + self.captures:
            if process.poll() is not None:
                raise RuntimeError(f"进程 {name} 提前退出，请查看 logs/{name}.log")

    def wait(self, condition, description, timeout=45):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            self.check_alive()
            if condition():
                return
            time.sleep(0.1)
        raise RuntimeError(f"等待超时：{description}")

    def topology_setup(self):
        self.topology.create()
        self.config["offload"] = self.topology.disable_offload()
        self.config["namespaces"] = {
            "bridge": self.topology.bridge_ns,
            "servers": self.topology.server_ns,
            "subscriber": self.topology.subscriber_ns,
            "publisher": self.topology.publisher_ns,
        }
        self.config["addresses"] = {
            "server": self.topology.server_ip,
            "subscriber": self.topology.subscriber_ip,
            "publisher": self.topology.publisher_ip,
        }

    def artifacts(self):
        for role in ("server", "client"):
            archive = self.args.ripple_root / f"ripple-{role}" / "target" / f"ripple-{role}-publish.tar.gz"
            target = self.root / "assets" / role
            target.mkdir(parents=True)
            with tarfile.open(archive) as source:
                source.extractall(target, filter="data")
        classes = self.root / "classes"
        classes.mkdir()
        client = self.root / "assets" / "client"
        classpath = f"{client}/ripple-client.jar:{client}/lib/*"
        sources = [
            HERE / "java" / "bench" / "Bridge.java",
            HERE / "java" / "bench" / "Driver.java",
            HERE / "java" / "ripple" / "client" / "core" / "tcp" / "ClientChannelInitializer.java",
        ]
        self.command(["javac", "-encoding", "UTF-8", "-source", "8", "-target", "8",
                      "-cp", classpath, "-d", str(classes)] + [str(source) for source in sources])
        self.classpath = f"{classes}:{classpath}"
        self.config["java_version"] = self.command(["java", "-version"]).stderr.strip()
        self.config["python_version"] = sys.version
        self.config["jar_sha256"] = {
            role: file_sha256(self.root / "assets" / role / f"ripple-{role}.jar")
            for role in ("server", "client")
        }
        self.config["dependency_sha256"] = dependency_identity(self.root / "assets")

    def start_captures(self):
        definitions = [
            (self.topology.subscriber_ns, "traffic", "tcp", "eth0"),
            (self.topology.publisher_ns, "publisher", "tcp", "eth0"),
        ]
        for server, expression in self.topology.cluster_capture_expressions().items():
            definitions.append((self.topology.server_ns[server - 1], "cluster-" + str(server),
                                expression, "eth0"))
        for namespace, name, expression, interface in definitions:
            self.spawn(["tcpdump", "-Z", "root", "-i", interface, "-nn", "-s", "0", "-U", "-B", "4096",
                        "-w", str(self.root / (name + ".pcap")), expression],
                       namespace, name, True)
            self.wait(lambda name=name: "listening on" in
                      (self.root / "logs" / (name + ".log")).read_text(errors="replace"),
                      "抓包器启动 " + name, 10)

    def ports_ready(self):
        for index in range(1, self.args.servers + 1):
            result = self.command(["ss", "-ltnH"], self.topology.server_ns[index - 1])
            if ":" + str(13000 + index) not in result.stdout:
                return False
        return True

    def start_services(self):
        jar = self.root / "assets" / "server" / "ripple-server.jar"
        for index in range(1, self.args.servers + 1):
            self.spawn(["java"] + self.server_options(index) + [
                "-Dripple.storage.backend=" + self.args.storage_backend, "-Dio.netty.eventLoopThreads=2",
                "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn",
                f"-Did={index}", f"-Daddress={self.topology.server_ip[index - 1]}",
                f"-DapiPort={13000 + index}", "-DuiPort=0",
                f"-DstorageLocation={self.database_root}/server-{index}.db",
                f"-Dnodes={self.server_nodes}", "-Dprotocol=hashing",
                f"-DcandidateCount={self.args.servers}", "-Ddivisor=200",
                "-jar", str(jar)],
                self.topology.server_ns[index - 1], f"server-{index}")
        self.wait(self.ports_ready, "服务端 API 端口", 60)
        time.sleep(self.args.cluster_warmup)
        self.check_alive()
        for subscriber in range(1, self.args.subscribers + 1):
            self.driver("subscriber", subscriber, self.topology.subscriber_ns,
                        self.topology.subscriber_ip)
            self.wait(lambda subscriber=subscriber:
                      (self.control / f"subscriber-{subscriber}.ready").exists(),
                      f"订阅者 {subscriber} 就绪", 30)
        self.driver("publisher", 0, self.topology.publisher_ns, self.topology.publisher_ip)
        self.wait(lambda: (self.control / "publisher-0.ready").exists(), "发布者就绪", 30)
        last_probe = [0.0]

        def probe_received():
            got = {e["id"] for e in read_events(self.control)
                   if e["event"] == "receive" and e["seq"] == -1}
            if len(got) == self.args.subscribers:
                return True
            if time.monotonic() - last_probe[0] >= 1:
                (self.control / "probe").touch()
                last_probe[0] = time.monotonic()
            return False

        self.wait(probe_received, "全部订阅者收到探测消息", 45)

    def driver(self, role, identifier, namespace, address):
        self.spawn(["java"] + wire_options(self.args.wire_arm) + [
            "-Dripple.storage.backend=" + self.args.storage_backend, "-Dio.netty.eventLoopThreads=2",
            "-Dorg.slf4j.simpleLogger.defaultLogLevel=warn",
            "-cp", self.classpath, "bench.Driver", role, address, self.client_nodes, str(self.control),
            self.app, str(identifier), str(self.args.size), str(self.args.rate),
            str(self.args.duration), str(self.args.seed), str(self.database_root),
            self.args.payload, str(self.args.corpus)],
            namespace, f"{role}-{identifier}")

    def shape(self):
        if not self.args.bandwidth:
            return
        rate = str(parse_bandwidth(self.args.bandwidth)) + "bit"
        namespace = self.topology.server_ns[0]
        commands = [
            ["qdisc", "add", "dev", "eth0", "root", "handle", "1:", "htb", "default", "1"],
            ["class", "add", "dev", "eth0", "parent", "1:", "classid", "1:1", "htb",
             "rate", "10gbit", "ceil", "10gbit"],
            ["class", "add", "dev", "eth0", "parent", "1:", "classid", "1:10", "htb",
             "rate", rate, "ceil", rate, "burst", "1600", "cburst", "1600"],
            ["qdisc", "add", "dev", "eth0", "parent", "1:10", "handle", "10:", "bfifo",
             "limit", str(self.args.queue_bytes)],
            ["filter", "add", "dev", "eth0", "protocol", "ip", "parent", "1:", "prio", "1", "u32",
             "match", "ip", "dst", self.topology.subscriber_ip + "/32", "flowid", "1:10"],
        ]
        for arguments in commands:
            self.command(["tc"] + arguments, namespace)
        self.config["bandwidth_bps"] = parse_bandwidth(self.args.bandwidth)
        self.tc_stats("configured")

    def tc_stats(self, stage):
        path = self.root / "tc-stats.json"
        stats = json.loads(path.read_text()) if path.exists() else {}
        namespace = self.topology.server_ns[0]
        stats[stage] = {}
        for kind in ("qdisc", "class"):
            output = self.command(["tc", "-s", "-j", kind, "show", "dev", "eth0"], namespace).stdout.strip()
            value = output
            if output:
                try:
                    value = json.loads(output)
                except json.JSONDecodeError:
                    # 某些 iproute2 版本的 `tc class show -j` 仍输出人类可读文本。
                    value = output
            else:
                value = []
            stats[stage][kind] = value
        write_json(path, stats)

    def run(self):
        print(f"结果目录：{self.root}", flush=True)
        self.artifacts()
        self.topology_setup()
        self.start_captures()
        print("启动独立集群并等待订阅探测……", flush=True)
        self.start_services()
        self.config["baseline_start"] = time.time()
        time.sleep(self.args.baseline_duration)
        self.config["baseline_end"] = time.time()
        self.config["measurement_server_log_sizes"] = server_log_sizes(self.root / "logs")
        startup_known = []
        self.config["startup_warnings"] = server_log_warnings(self.root / "logs", known=startup_known)
        self.config["startup_known_warnings"] = startup_known
        self.shape()
        write_json(self.root / "config.json", self.config)
        print("开始发送模拟消息……", flush=True)
        (self.control / "start").touch()
        self.wait(lambda: (self.control / "publisher.sent").exists(), "发送结束",
                  self.args.duration + 30)
        events = read_events(self.control)
        self.config["send_start"] = next(e["time"] for e in events if e["event"] == "load_start")
        self.config["send_end"] = next(e["time"] for e in events if e["event"] == "load_end")
        self.config["planned_messages"] = math.ceil(self.args.rate * self.args.duration)
        drain_end = time.monotonic() + self.args.drain_timeout
        while True:
            self.check_alive()
            events = read_events(self.control)
            result = summarize(events, self.args.subscribers, self.args.size,
                               self.config["send_start"], self.config["send_end"], time.time())
            if drain_complete(result, self.args.fixed_drain, time.monotonic(), drain_end):
                break
            time.sleep(0.1)
        measurement_known = []
        self.config["measurement_warnings"] = server_log_warnings(
            self.root / "logs", self.config["measurement_server_log_sizes"], known=measurement_known)
        self.config["measurement_known_warnings"] = measurement_known
        self.config["server_log_scan_stage"] = "measurement_deadline_before_shutdown"
        self.config["deadline"] = time.time()
        if self.args.bandwidth:
            self.tc_stats("at_deadline")
        (self.control / "stop").touch()
        for name, process in self.processes:
            if not name.startswith("server-"):
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired as failure:
                    raise RuntimeError(f"驱动 {name} 未能正常结束，不能确认事件完整性") from failure
                if process.returncode != 0:
                    raise RuntimeError(f"驱动 {name} 异常结束，请检查对应日志")
        self.stop_captures()
        write_json(self.root / "config.json", self.config)
        return self.report()

    def stop_captures(self):
        for _, process in self.captures:
            if process.poll() is None:
                process.send_signal(signal.SIGINT)
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()

    def capture_summary(self, capture, left, right):
        return {
            "packet_count": capture["packet_count"],
            "frame_bytes": capture["frame_bytes"],
            "tcp_payload_bytes": capture["tcp_payload_bytes"],
            "unique_tcp_payload_bytes": capture["unique_tcp_payload_bytes"],
            "message_counts": capture["message_counts"],
            "compressed_frames": capture["compressed_frames"],
            "decode_issues": capture["decode_issues"],
            "unfinished_frames": capture["unfinished_frames"],
            "windows": {name: window_totals(capture["packets"], a, b)
                        for name, a, b in (("baseline", left, right),
                                           ("send", self.config["send_start"], self.config["send_end"]),
                                           ("send_and_drain", self.config["send_start"], self.config["deadline"]))},
        }

    def report(self):
        events = read_events(self.control, live=False)
        start, end, deadline = (self.config[key] for key in ("send_start", "send_end", "deadline"))
        summary = summarize(events, self.args.subscribers, self.args.size, start, end, deadline)
        summary.update(content_integrity(events, deadline))
        summary["planned_messages"] = self.config["planned_messages"]
        summary["send_duration_s"], summary["drain_duration_s"] = end - start, deadline - end
        summary["scheduling_lag_ms_max"] = max((e["lag_ms"] for e in events if e["event"] == "send"),
                                               default=None)
        summary["write_failures"] = sum(e["event"] == "write" and not e["ok"] for e in events)
        known_measurement = []
        summary["measurement_warnings"] = server_log_warnings(
            self.root / "logs", self.config.get("measurement_server_log_sizes"), known=known_measurement)
        summary["known_server_warnings"] = known_measurement
        summary["startup_warnings"] = self.config.get("startup_warnings", [])
        summary["startup_known_warnings"] = self.config.get("startup_known_warnings", [])
        summary["server_log_scan_stage"] = self.config.get("server_log_scan_stage", "report")
        if summary["corrupt_content"]:
            summary["measurement_warnings"].append("收到的载荷与确定性原文不一致")

        captures, flow_rows, packet_rows = {}, [], []
        capture_files = [("traffic", self.topology.subscriber_ns, "traffic.pcap"),
                         ("publisher", self.topology.publisher_ns, "publisher.pcap")]
        capture_files += [("cluster-" + str(i), self.topology.server_ns[i - 1],
                           f"cluster-{i}.pcap")
                          for i in range(1, self.args.servers + 1)
                          if (self.root / f"cluster-{i}.pcap").exists()]
        cluster_entries, cluster_packets = [], []
        for point, namespace, filename in capture_files:
            path = self.root / filename
            capture = analyze_pcap(path, packed=packed_frames(self.args.wire_arm))
            entry = self.capture_summary(capture, self.config["baseline_start"],
                                         self.config["baseline_end"])
            if point == "traffic":
                downlink = [p for p in capture["packets"]
                            if p["flow"][0] in self.topology.server_ip]
                entry["downlink_send"] = window_totals(downlink, start, end)
                entry["downlink_send_and_drain"] = window_totals(downlink, start, deadline)
                entry["uplink_send_and_drain"] = window_totals(
                    [p for p in capture["packets"] if p["flow"][0] == self.topology.subscriber_ip],
                    start, deadline)
            if point.startswith("cluster-"):
                cluster_packets.extend(capture["packets"])
                cluster_entries.append(entry)
            for flow in capture.pop("flows"):
                flow["capture_point"] = point
                flow["message_counts"] = json.dumps(flow["message_counts"], ensure_ascii=False)
                flow_rows.append(flow)
            packet_rows.extend(capture.pop("packets"))
            log = (self.root / "logs" / (point + ".log")).read_text(errors="replace")
            dropped = re.search(r"(\d+) packets dropped by kernel", log)
            entry["kernel_dropped_packets"] = int(dropped[1]) if dropped else None
            if not dropped or int(dropped[1]):
                summary["measurement_warnings"].append(f"{point} 抓包丢包统计缺失或非零")
            summary["measurement_warnings"].extend(capture["decode_issues"])
            captures[point] = entry
        # 聚合服务端间流量（每个包只在源服务端 veth 抓取一次）。
        if cluster_entries:
            stage_names = ("baseline", "send", "send_and_drain")
            cluster_windows = {}
            for stage in stage_names:
                parts = [entry["windows"][stage] for entry in cluster_entries]
                duration = parts[0]["duration_s"]
                frame_bytes = sum(part["frame_bytes"] for part in parts)
                tcp_bytes = sum(part["tcp_payload_bytes"] for part in parts)
                unique_bytes = sum(part["unique_tcp_payload_bytes"] for part in parts)
                cluster_windows[stage] = {
                    "frame_bytes": frame_bytes, "tcp_payload_bytes": tcp_bytes,
                    "unique_tcp_payload_bytes": unique_bytes,
                    "packet_count": sum(part["packet_count"] for part in parts),
                    "duration_s": duration,
                    "frame_bps": frame_bytes * 8 / duration if duration > 0 else None,
                    "tcp_payload_bps": tcp_bytes * 8 / duration if duration > 0 else None,
                }
            message_counts = {}
            for entry in cluster_entries:
                for name, count in entry["message_counts"].items():
                    message_counts[name] = message_counts.get(name, 0) + count
            cluster_entry = {
                "source": "sum of per-server egress captures",
                "packet_count": sum(entry["packet_count"] for entry in cluster_entries),
                "frame_bytes": sum(entry["frame_bytes"] for entry in cluster_entries),
                "tcp_payload_bytes": sum(entry["tcp_payload_bytes"] for entry in cluster_entries),
                "unique_tcp_payload_bytes": sum(entry["unique_tcp_payload_bytes"] for entry in cluster_entries),
                "message_counts": message_counts,
                "compressed_frames": sum(entry["compressed_frames"] for entry in cluster_entries),
                "decode_issues": sorted({item for entry in cluster_entries for item in entry["decode_issues"]}),
                "unfinished_frames": [item for entry in cluster_entries for item in entry["unfinished_frames"]],
                "windows": cluster_windows,
                "per_server": {f"cluster-{i + 1}": entry for i, entry in enumerate(cluster_entries)},
            }
        else:
            cluster_entry = {"windows": {}, "message_counts": {}, "compressed_frames": 0,
                             "decode_issues": [], "unfinished_frames": [], "packet_count": 0,
                             "frame_bytes": 0, "tcp_payload_bytes": 0,
                             "unique_tcp_payload_bytes": 0}
        captures["cluster"] = cluster_entry
        if summary["negative_latency_samples"]:
            summary["measurement_warnings"].append("存在负延迟，系统时钟可能跳变")
        if summary["submitted"] == 0:
            summary["measurement_warnings"].append("未实际提交任何测试消息，不能评价稳定性")
        summary["captures"] = captures
        summary["status"] = "complete" if not summary["measurement_warnings"] else "measurement_incomplete"
        summary["stability"] = ("no_load" if summary["submitted"] == 0 else
                                "all_delivered" if summary["missing_at_deadline"] == 0 else "pending_at_deadline")
        traffic_window = captures["traffic"]["windows"]["send_and_drain"]
        publisher_window = captures["publisher"]["windows"]["send_and_drain"]
        cluster_window = captures["cluster"].get("windows", {}).get("send_and_drain", {})
        total_frame = traffic_window["frame_bytes"] + publisher_window["frame_bytes"] + cluster_window.get("frame_bytes", 0)
        total_tcp = (traffic_window["tcp_payload_bytes"] + publisher_window["tcp_payload_bytes"]
                     + cluster_window.get("tcp_payload_bytes", 0))
        summary["total_send_and_drain_frame_bytes"] = total_frame
        summary["total_send_and_drain_tcp_payload_bytes"] = total_tcp
        summary["frame_bytes_per_submission"] = total_frame / summary["submitted"] if summary["submitted"] else None
        summary["traffic_send_and_drain_frame_bytes"] = traffic_window["frame_bytes"]
        summary["publisher_send_and_drain_frame_bytes"] = publisher_window["frame_bytes"]
        summary["cluster_send_and_drain_frame_bytes"] = cluster_window.get("frame_bytes", 0)
        downlink = captures["traffic"]["downlink_send_and_drain"]
        summary["downlink_send_and_drain_frame_bytes"] = downlink["frame_bytes"]
        summary["downlink_send_and_drain_tcp_payload_bytes"] = downlink["tcp_payload_bytes"]
        if summary["submitted"] and self.args.subscribers:
            summary["downlink_frame_bytes_per_submission"] = downlink["frame_bytes"] / summary["submitted"]
            summary["downlink_frame_bytes_per_delivery"] = (
                downlink["frame_bytes"] / (summary["submitted"] * self.args.subscribers))
        rows = time_series(events, packet_rows, start, end, deadline, self.args.subscribers)
        write_csv(self.root / "timeseries.csv", rows,
                  ["second", "duration_s", "stage", "submitted", "received_unique", "pending",
                   "frame_bytes", "tcp_payload_bytes", "frame_bps", "tcp_payload_bps"])
        write_csv(self.root / "messages.csv", sorted(events, key=lambda e: e["time"]),
                  ["event", "id", "seq", "time", "uuid", "ok", "lag_ms", "bytes"])
        write_csv(self.root / "flows.csv", flow_rows,
                  ["capture_point", "src_ip", "src_port", "dst_ip", "dst_port", "frame_bytes",
                   "tcp_payload_bytes", "unique_tcp_payload_bytes", "message_counts"])
        write_json(self.root / "summary.json", summary)
        print(json.dumps({key: summary.get(key) for key in (
            "status", "submitted", "put_success", "received_unique", "expected_deliveries",
            "missing_at_deadline", "delivery_ratio", "corrupt_content", "latency_ms",
            "total_send_and_drain_frame_bytes", "downlink_send_and_drain_frame_bytes",
            "cluster_send_and_drain_frame_bytes", "frame_bytes_per_submission")},
            ensure_ascii=False, indent=2), flush=True)
        return summary

    def cleanup(self):
        try:
            (self.control / "stop").touch()
        except OSError:
            pass
        self.stop_captures()
        for _, process in reversed(self.processes):
            if process.poll() is None:
                try:
                    os.killpg(process.pid, signal.SIGTERM)
                except ProcessLookupError:
                    pass
        for _, process in reversed(self.processes):
            try:
                process.wait(timeout=3)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(process.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                process.wait()
        self.topology.teardown()
        for stream in self.files:
            stream.close()
        try:
            if self.database_root.exists():
                shutil.copytree(self.database_root, self.root / "databases", dirs_exist_ok=True)
            if self.control.exists():
                shutil.copytree(self.control, self.root, dirs_exist_ok=True)
        except Exception:
            pass
        self.runtime.cleanup()


def argument_parser():
    parser = argparse.ArgumentParser(description="Ripple 外部带宽评测：独立 netns、tc 与 pcap")
    for name, kind, default in (("size", int, 1024), ("rate", float, 100),
                                ("duration", float, 60), ("subscribers", int, 1),
                                ("servers", int, 3), ("drain-timeout", float, 30),
                                ("baseline-duration", float, 10), ("seed", int, 42),
                                ("queue-bytes", int, 1048576), ("cluster-warmup", float, 11)):
        parser.add_argument("--" + name, type=kind, default=default)
    parser.add_argument("--bandwidth", help="server-1 到订阅者的共享下行，例如 256kbit 或 1mbit")
    parser.add_argument("--wire-arm", choices=tuple(ARMS), default="baseline",
                        help="实验臂：" + "; ".join(f"{key}={value['title']}" for key, value in ARMS.items()))
    parser.add_argument("--payload", choices=("random", "structured", "digits", "little-prince"),
                        default="random")
    parser.add_argument("--storage-backend", choices=("sqlite", "memory", "dir"), default="sqlite",
                        help="Ripple 存储后端；memory 可排除 SQLite 写放大对带宽/时延的干扰")
    parser.add_argument("--corpus", type=Path,
                        help="小王子文本；默认取 Ripple 的 ripple-common/src/test/resources/little-prince-en.txt")
    parser.add_argument("--ripple-root", type=Path, default=HERE.parent / "Ripple" / "Ripple")
    parser.add_argument("--output", type=Path, default=HERE / "results")
    parser.add_argument("--result-dir", type=Path,
                        help="直接使用该结果目录；缺省按输出目录 + 时间戳生成")
    parser.add_argument("--label", default="", help="写入 config.json 的实验标签")
    parser.add_argument("--fixed-drain", action="store_true", help="始终等待完整排空期限")
    return parser


def main():
    parser = argument_parser()
    args = parser.parse_args()
    if not args.corpus:
        args.corpus = args.ripple_root / "ripple-common" / "src" / "test" / "resources" / "little-prince-en.txt"
    try:
        validate(args.size, args.rate, args.duration, args.subscribers, args.servers)
        for value in (args.drain_timeout, args.baseline_duration, args.cluster_warmup):
            if not math.isfinite(value) or value <= 0:
                raise ValueError("基线时长、排空期限和集群预热必须为有限正数")
        if args.queue_bytes < 1600:
            raise ValueError("整形队列至少需要 1600 字节")
        if args.bandwidth:
            parse_bandwidth(args.bandwidth)
        if args.payload == "little-prince" and not args.corpus.is_file():
            raise ValueError(f"找不到小王子文本：{args.corpus}")
        if sys.platform != "linux" or os.geteuid() != 0:
            raise ValueError("请在 WSL/Linux 内以 root 运行（例如 wsl -u root 或 sudo bash run.sh）")
        for tool in ("ip", "tc", "ss", "tcpdump", "java", "javac"):
            if not shutil.which(tool):
                raise ValueError(f"缺少工具：{tool}")
        args.ripple_root = args.ripple_root.resolve()
        for role in ("server", "client"):
            archive = args.ripple_root / f"ripple-{role}" / "target" / f"ripple-{role}-publish.tar.gz"
            if not archive.is_file():
                raise ValueError(f"缺少 {role} 发布包：{archive}")
        if args.payload == "little-prince" and args.size <= 17:
            raise ValueError("little-prince 的 --size 必须大于 17（测试头）")
    except ValueError as failure:
        parser.error(str(failure))
    if args.result_dir:
        root = args.result_dir.resolve()
        (root / "logs").mkdir(parents=True, exist_ok=True)
    else:
        root = args.output.resolve() / (time.strftime("%Y%m%d-%H%M%S") + "-" + uuid.uuid4().hex[:6])
        (root / "logs").mkdir(parents=True)
    experiment = Experiment(args, root)
    if args.label:
        experiment.config["label"] = args.label
    write_json(root / "config.json", experiment.config)

    def interrupted(signum, frame):
        raise KeyboardInterrupt()

    previous_term = signal.signal(signal.SIGTERM, interrupted)
    try:
        summary = experiment.run()
        return 0 if summary["status"] == "complete" else 2
    except (Exception, KeyboardInterrupt) as failure:
        detail = "用户中断测试" if isinstance(failure, KeyboardInterrupt) else str(failure)
        if isinstance(failure, subprocess.CalledProcessError):
            detail += "\n" + (failure.stderr or "")
        write_json(root / "summary.json", {
            "status": "interrupted" if isinstance(failure, KeyboardInterrupt) else "failed",
            "error": detail, "result_directory": str(root),
            "measurement_warnings": experiment.config.get("measurement_warnings", [])})
        write_json(root / "config.json", experiment.config)
        if not isinstance(failure, KeyboardInterrupt):
            traceback.print_exc()
        print(f"测试未完成：{detail}；日志保留在 {root}", file=sys.stderr)
        return 130 if isinstance(failure, KeyboardInterrupt) else 1
    finally:
        signal.signal(signal.SIGTERM, signal.SIG_IGN)
        signal.signal(signal.SIGINT, signal.SIG_IGN)
        experiment.cleanup()
        signal.signal(signal.SIGTERM, previous_term)


if __name__ == "__main__":
    sys.exit(main())
