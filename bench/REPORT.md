# Ripple 带宽优化评测报告

2026 年 12 月 21 日的十组实验使用提交 `85dfe4bcd3a00888bd855e81bc2676e651ef5045`。数据采集早于策略重构和断网补发功能。第 9 章的故障测试与运行成本另见[期末报告](../期末汇报/Ripple带宽优化与面向对象设计报告（修订稿）.pdf)和[测试记录](../Ripple/Ripple/documents/DurableDelivery.validation.txt)。

- 环境：WSL2 Ubuntu 24.04，OpenJDK `1.8.0_514`，Python 3.12.3
- 拓扑：3 个服务端，每个服务端独立 netns + veth 桥接；1 个 publisher；1 个 subscriber 固定连接 server-1；`storage-backend=memory`
- 每个实验臂重复 1 次；所有 10 次运行 `status=complete`，内容无损坏，最终送达率均为 100%

详细图例和复现方法见 [README.md](README.md)；自动汇总见
[`suite-report.md`](archive/20261221-190045-suite-7aa83/suite-report.md) 和
[`suite-runs.csv`](archive/20261221-190045-suite-7aa83/suite-runs.csv)。

> 口径：字节数为链路层原始帧字节，按“每条实际提交消息”归一化；包含 Ethernet/IP/TCP 头、纯 ACK 和重传，不是纯 Ripple 应用帧字节。
> 这是单次重复的快速对照，不是统计置信区间实验。

## 实验臂

| arm | compact | packedFrame | frameCompression | sync.mode |
|---|---:|---:|---:|---|
| baseline | false | false | false | single |
| compact | true | false | false | single |
| packed | true | true | false | single |
| compress | true | true | true | single |
| full | true | true | true | batch（带 batchPeers） |

所有实验臂固定 `delivery.mode=unordered`。

## 结果

### 小消息 256 B（200 条/秒、5 秒）

| arm | 总链路 B/条 | Δ总链路 | 订阅下行 B/条 | Δ下行 | 服务端间 B/条 | Δ服务端间 | batch 帧 |
|---|---:|---:|---:|---:|---:|---:|---:|
| baseline | 2236.8 | - | 463.8 | - | 1151.0 | - | 0 |
| compact | 2236.5 | 0.0% | 463.8 | 0.0% | 1150.7 | 0.0% | 0 |
| packed | 1937.0 | 13.4% | 405.6 | 12.5% | 984.6 | 14.5% | 0 |
| full | 1761.1 | 21.3% | 405.9 | 12.5% | 808.3 | 29.8% | 670 |

- `full` 的 cluster pcap 中出现 **670 个 `SYNC_BATCH_REQUEST`**，批量路径生效。
- `full` 相对 `packed`：总链路约 **-9.1%**，服务端间约 **-17.9%**，订阅下行基本不变（405.6 → 405.9 B/条）。这体现了 batch 只作用于服务端间复制。
- `compact` 单独开启时与 baseline 基本相同是预期行为：`MessageEncoder` 在 `packedFrame=false` 时强制 v0 布局，`compact` 必须与 `packedFrame=true` 同时启用。因此 `packed` 的 13.4% 是“帧头合并 + compact 字段瘦身”的合计收益。

### 小王子 1 KiB（20 条/秒、5 秒）

| arm | 总链路 B/条 | Δ总链路 | 订阅下行 B/条 | Δ下行 | 服务端间 B/条 | Δ服务端间 | 压缩帧(traffic/cluster) |
|---|---:|---:|---:|---:|---:|---:|---:|
| baseline | 5615.9 | - | 1298.2 | - | 2860.9 | - | 0/0 |
| compact | 5573.0 | 0.8% | 1298.2 | 0.0% | 2818.0 | 1.5% | 0/0 |
| packed | 5274.1 | 6.1% | 1240.6 | 4.4% | 2652.0 | 7.3% | 0/0 |
| compress | 3758.8 | 33.1% | 734.7 | 43.4% | 1643.5 | 42.6% | 101/202 |

- `compress` 相对 `baseline`：总链路 **-33.1%**，订阅下行 **-43.4%**，服务端间 **-42.6%**。
- `compress` 相对 `packed`（两者只差正文压缩开关）：总链路再降约 **28.7%**，订阅下行再降约 **40.8%**，服务端间再降约 **38.0%**。
- subscriber 链路观察到 101 个、cluster 链路观察到 202 个带压缩位的帧，压缩真实发生。
- `compact` 单独运行与 baseline 的少量差异（0.8%）来自单次运行的控制流量/重传波动，不应当作 compact 单独起作用的结论。

### 小王子 1 KiB + 128 kbit/s 订阅下行（20 条/秒、10 秒）

| arm | 总链路 B/条 | 订阅下行 B/条 | Δ下行 | 发送中送达率 | 最终送达率 | P50 ms | P99 ms | drain s |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| baseline | 5538.6 | 1265.8 | - | 70.4% | 100.0% | 2276.0 | 5213.0 | 4.8 |
| compress | 3762.7 | 736.2 | 41.8% | 100.0% | 100.0% | 3.0 | 14.0 | 0.0 |

- 压缩后每条消息下行字节减少 **41.8%**，在相同的 128 kbit/s 下发送阶段送达率从 **70.4% → 100%**。
- 排空时间从 **4.8 s → 0 s**，P50 从 **2276 ms → 3 ms**，P99 从 **5213 ms → 14 ms**。

## 结论

1. 线格式瘦身主要通过 `packedFrame`（同时启用 compact）体现：256 B 小消息总链路字节约 **-13.4%**；`compact` 单独设置没有实际效果。
2. 正文压缩（`packedFrame=true + frameCompression=true`）对 1 KiB 小王子文本带来约 **-33.1%** 的总链路字节、**-43.4%** 的订阅下行字节；在 128 kbit/s 限速下发送阶段送达率从 70.4% 提升到 100%，P50 延迟从 2276 ms 降到 3 ms。
3. 批量同步仅作用于服务端间复制；256 B 高频率小消息上相对 `packed` 的服务端间字节约 **-17.9%**，订阅下行基本不变。
4. 本次复测与上一次（`20261218-162554-suite-fe310`）的结论一致；仍是单次重复，正式统计建议用 `--repeats 3` 或更多。

## 复现

```bash
# 从仓库根目录执行，使用当前源码重新测量
mvn -f Ripple/Ripple/pom.xml package
sudo bash bench/run.sh --repeats 1
```

## 已知局限

- 客户端固定连接 server-1；批量收益主要看 server-1→server-2/3，不代表所有拓扑。
- 默认 memory 存储；SQLite 下吞吐和延迟会被存储 I/O 主导，且当时的版本存在消息回收与 ACK 回调的已知竞态 NPE（bench 会记为 `known_server_warnings`）。
- 抓包位于 veth/loopback，不是物理链路；pcap 帧字节包含 TCP 头与 ACK。
- 默认 1 个订阅者；更多订阅者时 可能走 `DISPATCH_REQUEST`，而 DISPATCH 不带正文压缩。
- 当前没有单独 `packedFrame=true, compact=false` 的 arm，不能精确拆分帧头合并与 compact 字段各自收益。
