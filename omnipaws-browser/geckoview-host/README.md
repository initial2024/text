# 独立 GeckoView 原生宿主（不激活）

本目录接入已验证的普通 HTTPS 后端，含未登记的 Activity 源码。仅在一次性验证工程中登记或未来单独审验的 `app.omnipaws.geckobrowser` 默认进程，不在原 WebView app 的清单、Gradle 源集或入口中；没有安装、启动或共享旧包账号和数据。

- 手动创建/选择最多八个本地空间，显示账号序号和别名，普通地址、前后导航、刷新/停止，折叠工具；仅显示浏览引擎报告的网址/来源，不把回调当成登录或网站身份验证。
- 复用 Spaces、EmailNote/VaultKey、Ui、ClockPanel/LocalTools 的真实实现：邮箱备注手动输入、本机加密、显示 15 秒、明确点击复制、二次确认清除；本地时区换算不改变网站时区。既有 NoteBar 绑定 WebView Activity，不能直接复用。
- 切换、退后台、恢复、退出先撤销宿主 visit/弹窗代次，再关闭引擎，最后精确释放旧租约；清理失败停止，不自动重开。跨来源确认关联精确问题对象，超时/取消后关闭对应宿主弹窗，迟到回答不会继续；对话框和 Activity 设置防截屏标志，禁止预设自动填充，真实系统行为仍待验证。
- Gecko 网站权限继续全部拒绝。网页文件、下载、密码管理、网页选文翻译、扩展和应用专属代理尚未移植；完整 WebView 源码不删，见 ../source-check/README.md。无真实账号、网站流量或身份修改。

复现：`bash geckoview-host/verify.sh` 使用 pinned AAR、SDK JAR、Kotlin JAR 和完整 JDK，先重跑 46/104 项既有合成检查，再运行 31 项纯 JVM 宿主生命周期测试、34 项手动翻译请求归属测试、852 项离线网页连接门禁测试（含 200 次合成选择/撤销循环）与真实 API 编译（17 Java 源、49 class）。`bash geckoview-host/verify-android-source.sh` 使用正式 SDK37.2 及锁定离线依赖执行 metadata、重复类、实际合并清单、资源符号和 Java 编译（11 个任务，49 class）。临时清单独立 appId，载入原 app 资源；真实合并清单包含 89 个非导出 service（42 个 isolated、47 个非 isolated）、2 个非导出 provider、2 个 Activity（仅宿主 launcher 导出）、1 个由 DUMP 权限限制的导出 ProfileInstallReceiver。五项 uses-permission 仅为网络/音频管理/唤醒及签名级 receiver 权限，不声明相机或麦克风。规范化清单投影 SHA 固定，7 个负向清单控制通过。未移除引擎原生 service，也不把其进程数当成系统级账号隔离。源码编译不是 Activity 实际 UI、Gecko 引擎执行或设备测试。

将来单独审验的宿主配置应核对实际合并清单组件、默认进程、资源、依赖、D8 和原生 ABI，限制不必要的导出和权限，测试启动/暂停/切换/崩溃、许可弹窗和地址布局、合成同源存储正负对照，不接入真实账号。所有未验证功能保持不可用，不能宣称完整版或系统级隔离。

## 手动翻译（非网页选文）

复用现有 DeviceTranslation 和 LocalTools；不读网页、DOM、剪贴板，不请求下载模型，不自动把页面文字交给服务。手工输入最多 2000 UTF-16 单元，方向选择先查内置词条，默认不勾选系统服务；明确勾选且词条未命中、API31+ 才调用 Android 系统声明已安装的本机模型。实际模型能力、系统服务联网行为和已提交文本的处理未验收，不承诺完全离线或撤回已经交给系统的原文。取消/编辑/导航/退出/更换空间撤销 request、弹窗代次和 visit，丢弃迟到结果；最终展示使用精确租约串行核验，不把本地取消当成系统完成回收。

固定官方 GeckoView [Selection API](https://github.com/mozilla-firefox/firefox/blob/240969af5975604545e2a230c17bcb3868808f45/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoSession.java#L4421-L4707) 没有公开的来源、frame 或 document ID；不从页面捕获选文。现有 WebView VaultPanel 依赖 PageGate 可见提交及 ToolGuard 票据，不使用 Gecko 报告地址伪造文档提交。密码库、网页选文及其它敏感功能留待真实来源归属、权限、设备验证，不删除原 WebView 功能。


## 应用内网页代理要求（尚不可用）

固定一个应用级要求，不按账号或网站改变。当前不提供代理连接或已联通入口，也不调整系统网络、身份、证书或 DNS。初次运行或进程重启先暂停网页；一次明确确认普通浏览后，该进程可跨空间手动浏览，不受应用内代理保护。要求代理时先撤销宿主网页许可、关闭当前 session、撤销弹窗及手动翻译结果归属，再尝试保存专用设置。损坏、读取/写入失败及过时确认不授权网页；即使持久化失败留下先前的普通连接记录，下次启动也不会自动获得网页许可。只有用户明确取消代理要求并成功保存后才恢复普通浏览。未收到持久化确认时只报告“未确认”，不宣称已经保存。

Mozilla [固定源版本 ProxyChannelFilter.sys.mjs](https://github.com/mozilla-firefox/firefox/blob/240969af5975604545e2a230c17bcb3868808f45/toolkit/components/extensions/ProxyChannelFilter.sys.mjs#L357-L428) 和 [proxy.onError](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/API/proxy/onError) 的错误通知可能晚于网络层使用默认路由；当前 GeckoView 扩展路径因此不得视为严格断网。宿主暂停只是拒绝新会话/导航和关闭现有会话，不能保证停止已经发生的请求、引擎后台流量、系统翻译服务或 DNS。Web 文件下载目前拒绝；其他软件不变。通过源码门禁不意味着真实网络验收。v2rayTun/同类代理工具只参考明确的连接状态与关闭职责；提供本地代理服务不解决 Gecko 网络层默认回退，不嵌入其客户端或核心，不使用系统 VPN，也不将先前未获通过的 WebKit 依赖作为替代。

未来若有独立授权和可证严格网络门禁，先在合成隔离设备中用受控 HTTPS 测试源验证首请求/子资源/Worker、关闭和断线、重启和其他应用对照；覆盖不足则保持当前不可用状态，不访问真实账号。

参考实现与选择：v2rayTun 公开组织未核实到完整客户端源代码，官方 [Xray-core](https://github.com/XTLS/Xray-core/blob/main/LICENSE) 和 [V2Ray-core](https://github.com/v2fly/v2ray-core/blob/master/LICENSE) 有开源核心；同类客户端的代理服务及连接生命周期可作为界面设计参考，但不能代替浏览器自身的请求路由和断线证据。引入大体积核心尚无收益/存储证据，不自动引入。Android 的 [WebView ProxyController](https://developer.android.com/reference/androidx/webkit/ProxyController) 是另一条正式的网页进程级路由接口，必须等待其异步设置完成、核实平台支持及 [ProxyConfig](https://developer.android.com/reference/androidx/webkit/ProxyConfig) 回退规则，并对八空间独立进程、非 WebView 文件和后台服务做独立真机范围验证。当前相应制品未能通过之前的依赖获取门禁，未重试，也没有伪造编译输入。若后续条件满足，此接口可能比 Gecko 当前扩展通路更适合用户所需纯应用内网页代理，但尚不能宣布可用。

## 独立本机大厅阶段（2027-01-01，源码验收）

保持既有独立宿主的包名、默认进程、租约及 GeckoView162.0.2；只复用现有本机模型 `Spaces`、`PlatformGroup`、`Ledger` 和本机 `LedgerPanel`。分类、搜索、自动/手工命名、重命名、归档/恢复、手动额度及有效余量优先排序皆在这个包自己的私有登记目录中，不读取或迁移 WebView、旧账号或登录。归档保留原编号、资料并占用原名额；资料不可读时拒绝显示可进入的旧列表，重新读取原资料。没有自动创建、登录、联网、进入/切换空间或访问平台主页；普通地址栏仍由原手工连接/导航门禁控制。排序在大厅显示、筛选、保存或手工刷新时重算，非实时服务额度。

新大厅在打开浏览、退后台、丧失前台归属、销毁或重建时撤销精确列表和对话框身份，再禁用并关闭手工额度面板，避免旧回调跨大厅或进入后写入。复用的模型仍在锁内重新核验真实空间编号、归属、归档和记录版本。空间上限保持8，无真实设备/网页实验。现有 Gecko 手工翻译/本机时区换算不变；未迁移网页文件、网页选文、网站权限、密码库、系统悬浮窗、临时访客、扩展或应用内代理，也未加入 WebView 资源诊断面板。

此阶段的编译产物全清单基于此前资源优化后的51类，再纳入两个新大厅源码及原本机模型产生的11个类，全部按完整类名/相对路径验收；不再使用早期49类的历史计数。现有1067项 Gecko 离线合成检查保留，并增加大厅精确归属、原登记/平台/命名/额度模型及源码连接结构检查。所有源码验证不执行 Android 或 Gecko 引擎、不打包APK，不能代替真机上的UI、储存隔离或最终发布验收。

## 重建独立 Gecko 源码工程（只备源码，不构建 APK）

```bash
python3 -B geckoview-host/prepare-project.py prepare /path/to/new-empty-gecko-source
python3 -B geckoview-host/prepare-project.py verify /path/to/new-empty-gecko-source
```

输出包括确切白名单的22个Java、9个资源、原有独立启动清单、SDK37.2/Java17/AGP9.5.3及ARM64 Gecko162.0.2的固定 Gradle 构建描述/依赖锁，以及原依赖图、完整类库存、清单摘要、组件许可记录和逐文件源码SHA-256账本（42个文件）。两个全新空目录应逐字相同。检查要求目的地位于源码树之外，拒绝复用非空目录、未审核的宿主/后端代码与额外资源、源/目标符号链接、错误 appId、变动或遗漏制品和许可账本。不拷贝旧app清单、整个WebView Java目录、旧profile或登录。

`verify.sh` 和 `verify-android-source.sh` 都由这一准备器产生同一精确Java源集；后者仍限定官方SDK与已校验离线制品，重核依赖锁、元数据、重名类、真实合并清单与Java编译并拒绝生成任何APK/AAB/AAR。若云工作区消失，保留源提交及官方依赖摘要；用 ENGINE_162.md 固定官方坐标和已授权安装的正式工具链恢复，不修改版本、不换不明来源、不使用其他宿主二进制或旧账号目录。生成的是可恢复、可检查的源工程，不是成品或发行许可。正式发行的许可与通知缺口见 [组件许可记录](NOTICE_BOUNDARY.md)。

**磁盘优先的正常 ARM64/native 配置。** 独立生成项目显式固定 `ndk { abiFilters 'arm64-v8a' }` 和 `packaging { jniLibs { useLegacyPackaging = false } }`，并由实际 AGP 的 `checkPreparedNativePolicy` 核对已解析的配置值。使用原正式单 ARM64 AAR，不另行缩减或修改任何引擎、资源、许可/NOTICE、消费者 R8 规则或 ELF。此前本来就是单 ABI，不能凭该配置宣称已经减少安装占用。后续真实 APK 需要核对二进制合并清单、非压缩/16 KiB 原生 ZIP 对齐、原文件哈希及真机安装/数据/cache GiB；这里只验证源码项目与构建配置。

## 普通 HTTPS 私有下载（候选源码、非设备通过）

使用真正 GeckoView `onExternalResponse` 的响应流与 `WebResponse.uri/isSecure/statusCode`；不是地址栏、推测网页身份、下载客户端再次请求或站点提供的文件路径。仅接受本会话当前代次、正常安全 HTTPS 200 响应，明确拒绝外部 app 请求、长度无效/超限（32 MiB）、非200/非HTTPS、非当前空间、并发和任何无法核实的状态。此公开 API 不证明实际发起页面/frame或用户手势，**无论事件如何报告都要用户在原生弹窗确认真实响应来源**；不会自动确认或重试。弹窗20秒取消，导航、停止、进入后台、切换、销毁或归属失效取消；现有真实状态代次失效时同步撤销精确批准票据，与原 `DownloadStore` 最终原子发布同一锁。一个进程只保留一项待确认/传输/清理中的响应，线程失败和关闭未确认时不恢复自动下载。文件最多32 MiB，以私有暂存区流式复制及完整验证后原子移入该独立空间目录，名称本机生成；工具只展示完整文件的通用名称和长度。不会打开、外导、分享、读取其他空间或扫除原资料。真机尚需观察 Gecko 实际外部响应、页面停止等事件顺序；未知顺序可能安全取消而非保存，不以合成流代替Android通过。

真实 API 审计：固定162的 `FilePrompt` 只有type/mimeTypes/capture、父类title与确认Uri/Uri[]等接口，没有可靠origin/frame/contextId；现有系统选择器会触发宿主onPause撤销会话，不能为返回结果绕过此前的归属门禁。因此上传仍拒绝，外部文件导出也未启用。Android权限回调只有会话、权限字符串和callback，没有来源；ContentPermission 有uri/contextId/thirdPartyOrigin/privateMode/value，StorageController有按URI/context及privateMode的读取和setPermission接口，但目前没在实际Gecko设备证实存储权限的维度、自动缓存、授权/撤销及导航顺序，也没有为其启用新的Android权限。原全部拒绝内容/媒体/Android权限及剪贴板授权保持不变，不用地址栏代替调用来源。密码库、扩展、代理等未验收功能仍不启用。

本次源集新增2个完整下载源类及既有 `DownloadStore` 共3个Java；可恢复工程25 Java、9资源、45文件，仍为完全独立宿主。初步源码层后端新增Gate/Offer两个类，宿主另新增DownloadStore/Item/GeckoPrivateDownload三个类；逐名校验完整库存（探针19、后端33、宿主67）。所有测试只使用内存字节流和新临时目录，不访问真实网站或账号；尚无 APK 或真实运行宣称。

## 本站权限只读快照（候选源码）

本功能仅由用户在当前空间打开“本站权限（只读）”触发 Gecko runtime 的 `StorageController.getPermissions(uri,contextId,false)`，使用真实引擎报告的当前来源与已绑定contextId。已在固定162正式制品上查得三个参数的实际IPC字段（uri、编码contextId、privateBrowsingId）以及返回 ContentPermission 对contextId的解码，真实API已编译；没有调用runtime全量权限枚举或写入接口。只有当前稳定来源、当前空间租约、同一会话和导航代次均成立，且原生对话框仍有效时显示；任何记录的来源、安全contextId、非隐私/非第三方标记、已知类型和值不一致，或重复/超限记录都会拒绝整个结果，不展示其他空间资料。结果只显示响应来源的标准origin、有限类型及引擎报告的值；不显示其它URI、principal或跨来源资料。关闭、切换、导航、后台、10秒等待超时或迟到回调均撤销查询展示，不自动重试。

这不是授权/撤销、系统权限查询、真实持久隔离保证或当前实际用户已授权的证明；本版本仍拒绝全部新内容、Android、媒体、剪贴板等权限请求。官方`setPermission`包装真实IPC为无成功确认的派发，没有在Android设备证实按空间持久、撤销、重新读取及实际网页行为之前不开放此写入口。后续应用在用户自用的合成HTTPS测试站以A/B/返回A、重启、故意错context与第三方frame的正负对照核验；若结果缺失或范围不明确，安全显示“未确认”而不是伪造已保存授权。上传的FilePrompt及OS文件选择器依前述来源/租约边界仍保持拒绝。新增1个Java（6个准确类）；可恢复项目26 Java/46文件，完整宿主类清单73、后端39，仍只执行源码编译及纯合成检查。

## 完整私有文件的手工导出（候选源码）

用户从当前空间的已完成私有文件列表选中一项，明确确认关闭网页再交给系统文档选择器。先验证当前文件元数据、退出浏览器并退役原租约；既有前后台/销毁关闭规则不削弱。选择器期间不保留旧会话、旧租约或浏览器页面，不自动联网或重新进入空间。只在同一存活的 Activity 内存保留精确原空间ID/文件对象/一次性Picker票据，5分钟取消。Android请求码使用独立app私有小型非循环计数器，正常进程重启不复用，实际URI/票据绝不持久化；重建、返回错误/重复结果、无有效写权限、非单一DocumentsProvider文档、取消或过期均丢弃。等待导出时不显示或允许账号浏览入口。

用户返回后还须明确确认写入该系统选择的文档，随后只在原注册未变且注册锁内没有任何活动租约时创建新的**文件处理专用租约**；不复用或抢占任何浏览租约。打开目的流前先核实当前文件及租约、查询用户所选文档为确定空白、再核实源；非空/不可知长度或权限范围不明均拒绝打开，不自动覆盖、读取目标内容或替用户选择云服务/目录。实际输出用现有 DownloadStore 流式导出，持续复核新租约和本机ticket（最大32MiB）；同进程单任务，不自动重试，不删除用户目标或原文件。写过程中取消、换代次/退后台/丧失归属或异常不会报成功；系统选中的目标可能为空或不完整，用户会在确认时知晓该限制。外部Provider不能保证事务提交或确定的大小属性，真机需验证，拒绝不可核实的Provider，而非弱化隔离。

新增的共用 `Spaces.activateIfIdle` 与 `DownloadStore.verifyExport` 为加法接口，旧WebView使用的activate/export签名、路径和行为保持不变；没有修改其Activity、Manifest、入口或浏览器版本。新独立源集29 Java、9资源、49文件，宿主全名80类，后端39类不变。原上传仍拒绝（没有可靠发起来源并需要独立picker生命周期证明），权限仍只读，无扩展、代理或真实登录。此阶段只在合成源/目的文件与正式API/AGP源码上验收，未执行Android Picker、不打包或接入真实数据。

## 进入空间的连接指引与启动阶段（真机反馈后的源码修订）

初始普通网页连接从来不自动许可。原大厅在暂停时禁用了“进入”按钮，用户点击看不到任何反馈；这不是已证实的内核故障。现在暂停时该行可见“先确认连接”，仅进入原明确确认对话框；确认成功**仍须手动点进入**，原展开分类/搜索保留，行变为“进入”。拒绝、取消、记录保存失败、重启或代理要求仍不发普通连接许可；过期行、界面未就绪或失去焦点/有效空间不执行，显示简洁提示。原租约、single runtime、官方导航和后台/暂停关闭不弱化，未自动网址、登录或切换。

仅使用固定非敏感阶段名称标记宿主登记、内核初始化、会话建立、视图准备、会话打开、视图连接及实际附接；失败在大厅保留阶段而不记录异常原文、网址或账号。编译并非真实手机启动证据，不能根据旧按钮无反应断言引擎坏。官方 SDK data/api-versions.xml 明确 Android View.setImportantForContentCapture(int) 从API30起可用，兼容判断已从29修正为30；测试同时覆盖API28/29负控。独立源工程30Java/50文件，后端42/宿主83完整类名，原功能不变。
