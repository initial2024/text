# OmniPaws R5 账号空间与请求归属

后续复测见 [R5.1 离线存储工具、时序修复与多进程实验设计](OMNIPAWS_R51_VERIFICATION.md)。

本次从 R4 `d3ead8a349c01a06a594352570098b4bec4464a1` 继续，遵循 [QA_AGENT.md 的 Q 节](../../QA_AGENT.md)。只修改兼容层源码、测试和说明。没有新增账号登记、配置迁移、启动清除、强制退出、签名变更或打包步骤。原生执行账号与手动浏览空间仍须分别确认。

## 为什么保留现有运行时

[基线锁](../BASELINE_LOCK.json) 所指原始包的 SHA-256 为 `16d78e8a33452571ae18ee13dcd792bd06a4e9b4d185ebda004c14295a88a355`。本次只读核对已有文件，未运行它。`classes3.dex` 内 GeckoView BuildConfig 给出 **153.0.4 release**，构建号 `20260810162159`，与 `assets/omni.ja` 中的 `modules/AppConstants.sys.mjs` 一致。兼容层的 [Gradle 配置](library/build.gradle) 没有另行引入 GeckoView。

原包包含单实例限制 `Only one GeckoRuntime instance is allowed`。应用经反射使用原宿主的运行时，窗口交接移动同一个会话。为每个账号再建运行时、改进程或换配置目录，均缺少沿用旧登录、锁和原生执行端的兼容性证据。分进程还需要单独解决配置目录并发访问、UID 共享、授权和跨进程消息归属。本版沿用原账号 ID、contextId、路径及私密模式，保留原 Cookie 和登录数据。没有复制账号资料或切换原生驱动的登录。

## 边界与证据

| 范围 | 源码和基线能确认的行为 | 仍需验证的部分 |
| --- | --- | --- |
| Cookie、localStorage | 常规空间使用原有且唯一登记的 contextId。访客使用独立编号与私密模式。原包的 geckoview.js 与 GeckoViewNavigation 映射 geckoViewSessionContextId。分区语义见 [Mozilla 的 contextId 文档](https://mozilla.github.io/geckoview/javadoc/mozilla-central/org/mozilla/geckoview/GeckoSessionSettings.Builder.html)，在线文档随版本更新。 | 同源多空间读写、重启持久性、覆盖升级和登录是否仍被服务端认可。 |
| IndexedDB、Service Worker、Cache Storage、HTTP 缓存 | 兼容层没有建立第二套存储，也没有从一个空间导出或导入站点数据。 | 不能从 contextId 推定上述子系统、DNS、连接池或进程内存均独立。 |
| 网站权限 | GeckoViewStorageController 按 principal 提供 contextId。核对空间、模式、来源、权限种类及当前处理对象。撤销时取消同范围待决请求，复读后报告结果。相机、麦克风和 Android 权限请求继续拒绝。 | 15 秒未确认时提示复查。系统权限、引擎持久化及已经播放的内容仍由系统或 Gecko 控制。 |
| 扩展、密码与自动填充 | 保留运行时级扩展边界。共享登录存储只允许本应用安装的空委托，拒绝未知委托。网页保存仍需当前窗口及用户确认，访客不能继承普通密码库。 | 扩展后台、扩展自身存储与代理规则可能跨空间生效。未验证真实网页表单、系统自动填充或 Keystore 认证。 |
| 文件与下载 | 文件选择和下载确认归属发起页面、当前委托与会话。选择数量按原始请求校验。已经明确批准的下载可在原账号文件权限仍有效时完成。导出防止重复打开选择器，并在写完时复查归属。 | Android 文档提供方、用户已导出的内容或写出的部分字节无法由应用撤回。 |
| 输入和复制 | 应用内编辑框检查归属，拒绝失效输入框新建输入连接或操作剪贴板。密钥和回复的显式复制使用[敏感标记](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste)。重新创建编辑连接时保留[禁止个性化学习的请求](https://developer.android.com/reference/android/view/inputmethod/EditorInfo#IME_FLAG_NO_PERSONALIZED_LEARNING)。 | 无法强制输入法遵守请求，无法收回已经复制的数据。系统剪贴板、跨资料策略、已建立的输入连接与网页内部输入需另测。 |

## 操作入口及异常处理

- 在账号设置、全屏与悬浮窗交接、文件选择或授权期间，旧页面的回调不能操作新页面。查看时区设置和核对原生目标时只读已保存的编号。登记缺失或不唯一时停止。旧版未绑定的原生执行方式仅接受可验证的普通默认上下文。启用主执行目标后，必须额外证明原生浏览器与目标匹配。切换辅助浏览空间不会自动切换执行账号。
- 原始 `classes.dex` 的 MainActivity、OverlayService、ApiServer、WebDriver、ProviderBrowser 与 GeckoBridge 字段用于核对宿主、服务、监听套接字、驱动、提供方、桥接对象、会话及端口。Gecko 会话检查在主线程执行，后台等待上限 1500 毫秒。无法确认时停止。主目标保存失败后，本进程暂停使用该配置，直到明确保存成功。重启后需重新核对持久状态。
- 设置页的附件、悬浮窗文字和附件在选择、提交和读取回复时重新检查归属。内部请求经一次性标记交给本机 8787，在模型转发前核对发起者。标记不代替安装级密钥，不传给上游。外部客户端继续使用原有认证。对带请求体的模型 POST 只允许精确路径 `/v1/chat/completions`、`/v1/responses` 和 `/v1/completions`，含查询串或路径变体会被拒绝。GET 不允许附带正文。原有本地 Claude API 仍走独立授权路径。
- 请求头重复或分帧不明确时停止。代理按原绑定检查读取的响应块和结束状态。已发出的请求或响应片段无法撤回，网络中断也不能证明未送达。只读恢复需重新核对本次会话和提交序号或附件 ID，不重发模型请求。未人为缩短模型生成时长。
- Relay 地址和配对密钥一起保存。更换地址不能沿用旧密钥。写入失败会停止连接，尝试恢复原配置并暂停使用，持续存储故障下无法保证落盘。正常关闭、认证或 TLS 错误不会自动重试。单次启动最多两次临时传输重连，旧连接的回调失效。进程内阻止重复的在途 ID，另保留最多 512 个近期已提交 ID，时间窗 120 秒。重启、超时、容量淘汰或更换请求 ID 后无法保证去重。原有限流、授权及验证要求继续生效。

## 复测

在仓库根目录使用 Bash、Python 3 及 JDK 17 或 21。第二个命令所需目录放入 Android SDK Platform 35 的 `android.jar` 和 `core-for-system-modules.jar`、AndroidX Core 1.13.1 AAR 内的 `classes.jar`（命名为 `core.jar`）、`okhttp-4.12.0.jar`、`okio-jvm-3.6.0.jar`、`kotlin-stdlib-1.9.10.jar` 和 `json-20240303.jar`。脚本使用临时目录，不下载依赖或打包。

```bash
tests=original-core-addon/integrated-v05/tools/account-isolation-tests
bash "$tests/run.sh"
bash "$tests/run-transport.sh" "$DEPS"
```

本轮在 JDK 21 上复测。R2 登记、运行中与重启分别通过 248、8、9 项，R3 通过 173 项，R4 通过 45 项，R5 通过 91 项。另有 38 项 Gecko 权限模拟、52 个 Java 文件语法解析和 13 个源码契约脚本。R5 覆盖同模型换宿主、桥接对象和套接字更替、异步读取中途失效、一次性交接、16 个并发重连竞争者、取消和写入失败。

第二个脚本用 Android 平台提供的 Java API 编译 114 个生产源码文件，得到 209 个类。编译器提示缺少 AndroidX 注解枚举 `RestrictTo.Scope` 及存在弃用 API。随后用模拟 Android 偏好、时钟、HTTP 和 WebSocket 执行 40 项 JVM 检查。实际解析器和 Relay 回调在正常请求、断连、重复事件、错误分帧、失效配置及终止错误下运行，合成 POST 正文只写入一次。没有访问真实网络服务、用户文件或账号。

## 真机验收与回退边界

后续真机验收可在独立测试设备和自有测试站点上，用两个普通空间和一个访客空间写入不同的合成标记。逐项验证同源 Cookie、localStorage、IndexedDB、Service Worker 注册及消息、Cache Storage 和 HTTP 缓存。关闭并重新打开页面、交接窗口、重启进程和覆盖升级后再次比对。测试撤销时保留另一个空间的授权，另测系统文件选择器取消与旋转、输入法与剪贴板、密码库认证、断网恢复、旧连接迟到和真实服务端送达。

本轮没有生成、安装或签名 APK，没有操作真实账号。JVM、静态核查与 SDK 编译无法代替以上验证。若发现兼容问题，停止相关操作，保留原登记、配置与数据，按源码差异回退。在设备上强制降级、删除资料、重新分配编号或清空登录均未验证。
