# Ripple 2.4 本地双端演示

在独立的 `ripple-2.4-delivery` 工作树、分支 `2.4` 上交付，起始提交 `a4496d2`。脚本只管理本工作树 `.ripple-demo` 中记录并通过身份验证的演示 Java 进程。不会更改主工作区、2.3 或已有 run-local。

## 一键启动

Windows 安装 JDK 8 或更新版本，确保 `java` 在 PATH 中。首次构建需要 Maven 3；把 `mvn` 加入 PATH，或设置 `MAVEN_HOME`。双击根目录 `start-demo.cmd`，或者在任意当前目录执行脚本的完整路径：

```powershell
.\start-demo.cmd
.\start-demo.cmd stop
.\start-demo.cmd restart
.\start-demo.cmd status
```

首次启动或 Java / POM / 发布描述文件比发布包更新时，脚本自动运行 `mvn package`（包含测试），然后解压两端实际 Maven 发布包。没有 Maven 时会明确提示，不会启动旧版本。也可以指定 Maven：

```powershell
.\start-demo.cmd -Maven 'C:\工具 目录\apache-maven\bin\mvn.cmd'
.\start-demo.cmd -Build -Maven 'C:\工具 目录\apache-maven\bin\mvn.cmd'
```

两端真正通过本机 TCP 相连；服务端节点 ID 为 1，star 拓扑，客户端 hashing 选择器只选择这个节点（candidateCount=1、divisor=1）。默认端口如下：

| 用途 | 地址 |
| --- | --- |
| 服务端 UI / 运行配置 | `http://127.0.0.1:24180/Runtime` |
| 客户端 UI / 运行配置 | `http://127.0.0.1:24181/Runtime` |
| 服务端 TCP API | `127.0.0.1:24101` |
| 客户端订阅回调 TCP API | `127.0.0.1:24102` |

HTTP 页面实际返回成功后，脚本通过 Windows 系统关联调用默认浏览器，分别打开两个有效 UI URL。重复 start 只显示运行状态，不再打开标签页。自动测试使用：

```powershell
.\start-demo.cmd -NoBrowser
.\start-demo.cmd restart -NoBrowser
```

如果端口被其他程序占用，脚本明确报错，保留其他进程。可同时传入四个不同空闲端口；后续 restart 需再次带上这些端口参数：

```powershell
.\start-demo.cmd -ServerApiPort 25101 -ClientApiPort 25102 -ServerUiPort 25180 -ClientUiPort 25181 -NoBrowser
```

默认 HTTP 就绪超时为 45 秒，可通过 `-TimeoutSeconds 90` 调整。启动失败显示日志路径与末尾诊断，并停止本次已启动的进程。缺一端、残留状态可以执行 restart；启动器使用文件锁防止并发执行。停止前同时核对 PID、进程启动时间与随机所有权标记，发现身份不符会拒绝停止，不能借页面控制其他进程。`stop` 在 Windows 终止所持有的两个 Java 进程，保留数据；演示过程中请先等写入完成再停止，不承诺正在执行的异步请求完成。

## 页面如何配置

两端首页和原有侧边栏都有中文“运行配置”入口。保留原有配置管理、订阅管理、语言和导航。

| 可选择项 | 页面 / 范围 | 实际配置 |
| --- | --- | --- |
| sqlite / dir / memory / pm | 分别设置服务端、客户端存储 | `demo.server.backend` / `demo.client.backend` 映射为真实 `ripple.storage.backend` |
| legacy / packed 帧 | 两端共享，packedFrame 开关 | `ripple.wire.packedFrame` |
| 帧压缩 | 两端共享，需要 packedFrame=true | `ripple.wire.frameCompression` |
| 普通 / compact 消息编码 | 两端共享，compact 开关 | `ripple.wire.compact` |
| single / batch | 服务端间复制聚合 | `ripple.sync.mode` |
| unordered / ordered / key-ordered | 服务端间投递顺序 | `ripple.delivery.mode` |

页面逐项展示“当前生效”“下次启动”和“待重启 / 已生效”。保存写入固定 `.ripple-demo/ripple.properties`；不会修改根目录用户 `ripple.properties`。两端共用同一个文件，所以不会把协议保存成两套不同值。启动器生成固定 `startup.properties` 快照，保证两端在同一轮启动中使用相同版本；即使启动间隙保存，修改也只在下一轮生效。保存后执行 `start-demo.cmd restart` 同时重启两端，启动 Main 读取真实配置并交给原有存储、线协议、复制和投递工厂。运行中不会假装热切换；只重启一端可能暂时协议不一致，必须使用统一命令。

页面不接受自定义文件路径、JVM 参数、命令或进程 ID。仅演示标记启动的本机回环 UI 允许写入；使用随机表单令牌、合法枚举、角色允许列表、跨进程文件锁、原子替换和旧表单版本检查。其他配置项会保留；运行配置保存会规范化 properties 格式，不保留注释。客户端不能修改服务端存储及复制/投递设置。

PM 的实际实现通过 `PMCacheAdapter` JNI 访问本机缓存；缺少 JNI 时项目会回退到文件存储。为防误认为是持久内存性能，默认禁止页面选用 PM。确认本机依赖及回退限制后，可在固定演示文件手工设置 `demo.pm.ready=true`，再选择 PM；缓存与数据路径由程序固定生成，无需页面输入。`demo.pm.ready` 是人工确认标记，不是检测硬件的结果。

单服务端不能演示跨服务端复制，因此 single/batch、投递顺序设置能被真实工厂加载，但无法在这个演示中观察其跨服务端效果。不要把客户端读写成功解释成跨服务器复制测试。既有按 peer 的 delivery 覆盖项若手动加入演示文件仍遵守原工厂优先级；页面只修改默认模式。演示模式为确保选择生效，明确用共享文件覆盖继承的 `RIPPLE_SYNC_MODE` / `RIPPLE_DELIVERY_MODE`；普通启动方式优先级不变。

## 演示键值读写

1. 客户端“添加订阅”填写应用名和键，例如 `课堂` / `demo`。
2. 客户端“修改配置”填写同一应用和键、输入新值并提交。请求通过真实 TCP 写入服务端。
3. 两端“获取配置”查看值和历史；客户端收到服务端的订阅推送。
4. “修改配置”顶部下拉框可直接选择本地已有应用和键，再输入新值。新键仍可手工填写。
5. 在服务端修改相同键，客户端订阅页及配置页可继续查看真实推送结果。

## 数据和日志

- `.ripple-demo/data/server/<backend>/` 与 `.ripple-demo/data/client/<backend>/` 隔离两端、各存储类型的数据。
- 切换后端不迁移数据；原后端数据保留，切回可继续读取。memory 重启丢失数据。
- `.ripple-demo/logs/<role>-<随机标记>.out.log` 和 `.err.log` 每轮独立，错误时优先查看 err 日志。
- `.ripple-demo/processes.json` 记录本脚本启动的进程，启动器从不扫描并结束其他 Java 进程。
- `.ripple-demo/dist/` 解压实际 tar.gz 发布包。整个演示目录被 Git 忽略。
- 停止之后如需清理，请人工确认路径后处理本工作树的 `.ripple-demo`；脚本不删除用户数据。

## 验证

```powershell
mvn test
mvn package
python scripts/test-demo.py
```

自动 smoke 测试复制源文件和已构建发布包到带中文和空格的临时目录，从其他当前目录调用 `.cmd`，使用四个随机空闲端口，并禁用浏览器。覆盖重复启动、HTTP 双页、真实订阅读写、非法配置 / CSRF / PM 依赖拒绝、旧表单冲突、保存后统一重启及实际配置状态、协议组合、进程身份拒绝和端口冲突，最终停止它自己启动的进程。打印的临时目录保留验证日志，不操作用户运行中的默认演示。

本轮实际执行结果与截图见 `LocalDemo.validation.txt`。

页面截图：[服务端](local-demo-screenshots/server.png)、[客户端](local-demo-screenshots/client.png)、[待重启与旧表单保护](local-demo-screenshots/pending-and-stale-form.png)。
