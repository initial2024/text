package app.omnipaws.browser;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Rational;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.io.IOException;

/**
 * An OS-owned picture-in-picture return card, not a WebView window. No account,
 * page, URL, input, file, location, network status or credential is rendered.
 * It owns no browser session and never extends sensitive foreground authority.
 */
public final class ReturnCardActivity extends Activity {
    private static final String SLOT = "slot", TICKET = "ticket";
    private final Handler timer = new Handler(Looper.getMainLooper());
    private final Runnable expiry = this::checkPinned;
    private final Runnable transition = this::settleTransition;
    private Spaces registry;
    private Spaces.Lease lease;
    private Ui ui;
    private LinearLayout controls;
    private boolean resumed, requested;

    static boolean supported(Context context) {
        try { return context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE); }
        catch (RuntimeException unavailable) { return false; }
    }

    static boolean unlocked(Context context) {
        try {
            KeyguardManager lock = context.getSystemService(KeyguardManager.class);
            PowerManager power = context.getSystemService(PowerManager.class);
            return lock != null && power != null && !lock.isKeyguardLocked() &&
                    !lock.isDeviceLocked() && power.isInteractive();
        } catch (RuntimeException unavailable) { return false; }
    }

    static Intent open(Context context, Spaces.Lease lease) {
        return new Intent(context, ReturnCardActivity.class)
                .putExtra(SLOT, lease.entry.slot).putExtra(TICKET, lease.ticket);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        registry = ((PawsApp)getApplication()).registry();
        try {
            int slot = getIntent().getIntExtra(SLOT, 0);
            String ticket = getIntent().getStringExtra(TICKET);
            if (slot > 0 && slot <= Spaces.LIMIT && ticket != null && ticket.matches("[a-f0-9]{32}")) {
                Spaces.Lease found = registry.active(slot);
                if (found != null && found.ticket.equals(ticket)) lease = found;
            }
        } catch (IOException | RuntimeException rejected) { lease = null; }
        if (!current() || !unlocked(this) || !supported(this) || isInPictureInPictureMode()) {
            finish(); return;
        }
        ui = new Ui(this);
        LinearLayout root = ui.box(false, 10);
        root.setGravity(Gravity.CENTER);
        ui.secure(root);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.paw);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(icon, ui.dp(44), ui.dp(44));
        android.widget.TextView title = ui.text("OmniPaws 快捷返回卡", 16, ui.teal, true);
        title.setGravity(Gravity.CENTER);
        ui.add(root, title, 4);
        controls = ui.box(false, 10);
        ui.add(controls, ui.text("由 Android 系统托管的跨应用卡片。不会显示网页、账号或输入内容；使用系统放大按钮后可返回浏览。不是实时网页悬浮窗。", 14, ui.muted, false), 0);
        ui.add(controls, ui.button("进入系统快捷返回卡", true, v -> enter()), 10);
        ui.add(controls, ui.button("返回浏览", false, v -> {
            // Finish never activates or recreates a space. The prior browser
            // must independently validate the existing lease on resume.
            finish();
        }), 7);
        ui.add(root, controls, 6);
        updateCard(false);
    }

    private boolean current() {
        return !isFinishing() && registry != null && lease != null && registry.current(lease);
    }

    private void enter() {
        if (!ReturnCardPolicy.mayEnter(supported(this), resumed, hasWindowFocus(), current(),
                unlocked(this), requested) || isInPictureInPictureMode()) {
            if (ui != null) ui.notice("此卡片当前不可进入系统小窗");
            return;
        }
        requested = true;
        try {
            PictureInPictureParams.Builder params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setAutoEnterEnabled(false);
            // Hide full-screen controls before the OS transition; only generic
            // card text and an icon remain visible even during animation.
            updateCard(true);
            if (enterPictureInPictureMode(params.build())) {
                timer.removeCallbacks(transition);
                timer.postDelayed(transition, 2000);
                return;
            }
        } catch (RuntimeException notAvailable) { /* OS/user setting rejected. */ }
        requested = false;
        updateCard(false);
        ui.notice("系统未允许进入画中画，可返回普通浏览");
    }

    private void settleTransition() {
        if (!isInPictureInPictureMode()) {
            requested = false;
            if (current() && unlocked(this)) updateCard(false); else finish();
        }
    }

    private void updateCard(boolean inMode) {
        if (controls != null) controls.setVisibility(inMode ? View.GONE : View.VISIBLE);
    }

    private void checkPinned() {
        timer.removeCallbacks(expiry);
        if (!ReturnCardPolicy.mayStay(isInPictureInPictureMode(), requested, current(), unlocked(this))) {
            if (isInPictureInPictureMode() || !current() || !unlocked(this)) finish();
            return;
        }
        // Exactly one lightweight callback while the system card is visible;
        // not a service, no renderer or network work. Never restart an old lease.
        timer.postDelayed(expiry, 2000);
    }

    @Override protected void onStart() {
        super.onStart();
        if (!current() || !unlocked(this)) { finish(); return; }
        if (isInPictureInPictureMode()) checkPinned();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!current() || !unlocked(this)) { finish(); return; }
        updateCard(isInPictureInPictureMode() || requested);
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override public void onPictureInPictureModeChanged(boolean inMode, Configuration config) {
        super.onPictureInPictureModeChanged(inMode, config);
        timer.removeCallbacks(expiry);
        timer.removeCallbacks(transition);
        if (inMode) {
            updateCard(true);
            checkPinned();
        } else {
            requested = false;
            if (!current() || !unlocked(this)) { finish(); return; }
            updateCard(false);
        }
    }

    @Override protected void onStop() {
        timer.removeCallbacks(expiry);
        timer.removeCallbacks(transition);
        if (!isInPictureInPictureMode()) requested = false;
        if (!current() || !unlocked(this)) finish();
        super.onStop();
    }

    @Override protected void onDestroy() {
        timer.removeCallbacks(expiry);
        timer.removeCallbacks(transition);
        lease = null;
        super.onDestroy();
    }
}
