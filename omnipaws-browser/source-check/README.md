# 原 WebView 独立应用完整源码复核

在正式安装 SDK37.2、Build Tools36.0.0、完整 JDK21、Gradle9.6 与已核验离线缓存的临时 AGP9.5.3 工程中，复制现有 WebView app 的全部 main 源码/清单/资源，不修改原项目及其 SDK35/AGP 配置。保持 minSdk28、targetSdk35、Java8、应用 ID 和资源不变。AGP9 默认内置 Kotlin 会自动增加 stdlib/annotations，已按 [Google 官方文档](https://developer.android.com/build/migrate-to-built-in-kotlin) 对纯 Java 模块关闭 Kotlin；编译和运行依赖仍均为零，不削弱依赖门禁。

实际测试：841 JVM（含 92 项 WebView 翻译交付断言、346 项地址编辑与导出状态断言）、18 合成 DOM、3 registry 成本检查；AGP 12 个任务，包括实际清单处理、资源符号与 Java 编译、元数据和重复类检查；24 个应用 Java 源共 59 个 class。实际合并清单检查：8 个不同私有空间进程，仅大厅导出，7 个负向变更均拒绝。没有 APK/AAB/AAR。原固定构建环境仍有独立验收条件；不代表最终 APK、资源链接、D8、安装或真机登录已验证。

复现：使用 ENGINE_162.md 中正式安装的 SDK 和离线缓存，运行 `bash source-check/verify-webview-sdk37.sh`。此脚本不可替代原工程的发布门禁。

## 体积与内存决策依据

同一官方 GeckoView ARM64 AAR 的实际 ZIP 清单：文件 94,011,155 bytes，解压内容合计 200,201,327 bytes；15 个 native .so 文件展开 182,847,360 bytes、压缩约 77,432,403 bytes。当前系统 WebView 应用图的第三方依赖为 0，浏览器内核由系统提供。以上是输入制品开销，**不是安装占用、最终 APK 或运行 PSS**；系统 WebView 本身也有系统存储与独立渲染进程。比较时需按 DEVICE.md 测总进程 PSS、应用 appBytes+dataBytes、冷启动、切换次数、功能可用性和正反存储隔离证据，再选择默认引擎；不为缩小体积而删除必要功能。
