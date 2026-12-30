# OmniPaws R5.1 验证与复测

后续版本、签名、依赖和设备报告入口见 [R5.2 发布前源码验收](OMNIPAWS_R52_RELEASE_PREFLIGHT.md)。

本轮从 R5 `b9d1889cb67ec7ec5ac09cfee67d689dff04ab0f` 继续，按 [QA 指引 Q 节](../../QA_AGENT.md) 做源码验收。[R5 的账号与存储说明](OMNIPAWS_R5_ACCOUNT_ISOLATION.md) 仍适用。本轮保留原生执行入口、账号登记、登录数据、contextId、目录、进程和签名。生产代码只改动下表五个类。

## R5 上复现的问题

| 入口 | 触发时序 | 本轮处理 |
| --- | --- | --- |
| AccountInput | 编辑器重建后，旧输入连接仍可读写 | 仅包装应用自己的编辑连接。每次操作检查当前连接、视图挂载和归属，保留关闭及处理线程查询。旧连接关闭不撤销新连接。 |
| GeckoPlaybackPermissions | 同一授权请求合并后，首个回调同步触发同源导航、委托更换或撤销 | 每个结果交付前复查页面版本、委托、授权种类与撤销状态。过期请求返回未决定。 |
| GeckoBrowserTransfers | 撤销网页上传后，正在暂存的工作线程仍获得继续复制的许可 | 复制回调同时检查原会话上传是否被禁止。原有文件选择和最终确认仍单独核对。 |
| GeckoDownloadManagerActivity | 账号在首次导出写入后变化，后续块在下一次定期检查前继续写入。目标关闭报错时仍显示成功 | 每块写入前重核归属。导出进行中拒绝再开选择器，目标流成功关闭后才报告成功。已交给文档提供方的字节无法撤回。 |
| RelayActiveRequestIds | 长 POST 未结束期间另有 520 条提交完成，历史容量淘汰了仍在途的记录 | 分开记录在途提交和已结束记录。结束时开始原有的 120 秒、最多 512 条的去重窗口。跨进程重启、过期、淘汰或不同请求 ID 不保证去重。 |

另核查了独立密码库的设备认证、保存同意、来源与焦点核对、访客拒绝、授权失败时的原生目标暂停及文件归属。现有检查未证明需要更换密码库或原生执行方式。模拟覆盖的是应用侧回调与合成数据。系统输入法已经取得的内容、真实网页表单、Android Keystore 与真实文件提供方仍需独立设备验证。

## 从仓库根目录复测

```bash
tests=original-core-addon/integrated-v05/tools/account-isolation-tests
bash "$tests/run.sh"
bash "$tests/run-transport.sh" "$DEPS"
python3 -B "$tests/storage/run_firefox.py"
```

前两项要求 Bash、JDK 17 或 21、Python 3 和 [R5 所列的离线 Android 35 依赖](OMNIPAWS_R5_ACCOUNT_ISOLATION.md#复测)。第三项要求已在本机准备 Python Playwright 及其配套 Firefox。脚本不会安装依赖。此次使用 Python 3.12、Playwright 1.62.0、桌面 Firefox 153.0。请使用隔离测试环境。脚本只创建临时资料，不接受现有浏览器、账号、网址或资料目录参数，不调用外部站点。HTTP(S) 代理指向本机未使用端口，回环地址除外。页面使用同源内容安全策略。页面请求计数不代替操作系统级流量审计。

可选的只读基线核查需要已有且获准使用的原始文件。先验证 [BASELINE_LOCK.json](../BASELINE_LOCK.json) 的 SHA-256，哈希不符直接退出。不会安装、修改或解压到磁盘。

```bash
python3 -B "$tests/inspect_gecko.py" "$LOCKED_ORIGINAL"
```

### 桌面控制实验

[测试页与服务](tools/account-isolation-tests/storage) 在回环随机端口上为每轮生成独立路径。所有空间使用同一个精确页面 URL。角色只给出期望值或首次写入的合成标记。切换下拉框不会创建隔离。先检查空白，任一项已有值、未知或不支持即拒绝首次写入。读取 IndexedDB 可能新建空表，不写入所有者标记。工具无清除、注销、导入或上传功能。

| 读数 | 同源比较方式 |
| --- | --- |
| Cookie | 同名、同路径的 HttpOnly Cookie，服务只响应本轮标记的有限状态。 |
| localStorage、IndexedDB、Cache Storage | 同一个存储键、数据库名与记录键、缓存名和资源 URL。显式缓存使用 Cache API。 |
| Service Worker 注册 | 同一注册作用域，脚本查询参数携带合成角色。检查实际活动脚本，安装未完成时报告未知。 |
| Service Worker 控制 | 在作用域内新建本轮子页面，单独读取其实际 controller。 |
| Service Worker 消息 | 用 MessageChannel 发送一次性挑战并检查回应及标记。Worker 不处理 fetch，不枚举浏览器客户页。 |
| HTTP 缓存 | 资源和主页面都在 Worker 作用域外。无 Vary，资源 URL 相同。写入才可返回可缓存的角色标记。普通读取到达本地服务只会得到空白。每次比对资源请求前后的服务端计数，读取标记且增量为 0 才算命中。 |

实测的 26 个步骤产生 208 个分项观察值。包含 24 个故意使用错误角色得到的外来标记和 2 个重启后未命中，不能把 208 当作隔离通过数。

- 两个独立临时资料 A、B，另一个临时上下文 G。A 先写并读回。B 确认空白后写并读回。故意以 B 核对 A、试图覆盖 A、以 A 核对 G，每次八项都报告外来标记。重复写入被拒绝。换标签、刷新、返回 A 和 B 后仍读到各自标记。G 重新创建后八项空白。
- 新开同一个桌面 Firefox 实例，使用三个 Playwright 上下文。A、B、G 分别首次写入和读回，B、G 看不到先前标记，关闭 G 后 A、B 仍匹配。这一组没有使用 Android 访客模式。
- 正常首次写入的 HTTP 资源请求增量依次为 `[1, 1, 0]`，对应空白探测、首次写入和命中。返回各空间时为 `[0]`。A、B 关闭浏览器进程后分别重开原临时资料，各有七项重现。**HTTP 缓存两次都为 MISSING，增量各为 1，未证明跨重启持久命中。** 工具独立报告该结果，读取到其他角色仍然判错。
- 另做七项回环服务检查。禁用 Worker 的对照产生三项 UNKNOWN 并拒绝写入。服务故意返回 no-store 时，HTTP 增量 `[1, 1, 1]` 并报告 MISSING。两种情况都不能判定隔离通过。
- JVM 实测 R2 三组 248、8、9 项，R3 173 项，R4 45 项，R5 91 项，R5.1 158 项，包含 32 轮并发 Relay 准入、24 轮并发本机交接和失败保存后的显式恢复。权限模拟 43 项，传输模拟 44 项，两条不同 POST 各写一次，丢失响应后同 ID 重放被拒绝。Android 35 平台 API 严格编译覆盖 114 个 Java 文件、209 个类。仍有 AndroidX 注解缺失警告和弃用 API 提示。

### 供独立设备使用的协议，尚未执行

1. 只使用无账号、无登录的独立测试资料与测试设备。运行 `python3 -B "$tests/storage/server.py"`，保持服务进程和输出 URL 不变。将同一回环端口映射到测试设备，例如已授权的调试设备可使用 `adb reverse tcp:PORT tcp:PORT`，两处 PORT 均替换为实际端口。服务不开放局域网或公网。没有调试设备时可用临时桌面资料手工复测。
2. 从原有浏览入口打开同一 URL，分别选择 A、B、访客 G。每个空间依次点「检查空白」「首次写入」「核对原值」，一次只操作一个窗口，保存页面本轮记录。遇到外来值立即停止写入。HTTP 必须先证实 A 自己能命中，再解释 B 的空白。B 写入后返回 A 核对原值，回到 B 再核对，交叉检查 G。能力缺失或导航被阻止时记为未验证，保留原安全设置。
3. 用全屏与悬浮窗交接原会话，分别验证成功和取消。每次只核对原值，检查旧窗口的文件确认、IME 和授权弹窗不能继续生效。在测试站点单独撤销当前空间的一项播放授权并复查同源另一空间和其他权限种类。此测试页不主动申请设备权限。
4. 关闭访客并创建新访客，检查空白。保持服务端进程、端口和测试路径不变，分别验证原应用正常重启、异常退出恢复和单独获准的同签名覆盖升级。只核对原值，逐项记录缺失、权限不支持、缓存淘汰或外来数据。出现问题保留现场并停止，不重新分配编号或清除登录。重新启动测试服务会改变来源或测试键，该轮不能用于比较升级前后状态。

## GeckoView 153.0.4 与多进程研究

锁定原包 SHA-256 为 `16d78e8a33452571ae18ee13dcd792bd06a4e9b4d185ebda004c14295a88a355`。只读检查 `classes3.dex` BuildConfig 与 `assets/omni.ja` 的 AppConstants，均给出 153.0.4 和构建号 20260810162159。AppConstants 与 buildconfig.html 记录相同的 [Mozilla 发布修订号 54be19de0e08edff0b797e55fd935dd3978b0a6d](https://hg.mozilla.org/releases/mozilla-release/rev/54be19de0e08edff0b797e55fd935dd3978b0a6d)。原包有单实例保护字符串、运行时创建和参数入口，以及导航、权限和存储中的 geckoViewSessionContextId。下列官方源码固定在 FIREFOX_153_0_4_RELEASE。未独立验证该标签与原包的逐字节构建对应关系。

- [GeckoRuntime 的构造逻辑](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntime.java#L250-L262) 检查静态实例。原进程内不能为每个账号常驻第二个运行时。[GeckoSessionSettings](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoSessionSettings.java#L77-L92) 描述 contextId 对 Cookie 和 localStorage 的分区。该证据没有覆盖所有缓存、Worker、扩展或连接池。
- [GeckoRuntimeSettings](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/geckoview/GeckoRuntimeSettings.java#L41-L54) 和 [GeckoThread](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/mobile/android/geckoview/src/main/java/org/mozilla/gecko/GeckoThread.java#L311-L335) 提供启动参数传递路径。通用[配置目录选择](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/toolkit/profile/nsToolkitProfileService.cpp#L1580-L1614)和[启动锁](https://github.com/mozilla-firefox/firefox/blob/FIREFOX_153_0_4_RELEASE/toolkit/xre/nsAppRunner.cpp#L5118-L5128)支持研究独立目录，但不能证明原 Android 宿主支持并行运行时，或能把已有登录映射到新目录。
- Android 可为组件指定[独立进程](https://developer.android.com/guide/components/processes-and-threads)。同一应用拆分进程仍须核对 [UID 沙箱边界](https://source.android.com/docs/security/app-sandbox)。[SharedPreferences](https://developer.android.com/reference/android/content/SharedPreferences) 明确不支持跨进程使用。当前进程内的会话持有者、权限队列、请求去重、文件锁和配置写入均不能直接扩展为跨进程协议。

后续实验应在与原应用数据完全分离的试验宿主中比较三组。第一组保持单运行时与不同 contextId，第二组在单一试验进程验证独立空目录和重启，第三组使用两个私有组件进程及两个独立空目录。记录实际 PID、UID、配置根目录与本地缓存目录的归属，验证冲突锁、安全拒绝、子进程路由、崩溃后恢复、内存和冷启动开销。用同一套八项探针和反向对照比较，另外验证扩展、授权、密码库、文件句柄与 IPC 调用方。单个资料只能有一个写入所有者。目录无法证明、锁冲突、用户身份无法验证、失败后回落默认资料或旧登录不兼容时停止该方案。试验不能读写、复制或替换现有用户资料。

本轮没有调整生产运行时、进程或存储结构。没有打包、安装、接触真实账号或外部模型流量。Android 访客、真机 GeckoView、系统文件选择器、真实输入法和升级后的服务端登录有效性均未验证。
