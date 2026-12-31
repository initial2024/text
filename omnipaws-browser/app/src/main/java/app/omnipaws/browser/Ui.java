package app.omnipaws.browser;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

final class Ui {
    static final int INK = 0xff142d2c, TEAL = 0xff14675d, MUTED = 0xff496460,
            BG = 0xfff3f7f5, MINT = 0xffd9efe7, WHITE = 0xffffffff;
    final Activity a;
    Ui(Activity a) { this.a = a; }

    int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
    void secure(LinearLayout root) {
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        a.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root.setBackgroundColor(BG);
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if (android.os.Build.VERSION.SDK_INT >= 29)
            root.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        root.setFitsSystemWindows(true);
        a.setContentView(root);
    }

    LinearLayout box(boolean row, int padding) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if (row) l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(padding), dp(padding), dp(padding), dp(padding));
        return l;
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    TextView text(String value, int size, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1);
        return t;
    }

    Button button(String title, boolean primary, View.OnClickListener action) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setPadding(dp(7), dp(4), dp(7), dp(4));
        b.setTextColor(primary ? WHITE : TEAL);
        b.setBackground(shape(primary ? TEAL : MINT, 14));
        b.setOnClickListener(action);
        return b;
    }

    EditText field(String hint) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setTextColor(INK);
        e.setTextSize(16);
        e.setHintTextColor(MUTED);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(shape(WHITE, 14));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setSaveEnabled(false);
        e.setMinHeight(dp(48));
        return e;
    }

    void add(LinearLayout box, View v, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        box.addView(v, p);
    }

    void share(LinearLayout row, View v, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
        p.setMarginStart(dp(gap));
        row.addView(v, p);
    }

    void notice(String s) { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); }
}
