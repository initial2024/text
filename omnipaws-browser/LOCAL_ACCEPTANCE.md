# 独立 WebView 本地候选与 v6 验收边界

基线为 initial2024/text 的 work/omnipaws-account-isolation-r2 分支提交 `9eec928d5eecec92e22f50f7417a0ca421554556`。本地副本只改独立应用目录。未发布、未安装、未构建新 APK，未变更旧版、系统设置、签名策略、登录、真实账号及数据。当前安装版不能据此推断。

## 两个版本需分开看

| 维度 | 独立 WebView v6 验收包 | 本地源码候选 |
| --- | --- | --- |
| 身份 | app.omnipaws.browser，code 6，调试验收签名，最低 API 28，目标 35 | 未分配新版本号，沿用项目开发配置，未签名打包 |
| 大厅 | 五个平台和通用分类，手动新建、改名、分类、切换 | 加入单空间确认归档与恢复、手工登记 |
| 文件 | 已提交 HTTPS 网页，单选，无网页类型提示，公开文件同源另存为 | 兼容类型提示、多选、按空间私存与再导出 |
| 工具 | 网址、导航、邮箱备注、时区、翻译、密码、权限与暂停新请求 | 增加应用内小窗、实际时区和登记时间换算 |
| 数据 | 与旧 com.omnigate.core 分开。八个私有 Activity 进程共用应用 UID | 保持同一 slot、随机 ID、paws_ 前缀的目录、进程和票据机制 |

仓库常规开发配置为 AGP 8.7.3、SDK 35、code 1。v6 验收记录另有独立的测试构建配置及调试清单。静态复核使用验收记录锁定的 AGP 9.5.3、Gradle 9.6.0、JDK 21、Android 37.2、Build Tools 36。在本地只编译、链接和比对 v6 既有内容，未生成新安装包。正式配置、密钥、手机上已装的版本与可覆盖性均须独立验证。不得用低版本号覆盖安装。

## 旧功能逐项核对

历史文件名均对应同一提交下 `original-core-addon/integrated-v05/library/src/main/java/com/omnigate/integrated/`，另列路径除外。

| 旧入口与证据 | 现有替代和保留项 | 未覆盖或有意限制 |
| --- | --- | --- |
| IsolatedGeckoBrowser.java、AccountBrowserSlots.java 与 AccountManagerUi.java | 五平台、别名搜索、手动切换、按空间备注、单条归档和恢复 | 旧版每平台多槽位与批量清理未移植。归档不清浏览数据，不增加容量，不自动退出登录 |
| AccountQuickSettings.java 45–46、205–274，AccountMetadataStore.java，ClaudeFloatingOverlay.java 703–828 | 原有永久标签、备注、状态名和手动或定时恢复。新界面保留 4 个 16 字标签、140 字备注、24 字状态、常用时长和自填 1–72 小时。另加已用、剩余、单位及时间 | 新工程别名仍限 24 字。没有自动采集剩余值、跨服务汇总、保存通用组合模板、自动补额或自动切号。没有 API 计费接入 |
| ClaudeFloatingOverlay.java 302 及窗口交接逻辑，ApiQuickPanel.java，V061 与 V065 文档 | 旧版同时存在系统覆盖窗和应用内面板。本地只在当前 Activity 调整原 WebView 的布局，导航栏保留，最小屏幕不足时还原 | 旧版跨应用窗使用 TYPE_APPLICATION_OVERLAY，另有 OriginalOverlayControl.java 指向外部宿主 OverlayService。无跨应用显示、后台常驻、跨窗转移、旧 API/Relay 面板、系统覆盖权限或新服务 |
| GeckoDownloadManagerActivity.java 127–185、239，GeckoBrowserDownloads.java | 当前账号私有文件列表，时间、大小、匿名名称，用户选定系统目标导出。保留直接另存 | 不读取旧文件。新增列表按修改时间倒序，只显示完整的本空间文件；不追踪已另存的外部文件。旧版清理、删除、原名与来源历史未迁入 |
| GeckoFilePickerActivity.java 与 GeckoUploadStaging.java | 使用 WebChromeClient、ACTION_OPEN_DOCUMENT 和用户实际授予的临时文档权限，支持常见照片、文字、PDF 等 | 未接入相机拍摄、文件夹、未授权照片或真实站点。accept 只是选择器提示，第三方框架的具体来源不由该 WebView 回调提供 |
| AccountTimeZoneUi.java、GeckoTimezoneAddonUi.java 35、GeckoSharedWebsiteTimeZoneUi.java | 旧扩展入口指向 [Firefox Timezone Guard](https://addons.mozilla.org/en-US/firefox/addon/timezone-guard/) 1.7。保留本地 IANA 选择、手机实际时区、两地时间换算和额度时间展示 | WebView 不能原样运行 Firefox 扩展。未导入扩展、虚拟时钟或改变网页可见的 Date、Intl、系统时区、设备标识、请求头 |
| IsolatedGeckoBrowser.java 250、1892、2024，AccountBrowserSlots.newGuestId，GuestFileLease.java | 旧源码使用单次访客上下文、检查私密模式并请求按上下文清理。新界面明确提示暂不支持 | WebView 八个目录都是持久账号目录。没有证据证明私密模式、进程结束锁、异常重启后的 WebView、Worker、缓存和文件残留可安全清理。绝不借用持久空间或清理它们来模拟临时模式 |
| GeckoPageTranslate、SafePageTranslation、OfflineMlKitBridge | 手动翻译、选文预览、30 组词条，用户主动选择已安装的系统模型 | 未恢复整页翻译与旧模型安装。系统翻译提供商、离线能力及隐私须实机验证 |
| LocalPasswordCenter、GeckoScopedPermissionGate、GeckoSelectionControls | 保留按空间和 HTTPS 来源的手工密码库、强生物认证、权限撤销、选文与敏感剪贴板提示 | 无自动提取、自动填充或密码生成。记住敏感授权后每次仍确认。系统权限不足时拒绝旧请求。实际硬件密钥、输入法和 WebView 行为未测 |
| GeckoStorageMemoryUi、BrowserViewport、扩展管理与语言/环境菜单 | 保留手动后退、前进、刷新、主页、切换、暂停新请求 | 旧独立全屏、外部浏览器移交、媒体播放特设、内核诊断、Firefox 扩展安装、网站语言同步、系统网络诊断与旧宿主功能未移植。没有新增请求、流量分析、账号自动化或身份改写 |

## 安全约定与局限

- 主登记 `spaces.v1` 和 PawsApp 不改格式与槽位顺序。新卡片位于 noBackupFilesDir，文件名仅含固定前缀和空间 ID。随机修订号、名称、分类、槽位和身份在跨进程文件锁内复核。临时文件同步后同目录原子提交，CRC 只检测意外损坏。卡片内容由本地应用沙箱保护，无独立加密，不要填写密码或密钥。
- 只允许归档已关闭网页的单一空间。遇残留活动票据，先重新进入该空间再点主页正常关闭；不要清数据。损坏的卡片不可启动或写入，其他空间保持可见。旧 v6 不识别新增隐藏标志，源码回读测试先恢复显示，不能视为安装回退保障。
- 每空间至多 24 条服务记录。按当前分类和服务名保留最近一次手工值，改分类不会把旧额度归给新服务。换回原分类可见。查询以界面所示时刻为准，重新读取才刷新显示。额度面板按状态排序；主页在每个平台内部优先显示当前分类下有有效正余量登记的账号并标注「手动登记有余量」，其他账号保持登记顺序。两处都不跨服务比较数值、不会自动切号。未填为未知，零为耗尽，到期一律显示过期，不推断恢复。绝对刷新时刻按所选 IANA 时区换算，夏令时跳过或重复的时刻拒绝入账，可改用 UTC。普通时钟对重复时刻同时列出两种换算。
- 文件操作绑定活动票据、页面代次和一次性请求码。多选上限 10 项，拒绝无有效授权、重复、混合返回及过期结果。用户选定的文件可能被网页立即读取，须确认顶层页及嵌入内容可信。应用不自行向网站发起上传。私有下载只收同源 HTTPS 公开 GET，不携 Cookie，不跟随重定向，单文件上限 32 MiB。临时写入未完成时不公布，系统导出失败可能留下空或不完整文档。空间列表只列应用私有文件，系统导出后由用户和文档提供方管理。
- 代理核查独立进行。SDK 37.2 的 android.webkit 缺少可设置固定代理的公开控制器，两套校验清单与已核缓存均无 AndroidX WebKit。官方 [ProxyController](https://developer.android.com/reference/androidx/webkit/ProxyController) 要求检查 PROXY_OVERRIDE 并等设置或清除回调。进程内全部 WebView 共享设置，不能从一个进程推断其他七个进程的状态。独立 HttpsURLConnection 下载也不由该控制器管理。未下载受限依赖、未添加代理开关或路由。现在的暂停通过 WebSettings 和 ServiceWorkerWebSettings 阻止新加载，不保证切断已有连接。后续须核准依赖并在独立环境验证启停、切换、断连无直连回退、后台 Worker、独立文件连接及另一应用不受影响。缺证时保持关闭。

## 复验与最少手机步骤

在当前独立目录运行 `bash source-check/verify-webview-sdk37.sh`。需使用已核验的离线工具链，测试不访问账号或网站。可单跑 `bash tests/run-ledger.sh`、`bash tests/run-files.sh`、`bash tests/run-mini.sh` 及 `python3 tests/check-local-entry.py`。几何矩阵、源码变异与实际设备测试分开计数。

当前只有 v6 的手机验收有意义。若已有同签名 v4 的独立测试设备和两个合成空间，正常更新后只核对版本、五平台加通用、原编号与两个合成标记。手动改一次分类、重启、切回确认标记仍各归原空间。若包名或签名冲突，停止并保留旧版，勿卸载清理。没有独立测试环境时先不操作。

新功能须另行授权生成、签名、安装测试候选后再测。按 DEVICE.md 验证新旧版本覆盖、后台与进程终止、光暗主题、窄屏、TalkBack 与输入法。仅用受控 HTTPS 测试页和合成资料。

1. 两个空间分别记不等量纲的额度，调序、改分类、归档其中一个并重启恢复，确认另一个空间无变化。
2. `python3 tests/FileSamples.py NEW_DIRECTORY` 仅创建合成 PNG 与 TXT。在受控测试域提供 `tests/FilePicker.html`，先单选图片，再混合多选、取消、导航及切换。页面本地核对内容且禁止提交。检查旧回调、权限撤销、提供方异常、下载中断和切换后的私有文件归属。
3. 小窗拖动、收起和恢复后核对同页状态。用测试权限确认撤销与后台停止，分别验证系统翻译、密码库与时区。设备行为、性能、访客清理和代理均不得按源码测试结果判定通过。
