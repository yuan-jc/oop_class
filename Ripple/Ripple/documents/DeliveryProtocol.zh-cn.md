# Ripple 2.4 服务端交付抽象工厂

本轮以 `a3bbb83` 为优化前参考，已把参数化模式工厂改为实际产品与流划分组合；完整的真实类名矩阵、前后 UML、调用链、扩展步骤及复核方法见 [交付工厂重构前后对比](DeliveryFactoryRefactoring.zh-cn.md)，本轮验证见 [验证记录](DeliveryFactoryRefactoring.validation.txt)。下面的 2.3 基线和原验证文件描述首轮交付的历史起点。

基线为本机本地分支 `2.3` 的实际头 `38e9a68`（docs: detail batch replication and record measurements）。独立工作树 `%USERPROFILE%/orca/workspaces/Ripple-versions/ripple-2.4-delivery` 从该提交创建精确名称 `2.4`，没有移动 2.3，没有推送或创建 PR。

## 产品矩阵与分层

| 具体工厂 | 发送产品 DeliverySender | 接收产品 DeliveryReceiver | 确认产品 DeliveryConfirmation |
|---|---|---|---|
| OrderedDeliveryProtocolFactory | 每目标一个队列；成功 ACK 前仅发送队首 | 验证发送进程会话、来源节点、严格连续序号；拒绝空洞 | 仅 SUCCESS / DUPLICATED 确认 |
| UnorderedDeliveryProtocolFactory | 独立发送、独立重试，保持自然提交次序，不人为洗牌 | 交由原有持久化路径与 UUID 去重 | 仅 SUCCESS / DUPLICATED 确认 |
| KeyOrderedDeliveryProtocolFactory | 每目标、applicationName + key 一个队列 | 按相同应用与键维护独立进度 | 仅 SUCCESS / DUPLICATED 确认 |

三个具体工厂显式创建匹配的发送、接收产品；有序产品共享连续序列实现，通过 `TargetDeliveryStream` / `KeyDeliveryStream` 划分不同流，无序使用独立产品。所有工厂复用相同确认成功条件。`DeliveryManager` 持有节点生命周期状态，`ReplicationFactory` 继续负责 single/batch 聚合与逐请求响应跟踪，`WireProtocolFactory` 继续负责 v0/Packed 与紧凑编码。客户端订阅、分发器及客户端选点不变。

`Node.propagateMessage` 的同步提交区在消息持久化成功后，为目标队列分配顺序；该点在异步任务、Netty 调度与网络乱序之前。同一实例并发提交的顺序以这个提交区的进入及成功持久化次序为准，不以调用线程创建时间或时间戳为准。失败的本地提交不分配序号。目标 B、C 独立确认与推进；没有全体屏障或跨来源共识。

## 交付与故障行为

ordered / key-ordered 使用独立消息类型 25，信封包含模式、发送进程会话 UUID、流序号和原始 SYNC 内容。接收方不取本机发送默认模式来解释信封，三种模式均能识别；未知模式、无效序号、额外字节明确报错。旧节点不认识类型 25，不能把有序请求作为普通 SYNC 静默执行。

发送队列不会因为写入网络而前进。只有远端持久化成功或已持久化的重复响应才能释放队首。失败响应、丢 ACK、断线均保留队首与原序号，Tracker 周期重试驱动原队列，不从它无序的 ACK 枚举重建有序流。接收方不缓存空洞请求，而返回 STORAGE_FAILURE；失败不推进进度。队首成功但 ACK 丢失时，同序号、同消息 UUID 返回 DUPLICATED，后继可继续。更早的过期序号保守拒绝，不重新应用。

key-ordered 使用应用名长度前缀拼接应用名和键，避免 `a/bc` 与 `ab/c` 相撞。某键持久化失败不会释放该键后继，其他键仍可发送和确认。unordered 不设前序依赖，其批内某项失败不会阻挡其他项。

有序接收任务和确认后的 Tracker 写入运行在节点工作执行器上；Netty 事件循环不等待队首 ACK、重连或重试，不使用阻塞队列等待。接收任务最多 4096 个；每目标待确认请求最多 4096 个，每目标键流最多 4096 个；接收进度表每模式最多 4096 条流，不驱逐仍需保序的旧状态。达到上限拒绝新工作并返回失败，不制造序号空洞或无限乱序缓存。键流用尽后，即使队列已清空，也需要运维排空并重启会话；这是一项明确的吞吐与资源限制。容量检查采取保守策略，某目标队列满时可能拒绝整个本地提交。

## 拓扑、兼容与边界

全部目标使用 unordered 时仍走原 Overlay，并保留原普通 SYNC、single、batch 与批内逐项确认行为。启用任一有序目标的来源采用直接 fanout：向 Overlay 的 ACK 收集目标在提交点入队，跳过 Overlay 多跳转发；其中 unordered 目标也使用标识为 unordered 的类型 25 信封。所有交付信封在接收后仅持久化、通知客户端，不再次经 Overlay 转发。这避免一条旁路把后继提前送到同一目标。A 可以对 B ordered、对 C unordered 或 key-ordered，各目标独立。

因此，混合或有序部署要求 ACK 收集目标均为 2.4 且可由来源直接连接，不能依赖多跳中继绕过不可直达节点。该模式增加源节点连接与流量。保证范围是单个来源进程对已登记目标的更新提交顺序；不同来源之间不保证顺序，不承诺全局一致性、全局时钟顺序或值合并顺序。运行期间更改拓扑和交付模式不受支持，配置修改需在排空后重启。

batch 与有序模式可以同时配置。为避免批内部分失败越过前序，交付信封始终由聚合层按单条发送，保留匹配的 DeliveryCodec；不会拆掉信封退回普通 SYNC。默认 unordered 继续受 batchPeers 白名单控制并得到原批量收益。交付信封暂不做载荷压缩；v0/Packed 与紧凑字段编码均支持，原普通 SYNC 压缩行为不变。

序号、待发队列、会话和接收进度只在内存中。发送进程重启会建立新会话，新提交从 1 开始；旧 Tracker 持久化记录不会重新注入有序队列，也不会自动保证恢复交付，需人工核对未确认记录并做数据修复。接收进程重启失去进度：已有会话大于 1 的序号将失败，不能静默跳过；发送端也应排空/协调重启或进行运维修复。未实现持久化交付日志、会话迁移、故障切换接管或跨重启严格顺序。生产部署须把这些作为恢复限制，而非宣称已验证的全局顺序。

## 配置优先级

全局：`-Dripple.delivery.mode` > `RIPPLE_DELIVERY_MODE` > 当前工作目录（模块目录会回退仓库根）的 `ripple.properties` 中 `ripple.delivery.mode` > `unordered`。值只接受小写 `ordered`、`unordered`、`key-ordered`，空值和拼写错误抛 IllegalArgumentException。

每目标：`-Dripple.delivery.peer.<id>` > properties 中同名属性 > 全局模式。目标覆盖不设专用环境变量。节点第一次登记目标时固定该目标工厂；全局模式在 Node 构造时校验，目标覆盖在目标登记/首次提交前校验。非法值不会退回默认值。属性文件每进程加载一次。

```properties
ripple.delivery.mode=unordered
ripple.delivery.peer.2=ordered
ripple.delivery.peer.3=key-ordered
```

## 可运行 PowerShell 示例

在仓库根运行，PATH 需包含 Java 与 Maven。先打包并解压运行依赖：

```powershell
mvn -B package
New-Item -ItemType Directory -Force run-server | Out-Null
tar -xf ripple-server/target/ripple-server-publish.tar.gz -C run-server
```

在三个 PowerShell 窗口分别启动下面命令，节点 1 为 A，节点 2/3 为 B/C，关闭进程可用 Ctrl+C。命令使用原 Main 支持的参数，properties 保持默认 v0 wire 即可。

```powershell
# A：B 严格有序，C 按键有序；JVM 属性覆盖环境变量与 properties
$env:RIPPLE_DELIVERY_MODE = 'unordered'
java '-Did=1' '-Daddress=127.0.0.1' '-DapiPort=3001' '-DuiPort=8001' '-DstorageLocation=a.sqlite' '-Dprotocol=star' '-Dnodes=1:127.0.0.1:3001,2:127.0.0.1:3002,3:127.0.0.1:3003' '-Dripple.delivery.mode=ordered' '-Dripple.delivery.peer.3=key-ordered' -cp 'run-server/ripple-server.jar;run-server/lib/*' ripple.server.Main

# B
java '-Did=2' '-Daddress=127.0.0.1' '-DapiPort=3002' '-DuiPort=8002' '-DstorageLocation=b.sqlite' '-Dprotocol=star' '-Dnodes=1:127.0.0.1:3001,2:127.0.0.1:3002,3:127.0.0.1:3003' -cp 'run-server/ripple-server.jar;run-server/lib/*' ripple.server.Main

# C
java '-Did=3' '-Daddress=127.0.0.1' '-DapiPort=3003' '-DuiPort=8003' '-DstorageLocation=c.sqlite' '-Dprotocol=star' '-Dnodes=1:127.0.0.1:3001,2:127.0.0.1:3002,3:127.0.0.1:3003' -cp 'run-server/ripple-server.jar;run-server/lib/*' ripple.server.Main
```

使用浏览器打开 `http://127.0.0.1:8001` 提交更新，通过 B/C 页面观察复制。

自动化故障复现不需要手工启停：

```powershell
mvn -B -pl ripple-server -am '-Dtest=DeliveryProtocolTest,ReplicationProtocolTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
mvn -B test
mvn -B package
```

`DeliveryProtocolTest` 使用真实 Node 提交、SYNC 持久化处理、编码/解码与 Netty EmbeddedChannel，确定性注入乱序、存储失败、丢响应、替换连接和 Tracker 重试；同时验证有序接收移出网络线程。`ReplicationProtocolTest` 保留原 single/batch、白名单、逐项失败与重试覆盖。EmbeddedChannel 连接替换不是真实网络分区或整机崩溃测试；未验证跨主机、进程恢复与性能收益。验证结果见 `DeliveryProtocol.validation.txt`。
