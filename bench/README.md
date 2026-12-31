# Ripple 带宽评测工具

本工具读取仓库内 `Ripple/Ripple` 的客户端和服务端发布包，在独立的 Linux 网络命名空间中测量小消息、文本及限速下的交付情况。[实验报告](REPORT.md)和[十组数据](archive/20261221-190045-suite-7aa83/suite-runs.csv)对应 2026 年 12 月 21 日的测量。仓库只保存汇总，CSV 中的 `result_dir` 是原实验的相对目录标识。新实验的抓包、日志和数据库保存在本地 `bench/results/`。

## 快速运行

在 Linux 或 WSL 中准备 JDK、Maven 3、Python 3.12、Git、iproute2、tcpdump 和 ethtool。运行实验需要 root 权限以创建临时网络命名空间、限速和抓包。以下命令从仓库根目录执行。

```bash
mvn -f Ripple/Ripple/pom.xml package
cd bench
sudo bash run.sh --scenarios text --arms compress
```

上面的命令只跑一组压缩实验。继续在 `bench/` 目录执行 `sudo bash run.sh` 可运行完整矩阵。默认读取 `../Ripple/Ripple/ripple-{client,server}/target/` 下的两个 `*-publish.tar.gz`。可用 `--ripple-root` 指向另一个已打包的 Maven 工程。

默认矩阵：

| 场景 | 负载 | 实验臂 |
|---|---|---|
| `small` | 256 B structured 小消息，200 条/秒，5 秒 | `baseline` → `compact`（对照）→ `packed`（compact+packedFrame）→ `full`（+batch） |
| `text` | 小王子文本，1 KiB 分块，20 条/秒，5 秒 | `baseline` → `compact` → `packed` → `compress` |
| `text-cap` | 小王子 1 KiB，20 条/秒，10 秒，订阅下行 128 kbit/s | `baseline` vs `compress` |

默认矩阵在本机约需 **10 分钟**：每个 run 都重新解压发布包、编译 driver、起停完整的
3 服务端集群并抓包（单个 run 约 60～90 秒）。只想验证某个场景时先用
`--scenarios small` / `--scenarios text` / `--scenarios text-cap` 或 `--arms` 缩小矩阵。
需要更稳定的数据时：

```bash
sudo python3 suite.py --repeats 3
```

可选参数：

```text
--scenarios small,text,text-cap    只跑部分场景
--arms baseline,packed,full        覆盖所有场景的 arm 列表
--repeats N                        每个 arm 重复次数
--storage-backend sqlite|memory|dir 覆盖场景默认后端（默认 memory）
--seed N                           负载随机种子（默认 42）
--cluster-warmup N                 服务端起完后的预热秒数（默认 5）
--ripple-root PATH                 Maven 工程（默认 ../Ripple/Ripple）
--corpus PATH                      小王子文本路径
--output PATH                      suite 结果输出根目录（默认 ./results）
```

单次实验可以直接调用 `runner.py`，它会创建一个独立的网络命名空间拓扑和结果目录：

```bash
sudo python3 runner.py --wire-arm compress --payload little-prince \
  --size 1024 --rate 20 --duration 5 --subscribers 1 --servers 3 \
  --storage-backend memory --label text-compress
```

## 实验臂与 Ripple 配置的对应关系

所有实验臂关闭持久化补发（`ripple.delivery.durable=false`），固定 `ripple.delivery.mode=unordered`。如果改成 `ordered` 或 `key-ordered`，交付信封会逐条发送、不做载荷压缩，批量聚合也会被绕过，不能直接用于对比这三项网络优化。

| arm | `ripple.wire.compact` | `ripple.wire.packedFrame` | `ripple.wire.frameCompression` | `ripple.sync.mode` |
|---|---:|---:|---:|---|
| `baseline` | false | false | false | single |
| `compact` | true | false | false | single |
| `packed` | true | true | false | single |
| `compress` | true | true | true | single |
| `full` | true | true | true | batch（带 batchPeers 白名单） |

- `compact`：UUID 40 B → 16 B、同步操作码 1 B；“线协议瘦身”，不是 Deflate。
  **注意：当前实现里 `compact` 只有在 `packedFrame=true` 时才生效。**
  `MessageEncoder` 在 `packedFrame=false` 时用 `TypeHelper.withV0Body` 强制普通 v0 body，
  而 `TypeHelper.isCompactWire()` 在该上下文返回 false。所以 `compact` 单独开启的实验臂
  只是验证这个行为，实际要得到 compact 收益必须同时开启 `packedFrame=true`；首轮结果里的
  `packed` 臂是 `packedFrame+compact` 的合并收益。
- `packedFrame`：帧长度与消息类型共用 4 B 头，每帧省 1 B。
- `frameCompression`：只对 `SYNC_REQUEST(update)` 的 value 尝试 raw Deflate，需要 value ≥512 B 且压缩后确实变小。它必须与 `packedFrame=true` 同时使用。
- `batch`：仅服务端到服务端复制生效，需要远端 address:API-port 命中 `ripple.sync.batchPeers`；2～64 条、10 ms flush、单条 ≤512 B。客户端→服务端、服务端→客户端不走批量。
- `batch` 与 `frameCompression` 不能叠加在同一条消息上：批量信封不压缩，而压缩要求 value ≥512 B，批量条目又限制 ≤512 B。所以小消息场景用 batch，大文本场景用 frameCompression。

## 网络与抓包设计

```
subscriber ns -- veth -- br0 -- veth -- server-1 ns
publisher ns  -- veth -- br0 -- veth -- server-2 ns
                              ... -- server-3 ns
```

- **每个服务端独立 netns**，每个服务端、发布者、订阅者各有一条 veth 接到 bridge 命名空间中的 `br0`；不是所有服务端挤在一个 netns。
- 客户端（发布者 + 订阅者）固定连接 **server-1**，server-1 使用完整节点表把更新复制到 server-2..N。这样订阅下行只经过 server-1 这一条出向接口，便于施加共享限速和对比压缩/帧头收益。批量收益看服务端间链路。
- 抓包点：
  - `traffic.pcap`：subscriber netns 的 veth，双向；
  - `publisher.pcap`：publisher netns 的 veth，双向；
  - `cluster-N.pcap`：每个服务端 veth 上只抓 `src=本服务端、dst=其他服务端` 的出向流量。每个包只在一个抓包点计入，避免重复统计。
- `tc` 只作用于 server-1 veth 到订阅者 IP 的下行；不限制反向响应、服务端间复制或 publisher 请求。
- 初始关闭 veth 的 TSO/GSO/GRO（`ethtool -K`），减少网卡卸载对 pcap 逐帧字节统计的影响。
- 存储后端默认 **memory**，用于排除 SQLite 写放大对高频率/低时延实验的干扰。需要 SQLite 或 dir 时传 `--storage-backend sqlite|dir`；默认 memory 的结果侧重复现请看 `config.json` 中的 `storage_backend`。
- 统计口径：pcap 原始帧字节（含 Ethernet/IP/TCP 头和纯 ACK）和 TCP 载荷字节；`frame_bytes_per_submission` 以实际提交的消息数为分母，避免各 arm 实际提交量微小差异影响比较。

## 结果文件

每次运行结果目录包含：

| 文件 | 内容 |
|---|---|
| `config.json` | 参数、实验臂、网络命名空间/地址、抓包点、代码与 JAR 指纹 |
| `summary.json` | 提交/送达/延迟、各链路窗口字节、压缩帧计数、批量帧计数、告警 |
| `suite-report.md` | suite 汇总表与环境说明 |
| `suite-runs.csv` | 每次运行的扁平数据，便于绘图 |
| `timeseries.csv`、`messages.csv`、`flows.csv` | 秒级时间序列、逐消息事件、TCP 流 |
| `traffic.pcap`、`publisher.pcap`、`cluster-*.pcap` | 原始抓包 |
| `logs/` | 服务端/驱动/抓包器日志 |
| `databases/` | 运行时数据库（memory 时通常为空） |
| `runner.log` | suite 调用 runner 的完整输出（仅 suite 运行） |

关键字段：

- `total_send_and_drain_frame_bytes`：subscriber + publisher + 服务端间，同一次运行中所有链路各计一次。
- `downlink_send_and_drain_frame_bytes`：仅 server → subscriber 方向。
- `cluster_send_and_drain_frame_bytes`：仅服务端→其他服务端方向；batch 的收益主要看这里。
- `frame_bytes_per_submission`：总链路帧字节 / 实际提交数。
- `delivery_ratio`、`delivery_ratio_during_send`、`drain_duration_s`：限速场景重点。
- `compressed_frames`：pcap 中 packed 帧头压缩位为 1 的帧数；用于确认压缩真的发生。
- `SYNC_BATCH_REQUEST`：cluster pcap 消息类型计数中的批量信封数；用于确认 batch 真的发生。

## 已知问题与解释

1. **历史版本的 ACK/回收竞态 NPE**：同一 application/key 高频写入时，原实现会回收旧消息并级联删除 ACK；如果 ACK 回调恰好落在这个窗口，`SqliteAckService.recordAck` 会抛 `NullPointerException`。在本 bench 中：
   - 该异常不参与 payload 完整性/送达率判断；
   - 若堆栈匹配 `SqliteAckService.recordAck`，归入 `known_server_warnings` / `known_warning_count`，不影响 `status`；
   - 其他服务端异常仍会使 `status=measurement_incomplete`。
   当前课程代码已为缺失的 ACK 记录增加空值检查。
2. **订阅回调连接**：客户端的服务端回调连接不在公开的 `getServerConnections()/getClientConnections()` 中。为了不修改 Ripple 源码，bench 在测试 driver 的 classpath 前放置了一个观察版 `ripple.client.core.tcp.ClientChannelInitializer`，它与 发行包注册完全相同的处理器，只在四个处理器返回后通知 `bench.Bridge`。Ripple 的 JAR 和源码没有被修改。
3. **客户端固定连接 server-1**：这是为了在受控拓扑中单独观察下行，不是 的默认选点策略。它不影响 `compact`/`packedFrame`/`frameCompression` 的协议路径；但它让 batch 主要出现在 server-1 → server-2/3 的服务端复制链路上。
4. **订阅者数量**：默认 1。`EqualDivisionClientDispatcher` 在客户端数量分到 3 组内时会直接 `SYNC`；更多订阅者时会有一部分收到 `DISPATCH_REQUEST`，而 `DISPATCH_REQUEST` 不带正文压缩。为了单独展示 `frameCompression`，默认用 1 个订阅者。
5. 抓包只在 veth/loopback 上，不等同于物理链路；`frame_bytes` 包含 TCP 头和 ACK。报告应同时给出 TCP 载荷和净载荷口径，不能宣称物理线速。

## 复现注意

- 结果目录里的 `config.json` 记录 `git_commit`、`source_sha256`、`jar_sha256`、依赖 JAR 指纹、bench 工具指纹和随机种子。
- 需要固定小王子文本：默认使用 `../Ripple/Ripple/ripple-common/src/test/resources/little-prince-en.txt`（103,613 B，UTF-8）。
- 不同 arm 的构建、JAR 和拓扑必须一致；只有 `wire_arm` 和场景参数变化。
- suite 结果为 1 次重复的快速核对；正式报告建议 `--repeats 3` 并检查 `suite-report.md` 中的压缩/批量校验行。
