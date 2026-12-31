# 可选 GeckoView 普通浏览后端（源码门禁）

此目录是独立、未激活的普通 HTTPS 浏览器后端，使用 ENGINE_162.md 中已核验的官方 GeckoView 162.0.2 / Android SDK 37.2。没有 Activity、清单入口、现有应用源集或自动启动，不替换当前 WebView，也不处理真实账号。未运行 Gecko 引擎。

- 固定空间 ID 到非空 contextId，单默认进程 runtime / 单当前 session owner。创建、用户操作、回调和关闭均核对空间租约及 session 对象。关闭撤销绑定并释放视图，不删除数据。异常后不在同一进程继续启动。
- 普通手动 HTTPS 地址、历史前进后退、刷新、停止、加载进度；未经确认的跨来源顶层导航默认拒绝，明确用户操作允许正常跳转，外部窗口/非 HTTPS 不自动开启。延迟确认绑定当前 session、代次和来源，20 秒超时。Gecko 回调没有统一的导航/文档 ID，不能将页面回调或进度当成已验证的文档提交，重定向和事件顺序仍需真机验证。
- 权限目前一律拒绝（Android 请求没有可靠调用来源；网页权限持久化需另验），默认提示不授权，剪贴板动作拒绝，下载响应体关闭。此阶段**没有实现 Gecko 权限授权、文件输入输出、扩展、密码库或翻译接入**，它们在现有应用中的实现不变。

真实验证：
1. Bash geckoview-backend/verify.sh：复核官方文件及 15 个 ARM64 ELF 对齐；原探针 46 项、后端纯 JVM 104 项通过；实际官方 API 编译 7 个原探针 class、10 个新后端 class。
2. Bash geckoview-backend/verify-android-source.sh：重新检查两配置共 53 个独立依赖制品，10919 个常规类名、重复 0，正式 SDK37.2 / AGP9.5.3 离线 metadata、duplicate classes 和 Java 编译通过（9 个 Gradle 任务；5 个 Java 文件、29 个 class）。未生成 APK/AAB/AAR，未连接设备。

运行环境、固定输入及已授权安装 SDK 的方法见 ENGINE_162.md；脚本不下载、不改全局配置、不执行 assemble。实际应用资源/清单合并、最终 DEX/ABI、签名、安装、真实网页的存储/Cookie/Service Worker、权限以及 RAM/storage 测量仍未验收。

应用专属网络：官方 Gecko Android 扩展不支持直接使用 [proxy.settings](https://github.com/mozilla-firefox/firefox/blob/240969af5975604545e2a230c17bcb3868808f45/toolkit/components/extensions/parent/ext-proxy.js#L219-L235)；[proxy.onRequest](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/API/proxy/onRequest) 并不能证实整个应用或所有后台连接在故障时无直连。当前后端没有代理实现，不声称覆盖 DNS/下载/翻译/Worker 或其它应用；后续只考虑用户明确启用、固定应用级正常路由，不实施设备/网络身份伪装或平台验证规避。需使用合成站点和独立应用作真实范围、故障和进程冷启动验证。

后续：审计真实 UI 生命周期接入及功能保留；单独核查 Gecko 权限和文件操作的来源/归属证据；在真实设备验收后再决定引擎默认值。不以源码编译代替可安装完整版。
