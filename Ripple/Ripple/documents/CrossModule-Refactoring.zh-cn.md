# Ripple v2.2：跨模块缺陷修复与设计模式重构报告

**范围：** 本轮针对前一次审查列出的四项问题，涉及 `ripple-client`、`ripple-server` 和 `ripple-common`。原先的客户端选点策略和订阅归属重构保留，不把本轮四项修复说成一次全仓库改写。

下面的「旧代码」和「新代码」摘录关键逻辑，省略不相关的日志和样板代码；类名和方法名可在项目中直接搜索。

## 一、改之前看到什么，改之后有什么不同

| 部位 | 修改前的症状 | 修改后的效果 | 问题类型与处理方式 |
| --- | --- | --- | --- |
| 服务端写入与传播 | SQLite 没有插入消息，接口仍可报成功，并开始通知和同步 | 只有本次确实写入成功才启动这些操作；失败与重复分别处理 | 错误处理和状态一致性；抽取共用写入规则 |
| 客户端与服务端的报文翻译 | 双方各维护一套映射；客户端有两种消息选错了解码器 | 共享的 22 种消息各定义一次编码器与解码器，双方共用 | 重复配置、定义漂移；采用注册表（Registry） |
| 客户端连接 | 已断开的连接可能被复用；连接失败可能得到不可用通道；旧回调可能清掉新连接 | 只复用活跃连接；重叠请求共享一次建连；失败可再次发起连接 | 生命周期、并发和线程边界；抽取管理器并注入连接策略 |
| 冲突合并 | 相差 30 天时可读到旧值；空历史直接取首元素会崩溃 | 安全比较时间；空历史保持现值；原有删除与增量语义保留 | 数值溢出和边界条件；修正已有策略的实现 |

## 二、先确认消息写入，再启动传播

**源码入口：** `Node.propagateMessage`、`MessagePersistence.store`、客户端 `SyncRequestHandler` 与 `DispatchRequestHandler`。

### 原来为什么会报错结果

服务端原来先查消息 UUID，再调用 `applyMessageToStorage`。这个方法返回 `void`，而且没有检查 `newItem`、`newMessage` 的布尔返回值。结果是「调用过数据库」被当成「数据库写成功」。故障复现时，内存 SQLite 的触发器拒绝插入 `message` 行，实际未存入消息，旧实现仍返回 `SUCCESS`。

```java
// 旧：写入方法不把数据库的执行结果告诉调用者。
this.applyMessageToStorage(message);
// 随后照常初始化 ACK、通知订阅者并提交同步任务。
// …
return Result.SUCCESS;
```

### 现在怎么做

```java
// 新：传播之前先看共用写入组件给出的结果。
Result result = MessagePersistence.store(this.getStorage(), message);
if (result != Result.SUCCESS) {
    if (result == Result.STORAGE_FAILURE) {
        LOGGER.warn("[Node {}] Could not persist message {}.", this.getId(), message.getUuid());
    }
    return result;
}
// 只有走到这里才初始化 ACK、通知已有订阅者、提交同步任务。
```

`MessagePersistence` 给出三个结果：UUID 已存在是 `DUPLICATED`；写入确实成功是 `SUCCESS`；既没写入、也查不到已存在的消息是 `STORAGE_FAILURE`。如果建配置项失败会回查一次，避免把刚被另一条请求建好的配置项当成故障；如果插入消息失败，同样会回查 UUID，以区分其他请求已写入与真正失败。

同一写入规则也用于客户端接收 `SYNC` 和 `DISPATCH`。`DISPATCH` 的本地写入失败时返回 `success=false`，并不启动转发；但消息**已存在**并不证明指定的收件人已经收到过，所以重复的 `DISPATCH` 仍可触发转发。这和服务端对重复 `SYNC` 不再传播，是两个不同的业务决定。

**通俗版：** 快递站以前是「扫了一下条码就通知客户包裹已入库」，即使入库系统拒绝也照发通知。现在先看入库系统的回执：已入库、此前就入过、没入成功，三种情况分开处理。

**验证：** 模拟配置项写失败和消息写失败，均无本地 ACK 记录、无订阅通知、无同步任务提交。成功后同 UUID 再到达，不会产生第二次通知或任务。本机 TCP 另验证了客户端 `SYNC` 与 `DISPATCH` 的失败响应。

**边界：** 配置项和消息是两次写入，不是一个数据库事务。消息写失败时，先前成功创建的配置项可能保留，但失败消息不应被当成已入库。源节点已有同步代码仍可能在发送请求后记远端 ACK，`SyncResponseHandler` 本轮仍只记录响应；本次保证的是**本地写入失败不启动传播**，不是端到端复制确认或失败自动重试。

## 三、共享编解码：从两份手工配置改为注册表

**源码入口：** `ClientChannelInitializer.initChannel`、`ServerChannelInitializer.initChannel`、`MessageCodecRegistry.registerCommon`。

### 原来为什么配错

客户端和服务端各维护 22 种共享消息的编解码关系，也就是各有 44 条共享注册。服务器另有节点间 ACK 的编解码。两边本应一致的条目里，客户端实际出现了下面两处错配：

```java
// 旧：响应按请求读，一种请求又按对应的响应读。
messageDecoder.registerDecoder(MessageType.DISPATCH_RESPONSE, new DispatchRequestDecoder());
messageDecoder.registerDecoder(MessageType.GET_CLIENT_LIST_REQUEST, new GetClientListResponseDecoder());
```

消息种类对了，读取字段的规则却不对，可能导致读错字段或解码失败。是否影响某条业务链路，还取决于客户端在那条路径上是否收到这两种方向的消息。

### 注册表怎么选编码器和解码器

```java
// 新：相同 MessageType 的写法和读法在同一行定义。
register(encoder, decoder, MessageType.DISPATCH_RESPONSE, new DispatchResponseEncoder(), new DispatchResponseDecoder());
register(encoder, decoder, MessageType.GET_CLIENT_LIST_REQUEST, new GetClientListRequestEncoder(), new GetClientListRequestDecoder());

// 客户端和服务端初始化器都调用这一句：
MessageCodecRegistry.registerCommon(messageEncoder, messageDecoder);
```

注册表以 `MessageType` 为键，初始化时把对应的编码器和解码器分别登记到通道组件。**运行时不是人工选择解码器：** 入站数据里的类型编号确定 `MessageType`，`MessageDecoder` 用该类型查到登记好的解码器。业务处理器仍由各端自由装配；如相同 `SYNC_REQUEST`，服务器负责存入并向其他节点传播，客户端负责存本地副本。

```text
修改前
ClientChannelInitializer ── 自己配置共享编解码 ──> 客户端 Encoder / Decoder
ServerChannelInitializer ── 再配置一遍共享编解码 ──> 服务端 Encoder / Decoder

修改后
ClientChannelInitializer ─┐
                          ├──> MessageCodecRegistry ──> 共享消息的编码器/解码器对
ServerChannelInitializer ─┘
各初始化器 ──> 各自的业务 Handler（服务器专用的 ACK 仍在服务器装配）
```

**通俗版：** 两个窗口都要认同一套表格。原来各抄一本手册，其中一本把「回执」标成「申请」，照着看一定读错。现在两边共用一份手册，但每个窗口收到表格后做什么，仍由各自职责决定。

**效果与代价：** 修掉两处已发现的错误，并从两份映射收敛为一份；新增共享消息时不会只记得在一端登记。共用表不能保证每次映射都写对，因此保留实际编解码测试。它是按键建立集中映射的 Registry，不是模板方法；本次也没有合并两端各异的业务流程。

**验证：** 在传统帧和 packed frame 下都让两种出错消息实际编码，再读回并校验具体消息类、UUID、`success` 或名单签名；两种帧也都验证了三个 `SYNC` 结果码。

## 四、连接管理：利用策略注入分开「怎么连接」和「何时复用」

**源码入口：** `ClientConnectionManager.connect`、`RippleClient.doConnect`、`ClientMessageHandler`、`DispatchRequestHandler.dispatchMessage`。

### 原来为什么有坏连接和竞态

```java
// 旧：通道非空就被当作可用；两类对端各写一遍判断与缓存。
Channel channel = this.getServerConnections().get(nodeMetadata);
if (channel == null) {
    this.getServerConnections().put(nodeMetadata, this.doConnect(nodeMetadata.getAddress(), nodeMetadata.getPort()));
}
return this.getServerConnections().get(nodeMetadata);
```

`doConnect` 用 `CountDownLatch` 等回调，但回调执行只代表「尝试结束」，不代表连通。原代码不检查 `future.isSuccess()`，异常路径还可能返回 `null`，而 `ConcurrentHashMap` 不接受 `null` 值。`ClientMessageHandler` 根据路由缓存猜测对端，再参与写连接表；关闭时先查后按键删除，旧通道的迟到回调可能删掉新通道。即便用了并发 Map，这些分开的读、改、写也不会自动变成一个原子操作。

### 现在谁来负责连接

```java
// 新：主动连接方式作为策略传入，两种对端复用同一管理器逻辑。
private final ClientConnectionManager<NodeMetadata> serverConnections = new ClientConnectionManager<>(this::doConnect);
private final ClientConnectionManager<ClientMetadata> clientConnections = new ClientConnectionManager<>(this::doConnect);
```

```java
// 新：复用前检查活跃状态；重叠调用用 putIfAbsent 争用同一个建连位置。
CompletableFuture<Channel> existing = connecting.putIfAbsent(peer, attempt);
if (existing != null) {
    return existing.thenApply(channel -> channel);
}

// 建连回调里，仅成功且活跃的通道入表；关闭回调只移除它登记的那一条。
if (future.isSuccess() && future.channel().isActive()) {
    Channel channel = future.channel();
    connections.put(peer, channel);
    channel.closeFuture().addListener(closed -> connections.remove(peer, channel));
    // 随后完成本次共享的建连结果。
}
```

生产代码用 Netty `Bootstrap` 建连；测试用可控的 `ChannelFuture` 模拟连接拒绝、成功和关闭。**选择在创建管理器的地方发生**：`this::doConnect` 是生产策略，测试构造管理器时显式传自己的 `Connector`。业务请求不再选择连接算法，只告诉管理器要联系谁。两种对端分表保存；入站通道可以直接收发报文，但不会仅凭对端临时端口被当成出站缓存项。连接管理器是生命周期管理组件，只有可替换的 `Connector` 属于策略做法；整体不是通用连接池。

```text
修改前
RippleClient ── 自行连接、等待并更新 Map
ClientMessageHandler ── 根据路由猜对端，同时更新相同的 Map

修改后
RippleClient ──> ClientConnectionManager ──> Connector（生产：Netty 建连；测试：可控结果）
                         └── 负责缓存、共享建连、按原通道移除
ClientMessageHandler ──> 处理消息与连接日志，不再读写连接缓存
```

### 为什么同时改了 DISPATCH 名单查询

原来网络回调里会重新选服务器，并可能阻塞等待连接；而名单签名对应的数据是**发送本条 DISPATCH 的服务器**保存的。新流程是「先把待转发消息排队，再沿原连接异步查名单」。收到响应时，写入名单缓存和取走待发队列在同一临界区完成，防止响应与入队交错。后续向收件人发消息用异步建连，不再为每个名单临时建线程池。普通同步调用保留同步入口，但不能在 Netty 工作线程上等待未完成的连接。

```java
pending.computeIfAbsent(signature, ignored -> new ConcurrentLinkedQueue<>()).offer(msg);
// …离开同步块后，在发送 DISPATCH 的原连接上发 GET_CLIENT_LIST。
Api.getClientListAsync(source, signature).addListener(result -> {
    // 写请求失败时清理对应排队项并记录日志。
});
```

**通俗版：** 两个人同时要打给同一个分机，不必各拨一次；已经接通就共用，没接通就报告失败。旧电话迟来的挂断通知不能挂掉刚建立的电话。问名单也是直接问刚打来电话、手里有名单的人，不挂断后再猜该问谁。

**验证和边界：** 测试覆盖重叠请求只建一次连接、拒绝后下次可重新建连、旧连接关闭不影响替代连接；本机 TCP 验证了原连接查名单、空名单处理和出站连接复用与替换。连接在取出后仍可能断开，因此异步转发记录建连或发送失败；本轮没有加入自动重发、等待名单响应的超时回收或最终投递保证。

## 五、最后写入优先：保留策略接口，修正策略实现

**源码入口：** `MessageBasedResolver`、`LastWriteWinsResolver.merge`。

```java
// 旧：两个 long 时间戳做差，再截断成 int。
List<AbstractMessage> messages = new ArrayList<>(history);
messages.sort((one, other) -> (int) (other.getLastUpdate().getTime() - one.getLastUpdate().getTime()));
AbstractMessage wins = messages.get(0);
```

30 天是 `2,592,000,000` 毫秒，大于 `int` 可表示的最大正数 `2,147,483,647`。强转可让正负号变掉，排序就可能把旧记录排在前面。旧实现拿空列表的第一个元素还会抛 `IndexOutOfBoundsException`。

```java
// 新：空历史不改当前值；扫描时直接比较完整时间戳。
if (history.isEmpty()) {
    return;
}
Comparator<AbstractMessage> byTimestamp = Comparator.comparing(AbstractMessage::getLastUpdate);
AbstractMessage wins = history.get(0);
for (AbstractMessage candidate : history) {
    if (byTimestamp.compare(candidate, wins) > 0) {
        wins = candidate;
    }
}
```

**通俗版：** 要找最新的一张收据，逐张比较完整日期即可。不需要先把日期差塞进容量不足的数字格，也不用把所有收据排一遍。手里一张收据都没有，不代表要把当前值清空。

**效果与验证：** 找胜者只需线性扫描，不再复制并排序历史。相同时间戳继续取输入顺序中的第一条，仍不额外规定跨节点的并列裁决；删除消息胜出时仍清空值，增量更新仍按基准 UUID 合并。回归证实时间差 30 天时两种输入顺序都选到新值，空历史保持现值，并覆盖相同时间戳、删除和增量更新。

这是已有**策略模式**中的实现修复：调用方仍依赖 `MessageBasedResolver`，本轮没有更换冲突解决规则，也不为边界检查引入新的模式。

## 六、验证结果与上线注意点

| 用例 | 验证内容 | 结果 |
| --- | --- | --- |
| `NodePersistenceTest` | 两种 SQLite 写入失败、成功、重复、ACK/通知/同步任务门槛 | 3 项通过 |
| `LastWriteWinsResolverTest` | 30 天差、无历史、时间相同、删除与增量 | 4 项通过 |
| `MessageCodecRegistryTest` | 历史错配和三个 SYNC 结果，逐项覆盖传统帧与 packed frame | 3 项通过 |
| `ClientConnectionManagerTest` | 重叠调用、拒绝后的重试、旧回调清理 | 3 项通过 |
| `ClientDispatchIntegrationTest` | 本机 TCP 查名单、客户端写失败响应、真实出站连接复用与替换 | 传统帧 3 项通过，packed frame 同 3 项再跑均通过 |
| 原有选点、路由、帧和服务端连接测试 | `NodeSelectorTest`、`RippleClientRoutingTest`、`CompactWireTest`、`NettyServerTest` | 27 项通过 |

合计 **43 个不同测试通过**，另用 packed frame 重跑 3 个本机 TCP 用例。环境的 `mvn` 不在 PATH，用 JDK 21 的 `javac --release 8 -encoding UTF-8` 编译三个模块的源码和测试，并运行 JUnit 4。该 Windows 测试环境为 JDK selector 指定了 `-Djdk.net.unixdomain.tmpdir=F:\2026autumn`，packed TCP 重跑另加 `-Dripple.wire.packedFrame=true`。

**协议兼容性：** `SYNC` 的 `SUCCESS=0`、`DUPLICATED=1` 未改，新增 `STORAGE_FAILURE=2`。旧版接收方不认识 `2`，收到该失败回包时可能解码报错；处理 `SYNC` 的互通节点应协调升级客户端和服务器。这次没有做新旧版本协商或生产多节点压测，也不把本机 TCP 结果当成完全混部署兼容的证明。
