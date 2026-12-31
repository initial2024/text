package app.omnipaws.browser;

import android.app.AlertDialog;
import android.hardware.biometrics.BiometricPrompt;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;

/** Manual only. No DOM, clipboard, Intent payloads, saved instance state or autofill. */
final class VaultPanel {
    private final BrowserActivity host;
    private final Ui ui;
    private final ToolGuard guard;
    private final Spaces registry;
    private final Spaces.Lease lease;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = this::close;
    private ToolGuard.Ticket token;
    private AlertDialog dialog;
    private EditText user, password;
    private TextView displayUser, displayPassword;
    private Editable visibleUser, visiblePassword;
    private CancellationSignal pending;

    VaultPanel(BrowserActivity activity, Ui ui, ToolGuard guard, Spaces spaces, Spaces.Lease lease) {
        host = activity;
        this.ui = ui;
        this.guard = guard;
        registry = spaces;
        this.lease = lease;
    }

    void close() {
        guard.dismiss(token);
        token = null;
        main.removeCallbacks(timeout);
        if (pending != null) pending.cancel();
        pending = null;
        clearDialog();
    }

    private void clearDialog() {
        if (user != null) user.getText().clear();
        if (password != null) password.getText().clear();
        user = password = null;
        if (displayUser != null) displayUser.setText("");
        if (displayPassword != null) displayPassword.setText("");
        if (visibleUser != null) visibleUser.clear();
        if (visiblePassword != null) visiblePassword.clear();
        visibleUser = visiblePassword = null;
        displayUser = displayPassword = null;
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
            dialog = null;
        }
    }

    private void expire(int seconds) {
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, seconds * 1000L);
    }

    private boolean valid(ToolGuard.Ticket id) {
        return id == token && host.interactive() && guard.live(id, host.page());
    }

    private void fail(ToolGuard.Ticket id) {
        if (id != token) return;
        close();
        ui.notice("未完成。请检查强生物识别、密钥及网站记录是否可用");
    }

    private void show(ToolGuard.Ticket id, LinearLayout body, int seconds) {
        ScrollView scroll = new ScrollView(host);
        scroll.addView(body);
        dialog = new AlertDialog.Builder(host).setTitle("账号 " + lease.entry.slot + " · 本站密码")
                .setView(scroll).setNegativeButton("关闭", null).create();
        ui.protect(dialog, scroll);
        AlertDialog current = dialog;
        dialog.setOnDismissListener(d -> { if (id == token && current == dialog) close(); });
        dialog.show();
        expire(seconds);
    }

    private LinearLayout body(ToolGuard.Ticket id) {
        LinearLayout box = ui.box(false, 18);
        ui.add(box, ui.text(id.origin, 16, ui.teal, true), 0);
        return box;
    }

    void open() {
        ToolGuard.Ticket id = guard.open(host.page(), host.toolsAvailable());
        if (id == null) { ui.notice("请先打开安全网页，结束其他授权或文件操作"); return; }
        token = id;
        try {
            VaultRecord record = new VaultRecord(host.getNoBackupFilesDir(), registry, lease, host.page());
            if (!valid(id) || !id.origin.equals(record.site)) { close(); return; }
            LinearLayout box = body(id);
            ui.add(box, ui.text("每个空间的每个站点仅存一条。请核对上方完整地址。仅手动查看，不读取或填写网页。更改生物识别或锁屏设置可能导致记录无法恢复。", 14, ui.muted, false), 12);
            if (record.exists())
                ui.add(box, ui.button("验证后查看 15 秒", true, v -> authenticate(id, record, false)), 12);
            ui.add(box, ui.button(record.exists() ? "替换本站记录" : "手动新增", false, v -> {
                if (!valid(id) || pending != null) return;
                clearDialog();
                LinearLayout form = body(id);
                user = field("用户名", false);
                password = field("密码", true);
                ui.add(form, user, 12);
                ui.add(form, password, 10);
                ui.add(form, ui.button(record.exists() ? "验证并覆盖原记录" : "验证并保存", true, button -> {
                    if (!valid(id) || user == null || password == null) return;
                    if (user.length() == 0 || password.length() == 0 ||
                            user.length() > VaultRecord.LIMIT || password.length() > VaultRecord.LIMIT) {
                        ui.notice("两项均须填写，每项最多 512 个字符");
                        return;
                    }
                    authenticate(id, record, true);
                }), 12);
                show(id, form, 120);
            }), 10);
            if (record.exists()) ui.add(box, ui.button("移除记录…", false, v -> {
                if (!valid(id) || pending != null) return;
                clearDialog();
                LinearLayout confirm = body(id);
                ui.add(confirm, ui.text("移除后无法恢复。不会退出网站或删除 Cookie。", 15, ui.ink, false), 12);
                ui.add(confirm, ui.button("确认移除本站记录", true, button -> {
                    if (!valid(id) || !guard.take(id, host.page())) return;
                    try {
                        record.forget(() -> guard.live(id, host.page()));
                        close();
                        ui.notice("已移除");
                    } catch (IOException | RuntimeException failure) { fail(id); }
                }), 12);
                show(id, confirm, 30);
            }), 10);
            show(id, box, 60);
        } catch (GeneralSecurityException | IOException | RuntimeException failure) { fail(id); }
    }

    private EditText field(String hint, boolean hidden) {
        EditText field = ui.field(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS |
                (hidden ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD));
        field.setSingleLine();
        field.setLongClickable(false);
        field.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        field.setFilterTouchesWhenObscured(true);
        return field;
    }

    private void authenticate(ToolGuard.Ticket id, VaultRecord record, boolean save) {
        if (!valid(id) || pending != null) return;
        pending = new CancellationSignal();
        expire(45);
        // Provisioning can call a hardware-backed provider. Do not block the UI during key lookup.
        new Thread(() -> {
            try {
                Cipher cipher = record.prepare(VaultKey.forSpace(lease.entry.id, save && !record.exists()), save);
                main.post(() -> prompt(id, record, save, cipher));
            } catch (GeneralSecurityException | IOException | RuntimeException failure) {
                main.post(() -> fail(id));
            }
        }, "paws-keystore").start();
    }

    @SuppressWarnings("deprecation")
    private void prompt(ToolGuard.Ticket id, VaultRecord record, boolean save, Cipher cipher) {
        if (token != id) return;
        if (!valid(id) || !dialog.isShowing()) { close(); return; }
        try {
            BiometricPrompt.Builder builder = new BiometricPrompt.Builder(host)
                    .setTitle(save ? "验证后保存本站密码" : "验证后查看本站密码")
                    .setSubtitle("账号 " + lease.entry.slot + " · " + id.origin)
                    .setNegativeButton("取消", host.getMainExecutor(), (d, n) -> { if (token == id) close(); });
            if (Build.VERSION.SDK_INT >= 30)
                builder.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG);
            builder.build().authenticate(new BiometricPrompt.CryptoObject(cipher), pending, host.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationError(int code, CharSequence message) { fail(id); }
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (id != token) return;
                    if (!valid(id) || !dialog.isShowing() || result.getCryptoObject() == null ||
                            result.getCryptoObject().getCipher() != cipher || !guard.take(id, host.page())) {
                        close();
                        return;
                    }
                    pending = null;
                    try {
                        // VaultRecord already holds the lease lock in its final live check.
                        if (save) {
                            record.save(cipher, user.getText(), password.getText(), () -> guard.live(id, host.page()));
                            close();
                            ui.notice("已加密保存");
                        } else {
                            clearDialog();
                            LinearLayout box = body(id);
                            displayUser = ui.text("", 16, ui.ink, false);
                            displayPassword = ui.text("", 18, ui.ink, true);
                            for (TextView text : new TextView[]{displayUser, displayPassword}) {
                                text.setSaveEnabled(false);
                                text.setTextIsSelectable(false);
                                text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                                ui.add(box, text, 12);
                            }
                            record.view(cipher, () -> guard.live(id, host.page()), (u, p) -> {
                                visibleUser = Editable.Factory.getInstance().newEditable(java.nio.CharBuffer.wrap(u));
                                visiblePassword = Editable.Factory.getInstance().newEditable(java.nio.CharBuffer.wrap(p));
                                displayUser.setText(visibleUser);
                                displayPassword.setText(visiblePassword);
                            });
                            if (valid(id)) show(id, box, 15); else close();
                        }
                    } catch (GeneralSecurityException | IOException | RuntimeException failure) { fail(id); }
                }
            });
        } catch (RuntimeException failure) { fail(id); }
    }
}
