# Ripple 断线补发与去重

本次扩展属于课程工程，默认关闭。发送端可以重复传输，接收端对同一个操作 UUID 只写入一条消息。故障注入验证了消息表的插入次数，不涵盖外部业务副作用、跨节点全局顺序或永久掉线。

## 运行条件

为每个进程使用独立的文件型 SQLite 数据库。集群成员列表必须完整，节点、发布目标、订阅回调地址和端口应保持不变。使用固定的客户端 API 端口。测试及切换前请先保留现有数据库，建议从一组新数据库开始。不要在任务尚未排空时切换拓扑、改用旧版节点、复用其他客户端的回调地址或关闭可靠模式。

在所有参与者启动时使用相同的配置。以下内容可写入各进程实际读取的 ripple.properties，或通过同名 JVM 系统属性传入。JVM 参数优先。

~~~properties
ripple.storage.backend=sqlite
ripple.delivery.mode=unordered
ripple.delivery.durable=true
ripple.delivery.maxPending=100000
~~~

各节点不要配置有序的单独覆盖项。不开启本模式时，项目的原有单发、批量和顺序交付配置仍可使用。启用压缩时，通信双方要使用匹配的帧配置。批量白名单只填支持批量帧的服务端，不能把客户端回调地址列入。

## 交付语义与设计取舍

1. 客户端 DurablePublisher 实现 PublicationSender，先把 PUT、DELETE 或增量请求以普通消息体格式写到本地发件箱。DeliveryPump 调用被装饰的发送器，重试和重启后仍使用原 UUID 及原目标。客户端调用返回表示本地入队。手工再次调用业务 API 会产生新的操作 ID。
2. 接入节点沿用操作 UUID。SqliteJournal 在独立的 JDBC 连接上把 delivery_seen、业务消息和所有目标的 delivery_outbox 行置于同一事务。每个目标有独立的 ticket。提交失败回滚，上游未确认的任务可以再试。PUT 成功只代表接入节点提交成功。
3. 源节点直接向配置中的其他服务器复制，各节点直接通知本地已登记订阅者。这个选择会改变源节点承担的流量。重启会从 delivery_subscription 恢复已登记的订阅。订阅和退订请求本身未实现持久重发。退订只影响后续更新，此前已入队的通知仍会重试。
4. ReplicationSender 用请求 UUID 关联本次响应，业务去重则使用消息 UUID。SUCCESS 或 DUPLICATED 才能完成该目标任务。断线、超时、存储失败或进程退出时，尚未确认的任务仍在磁盘。delivery_pin 触发器保护待发正文，所有目标确认后才允许历史回收。delivery_seen 目前无限期保留，需监控磁盘，不应在仍有可能重放时清理。
5. DeliveryPump 每轮最多领取 64 项，轮次间隔 50 ms。RetryPolicy 按 1、2、4、8 秒后封顶的基数加入小于 25% 的随机抖动。每次领取先写入下次到期时间，再进行网络操作。数据库达到容量上限时，新增任务会失败并回滚。上游已入队的消息保留。单库默认最多 100000 项，此限制按任务数计算，无法代替磁盘配额。
6. 要求数据库完整、时钟正常推进、目标地址可用、消息在协议尺寸内，且连接恢复时间和处理能力足以完成重试。请求类型和地址均假定来自受信任的课程实验环境。此版本未提供动态成员迁移、端点身份认证、永久坏消息处置、顺序重放或去重表的自动清理。接收端可能因重试顺序不同而对同一键先看到后发的更新。依赖操作顺序时应另外实现持久序号和缺口恢复。

## 构建与复核

在包含 pom.xml 的 Ripple/Ripple 下执行。复核环境为 Windows、JDK 21、Maven 3.9.9 和 Python 3.13。首次下载依赖需联网。已缓存时可在 Maven 命令中加入 -o。

~~~powershell
mvn -B package
python scripts/test-durable.py
python scripts/test-durable.py --packed
~~~

脚本读取两个模块的发布包和客户端测试类。每次创建全新的临时目录，启动 A、B 两个服务端和兼任发布者与订阅者的 C。仅操作本机回环连接和自己创建的进程，不更改系统网卡。控制台首行 RUN 给出日志和数据库路径。使用 Python 3.12 或更高版本，保持断言开启。

测试代理截断三段通信、丢弃成功响应，并在回调端离线时终止 A、在发布目标离线时终止 C。恢复时复用对应数据库。测试数据库使用额外的审计触发器记录每次实际 INSERT，避免把已回收的历史行误算成丢失。打包帧组另测 1 KiB 文本压缩、16 条连续更新和批量请求截断。普通帧组共 8 条，打包帧组共 25 条。每组单独执行，不能由此推导所有故障组合的概率或延迟上限。

结果见 [本次运行记录](DurableDelivery.validation.txt) 和 [三端逐条核对表](DurableDelivery.audit.csv)。启动时会给每条测试消息分配新 UUID，批次数和等待时间也会变化。

## 运行成本复核

SqliteJournalTest.compareLocalOutboxCosts 每轮使用新的数据库，分别对 128 个不同键各写入 1024 字节 ASCII 正文，以轮换顺序测试 0、1、2 个目标。每组都包含去重记录和原文。文件增量为建表后到写入结束时主库文件字节数之差，计时不含发送、领取、确认或物理网卡流量。三轮中位数分别为 296.96、323.35、340.37 ms。主库分别增长 196、224、252 KiB。结果受存储设备、缓存和 SQLite 页分配影响。

用下面的只读查询检查待发任务和累计收件数。可靠模式的进度以新表为准。

~~~sql
SELECT host, port, COUNT(*) AS pending, MAX(attempts) AS max_attempts
FROM delivery_outbox GROUP BY host, port;
SELECT COUNT(*) AS accepted FROM delivery_seen;
~~~
