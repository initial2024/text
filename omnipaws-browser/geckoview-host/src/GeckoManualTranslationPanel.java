package app.omnipaws.browser;

import android.app.AlertDialog;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.textclassifier.TextClassifier;
import android.widget.*;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Native manual input only; no web text, credentials, clipboard reads, persistence or model downloads. */
final class GeckoManualTranslationPanel {
    private static final long DEADLINE_MS = 20_000L;
    private final Ui ui;
    final AlertDialog dialog;
    final ScrollView body;
    private final EditText input;
    private final TextView result;
    private final CheckBox system;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final GeckoTranslationRequests requests;
    private final BiPredicate<AlertDialog, Runnable> displayOwned;
    private Runnable deadline;

    GeckoManualTranslationPanel(Ui ui, Predicate<AlertDialog> owner,
                                BiPredicate<AlertDialog, Runnable> displayOwned) {
        this.ui = ui;
        this.displayOwned = displayOwned;
        LinearLayout box = ui.box(false, 18);
        ui.add(box, ui.text("仅翻译手动输入的文字，先查内置词条。不读取网页，不保存原文或结果，不请求下载模型。不要输入密码、验证码或私密内容。", 14, ui.muted, false), 0);
        input = ui.field("输入文字，例如 Sign in");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        input.setMaxLines(5);
        input.setTextClassifier(TextClassifier.NO_OP);
        input.setFilterTouchesWhenObscured(true);
        input.setSaveEnabled(false);
        input.setSaveFromParentEnabled(false);
        ui.add(box, input, 10);
        system = new CheckBox(ui.a);
        system.setText("词条未命中时，允许使用 Android 系统翻译服务");
        system.setTextColor(ui.ink);
        system.setChecked(false);
        system.setSaveEnabled(false);
        system.setSaveFromParentEnabled(false);
        system.setFilterTouchesWhenObscured(true);
        system.setEnabled(Build.VERSION.SDK_INT >= 31);
        ui.add(box, system, 6);
        ui.add(box, ui.text("勾选并点击翻译后，原文可能交给系统翻译服务报告已安装的本机模型。未验收设备模型，也未验证系统服务的网络行为。关闭会取消本次请求，不能撤回已提交的文字。", 13, ui.muted, false), 2);

        result = ui.text("", 16, ui.ink, false);
        result.setSaveEnabled(false);
        result.setSaveFromParentEnabled(false);
        result.setTextIsSelectable(false);
        LinearLayout buttons = ui.box(true, 0);
        ui.share(buttons, ui.button("英语 → 中文", true, v -> translate(true)), 0);
        ui.share(buttons, ui.button("中文 → 英语", false, v -> translate(false)), 8);
        ui.add(box, buttons, 12);
        ui.add(box, result, 16);
        body = new ScrollView(ui.a);
        body.setSaveEnabled(false);
        body.setSaveFromParentEnabled(false);
        body.addView(box);
        dialog = new AlertDialog.Builder(ui.a).setTitle("手动翻译").setView(body)
                .setPositiveButton("关闭", null).create();

        requests = new GeckoTranslationRequests(() -> owner.test(dialog));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) { changed(); }
        });
        system.setOnCheckedChangeListener((button, checked) -> changed());
        // Host owns show/dismiss and protects the same window. Do not install a second dismiss listener.
    }

    private void removeDeadline() {
        if (deadline != null) main.removeCallbacks(deadline);
        deadline = null;
    }

    private void changed() {
        removeDeadline();
        requests.invalidate();
        result.setText("");
    }

    private boolean display(String value) {
        return requests.owned() && displayOwned.test(dialog, () -> result.setText(value));
    }

    private void complete(GeckoTranslationRequests.Request request, String value) {
        if (!requests.pending(request)) return; // late result must not cancel a successor's deadline
        removeDeadline();
        if (requests.take(request)) display(value);
    }

    private void translate(boolean toChinese) {
        changed();
        if (!requests.owned()) return;
        String text = input.getText().toString().trim();
        if (text.isEmpty()) { display("请输入要翻译的文字"); return; }
        String local = LocalTools.lookup(text, toChinese);
        if (local != null) { display("内置词条 · " + local); return; }
        if (Build.VERSION.SDK_INT < 31) { display("此系统仅支持内置词条"); return; }
        if (!system.isChecked()) { display("内置词条未命中；如愿意使用系统服务，请先勾选上方选项"); return; }
        GeckoTranslationRequests.Request request = requests.begin();
        if (request == null) return;
        if (!display("正在检查本机模型…") || !requests.live(request)) {
            requests.invalidate();
            return;
        }

        deadline = () -> complete(request, "等待本机模型超时");
        main.postDelayed(deadline, DEADLINE_MS);
        try {
            // Existing API31+ adapter uses main executor for completion, requires STATE_ON_DEVICE
            // in requested language pair, never requests a download, and returns a cancellation handle.
            Runnable cancel = DeviceTranslation.start(ui.a, text, toChinese, answer -> complete(request, answer));
            requests.attach(request, cancel);
        } catch (RuntimeException | LinkageError unavailable) {
            complete(request, "系统翻译服务不可用");
        }
    }

    // Host first revokes toolEpoch and detaches our reference, then clears all text and cancels.
    void close() {
        requests.close();
        removeDeadline();
        input.getText().clear();
        result.setText("");
        system.setChecked(false);
    }
}
