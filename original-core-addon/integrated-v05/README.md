# Integrated v0.5 — experimental source candidate, not a signed APK

## OmniPaws 维护入口

当前默认维护目标为 [浏览器与离线翻译](browser-only/README.md)。从仓库根目录运行 `bash original-core-addon/integrated-v05/browser-only/verify.sh "$DEPS"`。该独立配置移除了自有 API、Relay、网关界面与服务。原集成工程保留作回退和回归，不要将其误作浏览器配置。完整宿主的启动及监听行为、翻译模型和覆盖升级仍待独立验收。

当前账号空间维护参见 [隔离与恢复](OGPROFILE01_MULTIPLE_ISOLATED_ACCOUNTS.md)、[网页权限与文件归属](OGWEBSEC01_FAIL_CLOSED_PERMISSIONS.md) 和 [长期验收指引 Q 节](../../QA_AGENT.md)。下文记录初始兼容层的历史构建背景。源码检查可从仓库根目录执行 `bash original-core-addon/integrated-v05/tools/account-isolation-tests/run.sh`。

Source branch: original-core-addon; original immutable binary SHA-256 920919da7c1dd2ce05b4f1af5055fbbe412ba1773a6e5d1488c3c9d147ca835b.

This source adapts the v0.4 Sidecar HTTP bridge without replacing original com.deepseek2.app.App, provider GeckoView, 1601 API, uploads or overlay.

New namespace: com.omnigate.integrated. Start on first actual Activity resumed through a private ContentProvider callback. Foreground service stays in the main process until a real-device test establishes that the original Gecko App can safely initialize in :omnigate. Preserves the original provider DOM logic untouched.

Android SDK/Gradle can compile the library independently. **A library AAR is not a merged installable APK.** A safe merge still requires an APK manifest injection into the original binary, dex dependency closure (avoid 933 duplicate class definitions), resource verification, zipalign, original fixed private signing key, v2/v3 verification, and real-device E2E.

Other constraints: original base package=com.deepseek2.app, versionCode=14, minSdk=26, targetSdk=34. The final integrated original package must keep com.deepseek2.app and increment versionCode >14, signing cert SHA-256 bfdc4de8538066d29ecd17e80ab651d38ae3c440713f9651bd8ce1c81015d27d. Sidecar 0.1.0 package is com.omnigate.sidecar and cannot be in-place updated to com.deepseek2.app.

The separate Sidecar preferences **cannot be silently migrated** into the new original app sandbox; public relay configuration and keys must be imported through a user-authorized export/import, or reentered. Local 127.0.0.1:8787 accepts any nonempty key, public relay enforces the exact stored key. Neither behavior bypasses original provider authentication; user login is still required.

## Hard stop
Do not publish or rename an unsigned APK as final. Public repository standard ubuntu-latest GitHub-hosted runner minutes are free. Use Actions compile preflight; ensure no larger paid runner. Full APK still requires the original binary securely supplied to Runner; do not publish private signing keys. Do not export secrets. Do not replace the original package's Application or resources with Sidecar's. Do not assume no-timeout upstream implies real provider answer is infinite.
