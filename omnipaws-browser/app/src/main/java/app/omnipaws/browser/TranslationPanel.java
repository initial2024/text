package app.omnipaws.browser;

import android.app.AlertDialog;
import android.os.Build;
import android.text.InputFilter;
import android.widget.*;
import java.util.function.BooleanSupplier;

final class TranslationPanel {
    private WebTranslationDispatch session;
    private AlertDialog dialog;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable timeout;
    private EditText source;
    private TextView output;

    boolean busy() { return dialog != null && dialog.isShowing(); }

    void close() {
        if (session != null) session.close();
        session = null;
        unschedule();
        if (source != null) source.getText().clear();
        if (output != null) output.setText("");
        source = null;
        output = null;
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
            dialog = null;
        }
    }

    private void unschedule() {
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
    }

    void show(Ui ui, BooleanSupplier current, BooleanSupplier networkAllowed, String initial, String origin) {
        close();
        final WebTranslationDispatch flow = new WebTranslationDispatch();
        session = flow;
        BooleanSupplier owner = () -> session == flow && busy() && current.getAsBoolean();
        LinearLayout body = ui.box(false, 18);
        if (!origin.isEmpty()) ui.add(body, ui.text("选文来自 " + origin + "。请核对原文。", 15, ui.teal, true), 0);
        ui.add(body, ui.text("内置词条直接在本应用翻译。其他文字默认不会交给系统。请勿输入密码、验证码或私密内容。", 13, ui.muted, false), 8);
        EditText input = ui.field("输入文字，例如 Sign in");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        input.setMaxLines(5);
        input.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        source = input;
        input.setText(initial);
        ui.add(body, input, 12);
        CheckBox consent = new CheckBox(ui.a);
        consent.setText("词条未命中时，允许将本次对话框中的原文交给系统翻译");
        consent.setTextColor(ui.ink);
        consent.setChecked(false);
        consent.setSaveEnabled(false);
        consent.setSaveFromParentEnabled(false);
        consent.setFilterTouchesWhenObscured(true);
        consent.setEnabled(Build.VERSION.SDK_INT >= 31 && networkAllowed.getAsBoolean());
        ui.add(body, consent, 8);
        ui.add(body, ui.text("仅在勾选并点击翻译后请求系统报告已安装的模型。不下载模型；系统服务是否联网尚未验证。取消不能撤回已交给系统的文字。", 13, ui.muted, false), 3);
        TextView result = ui.text("", 16, ui.ink, false);
        output = result;
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable text) { flow.invalidate(); unschedule(); result.setText(""); }
        });
        consent.setOnCheckedChangeListener((v, checked) -> { flow.invalidate(); unschedule(); result.setText(""); });
        LinearLayout buttons = ui.box(true, 0);
        for (int i = 0; i < 2; i++) {
            final boolean toChinese = i == 0;
            ui.share(buttons, ui.button(toChinese ? "英语 → 中文" : "中文 → 英语", toChinese, v -> {
                unschedule();
                long id = flow.submit(input.getText().toString(), toChinese, Build.VERSION.SDK_INT >= 31,
                        owner, networkAllowed, consent::isChecked,
                        (text, direction, allowed, answer) -> {
                            // Check again at the platform adapter boundary, not only in the dispatcher.
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                                answer.accept("此系统仅支持内置词条");
                                return null;
                            }
                            return DeviceTranslation.start(ui.a, text, direction, allowed, answer);
                        },
                        value -> { unschedule(); result.setText(value); });
                if (flow.pending(id)) {
                    timeout = () -> flow.timeout(id, () -> owner.getAsBoolean() && networkAllowed.getAsBoolean()
                            && consent.isChecked(), result::setText);
                    main.postDelayed(timeout, 20000);
                }
            }), i * 8);
        }
        ui.add(body, buttons, 12);
        ui.add(body, result, 16);
        ScrollView scroll = new ScrollView(ui.a);
        scroll.addView(body);
        dialog = new AlertDialog.Builder(ui.a).setTitle("翻译").setView(scroll)
                .setPositiveButton("关闭", null).create();
        ui.protect(dialog, scroll);
        AlertDialog opened = dialog;
        dialog.setOnDismissListener(d -> { if (dialog == opened) close(); });
        dialog.show();
    }
}
