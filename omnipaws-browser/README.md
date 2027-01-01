# OmniPaws 独立浏览器

新应用的包名为 `app.omnipaws.browser`，开发版本为 `1.0.0-dev`，versionCode 为 1。目标平台 Android 15 (API 35)，最低 Android 9 (API 28)。当前能编译的是设备维护的 Android System WebView 回退工程。首选 GeckoView 的输入、试验与扩展要求见 [引擎核查](ENGINE.md)。应使用已更新的系统和 WebView 提供程序。

它与旧 `com.omnigate.core` 使用不同的应用身份。保留旧应用和登录，在新应用逐个手动登录。不要通过复制目录或 Cookie 导入旧账号。此工程没有旧宿主、API 网关、Relay、兼容 DEX、设备管理或 VPN 服务，不依赖旧工程构建。旧宿主缺失的构建输入仍未解决。

## 本地源码候选

以独立 WebView 验收版 v6 为基线。下列归档、额度、应用内小窗、私有下载、多选与时钟增强仅存在于本地源码副本。现有 v6 安装包不包含这些新增功能。详细依据、未支持项和设备验收顺序见 [LOCAL_ACCEPTANCE.md](LOCAL_ACCEPTANCE.md)。

- 大厅每个平台内，有当前分类有效手动余量的账号优先展示，其他账号保持原登记顺序；不会自动打开或切换。「额度与登记」按空间查询。选择账号，使用「登记服务额度」新增，点已有条目编辑。显示查询时刻，按「重新读取记录与时间」更新。可取消有余量优先排序。每个空间按分类和服务保存最新一次手工记录，数量不会跨服务比较。
- 「管理… → 归档此空间」只隐藏一个已关闭的账号。可从「已归档」恢复原空间。总上限仍为八个，归档不释放编号。
- 网页「工具 → 应用内小窗」使用原页面。可拖动、点「移」停靠、调整大小、收起、展开和还原。导航或退出前台时恢复正常布局。
- 「工具 → 下载空间」查看当前空间下载的时间、大小和匿名文件名，点选一项后用系统选择器导出。

## 操作入口

1. 大厅「平台与账号空间」展示 DeepSeek、GLM / 智谱清言、ChatGPT、Grok、Claude 和通用 / 自定义六个可折叠分组。展开分组后手动新建空间，或使用本机搜索筛选平台和账号名称。所有分组合计最多 8 个空间；不会预建账号。已有空间默认通用，可从账号「管理…」改显示名称或分类，不改变 ID、槽位、WebView 数据目录、Cookie 或登录。进入平台空间后可手动点击其固定 HTTPS 首页，也可输入其他 HTTPS 网址。分类和搜索不联网。
2. 顶部「账号 n」可直接选择另一空间。点击「粘贴」只读取单条 HTTPS 文本，仍需「前往」确认。底部保留后退、前进、主页、刷新和工具。切换或返回账号主页会关闭当前网页。重新打开时手动点击平台官网或输入网址，不自动加载。网站设置的持久 Cookie 和存储由对应 WebView 目录管理。网站仍可主动使登录过期。内存页面、会话 Cookie、未提交表单和历史导航无法保证保留。
3. 「工具 → 网站权限」按当前空间列出网站记录。点按记录后确认撤销。相机、麦克风和大致位置可仅允许本次、允许并记住、仅拒绝本次或记住拒绝。敏感许可每次仍要求确认。若缺少 Android 权限，原网页申请会被拒绝，系统授权后需重新在网页发起。切到后台、导航或撤销使用中的权限会关闭敏感授权页。拒绝未知资源和不同来源的框架请求。
4. 「工具 → 时区换算」使用 IANA 时区库。选择原时区和目标时区，输入年月日和时间，点「换算」。遇夏令时回拨显示两个结果，跳过的时间会提示修正。每个空间仅在有效时区窗口内主动点击「此刻」或「换算」时保存目标时区；初次显示不写入，离开前台、导航或切换空间时关闭。此工具只显示本地换算，不改设备或网页看到的时间。
5. 「工具 → 翻译」可以手动输入。在 WebView 提供的文字选择菜单中点「翻译选文」，可预览顶层普通文字的同一文本节点内最多 2000 个 UTF-16 单元。若菜单未出现、跨段、可编辑、表单或框架内容无法选取，请用手动输入。网页可能影响预览内容。核对文字后自己选择翻译方向，原页保持不变。30 组本地中英词条可直接使用。其他文字默认留在本应用。当前空间允许新请求、主动勾选本次对话框的系统翻译选项并点击方向后，才会请求 Android 12 以上系统报告已安装的对应模型。暂停该空间后，仍可查内置词条；未安装模型会提示。本应用不会下载模型或自行改用云翻译；系统翻译服务实际是否联网尚未经设备验证。尚无整页翻译、模型安装或其他语言包管理。
6. 「工具 → 暂停新请求」是当前空间的隐私开关。它设置该进程的 WebView 与 Service Worker 网络加载策略，并让本应用待处理的文件操作失效。恢复后手动刷新。已有连接、已发出的字节和系统服务流量不保证立即停止。它不提供流量统计、代理路由或系统级断网。

7. 点击账号旁的「添加邮箱」进行编辑，已有备注可选择编辑或二次确认清除；只删除本空间当前匹配的本机备注，无需解密，不影响账号登录、密码、其他空间或系统剪贴板。这里只保存用户输入的本机备注，不校验邮箱归属。点击「显示」可临时查看 15 秒，点击「遮挡」可提前隐藏。点击「复制」会把该空间最新的备注写到系统剪贴板，并标记敏感。系统或有权限的应用仍可能读取或同步它，切换时不会清理系统剪贴板。应用不会根据网页猜测邮箱或自动登录。
8. 已提交的 HTTPS 页面可打开「工具 → 本站密码」。核对账号编号和完整来源，手动新增、替换、查看或确认移除一条本站记录。保存和查看分别要求系统强生物验证，查看 15 秒后隐藏。没有自动提取、自动填充、复制密码或跨站浏览。移除仅删除该站记录，在密钥失效时也能手动移除，不会删除登录 Cookie。先结束正在使用的敏感权限、文件选择等操作。

## 私密资料与系统限制

- 两类记录使用 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 独立别名与随机 IV 的 AES-256-GCM，保存在 noBackupFilesDir。密码用不可变空间 ID、HTTPS 来源和格式标识作为附加认证数据，邮箱备注只绑定空间和独立用途。写入时再次核对空间票据和旧快照，临时文件同步后原子替换。文件是否存在、长度和访问时间仍可形成元数据。
- 密码密钥按次使用 [BiometricPrompt.CryptoObject](https://developer.android.com/reference/android/hardware/biometrics/BiometricPrompt.CryptoObject)，未配置强生物识别、系统不支持或密钥失效时停止。变更锁屏或生物识别可能使已保存的密码无法恢复。没有弱验证回退或密钥重置。邮箱密钥用于本机静态加密，无生物识别门槛，能打开该空间的人可以显示或复制邮箱。
- 私密对话框禁止截图与视图自动填充，导航、暂停或失去前台时取消在途操作。显示时文本必须进入内存，不能保证虚拟机、输入法或系统组件不留副本。不要凭源测试断言硬件保护、系统剪贴板保密或跨 UID 强隔离。

## 设计边界

- 一个空间一个固定私有 Activity 进程和不可变随机空间 ID。PawsApp 在创建 WebView 前调用 [WebView.setDataDirectorySuffix](https://developer.android.com/reference/android/webkit/WebView#setDataDirectorySuffix(java.lang.String))。启动进程禁用 WebView。注册缺失、损坏、进程或票据不匹配时拒绝进入，禁止回落到默认目录。私有登记在 noBackupFilesDir，文件锁序列化多进程写入，临时文件同步后同目录原子替换。CRC 仅用于意外损坏检测。
- 进程仍共享应用 UID、Android 系统授权和部分系统服务。文件目录分开不能证明操作系统级安全隔离。系统键盘、WebView 保存行为、剪贴板、密码管理器、文件提供器与网站自身的会话策略需要独立设备验收。应用仅在点击「粘贴」时请求剪贴板文本，禁用视图自动填充及页面状态保存，向输入法请求不学习。未实现扩展管理、会话导入或账号删除。
- 网站权限按不可变空间 ID、HTTPS 主机和有效端口、资源类别绑定。默认端口是 443。授权需当前页已提交、会话仍有效、前台、同来源及仍持有系统权限。持久记录保存在对应空间的应用私有文件。许可、记住拒绝及撤销的最终写入与空间切换共用登记锁并核对记录修订号，旧空间的暂存文件不能在切换后发布；引擎回调仍需最后一次归属复核。系统权限属于整个应用，网站记录需要在本应用内单独管理。WebView 提供请求来源，不提供可认证的框架 ID，同源子框架与主页面无法再细分。媒体授权最短可控期限取决于引擎页面生命周期，不能承诺每帧或每次采样都能重新询问。
- 文件上传使用系统文档选择器。按网页提示筛选类型，普通网页单选，多选请求最多 10 项，不申请长期授权。WebView 的文件回调不提供子框架来源。对不信任的网页或嵌入内容应取消。下载仅支持用户确认的同源 HTTPS 公开 GET 文件，最大 32 MiB，禁用重定向，不复制网页 Cookie，不重试。用 32 KiB 缓冲保存到当前空间或用户指定的文档，提供器失败时可能留下部分文件。暂不支持需要登录的下载、跨站文件、blob 或拍摄上传。
- 每次仅为进入的空间构造浏览视图，不预热其余空间，不保存页面副本。关闭时释放视图、取消翻译与文件回调并刷新 Cookie。进程缓存和 WebView 站点数据仍由系统管理。不通过清理用户数据减小占用。低内存参数仅作用于构建工具。
- 旧版记录中的 Timezone Guard、FoxyProxy 属于 Gecko 扩展路径，未复制或运行。Android WebView 无相同的 Firefox 扩展安装接口。应用没有注册代理、修改系统设置、改 TLS 或请求身份。Google AndroidX WebKit 的 [ProxyController](https://developer.android.com/reference/androidx/webkit/ProxyController) 只作用于进程内 WebView，无法覆盖独立下载连接。本轮未引入该库。须先完成授权依赖、引擎支持、断网行为及独立设备双应用对照验证，才能考虑启用。

## 构建输入和离线验证

使用 Linux、完整 JDK 17 或 21、Gradle 8.10.2、Android SDK Platform 35、Build Tools 35.0.0、Python 3、Node.js 18 以上和 Bash。仓库不附带工具二进制、签名材料或 SDK。将预先核准的 Gradle 发行版加入 PATH，设置 JAVA_HOME、ANDROID_HOME，准备已校验的 Google Maven / Maven Central 离线构建缓存。验证命令不会联网补齐缺失依赖。

```bash
cd omnipaws-browser
bash tests/run.sh
bash tests/run-privacy.sh
bash tests/run-registry-cost.sh
bash tests/run-ledger.sh
bash tests/run-files.sh
bash tests/run-mini.sh
python3 tests/check-local-entry.py
bash verify.sh
```

第一条脚本仅需完整 JDK 和 Bash。第二条脚本使用临时 JCA 密钥、合成文件、模拟剪贴板接收端和 Node.js 合成 DOM，未连接设备。第三条脚本使用生成的 32 MiB 流、真实合成空间登记和空输出端测量探针次数、线程分配量及耗时，并验证读操作中切换后无旧空间写入；没有网络或设备，耗时不设通过阈值。第四条脚本包含前三条，另运行 Gradle 依赖检查、清单合并、资源处理和 Java 编译，检查合并清单、组件类文件、工具依赖校验值以及禁止出现的打包输出。脚本不运行 assemble、bundle、签名、设备或发布任务。工具未就绪、锁定依赖缺失、校验失败时应停止。不要在验收中重新生成锁和校验值。

本次使用的构建输入如下。验证元数据记录已使用的制品内容，不能单独证明上游发布者身份。

| 工具或接口 | 版本与来源 | 许可或条款 |
| --- | --- | --- |
| [Node.js](https://nodejs.org/) | 本轮 24.24.0，仅本地选文脚本测试 | MIT，所含组件各依其原许可 |
| [Gradle](https://gradle.org/releases/) | 8.10.2 | Apache-2.0 |
| [Android Gradle Plugin](https://developer.android.com/build/releases/past-releases/agp-8-7-0-release-notes) | 8.7.3，Google Maven | AOSP 构建工具 Apache-2.0，构建依赖各依其原许可 |
| [OpenJDK](https://jdk.java.net/archive/) | 本次隔离编译使用 21.0.2 | GPLv2 with Classpath Exception |
| [Android SDK](https://developer.android.com/studio/terms) | Platform 35，Build Tools 35.0.0 | Android SDK 条款，不随仓库分发 |
| [WebView](https://developer.android.com/reference/android/webkit/WebView) 与 [TranslationManager](https://developer.android.com/reference/android/view/translation/TranslationManager) | Android 系统 API，实际引擎及模型以设备为准 | 随系统提供，未打包第三方引擎或模型 |

应用 compile/runtime 的外部制品清单均为空。构建工具的传递依赖版本见 buildscript-gradle.lockfile，SHA-256 见 gradle/verification-metadata.xml。工具链参考值见 TOOLCHAIN.sha256。

请另阅 [独立设备验收](DEVICE.md)。源码测试不会启动 Android 或证明真实引擎隔离。

## 续接源码验收（独立验证）

对本轮权限事务、时区窗口和邮箱备注清除修复，以及登记解析正则预编译，使用 OpenJDK 21.0.13.1 实际运行纯 JVM 和合成 DOM 脚本。JVM 断言由 328 增至 403（登记 45、权限 68、新权限事务 31、文件 29、本地工具 14、私密密码及提示 78、邮箱 138）；另有 18 项合成选文。真实 JVM 子进程覆盖切换先于权限发布及跨进程撤销竞争，邮箱删除与并发写入冲突亦已测试。合成文件性能试验保持每次完整 32 MiB 读前/读后共 2050 次归属检查与中途切换拒绝旧写入；三轮七样本的中位线程分配量由 29,487,208 B 降至 13,154,920 B（约 55.4%），中位耗时波动，无速度提升结论。这是 Linux/JVM 分配计数，不是手机 RSS/PSS、安装体积或实际网络吞吐。

独立 Android SDK 35 API 源码编译使用官方 Platform 35 r02 android.jar，其 SHA-256 与 TOOLCHAIN.sha256 完全一致；仅在外部编译暂存目录提供一个由实际 paw.xml 确认的 R.drawable.paw 编译期符号，未生成安装包。该检查不是完整 Gradle 构建或真实资源链接；本轮的实际系统 UI、Keystore、引擎存储/权限回调和设备性能仍未验收。GeckoView 和应用内代理仍未接入，不改变此前的引擎准入门禁。


## 地址编辑及文件取消反馈

地址栏的手动编辑和最新引擎地址分别维护。输入、选中或粘贴网址时，重定向与页面提交不会清除编辑内容；界面另示最近已确认的网页来源或未确认状态。可点击「恢复网页地址」丢弃草稿，不会自动访问新网址；点击「前往」或明确后退、前进、刷新才进入相应的已有导航逻辑。旋转重新创建 Activity 时，不在系统 saved instance state 保存网址或私密草稿，不自动重新加载网站。

用户选择保存位置后，取消、导航或异常失败可留下空文件或部分文件。本应用对一次保存操作给出最多一次通用结果或文件可能不完整的提示，不在跨空间提示中包含网址、文件名或账号内容，不删除用户文件，也不自动重试。若系统在进程被杀时丢弃回调，不能保证提示一定显示。上述变化使用合成 JVM 状态和正式 SDK 源码编译验收，未证明 Android WebView 实际回调顺序、布局或文件提供器行为。


### Android 10/11 视图隐私兼容边界

活动和私密对话框均在附加内容前设置 [FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)，仍保留排除自动填充的视图设置。Android 10（API 29）使用系统公开的窗口级内容捕获退出机制；[View.setImportantForContentCapture](https://developer.android.com/reference/android/view/View#setImportantForContentCapture(int)) 和相关排除后代常量在 API 30 才成为公开 API，因此仅在 Android 11 及以上追加视图级排除，不在旧设备调用不可用方法。Android 官方 [ContentCaptureManager](https://developer.android.com/reference/android/view/contentcapture/ContentCaptureManager) 文档也将 FLAG_SECURE 列为停用内容捕获的方式。未引入隐藏 API 或系统级修改；实际设备及 OEM 行为仍需验收。系统翻译仍仅在 API 31+ 使用，直接调用适配器前再次验证系统版本。最低 API 28、目标 API 35 保持不变。


### 分平台大厅和本机整理

旧平台名称和首页入口由此前授权源码 `AccountBrowserSlots.java` 的固定网站清单核对。新应用不使用旧宿主或旧账号编号；这里的类别只表示用户手动选择的本机分组，不推断网页账号、登录状态或平台用量。主页和快捷入口不会自动打开网页，点击官网时仍走原 HTTPS 校验、当前空间归属、前台与暂停开关，且会复核所显示类别是否已改变。

原 `spaces.v1` 登记格式、槽位及随机 ID 保持不变。分类存在同一私有目录中，以已登记 ID 为键另存极小固定枚举文件，缺失即通用，不扫描或迁移旧登录资料；损坏则标明「分类未确认」并省略官网快捷按钮，仍能手动输入网址。手动改名保持 ID、路径和有效租约；分类与名称各用原有跨进程文件锁、原值核对和原子替换。新空间的登记若已提交、类别写入失败，不删除或回收该空间；可回大厅核对后手动分类。旧版本的 60 槽容量和扩展、全屏悬浮、网关、自动模式均没有恢复。


### 独立应用原创图标

启动器与应用内标识采用同一手工编写的原生矢量猫脸/小爪印设计，背景深青绿、暖白与薄荷色；不复用旧 APK、第三方图案或生成式图片。普通及圆形启动器引用同一个标准 adaptive icon，包含主题单色层。应用最低 API 28，支持 API 26 引入的自适应图标；旧版 AOSP 会忽略不认识的单色层元素，支持该层的系统可根据用户主题显示。参见 [Android 自适应图标](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive)。矢量前景按 108dp 画布及中心安全区域设计。实际显示须由手机启动器验证；图标资源变更不涉及包名、账号、网页数据、权限或联网逻辑。

## 系统快捷返回卡与默认命名

参见 [UX_RETURN_CARD.md](UX_RETURN_CARD.md)。新建可留空自动命名；保留全局唯一别名、分类、原身份与数据。系统快捷返回卡只显示固定非敏感信息，并非网页实时悬浮。本机工具保留，当前 WebView 不安装旧 Gecko XPI。
