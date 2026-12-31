# Ripple 带宽评测结果

- 原始测量批次 `20261221-190045-suite-7aa83`，源码提交 `85dfe4b`
- 每个实验臂重复次数：1
- 服务端存储后端：按场景设置（memory）
- 服务端拓扑：每服务端独立 netns + veth 桥接；客户端固定连接 server-1
- 链路口径：subscriber veth 双向 + publisher veth 双向 + 各 server veth 到其他 servers 的出向；每个包只在一个抓包点计入
- 限速：仅 server-1 到订阅者 IP 的下行；客户端固定连接 server-1

> 说明：默认矩阵是 1 次重复的快速冒烟/对比，不是置信区间实验；需要统计稳定性时用 `--repeats 3` 或更多。`known` 告警是 原实现在消息回收与 ACK 回调竞态下的已知 `SqliteAckService.recordAck` NPE，经过内容/投递校验后不计入测量完整性；所有其它服务端异常仍会使状态变为 `measurement_incomplete`。

## small：小消息 256 B：compact / packedFrame / batch

参数：payload=structured, size=256 B, rate=200.0/s, duration=5.0 s, subscribers=1, servers=3, storage=memory

| arm | n | status | submitted | 总链路 B/条 | Δ总链路 | 订阅下行 B/条 | Δ下行 | 服务端间 B/条 | Δ服务端间 | 送达率 | 发送中送达率 | P50 ms | P99 ms | 压缩帧(traffic/cluster) | batch 帧 | drain s | known |
|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| baseline | 1 | complete | 926 | 2236.8 | - | 463.8 | - | 1151.0 | - | 100.0% | 100.0% | 2.0 | 6.7 | 0/0 | 0 | 0.1 | 0 |
| compact | 1 | complete | 921 | 2236.5 | 0.0% | 463.8 | -0.0% | 1150.7 | 0.0% | 100.0% | 100.0% | 2.0 | 9.0 | 0/0 | 0 | 0.1 | 0 |
| packed | 1 | complete | 929 | 1937.0 | 13.4% | 405.6 | 12.5% | 984.6 | 14.5% | 100.0% | 100.0% | 1.0 | 6.0 | 0/0 | 0 | 0.1 | 0 |
| full | 1 | complete | 926 | 1761.1 | 21.3% | 405.9 | 12.5% | 808.3 | 29.8% | 100.0% | 100.0% | 1.0 | 43.7 | 0/0 | 670 | 0.1 | 0 |

批量校验：full 臂 cluster pcap 中平均出现 670.0 个 `SYNC_BATCH_REQUEST` 帧，批量路径生效。

说明：`MessageEncoder` 在 `packedFrame=false` 时通过 `TypeHelper.withV0Body` 强制 v0 布局，因此 `compact` 臂单独开启 `ripple.wire.compact` 不会改变线格式；`packed` 臂同时开启 `packedFrame=true` 与 `compact=true`，其相对 baseline 的节省是帧头合并（每帧 1 B）与 compact 字段瘦身的合计。若要把两者分开，需要额外增加 `packedFrame=true, compact=false` 的臂（当前最小矩阵未包含）。

## text：小王子 1 KiB：compact / packedFrame / frameCompression

参数：payload=little-prince, size=1024 B, rate=20.0/s, duration=5.0 s, subscribers=1, servers=3, storage=memory

| arm | n | status | submitted | 总链路 B/条 | Δ总链路 | 订阅下行 B/条 | Δ下行 | 服务端间 B/条 | Δ服务端间 | 送达率 | 发送中送达率 | P50 ms | P99 ms | 压缩帧(traffic/cluster) | batch 帧 | drain s | known |
|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| baseline | 1 | complete | 100 | 5615.9 | - | 1298.2 | - | 2860.9 | - | 100.0% | 100.0% | 3.0 | 6.0 | 0/0 | 0 | 0.0 | 0 |
| compact | 1 | complete | 100 | 5573.0 | 0.8% | 1298.2 | 0.0% | 2818.0 | 1.5% | 100.0% | 100.0% | 3.0 | 21.0 | 0/0 | 0 | 0.0 | 0 |
| packed | 1 | complete | 100 | 5274.1 | 6.1% | 1240.6 | 4.4% | 2652.0 | 7.3% | 100.0% | 100.0% | 3.0 | 5.0 | 0/0 | 0 | 0.0 | 0 |
| compress | 1 | complete | 100 | 3758.8 | 33.1% | 734.7 | 43.4% | 1643.5 | 42.6% | 100.0% | 100.0% | 4.0 | 8.2 | 101/202 | 0 | 0.0 | 0 |

压缩校验：compress 臂 subscriber 链路 pcap 中平均出现 101.0 个带压缩位的帧，压缩路径生效。

## text-cap：小王子 1 KiB + 128 kbit/s 订阅下行限制

参数：payload=little-prince, size=1024 B, rate=20.0/s, duration=10.0 s, subscribers=1, servers=3, storage=memory, bandwidth=128kbit

| arm | n | status | submitted | 总链路 B/条 | Δ总链路 | 订阅下行 B/条 | Δ下行 | 服务端间 B/条 | Δ服务端间 | 送达率 | 发送中送达率 | P50 ms | P99 ms | 压缩帧(traffic/cluster) | batch 帧 | drain s | known |
|---|---:|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| baseline | 1 | complete | 199 | 5538.6 | - | 1265.8 | - | 2816.9 | - | 100.0% | 70.4% | 2276.0 | 5213.0 | 0/0 | 0 | 4.8 | 0 |
| compress | 1 | complete | 199 | 3762.7 | 32.1% | 736.2 | 41.8% | 1645.4 | 41.6% | 100.0% | 100.0% | 3.0 | 14.0 | 200/400 | 0 | 0.0 | 0 |

限速校验：该场景 bandwidth=128kbit。关注 drain_duration_s、delivery_ratio_during_send 和 `sync` 阶段下降；默认 drain 会等到全部送达，因此最终 delivery_ratio 可能都为 1.0。
