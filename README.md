# 面向对象程序设计

中国科学院大学《面向对象程序设计》课程作业与项目汇报。

## 期末项目：Ripple 弱网带宽优化

- [源码与测试](Ripple/Ripple/) · [项目说明与实验索引](Ripple/) · [Windows 本地演示](Ripple/Ripple/documents/LocalDemo.zh-cn.md)
- 期末报告（含第 9 章断网补发与去重） · [PDF](期末汇报/Ripple带宽优化与面向对象设计报告（修订稿）.pdf) · [Word](期末汇报/Ripple带宽优化与面向对象设计报告（修订稿）.docx)
- 期末演示：[PPTX](期末汇报/ppt/Ripple弱网带宽优化.pptx) · [离线 HTML](期末汇报/ppt/Ripple弱网带宽优化.html)（下载后用浏览器打开）
- [UML 图集与 PlantUML 源文件](期末汇报/UML/) · [汇报素材](期末汇报/ppt/assets/)
- [带宽评测工具](bench/) · [实验报告](bench/REPORT.md) · [十组测量数据](bench/archive/20261221-190045-suite-7aa83/suite-runs.csv) · [批量窗口补充测试](期末汇报/批量窗口补充测试.md)
- [断网补发与去重](Ripple/Ripple/documents/DurableDelivery.zh-cn.md) · [故障注入脚本](Ripple/Ripple/scripts/test-durable.py) · [三端核对表](Ripple/Ripple/documents/DurableDelivery.audit.csv) · [交付类图](期末汇报/UML/durable-delivery.puml)

课程工程将正文压缩和批量复制的决策分别放在 `ValueCodec` 和 `BatchPolicy` 中。第 9 章增加了基于 SQLite 的待发队列、重试和接收端去重。可靠模式默认关闭，带宽对照实验也保持关闭。

在仓库根目录执行（JDK 8 或更高版本、Maven 3）：

```sh
cd Ripple/Ripple
mvn package
```

`package` 会运行测试，并在 `ripple-server/target/` 和 `ripple-client/target/` 下生成发布包。Windows 用户也可在工程目录运行 `start-demo.cmd` 启动本地演示，运行 `start-demo.cmd stop` 停止。

打包后，在仓库根目录运行 `sudo bash bench/run.sh` 可执行带宽实验（Linux 或 WSL，依赖见 [bench 说明](bench/)）。[断网测试](Ripple/Ripple/documents/DurableDelivery.zh-cn.md) 使用本机回环代理，可单独运行。

汇报材料可直接阅读。UML 图集中的 `render.ps1` 是原制作环境的本地脚本，不随报告分发；如需重新绘图，可用 PlantUML 打开相应的 `.puml` 文件。

## 平时作业与阶段汇报

| 材料 | 内容 |
| --- | --- |
| [调研](调研/) | 调研文档与配图 |
| [Assignment 1](Assignment1/) | 汽车类和大学图书馆系统类图 |
| [项目中期报告](Ripple/middle_report/) | 带宽测试脚本设计与预实验 |
| [大作业汇报](大作业汇报/) | 弱网带宽优化报告、LaTeX 源文件与配图 |
| [设计模式重构报告](设计模式重构报告/RIPPLE抽象工厂重构.pptx) | Ripple 抽象工厂重构 |

## 作者信息

袁靖淳，中国科学院大学24级本科生，计算机系。联系邮箱：yuanjingchun24@mails.ucas.ac.cn。

Ripple 源自 [ISCAS-SSG/Ripple](https://github.com/ISCAS-SSG/Ripple)，原作者版权声明及 [Mulan PSL v2 许可证](Ripple/Ripple/LICENSE) 随源码保留。
