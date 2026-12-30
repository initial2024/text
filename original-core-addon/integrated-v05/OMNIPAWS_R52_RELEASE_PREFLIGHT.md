# OmniPaws R5.2 发布前源码验收

基线为 R5.1 `020c85c720666a654ce8ef76e0b9c4bfe91c67c0`。按 [QA_AGENT.md Q 节](../../QA_AGENT.md#q-omnipaws-账号空间长期验收指引) 执行源码验收。浏览器探针和原生兼容边界见 [R5.1 验证说明](OMNIPAWS_R51_VERIFICATION.md)。

## 版本、签名和依赖

| 检查对象 | 实测或源码记录 |
| --- | --- |
| 冻结原包 | `BASELINE_LOCK.json` 指定 SHA-256 `16d78e8a33452571ae18ee13dcd792bd06a4e9b4d185ebda004c14295a88a355`。用 Build Tools 35.0.0 的 aapt2 实读包名 `com.deepseek2.app`、versionCode 14、versionName 1.9.0、minSdk 26、targetSdk 34。原包 manifest 记录 compileSdk 36。 |
| 冻结原包签名 | keytool 读到 v1 证书 SHA-256 `7641b652316673d7c688267c4cf87676c2b60220be17e08c4c342a2374d3fffd`。apksigner 普通验证退出 1，目标 SDK 34 要求 v2 或更高签名。该文件仅用作只读基线。 |
| 兼容线签名和版本 | 仓库签名策略固定 alias `omnigate-test` 与证书 SHA-256 `bfdc4de8538066d29ecd17e80ab651d38ae3c440713f9651bd8ce1c81015d27d`。历史私有集成文档记录 `com.omnigate.core`。根模块的 `com.omnigate.sidecar` 与冻结原包是不同包。覆盖升级需以测试设备已安装的私有兼容版和实际候选包为准，核对两侧包名、签名与版本序列。R5.2 是源码修订编号。 |
| 构建依赖 | 兼容库 AGP 8.7.3、compileSdk 35、minSdk 26、Java 17、OkHttp 4.12.0，AndroidX Core 1.13.1 为 compileOnly。仓库工作流声明 Gradle 8.10.2。本次用 JDK 21、Android SDK Platform 35 revision 2、Okio 3.6.0、Kotlin 标准库 1.9.10、测试用 JVM JSON 20240303。读取七个本地 JAR，核对关键类、归档完整性及 SHA-256，并比对 SDK ZIP 和 AndroidX AAR 中的字节。 |
| DEX 依赖边界 | 冻结原包 AndroidX Core 元数据为 1.18.0，`CoreComponentFactory` 定义在 classes.dex，Kotlin `Intrinsics` 在 classes2.dex，GeckoRuntime 在 classes3.dex。代表性 OkHttpClient 和 Okio Buffer 类在原包 DEX 类定义中未找到。实际合并仍须审计依赖闭包、ABI、重复类、资源和签名。可选 ML Kit 使用单独的依赖闭包。 |

公开签名配置和包名记录来自 [签名策略](../SIGNING_POLICY.md)、[私有兼容线交接](OGTRANSLATE12_OFFLINE_MODEL_AND_APP_LOCALE_HANDOFF.md) 及 [Gradle 配置](library/build.gradle)。兼容层的 SDK 35 编译与冻结 APK 的 manifest compileSdk 36 是两个已核对的输入。当前阶段已验证 SDK Java 编译。Gradle 依赖解析、D8 产物、合并 manifest、签名密钥与候选包验证待独立发布验收。

源码门禁核对暂存区和工作树中 24 个受保护路径及工作流目录，以及访客类中五处原目录构造。账号空间登记、历史使用标记、账号标签、下载状态、上传暂存、私有下载、访客标记和密码库仍分别使用原有名称及路径。门禁报告源码差异和本地 JAR 校验结果。

## 修复与已执行的验收

新增回归先在 R5.1 复现两个问题。恢复线程拿到磁盘文件锁后被会话检查识别为有效访客。只有旧 ID 的关闭调用也会尝试清理另一个 JVM 正在使用的访客目录。R5.2 为恢复和关闭共用独占清理标记，归属查询只认可本进程仍在使用的访客租约。同一访客的重复关闭和后台恢复竞争时，只有已持有租约的关闭线程继续处理。

`run.sh` 运行九个独立 JVM 子进程，以匿名管道协调操作。70 项检查覆盖操作系统的文件锁、活跃占用、四次所有者强制终止、两次恢复中断、并发关闭、重复恢复、相邻目录和跨进程过期的合成选择器标记。它使用实际生产租约代码、真实本地文件锁和临时合成文件。Android `Context`、Gecko 会话和文件选择器使用测试替身。两个进程以同一 UID 启动时均能读取合成目录。写者之间的文件锁协议无法提供系统级保密边界。

| 入口 | 结果 |
| --- | --- |
| 源码验收 | R2 三组 248、8、9，R3 173，R4 45，R5 91，R5.1 158。R5.2 物理进程 70，模拟权限 43，13 个源码检查脚本及 52 个 Java 文件解析均通过。 |
| 严格 SDK 编译与传输模拟 | 114 个 Java 文件、209 个类。仍有 AndroidX `RestrictTo.Scope` 缺失警告和弃用提示。44 项传输检查通过，两个不同 POST 各写一次。 |
| 离线报告校验 | 12 项通过。空模板、缺少正向对照、未确认前置条件、错误角色、缓存未命中及外来值均有覆盖。 |
| 桌面 Firefox 153.0 | 208 个观察值中含 24 个故意错误角色对照。A、B 分别读回原标记。两次重启时 HTTP 缓存未命中，其他七项恢复。桌面 G 是测试上下文。 |

从仓库根目录执行，`DEPS` 指向 [R5 说明](OMNIPAWS_R5_ACCOUNT_ISOLATION.md#复测) 所列离线依赖目录。Firefox 探针使用预装 Playwright 与配套浏览器。各命令只使用本地输入。

```bash
tests=original-core-addon/integrated-v05/tools/account-isolation-tests
python3 -B "$tests/release_preflight.py" --deps "$DEPS"
bash "$tests/run.sh"
bash "$tests/run-transport.sh" "$DEPS"
python3 -B "$tests/storage/test_device_report.py"
python3 -B "$tests/storage/run_firefox.py"
```

## GeckoView 153.0.4 的源码边界

冻结原包的 DEX 与 omni.ja 显示构建号 20260810162159，发布修订号 `54be19de0e08edff0b797e55fd935dd3978b0a6d`。原包的 `GeckoViewNavigation` 为浏览器设置 `geckoViewSessionContextId`。权限通知、存储枚举和撤销构造 principal 时使用 contextId 与 privateBrowsingId。下面的链接固定到 Mozilla 的 153.0.4 发布标签。原包执行时与发布源码的逐路径对应仍需设备验证。

| 范围 | 源码证据与实测边界 |
| --- | --- |
| Cookie、localStorage | GeckoSessionSettings 公开约定基于 contextId 的隔离。CookieService 从 channel 取得存储 principal 属性。普通空间和访客的具体行为仍走真机矩阵。 [会话设置](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoSessionSettings.java#L84-L96) · [Cookie](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/netwerk/cookie/CookieService.cpp#L383-L422) |
| IndexedDB、Cache Storage | IndexedDB 使用经验证的 principal 元数据，Cache Storage 的 ManagerId 取得 quota origin。Quota 对普通内容 principal 拼接 origin suffix，包含 GeckoView 的 context 属性。嵌入运行中的实际落盘目录和恢复待测。 [IndexedDB](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/dom/indexedDB/ActorsParent.cpp#L15106-L15110) · [Cache Storage](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/dom/cache/ManagerId.cpp#L18-L29) · [Quota](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/dom/quota/PrincipalUtils.cpp#L95-L111) · [属性编码](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/caps/OriginAttributes.cpp#L249-L255) |
| Service Worker | 注册表由 principal origin 参与索引，BasePrincipal 的 origin 含 suffix。注册、控制、消息需分别测。 [Worker 索引](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/dom/serviceworkers/ServiceWorkerManager.cpp#L1850-L1864) · [origin](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/caps/BasePrincipal.cpp#L75-L85) |
| HTTP 缓存与连接 | 缓存前缀写入 OriginAttributes suffix，普通连接键也追加 suffix。连接合并、代理、DNS、预连接及 TLS 缓存仍需分别核对；本地 HTTP 探针仅统计资源缓存请求。 [HTTP 缓存键](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/netwerk/cache2/CacheFileUtils.cpp#L189-L213) · [连接键](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/netwerk/protocol/http/nsHttpConnectionInfo.cpp#L283-L289) |
| 权限、扩展和输入 | 原包的权限 principal 有 context 与私密标记，兼容层逐次核对。GeckoRuntime 暴露运行时级 WebExtensionController 和共享自动填充委托。辅助空间使用空存储委托和自身密码库入口。扩展后台存储及代理规则、系统输入法、剪贴板策略、系统自动填充与密码库认证分别待测。 [运行时委托](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntime.java#L646-L652) |
| 进程与配置目录 | GeckoRuntime 构造处限制单进程实例。Mozilla 配置目录选择和 profile 锁提供试验依据，当前生产环境使用原目录。后续独立宿主须记录实际 PID、UID、根目录与本地缓存目录，在空测试资料验证锁竞争、失败退出和子进程路由。Android 同 UID 进程共享应用沙箱权限。 [运行时](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntime.java#L262-L284) · [目录选择](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/toolkit/profile/nsToolkitProfileService.cpp#L1707-L1740) · [锁](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/toolkit/profile/nsProfileLock.cpp#L436-L505) · [Android 沙箱](https://source.android.com/docs/security/app-sandbox) |

## 独立设备验收与结果记录

1. 取得独立授权并使用专用设备或模拟器。使用与日常数据分离的应用资料，确认只有合成空间和合成文件，阻断非回环网络。通过实际候选包的 aapt2 badging 与 apksigner 验证先核对包名、版本、完整签名和证书。覆盖升级需要与已安装测试版本匹配，失败时保留测试现场。
2. 遵照 R5.1 的回环协议，在原有浏览入口用同一测试 URL 执行 A 空白、A 写读、B 空白、B 写读，返回 A、B 核对，随后检查 G 并重建 G。保留同一个回环服务进程，避免改变来源和标记。每一步复制页面 JSON，填入报告相应字段。只在已经确认空白的合成空间写入。
3. 重启与获授权的同签名升级后逐项读取原标记。仅凭 HTTP 响应正文无法证明缓存命中，以服务计数增量为准。任一外来标记停止写入。缺失、禁用或未运行保留相应状态。按需保留权限撤销、窗口交接、系统文件选择器、真实 IME、密码库、扩展与断网恢复的独立结果。
4. 生成空报告并填写。工具验证固定字段、人工前置确认、角色和动作、正向对照与 HTTP 计数。纯本地读取合成 JSON，不调用 ADB。输出标明记录由验收人员提供。原始 URL、序列号、账号、Cookie、密码、真实文件或设备日志均不进入报告。

```bash
python3 -B "$tests/storage/device_report.py" > device-result.json
# 填入已观察到的探针报告和系统用例状态
python3 -B "$tests/storage/device_report.py" device-result.json
```

本次设备模板未填，状态 `NOT_RUN`。实际 Android GeckoView、访客、系统输入及文件提供方、同签名覆盖升级和服务端会话均待独立验收。源码阶段未生成或安装 APK。
