package app.omnipaws.browser;

import android.app.AlertDialog;
import android.content.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.security.GeneralSecurityException;
import javax.crypto.SecretKey;

/** No page or JavaScript inputs. Lookup is requested by a native user action only. */
final class NoteBar {
    private enum Action { SHOW, EDIT, COPY, CLEAR }
    private final BrowserActivity host;
    private final Ui ui;
    private final Spaces registry;
    private final Spaces.Lease lease;
    private final Button note, reveal, copy;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::mask;
    private boolean shown, present, loading;
    private int epoch;
    private AlertDialog editor;
    private EditText draft;

    NoteBar(BrowserActivity host, Ui ui, LinearLayout row, Spaces registry, Spaces.Lease lease) {
        this.host = host;
        this.ui = ui;
        this.registry = registry;
        this.lease = lease;
        note = ui.flat("", v -> chooseNote());
        note.setSaveEnabled(false);
        note.setSingleLine(true);
        note.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        note.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        note.setTextDirection(View.TEXT_DIRECTION_LTR);
        ui.share(row, note, 2);
        reveal = ui.flat("显示", v -> { if (shown) mask(); else request(Action.SHOW); });
        copy = ui.flat("复制", v -> request(Action.COPY));
        copy.setContentDescription("复制当前账号的邮箱备注到系统剪贴板");
        row.addView(reveal);
        row.addView(copy);
        refresh();
    }

    private EmailNote snapshot() throws IOException {
        return new EmailNote(host.getNoBackupFilesDir(), registry, lease);
    }

    private void refresh() {
        try { present = snapshot().present(); }
        catch (IOException | RuntimeException unavailable) { present = false; }
        mask();
    }

    private void mask() {
        main.removeCallbacks(hide);
        shown = false;
        note.setText(present ? "••••@••••" : "添加邮箱");
        note.setContentDescription(present ? "邮箱已遮挡，管理备注" : "添加邮箱备注");
        reveal.setText("显示");
        reveal.setVisibility(present ? View.VISIBLE : View.GONE);
        copy.setVisibility(present ? View.VISIBLE : View.GONE);
    }

    boolean busy() { return loading || editor != null; }

    void close() {
        epoch++;
        loading = false;
        mask();
        if (draft != null) draft.getText().clear();
        draft = null;
        if (editor != null) {
            editor.setOnDismissListener(null);
            editor.dismiss();
            editor = null;
        }
    }

    private void chooseNote() {
        if (busy() || !host.noteAllowed() || !host.hasWindowFocus()) return;
        if (!present) { request(Action.EDIT); return; }
        mask();
        int id = ++epoch;
        AlertDialog choices = new AlertDialog.Builder(host).setTitle("本机邮箱备注")
                .setItems(new String[]{"编辑备注", "清除备注"}, (d, which) -> {
                    if (epoch != id || editor != d || !host.noteAllowed()) return;
                    close();
                    // The explicit action came from our own focused modal. Focus must
                    // return to this Activity before any asynchronous result is delivered.
                    request(which == 0 ? Action.EDIT : Action.CLEAR, true);
                }).setNegativeButton("取消", null).create();
        editor = choices;
        editor.setOnDismissListener(d -> { if (epoch == id && editor == d) close(); });
        editor.show();
    }

    private void request(Action action) { request(action, false); }

    private void request(Action action, boolean fromOwnDialog) {
        if (busy() || !host.noteAllowed() || (!fromOwnDialog && !host.hasWindowFocus())) return;
        mask();
        int id = ++epoch;
        loading = true;
        new Thread(() -> {
            try {
                EmailNote value = snapshot();
                // Clearing a local note does not access or regenerate its encryption key.
                SecretKey key = action == Action.CLEAR ? null :
                        VaultKey.forNote(lease.entry.id, action == Action.EDIT && !value.present());
                main.post(() -> {
                    if (epoch != id) return;
                    loading = false;
                    if (!host.noteAllowed() || !host.hasWindowFocus()) return;
                    try {
                        if (action == Action.CLEAR) {
                            if (value.present()) confirmClear(id, value);
                            else refresh();
                        } else if (action == Action.EDIT) {
                            if (value.present()) value.deliver(key, text -> edit(id, key, value, text));
                            else edit(id, key, value, "");
                        } else if (action == Action.COPY) {
                            value.deliver(key, this::copy);
                            if (Build.VERSION.SDK_INT < 33) ui.notice("邮箱已复制到系统剪贴板");
                        } else value.deliver(key, text -> {
                            note.setText(text);
                            note.setContentDescription(null);
                            shown = true;
                            reveal.setText("遮挡");
                            main.postDelayed(hide, 15000);
                        });
                    } catch (IOException | GeneralSecurityException | RuntimeException failure) { fail(id); }
                });
            } catch (IOException | GeneralSecurityException | RuntimeException failure) {
                main.post(() -> fail(id));
            }
        }, "paws-local-note").start();
    }

    private void fail(int id) {
        if (epoch != id) return;
        close();
        ui.notice("未完成，请重新检查本地邮箱备注");
    }

    private void copy(String value) {
        ClipData clip = ClipData.newPlainText("OmniPaws", value);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        host.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
    }

    private void confirmClear(int id, EmailNote value) {
        AlertDialog confirm = new AlertDialog.Builder(host)
                .setTitle("清除账号 " + lease.entry.slot + " 的本机邮箱备注？")
                .setMessage("仅移除此空间的邮箱备注。不会删除账号、网站登录、密码或系统剪贴板。")
                .setPositiveButton("清除备注", null).setNegativeButton("取消", null).create();
        editor = confirm;
        confirm.setOnDismissListener(d -> { if (epoch == id && editor == d) close(); });
        confirm.show();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (epoch != id || editor != confirm || !confirm.isShowing() || !host.noteAllowed()) return;
            try {
                value.remove();
                close();
                refresh();
                ui.notice("本机邮箱备注已清除");
            } catch (IOException | RuntimeException failed) { fail(id); }
        });
    }

    private void edit(int id, SecretKey key, EmailNote value, String text) {
        LinearLayout body = ui.box(false, 18);
        draft = ui.field("仅用于本机备注");
        draft.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        draft.setSingleLine();
        draft.setFilterTouchesWhenObscured(true);
        draft.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        draft.setText(text);
        ui.add(body, draft, 0);
        ui.add(body, ui.text("不用于登录。点击复制后，系统和获准的应用可能读到邮箱。", 13, ui.muted, false), 10);
        editor = new AlertDialog.Builder(host).setTitle("账号 " + lease.entry.slot + " · 邮箱备注")
                .setView(body).setPositiveButton("保存", null).setNegativeButton("取消", null).create();
        ui.protect(editor, body);
        editor.setOnDismissListener(d -> { if (id == epoch) close(); });
        editor.show();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (epoch != id || !editor.isShowing() || !host.noteAllowed()) return;
            String next = draft.getText().toString().trim();
            if (!EmailNote.valid(next)) { draft.setError("请输入有效的邮箱备注"); return; }
            try {
                value.save(key, next);
                close();
                refresh();
            } catch (GeneralSecurityException | IOException | RuntimeException failed) { fail(id); }
        });
    }
}
