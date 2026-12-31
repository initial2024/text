# 独立 GeckoView 原生宿主（不激活）

本目录接入已验证的普通 HTTPS 后端，含未登记的 Activity 源码。仅在一次性验证工程中登记或未来单独审验的 `app.omnipaws.geckobrowser` 默认进程，不在原 WebView app 的清单、Gradle 源集或入口中；没有安装、启动或共享旧包账号和数据。

- 手动创建/选择最多八个本地空间，显示账号序号和别名，普通地址、前后导航、刷新/停止，折叠工具；仅显示浏览引擎报告的网址/来源，不把回调当成登录或网站身份验证。
- 复用 Spaces、EmailNote/VaultKey、Ui、ClockPanel/LocalTools 的真实实现：邮箱备注手动输入、本机加密、显示 15 秒、明确点击复制、二次确认清除；本地时区换算不改变网站时区。既有 NoteBar 绑定 WebView Activity，不能直接复用。
- 切换、退后台、恢复、退出先撤销宿主 visit/弹窗代次，再关闭引擎，最后精确释放旧租约；清理失败停止，不自动重开。跨来源确认关联精确问题对象，超时/取消后关闭对应宿主弹窗，迟到回答不会继续；对话框和 Activity 设置防截屏标志，禁止预设自动填充，真实系统行为仍待验证。
- Gecko 网站权限继续全部拒绝。网页文件、下载、密码管理、选文翻译、扩展和应用专属代理尚未移植；完整 WebView 源码不删，见 ../source-check/README.md。无真实账号、网站流量或身份修改。

复现：`bash geckoview-host/verify.sh` 使用 pinned AAR、SDK JAR、Kotlin JAR 和完整 JDK，先重跑 46/104 项既有合成检查，再运行 31 项纯 JVM 宿主生命周期测试与真实 API 编译（12 Java 源、38 class）。`bash geckoview-host/verify-android-source.sh` 使用正式 SDK37.2 及锁定离线依赖执行 metadata、重复类、实际合并清单、资源符号和 Java 编译（11 个任务，38 class）。临时清单独立 appId，载入原 app 资源；真实合并清单包含 89 个非导出 service（42 个 isolated、47 个非 isolated）、2 个非导出 provider、2 个 Activity（仅宿主 launcher 导出）、1 个由 DUMP 权限限制的导出 ProfileInstallReceiver。五项 uses-permission 仅为网络/音频管理/唤醒及签名级 receiver 权限，不声明相机或麦克风。规范化清单投影 SHA 固定，7 个负向清单控制通过。未移除引擎原生 service，也不把其进程数当成系统级账号隔离。源码编译不是 Activity 实际 UI、Gecko 引擎执行或设备测试。

将来单独审验的宿主配置应核对实际合并清单组件、默认进程、资源、依赖、D8 和原生 ABI，限制不必要的导出和权限，测试启动/暂停/切换/崩溃、许可弹窗和地址布局、合成同源存储正负对照，不接入真实账号。所有未验证功能保持不可用，不能宣称完整版或系统级隔离。
