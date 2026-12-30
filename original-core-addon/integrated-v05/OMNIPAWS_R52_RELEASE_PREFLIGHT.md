# OmniPaws R5.2 发布前源码验收

基线为 R5.1 `020c85c720666a654ce8ef76e0b9c4bfe91c67c0`。按 [QA_AGENT.md Q 节](../../QA_AGENT.md#q-omnipaws-账号空间长期验收指引) 执行源码验收。浏览器探针和原生兼容边界见 [R5.1 验证说明](OMNIPAWS_R51_VERIFICATION.md)。

构建主机内存、模拟运行时资源、历史归档体积及独立设备计量方法见[性能实测与复测方法](OMNIPAWS_PERFORMANCE.md)。

## 版本、签名和依赖

| 检查对象 | 实测或源码记录 |
| --- | --- |
| 冻结原包 | `BASELINE_LOCK.json` 指定 SHA-256 `16d78e8a33452571ae18ee13dcd792bd06a4e9b4d185ebda004c14295a88a355`。用 Build Tools 35.0.0 的 aapt2 实读包名 `com.deepseek2.app`、versionCode 14、versionName 1.9.0、minSdk 26、targetSdk 34。原包 manifest 记录 compileSdk 36。 |
| 冻结原包签名 | keytool 读到 v1 证书 SHA-256 `7641b652316673d7c688267c4cf87676c2b60220be17e08c4c342a2374d3fffd`。apksigner 普通验证退出 1，目标 SDK 34 要求 v2 或更高签名。该文件仅用作只读基线。 |
| 兼容线签名和版本 | 仓库签名策略固定 alias `omnigate-test` 与证书 SHA-256 `bfdc4de8538066d29ecd17e80ab651d38ae3c440713f9651bd8ce1c81015d27d`。历史私有集成文档记录 `com.omnigate.core`。根模块的 `com.omnigate.sidecar` 与冻结原包是不同包。覆盖升级需以测试设备已安装的私有兼容版和实际候选包为准，核对两侧包名、签名与版本序列。R5.2 是源码修订编号。 |
| 构建依赖 | 兼容库 AGP 8.7.3、compileSdk 35、minSdk 26、Java 17、OkHttp 4.12.0，AndroidX Core 1.13.1 为 compileOnly。仓库工作流声明 Gradle 8.10.2。本次用 JDK 21、Android SDK Platform 35 revision 2、Okio 3.6.0、Kotlin 标准库 1.9.10、测试用 JVM JSON 20240303。读取七个本地 JAR，核对关键类、归档完整性及 SHA-256，并比对 SDK ZIP 和 AndroidX AAR 中的字节。 |
| DEX 依赖边界 | 冻结原包 AndroidX Core 元数据为 1.18.0，`CoreComponentFactory` 定义在 classes.dex，Kotlin `Intrinsics` 在 classes2.dex，GeckoRuntime 在 classes3.dex。代表性 OkHttpClient 和 Okio Buffer 类在原包 DEX 类定义中未找到。实际合并仍须审计依赖闭包、ABI、重复类、资源和签名。可选 ML Kit 使用单独的依赖闭包。 |

公开签名配置和包名记录来自 [签名策略](../SIGNING_POLICY.md)、[私有兼容线交接](OGTRANSLATE12_OFFLINE_MODEL_AND_APP_LOCALE_HANDOFF.md) 及 [Gradle 配置](library/build.gradle)。兼容层的 SDK 35 编译与冻结 APK 的 manifest compileSdk 36 是两个已核对的输入。本次已验证 SDK Java 编译并复核已有的独立 DEX。三个 release 配置的 Gradle 解析结果见下文。合并 manifest、最终 DEX 和候选包签名待独立发布验收。

源码门禁核对暂存区和工作树中 24 个受保护路径及工作流目录，以及访客类中五处原目录构造。账号空间登记、历史使用标记、账号标签、下载状态、上传暂存、私有下载、访客标记和密码库仍分别使用原有名称及路径。门禁报告源码差异和本地 JAR 校验结果。

## 既有文件的只读预检

基于 R5.2 `de0060b`。在仓库根目录运行。使用已经取得授权的本地测试归档、可信 Android Build Tools 35.0.0 和 [R5 说明](OMNIPAWS_R5_ACCOUNT_ISOLATION.md#复测) 所列的七个本地 JAR。不要从在用手机收集文件。工具只调用 `apksigner verify` 和 `aapt2 dump`，不调用 Gradle、D8、ADB 或签名操作。

```bash
tests=original-core-addon/integrated-v05/tools/account-isolation-tests
python3 -B "$tests/test_dex_preflight.py"
# HOST 为保存的兼容版，FRAGMENT 为已有的独立 DEX，BT 为 Build Tools 目录
python3 -B "$tests/dex_preflight.py" --host "$HOST" --append-dex "$FRAGMENT" \
  --deps "$DEPS" --aapt2 "$BT/aapt2" --apksigner "$BT/lib/apksigner.jar" > append.json
```

没有候选包时预期退出 1。将来若有单一、已签名的完整候选包，单独运行以下命令。

```bash
python3 -B "$tests/dex_preflight.py" --host "$HOST" --candidate "$CANDIDATE" \
  --deps "$DEPS" --aapt2 "$BT/aapt2" --apksigner "$BT/lib/apksigner.jar" > candidate.json
```

退出 0 只说明所给文件通过有限静态检查。退出 1 时查阅 `file_errors`。参数错误、异常退出或缺失报告都应停止。所有报告均为 `release_ready=false`，`unverified` 列出需要独立验收的项目。测试采用合成类名和工具输出，已接入 `run.sh`。

- 分别验证宿主与候选的完整签名、固定的单一证书、兼容线包名、版本名、普通正整数 versionCode 及 manifest 一致性。候选的 versionCode 必须大于所给宿主。分包、versionCodeMajor、非标准 DEX 路径与不支持的输入须另行审核。
- 核对 ZIP 条目、连续的顶层 DEX 序号、DEX 校验值、字符串排序、类定义及六个关键类的归属。每个完整包独立统计。可重复传入 `--append-dex`，按次序编号。仅在 `hypothetical_append` 里合计宿主和这些片段。每个重名的完整类描述符计一次，按来源组合与命名空间分组。
- 对照 R5.2 的七个本地 JAR 哈希，并核对归档和代表性类。输入版本不同应重新审查。`classpath_name_overlap_only` 只记录类路径上同名的类。实际 DEX 冲突取决于最终打包内容。类名匹配无法证明 ABI、方法实现或资源兼容。

### 保存样本的结果

| 输入 | 离线结论 |
| --- | --- |
| 既有兼容版 | `com.omnigate.core`，1055，`1.3.25-PAWS013-TEST`。v2、v3 验签通过，证书符合上面的固定策略。7 个 DEX，19,580 个类，内部重名 0。AndroidX Core 元数据 1.18.0。 |
| 独立 DEX | 上轮独立 D8 输出含 1,335 个类。若直接追加，1,132 个类与宿主 `classes4.dex` 重名，其中兼容层 706、OkHttp 319、Okio 107。禁止据此直接追加或整段替换。 |
| 编译输入 | Core 1.13.1 为非传递 `compileOnly`。它有 851/873 个类名已存在于宿主，Kotlin 1.9.10 为 958/966，OkHttp 4.12.0 为 317/317，Okio JVM 3.6.0 为 107/107。这里统计 JAR 条目，独立 DEX 按实际定义计数。 |
| 候选与安装状态 | 未提供候选包。以 1055 同时作两侧输入，因版本未增加被拒绝。冻结原包作宿主时未通过 apksigner。1062 仅有历史审计记录。以上均不能确定设备安装版本或下一版本号。 |

### 兼容层和翻译依赖的继承检查

在仓库根目录对已有的完整单包执行以下只读检查。未签名样本也可以检查 DEX 结构。签名、版本和设备验收仍需单独通过。

```bash
python3 -B original-core-addon/integrated-v05/tools/check_dex_integrity.py "$CANDIDATE"
```

- 工具读取全部顶层 DEX 的类定义和父类。若包内的类继承了同包中带有 `ACC_FINAL` 的类，退出 2，并指出子类、父类和所在 DEX。它也会拒绝重复类。包外定义的父类需要另行核验。
- `dex_preflight.py` 对验签通过的宿主和候选分别报告 `final_superclass_conflicts`。宿主可以带着历史问题作为对照。候选出现同样的问题会被拒绝，未签名输入仍在身份检查处停止。假设追加场景只做类名冲突统计。
- 保存的 1055 宿主和基于 `c4d6e35` 的本地未签名 1066 均有同一问题。旧版 `okhttp3.OkHttpClient$1` 位于 `classes5.dex`，父类 `okhttp3.internal.Internal` 位于 `classes4.dex`，后者已是 final。它们的类名没有重复。混合版本 JVM 对照复现了 `IncompatibleClassChangeError`。实际 Android 是否加载到该类仍未验证。
- 两个独立配置分别选择 OkHttp 4.12.0 / Okio JVM 3.6.0 和 OkHttp 3.0.0 / Okio 1.6.0。在隔离副本中让 Gradle 同时解析直接依赖时，选出了 4.12.0 和 3.6.0。交付前必须从同一份已核验的完整依赖图构建，并复核宿主、翻译、资源和签名。保留同名类的第一份、再拼入其余旧类会留下不兼容的内部调用。
- 54 个历史未解析成员中，51 个有指令引用，3 个只出现在 `EnclosingMethod` 元数据中。另有 21 个指向 OkHttp 可选 TLS 提供程序的引用。上游发布的 4.12.0 JAR 的 `META-INF/proguard/okhttp3.pro` 说明了这些提供程序的可选性。没有改变系统证书或 TLS 设置。继承检查不能代替完整成员链接、反射和真机测试。
- 同一份翻译 DEX 还包含 132 个独立于上述网络库的包内成员缺口。对保存样本和 1066，核对包内定义、父类、接口和 SDK 35 后，112 个签名有 228 处指令引用，另 20 个只见于 `EnclosingMethod`。原翻译归档的未合并类可解析全部 132 个。涉及 AndroidX、Google Play 服务、Kotlin 及协程。静态引用不能证明 Android 必然执行这些路径。
- 仅在 DEX 副本中试验排除 138 个未被联合依赖图选中的旧网络类，保留类的 D8 逐类投影一致，网络库的未解析签名降为零。上述 132 个缺口仍在。此试验不作为交付方案。需由原构建方提供同版本可编译宿主、依赖锁与合并规则，按单一依赖图重建后重做完整链接与设备验收。

### Gradle 离线依赖验收

在 `82ea947` 的构建配置上，用 [Gradle 8.10.2](https://services.gradle.org/distributions/gradle-8.10.2-bin.zip.sha256)、AGP 8.7.3、Java 21 和 Android SDK 35 重新解析。Gradle 发行包 SHA-256 为 `31c55713e40233a8303827ceb42ca48a47267a0ad4bab9177123121e71524c26`。首次用独立缓存读取官方仓库，随后离线复测。下面三个配置共 76 条制品记录，跨配置去重后为 64 个制品。对照文件名、坐标、字节数及 SHA-256，两次结果一致。

| 配置 | 记录 / 不同制品 | 版本选择 |
| --- | --- | --- |
| library releaseCompileClasspath | 8 / 8 | 非传递 Core 1.13.1 加下行七个制品 |
| library releaseRuntimeClasspath | 7 / 7 | 无 AndroidX Core。OkHttp 4.12.0、Okio JVM 3.6.0、Kotlin stdlib 1.9.10。stdlib-jdk8 在 1.8.21 与 1.9.10 之间选择 1.9.10。 |
| offline-translation releaseRuntimeClasspath | 61 / 57 | ML Kit Translate 17.0.3 引入 Core 1.9.0、OkHttp 3.0.0、Okio 1.6.0，选用 Kotlin stdlib 1.7.10。Core、fragment、lifecycle-livedata-core、lifecycle-viewmodel 各有两条内容相同的记录。 |

从仓库根目录执行。使用事先核验的 Gradle、完整的隔离缓存和 SDK。脚本只在显式传入 `-I` 时生效，检查三个 release 配置的外部制品，不执行 assemble 或翻译模块导出任务。

```bash
module=original-core-addon/integrated-v05
init="$PWD/$module/tools/account-isolation-tests/gradle_preflight.gradle"
gradle --offline --no-daemon --console=plain -Pandroid.builder.sdkDownload=false \
  -p "$module" -I "$init" :library:dependencies :offline-translation:dependencies
# 按需单独追踪选择原因，替换配置名和依赖名
gradle --offline --no-daemon -Pandroid.builder.sdkDownload=false -p "$module" \
  :library:dependencyInsight --configuration releaseRuntimeClasspath \
  --dependency org.jetbrains.kotlin:kotlin-stdlib-jdk8
```

验收要求退出 0、三个配置各出现一条 `R52_ARTIFACTS_OK`、没有 `FAILED` 或未解析依赖。脚本对每个配置保留重复记录，按字典序排列每条 `坐标 文件名 字节数 SHA-256`，以 UTF-8 和每行一个 LF 计算总哈希。变化时必须复核来源和版本选择。仅凭 `dependencies` 命令退出 0 无法排除解析失败。离线临时副本将 Core 改为运行时依赖、将 OkHttp 改为不存在的坐标，均被拒绝。

两个模块的运行期 JAR 和 AAR 内共有 999 个同名类，其中 32 个来自相同的 `org.jetbrains:annotations:13.0`。兼容库 1,422 个依赖类名中有 1,414 个出现在保存的 1055 宿主，未匹配的 8 个来自 Kotlin 标准库。可选模块 6,540 个外部类名全部已出现，统计不含适配器。不要把两个独立解析结果直接拼接或重复捆绑。类名比较无法确认运行时缺类、成员兼容性或最终 DEX 重复。

`dex_preflight.py` 只读取本地文件，它的 `gradle_resolution` 未验证项需结合独立的 Gradle 报告判断。本次未核验所有构建插件的来源链、测试配置或最终候选包。

### 发布前仍需完成

1. 针对实际候选的构建输入复核依赖报告。任何模块、制品、版本或范围变更都需要重新检查最终组合。
2. 有完整候选包后，核验最终合并的 manifest、所有 DEX、完整依赖与类成员引用、资源、原生 ABI、对齐和签名。静态检查只抽查关键类，无法证明构建所用源码、完整链接关系或升级兼容性。
3. 在授权的独立合成设备上重新确认**实际安装**的包名、版本和证书，再按下文执行覆盖升级与数据保留验收。任何不一致都应保留现场，禁止卸载、降级、清理或换签。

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
