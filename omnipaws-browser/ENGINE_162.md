# GeckoView 162 独立源码准入记录（非 APK）

本阶段继续用户授权的官方依赖下载与源码编译。独立浏览器现有 System WebView 配置保持不动；该记录和独立编译探针不加入现有 APK 构建。未启动引擎、访问测试或真实网站、操作账号、安装扩展、设置代理、生成 APK/AAR、签名或执行设备测试。

## 已实际取得并校验的输入

Mozilla [稳定 Maven 元数据](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/maven-metadata.xml) 的 release 为 `162.0.20261218144139`。使用正式 ABI 专用制品，而非 Nightly/Beta 或从旧 APK 提取的类。该 [POM](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/162.0.20261218144139/geckoview-arm64-v8a-162.0.20261218144139.pom) 声明 MPL-2.0；第三方依赖、源码提供及 NOTICE 义务仍须单独审核。官方 [SHA-256 旁文件](https://maven.mozilla.org/maven2/org/mozilla/geckoview/geckoview-arm64-v8a/162.0.20261218144139/geckoview-arm64-v8a-162.0.20261218144139.aar.sha256) 与获取的 AAR 一致。未将二进制加入仓库。

| 输入 | 大小（字节） | SHA-256 |
|---|---:|---|
| GeckoView arm64 AAR | 94,011,155 | `969c696efa406e6319cbb0c14e6a9987239cdf7ca149d18590b85bcd43d1d4e9` |
| AAR 内 classes.jar | 1,665,983 | `0763dc373562e14371fd2b1b40233272eb8d834f09de0e25a18ac396c7cb0bd1` |
| Android Platform 37.2 r02 ZIP | 68,094,624 | `17af98ec1427a1fed9ea278184aba71e53b87eca103655602f9fc64ef11ea4d3` |
| Platform 37.2 android.jar | 44,042,952 | `2507cf762abe2171a8cb3c289837fc71f2e66e598f396f1cc10bb7dc10020329` |
| Kotlin stdlib 2.4.21 jar | 1,853,315 | `bd8250210584cb659847dce9cda660f8e9906e5def7fbebcea93dc6dcb6a88a3` |

Android 平台 ZIP 大小和 SHA-1 `d52b3062af96f7c4dfdca5a479cd1db33ae83762` 匹配 [Google 官方 repository2-3.xml](https://dl.google.com/android/repository/repository2-3.xml) 的稳定 `platforms;android-37.2`。Kotlin JAR 来自 Maven Central，官方 SHA-1 `c343e135bd1e7dd94b7ed76b4159068d888d09db` 匹配；官方 SHA-256 旁文件不可用，表中为本地 SHA-256。AAR、Kotlin JAR 自身 ZIP CRC 检查通过（未声称内嵌所有容器也可用通用 ZIP 解析）。

`BuildConfig` 实际常量：`MOZILLA_VERSION` / `MOZ_APP_VERSION` 为 `162.0.2`，`MOZ_APP_BUILDID` 为 `20261218144139`，`MOZ_UPDATE_CHANNEL` 为 `release`，`MIN_SDK_VERSION` 为 26。Mozilla 的 [162 系列安全公告](https://www.mozilla.org/en-US/security/known-vulnerabilities/firefox/) 支持优先使用当前稳定构建而非历史 153.0.4；未做完整 CVE 适用性审计，发布前仍需查最新版本与补丁。

ARM64 AAR 只有 arm64-v8a 这一 ABI，15 个 ELF64 AArch64 原生库；各 PT_LOAD `p_align` 至少 16 KiB，虚拟地址与文件偏移对 16 KiB 同余。AAR 包长对比全架构官方下载 HEAD 的 251,108,842 字节，仅说明约 62.6% 的依赖压缩包体积差异；没有 APK、安装体积或物理 RAM 实测、没有最终 APK ZIP 对齐证明。`libxul.so` 约 156 MB 展开，仍需真机 PSS 与磁盘评估。

## 编译与运行边界

从制品 `aar-metadata.properties` 实测 `minCompileSdk=37`、`minCompileMinorSdk=2`，1281 个 classes.jar class 均为 Java 17 (major 61)。原有独立 WebView 工程为 AGP 8.7.3、SDK 35、Java 8，不能直接添加该 AAR 或压低版本检查。Android [AGP 兼容性](https://developer.android.com/build/releases/agp-9-4-0-release-notes) 和 [minor API 编译配置](https://developer.android.com/build) 指出新 SDK 需要对应工具链；独立 Gecko 构建须完整验证 AGP/Gradle/SDK37.2 和 Java17，分离缓存及锁定完整传递图，不修改已经验收的 WebView fallback。`minSdk=26` 是引擎最小声明，不是完整项目运行兼容证据；新引擎不应无依据改变 app 最低/目标 SDK。

POM 直接依赖（只有 Kotlin compile，其余 runtime；独立 Gradle 变体解析与制品校验结果见下文）：

- org.jetbrains.kotlin:kotlin-stdlib:2.4.21
- androidx.annotation:annotation:1.11.0, androidx.annotation:annotation-experimental:1.6.0
- androidx.collection:collection:1.7.0, androidx.core:core:1.19.1
- androidx.lifecycle:lifecycle-common:2.11.0, androidx.lifecycle:lifecycle-process:2.11.0
- com.google.android.gms:play-services-fido:21.3.1, org.yaml:snakeyaml:2.2
- androidx.media3:{media3-common, media3-datasource, media3-decoder, media3-exoplayer, media3-exoplayer-hls}:1.11.1

AAR manifest 包含 89 个 service、1 个 provider；真实合并后的 process、component export/permission、子进程服务绑定、数据目录、锁和 16 KiB 打包需要独立设备候选门禁。不开启多 runtime/多进程猜测方案。

目前直接 Java17 编译探针使用官方 SDK37.2 android.jar、AAR classes.jar 和 Kotlin stdlib。它验证实际 API 符号而不链接或启动整个引擎，不证明运行隔离、扩展后台、真实登录、文档回调、翻译、适配性能或完整传递闭包。保留源 fallback 与应用原有 ID/数据，不迁移旧版登录。

## 独立编译探针与合成归属测试

`geckoview-probe/` 不在 app 的 Gradle 源集和清单中，无启动入口。它使用登记中的不可变空间 ID 产生固定非空 `contextId`，不使用用户标签、邮箱、URL 或临时票据。源探针只允许保留的 `.invalid` 合成来源，拒绝其他窗口、子框架加载和权限，禁用预设自动填充及剪贴板许可，忽略外部响应并关闭其响应体。仅默认进程单 runtime/单 owner；切换后旧回调身份失效，关闭先撤销票据再释放视图和 session，不清理浏览数据。需要最终 Activity 将暂停、导航、切换、退出连接到上述生命周期；探针未接入 app，也不能证明引擎对底层存储、连接或所有子资源实现这些边界。它不是实际可用浏览器，不允许运行或访问真实站点。原时区工具、翻译、密码库、文件传输及权限面板均未迁移至 GeckoView。

固定官方 [Mozilla 162.0.2 源码](https://github.com/mozilla-firefox/firefox/tree/240969af5975604545e2a230c17bcb3868808f45/mobile/android/geckoview/src/main/java/org/mozilla/geckoview) 中 `GeckoSessionSettings` 的 contextId 说明为 Cookie/localStorage 分区，null 关闭隔离；`GeckoRuntime` 限制每进程一个运行时，扩展和部分控制器属于运行时级别。相关 API 已在真实制品的 classpath 上编译，并不证明其真实设备语义。

使用完整 JDK 17+、Bash、Python 3 及已获取并校验的官方输入（环境变量均指定本机文件，不由脚本下载）：

```bash
GECKO_AAR=/path/to/verified-geckoview-arm64.aar \
ANDROID_37_2_JAR=/path/to/android-37.2/android.jar \
KOTLIN_STDLIB_JAR=/path/to/kotlin-stdlib-2.4.21.jar \
bash geckoview-probe/verify.sh
```

实际父验证运行获得 46 项纯 JVM 归属检查通过，真实 SDK37.2 + GeckoView + Kotlin 编译生成 7 个探针 class；没有执行任何 Gecko/Android 类。地理定位、相机、麦克风、代理路由、WebExtension、Service Worker、真实网页操作、完整应用的实际链接与资源合并、进程绑定和真机性能仍是后续门禁。不要将探针作为一款已可安装的 GeckoView 浏览器，也不要把 `contextId` 当成真正系统隔离或账户安全保证。

## 独立 Gradle 依赖图与制品校验

另行使用完整 Temurin JDK 21.0.13.1+2（官方 [Adoptium 发布 API](https://api.adoptium.net/v3/assets/latest/21/hotspot?architecture=x64&image_type=jdk&os=linux&vendor=eclipse)，SHA-256 `bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e`）、Gradle 9.6.0（官方 SHA-256 `bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01`）和 Android Gradle Plugin 9.5.3 在独立的临时 Android 配置中运行 Gradle 依赖解析（不执行 assemble）。`releaseCompileClasspath` 选择 4 个组件（含工程自身）、3 项实际制品；`releaseRuntimeClasspath` 选择 58 个组件（含工程自身和 BOM）、53 条制品记录（其中同坐标同哈希的 core 记录重复一次，实际 52 个唯一制品）。联合两个配置 53 个不同制品的文件大小、SHA-256 和 ZIP CRC 均已核对。运行依赖记录未命中 AndroidX WebKit，没有重试原来拒绝的 WebKit AAR 下载。没有向仓库上传任何这些制品。

运行时类名静态投影以唯一制品为输入，读取 JAR 和 AAR 中的 classes.jar、libs/*.jar；10919 个常规 class 定义、10919 个不同名称，重复 0；另有 9 个 multi-release 或 module-info 元数据项未计入。此结果不是 D8/R8 合并、所有成员 ABI、实际运行或安全漏洞证明。`geckoview-probe/gradle-check/` 中保存的是独立依赖锁和预期 SHA-256/大小账本（不是旧 WebView 工程锁）。已完成一次实际离线重读并匹配。初始化时的官方来源/哈希校验和后续账本检查不能代替完整第三方许可证、CVE、构建工具传递依赖审计。

使用官方 Gradle 9.6.0、完整 JDK、SDK 和已准备的隔离离线缓存，运行 `bash geckoview-probe/verify-graph.sh`。它只复核两种配置、文件摘要、CRC 和类名投影，不链接引擎、不触发下载或包装输出。

完整 AGP Java 编译的单独尝试仍未通过：此前仅 JRE 的编译器能力不足已通过取得完整 JDK 解决；官方 SDK37.2 ZIP 与 android.jar 已核验，但手动解包后 AGP 无法登记定位 `android-37.2` 编译目标。已取得官方 Android SDK 命令行工具，正常 `sdkmanager --list_installed` 转向 Android CLI 时报告连接被拒绝。不得修改 SDK 版本标记、忽略 AAR metadata、绕过许可证或采用不匹配 SDK。下次需通过正式 SDK 管理器正确登记 SDK37.2，再执行 AGP 元数据、重复类和 Java 编译门禁；独立实际 javac API 编译和 Gradle 依赖图已经通过，与此未通过的完整 AGP 编译明确分开。

## 正式 SDK 安装与完整探针 AGP 源码编译已通过（2026-12-31）

用户另行明确授权正式 SDK 安装及必要许可后，使用 [Google 官方 Linux Android CLI 软件仓库](https://developer.android.com/tools/agents/android-cli/download) 在独立构建目录完成安装。Google [官方签名主键](https://www.google.com/linuxrepositories/) 指纹 `EB4C1BFD4F042F6DDDCCEC917721F63BD38B4796` 验证签名 InRelease，再逐级核对 Packages SHA-256 与 amd64 deb 的大小/摘要：Android CLI 1.1.17205650，6,431,186 bytes，SHA-256 `393800a0d3ad1d1620bc7a3a8396a42df35cb8061c89aec6105f71934f28183c`。只在隔离目录解包并正常运行官方 CLI（`--no-metrics`），未更改系统包源或用户全局设置；使用正式安装命令 `android --no-metrics --sdk=<isolated-sdk> sdk install 'platforms;android-37.2@2'` 和 `sdk install 'build-tools;36.0.0'`，工具自身生成真实 `package.xml` 及必要 SDK 许可记录；没有人工制作或伪造登记和许可。实际安装的 Platform 37.2 revision 2 android.jar 与上表 SHA-256 完全一致，Build Tools 36.0.0 aapt2 SHA-256 `1a6a396b9cd071f7040071fdd108718cb98c3c9f4960044f373b288993d19eb7`。此前 SDK 目标未登记的阻断已解除。

实际使用上述完整 JDK、Gradle 9.6.0、AGP 9.5.3、SDK37.2 正式安装目录与已验收的离线依赖缓存，在独立临时探针项目执行 `:probe:checkReleaseAarMetadata :probe:checkReleaseDuplicateClasses :probe:compileReleaseJavaWithJavac`：9 个 Gradle 任务执行并成功退出，实际编译 4 个 Java 源文件、17 个 class，没有 APK/AAB/AAR 输出。没有启动 GeckoView、连接设备或运行浏览器。使用官方安装的 aapt2 作为 Gradle 构建工具覆盖项，保留 AGP 要求检查，不压低 SDK、不屏蔽失败；存在该覆盖项实验性以及未安装 platform-tools 的警告，后者不影响源码编译，不代表设备可测试。

复现：在正式安装且已有许可的独立 SDK、完整 JDK 和已校验的 Gradle 9.6 离线缓存中运行 `bash geckoview-probe/verify-android-source.sh`。它先复核锁与制品账本，再将当前 Space/WebPolicy/Gecko probe 四个源码复制到临时独立工程，仅运行上述三个 AGP 门禁，检查 17 个编译 class 和零 APK/AAB/AAR 后清理临时目录。原 WebView app 构建配置和数据完全不变。此验收仅为完整**探针源码编译**，不是完整可用的 GeckoView 浏览器或系统隔离验证；真实引擎接入、设备端隔离、文件/翻译/权限/密码管理功能迁移、正常应用专属代理及设备 RAM/存储仍需独立实现、验证和后续明确授权。
