package app.omnipaws.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.*;
import android.widget.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;

public abstract class BrowserActivity extends Activity {
    static final String TICKET = "app.omnipaws.browser.LAUNCH";
    public static final class Space1 extends BrowserActivity { @Override int slot() { return 1; } }
    public static final class Space2 extends BrowserActivity { @Override int slot() { return 2; } }
    public static final class Space3 extends BrowserActivity { @Override int slot() { return 3; } }
    public static final class Space4 extends BrowserActivity { @Override int slot() { return 4; } }
    public static final class Space5 extends BrowserActivity { @Override int slot() { return 5; } }
    public static final class Space6 extends BrowserActivity { @Override int slot() { return 6; } }
    public static final class Space7 extends BrowserActivity { @Override int slot() { return 7; } }
    public static final class Space8 extends BrowserActivity { @Override int slot() { return 8; } }
    abstract int slot();

    static Class<? extends BrowserActivity> type(int slot) {
        switch (slot) {
            case 1: return Space1.class;
            case 2: return Space2.class;
            case 3: return Space3.class;
            case 4: return Space4.class;
            case 5: return Space5.class;
            case 6: return Space6.class;
            case 7: return Space7.class;
            case 8: return Space8.class;
            default: throw new IllegalArgumentException("unknown process");
        }
    }

    private PawsApp app;
    private Spaces.Lease lease;
    private PageGate gate;
    private Ui ui;
    private WebView web;
    private EditText address;
    private TextView identity;
    private ProgressBar progress;
    private LinearLayout intro;
    private Button pause;
    private SharedPreferences prefs;
    private DocumentFlow documents;
    private SitePanel sites;
    private final TranslationPanel translation = new TranslationPanel();
    private volatile boolean blocked, ended;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (PawsApp)getApplication();
        ui = new Ui(this);
        try {
            lease = app.accept(slot(), getIntent().getStringExtra(TICKET));
            if (!owner()) { refuse(); return; }
            gate = new PageGate(state == null ? 100 : state.getInt("sequence", 100));
            documents = new DocumentFlow(this, ui, gate);
            sites = new SitePanel(this, ui, gate, lease.entry.id);
            prefs = getSharedPreferences("network_" + lease.entry.id, MODE_PRIVATE);
            blocked = prefs.getBoolean("pause", false);
            createView();
            configure();
        } catch (IOException | RuntimeException unavailable) {
            refuse();
        }
    }

    private void refuse() {
        ui.notice("此空间或系统 WebView 不可用，已停止打开");
        finish();
    }

    boolean owner() { return !ended && lease != null && app.registry().current(lease); }
    String page() { return web == null ? null : web.getUrl(); }
    boolean canTransfer() { return !blocked && !isFinishing() && owner(); }

    private void createView() {
        LinearLayout root = ui.box(false, 0);
        ui.secure(root);
        LinearLayout header = ui.box(true, 8);
        identity = ui.text("", 14, Ui.INK, true);
        identity.setSingleLine(true);
        identity.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ui.share(header, identity, 6);
        pause = ui.button("", false, v -> confirmPause());
        header.addView(ui.button("权限", false, v -> sites.manage()));
        header.addView(pause);
        ui.add(root, header, 0);
        LinearLayout bar = ui.box(true, 6);
        address = ui.field("输入 HTTPS 网址");
        address.setInputType(address.getInputType() | InputType.TYPE_TEXT_VARIATION_URI);
        address.setSingleLine();
        address.setSelectAllOnFocus(true);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        address.setOnEditorActionListener((v, action, key) -> {
            if (action == EditorInfo.IME_ACTION_GO || (key != null && key.getAction() == KeyEvent.ACTION_DOWN &&
                    key.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { go(); return true; }
            return false;
        });
        ui.share(bar, address, 0);
        Button go = ui.button("前往", true, v -> go());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ui.dp(62), -2);
        p.setMarginStart(ui.dp(6));
        bar.addView(go, p);
        ui.add(root, bar, 0);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        root.addView(progress, -1, ui.dp(3));
        FrameLayout content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        web = new WebView(this) {
            @Override public android.view.inputmethod.InputConnection onCreateInputConnection(EditorInfo info) {
                android.view.inputmethod.InputConnection connection = super.onCreateInputConnection(info);
                info.imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
                return connection;
            }
        };
        web.setSaveEnabled(false);
        content.addView(web, -1, -1);
        intro = ui.box(false, 25);
        intro.setBackgroundColor(Ui.BG);
        intro.setGravity(Gravity.CENTER);
        ImageView paw = new ImageView(this);
        paw.setImageResource(R.drawable.paw);
        intro.addView(paw, ui.dp(64), ui.dp(64));
        ui.add(intro, centered("开始浏览", 24, true), 18);
        ui.add(intro, centered("输入网址并手动登录。切换空间会关闭当前页面，保留网站写入的持久数据。", 15, false), 10);
        ui.add(intro, ui.button("输入网址", true, v -> {
            address.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(address, InputMethodManager.SHOW_IMPLICIT);
        }), 18);
        content.addView(intro, -1, -1);
        LinearLayout controls = ui.box(true, 6);
        ui.share(controls, ui.button("后退", false, v -> back()), 0);
        ui.share(controls, ui.button("刷新", false, v -> {
            if (canTransfer() && WebPolicy.origin(page()) != null) { invalidatePage(); web.reload(); }
        }), 4);
        ui.share(controls, ui.button("翻译", false, v -> translation.show(ui, this::owner)), 4);
        ui.share(controls, ui.button("时区", false, v -> ClockPanel.show(ui, lease.entry.id)), 4);
        ui.share(controls, ui.button("切换", true, v -> leave()), 4);
        ui.add(root, controls, 0);
    }

    private TextView centered(String text, int size, boolean bold) {
        TextView v = ui.text(text, size, bold ? Ui.INK : Ui.MUTED, bold);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private void configure() {
        WebSettings settings = web.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSafeBrowsingEnabled(true);
        settings.setSavePassword(false);
        settings.setSaveFormData(false);
        settings.setGeolocationEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(true); // onCreateWindow denies popups
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((url, ua, disposition, mime, length) -> documents.download(url, length));
        ServiceWorkerController controller = ServiceWorkerController.getInstance();
        ServiceWorkerWebSettings worker = controller.getServiceWorkerWebSettings();
        worker.setAllowContentAccess(false);
        worker.setAllowFileAccess(false);
        applyPause(blocked);
    }

    private void applyPause(boolean value) {
        blocked = true;
        invalidatePage();
        web.stopLoading();
        ServiceWorkerController.getInstance().getServiceWorkerWebSettings().setBlockNetworkLoads(value);
        web.getSettings().setBlockNetworkLoads(value);
        blocked = value;
        identity.setText((value ? "已暂停  ·  " : "空间 " + slot() + "  ·  ") + lease.entry.name);
        pause.setText(value ? "允许新请求" : "暂停新请求");
    }

    private void confirmPause() {
        boolean next = !blocked;
        new AlertDialog.Builder(this).setTitle(next ? "暂停本空间的新请求？" : "允许本空间的新请求？")
                .setMessage("只设置当前空间的 WebView 与 Service Worker，取消本应用中的当前文件操作。不会改变系统网络或其他应用。不能保证终止已有连接，也不提供代理。恢复后请手动刷新。")
                .setNegativeButton("取消", null).setPositiveButton("确认", (d, i) -> {
                    if (!owner()) { finish(); return; }
                    try {
                        if (!prefs.edit().putBoolean("pause", next).commit()) throw new IOException();
                        applyPause(next);
                        if (sites.sensitive()) leave();
                    } catch (IOException | RuntimeException problem) { refuse(); }
                }).show();
    }

    private void go() {
        if (!owner()) { finish(); return; }
        if (blocked) { ui.notice("请先允许新请求"); return; }
        String target = WebPolicy.address(address.getText().toString());
        if (target == null) { address.setError("请输入有效的 HTTPS 网址"); return; }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(), 0);
        address.clearFocus();
        intro.setVisibility(View.GONE);
        invalidatePage();
        web.requestFocus();
        web.loadUrl(target);
    }

    private void invalidatePage() {
        gate.invalidate();
        documents.cancel();
        if (sites != null) sites.cancel();
        translation.close();
    }

    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
            return blocked || !owner() || WebPolicy.origin(req.getUrl().toString()) == null;
        }
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest req) {
            if (!blocked && !ended) return null;
            return new WebResourceResponse("text/plain", "UTF-8", 403, "Paused",
                    Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }
        @Override public void onPageStarted(WebView v, String url, Bitmap icon) {
            if (ended) return;
            // WebView has no resource-specific revocation hook for an active media track.
            if (sites.sensitive()) { ui.notice("敏感授权页已结束，请重新进入空间"); leave(); return; }
            invalidatePage();
            if (blocked || !owner() || WebPolicy.origin(url) == null) { v.stopLoading(); return; }
            address.clearFocus();
            address.setText(url);
        }
        @Override public void onPageCommitVisible(WebView v, String url) {
            if (!ended && !blocked && url != null && url.equals(v.getUrl()) && owner()) {
                gate.visible(url);
                if (!address.hasFocus()) address.setText(url);
            }
        }
        @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
            if (ended || url == null || !url.equals(v.getUrl())) return;
            if (gate.history(url)) {
                documents.cancel();
                sites.cancel();
                translation.close();
                if (sites.sensitive()) { leave(); return; }
            }
            if (!address.hasFocus() && WebPolicy.origin(url) != null) address.setText(url);
        }
        @Override public void onReceivedSslError(WebView v, SslErrorHandler handler, SslError error) {
            handler.cancel();
            if (!ended) { invalidatePage(); ui.notice("无法验证安全连接"); }
        }
        @Override public void onReceivedHttpAuthRequest(WebView v, HttpAuthHandler handler, String host, String realm) {
            handler.cancel();
        }
        @Override public void onFormResubmission(WebView v, android.os.Message no, android.os.Message yes) {
            no.sendToTarget();
        }
        @Override public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError error) {
            if (req.isForMainFrame() && !ended) { invalidatePage(); ui.notice("网页加载失败，请检查网络或地址"); }
        }
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
            if (v == web) {
                ended = true;
                invalidatePage();
                releaseView(false);
                ui.notice("网页进程已结束，请重新打开空间");
                finish();
            }
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override public void onProgressChanged(WebView view, int percent) {
            progress.setProgress(percent == 100 ? 0 : percent);
        }
        @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean gesture, android.os.Message msg) {
            return false;
        }
        @Override public void onPermissionRequest(PermissionRequest request) { sites.media(request); }
        @Override public void onPermissionRequestCanceled(PermissionRequest request) { sites.withdrawn(request); }
        @Override public void onGeolocationPermissionsHidePrompt() { sites.withdrawn(sites); }
        @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            sites.location(origin, callback);
        }
        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> callback, FileChooserParams params) {
            documents.upload(callback, params);
            return true;
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (documents != null) documents.result(code, result, data);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (gate != null) out.putInt("sequence", gate.sequence());
    }

    @Override protected void onResume() {
        super.onResume();
        if (web == null || !owner()) { finish(); return; }
        sites.resume();
        web.onResume();
    }

    @Override protected void onPause() {
        if (sites != null) {
            sites.pause();
            if (sites.sensitive()) leave();
        }
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override protected void onStop() {
        if (web != null) CookieManager.getInstance().flush();
        super.onStop();
    }

    private void back() {
        if (canTransfer() && web.canGoBack()) { invalidatePage(); web.goBack(); }
        else leave();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { back(); }

    private void leave() {
        if (ended || web == null) { finish(); return; }
        ended = true;
        invalidatePage();
        web.stopLoading();
        finish();
    }

    private void releaseView(boolean alive) {
        if (web == null) return;
        WebView old = web;
        web = null;
        if (old.getParent() instanceof ViewGroup) ((ViewGroup)old.getParent()).removeView(old);
        if (alive) {
            old.stopLoading();
            old.setDownloadListener(null);
            old.setWebChromeClient(null);
            old.setWebViewClient(null);
        }
        old.destroy();
    }

    @Override protected void onDestroy() {
        ended = true;
        if (gate != null) gate.close();
        if (documents != null) documents.cancel();
        if (sites != null) sites.cancel();
        translation.close();
        releaseView(true);
        if (isFinishing() && lease != null) {
            try { app.registry().retire(lease); } catch (IOException | RuntimeException ignored) {}
        }
        super.onDestroy();
    }
}
