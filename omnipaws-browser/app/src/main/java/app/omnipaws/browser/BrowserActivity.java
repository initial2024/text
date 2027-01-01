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
    private PlatformGroup platform;
    private PageGate gate;
    private Ui ui;
    private WebView web;
    private EditText address;
    private final AddressBarState addressState = new AddressBarState();
    private LinearLayout addressStatus;
    private TextView addressContext;
    private boolean replacingAddress;
    private Button identity;
    private NoteBar notes;
    private AlertDialog menu;
    private ProgressBar progress;
    private ScrollView welcome;
    private SharedPreferences prefs;
    private DocumentFlow documents;
    private MiniWindow mini;
    private SitePanel sites;
    private ToolGuard tools;
    private VaultPanel vault;
    private boolean foreground, returningCard;
    private boolean top = android.os.Build.VERSION.SDK_INT < 29;
    private ToolGuard.Ticket selection;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable selectionTimeout = this::cancelSelection;
    private final TranslationPanel translation = new TranslationPanel();
    private volatile boolean blocked, ended;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (PawsApp)getApplication();
        ui = new Ui(this);
        try {
            lease = app.accept(slot(), getIntent().getStringExtra(TICKET));
            if (!owner()) { refuse(); return; }
            try { platform = PlatformGroup.parse(app.registry().category(lease)); }
            catch (IOException | RuntimeException unavailable) { platform = null; }
            gate = new PageGate(state == null ? 100 : state.getInt("sequence", 100));
            tools = new ToolGuard(gate);
            vault = new VaultPanel(this, ui, tools, app.registry(), lease);
            documents = new DocumentFlow(this, ui, gate, app.registry(), lease);
            sites = new SitePanel(this, ui, gate, app.registry(), lease);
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

    // Local-only predicates may be called while the cross-process lease is locked.
    boolean locallyForeground() { return foreground && top && !isFinishing() && !ended; }
    boolean locallyInteractive() { return locallyForeground() && !blocked; }
    boolean interactive() { return locallyInteractive() && owner(); }
    boolean noteAllowed() {
        return foreground && top && !isFinishing() && owner() && !tools.busy() && !translation.busy() &&
                !sites.busy() && !documents.busy() && !sites.sensitive();
    }
    boolean mayPrompt() {
        return interactive() && (mini == null || !mini.folded()) && !tools.busy() && !translation.busy() && !notes.busy() &&
                !sites.busy() && !documents.busy() && (menu == null || !menu.isShowing());
    }
    boolean toolsAvailable() {
        return mayPrompt() && !sites.sensitive();
    }

    private void createView() {
        LinearLayout root = ui.box(false, 0);
        ui.secure(root);
        LinearLayout header = ui.box(true, 0);
        header.setPadding(ui.dp(6), 0, ui.dp(6), 0);
        identity = ui.flat("", v -> chooseAccount());
        header.addView(identity);
        ui.add(root, header, 0);
        android.content.res.Configuration metrics = getResources().getConfiguration();
        if (metrics.screenWidthDp < 320 || metrics.screenWidthDp < 420 && metrics.fontScale > 1.3f) {
            TextView name = ui.text(lease.entry.name, 14, ui.muted, false);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ui.share(header, name, 6);
            header = ui.box(true, 0);
            header.setPadding(ui.dp(6), 0, ui.dp(6), 0);
            ui.add(root, header, 0);
        }
        notes = new NoteBar(this, ui, header, app.registry(), lease);
        LinearLayout bar = ui.box(true, 0);
        bar.setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(5));
        address = ui.field("输入 HTTPS 网址");
        address.setInputType(address.getInputType() | InputType.TYPE_TEXT_VARIATION_URI);
        address.setSingleLine();
        address.setContentDescription("HTTPS 网址");
        address.setTextDirection(View.TEXT_DIRECTION_LTR);
        address.setSelectAllOnFocus(true);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        address.setOnEditorActionListener((v, action, key) -> {
            if (action == EditorInfo.IME_ACTION_GO || (key != null && key.getAction() == KeyEvent.ACTION_DOWN &&
                    key.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { go(); return true; }
            return false;
        });
        address.setOnFocusChangeListener((v, focused) -> {
            addressState.focus(focused);
            refreshAddress();
        });
        address.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable value) {
                if (!replacingAddress) { addressState.edited(); refreshAddress(); }
            }
        });
        ui.share(bar, address, 0);
        Button paste = ui.flat("粘贴", v -> pasteAddress());
        paste.setContentDescription("粘贴剪贴板中的网址，不自动访问");
        bar.addView(paste);
        Button go = ui.button("前往", true, v -> go());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        go.setMinimumWidth(ui.dp(52));
        p.setMarginStart(ui.dp(6));
        bar.addView(go, p);
        ui.add(root, bar, 0);
        addressStatus = ui.box(true, 0);
        addressStatus.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        addressContext = ui.text("", 12, ui.muted, false);
        ui.share(addressStatus, addressContext, 0);
        Button restore = ui.flat("恢复网页地址", v -> {
            if (locallyForeground() && owner()) discardAddress();
        });
        restore.setContentDescription("取消本次地址编辑，恢复网页地址，不自动访问");
        addressStatus.addView(restore);
        addressStatus.setVisibility(View.GONE);
        ui.add(root, addressStatus, 0);
        refreshAddress();
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        root.addView(progress, -1, ui.dp(3));
        FrameLayout content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        web = new WebView(this) {
            @Override public ActionMode startActionMode(ActionMode.Callback callback, int type) {
                ActionMode mode = super.startActionMode(callback, type);
                if (mode != null && type == ActionMode.TYPE_FLOATING && toolsAvailable()) {
                    long stamp = gate.stamp();
                    mode.getMenu().add("翻译选文").setOnMenuItemClickListener(item -> {
                        if (gate.owns(stamp, page())) previewSelection(mode);
                        return true;
                    });
                }
                return mode;
            }

            @Override public android.view.inputmethod.InputConnection onCreateInputConnection(EditorInfo info) {
                android.view.inputmethod.InputConnection connection = super.onCreateInputConnection(info);
                info.imeOptions |= EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
                return connection;
            }
        };
        web.setSaveEnabled(false);
        content.addView(web, -1, -1);
        ScrollView start = new ScrollView(this);
        start.setFillViewport(true);
        LinearLayout intro = ui.box(false, 20);
        intro.setBackgroundColor(ui.bg);
        intro.setGravity(Gravity.CENTER);
        ImageView paw = new ImageView(this);
        paw.setImageResource(R.drawable.paw);
        intro.addView(paw, ui.dp(64), ui.dp(64));
        ui.add(intro, centered(PlatformGroup.label(platform) + " · 账号 " + slot(), 23, true), 16);
        ui.add(intro, centered(lease.entry.name, 15, false), 5);
        ui.add(intro, centered("平台仅为本机分类。手动访问并登录；切换空间关闭网页，保留网站写入的持久数据。", 14, false), 10);
        if (platform != null && platform.home != null) {
            ui.add(intro, ui.button("打开 " + platform.label + " 首页", true, v -> openPlatformHome()), 12);
            ui.add(intro, centered(platform.home, 12, false), 4);
        }
        ui.add(intro, centered("工具在底部；邮箱备注在顶部账号旁。", 13, false), 9);
        ui.add(intro, ui.button("输入网址", true, v -> {
            address.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(address, InputMethodManager.SHOW_IMPLICIT);
        }), 18);
        start.addView(intro);
        content.addView(start, -1, -1);
        welcome = start;
        mini = new MiniWindow(ui, content, web, () -> noteAllowed() && !notes.busy()
                && gate.owns(gate.stamp(), page()) && !blocked);
        LinearLayout controls = ui.box(true, 0);
        ui.share(controls, ui.flat("后退", v -> back()), 0);
        ui.share(controls, ui.flat("前进", v -> {
            if (interactive() && web.canGoForward()) { discardAddress(); invalidatePage(); web.goForward(); }
            else ui.notice("没有可前进的页面");
        }), 0);
        Button home = ui.flat("主页", v -> leave());
        home.setContentDescription("关闭当前页面并返回账号主页");
        ui.share(controls, home, 0);
        ui.share(controls, ui.flat("刷新", v -> {
            if (interactive() && WebPolicy.origin(page()) != null) { discardAddress(); invalidatePage(); web.reload(); }
        }), 0);
        Button utility = ui.flat("工具", v -> more());
        utility.setContentDescription("扩展与工具，含翻译、时区、密码、权限、网络、应用内小窗、系统快捷返回卡、下载空间");
        ui.share(controls, utility, 0);
        ui.add(root, controls, 0);
    }

    private void chooseAccount() {
        if (!locallyForeground() || !owner()) return;
        notes.close();
        cancelSelection();
        final java.util.List<PlatformGroup.Display> all;
        try { all = PlatformGroup.displays(app.registry()); }
        catch (IOException | RuntimeException unavailable) { ui.notice("暂时无法读取空间"); return; }
        String[] names = new String[all.size()+1];
        for (int i = 0; i < all.size(); i++) {
            PlatformGroup.Display row = all.get(i);
            names[i] = row.label() + (row.entry.same(lease.entry) ? "（当前）" : "");
        }
        names[all.size()] = "返回主页管理空间";
        menu = new AlertDialog.Builder(this).setTitle("切换会关闭当前页面")
                .setItems(names, (d, i) -> {
                    if (menu != d || !locallyForeground() || !owner()) return;
                    if (i == all.size()) { leave(); return; }
                    Spaces.Entry next = all.get(i).entry;
                    if (next.same(lease.entry)) return;
                    Spaces.Lease fresh = null;
                    try {
                        fresh = app.registry().activate(next, lease);
                        invalidatePage();
                        startActivity(new Intent(this, type(next.slot)).putExtra(TICKET, fresh.ticket));
                    } catch (IOException | RuntimeException unavailable) {
                        if (fresh != null) {
                            try { app.registry().retire(fresh); } catch (IOException | RuntimeException ignored) {}
                        }
                        ui.notice("未能切换，请从主页重新进入");
                    }
                    leave();
                }).create();
        menu.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        menu.setOnDismissListener(d -> { if (menu == d) menu = null; });
        menu.show();
    }

    private void pasteAddress() {
        if (!locallyForeground() || !owner() || !hasWindowFocus()) return;
        try {
            android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
            android.content.ClipData data = clipboard.getPrimaryClip();
            if (data != null && data.getItemCount() == 1) {
                android.os.PersistableBundle extras = data.getDescription().getExtras();
                CharSequence text = data.getItemAt(0).getText();
                if (text != null && text.length() <= 8192 &&
                        (extras == null || !extras.getBoolean("android.content.extra.IS_SENSITIVE"))) {
                    String url = WebPolicy.paste(text.toString());
                    if (url != null && owner()) {
                        address.requestFocus();
                        addressState.edited();
                        address.setText(url);
                        address.setSelection(url.length());
                        return;
                    }
                }
            }
        } catch (RuntimeException unavailable) { /* No coercion or provider access. */ }
        ui.notice("请粘贴一个完整的 HTTPS 网址");
    }

    private void more() {
        if (!locallyForeground() || !owner()) return;
        notes.close();
        cancelSelection();
        java.util.ArrayList<String> actions = new java.util.ArrayList<>(java.util.Arrays.asList(
                "翻译", "时区换算", "本站密码", "网站权限",
                blocked ? "允许新请求" : "暂停新请求", "停止加载"));
        boolean shortcut = platform != null && platform.home != null;
        if (shortcut) actions.add("打开 " + platform.label + " 首页");
        actions.add("应用内小窗 / 还原");
        actions.add("下载空间");
        actions.add("跨应用快捷返回卡");
        actions.add("扩展兼容说明");
        actions.add("本机资源占用");
        menu = new AlertDialog.Builder(this).setTitle("扩展与工具 · " + PlatformGroup.label(platform) + " · 账号 " + slot())
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (menu != dialog || !locallyForeground() || !owner() || web == null) return;
                    menu = null;
                    if (!shortcut && which >= 6) which++;
                    if (mini.folded() && which != 7) { ui.notice("请先展开小窗"); return; }
                    switch (which) {
                        case 0:
                            if (!tools.busy() && !documents.busy() && !sites.busy())
                                translation.show(ui, () -> locallyForeground() && owner(), () -> !blocked, "", "");
                            break;
                        case 1:
                            AlertDialog clock = ClockPanel.show(ui, app.registry(), lease,
                                    d -> LocalTools.currentDialog(menu, d, d.isShowing(), locallyForeground()));
                            menu = clock;
                            clock.setOnDismissListener(d -> { if (menu == d) menu = null; });
                            break;
                        case 2: vault.open(); break;
                        case 3: sites.manage(); break;
                        case 4: confirmPause(); break;
                        case 5:
                            if (progress.getProgress() > 0) { invalidatePage(); web.stopLoading(); progress.setProgress(0); }
                            break;
                        case 6: openPlatformHome(); break;
                        case 7:
                            if (!gate.owns(gate.stamp(), page()) || !noteAllowed() || blocked)
                                ui.notice("请先打开网页并结束其他操作");
                            else mini.toggle();
                            break;
                        case 8: documents.library(); break;
                        case 9: openReturnCard(); break;
                        case 10: extensionInfo(); break;
                        case 11: showResources(); break;
                        default: break;
                    }
                }).show();
        menu.setOnDismissListener(d -> { if (menu == d) menu = null; });
    }

    private boolean enteringText() {
        if (addressState.holding() || address.hasFocus()) return true;
        try {
            InputMethodManager ime = getSystemService(InputMethodManager.class);
            // isActive(WebView) alone can be true with ordinary page focus.
            // isAcceptingText also detects an actual input connection for a
            // hardware keyboard; a visible soft IME is checked separately.
            if (ime == null || ime.isActive(address) || ime.isAcceptingText()) return true;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                WindowInsets insets = getWindow().getDecorView().getRootWindowInsets();
                if (insets == null || insets.isVisible(WindowInsets.Type.ime())) return true;
            }
            return false;
        } catch (RuntimeException unavailable) { return true; }
    }

    private void openReturnCard() {
        if (returningCard || web == null || !gate.owns(gate.stamp(), page()) || blocked ||
                !ReturnCardPolicy.mayOpen(ReturnCardActivity.supported(this), locallyForeground(), owner(),
                        ReturnCardActivity.unlocked(this), enteringText(),
                        tools.busy() || translation.busy() || notes.busy() || documents.busy() || sites.busy(),
                        sites.sensitive())) {
            ui.notice("请先打开网页并结束输入、授权和文件操作；设备须支持画中画");
            return;
        }
        returningCard = true;
        try {
            // A separate native, non-web card. The existing browser receives
            // the normal onPause/top-loss and closes or revokes its tools.
            startActivity(ReturnCardActivity.open(this, lease));
        } catch (RuntimeException unavailable) {
            returningCard = false;
            ui.notice("无法打开系统快捷返回卡");
        }
    }

    private void extensionInfo() {
        AlertDialog info = new AlertDialog.Builder(this).setTitle("扩展与本机工具")
                .setMessage(getString(R.string.extension_compatibility_note))
                .setPositiveButton("知道了", null).create();
        info.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        menu = info;
        info.setOnDismissListener(d -> { if (menu == d) menu = null; });
        info.show();
    }

    private void cancelSelection() {
        main.removeCallbacks(selectionTimeout);
        if (selection != null) tools.dismiss(selection);
        selection = null;
    }

    private void previewSelection(ActionMode mode) {
        ToolGuard.Ticket id = tools.open(page(), toolsAvailable());
        if (id == null) return;
        selection = id;
        main.postDelayed(selectionTimeout, 4000);
        try {
            web.evaluateJavascript(PageSelection.SCRIPT, encoded -> {
                if (selection != id) return;
                boolean valid = interactive() && tools.take(id, page()) && mode.getMenu() != null;
                cancelSelection();
                if (!valid) return;
                String preview = null;
                try {
                    if (encoded != null && encoded.length() <= PageSelection.MAX * 6 + 2) {
                        org.json.JSONArray values = new org.json.JSONArray("[" + encoded + "]");
                        if (values.length() == 1 && values.get(0) instanceof String) preview = values.getString(0);
                    }
                } catch (org.json.JSONException ignored) { /* Invalid selection. */ }
                if (!PageSelection.previewable(preview)) {
                    ui.notice("请在同一段普通文字中选择最多 2000 字，或手动输入");
                    return;
                }
                mode.finish();
                translation.show(ui, () -> interactive() && gate.owns(id.page, page()), () -> !blocked, preview, id.origin);
            });
        } catch (RuntimeException unavailable) {
            cancelSelection();
            ui.notice("无法取得选文，请手动输入");
        }
    }

    private void showResources() {
        if (!noteAllowed() || web == null || mini.folded() || notes.busy()) return;
        if (!ResourcePanel.begin()) { ui.notice("本进程仍在读取，请稍候再试"); return; }
        try {
            AlertDialog panel = new AlertDialog.Builder(this).setTitle("本机资源占用")
                    .setMessage("正在读取一次本机数据…").setPositiveButton("关闭", null).create();
            panel.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            menu = panel;
            panel.setOnDismissListener(d -> { if (menu == d) menu = null; });
            panel.show();
            ResourcePanel.measure(this, panel);
        } catch (RuntimeException unavailable) {
            ResourcePanel.end();
            closeTools();
            ui.notice("无法读取本机资源占用");
        }
    }

    boolean resourcePanelCurrent(AlertDialog panel) {
        return menu == panel && panel.isShowing() && locallyForeground() && owner() &&
                web != null && !mini.folded();
    }

    private void closeTools() {
        cancelSelection();
        translation.close();
        if (vault != null) vault.close();
        if (notes != null) notes.close();
        if (menu != null) menu.dismiss();
        menu = null;
    }

    private TextView centered(String text, int size, boolean bold) {
        TextView v = ui.text(text, size, bold ? ui.ink : ui.muted, bold);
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
        identity.setText("账号 " + slot() + (value ? " · 暂停" : " ▾"));
        identity.setContentDescription("切换账号，当前为" + PlatformGroup.label(platform) + "，账号 " + slot() + "，" + lease.entry.name +
                (value ? "，已暂停新请求" : ""));
    }

    private void confirmPause() {
        boolean next = !blocked;
        menu = new AlertDialog.Builder(this).setTitle(next ? "暂停本空间的新请求？" : "允许本空间的新请求？")
                .setMessage("只设置当前空间的 WebView 与 Service Worker，取消本应用中的当前文件操作。不会改变系统网络或其他应用。不能保证终止已有连接，也不提供代理。恢复后请手动刷新。")
                .setNegativeButton("取消", null).setPositiveButton("确认", (d, i) -> {
                    if (menu != d || !locallyForeground() || !owner()) return;
                    try {
                        if (!prefs.edit().putBoolean("pause", next).commit()) throw new IOException();
                        applyPause(next);
                        if (sites.sensitive()) leave();
                    } catch (IOException | RuntimeException problem) { refuse(); }
                }).show();
        menu.setOnDismissListener(d -> { if (menu == d) menu = null; });
    }

    private void refreshAddress() {
        if (addressStatus == null || address == null) return;
        String replacement = addressState.replacement();
        if (replacement != null && !replacement.contentEquals(address.getText())) {
            replacingAddress = true;
            try { address.setText(replacement); }
            finally { replacingAddress = false; }
            address.setError(null);
        }
        String site = addressState.committedOrigin();
        addressStatus.setVisibility(addressState.holding() ? View.VISIBLE : View.GONE);
        if (addressState.holding()) addressContext.setText(site == null
                ? "待访问 · 当前网页未确认"
                : "待访问 · 当前网页：" + site);
    }

    private void discardAddress() {
        addressState.discard();
        address.clearFocus();
        if (web != null) web.requestFocus();
        address.setError(null);
        refreshAddress();
    }

    // The only shortcut entry points are explicit native button/menu clicks.
    private void openPlatformHome() {
        if (!locallyForeground() || !owner() || platform == null || platform.home == null) return;
        try {
            // Never replace the displayed choice with another category saved in the meantime.
            if (!platform.id.equals(app.registry().category(lease))) {
                ui.notice("分类已改变，请从主页重新进入核对");
                return;
            }
        } catch (IOException | RuntimeException unavailable) {
            ui.notice("无法确认本机分类，请手动输入网址");
            return;
        }
        goTo(platform.home);
    }

    private void go() { goTo(address.getText().toString()); }

    private void goTo(String input) {
        if (!owner()) { leave(); return; }
        if (!locallyForeground() || web == null) return;
        if (blocked) { ui.notice("请先允许新请求"); return; }
        String target = WebPolicy.address(input);
        if (target == null) { address.setError("请输入有效的 HTTPS 网址"); return; }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(), 0);
        addressState.submit(target);
        discardAddress();
        welcome.setVisibility(View.GONE);
        invalidatePage();
        web.requestFocus();
        web.loadUrl(target);
    }

    private void invalidatePage() {
        if (mini != null) mini.restore();
        gate.invalidate();
        addressState.unconfirmed();
        refreshAddress();
        documents.cancel();
        if (sites != null) sites.cancel();
        closeTools();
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
            addressState.observe(url, false);
            refreshAddress();
        }
        @Override public void onPageCommitVisible(WebView v, String url) {
            if (!ended && !blocked && url != null && url.equals(v.getUrl()) && owner()) {
                gate.visible(url);
                addressState.observe(url, gate.owns(gate.stamp(), url));
                refreshAddress();
            }
        }
        @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) {
            if (ended || url == null || !url.equals(v.getUrl())) return;
            if (gate.history(url)) {
                if (mini != null) mini.restore();
                documents.cancel();
                sites.cancel();
                closeTools();
                if (sites.sensitive()) { leave(); return; }
            }
            if (!blocked && owner()) {
                addressState.observe(url, gate.owns(gate.stamp(), url));
                refreshAddress();
            }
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
        returningCard = false;
        if (web == null || !owner()) { finish(); return; }
        foreground = true;
        sites.resume();
        web.onResume();
        if (documents != null) documents.resume();
    }

    @Override public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        this.top = top;
        if (!top) {
            if (mini != null) mini.restore();
            closeTools();
            if (sites != null) sites.pause();
            if (documents != null) documents.pause();
            if (sites != null && sites.sensitive()) leave();
        } else if (foreground && sites != null) {
            if (owner()) { sites.resume(); if (documents != null) documents.resume(); }
            else leave();
        }
    }

    @Override protected void onPause() {
        foreground = false;
        if (mini != null) mini.restore();
        closeTools();
        if (documents != null) documents.pause();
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
        if (!locallyForeground()) return;
        if (interactive() && web != null && web.canGoBack()) { discardAddress(); invalidatePage(); web.goBack(); }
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
        closeTools();
        releaseView(true);
        if (isFinishing() && lease != null) {
            try { app.registry().retire(lease); } catch (IOException | RuntimeException ignored) {}
        }
        super.onDestroy();
    }
}
