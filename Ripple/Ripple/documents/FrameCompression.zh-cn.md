# V2.1：使用帧头 1 bit 标记正文压缩

只对 `SYNC_REQUEST(update)` 的 `value` 尝试压缩。开启方式（通信双方都要设置，放在 `-jar` 前）：

```text
-Dripple.wire.compact=true -Dripple.wire.packedFrame=true -Dripple.wire.frameCompression=true
```

`frameCompression` 默认关闭，且只有打包帧头启用时才生效。压缩不是协议协商功能；旧 V2.1 会拒绝压缩帧，不要混用。第 25 位表示本帧的 value 是否压缩，剩余 6 个保留位保持为零。帧头仍为 4 B。

- 位为 0：`[int32 N][N 字节 UTF-8 正文]`，与原来的格式逐字节一致。
- 位为 1：`[int32 C][int32 N][C 字节 raw Deflate]`。`N` 为原文 UTF-8 字节数，`C` 为压缩字节数。仅当 `N >= 512` 且 `8 + C < 4 + N` 才采用压缩，净节省 `N - C - 4` 字节。使用 JDK Deflater.BEST_SPEED，解压后长度不超过 1 MiB。
- UUID、应用名、键、时间戳、操作码和业务对象均不变。删除、增量更新、PUT 和 DISPATCH 不压缩。

`PackedFrame` 管理标志位布局，`MessageEncoder/Decoder` 在帧与具体消息编解码器之间传递本帧信息，`SyncRequestEncoder/Decoder` 管理字段顺序，`PayloadCodec` 封装压缩和解压。没有在消息对象或编码器实例中保存上一次的压缩结果。

## 字节实验

[逐项测量 CSV](FrameCompression-results.csv)。用 Netty EmbeddedChannel 预编码并校验启用/禁用正文压缩的应用帧；两组都启用紧凑 UUID 和打包帧头。用[《小王子》英文文本](https://github.com/aidarsnotion/TheLittlePrince/blob/608b25a11460267329526e285bad28e5db3e2c6a/english_marked.txt)替代合成样本。下载后删除各行 `%%%%%` 起的语料标记，保留换行结构，非空行缩进 9 个空格，使用 CRLF、UTF-8 保存为 `ripple-common/src/test/resources/little-prince-en.txt`。去标记后的原文本不足 100 KiB，使用上述统一的纯文本排版扩展字节数，不循环正文、不随机填充。每档都传完整的 103,613 B，按正文上限 1,024 / 10,240 / 102,400 B 顺序分块；若切点落在 UTF-8 字符中间则退至字符边界，末块不补齐。每块发一条 `SYNC_REQUEST(update)`。两组都逐字段验证解码结果，并将正文拼回后与原文件逐字节比较。

大小为整份文本的所有应用帧字节之和（含 Ripple 帧头）。传输耗时由持续连接的本机 TCP 回环测得。每轮将预编码的整份帧流写入 socket，从开始写入到读到接收端在收齐后立即回送的 1 字节确认；建连、切分、压缩、编解码和内容校验均在计时之外。每档预热 20 轮，再交替两组先后顺序测量 31 轮，取中位数。归档数据使用 OpenJDK 21.0.7，回环未限速。

复现：从仓库根目录执行 `mvn -pl ripple-common -Dtest=CompactWireTest test`，输出中 `WIRE_RESULT` 行对应原始测量。`mvn test` 运行全仓测试。
