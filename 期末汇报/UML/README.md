# Ripple 带宽优化 UML 图集（对比图 + 本轮重构图）

目录中保留了三组图，便于对照和提交报告：

1. **重构后图（最终报告用）**：`class-refactored`、`batch-refactored`、`sequence-refactored`，反映本轮 ValueCodec/BatchPolicy 策略重构后的代码。
2. **精简终版类图（重构前，不含批量复制）**：`class-final`，即上一轮按“只重画终版类图、不添加批量复制”要求生成的版本。
3. **原 V0/最新对比图（含批量复制）**：`class-v0`、`class-latest`、`sequence-v0`、`sequence-latest`，保留用于对照查看。

版本基准：

- **V0**：`Ripple-versions` 的 `v0` 分支（`c9345dc`，原版线格式加共同连接表稳定性修复；原始版为 `468e9cb`，线格式与类关系相同）
- **最新基线**：`Ripple-versions` 的 `2.4` 分支（`85dfe4b`）

## 1. 精简终版类图（不含批量复制）

- 源文件：[class-final.puml](class-final.puml)
- 图片：[PNG](class-final.png) / [SVG](class-final.svg)

![终版消息传输类图](class-final.png)

颜色含义：

| 颜色 | 含义 |
|---|---|
| 黄色 `#FFE699` | V0 中已有、终版中被带宽优化修改的类 |
| 绿色 `#C6E0B4` | 终版新增的正文压缩类：`PayloadCodec` |
| 蓝色 `#BDD7EE` | 终版新增的 packedFrame/帧压缩类：`PackedFrame`、`PackedFrameDecoder` |
| 灰色 `#E7E6E6` | 后续线格式管线重构类（`WireProtocolFactory`、`LegacyProtocolFactory`、`PackedProtocolFactory`、`MessageCodecRegistry`），不作为带宽优化核心着色 |
| 白色 `#FFFFFF` | 未修改的上下文类 |

黄色类包括：`TypeHelper`、`Encoder`、`Decoder`、`MessageEncoder`、`MessageDecoder`、`SyncRequestEncoder`、`SyncRequestDecoder`、`ServerChannelInitializer`、`ClientChannelInitializer`。

> 2.4 的 `frameCompression` 只作用于 `SYNC_REQUEST(update)` 的 value；`DispatchRequestEncoder/Decoder` 源码相对 V0 未改，不启用正文压缩，只通过 `TypeHelper` 的 compact 编码间接受益。图中已按源码将 Dispatch 编解码器恢复为白色。

本图按后续要求省略了批量复制、交付协议、Node/复制调度、UI/存储等；只保留消息模型、编解码器、线格式和 pipeline 入口。

## 2. 原 V0/最新对比图（含批量复制）

| 图 | 源文件 | 导出 |
|---|---|---|
| V0 消息传输类图 | [class-v0.puml](class-v0.puml) | [PNG](class-v0.png) / [SVG](class-v0.svg) |
| 最新基线消息传输类图 | [class-latest.puml](class-latest.puml) | [PNG](class-latest.png) / [SVG](class-latest.svg) |
| V0 消息传输时序图 | [sequence-v0.puml](sequence-v0.puml) | [PNG](sequence-v0.png) / [SVG](sequence-v0.svg) |
| 最新基线消息传输时序图 | [sequence-latest.puml](sequence-latest.puml) | [PNG](sequence-latest.png) / [SVG](sequence-latest.svg) |

![V0 类图](class-v0.png)

![最新基线类图](class-latest.png)

![V0 时序图](sequence-v0.png)

![最新基线时序图](sequence-latest.png)

### 原对比图的颜色含义

| 颜色 | 含义 |
|---|---|
| 黄色 `#FFE699` | 已有类，带宽优化中修改（跨 V1/V2/V2.1/2.3/2.4） |
| 绿色 `#C6E0B4` | V2 新增正文压缩类：`PayloadCodec` |
| 蓝色 `#BDD7EE` | V2.1 新增 packedFrame/帧压缩类：`PackedFrame`、`PackedFrameDecoder` |
| 紫色 `#D9C2E9` | 2.3/2.4 新增批量复制类：`SyncBatch`、`SyncBatchCodec`、`ReplicationFactory`、`BatchReplicationFactory`、`ReplicationSender`、`BatchReplicationSender`、`ReplicationReceiver`、`BatchReplicationReceiver` |
| 灰色 `#E7E6E6` | 2.3/2.4 其他结构重构或交付层类，不属于带宽优化着色 |
| 白色 `#FFFFFF` | 未修改的上下文类 |

### 原对比图的改动阶段对照

| 优化阶段 | 修改的已有类（黄框） | 新增类 |
|---|---|---|
| V1 紧凑编码 | `TypeHelper`、`SyncRequestEncoder`、`SyncRequestDecoder` | — |
| V2 正文压缩 | `SyncRequestEncoder`、`SyncRequestDecoder`（2.4 最终只保留 SYNC update 压缩） | `PayloadCodec`（绿） |
| V2.1 packedFrame / 帧压缩 | `Encoder`、`Decoder`、`MessageEncoder`、`MessageDecoder`、`SyncRequestEncoder`、`SyncRequestDecoder`、`PayloadCodec`、`ClientChannelInitializer`、`ServerChannelInitializer` | `PackedFrame`、`PackedFrameDecoder`（蓝） |
| 2.3/2.4 批量复制 | `MessageDecoder`、`MessageType`、`SyncRequestEncoder`、`SyncRequestDecoder`、`Node`、`Tracker`、`Api`、`ServerChannelInitializer`、`SyncRequestHandler` | `SyncBatch`、`SyncBatchCodec`、`ReplicationFactory`、`BatchReplicationFactory`、`ReplicationSender`、`BatchReplicationSender`、`ReplicationReceiver`、`BatchReplicationReceiver`（紫） |

## 3. 重构后图（最终报告用）

本轮设计重构新增了 `ValueCodec`/`DeflateValueCodec` 与 `BatchPolicy`/`DefaultBatchPolicy`，并纠正了 Dispatch 编解码器的压缩关系。以下图对应重构后的 2.4 代码：

| 图 | 源文件 | 导出 |
|---|---|---|
| 重构后消息传输时序图（batch 模式） | [sequence-refactored.puml](sequence-refactored.puml) | [PNG](sequence-refactored.png) / [SVG](sequence-refactored.svg) |
| 重构后消息编解码与线格式类图 | [class-refactored.puml](class-refactored.puml) | [PNG](class-refactored.png) / [SVG](class-refactored.svg) |
| 批量复制与策略类图（重构后） | [batch-refactored.puml](batch-refactored.puml) | [PNG](batch-refactored.png) / [SVG](batch-refactored.svg) |

![重构后消息传输时序图](sequence-refactored.png)

![重构后消息编解码与线格式类图](class-refactored.png)

![批量复制与策略类图](batch-refactored.png)

颜色补充：

| 颜色 | 含义 |
|---|---|
| 青色 `#B2DFDB` | 本轮设计重构新增的策略接口/实现：`ValueCodec`、`DeflateValueCodec`、`BatchPolicy`、`DefaultBatchPolicy` |
| 其余颜色 | 与前述图例相同；重构后图中 `PayloadCodec` 标为兼容门面，Dispatch 编解码器为白色未修改类 |

> `sequence-latest.png` 是重构前的时序图；`sequence-refactored.png` 更新了标题、BatchPolicy/ValueCodec 说明与图例，操作流程本身等价。

## 渲染

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File render.ps1 -OutFormat png
powershell -NoProfile -ExecutionPolicy Bypass -File render.ps1 -OutFormat svg
```

> 版本说明：本目录按当前 `Ripple-versions` 的 `2.4` 作为“最新基线”。如果期末汇报里的最新基线实际是 oop 归档的 `bandwidth-v2-stable` 或 oop `main`，需要用对应源码重新核对“最新”部分的类集合。
