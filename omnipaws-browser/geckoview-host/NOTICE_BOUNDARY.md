# Gecko 独立工程：组件许可记录与发布前门禁

`dependency-notices.tsv` 对原固定依赖图的 58 个不同组件，记录本次复验官方 POM 的 SHA-256、直接声明的许可名称/链接、父 POM 与 SCM 来源（若有）、53 份唯一制品及 AAR 内 Java 类 JAR 可见的 NOTICE/LICENSE 文件路径。此表是源码工程恢复/核查材料，不是许可证全文，也不是发布授权。没有为生成表更改引擎或依赖。

- Mozilla 正式稳定 [GeckoView ARM64 162.0.2 POM](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/162.0.20261218144139/geckoview-arm64-v8a-162.0.20261218144139.pom) 声明 [Mozilla Public License 2.0](https://www.mozilla.org/MPL/2.0/)，POM SCM 标注 [固定上游修订](https://hg.mozilla.org/releases/mozilla-release/rev/b9752a64d66f3a56ba7c6ae2811da23650f41a50)。未修改上游引擎，未把其二进制加入源码仓库。
- 58 个组件中，55 个 POM 有直接许可声明（含 4 个 Android SDK License）；Guava、failureaccess、listenablefuture 的直接 POM 未声明，须独立复核父 POM/上游许可。AAR 内资源及原生代码的完整第三方通知、源代码提供方式及专有 SDK 分发条件仍待核查。表中缺失声明、归档内未找到 NOTICE 路径或别名组件不代表无义务。
- 只执行源码/依赖/清单检查。后续任何实际分发候选必须依据对应上游真实源与第三方许可，提供应保留的完整 notice/license/source 信息，检查最终 APK 没有遗漏；不能用此账本代替发布合规检查。不擅自删除依赖通知、引擎模块或本机资料以压缩体积。
