# Ripple v2.2 客户端选点重构报告

**对照基线：** `v2.2` 重构前的 `b8f68f0`。**范围：** 客户端如何为一个配置项选择服务端节点、使用该节点的连接，以及订阅和退订如何使用这个结果。

**结论：原来的策略模式不必换掉。** 它已经让程序可以在普通哈希和负载均衡之间选择。真正的问题在于：两套策略重复实现相同的步骤，客户端还替负载均衡策略做了一部分决策。此次重构**在外层保留策略模式，在两个哈希策略内部引入模板方法模式**，同时修复三个可复现的选点错误和一处相关的订阅归属问题。

## 1. 原来的代码怎么选节点？

Ripple 客户端要访问一个配置项，例如应用 `shop` 的键 `taxRate`。客户端先看看自己是否记得这个键上次用了哪个节点，必要时选一个节点，再拿该节点的连接发送请求。

**选择模式的地方在 `Main`，不是在哈希函数里面。** `Main` 读取 `-DnodeSelector`，默认 `hashing`，也可显式指定 `loadbalance`。它创建对应的选点器，通过构造方法交给 `RippleClient`。两种选点器原本都实现 `NodeSelector.selectNodeToConnect(...)` 接口。启动配置与这个装配方式在重构后保留，见 [Main.java](../ripple-client/src/main/java/ripple/client/Main.java#L50)。

| 模式 | 哈希生成哪些候选 | 哪些候选可以抽选 | 如何选出一个 |
| --- | --- | --- | --- |
| `hashing` 普通哈希 | 由 `Hashing` 根据应用名、键及节点列表生成 | 哈希返回的全部候选 | 随机选一个 |
| `loadbalance` 负载均衡 | 同上 | 通常只用主候选；某个主候选 CPU 超过阈值后开放备用候选 | 在允许的范围内随机选一个 |

表中「主候选」「备用候选」只是对**本次哈希候选列表**的划分，不是集群的主从关系。负载均衡模式的第二项规则属于选点器，但「缓存的节点是否需要重选」原本由客户端自己另行判断。

## 2. 具体发现了什么问题？

下面的位置均指重构前 `b8f68f0` 的源码；行号不与新文件混用。

| 旧代码位置 | 触发方式与原结果 | 问题类型 |
| --- | --- | --- |
| `RippleClient.java:454–456`：取出 CPU 值后直接与 `double` 阈值比较 | 节点尚未返回 CPU 数据时，`Map.get` 返回 `null`。Java 把 `Double` 拆成 `double` 时抛 `NullPointerException`，路由失败。 | **边界条件遗漏**：没有定义「未知 CPU」怎么处理。 |
| `RippleClient.java:450–468`：先保存 A 到局部变量，重选只改缓存 | 已缓存 A；A 超过阈值后策略选出了 B。调试时看到缓存已是 B，本次返回的却仍是 A 的连接。 | **状态一致性错误**：缓存与实际请求使用不同的选点结果。 |
| `LoadBalancedSelector.java:74–91`：用 `size - 1` 限制主候选数 | 只有 A 时，主候选数被压成 `0`，最后对空列表执行 `get(0)`，抛 `IndexOutOfBoundsException`。普通模式也没有专门处理零候选。 | **边界条件遗漏**：需要区分无候选和只有一个候选。 |
| `RippleClient.java:383–400`：订阅用连接发送、另读路由缓存记录节点；退订重新选点 | 若订阅在 A、普通路由后来改为 B，退订可能发给 B，而服务端订阅是按节点维护的。订阅时若实际连接与再读到的缓存不同，还可能从一开始就记错归属。 | **状态职责混淆**：普通请求的路由不是已有订阅的归属。 |
| `RippleClient.java:454–461`、`LoadBalancedSelector.java:26–44`、`Main.java:120–123` | 客户端用 `instanceof` 和强转识别负载均衡策略；策略又持有整个客户端来读取 CPU；构造客户端之后还要补一次 `setRippleClient`。 | **职责分散、双向耦合**：同一阈值判断分布在两处，新增有类似能力的策略不容易只改选点器。 |
| `HashingBasedSelector.java:38–41`、`LoadBalancedSelector.java:71–91` | 两边各写一次「哈希生成候选」「随机抽选」。要统一空列表处理或抽选规则，容易只改到其中一处。 | **流程重复**：策略间真正不同的是候选资格与缓存复用规则。 |

旧逻辑中最容易看出问题的一段，可以简化为：

```java
NodeMetadata node = cache.get(item);  // A
if (overloaded(node)) {
    cache.put(item, selectAgain());   // 缓存变为 B，局部变量仍是 A
}
return channelFor(node);              // 本次还是用 A
```

所以，**不是「用了不好的设计模式」导致所有问题**。空值、越界和局部变量未更新，都是能单独修的程序错误；模式调整解决的是更上游的结构问题：谁负责完整的选点决策，以及公共步骤应该放在哪里。此次同时做了结构调整和行为修复，后者由测试分别验证。

## 3. 重构用了哪两个模式？

| 模式 | 用通俗的话说 | 在 Ripple 中对应什么 |
| --- | --- | --- |
| **策略模式（保留）** | 有几套可替换的做法；先选一个做法，业务代码之后只通过统一接口调用它。核心是调用方持有一个策略对象。 | `Main` 按配置创建一个 `NodeSelector`；`RippleClient` 通过接口询问「这次应该用哪个节点」。它不再为负载均衡做类型判断。 |
| **模板方法模式（新增）** | 父类固定步骤顺序，留出明确的步骤给子类定制。核心是继承以及由父类调用子类的钩子。 | `AbstractHashingNodeSelector.resolveNode(...)` 是 `final`，固定「先判断能否复用；否则哈希、筛选、检查、随机抽选」。子类只覆盖需要变化的步骤。 |

### 类关系：改动前后对比

实线箭头表示调用或持有，虚线箭头表示实现接口，空心三角表示继承。类图只展示选点相关关系。

**改动前：两个子策略各写一份流程，负载策略和客户端互相知道对方。**

```mermaid
classDiagram
    direction TB
    RippleClient --> NodeSelector : 调用选点
    HashingBasedSelector ..|> NodeSelector
    LoadBalancedSelector ..|> NodeSelector
    HashingBasedSelector --> Hashing : 生成候选
    LoadBalancedSelector --> Hashing : 生成候选
    RippleClient ..> LoadBalancedSelector : 检查类型和阈值
    LoadBalancedSelector --> RippleClient : 读取 CPU
```

**改动后：两个策略共用一个模板；客户端只向接口询问目标。**

```mermaid
classDiagram
    direction TB
    RippleClient --> NodeSelector : 传缓存和 CPU 查询
    AbstractHashingNodeSelector ..|> NodeSelector
    HashingBasedSelector --|> AbstractHashingNodeSelector
    LoadBalancedSelector --|> AbstractHashingNodeSelector
    AbstractHashingNodeSelector --> Hashing : 统一生成候选
    class AbstractHashingNodeSelector {
        <<abstract>>
        +resolveNode()
        #shouldReuseCachedNode()
        #eligibleCandidates()
    }
```

### 新代码怎么工作？

1. [RippleClient.resolveServerNode](../ripple-client/src/main/java/ripple/client/RippleClient.java#L446) 把缓存节点、候选所需的节点列表和一个只读的 CPU 查询函数交给 [NodeSelector](../ripple-client/src/main/java/ripple/client/core/NodeSelector.java#L21)。选点器不再持有客户端，也不需要拿到可修改的 CPU 表。
2. [模板方法](../ripple-client/src/main/java/ripple/client/core/AbstractHashingNodeSelector.java#L38) 先问 `shouldReuseCachedNode(...)`。普通哈希策略默认复用；[负载均衡策略](../ripple-client/src/main/java/ripple/client/core/LoadBalancedSelector.java#L44) 仅在**已有 CPU 样本且严格大于阈值**时触发重选。
3. 需要重选或还未缓存时，父类执行「哈希生成候选 → 调 `eligibleCandidates(...)` 筛选 → 检查是否为空 → 随机抽一个」。普通模式不筛，负载模式按候选前缀和 CPU 样本确定抽选范围。空范围会抛出包含应用名和键的 `IllegalStateException`，不再从空列表里抽选。
4. `RippleClient` 通过路由缓存的 `compute` 更新这个键的映射，并把**这次计算返回的同一个节点**交给通道查找，而不是再读一次缓存。默认使用的并发映射保证单个键的计算与更新是原子的；获取或新建连接发生在计算结束之后。
5. [订阅和退订](../ripple-client/src/main/java/ripple/client/RippleClient.java#L382) 单独处理订阅归属。订阅记录与发送使用同一个节点；退订优先找订阅记录中的节点，只有没有记录时才沿用普通路由。切换普通路由不会主动迁移已有订阅。

**举例。** 哈希给出 `[A, B, C, D]`，备用比例 `0.5`、CPU 阈值 `0.8`。普通模式在四个节点里抽，不查询 CPU。负载均衡模式需要选新节点时，若 A、B 没有 CPU 数据或都没有高于 `0.8`，只在 `[A, B]` 抽；若 A 的 CPU 达到 `0.9`，抽选范围变成 `[A, B, C, D]`。若本来缓存 A、重选恰好得到 B，缓存和本次使用的连接都会指向 B。**开放备用不意味着剔除 A，也不保证一定会选中 B。**

## 4. 改造效果、取舍与范围

| 效果 | 具体体现 |
| --- | --- |
| 选点更可靠 | 未采样不再崩溃；只有一个候选时仍可选；没有候选时得到明确的错误；重选当次即用返回的目标。 |
| 公共规则只需维护一处 | 两种模式共用哈希调用、空结果检查和抽选。若将来统一修改抽选机制，不用分别改两个策略。 |
| 规则更容易测试 | 测试可以直接输入固定候选及 CPU 查询函数，不需要启动整个客户端或搭建集群来验证候选范围。 |
| 策略接口继续可替换 | 原三参数方法仍是唯一抽象方法，已有三参数 Lambda 可继续用。新策略若不遵循「哈希后抽选」流程，可以直接实现 `NodeSelector`，无需继承模板。 |

需要留意以下边界：

- 多个候选时，保留旧规则「至少留一个备用」，所以配置 `backupRatio=0` 仍会留一个备用；新增「至少一个主候选」的保护，因此 `backupRatio=1` 时仍能有一个主候选。只有一个候选时不再划分主备，直接允许该节点参加。正常多候选配置保留原有候选顺序和阈值语义。
- 旧的三参数入口没有 CPU 参数。对内置负载均衡策略直接调用它时，按无样本处理；需要考虑实时样本时用 `resolveNode(...)`。原来为负载均衡策略补装客户端的 `setRippleClient(...)` 接口已移除，项目内调用点已更新。
- 此处新增一个基类及两个钩子，阅读时需同时理解父类和具体策略。路由计算也进入了并发缓存的原子更新路径，策略应该短小、不能在其中做网络操作。这次验证的是行为正确性和职责划分，不是吞吐量，也不意味着已解决重连、不可达节点摘除或订阅确认与迁移。
- 冲突合并不在本次范围内。[`LastWriteWinsResolver`](../ripple-common/src/main/java/ripple/common/resolver/LastWriteWinsResolver.java#L43) 的 `long` 时间差被转为 `int`，可能导致较大时间差的排序溢出；空历史直接取首项也是独立的边界错误。两者应单独修复，并不是选点模式能解决的问题。

## 5. 验证结果

| 用例组 | 实际验证 |
| --- | --- |
| [NodeSelectorTest](../ripple-client/src/test/java/ripple/client/core/NodeSelectorTest.java) · 5 项 | 普通模式保留所有候选且不查询 CPU；缺样本、低于和等于阈值、仅备用超阈值均不开启备用；主候选超阈值时开放备用；验证单候选、主备比例边界和空候选诊断。 |
| [RippleClientRoutingTest](../ripple-client/src/test/java/ripple/client/RippleClientRoutingTest.java) · 4 项 | 原三参数 Lambda 对同一键只选一次；缺样本及等于阈值时复用缓存；确定性制造 A → B 后，检查本次返回的是 B 的连接，而不只检查缓存；路由后续改变时，退订请求仍发送到原订阅节点。 |
| 现有测试 · 18 项 | 公共协议测试 `CompactWireTest` 12 项、服务端通道测试 `NettyServerTest` 6 项，一起通过。 |

**实测：27 项全部通过，0 失败。** 当前环境的 `PATH` 未提供 Maven，因此用 JDK 21 的 `javac --release 8` 将三个模块的源码和测试重新编译到临时目录，再用 JUnit 4.13.1 的 `JUnitCore` 运行上述四个测试类。路由测试使用内存 SQLite、预置通道和记录发送内容的测试通道，不依赖真实集群；未运行 Maven 打包或集群压测。

有 Maven 的环境可从仓库根目录运行 `mvn -pl ripple-client -am test` 验证客户端和公共模块，或运行 `mvn test` 加上服务端模块。
