package app.omnipaws.browser;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

final class Ui {
    final int ink, teal, muted, bg, mint, surface, primary, onPrimary;
    final Activity a;
    Ui(Activity a) {
        this.a = a;
        boolean dark = (a.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES;
        ink = dark ? 0xffedf6f5 : 0xff142d2c;
        teal = dark ? 0xff97e5ce : 0xff14675d;
        muted = dark ? 0xffabc2be : 0xff496460;
        bg = dark ? 0xff101a1b : 0xfff3f7f5;
        mint = dark ? 0xff213e39 : 0xffd9efe7;
        surface = dark ? 0xff192b2c : 0xffffffff;
        primary = teal;
        onPrimary = dark ? 0xff102720 : 0xffffffff;
    }

    int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }
    void secure(LinearLayout root) {
        a.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        a.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        root.setBackgroundColor(bg);
        excludeSensitiveView(root);
        root.setFitsSystemWindows(true);
        a.setContentView(root);
    }

    void protect(android.app.AlertDialog dialog, View body) {
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        excludeSensitiveView(body);
        body.setSaveEnabled(false);
    }

    private static void excludeSensitiveView(View view) {
        view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        // Both callers set FLAG_SECURE before attaching the view. Android 10
        // supports that window-level content capture opt-out, but the public
        // per-view content capture setter and constant were added in API 30.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            view.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        }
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
        return style(new Button(a), title, primary, action);
    }

    private Button style(Button b, String title, boolean primary, View.OnClickListener action) {
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setPadding(dp(7), dp(4), dp(7), dp(4));
        b.setTextColor(primary ? onPrimary : teal);
        b.setBackground(shape(primary ? this.primary : mint, 11));
        b.setFilterTouchesWhenObscured(true);
        b.setOnClickListener(action);
        return b;
    }

    Button flat(String label, View.OnClickListener action) {
        return flat(new Button(a), label, action);
    }

    Button flat(Button b, String label, View.OnClickListener action) {
        style(b, label, false, action);
        b.setMinWidth(dp(48));
        b.setMinimumWidth(dp(48));
        b.setPadding(dp(5), dp(4), dp(5), dp(4));
        b.setTextSize(14);
        b.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf((teal & 0xffffff) | 0x38000000),
                null, shape(0xffffffff, 10)));
        return b;
    }

    EditText field(String hint) {
        EditText e = new EditText(a);
        e.setHint(hint);
        e.setTextColor(ink);
        e.setTextSize(16);
        e.setHintTextColor(muted);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(shape(surface, 14));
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
