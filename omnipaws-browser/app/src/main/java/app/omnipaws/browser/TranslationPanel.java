package app.omnipaws.browser;

import android.app.AlertDialog;
import android.os.Build;
import android.text.InputFilter;
import android.view.WindowManager;
import android.widget.*;
import java.util.function.BooleanSupplier;

final class TranslationPanel {
    private int revision;
    private Runnable cancel;
    private AlertDialog dialog;

    void close() {
        if (dialog != null) dialog.dismiss();
        dialog = null;
        reset();
    }

    private void reset() {
        revision++;
        if (cancel != null) cancel.run();
        cancel = null;
    }

    void show(Ui ui, BooleanSupplier current) {
        close();
        LinearLayout body = ui.box(false, 18);
        ui.add(body, ui.text("仅翻译手动输入的文字。先查内置词条，其他内容需要 Android 12 以上的本机中英模型。请勿输入密码。", 13, Ui.MUTED, false), 0);
        EditText input = ui.field("输入文字，例如 Sign in");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        input.setMaxLines(5);
        ui.add(body, input, 12);
        TextView result = ui.text("", 16, Ui.INK, false);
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
                            text.equals(input.getText().toString().trim())) result.setText(answer);
                });
                result.postDelayed(() -> {
                    if (revision == requested && result.getText().toString().equals("正在检查本机模型…")) {
                        reset();
                        result.setText("等待本机模型超时");
                    }
                }, 20000);
            }), i * 8);
        }
        ui.add(body, buttons, 12);
        ui.add(body, result, 16);
        ScrollView scroll = new ScrollView(ui.a);
        scroll.addView(body);
        dialog = new AlertDialog.Builder(ui.a).setTitle("离线翻译").setView(scroll)
                .setPositiveButton("关闭", null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> reset());
        dialog.show();
    }
}
