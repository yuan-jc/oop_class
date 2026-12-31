"""运行 带宽实验矩阵并汇总对比表。

默认矩阵（可用 --scenarios/--arms/--repeats 调整）：
  small     256 B 小消息，baseline -> compact -> packed -> full(batch)
  text      小王子 1 KiB 正文，baseline -> compact -> packed -> compress
  text-cap  小王子 1 KiB + 128 kbit/s server-1->subscriber 下行限制，baseline vs compress
"""
import argparse
import csv
import json
import os
from pathlib import Path
import statistics
import subprocess
import sys
import time
import uuid

HERE = Path(__file__).resolve().parent
SCENARIOS = {
    "small": {
        "title": "小消息 256 B：compact / packedFrame / batch",
        "payload": "structured",
        "size": 256,
        "rate": 200.0,
        "duration": 5.0,
        "baseline_duration": 2.0,
        "drain_timeout": 20.0,
        "subscribers": 1,
        "servers": 3,
        "storage_backend": "memory",
        "arms": ["baseline", "compact", "packed", "full"],
    },
    "text": {
        "title": "小王子 1 KiB：compact / packedFrame / frameCompression",
        "payload": "little-prince",
        "size": 1024,
        "rate": 20.0,
        "duration": 5.0,
        "baseline_duration": 2.0,
        "drain_timeout": 20.0,
        "subscribers": 1,
        "servers": 3,
        "storage_backend": "memory",
        "arms": ["baseline", "compact", "packed", "compress"],
    },
    "text-cap": {
        "title": "小王子 1 KiB + 128 kbit/s 订阅下行限制",
        "payload": "little-prince",
        "size": 1024,
        "rate": 20.0,
        "duration": 10.0,
        "baseline_duration": 2.0,
        "drain_timeout": 30.0,
        "subscribers": 1,
        "servers": 3,
        "storage_backend": "memory",
        "bandwidth": "128kbit",
        "arms": ["baseline", "compress"],
    },
}


def write_json(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def mean(rows, key):
    values = [row.get(key) for row in rows if isinstance(row.get(key), (int, float))]
    return statistics.mean(values) if values else None


def fmt(value, digits=1):
    if value is None:
        return "-"
    if isinstance(value, int):
        return str(value)
    return f"{value:.{digits}f}"


def reduction(base, value):
    if base is None or value is None or base == 0:
        return "-"
    return f"{(1 - value / base) * 100:.1f}%"


def parse_list(text, choices):
    result = [item.strip() for item in text.split(",") if item.strip()]
    unknown = [item for item in result if item not in choices]
    if unknown:
        raise ValueError("未知项：" + ", ".join(unknown))
    return result


def runner_command(args, scenario, spec, arm, repeat, run_dir):
    command = [
        sys.executable, str(HERE / "runner.py"),
        "--result-dir", str(run_dir),
        "--wire-arm", arm,
        "--payload", spec["payload"],
        "--size", str(spec["size"]),
        "--rate", str(spec["rate"]),
        "--duration", str(spec["duration"]),
        "--subscribers", str(spec["subscribers"]),
        "--servers", str(spec["servers"]),
        "--baseline-duration", str(spec["baseline_duration"]),
        "--drain-timeout", str(spec["drain_timeout"]),
        "--cluster-warmup", str(args.cluster_warmup),
        "--storage-backend", args.storage_backend or spec["storage_backend"],
        "--seed", str(args.seed),
        "--ripple-root", str(args.ripple_root),
        "--label", f"{scenario}/{arm}/r{repeat}",
    ]
    if spec.get("bandwidth"):
        command += ["--bandwidth", spec["bandwidth"]]
    if args.corpus:
        command += ["--corpus", str(args.corpus)]
    return command


def collect_row(scenario, arm, repeat, run_dir, returncode):
    summary_path = run_dir / "summary.json"
    config_path = run_dir / "config.json"
    if not summary_path.is_file():
        return {
            "scenario": scenario, "arm": arm, "repeat": repeat, "status": "failed",
            "returncode": returncode, "label": f"{scenario}/{arm}/r{repeat}",
            "result_dir": str(run_dir), "error": (run_dir / "runner.log").read_text(
                encoding="utf-8", errors="replace")[-2000:] if (run_dir / "runner.log").exists() else "",
        }
    summary = json.loads(summary_path.read_text(encoding="utf-8"))
    config = json.loads(config_path.read_text(encoding="utf-8")) if config_path.is_file() else {}
    captures = summary.get("captures", {})
    traffic = captures.get("traffic", {})
    cluster = captures.get("cluster", {})
    submitted = summary.get("submitted") or 0
    cluster_bytes = summary.get("cluster_send_and_drain_frame_bytes") or 0
    downlink_bytes = summary.get("downlink_send_and_drain_frame_bytes") or 0
    return {
        "scenario": scenario,
        "arm": arm,
        "repeat": repeat,
        "status": summary.get("status"),
        "returncode": returncode,
        "label": f"{scenario}/{arm}/r{repeat}",
        "submitted": submitted,
        "put_success": summary.get("put_success"),
        "received_unique": summary.get("received_unique"),
        "delivery_ratio": summary.get("delivery_ratio"),
        "delivery_ratio_during_send": summary.get("delivery_ratio_during_send"),
        "missing_at_deadline": summary.get("missing_at_deadline"),
        "corrupt_content": summary.get("corrupt_content"),
        "actual_submit_rate": summary.get("actual_submit_rate"),
        "send_duration_s": summary.get("send_duration_s"),
        "drain_duration_s": summary.get("drain_duration_s"),
        "latency_p50_ms": (summary.get("latency_ms") or {}).get("p50"),
        "latency_p99_ms": (summary.get("latency_ms") or {}).get("p99"),
        "total_send_and_drain_frame_bytes": summary.get("total_send_and_drain_frame_bytes"),
        "frame_bytes_per_submission": summary.get("frame_bytes_per_submission"),
        "traffic_send_and_drain_frame_bytes": summary.get("traffic_send_and_drain_frame_bytes"),
        "publisher_send_and_drain_frame_bytes": summary.get("publisher_send_and_drain_frame_bytes"),
        "cluster_send_and_drain_frame_bytes": cluster_bytes,
        "downlink_send_and_drain_frame_bytes": downlink_bytes,
        "downlink_frame_bytes_per_submission": downlink_bytes / submitted if submitted else None,
        "cluster_frame_bytes_per_submission": cluster_bytes / submitted if submitted else None,
        "compressed_frames_traffic": traffic.get("compressed_frames"),
        "compressed_frames_cluster": cluster.get("compressed_frames"),
        "batch_requests_cluster": (cluster.get("message_counts") or {}).get("SYNC_BATCH_REQUEST", 0),
        "bandwidth_bps": config.get("bandwidth_bps"),
        "storage_backend": config.get("storage_backend"),
        "known_warning_count": len(summary.get("known_server_warnings", []))
        + len(summary.get("startup_known_warnings", [])),
        "measurement_warning_count": len(summary.get("measurement_warnings", [])),
        "result_dir": str(run_dir),
    }


FIELDS = [
    "scenario", "arm", "repeat", "status", "returncode", "label", "submitted", "put_success",
    "received_unique", "delivery_ratio", "delivery_ratio_during_send", "missing_at_deadline",
    "corrupt_content", "actual_submit_rate", "send_duration_s", "drain_duration_s",
    "latency_p50_ms", "latency_p99_ms", "total_send_and_drain_frame_bytes",
    "frame_bytes_per_submission", "traffic_send_and_drain_frame_bytes",
    "publisher_send_and_drain_frame_bytes", "cluster_send_and_drain_frame_bytes",
    "downlink_send_and_drain_frame_bytes", "downlink_frame_bytes_per_submission",
    "cluster_frame_bytes_per_submission", "compressed_frames_traffic", "compressed_frames_cluster",
    "batch_requests_cluster", "bandwidth_bps", "storage_backend", "known_warning_count",
    "measurement_warning_count", "result_dir", "error",
]


def write_csv(path, rows):
    with path.open("w", encoding="utf-8", newline="") as output:
        writer = csv.DictWriter(output, fieldnames=FIELDS, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(rows)


def report(root, rows, args):
    lines = ["# Ripple 带宽评测结果", "",
             f"- 工具目录：`{HERE}`",
             f"- Ripple 源码：`{args.ripple_root}`",
             f"- 每个实验臂重复次数：{args.repeats}",
             f"- 服务端存储后端：{args.storage_backend or '按场景设置（memory）'}",
             f"- 服务端拓扑：每服务端独立 netns + veth 桥接；客户端固定连接 server-1",
             f"- 链路口径：subscriber veth 双向 + publisher veth 双向 + 各 server veth 到其他 servers 的出向；"
             "每个包只在一个抓包点计入",
             f"- 限速：仅 server-1 到订阅者 IP 的下行；客户端固定连接 server-1",
             ""]
    lines.append("> 说明：默认矩阵是 1 次重复的快速冒烟/对比，不是置信区间实验；"
                 "需要统计稳定性时用 `--repeats 3` 或更多。"
                 "`known` 告警是历史版本在消息回收与 ACK 回调竞态下的已知 `SqliteAckService.recordAck` NPE，"
                 "经过内容/投递校验后不计入测量完整性；所有其它服务端异常仍会使状态变为 `measurement_incomplete`。")
    lines.append("")
    for scenario, spec in SCENARIOS.items():
        if scenario not in args.scenario_names:
            continue
        selected = [row for row in rows if row["scenario"] == scenario]
        if not selected:
            continue
        lines += [f"## {scenario}：{spec['title']}", "",
                  f"参数：payload={spec['payload']}, size={spec['size']} B, rate={spec['rate']}/s, "
                  f"duration={spec['duration']} s, subscribers={spec['subscribers']}, servers={spec['servers']}, "
                  f"storage={args.storage_backend or spec['storage_backend']}"
                  + (f", bandwidth={spec['bandwidth']}" if spec.get("bandwidth") else ""), ""]
        arm_order = list(spec["arms"])
        for row in selected:
            if row["arm"] not in arm_order:
                arm_order.append(row["arm"])
        arms = [arm for arm in arm_order if any(row["arm"] == arm for row in selected)]
        base_rows = [row for row in selected if row["arm"] == "baseline" and row.get("frame_bytes_per_submission")]
        base_total = mean(base_rows, "frame_bytes_per_submission")
        base_down = mean(base_rows, "downlink_frame_bytes_per_submission")
        base_cluster = mean(base_rows, "cluster_frame_bytes_per_submission")
        lines += ["| arm | n | status | submitted | 总链路 B/条 | Δ总链路 | 订阅下行 B/条 | Δ下行 | 服务端间 B/条 | Δ服务端间 | 送达率 | 发送中送达率 | P50 ms | P99 ms | 压缩帧(traffic/cluster) | batch 帧 | drain s | known |",
                  "|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|"]
        for arm in arms:
            arm_rows = [row for row in selected if row["arm"] == arm and row.get("status") != "failed"]
            if not arm_rows:
                continue
            statuses = sorted({row.get("status") for row in arm_rows})
            total = mean(arm_rows, "frame_bytes_per_submission")
            down = mean(arm_rows, "downlink_frame_bytes_per_submission")
            cluster = mean(arm_rows, "cluster_frame_bytes_per_submission")
            lines.append("| " + " | ".join([
                arm, str(len(arm_rows)), "/".join(statuses), fmt(mean(arm_rows, "submitted"), 0),
                fmt(total, 1), reduction(base_total, total) if arm != "baseline" else "-",
                fmt(down, 1), reduction(base_down, down) if arm != "baseline" else "-",
                fmt(cluster, 1), reduction(base_cluster, cluster) if arm != "baseline" else "-",
                fmt((mean(arm_rows, "delivery_ratio") or 0) * 100, 1) + "%",
                fmt((mean(arm_rows, "delivery_ratio_during_send") or 0) * 100, 1) + "%",
                fmt(mean(arm_rows, "latency_p50_ms"), 1), fmt(mean(arm_rows, "latency_p99_ms"), 1),
                f"{fmt(mean(arm_rows, 'compressed_frames_traffic'), 0)}/{fmt(mean(arm_rows, 'compressed_frames_cluster'), 0)}",
                fmt(mean(arm_rows, "batch_requests_cluster"), 0),
                fmt(mean(arm_rows, "drain_duration_s"), 1),
                fmt(mean(arm_rows, "known_warning_count"), 0),
            ]) + " |")
        lines.append("")
        if scenario == "small":
            full_rows = [row for row in selected if row["arm"] == "full"]
            batch_mean = mean(full_rows, "batch_requests_cluster")
            if batch_mean is not None:
                lines.append(f"批量校验：full 臂 cluster pcap 中平均出现 {batch_mean:.1f} 个 "
                             "`SYNC_BATCH_REQUEST` 帧"
                             + ("，批量路径生效。" if batch_mean > 0 else "，**未观察到批量帧**。"))
                lines.append("")
            lines.append("说明：`MessageEncoder` 在 `packedFrame=false` 时通过 `TypeHelper.withV0Body` "
                         "强制 v0 布局，因此 `compact` 臂单独开启 `ripple.wire.compact` 不会改变线格式；"
                         "`packed` 臂同时开启 `packedFrame=true` 与 `compact=true`，其相对 baseline 的节省是"
                         "帧头合并（每帧 1 B）与 compact 字段瘦身的合计。若要把两者分开，需要额外增加 "
                         "`packedFrame=true, compact=false` 的臂（当前最小矩阵未包含）。")
            lines.append("")
        if scenario == "text":
            comp_rows = [row for row in selected if row["arm"] == "compress"]
            compressed = mean(comp_rows, "compressed_frames_traffic")
            if compressed is not None:
                lines.append(f"压缩校验：compress 臂 subscriber 链路 pcap 中平均出现 {compressed:.1f} 个"
                             "带压缩位的帧"
                             + ("，压缩路径生效。" if compressed > 0 else "，**未观察到压缩帧**。"))
                lines.append("")
        if scenario == "text-cap":
            lines.append(f"限速校验：该场景 bandwidth={spec.get('bandwidth')}。"
                         "关注 drain_duration_s、delivery_ratio_during_send 和 `sync` 阶段下降；"
                         "默认 drain 会等到全部送达，因此最终 delivery_ratio 可能都为 1.0。")
            lines.append("")
    issues = [row for row in rows if row.get("status") == "failed" or row.get("measurement_warning_count")]
    if issues:
        lines += ["## 需要复核的运行", ""]
        for row in issues:
            lines.append(f"- `{row['label']}`: status={row.get('status')}, "
                         f"measurement_warnings={row.get('measurement_warning_count')}, "
                         f"result={row.get('result_dir')}")
        lines.append("")
    (root / "suite-report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description="Ripple 多场景带宽实验矩阵")
    parser.add_argument("--scenarios", default="small,text,text-cap")
    parser.add_argument("--arms", help="覆盖所有场景的 arm 列表，例如 baseline,packed,full")
    parser.add_argument("--repeats", type=int, default=1)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--cluster-warmup", type=float, default=5.0)
    parser.add_argument("--storage-backend", choices=("sqlite", "memory", "dir"),
                        help="覆盖场景默认的存储后端")
    parser.add_argument("--ripple-root", type=Path, default=HERE.parent / "Ripple" / "Ripple")
    parser.add_argument("--corpus", type=Path)
    parser.add_argument("--output", type=Path, default=HERE / "results")
    args = parser.parse_args()
    try:
        args.scenario_names = parse_list(args.scenarios, set(SCENARIOS))
        if not args.scenario_names:
            raise ValueError("至少选择一个场景")
        if args.repeats < 1:
            raise ValueError("--repeats 必须 >= 1")
        if args.arms:
            args.arms = parse_list(args.arms, {"baseline", "compact", "packed", "compress", "full"})
        if sys.platform != "linux" or os.geteuid() != 0:
            raise ValueError("请在 WSL/Linux 内以 root 运行（例如 wsl -u root）")
    except ValueError as failure:
        parser.error(str(failure))
    args.ripple_root = args.ripple_root.resolve()
    root = args.output.resolve() / (time.strftime("%Y%m%d-%H%M%S") + "-suite-" + uuid.uuid4().hex[:5])
    (root / "runs").mkdir(parents=True)
    suite_config = {"args": {key: str(value) if isinstance(value, Path) else value
                             for key, value in vars(args).items()},
                    "scenarios": {name: SCENARIOS[name] for name in args.scenario_names},
                    "started": time.strftime("%Y-%m-%d %H:%M:%S %z")}
    write_json(root / "suite-config.json", suite_config)
    rows = []
    for scenario in args.scenario_names:
        spec = SCENARIOS[scenario]
        arms = args.arms or spec["arms"]
        for repeat in range(1, args.repeats + 1):
            for arm in arms:
                run_dir = root / "runs" / f"{scenario}-{arm}-r{repeat}"
                run_dir.mkdir(parents=True)
                command = runner_command(args, scenario, spec, arm, repeat, run_dir)
                print(f"[{scenario}] arm={arm} repeat={repeat} -> {run_dir}", flush=True)
                log = (run_dir / "runner.log").open("w", encoding="utf-8")
                try:
                    completed = subprocess.run(command, stdout=log, stderr=subprocess.STDOUT)
                finally:
                    log.close()
                rows.append(collect_row(scenario, arm, repeat, run_dir, completed.returncode))
    write_csv(root / "suite-runs.csv", rows)
    suite_config["finished"] = time.strftime("%Y-%m-%d %H:%M:%S %z")
    write_json(root / "suite-config.json", suite_config)
    report(root, rows, args)
    print(f"Suite 结果：{root}")
    failed = [row for row in rows if row.get("status") == "failed"]
    incomplete = [row for row in rows if row.get("status") == "measurement_incomplete"]
    if failed:
        print(f"{len(failed)} 次运行失败；详见 {root / 'suite-report.md'}", file=sys.stderr)
        return 1
    if incomplete:
        print(f"{len(incomplete)} 次运行 measurement_incomplete；详见 {root / 'suite-report.md'}",
              file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
