# Ripple 2.3：服务端复制批量同步

## 启用与回滚

服务端 `Node` 创建时选定工厂，配置修改后须重启。模式优先级：JVM `-Dripple.sync.mode` > 环境变量 `RIPPLE_SYNC_MODE` > `ripple.properties` 的 `ripple.sync.mode` > `single`。模式仅接受小写 `single` 或 `batch`（允许周围空白）；空值及其他值均会报错，不会静默降级。允许列表 `ripple.sync.batchPeers` 支持 JVM `-D` 覆盖文件配置，默认为空。列表为逗号分隔的 `host:API端口`（IPv6 用 `[地址]:端口`），只在 `batch` 模式下解析。

**两个条件同时满足才会发送批量请求**：本机选择 `batch`，且连接的远端地址（Netty `getHostString()`）和 API 端口精确命中允许列表。推荐使用与节点列表一致的固定数字地址；端口不匹配、地址表示不同、列表为空或未知旧节点均走逐条。该列表是运维对远端能力的明确声明，不是自动协商或身份认证；不要加入负载均衡后可能连到旧节点的端点。先把接收端升级为 2.3 并启动 `batch` 模式（允许列表可为空），再在发送端加入该端点。回滚接收端前，应先从所有发送端移除其端点并重启，或把发送端切回 `single`。本机 `batch` 不意味着远端支持；错误地把旧端点加入列表不会自动降级。

构建 `mvn -B package`，解压服务端发行包，在包含 `ripple-server.jar` 与 `lib/` 的目录分别运行以下命令（先启动 2，再启动 1；无须开启 Packed）：

```powershell
java '-Dripple.sync.mode=batch' '-Did=2' '-Daddress=127.0.0.1' '-DapiPort=3002' '-DuiPort=4002' '-DstorageLocation=node-2.db' '-Dnodes=1:127.0.0.1:3001,2:127.0.0.1:3002' -jar ripple-server.jar
java '-Dripple.sync.mode=batch' '-Dripple.sync.batchPeers=127.0.0.1:3002' '-Did=1' '-Daddress=127.0.0.1' '-DapiPort=3001' '-DuiPort=4001' '-DstorageLocation=node-1.db' '-Dnodes=1:127.0.0.1:3001,2:127.0.0.1:3002' -jar ripple-server.jar
```

等价地，在 PowerShell 执行 `$env:RIPPLE_SYNC_MODE = 'batch'` 后省略 `-Dripple.sync.mode=batch`。示例只启用节点 1 → 节点 2 的批量发送；反向也启用时，给节点 2 加 `-Dripple.sync.batchPeers=127.0.0.1:3001`。

## 实现基线和工厂映射

- 原实现基线：Ripple 2.2，`86e51a95bf7aa96f78c95cc63338fe851ad780b9`；批量实现：`21faa9ea5fcff2ee92291effc676c8d33e6bd27d`。可用 `git diff 86e51a9 21faa9e` 查看改动。下方字节对照在同一个 2.3 提交上切换 `single`/`batch`，控制线格式和样本不变，不是拿两个提交做性能对跑。
- 服务端 `tcp/replication/ReplicationFactory.java` 是抽象工厂；同文件的两个包内具体工厂如下。`Node` 持有一次选定的工厂，`tcp/ServerChannelInitializer.java` 每连接创建发送器和接收处理器；队列和待确认状态属于连接，由其事件循环管理。

| 模式 / 具体工厂 | 发送器产品（抽象：`ReplicationSender`） | 接收器产品（基本类：`ReplicationReceiver`） |
| --- | --- | --- |
| `single` / `SingleReplicationFactory` | `SingleReplicationSender`：逐条发 | `ReplicationReceiver`：只注册逐条请求处理 |
| `batch` / `BatchReplicationFactory` | `BatchReplicationSender`：仅命中远端且符合大小/操作约束时排队，其他逐条 | `BatchReplicationReceiver`：保留逐条处理并注册批量处理；工厂另注册 `SyncBatchCodec` |

- `batchPeers` 只限制本机**发出**批量；接收器注册不查此列表。解析会去掉各项首尾空白、合并重复项；非空列表中的空项（包括末尾逗号）、无括号 IPv6、非 1–65535 端口或端口前导零会报错。匹配是字符串比较，不作 DNS 别名、大小写或 IPv6 表示归一化。
- 上表的代码在 `ripple-server/src/main/java/ripple/server/` 下。`tcp/replication/SyncBatch.java` 定义批次信封，`SyncBatchCodec.java` 复用 common 的 `SyncRequestEncoder/Decoder` 正文方法（不带每条 `fromId`）。common 的 `WireProtocolFactory` 仍负责选择并安装 v0/Packed 成帧和编解码组件；复制工厂只为该服务端 pipeline 补充复制策略和可选的类型 24，不替代原线协议工厂。

## 端到端数据流

| 环节 | 2.2 基线 | 2.3（两模式共用确认语义） |
| --- | --- | --- |
| 首次同步 | `Node.propagateMessage` 持久化成功、源节点初始化追踪进度后，拓扑转发 `doSyncWithServer → Api.sync → SYNC_REQUEST`；调用后直接记 ACK | 同一拓扑路径改走 `doSyncWithServer → Node.replicate → Api.syncRequest → ReplicationSender.send`；逐条发或按连接组批，不在发送时记 ACK |
| 重试 | `Tracker.retry → retrySending → Api.sync`，按待确认节点查连接，调用后记 ACK | `Tracker.retry → retrySending → Node.replicate`，和首发共用产品；不可达跳过，缺消息/节点元数据也跳过 |
| 接收 | 解码普通请求 → `SyncRequestHandler → Node.propagateMessage` → 逐条 `SyncResponse` | 逐条沿用旧路径；批量先解码整个信封，再按线序用同一个 `SyncRequestHandler` 逐条还原消息、持久化并生成各自响应，逐条写后一起 flush |
| 确认 | `SyncResponseHandler` 只记日志，复制进度不等结果 | `ReplicationSender.channelRead` 在本连接按请求 UUID 取出待确认项，只有 `SUCCESS` / `DUPLICATED` 才回调 `Tracker.recordAck`；无匹配响应继续交原 handler。若本地有追踪记录则更新对应节点；否则在源节点非本机且有可用连接时，沿用 `Api.ack` 将持久化消息 UUID 和确认节点通过 `ACK_REQUEST` 转发给源节点 |

`Node.replicate` 每次生成新请求 UUID、保留持久化消息 UUID 和原始源节点 ID，仅在新请求上把 `fromId` 设为本节点，不改原消息。服务端向客户端推送仍用 `Api.sync`，客户端到服务端也仍用原协议，不参与批量和该复制确认表。2.2 已有逐条响应，可与 2.3 逐条互通；远端升级不会改写 2.2 自己的记账语义。更早版本对 2.2 引入的 `STORAGE_FAILURE` 兼容限制仍适用。

## 批次格式、顺序和故障边界

- 独立消息类型 `SYNC_BATCH_REQUEST = 24`（Packed 类型字段 5 位）；正文为 **1 B 无符号条数 + 4 B 共享 fromId + 连续条目**，没有每条长度前缀。条目沿用普通同步正文的字段编码：请求 UUID、持久化消息 UUID、操作、应用、键、时间戳、源节点 ID；更新带值，删除不带值，增量更新带基础消息 UUID、原子操作和值。共享 `fromId` 在解码后回填给每条。批量正文不置压缩位；v0/Packed/compact 原有对端匹配要求不变。Packed 仍用 4 B 帧头、20 位正文长度（约 1 MiB 上限）；批次另受下述更小限制。
- 线上批次 2–64 条、正文 ≤16 KiB（含 count 和 fromId，不含应用帧头）、每条正文 ≤512 B。发送器以 v0 条目正文长度作上界；不支持的操作、超过上界的条目和未命中端点的尝试走普通请求；普通帧压缩逻辑未改。解码校验正文长度、条数、条目大小和操作，拒绝余留数据；整帧解码成功后才交持久化，坏信封不会先应用前半批。
- 首条入队安排 10 ms 的事件循环定时任务；达到 64 条立刻 flush，下一条会超正文预算、`fromId` 改变或下一条须逐条发送时先 flush 已有积压，再处理新条目。只有一条的尾批仍发普通 `SYNC_REQUEST`。同连接按队列/线序处理，不承诺跨连接、跨线程或重试之间的全局顺序。
- 批内不是事务；一条失败不回滚其他条。批处理捕获单条运行时异常，发该请求的 `STORAGE_FAILURE`，再继续下一条。无批级 ACK；写成功不代表远端持久化。写失败、失败响应、入表后 5 秒超时和断线都不记 ACK；单连接最多 4096 个待确认尝试（含排队），满时拒绝本次尝试，由 Tracker 按原有周期处理未确认项。新尝试使用新请求 UUID，旧响应不能确认新尝试。
- 本地关闭尽力 flush，不等待确认；对端断开时取消定时器、使待发项失败并清空关联状态。已持久化但响应丢失仍可能重试，按持久化消息 UUID 去重；不承诺网络 exactly-once。

## 可复测结果

从仓库根目录运行（本次使用实现提交 `21faa9e`；文档提交不改实现）：

```powershell
mvn -B -pl ripple-server -am '-Dtest=ReplicationProtocolTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
mvn -B -pl ripple-common '-Dtest=WireProtocolFactoryTest' test
mvn -B -pl ripple-common '-Dtest=CompactWireTest' test
```

2026-12-04 本机 Windows 11 amd64 / Microsoft OpenJDK 21.0.7 / Maven 3.9.11。分别通过 6、2、13 个测试，均无失败、错误或跳过。[测量输出摘录](BatchReplication.measurements.txt) 保留原始 `REPLICATION`、`WIRE` 和 `WIRE_RESULT` 行。`WIRE` 是独立的普通 PUT 帧编码示例（同一请求 v0 69 B、Packed 44 B），`WIRE_RESULT` 是独立的普通 Packed 帧压缩实验（口径见[帧压缩文档](FrameCompression.zh-cn.md)）；两者不是批量复制样本，不计入下表。

**批量对照。** `ReplicationProtocolTest` 用实际 `WireProtocolFactory`、编码器/解码器和 `EmbeddedChannel`；每个线格式下，逐条与批量发送同一组 32 条 `update`（`app/key`、值 `v0` 至 `v31`，UTF-8 2–3 B，条目各有请求和消息 UUID）。v0 三个开关 `packedFrame/compact/frameCompression` 均关闭；Packed+compact 三者均开启，但普通更新的值不到 512 B 压缩门槛，批次也不压缩，因此两组均无实际压缩。测试的接收端按条返回合成的成功响应，用于测量真实编码输出，不把数据库用时算入结果。累计 `ByteBuf.readableBytes()`，含应用帧头，不计拓扑额外 ACK 转发。变化量为 batch − single，百分比以 single 为分母。

| 线格式 | 方向 | single（B） | batch（B） | 变化（B） | 变化（%） |
| --- | --- | ---: | ---: | ---: | ---: |
| v0 | 请求 | 4214 | 3936 | −278 | −6.60% |
| v0 | 响应 | 1472 | 1472 | 0 | 0.00% |
| v0 | 双向合计 | 5686 | 5408 | −278 | −4.89% |
| Packed + compact | 请求 | 2358 | 2111 | −247 | −10.47% |
| Packed + compact | 响应 | 672 | 672 | 0 | 0.00% |
| Packed + compact | 双向合计 | 3030 | 2783 | −247 | −8.15% |

**时间口径。** 虚拟时钟冻结后，在 32 条测试中推进至 9 ms 并运行到期任务，无输出；再推进 1 ms 后 flush，验证的是调度阈值。墙钟另以两条 Packed+compact 小更新，解冻嵌入式时钟，从调用发送前开始用 `System.nanoTime()` 计时，主动轮询嵌入式事件循环至本地编码输出；本次单样本 **54.186 ms**。包含本机发送和调度/轮询开销，不是远端响应时间，也不是延迟分布、上限或 SLA。吞吐未做跨主机测量；无 TCP/IP 开销、TCP 包数或真实网络延迟结论。低速流量可能只有排队而无节省，批满不必等定时器。

**历史回归与打包（非本次复测）。** 实现提交 `21faa9e` 的原实现记录（实现 worker 汇报及本机临时日志 `ripple-23-tests.log`、`ripple-23-package.log`）显示，`mvn -B clean test` 和 `mvn -B package` 均成功，各 57 个测试（common/server/client 为 27/15/15，含新增 6 个复制测试），打包生成 server/client 的 `target/*-publish.tar.gz`。两次历史墙钟单样本分别为 54.992 ms 和 50.461 ms；本次没有重跑全量回归或打包。
