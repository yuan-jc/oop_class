# 面向对象程序设计

中国科学院大学《面向对象程序设计》课程作业与项目汇报。

## 期末项目：Ripple 弱网带宽优化

- [源码与测试](Ripple/Ripple/) · [项目说明与实验索引](Ripple/) · [Windows 本地演示](Ripple/Ripple/documents/LocalDemo.zh-cn.md)
- 最终报告：[PDF](期末汇报/Ripple带宽优化与面向对象设计最终报告.pdf) · [Word](期末汇报/Ripple带宽优化与面向对象设计最终报告.docx)
- 期末演示：[PPTX](期末汇报/ppt/Ripple弱网带宽优化.pptx) · [离线 HTML](期末汇报/ppt/Ripple弱网带宽优化.html)（下载后用浏览器打开）
- [UML 图集与 PlantUML 源文件](期末汇报/UML/) · [汇报素材](期末汇报/ppt/assets/)

课程代码以 `Ripple-versions` 的 `2.4` 分支（`85dfe4b`）为基线，并包含最终报告中的 `ValueCodec` 正文压缩策略与 `BatchPolicy` 批量复制策略。外层 `Ripple/` 保存实验和历史材料，内层 `Ripple/Ripple/` 是 Maven 工程。

在仓库根目录执行（JDK 8 或更高版本、Maven 3）：

```sh
cd Ripple/Ripple
mvn package
```

`package` 会运行测试，并在 `ripple-server/target/` 和 `ripple-client/target/` 下生成发布包。Windows 用户也可在工程目录运行 `start-demo.cmd` 启动本地演示，运行 `start-demo.cmd stop` 停止。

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
