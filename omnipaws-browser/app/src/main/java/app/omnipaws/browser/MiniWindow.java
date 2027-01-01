package app.omnipaws.browser;

import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.function.BooleanSupplier;

/** A movable viewport inside the current activity. No new window, renderer or page. */
final class MiniWindow {
    private final Ui ui;
    private final FrameLayout content;
    private final WebView web;
    private final BooleanSupplier allowed;
    private final LinearLayout bar;
    private final Button less, more, fold;
    private final int target, header;
    private boolean shown, folded;
    private int left, top, step = 1, corner;

    MiniWindow(Ui ui, FrameLayout content, WebView web, BooleanSupplier allowed) {
        this.ui = ui;
        this.content = content;
        this.web = web;
        this.allowed = allowed;
        bar = ui.box(true, 0);
        bar.setBackground(ui.shape(ui.mint, 10));
        bar.setVisibility(View.GONE);
        Button drag = ui.flat(new Drag(), "移", v -> {
            if (!shown || !allowed.getAsBoolean()) return;
            corner = (corner + 1) % 4;
            position(corner == 0 || corner == 3 ? 0 : content.getWidth(),
                     corner < 2 ? 0 : content.getHeight());
        });
        drag.setSingleLine();
        drag.setContentDescription("拖动小窗，点按切换停靠角落");
        ui.share(bar, drag, 0);
        less = control("−", "缩小小窗", () -> resize(-1));
        more = control("+", "放大小窗", () -> resize(1));
        fold = control("收", "收起网页，保留小窗工具栏", () -> {
            folded = !folded;
            updateControls();
            if (folded && web.hasFocus()) {
                ui.a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(web.getWindowToken(), 0);
                web.clearFocus();
            }
            position(left, top);
        });
        control("全", "恢复普通浏览", this::restore);
        target = ui.dp(48);
        header = Math.max(target, drag.getLineHeight() + ui.dp(16));
        content.addView(bar);
        content.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (shown && (r-l != or-ol || b-t != ob-ot)) position(left, top);
        });
    }

    private Button control(String text, String description, Runnable click) {
        Button button = ui.flat(text, v -> {
            if (shown && allowed.getAsBoolean()) click.run();
        });
        button.setSingleLine();
        button.setContentDescription(description);
        ui.share(bar, button, 0);
        return button;
    }

    boolean folded() { return folded; }

    void toggle() {
        if (!allowed.getAsBoolean()) { ui.notice("请先打开网页并结束其他操作"); return; }
        if (shown) { restore(); return; }
        shown = true;
        corner = 0;
        updateControls();
        position(ui.dp(8), ui.dp(8));
        if (shown) ui.notice("拖动「移」调整位置，点「全」恢复普通浏览");
        else ui.notice("可用区域过小，请收起键盘或扩大窗口");
    }

    void restore() {
        if (!shown) return;
        shown = folded = false;
        bar.setVisibility(View.GONE);
        if (web.getParent() == content) {
            web.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
            web.setVisibility(View.VISIBLE);
        }
    }

    private void resize(int delta) {
        step = Math.max(0, Math.min(MiniBounds.MAX_STEP, step + delta));
        updateControls();
        position(left, top);
    }

    private void updateControls() {
        less.setVisibility(folded ? View.GONE : View.VISIBLE);
        more.setVisibility(folded ? View.GONE : View.VISIBLE);
        less.setEnabled(step > 0);
        more.setEnabled(step < MiniBounds.MAX_STEP);
        fold.setText(folded ? "展" : "收");
        fold.setContentDescription(folded ? "展开当前网页" : "收起网页，保留小窗工具栏");
    }

    private FrameLayout.LayoutParams box(int width, int height, int y) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.START);
        p.setMarginStart(content.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                ? content.getWidth() - left - width : left);
        p.topMargin = y;
        return p;
    }

    private void position(int x, int y) {
        MiniBounds m = MiniBounds.fit(content.getWidth(), content.getHeight(), target, header,
                step, x, y, folded);
        if (m == null || web.getParent() != content) { restore(); return; }
        left = m.left;
        top = m.top;
        bar.setLayoutParams(box(m.width, header, top));
        bar.setVisibility(View.VISIBLE);
        if (!folded) web.setLayoutParams(box(m.width, m.pageHeight, top + header));
        web.setVisibility(folded ? View.INVISIBLE : View.VISIBLE);
    }

    private final class Drag extends Button {
        Drag() { super(ui.a); }
        @Override public boolean performClick() {
            if (!shown || !allowed.getAsBoolean()) return false;
            return super.performClick();
        }
        private final int slop = ViewConfiguration.get(ui.a).getScaledTouchSlop();
        private float x, y;
        private int startLeft, startTop;
        private boolean tracking, moved;

        @Override public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                tracking = shown && allowed.getAsBoolean();
                moved = false;
                startLeft = left;
                startTop = top;
                x = event.getRawX();
                y = event.getRawY();
                setPressed(tracking);
            } else if (event.getPointerCount() != 1 || action == MotionEvent.ACTION_CANCEL || !shown) {
                tracking = false;
                setPressed(false);
            } else if (tracking && action == MotionEvent.ACTION_MOVE) {
                // Layout-only drags must not read the registry file on every frame.
                int dx = Math.round(event.getRawX() - x), dy = Math.round(event.getRawY() - y);
                if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                if (moved) position(startLeft + dx, startTop + dy);
            } else if (tracking && action == MotionEvent.ACTION_UP) {
                tracking = false;
                setPressed(false);
                if (!moved) performClick();
            }
            return true;
        }
    }
}
