# Ripple 2.4 消息交付工厂重构前后对比

## 参考与范围

优化前参考为 `a3bbb833b866c0377a4d90621e6cd90057452149`（下文简写 `a3bbb83`），不是首轮从 2.3 开始的参考。开始工作时核实本独立工作树 HEAD 正是该提交、本地分支为 `2.4`、工作区干净。本轮只修改此工作树中的交付协议、复制确认接线、交付测试和本文档；存储实现及其 UML 不在本轮范围。

目标是消除模式字符串控制业务行为的参数化工厂。结果是两套实际发送/接收实现，加上两种有实质作用的流划分产品；三个具体工厂必须显式创建成套产品。有序算法无需复制两份，模式名和 wire ID 只在注册、配置及协议边界出现。没有声称吞吐、延迟或内存使用得到量化改善。

## 优化前：工厂只有名称，行为仍集中分支

`OrderedDeliveryProtocolFactory`、`UnorderedDeliveryProtocolFactory` 和 `KeyOrderedDeliveryProtocolFactory` 只覆写 `mode()`。继承的 `DeliveryProtocolFactory.createSender/createReceiver` 分别调用 `new DeliverySender(mode())`、`new DeliveryReceiver(mode())`。因此所谓产品族实际是同一个类加字符串参数。

| 具体工厂 | 优化前真实发送类 | 优化前真实接收类 | 行为在哪里决定 |
|---|---|---|---|
| OrderedDeliveryProtocolFactory | DeliverySender("ordered") | DeliveryReceiver("ordered") | 发送器、接收器和管理器判断字符串 |
| UnorderedDeliveryProtocolFactory | DeliverySender("unordered") | DeliveryReceiver("unordered") | 同上 |
| KeyOrderedDeliveryProtocolFactory | DeliverySender("key-ordered") | DeliveryReceiver("key-ordered") | 同上 |

另外，`DeliveryReceiver` 反向调用 `DeliveryProtocolFactory.select(mode, null, null).createConfirmation()`；`ReplicationSender.channelRead` 直接创建 `DeliveryConfirmation`，没有使用交付工厂的确认产品。`DeliveryManager` 固定持有三个具体接收器，用模式字符串三选一；`DeliveryCodec` 又独立维护两方向的模式名/数字转换。

```mermaid
classDiagram
    DeliveryProtocolFactory <|-- OrderedDeliveryProtocolFactory
    DeliveryProtocolFactory <|-- UnorderedDeliveryProtocolFactory
    DeliveryProtocolFactory <|-- KeyOrderedDeliveryProtocolFactory
    DeliveryProtocolFactory : mode() String
    DeliveryProtocolFactory : createSender()
    DeliveryProtocolFactory : createReceiver()
    DeliveryProtocolFactory --> DeliverySender : new(mode)
    DeliveryProtocolFactory --> DeliveryReceiver : new(mode)
    DeliverySender : mode String
    DeliverySender : lane / submit / pump branches
    DeliveryReceiver : mode String
    DeliveryReceiver : receive branches
    DeliveryReceiver --> DeliveryProtocolFactory : select(mode) reverse dependency
    DeliveryManager --> DeliveryReceiver : three fields and mode selection
    ReplicationSender --> DeliveryConfirmation : directly constructs on ACK
    DeliveryCodec : duplicated mode name to ID branches
```

## 优化后：成套产品与共享序列基础设施

| 具体工厂 / 名称 / wire ID | 发送产品 | 接收产品 | 流划分产品 | 入队、放行、失败及恢复差异 |
|---|---|---|---|---|
| UnorderedDeliveryProtocolFactory / unordered / 0 | UnorderedDeliverySender | UnorderedDeliveryReceiver | 无序不需要划分产品；共用空 lane | 所有待发项独立尝试；普通路径保留原 SYNC；直接 fanout 时才包信封；接收直接应用；Tracker 可以重新提交 |
| OrderedDeliveryProtocolFactory / ordered / 1 | SequencedDeliverySender | SequencedDeliveryReceiver | TargetDeliveryStream | 每目标单流；只有队首可发送；成功确认后放行；接收维护连续进度；缺失内存序列时拒绝从 Tracker 重建 |
| KeyOrderedDeliveryProtocolFactory / key-ordered / 2 | SequencedDeliverySender | SequencedDeliveryReceiver | KeyDeliveryStream | 每目标、应用与键一条流；失败只阻塞同流；不同流独立；进度和重试规则复用连续序列实现 |

三个工厂各自覆写 `createSender(Executor)`、`createReceiver()`；两个有序工厂显式给发送与接收注入相同的流划分规则。`TargetDeliveryStream.key` 返回空流名，`KeyDeliveryStream.key` 返回应用名长度前缀、应用名与键的组合。接收侧还加上来源节点与发送会话，从而不混淆不同来源或会话。

这不是把字符串换成 enum/switch：`UnorderedDeliverySender` 与 `SequencedDeliverySender` 分别实现 `prepare`、`maySend`、`requiresDirectDelivery`、`retryTracked`，实际控制信封、放行和恢复；`UnorderedDeliveryReceiver` 与 `SequencedDeliveryReceiver` 分别控制直接应用和连续进度检查。全局有序与按键有序共享一个连续序列算法，差异由流划分对象产生。流划分并非装饰性类：同一算法换成按应用划分时，同应用不同键也会互相阻塞，测试已经证明。

`DeliverySender` 的 final 公共操作共享容量、队列登记、消息 UUID 去重、会话生命周期、五秒尝试间隔、连接检查、显式重试和确认后的移除。共有 ACK 释放顺序始终是先记录 Tracker 进度，再删除 pending 和 lane 项，再 pump；记录失败保留项以供安全重复重试。没有复制三份队列或定时器。

`DeliveryConfirmation` 仍为 final，所有协议的成功条件固定为 `SUCCESS` 或 `DUPLICATED`。工厂创建的实例进入发送产品，随 `ReplicationSender.Attempt` 传给连接层；接收序列产品也由工厂注入确认对象来决定是否推进进度。无序接收不维护进度，因此不创建无作用的确认依赖。保留的三参数 `ReplicationSender.send` 兼容入口也通过配置工厂取得确认产品；实际交付路径使用显式注入的四参数版本。

```mermaid
classDiagram
    DeliveryProtocolFactory <|-- OrderedDeliveryProtocolFactory
    DeliveryProtocolFactory <|-- UnorderedDeliveryProtocolFactory
    DeliveryProtocolFactory <|-- KeyOrderedDeliveryProtocolFactory
    DeliveryProtocolFactory : createSender(Executor)*
    DeliveryProtocolFactory : createReceiver()*
    DeliveryProtocolFactory : createConfirmation()
    DeliveryProtocolFactory : mode()*
    DeliveryProtocolFactory : wireId()*
    DeliverySender <|-- UnorderedDeliverySender
    DeliverySender <|-- SequencedDeliverySender
    DeliveryReceiver <|-- UnorderedDeliveryReceiver
    DeliveryReceiver <|-- SequencedDeliveryReceiver
    DeliveryStream <|.. TargetDeliveryStream
    DeliveryStream <|.. KeyDeliveryStream
    OrderedDeliveryProtocolFactory --> SequencedDeliverySender : creates with TargetDeliveryStream
    OrderedDeliveryProtocolFactory --> SequencedDeliveryReceiver : creates with TargetDeliveryStream
    KeyOrderedDeliveryProtocolFactory --> SequencedDeliverySender : creates with KeyDeliveryStream
    KeyOrderedDeliveryProtocolFactory --> SequencedDeliveryReceiver : creates with KeyDeliveryStream
    UnorderedDeliveryProtocolFactory --> UnorderedDeliverySender : creates
    UnorderedDeliveryProtocolFactory --> UnorderedDeliveryReceiver : creates
    SequencedDeliverySender --> DeliveryStream : partitions lanes
    SequencedDeliveryReceiver --> DeliveryStream : partitions progress
    DeliveryProtocolFactory --> DeliveryConfirmation : creates
    DeliverySender --> DeliveryConfirmation : injected
    SequencedDeliveryReceiver --> DeliveryConfirmation : injected
    DeliverySender --> ReplicationSender : send with confirmation
    ReplicationSender --> DeliveryConfirmation : uses Attempt product
    DeliveryProtocols o-- DeliveryProtocolFactory : unique name and ID
    DeliveryManager --> DeliveryProtocols : configuration and ID lookup
    DeliveryManager o-- DeliveryReceiver : registered ID map
    DeliveryCodec --> DeliveryProtocols : boundary validation
```

`DeliverySender` 持有所属工厂仅用于创建信封时携带协议名称与 ID，不反向调用 select，也不根据名称决定行为。`DeliveryRequest.mode` 保留为只读描述字段，供现有调用方和诊断使用；运行分派使用 `protocolId`。其工厂构造入口允许扩展产品构造信封，未注册 ID 或名称/ID 不匹配仍在编码边界被拒绝。

## 配置与协议注册

`DeliveryProtocols` 是不可变注册表。构造时拒绝重复名称、重复 ID、空名、带边缘空白的名字和无效 ID；wire ID 为 0–255。默认映射严格保持 `unordered=0`、`ordered=1`、`key-ordered=2`。配置解析只做名称查表，不再在工厂写模式 switch。非法配置不降级。

全局优先级仍为 JVM 属性 > `RIPPLE_DELIVERY_MODE` > properties > unordered。每目标覆盖仍为 `ripple.delivery.peer.<id>` 的 JVM 属性 > 同名 properties > 全局，沿用 `RippleConfig` 的文件加载与覆盖规则。节点创建时验证全局模式；目标首次登记时固定对应发送产品。三个兼容静态方法 `DeliveryProtocolFactory.select/configured/configuredDefault` 都委托默认注册表，没有第二套规则。

`DeliveryCodec` 编码时验证名称/ID 配对，解码先按 ID 查注册表，再读取载荷。`DeliveryManager` 从注入或默认注册表一次创建所有接收产品，接收按 ID 查 map；未知 ID 抛异常，绝不落入 unordered。Netty 安装入口保留原异常到失败响应的处理；普通 SYNC 的 `receiveUnordered` 是旧线格式兼容边界，不是根据默认模式猜测接收协议。

## 典型调用链对照

优化前发送：`Node.propagateMessage` → `DeliveryManager.submit`（模式比较/补信封）→ `DeliverySender.submit/pump`（模式比较/入队与放行）→ `ReplicationSender.send` → `ReplicationSender.channelRead`（new 确认对象）→ callback → `DeliverySender.acknowledge`。

优化后发送：`Node.propagateMessage` → `DeliveryManager.submitOrderedTargets/submit` → 注册表配置工厂 `createSender(executor)` → 发送产品 `prepare/maySend` → 共有 `DeliverySender.pump` → `ReplicationSender.send(channel, request, confirmation, callback)` → `Attempt.confirmation.accepted` → 工作执行器 → 共有 `acknowledge` → `Tracker.recordAck` → 删除并放行。

优化前接收：`DeliveryCodec`（独立数字转字符串）→ `DeliveryManager.install`（模式三选一）→ `DeliveryReceiver.receive`（模式比较、拼流名）→ `SyncRequestHandler` → 持久化；接收器构造时还反向 select 工厂。

优化后接收：`DeliveryCodec`（注册表查 ID）→ `DeliveryManager.install` → `receive`（已注册 ID → 既有接收产品）→ `UnorderedDeliveryReceiver` 或 `SequencedDeliveryReceiver` + `DeliveryStream` → `SyncRequestHandler` → 原持久化路径 → 工厂注入确认产品判定进度 → 原 `SyncResponse`。没有修改存储实现。

优化后重试：`Tracker.retry` → `DeliveryManager.retry` → 共有发送重试基础设施；Tracker 逐项恢复入口 → `sender.retryTracked`。无序产品执行重新提交，有序产品仅 pump 已保留的序列项，缺失则记录恢复限制。管理器不再识别模式名。

## 分支与耦合点的可复核变化

这里统计显式决定协议行为或名称匹配的表达式，不统计循环、资源检查、配置优先级或错误处理，也不是整体圈复杂度或性能测量。`a3bbb83` 的三个业务类共有 12 个模式字符串判断，重构后为 0。仍保留必要的边界验证和多态产品内部的队首/序号判断。

| 位置 | a3bbb83 | 重构后 |
|---|---|---|
| DeliverySender | lane 1、信封选择 1、发送放行 1，共 3 处模式字符串判断 | 0；产品钩子与流划分 |
| DeliveryReceiver | unordered 分支、无序信封校验、模式匹配、key 分支，共 4 处 | 抽象类及具体产品中模式字符串判断 0；保留 1 处协议 ID 匹配校验 |
| DeliveryManager | 补信封 1、direct 1、Tracker 恢复 1、接收分派 2，共 5 处 | 0；产品方法与接收 ID map |
| DeliveryCodec | 编码 2 个模式名条件、解码 2 个数字映射条件 | 模式映射条件 0；增加 1 处名称/ID 配对验证，查表拒绝未知 ID |
| DeliveryProtocolFactory.select | 3 个 switch case 注册具体工厂 | 0 个模式 case；注册表名称查找，具体工厂仍需注册一次 |
| DeliveryReceiver 构造 | 1 次反向 select 工厂 | 0；构造注入 |
| ReplicationSender.channelRead | 1 处直接 new DeliveryConfirmation | 0；使用 Attempt 内携带的工厂产品 |
| DeliveryManager 接收依赖 | 3 个具体工厂硬编码构造 + 三选一 | 遍历已注册工厂创建产品 + ID 查找，无具体工厂依赖 |

复核可在仓库根执行（路径前缀均为 `ripple-server/src/main/java/ripple/server/tcp`）：

```powershell
git show a3bbb83:ripple-server/src/main/java/ripple/server/tcp/delivery/DeliverySender.java
git show a3bbb83:ripple-server/src/main/java/ripple/server/tcp/delivery/DeliveryReceiver.java
git show a3bbb83:ripple-server/src/main/java/ripple/server/tcp/delivery/DeliveryManager.java
git diff a3bbb83 -- ripple-server/src/main/java/ripple/server/tcp/delivery
git diff a3bbb83 -- ripple-server/src/main/java/ripple/server/tcp/replication/ReplicationSender.java
rg -n 'equals|switch|select\(|createConfirmation|new DeliveryConfirmation' ripple-server/src/main/java/ripple/server/tcp/delivery ripple-server/src/main/java/ripple/server/tcp/replication/ReplicationSender.java
```

业务差异被移到少数产品方法，并非所有条件都被消除；例如序号缺口、队首门控、direct 拓扑路径和资源上限判断仍然必要。注册表新增少量类与对象，是可维护性上的取舍，没有以行数更少或更快作为结论。

## 增加一个协议需要改什么

优化前：增加工厂名称和 select case；修改 `DeliverySender` 的 lane、信封、放行条件；修改 `DeliveryReceiver` 的分支与流规则；修改 `DeliveryManager` 固定接收器和分派、可能还要改 direct 与 Tracker 条件；修改 `DeliveryCodec` 两方向映射。很容易遗漏一处，让工厂创建的发送和接收不匹配。

优化后：实现一个 `DeliveryProtocolFactory`，选唯一名称和空闲 wire ID，显式创建成套产品；如果只是连续有序流的划分不同，在 delivery 包内实现 `DeliveryStream` 并复用 `SequencedDeliverySender/Receiver`；若确认前放行或接收算法确实不同，则实现抽象产品的必要操作。将工厂加入 `DeliveryProtocols` 的默认注册集合一次，并新增语义与兼容性测试。既有三个工厂、管理器、复制发送器和 Codec 的分派逻辑无需修改。确认成功条件及基础设施仍共享。若需要全新载荷结构，需另外扩展编解码；当前复用仅适用于既有交付信封。

测试中的第四协议 `application-ordered` / ID 37 用独立注册表注入 `DeliveryManager` 和 `DeliveryCodec`，工厂通过计数型流划分及接收替身证明实际使用产品；不加入生产默认集合，也不占用默认协议 ID。生产中 `Node` 和通用安装入口仍使用默认注册表，部署扩展需要在该集合登记并使双方认识协议；不承诺运行时热插件发现或配置热切换。

## 验证与保留限制

`DeliveryProtocolTest` 原 11 项扩为 15 项，新增工厂产品使用与第四协议扩展、唯一映射/未知 ID/错误配对拒绝、所有模式 ID 与匹配接收产品、三模式多态恢复行为。扩展测试贯穿管理器发送、真实复制 Attempt 确认对象、Codec、安装的接收处理器与真实持久化路径，并验证按应用流的跨键阻塞和跨应用独立推进。确认对象身份通过测试内反射检查，没有为测试增加生产探针。

既有测试继续覆盖模式配置优先级及逐目标覆盖、single/batch、v0/Packed+compact、两目标独立、同键/跨键与应用名无碰撞、失败不推进、重试、丢 ACK 重复、连接替换、乱序拒绝、4096 待发上限和接收工作执行器。全量 Maven `test` 和 `package` 的结果、测试数量和构件路径见 [本轮验证记录](DeliveryFactoryRefactoring.validation.txt)。

保留原有语义与限制：只保证单来源进程对目标的流顺序；混合/有序来源沿用直接 fanout，目标需可达且支持类型 25；普通 unordered 保留 Overlay 及旧 SYNC；交付信封不做有序合批或载荷压缩。资源上限仍为每目标 pending/lane 4096、每接收有序协议流表 4096、并发接收任务 4096，流状态不驱逐。保序失败阻塞同流，没有累计 ACK，没有跨重启持久化、会话迁移、全局排序或拓扑变化处理。运行期切换配置或拓扑仍需排空并协调重启。EmbeddedChannel 故障模拟不能替代真实多机网络分区、进程崩溃及恢复测试；本轮没有性能基准或性能提升结论。

完整文档路径：`%USERPROFILE%/orca/workspaces/Ripple-versions/ripple-2.4-delivery/documents/DeliveryFactoryRefactoring.zh-cn.md`。
