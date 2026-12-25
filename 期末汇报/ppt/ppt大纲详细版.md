# Ripple 弱网带宽优化 PPT 大纲（详细版）

> 对应文件：`ppt大纲.md` 的 10 页结构，新增正文压缩三页与批量协议第二页（共 13 页正文）。  
> 本文件只做“大纲 + 页面文案 + 讲稿 + 素材索引”，不直接生成 PPT。  
> 对比口径：**只对照“原来”和“修改后”**；统一使用“原来 / 修改后”，不出现版本号；所有素材已按此口径制作。  
> 素材目录：`ppt/assets/`；UML 源文件：`ppt/assets/puml/`；结果图由实测数据生成。

---

## 0. 使用说明与全局规范

### 0.1 页面节奏

- 正文建议 13 页，演示时长约 11–13 分钟；每页停留 35–65 秒。
- 第 1–2 页讲清“问题与目标”；第 3–11 页讲“方案、代码与设计”；第 12 页讲“验证”；第 13 页讲“设计复盘”。
- 每页只保留一个主结论。页面文字尽量短，详细解释放进讲稿；图、表、代码要足够大，方便后排阅读。

### 0.2 视觉规范

- 比例：16:9；主色：深蓝 `#183451`、青绿 `#126B68`、浅灰 `#F5F7FA`；强调色可用金色 `#C58B2A`。
- 字体：标题/正文用“微软雅黑”；代码用 `Consolas`。
- 图例色：黄色 `#FFE699` 表示已有类改动；绿色 `#C6E0B4` 表示压缩相关新增/兼容类；蓝色 `#BDD7EE` 表示打包帧相关新增类；紫色 `#D9C2E9` 表示批量复制新增类；青色 `#B2DFDB` 表示策略接口/实现；灰色 `#E7E6E6` 表示工厂/上下文。
- 图表风格：浅灰网格、无多余边框、深蓝/青绿对比；数据标签直接写在柱子上。
- 页脚：`Ripple 弱网带宽优化 · 原来 vs 修改后`；右下角页码。

### 0.3 素材总览

| 编号 | 素材 | 推荐用途 | 说明 |
|---|---|---|---|
| 01 | [assets/01-原来-消息传输时序图.png](assets/01-原来-消息传输时序图.png) | 第 3 页主图 | 原来的端到端发送流程与线格式 |
| 02 | [assets/02-原来-消息传输类图.png](assets/02-原来-消息传输类图.png) | 第 3 页备用图 | 原来的类关系；黄色为修改后涉及的类 |
| 03 | [assets/03-修改后-线格式与工厂类图.png](assets/03-修改后-线格式与工厂类图.png) | 第 5 页主图 | 两种线格式、工厂产品族与核心编码类 |
| 04 | [assets/04-修改后-压缩器位置时序图.png](assets/04-修改后-压缩器位置时序图.png) | 备选图（压缩器位置） | 标出 `ValueCodec` 在编解码链路中的位置 |
| 05 | [assets/05-修改后-消息编解码与线格式类图.png](assets/05-修改后-消息编解码与线格式类图.png) | 备选图（完整编解码类图） | 修改后完整编解码类图 |
| 06 | [assets/06-修改后-批量复制与策略类图.png](assets/06-修改后-批量复制与策略类图.png) | 备选图（旧批量方案） | 批量复制、`BatchPolicy` 与复制产品族 |
| 07 | [assets/07-修改后-消息传输时序图.png](assets/07-修改后-消息传输时序图.png) | 备选图（批量时序） | 修改后端到端批量时序 |
| 08 | [assets/08-结果图-小消息.png](assets/08-结果图-小消息.png) | 第 12 页 | 小消息 256 B 的总链路/服务端间字节 |
| 09 | [assets/09-结果图-文本压缩.png](assets/09-结果图-文本压缩.png) | 第 9 / 12 页 | 1 KiB 文本的总链路/订阅下行/服务端间字节 |
| 10 | [assets/10-结果图-弱网时延.png](assets/10-结果图-弱网时延.png) | 第 12 页 | 128 kbit/s 下的 P50/P99 时延与发送阶段送达率 |
| 11 | [assets/11-批量协议-抽象工厂类图.png](assets/11-批量协议-抽象工厂类图.png) | 第 11 页主图 | 抽象工厂与单条/批量两套产品族 |
| 12 | [assets/12-正文压缩-策略模式重构前后.png](assets/12-正文压缩-策略模式重构前后.png) | 第 7 页主图 | 策略模式重构前后黑白 UML |

UML 可编辑源文件在 [assets/puml/](assets/puml/)。

### 0.4 对比基线中的三个实验配置

| 配置 | 含义 |
|---|---|
| 原来 | 原始线格式与原始发送方式：5 B 帧头、UUID 40 B 文本、操作码字符串、每个 peer 独立发送 SYNC_REQUEST |
| 修改后：打包帧 | 打包帧头 + 紧凑字段（UUID 16 B、操作码 1 B） |
| 修改后：打包帧+压缩 | 打包帧 + 紧凑字段 + SYNC update 的 value 压缩 |
| 修改后：打包帧+批量 | 在打包帧/紧凑字段基础上，服务端间启用批量同步；小消息场景 value 未达到压缩阈值 |

---

## 第 1 页｜弱网之下：Ripple 的三类网络挑战

**建议时长：** 40 秒  
**一句话结论：** 弱网不是单一问题，而是“字节多、发送密、恢复慢”的叠加；带宽优化必须同时理解这三类约束。

### 页面版式

- 顶部：大标题 + 一行副标题。
- 中部：三列等宽卡片，分别代表“带宽低 / 延时高 / 丢包率高”。
- 底部：浅色结果条，放一个实测钩子：“128 kbit/s 下，发送阶段送达率 70.4%，P50 2.3 s，P99 5.2 s”。
- 可选：每张卡片配一个线性图标（信号格、沙漏、丢包/重传箭头）。

### 上屏文字

**标题：** 弱网之下，Ripple 面临三类网络挑战  
**副标题：** 发布—订阅系统中的每一次 PUT，都会沿复制链与订阅链被放大

| 网络条件 | 对 Ripple 的影响 |
|---|---|
| 带宽低 | 单位时间可传输字节少；较大的 value 与多条副本容易让发送队列积压 |
| 延时高 | RTT 与排队时延拉长；ACK、重试和链式同步都会变慢 |
| 丢包率高 | TCP 重传之外，应用层还需要 ACK、超时与重试来保证复制进度 |

**底部钩子：** 128 kbit/s 订阅下行：发送阶段送达率 70.4% → 修改后 100%；P50 2276 ms → 3 ms。

### 讲稿

“Ripple 是一个发布—订阅系统。一次 PUT 会先到服务端，再同步到其他服务端，最后通知订阅者。弱网下有三个问题会同时出现：带宽低，使消息占用的链路时间变长；延时高，使 ACK 和重试的反馈变慢；丢包率高，又要求我们保留可靠的检测与重发机制。后面的优化就是在这三类约束下，尽量减少每个包、每次发送的成本。”

### 素材

- 图标建议：信号强度、沙漏、重传箭头（可从常规图标库选取）。
- 数据钩子来自第 12 页的限速场景（`10-结果图-弱网时延.png`）。

### 动画与过渡

- 三张卡片依次出现；底部数据条最后出现。
- 过渡：“既然弱网有三类问题，我们就从三个方向拆解。”

---

## 第 2 页｜优化方向：三个工程化杠杆

**建议时长：** 45 秒  
**一句话结论：** 把问题拆成“降低单包大小、减少发送次数、保持可靠恢复”三条可落地路径。

### 页面版式

- 三行结构：每行左侧“目标”，中间“机制”，右侧“代码/证据”。
- 底部一条提示：“优化不删除可靠性：批量仍然逐条确认，ACK、超时和重试机制保留。”
- 可放一个小代码框 `ReplicationSender` 展示 ACK 超时与在途控制。

### 上屏文字

**标题：** 三个工程化杠杆：包更小、发得更少、恢复更可靠

| 优化方向 | 具体机制 | 代码/机制落点 |
|---|---|---|
| 降低单包大小 | 紧凑字段：UUID 16 B、操作码 1 B；打包帧：4 B 共享头；SYNC update 的 value 压缩 | `TypeHelper`、`PackedFrame`、`MessageEncoder`、`ValueCodec` |
| 减少发送次数 | 服务端间批量复制：1 个 `SYNC_BATCH_REQUEST` 承载 2–64 条 `SyncRequest`，共享帧头与 `fromId` | `BatchReplicationSender`、`SyncBatchCodec`、`BatchPolicy` |
| 保证丢包检测重发 | 发端维护在途请求与 5 秒 ACK 超时；收端逐条执行、逐条返回 `SyncResponse`；ACK 进度驱动重试 | `ReplicationSender`、`Tracker`、`BatchReplicationReceiver` |

**底部强调：** 批量只减少“服务端间发送”的重复元数据；每条 entry 仍然独立应用、独立确认。

### 讲稿

“第一类是降低单包大小：帧头、UUID 和操作码能压缩就压缩，较大的 value 再上 Deflate。第二类是减少发送次数：在服务端间复制路径上，把多条 SyncRequest 合成一个批量帧，共享帧头和 fromId。第三类是保持可靠性：原来依靠的在途请求、ACK 超时和重试不能因为优化而丢失。所以批量接收端仍然逐条处理、逐条响应，ACK 进度继续驱动重试。”

### 素材：代码框

```java
// ReplicationSender.java:22-25, 41-53, 59-62
private static final int ACK_TIMEOUT_SECONDS = 5;
private static final int MAX_IN_FLIGHT = 4096;
private final Map<UUID, Attempt> inFlight = new HashMap<>();

// 发送时：记录在途请求并启动 5 秒超时
inFlight.put(id, attempt);
attempt.timeout = ctx.executor().schedule(() -> forget(id),
        ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);

// 收到 SyncResponse 后完成确认
if (message instanceof SyncResponse) {
    Attempt attempt = forget(response.getUuid());
    ...
}
```

### 动画与过渡

- 三个方向逐行点亮；底部“可靠性保留”最后强调。
- 过渡：“先回到原来的发送流程，看看优化具体落在哪一段。”

---

## 第 3 页｜发送流程展示，原始 UML 图

**建议时长：** 55 秒  
**一句话结论：** 原来的流程完整但重复开销高：每个 peer 独立 SYNC，线格式固定为 5 B 帧头、40 B 文本 UUID、字符串操作码。

### 页面版式

- 主图：`01-原来-消息传输时序图.png` 全屏或左 3/4 宽。
- 右上角可放 `02-原来-消息传输类图.png` 的小缩略图（或作为下一页备用）。
- 在时序图上用 3 个高亮圈标注：① 帧头/UUID/操作码；② 每个 peer 独立发送；③ 订阅通知路径。

### 上屏文字

**标题：** 原来：一次 PUT 如何走完发送链路

1. **发布：** Publisher → `PUT_REQUEST` → `PutRequestHandler` → `Node`
2. **存储与通知：** `Node` 持久化消息、初始化 ACK 进度、通知 `ClientDispatcher`
3. **订阅通知：** `ClientDispatcher` → `Api` → Subscriber：`SYNC_REQUEST` / `DISPATCH_REQUEST`
4. **服务端间复制：** `Node` 为每个 peer 单独调度 `SYNC_REQUEST`；`SyncRequestHandler` 处理后返回
5. **确认与进度：** `SyncResponse` 返回；`Tracker` 记录 ACK 进度
6. **原来的线格式：** 4 B 长度 + 1 B 类型；UUID 为 40 B 文本；操作码为字符串

**结论句：** 流程语义完整；优化空间在于“每次传输的固定元数据”和“每个 peer 的独立发送”。

### 讲稿

“先看原来的端到端流程：发布者写出 PUT，服务端保存后通知订阅者；同时服务端按 peer 逐个发送 SYNC_REQUEST。每个 peer 要单独发一条，每条消息固定带 4 字节长度、1 字节类型、文本 UUID 和字符串操作码。流程本身没有问题；我们要改的是重复的元数据和重复的发送次数，而不是改变确认语义。”

### 素材

- 主图：[assets/01-原来-消息传输时序图.png](assets/01-原来-消息传输时序图.png)
- 备用/对照：[assets/02-原来-消息传输类图.png](assets/02-原来-消息传输类图.png)
- 可编辑源：[assets/puml/原来-消息传输时序图.puml](assets/puml/原来-消息传输时序图.puml)、[assets/puml/原来-消息传输类图.puml](assets/puml/原来-消息传输类图.puml)

### 动画与过渡

- 按编号 1→6 分段强调；最后高亮“每个 peer 独立 SYNC”。
- 过渡：“先看最直接的节省：帧头。”

---

## 第 4 页｜帧压缩：普通更新请求 95+N → 37+N

**建议时长：** 50 秒  
**一句话结论：** 以普通更新请求（`SYNC_REQUEST(update)`）为例，固定字段从 95+N B 降到 37+N B，减少 58 B；帧头不是订阅专用，所有启用打包帧的连接共用。

### 页面版式

- 顶部：适用范围标签——`Client → Server`、`Server → Server`、`Server → Subscriber`，以及“不是订阅专用”。
- 中部：两条大的字段条，直接按字节列出普通帧与打包帧的全部字段。
- 结果：醒目显示 **−58 B**，并拆成 `2×24 + 9 + 1`。
- 底部：补充两种帧头的内部组成，不再放优化百分比和实测指标。

### 上屏文字

**标题：** 帧压缩：普通更新请求 95+N → 37+N  
**副标题：** 以普通更新请求 `SYNC_REQUEST(update)` 为例；帧头不是订阅专用——客户端↔服务端、服务端↔服务端、服务端→订阅者共用同一套线格式。

**普通帧：95 + N B**

| 字段 | 长度 |
|---|---:|
| 长度 | 4 B |
| 类型 | 1 B |
| UUID | 40 B |
| MessageUUID | 40 B |
| OperationType | 10 B |
| 其他字段 | N B |

**修改后（打包帧）：37 + N B**

| 字段 | 长度 |
|---|---:|
| 长度+类型 | 4 B |
| UUID | 16 B |
| MessageUUID | 16 B |
| OperationType | 1 B |
| 其他字段 | N B |

**固定字段减少：−58 B**

> 2 个 UUID：2 × 24 B = 48 B  
> OperationType：10 B → 1 B = 9 B  
> 帧头：5 B → 4 B = 1 B  
> 合计：48 + 9 + 1 = 58 B

**帧头内部：**

- 普通帧头 5 B：长度 4 B（覆盖“类型 + 消息体”）+ 类型 1 B；
- 打包帧头 4 B：保留 6b + 压缩位 1b + 类型 5b + 正文长度 20b。

### 讲稿

“以普通更新请求为例，整帧固定字段从 95+N 降到 37+N。两处 UUID 各从 40 字节变成 16 字节，省 48 字节；OperationType 从 10 字节变成 1 字节，省 9 字节；帧头从 5 字节变成 4 字节，省 1 字节，合计 58 字节。这里不是只把 value 压缩，而是先把帧里的固定字段和帧头收紧凑；value 的 Deflate 压缩在后面单独讲。这个帧头也不是服务端到订阅者专用，所有启用打包帧的连接都共用。”

### 素材

- 代码：`SyncRequestEncoder.java`、`TypeHelper.java`、`PackedFrame.java`、`MessageEncoder.java`。
- 本页不放结果图和实测百分比；结果统一放第 12 页。

### 动画与过渡

- 先出现普通帧字段条；
- 再出现打包帧字段条；
- 最后出现 −58 B 与拆分。
- 过渡：“固定字段省了 58 B，value 还能再压吗？看压缩器的位置。”

## 第 5 页｜帧头优化修改了哪些类：工厂产品族接管两种协议

**建议时长：** 60 秒  
**一句话结论：** 用抽象工厂把“普通帧”和“打包帧”做成两套可替换的协议产品族，`Message` 和业务层不感知具体线格式。

### 页面版式

- 左侧：`03-修改后-线格式与工厂类图.png`（占 55%–60%）。
- 右侧：三层结构“修改的类 → 工厂选择 → OOP 收益”。
- 下方：`WireProtocolFactory` 的 10 行核心代码框。

### 上屏文字

**标题：** 两种协议，一套抽象：工厂产品族如何接管线格式

**修改/新增的类：**

- 修改：`Encoder`、`Decoder`、`MessageEncoder`、`MessageDecoder`、`SyncRequestEncoder`、`SyncRequestDecoder`、`TypeHelper`、`ServerChannelInitializer`、`ClientChannelInitializer`
- 新增：`PackedFrame`、`PackedFrameDecoder`
- 工厂：`WireProtocolFactory`（抽象工厂）、`LegacyProtocolFactory`（普通帧）、`PackedProtocolFactory`（打包帧）
- 组合根：`ServerChannelInitializer` / `ClientChannelInitializer` 选择工厂并装配 pipeline；`MessageCodecRegistry` 登记公共 codec

**表 5-1 两套协议产品族**

| 产品 | 普通帧 | 打包帧 |
|---|---|---|
| 工厂 | `LegacyProtocolFactory` | `PackedProtocolFactory` |
| framing | `LengthFieldBasedFrameDecoder` + `LengthFieldPrepender` | `PackedFrameDecoder` |
| 编码/解码器 | `MessageEncoder(false,false)` / `MessageDecoder(false,false)` | `MessageEncoder(true, allowCompression)` / `MessageDecoder(true, allowCompression)` |
| 帧头 | 4 B 长度 + 1 B 类型 | 4 B 共享头：6b 保留 + 1b 压缩 + 5b 类型 + 20b 长度 |

**OOP 要点：**

- **封装：** `PackedFrame` 封装位布局；`TypeHelper` 封装 UUID/操作码字段编码；业务只处理 `Message`。
- **接口隔离 + 多态：** `Encoder/Decoder` 定义统一编码接口；`encodePacked/decodePacked` 为打包能力提供默认方法，旧编解码器可平滑使用。
- **抽象工厂/工厂方法：** 两个具体工厂负责创建匹配的 framing + encoder + decoder；`configured()` 根据配置选择。
- **开闭原则：** 新增线格式族时新增工厂与产品，业务调用方和 `Message` 不需要修改。
- **组合根：** `ServerChannelInitializer`/`ClientChannelInitializer` 负责选择与安装，避免业务类硬编码具体协议。

### 讲稿

“修改后把线格式做成一个产品族：抽象工厂 `WireProtocolFactory` 根据配置选 `LegacyProtocolFactory` 或 `PackedProtocolFactory`。每个工厂创建配套的 framing、encoder 和 decoder；`install` 把它们统一装进 pipeline。`Encoder/Decoder` 是统一接口，`encodePacked/decodePacked` 用默认方法提供打包扩展，旧编解码器无需全部重写。这样业务只依赖 `Message` 和接口，线格式在组合根完成装配；新协议只需要加工厂和产品。”

### 素材：代码框

```java
// WireProtocolFactory.java:19-40
public abstract class WireProtocolFactory {
    public static WireProtocolFactory configured() {
        return forMode(RippleConfig.enabled("ripple.wire.packedFrame"));
    }

    static WireProtocolFactory forMode(boolean packed) {
        return packed ? new PackedProtocolFactory(PackedFrame.compressionEnabled())
                : new LegacyProtocolFactory();
    }

    public final void install(ChannelPipeline pipeline,
                              BiConsumer<MessageEncoder, MessageDecoder> register) {
        MessageEncoder encoder = createEncoder();
        MessageDecoder decoder = createDecoder();
        register.accept(encoder, decoder);
        installFraming(pipeline);
        pipeline.addLast(encoder, decoder);
    }
}
```

### 素材：图与代码

- 主图：[assets/03-修改后-线格式与工厂类图.png](assets/03-修改后-线格式与工厂类图.png)
- 代码：`WireProtocolFactory.java:19-40`、`PackedFrame.java:17-25`、`PackedFrameDecoder.java`、`MessageEncoder.java:73-83`
- 可编辑源：[assets/puml/修改后-线格式与工厂类图.puml](assets/puml/修改后-线格式与工厂类图.puml)

### 动画与过渡

- 先高亮 `WireProtocolFactory`，再让两个具体工厂分叉到产品；最后高亮 `Encoder/Decoder` 接口。
- 过渡：“帧头和字段瘦身完成，value 本身还可以更小——看正文压缩。”

---

## 第 6 页｜消息正文压缩：降低大容量消息的传输开销

**建议时长：** 35 秒  
**本页定位：** 正文压缩第一页，只讲大容量消息的问题和设计需求，不讲具体压缩策略。

### 页面版式

- 左侧：① 原有实现代码——普通更新请求直接按 UTF-8 写入 value。
- 右侧：② 原有协议结构——Value 字段展开；以 100 KiB 文本说明 Value 占主要字节。
- 底部：③ 引出新的设计需求表 + 总结条。

### 上屏文字

**标题：** 消息正文压缩：降低大容量消息的传输开销

**① 原有实现：** `SyncRequestEncoder` 对 `SYNC_REQUEST(update)` 直接调用 `TypeHelper.writeString`；底层按 UTF-8 写入长度和原始字节，不判断内容是否可压缩。

**② 原有协议结构：** `Header | UUID 等 | Key | Value | 时间戳等`；Value 展开为“长度 4 B + UTF-8 原始数据”。100 KiB 文本时，Value 长度 4 B、原始正文 102400 B、字段总计 102404 B。

**③ 优化需求：**

| 原有问题 | 优化需求 |
|---|---|
| 大容量正文占据主要带宽 | 对消息正文进行压缩 |
| 小消息压缩可能得不偿失 | 根据消息大小和实际收益决定是否压缩 |
| 压缩算法可能发生变化 | 将算法与协议编解码逻辑分离 |
| 接收端需要识别压缩状态 | 利用现有帧头传递压缩标记 |

**总结：** 字段紧凑编码减少固定开销，正文压缩减少随消息内容增长的传输开销。

### 讲稿

“前面通过 UUID 二进制编码和帧头优化减少了固定字段开销。但当正文达到几十 KB 甚至上百 KB 时，固定字段比例很小，真正占带宽的是 Value。原有系统直接按 UTF-8 发送，即使内容有大量重复也不压缩。因此我们引入正文压缩；同时考虑小消息收益、算法变化和接收端识别压缩状态，需要把压缩行为从消息编解码器中独立出来。”

### 素材

- 代码：`SyncRequestEncoder`、`TypeHelper`。
- 无图片、无实测百分比；结果放第 12 页。

### 动画与过渡

- 先出现左侧代码与右侧协议结构；
- 再出现优化需求与总结。
- 过渡：“模板方法、策略模式与抽象工厂如何协作？看下一页。”

## 第 7 页｜三种设计模式协作：从协议装配到正文压缩

**建议时长：** 55 秒  
**本页定位：** 正文压缩第二页，用模板方法 + 策略模式 + 抽象工厂串起协议装配与正文压缩。

### 页面版式

- 左上：① 模板方法模式——`WireProtocolFactory.install` 代码 + 五步装配流程 + 文字说明。
- 右上：② 策略模式——`ValueCodec` / `DeflateValueCodec` 黑白 UML（保留重构前后对照）。
- 左下：③ 策略模式修改后的代码——构造器注入 `ValueCodec`，update 分支调用 `valueCodec.write(...)`；并展示 `DeflateValueCodec.write` 的阈值与回退逻辑。
- 右下：④ 三种设计模式如何协作——抽象工厂 → 模板方法 → 消息编解码 → 策略 → 具体策略。
- 底部：一条“分工”总结条，突出三种模式各自承担的作用。

### 上屏文字

**标题：** 三种设计模式协作：从协议装配到正文压缩

**① 模板方法模式：统一协议装配流程**

```java
public final void install(ChannelPipeline pipeline,
        BiConsumer<MessageEncoder, MessageDecoder> register) {
    MessageEncoder encoder = createEncoder();
    MessageDecoder decoder = createDecoder();
    register.accept(encoder, decoder);
    installFraming(pipeline);
    pipeline.addLast(encoder, decoder);
}
```

流程：创建编码器 → 创建解码器 → 注册消息编解码组件 → 安装帧处理组件 → 加入网络处理管道。

父类规定统一的安装顺序；具体工厂实现 `createEncoder` / `createDecoder` / `installFraming` 等变化步骤。

**② 策略模式：ValueCodec 可替换**

黑白 UML：重构前 `PayloadCodec` 静态工具类；重构后 `ValueCodec` 接口 + `DeflateValueCodec` 实现；编码器/解码器通过构造注入策略。

**③ 策略模式：修改后的代码：**

```java
// SyncRequestEncoder.java（修改后）
private final ValueCodec valueCodec;
public SyncRequestEncoder(ValueCodec valueCodec) { this.valueCodec = valueCodec; }
compressed = valueCodec.write(
        syncRequest.getValue(), byteBuf, allowCompression);

// DeflateValueCodec.java（实现 ValueCodec）
public boolean write(String value, ByteBuf buffer, boolean allowCompression) {
    byte[] plain = value.getBytes(StandardCharsets.UTF_8);
    if (plain.length >= 512 && plain.length <= 1024 * 1024
            && writeCompressed(plain, buffer)) return true;
    buffer.writeInt(plain.length).writeBytes(plain);
    return false;
}
```

**④ 三种设计模式如何协作：**

```text
WireProtocolFactory（抽象工厂）
  → 决定采用哪种帧协议
  → install()（模板方法）
  → 统一协议组件装配流程
  → SyncRequestEncoder / Decoder
  → ValueCodec（策略）
  → DeflateValueCodec（具体压缩算法）
```

**分工：** 抽象工厂决定“用哪套协议”，模板方法规定“按什么顺序装配”，策略模式负责“value 用哪种算法压缩”。

### 讲稿

“先看装配流程：`WireProtocolFactory.install` 是模板方法，父类固定了创建编码器、创建解码器、注册组件、安装 framing、加入 pipeline 的顺序；具体工厂只实现 `createEncoder`、`createDecoder`、`installFraming` 这些变化步骤。再把三种模式串起来：抽象工厂决定采用哪套帧协议，模板方法统一装配顺序，SyncRequestEncoder/Decoder 把 value 交给策略接口 ValueCodec，DeflateValueCodec 提供具体算法。这样，协议选择、装配流程和压缩算法各自承担清晰职责。”

### 素材

- 代码依据：`WireProtocolFactory.install`、`ReplicationFactory` / `BatchReplicationFactory`。
- 黑白 UML：`assets/12-正文压缩-策略模式重构前后.png`。
- 角色/协作关系：`ValueCodec`、`DeflateValueCodec`、`MessageCodecRegistry`。

### 动画与过渡

- 先出现模板方法代码与五步流程；
- 再出现策略 UML、角色表与三种模式协作图；
- 最后出现“分工”总结。
- 过渡：“协议怎么知道 value 有没有压缩？看帧头 1 bit 选择性压缩。”

## 第 8 页｜选择性正文压缩：利用 1 bit 标记压缩状态

**建议时长：** 45 秒  
**本页定位：** 正文压缩第三页，讲压缩协议、判断流程和触发条件。

### 页面版式

- 上方：① 帧头保留位变化——优化前 7 bit 保留，引入压缩后改为 6 bit 保留 + 1 bit 压缩位；右侧 0/1 含义表；下方 `PackedFrame` 编解码代码。
- 下方左侧：② 压缩判断流程——逐级判断，任一步为“否”则原文发送。
- 下方右侧：③ 压缩条件表 + 配置项。

### 上屏文字

**标题：** 选择性正文压缩：利用 1 bit 标记压缩状态

**① 帧头：**

- 优化前：`保留 7 bit | 类型 5 bit | 正文长度 20 bit`。
- 引入压缩后：`保留 6 bit | 压缩位 1 bit | 类型 5 bit | 正文长度 20 bit`。
- 压缩位 0 = 未压缩、接收端直接读原始字符串；1 = 已压缩、读取并解压。
- 使用现有保留位，帧头仍为 4 B，不增加额外字节。

**② 压缩判断流程：**

1. 开启 `packedFrame + frameCompression`？
2. 是否为普通 `SYNC_REQUEST(update)`？
3. Value 是否达到 512 B？
4. 压缩后的完整字段严格更小？
5. 以上都为“是” → 设置压缩位 = 1，发送压缩数据；任一为“否” → 原文发送。

**③ 压缩条件与配置：**

| 条件 | 实际实现 |
|---|---|
| 协议要求 | 开启 packedFrame + frameCompression |
| 消息类型 | 普通 SYNC_REQUEST(update) |
| 最小压缩阈值 | 512 B |
| 最大原文长度 | 1 MiB |
| 压缩算法 / 级别 | Raw Deflate / Deflater.BEST_SPEED |
| 收益判断 | 压缩后的完整字段严格小于原字段 |

配置：`ripple.wire.packedFrame=true`、`ripple.wire.frameCompression=true`；通信双方都需要启用相匹配的配置。

### 讲稿

“压缩状态通过 PackedFrame 的一个保留位传递：优化前保留 7 位，现在拿 1 位做压缩位，帧头仍然是 4 字节，接收端根据 0/1 决定直接读字符串还是解压。压缩不是对所有消息都做：只有开启配置、是普通 update、Value 达到 512 B、且压缩后完整字段严格更小时，才使用压缩数据；否则按原文发送。”

### 素材

- 代码：`PackedFrame`、`MessageEncoder`、`MessageDecoder`、`DeflateValueCodec`。
- 无结果图；效果在第 9 页。

### 动画与过渡

- 先出现帧头位段与 0/1 含义；
- 再出现判断流程和条件表。
- 过渡：“什么时候真正省字节？看数据结构与实测结果。”

## 第 9 页｜压缩效果：1 KiB 文本，总链路减少 33.1%

**建议时长：** 35 秒  
**本页定位：** 正文压缩第四页，讲压缩后的数据结构、收益计算、计算示例与实测结果。

### 页面版式

- 左侧：① 压缩前后字段结构 + 采用条件/节省公式；② 1024 B → 400 B 计算示例 + `DeflateValueCodec` 核心代码。
- 右侧：③ 1 KiB 文本实测图（原来 / 只打包帧 / 打包帧+压缩）+ 三项下降指标 + 压缩帧数。

### 上屏文字

**标题：** 压缩效果：1 KiB 文本，总链路减少 33.1%

**① 字段结构：**

- 未压缩：`原始长度 4 B + 原始正文 N B` = `4 + N B`。
- 已压缩：`压缩长度 4 B + 原始长度 4 B + 压缩正文 C B` = `8 + C B`。
- 采用条件：`8 + C < 4 + N`。
- 实际节省：`S = N - C - 4`。

**② 计算示例（非实测）：** Value 1024 B → 400 B；压缩前 1028 B、压缩后 408 B、节省 620 B。

**③ 实测结果（1 KiB 文本，20 条/秒，5 秒）：**

- 总链路：5615.9 → 3758.8 B/条，相对原来 **-33.1%**。
- 订阅下行：1298.2 → 734.7 B/条，相对原来 **-43.4%**。
- 服务端间：2860.9 → 1643.5 B/条，相对原来 **-42.6%**。
- 压缩帧：订阅侧 101 个、服务端间 202 个。

### 讲稿

“压缩后的字段结构是：4 字节压缩长度、4 字节原始长度、再跟压缩正文；只有完整字段严格小于原字段时才采用，节省量是 N − C − 4。计算示例里 1024 字节压到 400 字节，节省 620 字节；这是解释计算方式，不是实测。实测 1 KiB 文本中，总链路下降 33.1%，订阅下行下降 43.4%，服务端间下降 42.6%，说明正文压缩对大消息确实产生了明显收益。”

### 素材

- 实测图：`assets/09-结果图-文本压缩.png`。
- 代码：`DeflateValueCodec`、`SyncRequestEncoder`。
- 示例数值仅用于说明计算方法，不与实测数值混用。

### 动画与过渡

- 先出现字段结构与公式；
- 再出现示例、实测图和三项指标。
- 过渡：“正文压缩与批量复制都完成了，接着看完整测试结果。”

## 第 10 页｜服务器复制同步：从单条发送到批量发送

**建议时长：** 55 秒  
**本页定位：** 批量协议第一页，只讲原有复制同步机制的问题，不讲批量方案本身。

### 页面版式

- 左侧：原有实现代码，`Node.java` 设置 `fromId`、`Api.sync` 发送，`Api.java` 每次新建 `SyncRequest` 并 `writeAndFlush`。
- 右侧：原有传输结构，服务器 A 连续向服务器 B 同步 3 条更新，使用 PackedFrame；每条都重复 `帧头 4B` 和 `fromId 4B`，两者用同一种浅灰色底纹标出。
- 底部：三行问题表——通信字段冗余、发送方式固定、扩展性不足。
- 页脚：引出需求——能否在保留单条发送机制的同时，支持多条更新共享一个协议帧。

### 上屏文字

**标题：** 服务器复制同步：从单条发送到批量发送

**① 原有实现**

```java
// Node.java
message.setFromId(this.getId());
Api.sync(channel, message);

// Api.java
public static void sync(Channel channel,
                        AbstractMessage message) {
    SyncRequest request = new SyncRequest();
    // 填充消息字段
    ...
    channel.writeAndFlush(request);
}
```

**② 原有传输结构**

服务器 A 连续向服务器 B 同步 3 条更新（PackedFrame 帧协议）：

```text
服务器 A                              服务器 B
   │                                     │
   │── [帧头 4B | 更新1 | fromId 4B] ────→│
   │                                     │
   │── [帧头 4B | 更新2 | fromId 4B] ────→│
   │                                     │
   │── [帧头 4B | 更新3 | fromId 4B] ────→│
```

浅灰底纹：每条更新重复出现的 `帧头 4B` 和 `fromId 4B`。

**③ 存在的问题**

| 问题 | 具体表现 |
|---|---|
| 通信字段冗余 | 每条更新重复传输 4 B 帧头和 4 B 发送节点 ID |
| 发送方式固定 | 每产生一条更新就立即调用 `writeAndFlush()` |
| 扩展性不足 | 新增批量协议需要同时调整发送、接收和编解码逻辑 |

**引出需求：** 能否在保留原有单条发送机制的同时，支持多条更新共享一个协议帧？

### 讲稿

“先看原来的复制同步。Node 每条消息都把 fromId 设成自己，然后调用 `Api.sync`；Api 每次新建一个 SyncRequest，填好字段就直接 `writeAndFlush`。如果服务器 A 连续给服务器 B 发三条更新，链路上就是三个独立帧：每帧都要带 4 字节帧头，每帧都要带 4 字节 fromId。字段重复、发送时机固定；更重要的是，如果后面要加批量协议，发送、接收、编解码三处都得跟着改。所以这里引出需求：能不能保留单条路径，同时让多条更新共享一个协议帧？”

### 素材

- 代码依据：`Node.replicate` / `Api.sync` 的原有单条发送路径。
- 右侧示意图用 PackedFrame 帧头 4 B 与 fromId 4 B 作为重复字段；不使用其他图。
- 本页不出现批量方案、策略、测试结果。

### 动画与过渡

- 先出现左侧代码与右侧三条独立帧。
- 再出现问题和“引出需求”。
- 过渡：“单条路径保持不变，批量路径怎么设计？下一页看抽象工厂。”

## 第 11 页｜抽象工厂模式：封装不同的复制同步协议

**建议时长：** 90 秒（本部分核心页，建议停留最久）  
**本页定位：** 批量协议第二页，讲清如何用抽象工厂封装单条与批量两套复制协议。

### 页面版式

- 顶部：① 设计思路——两类产品、相互匹配的产品族、注册对应编解码器。
- 中部：② 标准黑白 UML 类图 + ③ 产品族矩阵左右并排。
- 底部：④ 关键代码 + ⑤ OOP 思想表左右并排。
- UML 中已补充：两个发送器继承 `ReplicationSender`，`BatchReplicationReceiver` 继承 `ReplicationReceiver`；工厂到产品用 `«create»` 虚线。

### 上屏文字

**标题：** 抽象工厂模式：封装不同的复制同步协议

**① 设计思路：** 将发送器和接收器抽象为两类产品，由不同的具体工厂创建相互匹配的产品族，并负责注册对应的编解码器。

**② 类图：**

- `ReplicationFactory`（abstract factory）：`createSender()`、`createReceiver(node)`、`registerBatchCodec(encoder, decoder)`。
- `SingleReplicationFactory` → `SingleReplicationSender`、`ReplicationReceiver`。
- `BatchReplicationFactory` → `BatchReplicationSender`、`BatchReplicationReceiver`。
- 发送器继承：`SingleReplicationSender` / `BatchReplicationSender` → `ReplicationSender`。
- 接收器继承：`BatchReplicationReceiver` → `ReplicationReceiver`。

**③ 产品族矩阵：**

| 抽象产品 / 职责 | 单条复制工厂 | 批量复制工厂 |
|---|---|---|
| 具体工厂 | SingleReplicationFactory | BatchReplicationFactory |
| 发送器 | SingleReplicationSender | BatchReplicationSender |
| 接收器 | ReplicationReceiver | BatchReplicationReceiver |
| 编解码支持 | 原有同步编解码器 | 额外注册 SyncBatchCodec |
| 发送方式 | 立即发送 | 队列聚合发送 |

**④ 关键代码：**

```java
public abstract class ReplicationFactory {
    public abstract ReplicationSender createSender();
    public abstract ReplicationReceiver createReceiver(Node node);
}

ReplicationFactory factory = ReplicationFactory.configured();
factory.createSender();
factory.createReceiver(node);
```

- 配置：`ripple.sync.mode=single|batch`；批量模式还需 `ripple.sync.batchPeers=host:port`。
- 实际装配在 `ServerChannelInitializer` 中完成；业务层通过工厂获取产品。

**⑤ OOP 思想：**

| OOP 思想 | 在项目中的体现 |
|---|---|
| 封装 | 将队列、定时器和合批逻辑封装在批量发送器内部 |
| 继承与多态 | 不同发送器重写 `sendAttempt()`，实现不同发送行为 |
| 依赖倒置 | 上层通过抽象工厂和抽象发送器使用具体实现 |
| 开闭原则 | 新增复制方式主要通过扩展产品族实现，减少对业务代码的修改 |

**总结：** 通过抽象工厂实现复制协议的可替换性，通过继承与多态复用公共发送流程，通过批量编码减少重复传输，在改善通信效率的同时提高系统的可扩展性。

### 讲稿

“这一页是批量协议的核心。我们把发送器和接收器抽象成两类产品，再让两个具体工厂分别生产匹配的产品族：单条工厂创建单条发送器和普通接收器，批量工厂创建批量发送器和批量接收器，并额外注册 SyncBatchCodec。工厂里还可以看到 `registerBatchCodec` 的差异：单条工厂默认空实现，批量工厂才注册批量编解码器。这样，上层只依赖抽象工厂和抽象产品，不需要知道当前是单条还是批量；发送器的差异通过重写 `sendAttempt()` 实现，接收器的差异通过继承 `ReplicationReceiver` 实现。这就是封装、继承与多态、依赖倒置和开闭原则在项目中的落点。”

### 素材

- 新增黑白 UML：`assets/11-批量协议-抽象工厂类图.png`（源文件 `assets/puml/批量协议-抽象工厂类图.puml`）。
- 代码依据：`ReplicationFactory`、`SingleReplicationFactory`、`BatchReplicationFactory`、`ReplicationSender`、`BatchReplicationSender`、`ReplicationReceiver`、`BatchReplicationReceiver`。
- 本页不放测试结果；结果在第 12 页。

### 动画与过渡

- 先出现设计思路；
- 再出现 UML 与产品族矩阵；
- 最后出现关键代码与 OOP 思想表。
- 过渡：“工厂已经能选择单条或批量；这两套产品实际怎样接到连接上？看后面的结果与复盘。”

## 第 12 页｜测试基线与结果表格

**建议时长：** 60 秒  
**一句话结论：** 在真实 pcap 归一化口径下，打包帧、正文压缩和批量复制分别在小消息、文本和限速场景中取得清晰收益；76 项回归测试全部通过。

### 页面版式

- 左侧：结果表（小消息 / 文本）+ 左下角“实验信息”卡（拓扑、口径、运行）。
- 右侧：`10-结果图-弱网时延.png` + 四项指标 + 三个徽章。
- 左下实验信息重点写清：3 台服务端、1 个订阅者、发布者固定 server-1；每条更新复制给 2 个 peer，订阅下行只有 1 份，因此服务端间约为订阅下行的 2 倍。

### 上屏文字

**标题：** 测试结果：字节、时延与送达率的三重验证

**测试环境（方法）：**

- 3 个服务端 + 1 个发布者 + 1 个订阅者；服务端独立 netns/veth；内存存储；订阅者固定连接 server-1。
- 抓包点：subscriber veth、publisher veth、服务端间出向；每包只计一次；字节为链路层原始帧字节，归一化到实际提交消息数（含 TCP/ACK）。
- 场景：small：256 B、200 条/秒、5 秒；text：1 KiB 文本、20 条/秒、5 秒；text-cap：1 KiB、20 条/秒、10 秒、128 kbit/s 订阅下行。

**表 9-1 小消息 256 B（B/条）**

| 配置 | 总链路 | 订阅下行 | 服务端间 | 总链路变化 | batch 帧 |
|---|---:|---:|---:|---:|---:|
| 原来 | 2236.8 | 463.8 | 1151.0 | — | 0 |
| 修改后：打包帧 | 1937.0 | 405.6 | 984.6 | -13.4% | 0 |
| 修改后：打包帧+批量 | 1761.1 | 405.9 | 808.3 | -21.3% | 670 |

**表 9-2 1 KiB 文本（B/条）**

| 配置 | 总链路 | 订阅下行 | 服务端间 | 总链路变化 | 压缩帧（订阅侧/服务端间） |
|---|---:|---:|---:|---:|---:|
| 原来 | 5615.9 | 1298.2 | 2860.9 | — | 0/0 |
| 修改后：打包帧 | 5274.1 | 1240.6 | 2652.0 | -6.1% | 0/0 |
| 修改后：打包帧+压缩 | 3758.8 | 734.7 | 1643.5 | -33.1% | 101/202 |

**表 9-3 128 kbit/s 订阅下行（10 秒）**

| 指标 | 原来 | 修改后（压缩） |
|---|---:|---:|
| 订阅下行 B/条 | 1265.8 | 736.2（-41.8%） |
| 发送中送达率 | 70.4% | 100.0% |
| P50 时延 | 2276.0 ms | 3.0 ms |
| P99 时延 | 5213.0 ms | 14.0 ms |
| 排空时间 | 4.8 s | 0.0 s |
| 最终送达率 | 100.0% | 100.0% |

**结果解读：**

- 小消息：打包帧让“每帧头 + UUID/操作码”的固定成本下降；批量进一步减少服务端间元数据，但订阅下行基本不变（405.6→405.9 B/条），说明收益集中在服务端间复制。
- 文本：压缩相对“打包帧”再降低总链路约 28.7%、订阅下行约 40.8%、服务端间约 38.0%，是 1 KiB 文本场景的主力收益。
- 限速：订阅下行字节减少 41.8%，发送阶段送达率从 70.4% 到 100%，P50/P99 显著下降，说明字节节省能直接转化为弱网排队缓解。

### 讲稿

“测试用真实 pcap 归一化到每条提交消息，包含 TCP 头、ACK 和重传，因此比只测应用帧更保守。小消息场景，打包帧总链路降 13.4%，加批量后降 21.3%，服务端间降 29.8%，订阅下行基本不变；这符合批量的作用域。1 KiB 文本场景，压缩相对打包帧再降总链路 28.7%、订阅下行 40.8%。限速场景更直观：下行字节少 41.8%，发送阶段送达率从 70.4% 到 100%，P50 从 2276 毫秒降到 3 毫秒。回归测试 76 项全部通过。”

### 素材

- 图表：[assets/08-结果图-小消息.png](assets/08-结果图-小消息.png)、[assets/09-结果图-文本压缩.png](assets/09-结果图-文本压缩.png)、[assets/10-结果图-弱网时延.png](assets/10-结果图-弱网时延.png)
- 数据表见本页；数据来自评测套件批次 `20261221-190045`；10 次运行均 complete。
- 回归测试：`ripple-common` 31 项、`ripple-server` 30 项、`ripple-client` 15 项，合计 76 项，失败/错误均为 0。

### 动画与过渡

- 先出现环境条，再切换表格；柱状图逐步升起；最后出现“76 项测试全部通过”徽章。
- 过渡：“数字之外，更重要的是：这些设计为什么能让以后的变化更容易接住？”

---

## 第 13 页｜设计复盘：从“不好直接改”到“可接纳变化”

**建议时长：** 65 秒  
**一句话结论：** 原来的静态工具、硬编码参数和集中式大类会让修改扩散；修改后用“策略 + 工厂 + 组合 + 依赖注入 + 兼容门面”把变化点变成可替换对象，让新增需求更多表现为“加一个实现/工厂”，而不是“改核心流程”。

### 页面版式

- 上半部分：两列表格“原来设计约束 → 直接修改的风险 → 修改后设计”。
- 下半部分：`变化类型 → 扩展点 → 需要做什么` 四行矩阵。
- 左下/右下可放 `02`、`05` 的小缩略图，配一句“原来类图 / 修改后类图”；如果版面紧，用链接即可。
- 结尾一句大字：“让变化落在扩展点，而不是落在核心流程。”

### 上屏文字

**标题：** 设计复盘：为什么这些改动不能只靠“直接改”

**表 10-1 原来的设计约束与修改后方案**

| 变化点 | 原来的设计约束 | 直接修改的风险 | 修改后设计 |
|---|---|---|---|
| 压缩算法/阈值 | `PayloadCodec` 静态方法，编码器直接调用；算法与阈值耦合在静态类中 | 要改静态类和多个编码器；不同链路无法注入不同策略；测试难以隔离 | `ValueCodec` 策略 + `DeflateValueCodec`；构造器/registry 注入；`PayloadCodec` 作为兼容门面 |
| 批量阈值/等待窗口 | `BatchReplicationSender` 直接引用固定上限与 10 ms 窗口 | 改发送器；难以按 peer/负载复用不同策略；队列/定时器与 ACK 耦合 | `BatchPolicy` 策略 + `DefaultBatchPolicy`；发送器组合持有；工厂注入；接收端协议上限守卫 |
| 线格式/帧头 | `MessageEncoder/Decoder` 布尔开关；`TypeHelper` 内部通过上下文切换兼容/紧凑字段布局 | 影响所有消息类型和编解码器；兼容性回归范围大；新格式分支膨胀 | `WireProtocolFactory` 抽象工厂 + 两套产品族；`PackedFrame` 封装 4 B 头；`Encoder/Decoder` 接口多态 |
| 传播阶段/观测 | `Node.propagateMessage` 集中持久化、ACK、通知、复制和交付 | 修改大类，影响并发/ACK 语义；变更影响面大 | `Node` 通过 `ClientDispatcher`、`ReplicationFactory`、`DeliveryManager` 等接口/组件协作；组件可替换 |
| 批量确认可靠性 | 应用层 ACK、5 秒超时、在途请求与重试；批量接收端逐条处理 | 如果为了批量而丢掉逐条确认，会破坏可靠性边界 | `BatchReplicationReceiver` 逐条调用 `SyncRequestHandler`；每条独立响应；批量只减少帧与共享字段 |

**表 10-2 修改后接纳新变化的方式**

| 新需求 | 扩展点 | 需要做的事 |
|---|---|---|
| 新压缩算法（如 zstd） | `ValueCodec` | 新增实现，通过构造器/registry 注入；编码器逻辑不变 |
| 新批量策略（低时延/高吞吐） | `BatchPolicy` / `BatchReplicationFactory` | 新增策略实现，经工厂/构造器注入；发送器主体不变 |
| 新线格式族 | `WireProtocolFactory` + `Encoder/Decoder` 接口 + framing 产品 | 新增具体工厂与产品，在组合根选择 |
| 新交付语义 | `DeliveryProtocolFactory` / `DeliveryProtocols` 注册表 | 新增工厂和 sender/receiver 产品并注册 |
| 新消息类型 | `MessageType` + `MessageCodecRegistry` | 增加枚举与编解码器，按类型登记 |

**证据：**

- 默认行为保持：默认构造器仍用 Deflate；`DefaultBatchPolicy` 默认参数不变；`PayloadCodec` 兼容门面保留。
- 76 项测试全部通过；小消息 670 个 batch 帧、文本 101/202 个压缩帧证明路径实际生效。
- 变化影响被限制在策略实现、工厂产品或装配层，核心消息语义和发送流程保持稳定。

### 讲稿

“最后一页回答一个问题：为什么这些地方不能直接改。原来的压缩是静态工具，批量阈值直接写在发送器里，线格式由布尔开关和静态上下文控制；如果直接改，影响会扩散到多个消息类型、编解码器和测试。修改后我们把这些变化点提升为策略和产品：压缩是 `ValueCodec`，批量是 `BatchPolicy`，线格式是 `WireProtocolFactory` 的产品族；再用构造器、工厂注入和组合把对象装起来。这样新增算法、策略或线格式，更多是‘加实现、加产品、加注入’，而不是改核心流程。配合兼容门面和 76 项测试，默认行为保持不变。”

### 素材

- 备用对照：[assets/02-原来-消息传输类图.png](assets/02-原来-消息传输类图.png)、[assets/05-修改后-消息编解码与线格式类图.png](assets/05-修改后-消息编解码与线格式类图.png)
- 代码索引：`ValueCodec.java`、`DeflateValueCodec.java`、`SyncRequestEncoder.java`、`WireProtocolFactory.java`、`BatchPolicy.java`、`DefaultBatchPolicy.java`、`BatchReplicationSender.java`、`ReplicationFactory.java`
- 结果：[assets/08-结果图-小消息.png](assets/08-结果图-小消息.png)、[assets/09-结果图-文本压缩.png](assets/09-结果图-文本压缩.png)、[assets/10-结果图-弱网时延.png](assets/10-结果图-弱网时延.png)

### 动画与过渡

- 表格按“压缩 / 批量 / 线格式 / 传播 / 可靠性”逐行高亮。
- 最后定格在底部大字：“让变化落在扩展点，而不是落在核心流程。”
- 过渡至结束页：“以上是本次汇报，谢谢。”

---

## 可选封面与结束页（不计入以上 13 页）

### 封面建议

- 主标题：**Ripple 弱网带宽优化**
- 副标题：**从帧头瘦身到策略化协议设计**
- 作者/课程/日期：按学校模板填写。
- 视觉：深蓝底或白底 + 青绿细线；右侧可放一张淡化的 `03` 或 `05` 缩略图。

### 结束页建议

- 主文案：**让每次发送更小，让每次变化更轻。**
- 下方：感谢聆听 / Q&A。
- 可放三枚关键词图标：`减小包`、`减少发送`、`保留可靠`。

---

## 附录：素材与代码索引

### 图片

- [assets/01-原来-消息传输时序图.png](assets/01-原来-消息传输时序图.png) — 第 3 页
- [assets/02-原来-消息传输类图.png](assets/02-原来-消息传输类图.png) — 第 3 页备用
- [assets/03-修改后-线格式与工厂类图.png](assets/03-修改后-线格式与工厂类图.png) — 第 5 页
- [assets/04-修改后-压缩器位置时序图.png](assets/04-修改后-压缩器位置时序图.png) — 备选图（压缩器位置）
- [assets/05-修改后-消息编解码与线格式类图.png](assets/05-修改后-消息编解码与线格式类图.png) — 备选图（完整编解码类图）
- [assets/06-修改后-批量复制与策略类图.png](assets/06-修改后-批量复制与策略类图.png) — 备选图（旧批量方案）
- [assets/07-修改后-消息传输时序图.png](assets/07-修改后-消息传输时序图.png) — 备选图（批量时序）
- [assets/08-结果图-小消息.png](assets/08-结果图-小消息.png) — 第 12 页
- [assets/09-结果图-文本压缩.png](assets/09-结果图-文本压缩.png) — 第 9 / 12 页
- [assets/10-结果图-弱网时延.png](assets/10-结果图-弱网时延.png) — 第 12 页
- [assets/11-批量协议-抽象工厂类图.png](assets/11-批量协议-抽象工厂类图.png) — 第 11 页
- [assets/12-正文压缩-策略模式重构前后.png](assets/12-正文压缩-策略模式重构前后.png) — 第 7 页

可编辑源：[assets/puml/](assets/puml/)；生成脚本：`tools/make_charts.py`。

### 主要代码文件

以下路径以当前 `Ripple-versions` 工作目录为基准：

- `ripple-common/src/main/java/ripple/common/tcp/ValueCodec.java`
- `ripple-common/src/main/java/ripple/common/tcp/DeflateValueCodec.java`
- `ripple-common/src/main/java/ripple/common/tcp/PayloadCodec.java`
- `ripple-common/src/main/java/ripple/common/tcp/encoder/SyncRequestEncoder.java`
- `ripple-common/src/main/java/ripple/common/tcp/decoder/SyncRequestDecoder.java`
- `ripple-common/src/main/java/ripple/common/tcp/WireProtocolFactory.java`
- `ripple-common/src/main/java/ripple/common/tcp/LegacyProtocolFactory.java`
- `ripple-common/src/main/java/ripple/common/tcp/PackedProtocolFactory.java`
- `ripple-common/src/main/java/ripple/common/tcp/PackedFrame.java`
- `ripple-common/src/main/java/ripple/common/tcp/PackedFrameDecoder.java`
- `ripple-common/src/main/java/ripple/common/tcp/MessageEncoder.java`
- `ripple-common/src/main/java/ripple/common/tcp/MessageDecoder.java`
- `ripple-common/src/main/java/ripple/common/tcp/MessageCodecRegistry.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/BatchPolicy.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/DefaultBatchPolicy.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/BatchReplicationSender.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/BatchReplicationReceiver.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/SyncBatch.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/SyncBatchCodec.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/ReplicationFactory.java`
- `ripple-server/src/main/java/ripple/server/tcp/replication/ReplicationSender.java`

### 数据口径

- 字节数：链路层原始帧字节，按每条实际提交消息归一化；包含 Ethernet/IP/TCP 头、纯 ACK 与重传，不等于纯 Ripple 应用帧。
- 场景：3 个服务端、1 个发布者、1 个订阅者；内存存储；订阅者固定连接 server-1；pcap 在 subscriber veth、publisher veth、服务端间出向接口采集。
- 结果来自评测套件批次 `20261221-190045`；10 次运行均 complete；最终送达率 100%。
