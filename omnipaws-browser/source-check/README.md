# 原 WebView 独立应用完整源码复核

在正式安装 SDK37.2、Build Tools36.0.0、完整 JDK21、Gradle9.6 与已核验离线缓存的临时 AGP9.5.3 工程中，复制现有 WebView app 的全部 main 源码/清单/资源，不修改原项目及其 SDK35/AGP 配置。保持 minSdk28、targetSdk35、Java8、应用 ID 和资源不变。AGP9 默认内置 Kotlin 会自动增加 stdlib/annotations，已按 [Google 官方文档](https://developer.android.com/build/migrate-to-built-in-kotlin) 对纯 Java 模块关闭 Kotlin；编译和运行依赖仍均为零，不削弱依赖门禁。

原 v6 基线测试含 892 JVM（含 92 项 WebView 翻译交付断言、346 项地址编辑与导出状态断言、51 项平台分组/名称/分类断言）、18 合成 DOM、3 registry 成本检查及基于正式 SDK API 公共表的 6 项源代码否定控制；AGP 12 个任务，包括实际清单处理、资源符号与 Java 编译、元数据和重复类检查；25 个应用 Java 源共 62 个 class。实际合并清单检查：8 个不同私有空间进程，仅大厅导出，7 个负向变更均拒绝。没有 APK/AAB/AAR。原固定构建环境仍有独立验收条件；不代表最终 APK、资源链接、D8、安装或真机登录已验证。

本地候选新增手动登记与归档、文件、本地小窗及相应负向检查。源码入口将这三组测试和 13 个源码变异纳入复核，完整编译检查更新为 31 个应用 Java 文件、76 个 class。原 62 个 class 只对应 v6。真机 WebView、SAF、登录、布局和切换仍须单独验收。

复现可使用 ENGINE_162.md 中正式安装的 SDK 和离线缓存，运行 `bash source-check/verify-webview-sdk37.sh`。此脚本不可替代原工程的发布门禁。

## 体积与内存决策依据

同一官方 GeckoView ARM64 AAR 的实际 ZIP 清单：文件 94,011,155 bytes，解压内容合计 200,201,327 bytes；15 个 native .so 文件展开 182,847,360 bytes、压缩约 77,432,403 bytes。当前系统 WebView 应用图的第三方依赖为 0，浏览器内核由系统提供。以上是输入制品开销，**不是安装占用、最终 APK 或运行 PSS**；系统 WebView 本身也有系统存储与独立渲染进程。比较时需按 DEVICE.md 测总进程 PSS、应用 appBytes+dataBytes、冷启动、切换次数、功能可用性和正反存储隔离证据，再选择默认引擎；不为缩小体积而删除必要功能。


## API 兼容与正常 Release lint 复核

在相同官方 SDK37.2 / AGP9.5.3 / Gradle9.6.0 / JDK21 工具链中，用独立、无 debug 覆盖层的源码工程实跑 `lintRelease`，严格离线依赖校验通过，未调用 assembleRelease。初始 fc5a564 在 Android API 29 分支使用 API 30 的 View 内容捕获方法，报告 2 errors、5 warnings。修复后正常 lint 14/14 个任务完成，**0 errors、3 warnings**。未启用 baseline、抑制规则或禁用 lint。剩余三项警告是原目标 API 35 并非最新、无 AndroidX 依赖的系统翻译适配器 `@TargetApi(31)` 注解建议、中文账号标题本地化建议；系统翻译的真正调用入口增加了显式 API 31 守卫。最低和目标 API 不变，不为消除警告新增依赖或改变已设目标。以上仅源代码与工具链验证，不代表正式 Release APK、设备安装或实际内容捕获/系统翻译行为通过。


## 分平台入口恢复与验证

旧源码 `original-core-addon/integrated-v05/library/src/main/java/com/omnigate/integrated/AccountBrowserSlots.java`、`AccountQuickSwitchRows.java` 和 `OGPROFILE01_MULTIPLE_ISOLATED_ACCOUNTS.md` 记录五个固定平台及旧平台分组；新独立应用恢复手动分类及首页快捷入口，另保留通用组。51 项新增 JVM 断言包括五个独立真实 JVM 子进程的并发类别/改名及重启读取、原登记字节和 ID/后缀保留、过期原值拒绝、错误分类和符号链接、故障写入与创建后失败、8空间硬上限。4 项静态负向测试核对官网只由明确按钮和菜单进入原手动 HTTPS 导航门禁。最终源码 892 JVM、18 DOM、3 成本、6 API+4 导航否定控制、实际 AGP 12/12 任务、62 类、0依赖、7 清单负向控制均通过；正式严格离线 lintRelease 14/14，0 errors、3 原有 warnings。未构建 APK 或测试实际设备；不据此证明实际网络、浏览器存储隔离或代理。

默认命名和系统快捷返回卡的追加源码门禁见 [UX_RETURN_CARD.md](../UX_RETURN_CARD.md)。只新增一个私有原生画中画卡片 Activity，八个网页 Activity 仍不得进入画中画。相关名称、策略、源码和实际合并清单测试均由现有入口运行。
