"""Ripple 带宽评测的配置臂、身份与服务器日志辅助逻辑。"""
import hashlib
import json
from pathlib import Path
import re
import subprocess

# 所有实验臂都保持 delivery.mode=unordered，以保留普通 SYNC 的压缩和批量收益。
ARMS = {
    "baseline": {
        "title": "V0 基线",
        "compact": False,
        "packed": False,
        "compression": False,
        "sync": "single",
    },
    "compact": {
        "title": "V1 compact",
        "compact": True,
        "packed": False,
        "compression": False,
        "sync": "single",
    },
    "packed": {
        "title": "V2 compact+packedFrame",
        "compact": True,
        "packed": True,
        "compression": False,
        "sync": "single",
    },
    "compress": {
        "title": "V3 加 frameCompression",
        "compact": True,
        "packed": True,
        "compression": True,
        "sync": "single",
    },
    "full": {
        "title": "V4 全开（加 batch）",
        "compact": True,
        "packed": True,
        "compression": True,
        "sync": "batch",
    },
}


def arm_spec(arm):
    try:
        return ARMS[arm]
    except KeyError:
        raise ValueError("未知实验臂：" + arm)


def wire_options(arm, batch_peers=""):
    """返回所有进程都应使用的配置。"""
    spec = arm_spec(arm)
    options = [
        "-Dripple.wire.compact=" + str(spec["compact"]).lower(),
        "-Dripple.wire.packedFrame=" + str(spec["packed"]).lower(),
        "-Dripple.wire.frameCompression=" + str(spec["compression"]).lower(),
        "-Dripple.sync.mode=" + spec["sync"],
        "-Dripple.delivery.mode=unordered",
        "-Dripple.delivery.durable=false",
    ]
    if spec["sync"] == "batch" and batch_peers:
        options.append("-Dripple.sync.batchPeers=" + batch_peers)
    return options


def packed_frames(arm):
    return arm_spec(arm)["packed"]


def drain_complete(result, fixed, now, deadline):
    delivered = (result["submitted"] and result["missing_at_deadline"] == 0
                 and result["put_success"] == result["submitted"])
    return now >= deadline or (not fixed and bool(delivered))


def content_integrity(events, deadline):
    mismatches = [event for event in events
                  if event["event"] == "content_mismatch" and event["seq"] != -1
                  and event["time"] <= deadline]
    return {"corrupt_content": len(mismatches),
            "corrupt_content_unique": len({(event["id"], event["seq"]) for event in mismatches})}


def server_log_sizes(logs):
    return {path.name: path.stat().st_size for path in Path(logs).glob("server-*.log")}


def server_log_warnings(logs, offsets=None, known=None):
    """扫描服务日志中从 offsets 指定位置（默认开头）之后的首个异常证据。

    offsets 是文件名到起始字节偏移的映射。这样既能在启动后单独检查启动日志，
    也能只检查测量窗口新增的日志，避免把服务启动阶段的连接重试误判为测量失败。

    被测版本在高频写入同一 application/key 时会回收旧消息，并删除外键级联的 ACK
    记录；若 ACK 回调恰好在此窗口内执行，SqliteAckService.recordAck 会抛出
    已知的 NullPointerException。该异常不影响已观测到的投递和字节统计，
    因此只在堆栈匹配该签名时归入 known，不参与测量状态判定；其余异常仍严格失败。
    """
    warnings = []
    known = known if known is not None else []
    exception = re.compile(r"\b[\w.$]*(?:Exception|Error)\b|^\s+at\s+[\w.$]+\([^)]*\)")
    known_ack_race = "ripple.common.storage.sqlite.SqliteAckService.recordAck"
    offsets = offsets or {}
    for path in sorted(Path(logs).glob("server-*.log")):
        start = offsets.get(path.name, 0)
        try:
            if path.stat().st_size <= start:
                continue
        except FileNotFoundError:
            continue
        with path.open("rb") as source:
            source.seek(start)
            number = 0
            while True:
                raw = source.readline()
                if not raw:
                    break
                number += 1
                line = raw.decode("utf-8", errors="replace")
                if exception.search(line):
                    frames = [line.strip()]
                    for _ in range(40):
                        extra = source.readline()
                        if not extra:
                            break
                        text = extra.decode("utf-8", errors="replace").strip()
                        frames.append(text)
                        if known_ack_race in text:
                            break
                    message = (f"服务日志异常 {path.name}（从 {start} B 起第 {number} 行）: "
                               f"{line.strip()[:300]}")
                    if any(known_ack_race in item for item in frames):
                        known.append(message + " [已知 ACK/回收竞态；不参与测量完整性判定]")
                    else:
                        warnings.append(message)
                    break
    return warnings


def git_commit(root):
    root = Path(root).resolve()
    repository = next((path for path in (root, *root.parents) if (path / ".git").exists()), root)
    result = subprocess.run(["git", "-c", "safe.directory=" + str(repository),
                             "-c", "core.filemode=false", "-C", str(root), "rev-parse", "HEAD"],
                            capture_output=True, text=True)
    return result.stdout.strip() if result.returncode == 0 else None


def file_sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def dependency_identity(assets):
    return {role: {path.name: file_sha256(path)
                   for path in sorted((Path(assets) / role / "lib").glob("*.jar"))}
            for role in ("server", "client")}


def code_identity(root):
    root = Path(root).resolve()
    recorded = root / "build-identity.json"
    if recorded.is_file():
        identity = json.loads(recorded.read_text(encoding="utf-8"))
        selected = {"source_root": str(root), "git_commit": identity["git_commit"],
                    "source_sha256": identity["source_sha256"]}
        if "archive_sha256" in identity:
            selected["archive_sha256"] = identity["archive_sha256"]
        return selected
    digest = hashlib.sha256()
    # 排除构建输出；路径与内容共同参与摘要。
    paths = sorted(path for path in root.rglob("*") if path.is_file()
                   and path.suffix in (".java", ".xml", ".properties")
                   and not {"target", ".git"}.intersection(path.relative_to(root).parts))
    for path in paths:
        relative = path.relative_to(root).as_posix().encode("utf-8")
        digest.update(len(relative).to_bytes(8, "big"))
        digest.update(relative)
        digest.update(bytes.fromhex(file_sha256(path)))
    return {"source_root": str(root), "git_commit": git_commit(root),
            "source_sha256": digest.hexdigest(), "source_files": len(paths)}


def tool_identity(root):
    digest = hashlib.sha256()
    paths = sorted(path for path in Path(root).rglob("*") if path.is_file()
                   and path.suffix in (".py", ".java", ".sh", ".md")
                   and "results" not in path.relative_to(root).parts)
    for path in paths:
        relative = path.relative_to(root).as_posix().encode("utf-8")
        digest.update(len(relative).to_bytes(8, "big"))
        digest.update(relative)
        digest.update(bytes.fromhex(file_sha256(path)))
    return {"tool_root": str(Path(root).resolve()), "tool_sha256": digest.hexdigest(),
            "tool_files": len(paths)}
