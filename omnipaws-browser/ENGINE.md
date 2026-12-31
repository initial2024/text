# GeckoView 主引擎准入记录

目标是优先评估 GeckoView。当前可编译配置仍使用 Android WebView。未引入第二个引擎、安装扩展、连接代理或让两种引擎共享目录。未进行两引擎性能比较。

## 本轮查到的材料

旧仓库的 [R5.1 记录](../original-core-addon/integrated-v05/OMNIPAWS_R51_VERIFICATION.md) 和 [R5.2 记录](../original-core-addon/integrated-v05/OMNIPAWS_R52_RELEASE_PREFLIGHT.md) 给出旧版 GeckoView 153.0.4、构建号 20260810162159。未以旧 APK 作为输入，也没有从中恢复代码、库或资源。

本轮只读核对 Mozilla 的 FIREFOX_153_0_4_RELEASE 标签。以下 Java 文件头为 MPL-2.0。发布制品仍要另查第三方许可、NOTICE 与适用的源码提供义务。未证明此标签和历史应用二进制逐字节对应。

| 官方源文件 | 本次读取的 Git blob | 可依赖的接口和限制 |
| --- | --- | --- |
| [GeckoSessionSettings](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoSessionSettings.java#L85-L97) | 2229122e7051c7d32fc612613223edbc7f47041b | contextId 持久分区 Cookie 和 localStorage，null 取消隔离。应在打开会话前绑定非空、不可变的空间标识。 |
| [StorageController](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/StorageController.java#L158-L178) | e26abea472a3743f0daef91fec5254f294ce7a8e | 引擎负责转换 contextId。不能用备注、邮箱或会话临时票据代替。切换不清除数据。 |
| [GeckoRuntime](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntime.java#L275-L283) | f8ed12aa6c5e1ae2eae84b1a7b5a154419efd51f | 进程内单运行时。扩展控制器和自动填充委托在运行时级别，不能推断按会话分开。 |
| [GeckoRuntimeSettings](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntimeSettings.java#L45-L55) | cb258499ada4bc50214bae548023ec88007e80d9 | 有启动参数接口。没有证据证明现有八个私有进程能安全复用引擎子进程服务、目录与锁。 |
| [WebExtensionController](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/WebExtensionController.java#L899-L1010) | 30381ffebdd6ba9f5bd9f3eba35fa8f8ec972caa | 有 list、enable、disable、uninstall 及 install。普通扩展也要核验许可、签名、用户授权、跨空间可见范围和撤销。未确认前不启用。 |
| [构建脚本](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/build.gradle#L188-L204) | c2e19e45d814b52b052fb2e6b4588ace0d37df8f | 发布 group 为 org.mozilla.geckoview，版本和制品名由构建逻辑计算。涉及 AndroidX、FIDO、SnakeYAML、Media3 等，不能仅凭历史版本串推断完整依赖图。 |

源码分支 b128653 含 38 个引用 org.mozilla.geckoview 的 Java 文件，没有对应的 Gradle 声明、锁或版本校验条目。已获准的 modules-2/files-2.1 缓存有 39 个 AAR 和 148 个 JAR。检查模块组、JAR 和 AAR 内 classes.jar 目录及 libxul.so，均未找到 GeckoView 运行时。没用旧宿主替代，也没下载新二进制。

## 进入下一轮的最小条件

1. 单独批准并提供 Mozilla 官方稳定构建的完整 Maven 坐标、匹配的 POM 或模块元数据、AAR 与传递依赖、ABI、校验值来源、许可及安全维护状态。核实最低 SDK、编译 SDK 和工具链要求。历史 153.0.4 仅作对照，不能据此认定仍适合上线。独立锁定并在隔离缓存中编译，保留现有无外部依赖回退配置的严格检查。
2. 经候选和设备授权后，先试单运行时、非空独立 contextId，不共享密码、授权和文件委托。按 [同源正负对照](DEVICE.md) 做 A → B → A、重启、崩溃和撤销，另测 IndexedDB、Worker、Cache Storage、HTTP 缓存、连接池和扩展后台。对照两引擎的全部可归属进程 PSS、冷启动时间、可用功能与存储。设备没有完成正向对照时不能判定隔离成功。
3. 并行独立资料目录须先核实官方支持，分别验证进程、UID、路径、独占锁、服务绑定、崩溃恢复和拒绝回落。共用 UID 仍有系统边界限制。两引擎不迁移登录，用户手动登录。
4. 原时区扩展不作为浏览器身份改写工具。保留本地换算。完整应用内代理仍关闭，须单独批准依赖和测试，覆盖文件下载、后台请求、失败行为及另一应用的对照，不改变系统网络或 TLS 信任。之前拒绝的 WebKit AAR 未重试。

## 后续正式制品核查

见 [GeckoView 162 官方输入与独立编译](ENGINE_162.md)。现已获取并校验官方稳定 ARM64 制品和 SDK37.2；旧的「授权离线缓存中无引擎」是历史状态。本阶段不改 WebView fallback，不生成 APK。完整运行依赖、引擎接入以及真实设备验收仍待解决。

后续：正式 SDK37.2 安装登记与许可核查已完成，独立 GeckoView 探针通过 AGP 9.5.3 元数据、重复类和源编译；详细复现见 [ENGINE_162.md](ENGINE_162.md)。现有 System WebView 应用未替换，真机门禁和完整引擎接入仍待完成。
