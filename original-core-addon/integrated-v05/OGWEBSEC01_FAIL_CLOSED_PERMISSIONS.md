# OGWEBSEC01 — fail-closed site permission and download source disclosure
Date 2026-11-06. Branch work/omnigate-integrated-v05, Draft PR #1.

GeckoSession.PermissionDelegate onAndroidPermissionsRequest grants capabilities for the entire installed Android application, not for a single Gecko contextId. Do not automatically pass through previously granted app camera, microphone or location permission. The sensitive app/physical media callback is denied for this candidate, even if Android already grants it. Content permission choices are limited to autoplay and must match the Gecko ContentPermission contextId and HTTPS origin. The installer verifies that Gecko getPermissionDelegate() is the exact installed delegate; on unavailable API or owner mismatch, throw and abort the auxiliary session. No fallback to unknown Gecko permission behavior is permitted.

There is no claim that a site can never use sensors outside the modeled API, and native original Gecko owner is unchanged. Future opt-in camera/mic support must require a per-site foreground UI, verified OS capability, revocation and hardware-stop E2E before release.

Download onExternalResponse now discards non-2xx bodies. The confirmation screen displays only a site hostname, not a full signed URL or query token. The data remains in the per-context private directory, user-confirmed delete/export as before.

Acceptance: CI source/compile and Android real-device tests: wrong context denies; permission hook missing -> session fails; OS callback/media callback reject; autoplay explicit yes/no; switch account while permission dialog open rejects; no other account gains permission; HTTP 4xx download does not persist file; signed URL not shown on screen. Do not merge, publish APK or claim production secure until verified. Original model request transport and 8787 remain untouched.

## OmniPaws 当前操作边界

- 单站自动播放按账号编号、HTTPS 来源、权限种类和私密模式匹配。退出、页面变更或所有者失效后拒绝迟到的授权。相机、麦克风等设备级权限不随网页授权继承。
- 重置整个普通空间的网页权限时，先读取已有编号，不为未开启的位置分配编号。关闭前、关闭后、异步结果返回以及逐项写入时重新核对归属。跳过其他编号、私密记录和已处于询问状态的记录。不得调用全局清站点数据接口。
- 普通下载页绑定平台、槽位和原编号。旧意图缺少归属时关闭管理页，用户可从当前账号重新进入。访客页要求当前访客会话仍有效。导出只接受手动选择的系统文档目标，限制为原目录中的已完成文件，拒绝符号链接和临时文件。中途取消可能在用户选择的目标留下部分内容，不自动删除外部文件。
- 回归时模拟旧窗口在槽位重置后返回、访客关闭后返回、另一个空间持有同站点授权和权限查询被延迟。检查其他账号与私密记录保持不变。运行方法见 [QA_AGENT.md](../../QA_AGENT.md) 的 Q 节。
- R3 将普通网页、悬浮窗、访客的文件请求与权限回调绑定到原会话和空间登记，访客另核对活动标记。普通窗口接管必须明确读到非私密模式。确认上传和发布下载之前再次核对。若账号登记失效，停止交付。更多边界见 [账号隔离说明](OGPROFILE01_MULTIPLE_ISOLATED_ACCOUNTS.md)。
