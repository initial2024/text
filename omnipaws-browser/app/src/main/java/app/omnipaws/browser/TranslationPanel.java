package app.omnipaws.browser;

import android.app.AlertDialog;
import android.os.Build;
import android.text.InputFilter;
import android.widget.*;
import java.util.function.BooleanSupplier;

final class TranslationPanel {
    private int revision;
    private Runnable cancel;
    private AlertDialog dialog;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable timeout;
    private EditText source;
    private TextView output;

    boolean busy() { return dialog != null && dialog.isShowing(); }

    void close() {
        reset();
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

    private void reset() {
        revision++;
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
        if (cancel != null) cancel.run();
        cancel = null;
    }

    void show(Ui ui, BooleanSupplier current, String initial, String origin) {
        close();
        LinearLayout body = ui.box(false, 18);
        if (!origin.isEmpty()) ui.add(body, ui.text("选文来自 " + origin + "。请核对原文。", 15, ui.teal, true), 0);
        ui.add(body, ui.text("选择翻译方向后先查内置词条，其他文字交给 Android 12 以上的本机中英模型。请勿提交密码或私密内容。", 13, ui.muted, false), 8);
        EditText input = ui.field("输入文字，例如 Sign in");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        input.setMaxLines(5);
        input.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        source = input;
        input.setText(initial);
        ui.add(body, input, 12);
        TextView result = ui.text("", 16, ui.ink, false);
        output = result;
        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(android.text.Editable text) { reset(); result.setText(""); }
        });
        LinearLayout buttons = ui.box(true, 0);
        for (int i = 0; i < 2; i++) {
            final boolean toChinese = i == 0;
            ui.share(buttons, ui.button(toChinese ? "英语 → 中文" : "中文 → 英语", toChinese, v -> {
                reset();
                final int requested = revision;
                String text = input.getText().toString().trim();
                if (text.isEmpty() || !current.getAsBoolean()) { result.setText("请在当前空间输入文字"); return; }
                String local = LocalTools.lookup(text, toChinese);
                if (local != null) { result.setText("内置词条 · " + local); return; }
                if (Build.VERSION.SDK_INT < 31) { result.setText("此系统仅支持内置词条"); return; }
                result.setText("正在检查本机模型…");
                cancel = DeviceTranslation.start(ui.a, text, toChinese, answer -> {
                    if (requested == revision && current.getAsBoolean() &&
                            text.equals(input.getText().toString().trim())) {
                        reset();
                        result.setText(answer);
                    }
                });
                timeout = () -> {
                    if (revision == requested && result.getText().toString().equals("正在检查本机模型…")) {
                        reset();
                        result.setText("等待本机模型超时");
                    }
                };
                main.postDelayed(timeout, 20000);
            }), i * 8);
        }
        ui.add(body, buttons, 12);
        ui.add(body, result, 16);
        ScrollView scroll = new ScrollView(ui.a);
        scroll.addView(body);
        dialog = new AlertDialog.Builder(ui.a).setTitle("离线翻译").setView(scroll)
                .setPositiveButton("关闭", null).create();
        ui.protect(dialog, scroll);
        AlertDialog opened = dialog;
        dialog.setOnDismissListener(d -> { if (dialog == opened) close(); });
        dialog.show();
    }
}
