# OGPROFILE01 — independently isolated multi-account browser slots

## OmniPaws 当前账号空间维护约定

本节更新于 2026-12-30。早期版本的容量见文末历史记录。当前支持 DeepSeek、GLM、ChatGPT、Grok 和 Claude，每个平台默认 2 个位置，最多 12 个，共 60 个。Claude 只提供手动网页登录。容量不代表同时运行的会话数。

### 空间归属与恢复

- 账号身份由平台、槽位和已持久化的 Gecko contextId 共同确定。名称、备注、标签和列表顺序只用于显示。打开会话时必须核对正常或访客模式，不能回退到共享的默认上下文。普通切换、升级、查看统计或关闭网页都不能清除登录。
- 旧版登记只在编号合法且归属唯一时补充保护记录。主编号与第二份登记在同一偏好文件中同步写入。独立偏好文件只记“该位置用过”，不存编号或凭据。已使用的位置即使主登记文件丢失，也应先阻止静默新建。
- 仅在主编号缺失、第二份登记有效且没有其他持有者时，账号管理才显示“恢复原空间登记”。用户确认时再次核对。出现冲突、编号非法、完整登记丢失时保留原文件并停止自动恢复。第二份登记不是独立备份，无法恢复已失效的服务端登录。旧版首次升级前已经丢失全部痕迹的默认位置可能无法与新位置区分。
- 关闭网页保留账号。清除登录与文件需要单选并输入确认文字，清除该空间的站点数据、私有文件和独立密码库，恢复隐私默认值，保留名称、标签、备注和额度状态。选择完整重置还会清除这五个资料字段。操作前再次比对原编号。不能批量清除或在启动时自动清除。跨存储操作可能部分完成，失败后先核对，避免盲目重试。

### 访客与文件

新访客采用独立编号前缀以及应用私有的零字节标记。活跃进程持有文件锁。正常退出时拒绝迟到的上传回调。崩溃恢复仅处理合法且可独占锁定的访客标记所指向的私有下载与上传暂存。保留旧版无法辨认的文件、普通账号和已导出的手机文件。清理不完整时下次重试。文件恢复不证明 Gecko 缓存已全部物理擦除。

同一运行时的扩展、网络栈和设备资源可能共享。账号空间不能当作虚拟机或独立设备。也不能从 Cookie 分区推断所有扩展和网络状态都已隔离。原生接口的会话绑定须独立验证。

### 设计核对与复测

采用 [Firefox Multi-Account Containers 的身份存储](https://github.com/mozilla/multi-account-containers/blob/a77ca17f7825fac919f36d9753007817de782bf1/src/js/background/identityState.js) 所体现的稳定身份原则。以 [GeckoView StorageController](https://mozilla.github.io/geckoview/javadoc/mozilla-central/org/mozilla/geckoview/StorageController.html) 核对按上下文清理的边界。参考 [LiteLoaderCC 状态保存](https://github.com/LiteLoaderCC/LiteloaderCC/blob/f086fe97f897f8316671e33166773b06748839c5/loader/plugin-host/state-store.cjs) 与 [备份中断测试](https://github.com/LiteLoaderCC/LiteloaderCC/blob/f086fe97f897f8316671e33166773b06748839c5/tests/installer-backup.test.cjs) 的失败处理思路。实现独立编写，不引入它的运行时、插件、安装器或依赖。

复测入口见 [项目验收指引](../../QA_AGENT.md) 的 Q 节。设备验证要求见 [浏览器真机验收](OGBROWSER02_REAL_DEVICE_SECURITY_E2E_GATE.md)。

## 原始 OGPROFILE01 设计记录

Provides manual account browser switching for DeepSeek, GLM/智谱清言, ChatGPT and Grok within the existing OmniGate settings activity, without adding an extra manifest activity. Two fresh isolated slots per provider by default, user may add up to five per provider. Each browser slot uses a generated persistent GeckoView contextId stored privately; login is performed manually and persists only within that slot's Gecko storage. Switching closes the prior GeckoSession before opening the next slot. No cookie/token export or copying, no automatic prompt send, no provider rate-limit evasion.

Official GeckoView `GeckoSessionSettings.Builder.contextId` partitions cookies and localStorage: https://mozilla.github.io/geckoview/javadoc/mozilla-central/org/mozilla/geckoview/GeckoSessionSettings.Builder.html . Use reflection only to attach to the original app's already running GeckoRuntime; never instantiate another GeckoRuntime or silently use the default unisolated Gecko session. If GeckoRuntime is unavailable, fail closed and tell the user to launch the original provider page.

**Boundary:** standalone isolated browser accounts do NOT become the original native WebDriver/8787 model execution account. Native owner switching would require a separate verified handoff contract. Account switching is strictly user-initiated, never triggered by 401/403/429 or platform challenges. CI validates scope and Android compilation but does not establish real device login/session continuity.
