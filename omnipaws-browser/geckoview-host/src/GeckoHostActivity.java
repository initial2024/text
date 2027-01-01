package app.omnipaws.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.database.Cursor;
import android.os.Process;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.SecretKey;
import org.mozilla.geckoview.GeckoView;

/**
 * Future opt-in GeckoView native host. Not in the WebView app's source set or manifest.
 * A separately reviewed application/manifest must use the distinct app ID below,
 * the default process and minSdk >= 28. No old app storage or login import.
 */
public final class GeckoHostActivity extends Activity implements GeckoBrowserBackend.Host {
    static final String EXPERIMENTAL_APP_ID = "app.omnipaws.geckobrowser";
    private static GeckoHostActivity processActivity;
    private static GeckoRouteGate processRoute; // only the distinct host's default process
    private static final long REVEAL_MS = 15000L;
    private static final AtomicReference<GeckoExportPlan.Ticket> EXPORT_WORKER = new AtomicReference<>();

    private enum NoteAction { EDIT, SHOW, COPY, CLEAR }

    private final Handler main = new Handler(Looper.getMainLooper());
    private Ui ui;
    private Spaces spaces;
    private GeckoHostLifecycle life;
    private GeckoRouteGate route;
    private volatile GeckoRouteGate.Permit routePermit;
    private GeckoBrowserBackend backend;
    private GeckoLobby lobby;
    private GeckoHomePage platformHomes;
    private LinearLayout routeStatusBox;
    private TextView entryFeedbackView;
    private String lastEntryFeedback;
    private final GeckoToolGate toolHandoff = new GeckoToolGate();
    private Runnable toolHandoffTimeout;
    private GeckoEntryState.Startup startupStage = GeckoEntryState.Startup.HOST;
    private GeckoPrivateDownload pendingDownload;
    private Runnable downloadTimeout;
    private GeckoPermissionSnapshot.Ticket permissionRead;
    private GeckoBrowserBackend permissionSource;
    private Runnable permissionReadTimeout;
    private final GeckoExportPlan exportPlan = new GeckoExportPlan();
    private GeckoExportPlan.Ticket exportConfirmation;
    private Runnable exportTimeout;
    private boolean opening, openingClosed, closing;
    private FrameLayout viewport;
    private EditText address;
    private Button fold, back, forward, reload, stop;
    private TextView reported, status;
    private ProgressBar progress;
    private long lastGeneration = -1L;
    private String lastLocation;

    private AlertDialog modal;
    private GeckoManualTranslationPanel translation;
    private Consumer<Boolean> navigationAnswer;
    private GeckoBrowserState.Question navigationQuestion;
    private EditText noteDraft;
    private TextView revealedNote;
    private Runnable noteHide;
    private long toolEpoch;
    private boolean noteLoading, permissionNoticeShown;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!EXPERIMENTAL_APP_ID.equals(getPackageName()) ||
                !EXPERIMENTAL_APP_ID.equals(Application.getProcessName()) ||
                (processActivity != null && processActivity != this)) {
            finish();
            return;
        }
        processActivity = this;
        ui = new Ui(this);
        // Only this distinct future application's private directory; never the WebView app.
        spaces = new Spaces(getNoBackupFilesDir());
        platformHomes = new GeckoHomePage(new GeckoHomePreferences(this));
        life = new GeckoHostLifecycle(spaces, Build.VERSION.SDK_INT < 29);
        if (processRoute == null) processRoute = new GeckoRouteGate(new GeckoRoutePreferences(this));
        route = processRoute;
        renderHall();
    }

    @Override protected void onResume() {
        super.onResume();
        if (life == null) return;
        life.resumed(true);
        if (life.visit() == null) renderHall(); // never auto-resume a browsing session
    }

    @Override public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        if (life == null) return;
        life.top(top);
        if (!top) { pauseExport(); endVisit(false, true, false); }
        else if (life.visible() && life.visit() == null) renderHall();
    }

    @Override protected void onPause() {
        if (life != null) {
            life.resumed(false);
            pauseExport();
            endVisit(false, true, false);
        }
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (life != null) {
            life.destroyed();
            cancelExport(false);
            endVisit(false, true, false);
        }
        if (processActivity == this) processActivity = null;
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (exportPlan.current()!=null) {
            cancelExport(true);
            endVisit(false,true,true);
            return;
        }
        if (life != null && life.visit() != null) {
            GeckoBrowserState.Snapshot current = backend == null ? null : backend.snapshot();
            if (current != null && current.back && runStep(life.visit(), 0)) return;
            endVisit(false, true, true);
        } else super.onBackPressed();
    }

    @Override public boolean foreground() {
        // A native AlertDialog may take Activity window focus without changing lifecycle.
        return routeCurrent() && life != null && !closing && life.locallyCurrent(life.visit()) && !isFinishing();
    }

    private boolean routeCurrent() { return route != null && route.allows(routePermit); }

    private boolean current(GeckoHostLifecycle.Visit visit) {
        return routeCurrent() && life != null && !closing && !isFinishing() && life.current(visit);
    }

    private boolean free(GeckoHostLifecycle.Visit visit) {
        return current(visit) && modal == null && !noteLoading && hasWindowFocus();
    }

    private void secureRoot(LinearLayout root) {
        root.setSaveEnabled(false);
        root.setSaveFromParentEnabled(false);
        ui.secure(root);
    }

    private void closeLobby() {
        GeckoLobby old = lobby;
        lobby = null;
        routeStatusBox = null;
        entryFeedbackView = null;
        if (old != null) old.close();
    }

    private void renderHall() {
        if (life == null || life.visit() != null || closing) return;
        closeLobby();
        LinearLayout root = ui.box(false, 0);
        secureRoot(root);
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, -1));
        LinearLayout cards = ui.box(false, 16);
        scroll.addView(cards);
        LinearLayout brand=ui.box(true,0);
        int icon=getApplicationInfo().icon;
        if(icon!=0){
            ImageView mark=new ImageView(this);mark.setImageResource(icon);mark.setContentDescription("OmniPaws");
            brand.addView(mark,new LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)));
        }
        LinearLayout brandText=ui.box(false,0);
        ui.add(brandText,ui.text("OmniPaws",22,ui.ink,true),0);
        ui.add(brandText,ui.text("Firefox · GeckoView",13,ui.teal,true),0);
        ui.share(brand,brandText,10);ui.add(cards,brand,10);
        ui.add(cards, ui.text("本机独立空间 · 手动选择 · 不读取旧版账号", 13, ui.muted, false), 6);
        entryFeedbackView = ui.text(lastEntryFeedback == null ?
                (route != null && route.directAllowed() ? "普通浏览已确认，可以选择空间点进入。" :
                "首次使用：先确认普通网页连接，然后点击进入。不会自动联网或登录。") : lastEntryFeedback,
                14, ui.ink, true);
        ui.add(cards, entryFeedbackView, 8);
        if (life.blocked()) {
            ui.add(cards, ui.text("引擎或归属释放未确认。本次进程不再打开空间，请退出后核查。", 16, ui.ink, true), 18);
            ui.add(cards, ui.button("退出", false, v -> finish()), 12);
            return;
        }
        if (exportPlan.current()!=null) {
            renderExportStage(cards);
            return; // no lobby, selection or route change during a file-only handoff
        }
        routeStatusBox = ui.box(false, 0);
        renderRouteStatus(routeStatusBox);
        ui.add(cards, routeStatusBox, 6);
        lobby = new GeckoLobby(ui, spaces, cards, platformHomes,
                () -> life.maySelect() && !closing && !isFinishing() && modal == null,
                () -> route != null && route.directAllowed(), this::openSpace);
        ui.add(cards, ui.text("基础浏览与本机工具已提供验收。完整设备隔离和未接入功能仍需逐项验证。", 13, ui.muted, false), 16);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    private void entryFeedback(String message) {
        lastEntryFeedback = message;
        if (entryFeedbackView != null) entryFeedbackView.setText(message);
        ui.notice(message);
    }

    private void refreshRoutePresentation() {
        if (routeStatusBox == null || lobby == null || !life.maySelect()) {
            renderHall();
            return;
        }
        routeStatusBox.removeAllViews();
        renderRouteStatus(routeStatusBox);
        lobby.connectionChanged();
    }

    private void renderRouteStatus(LinearLayout cards) {
        if (route == null) {
            ui.add(cards, ui.text("连接状态未确认，暂时不能进入网页空间。",14,ui.ink,true),8);
            return;
        }
        if (route.directAllowed()) {
            ui.add(cards, ui.text("普通连接已确认 · 无应用内代理", 14, ui.ink, true), 6);
            ui.add(cards, ui.button("要求代理并暂停网页", false, v -> requireProxy(null)), 8);
        } else {
            String label = route.mode() == GeckoRouteGate.Mode.PROXY_REQUIRED ?
                    "已要求代理，代理尚不可用" : "普通网页连接尚未确认";
            if (!route.saved()) label += "；未找到或未确认保存的选择";
            ui.add(cards, ui.text(label + "。网页访问已暂停。先确认普通浏览，再点空间的进入；不会自动直连。已开始或后台网络不能保证立即停止。",
                    14, ui.ink, true), 8);
            ui.add(cards, ui.button("先确认普通网页连接（无代理）", false, v -> chooseDirect()), 8);
            if (route.mode() != GeckoRouteGate.Mode.PROXY_REQUIRED || !route.saved())
                ui.add(cards, ui.button("要求代理并保持暂停", false, v -> requireProxy(null)), 8);
        }
    }

    private void requireProxy(GeckoHostLifecycle.Visit visit) {
        if (route == null || life == null || closing || isFinishing() || modal != null || !hasWindowFocus()) return;
        if (visit == null ? !life.maySelect() : !current(visit)) return;
        try {
            // In-memory gate revoked, then exact host visit/modal/translation closed.
            // Only afterwards record the intent, even on failure. No provider is enabled.
            route.requireProxy(() -> endVisit(false, true, false));
        } catch (RuntimeException | LinkageError unavailable) {
            ui.notice("网页暂停；无法确认宿主清理");
        }
        lastEntryFeedback = route.saved() ? "网页已暂停。代理不可用；如需浏览，请先确认普通连接。" :
                "暂停选择保存未确认，仍保持暂停；下次启动不会自动直连。";
        if (!route.saved()) ui.notice(lastEntryFeedback);
        if (life.visible() && life.visit() == null) renderHall();
    }

    private void chooseDirect() {
        GeckoEntryState.Choice check = GeckoEntryState.host(life != null && life.maySelect(),
                modal == null, hasWindowFocus(), route != null, route != null && route.directAllowed());
        if (check == GeckoEntryState.Choice.ENTER) {
            entryFeedback("普通连接已确认，现在可以点击进入。");
            refreshRoutePresentation();return;
        }
        if (check != GeckoEntryState.Choice.CONFIRM) { entryFeedback(check.message);return; }
        final GeckoRouteGate.Confirmation choice = route.promptDirect();
        if (choice == null) { entryFeedback("新的连接确认尚不可用，请稍后重新检查。");return; }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("确认普通网页连接（无代理）？")
                .setMessage("应用内代理尚不可用。确认会取消任何当前或未确认保存的代理要求，仅允许本次进程的普通网页连接。确认后仍需你手动点击进入空间和网址。不会更改其他软件、系统网络或证书。")
                .setPositiveButton("允许普通浏览", null).setNegativeButton("继续暂停", null).create();
        showModal(dialog, null);
        Button yes = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if (modal != dialog || !dialog.isShowing() || !life.maySelect() || isFinishing()) return;
            boolean allowed = route.confirmDirect(choice);
            closeModal();
            entryFeedback(allowed ? "普通连接已确认，请点击原空间的进入按钮。" :
                    "连接选择未能安全保存，网页仍暂停。");
            refreshRoutePresentation();
        });
    }

    private void openSpace(Spaces.Entry entry) {
        GeckoRouteGate.Permit chosenPermit = route == null ? null : route.permit();
        GeckoEntryState.Choice choice = GeckoEntryState.host(life != null && life.maySelect() &&
                        exportPlan.current()==null, modal == null, hasWindowFocus(), route != null,
                route != null && route.allows(chosenPermit));
        if (choice == GeckoEntryState.Choice.CONFIRM) {
            entryFeedback(choice.message);
            chooseDirect(); // the same explicit dialog; never auto-enter after confirmation
            return;
        }
        if (choice != GeckoEntryState.Choice.ENTER || entry == null) {
            entryFeedback(choice == GeckoEntryState.Choice.ENTER ? GeckoEntryState.Choice.STALE.message : choice.message);
            return;
        }
        if (!route.allows(chosenPermit)) { entryFeedback(GeckoEntryState.Choice.CONFIRM.message);return; }
        startupStage = GeckoEntryState.Startup.HOST;
        lastEntryFeedback = null;
        closeLobby();
        routePermit = chosenPermit;
        final GeckoHostLifecycle.Visit visit;
        try { visit = life.enter(entry); }
        catch (IOException | RuntimeException unavailable) {
            routePermit = null;
            entryFeedback("未能确认空间登记或租约。原资料保留，请重新检查后再进入。");
            renderHall();
            return;
        }
        opening = true;
        openingClosed = false;
        GeckoHomePage.Attempt homeAttempt = new GeckoHomePage.Attempt(visit);
        try {
            renderBrowser(visit);
            GeckoBrowserBackend chosen = new GeckoBrowserBackend(spaces, this);
            backend = chosen;
            GeckoView engine = chosen.open(this, visit.lease);
            if (openingClosed || backend != chosen || !current(visit))
                throw new IOException("space expired while opening");
            engine.setSaveEnabled(false);
            engine.setSaveFromParentEnabled(false);
            viewport.addView(engine, new FrameLayout.LayoutParams(-1, -1));
            startupStage = GeckoEntryState.Startup.READY;
            GeckoBrowserState.Snapshot snapshot = chosen.snapshot();
            if (snapshot != null) onState(snapshot);
            initialPlatformHome(visit,chosen,snapshot,homeAttempt);
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            lastEntryFeedback = startupStage.failed();
            endVisit(openingClosed, false, true);
            ui.notice(lastEntryFeedback);
        } finally {
            opening = false;
            openingClosed = false;
        }
    }

    private PlatformGroup groupFor(GeckoHostLifecycle.Visit visit) {
        if(!current(visit))return null;
        try{return PlatformGroup.parse(spaces.category(visit.lease));}
        catch(IOException | RuntimeException unavailable){return null;}
    }
    private boolean initializedFor(GeckoHostLifecycle.Visit visit,GeckoBrowserBackend source,
                                   GeckoBrowserState.Snapshot snapshot) {
        return current(visit) && backend==source && startupStage==GeckoEntryState.Startup.READY &&
                snapshot!=null && snapshot.slot==visit.lease.entry.slot && lastGeneration==snapshot.generation;
    }
    private void initialPlatformHome(GeckoHostLifecycle.Visit visit,GeckoBrowserBackend source,
                                     GeckoBrowserState.Snapshot snapshot,GeckoHomePage.Attempt attempt) {
        PlatformGroup category=groupFor(visit);
        boolean pref=platformHomes.enabled(category);
        boolean ready=initializedFor(visit,source,snapshot);
        String target=attempt.once(visit,category,pref,ready,startupStage==GeckoEntryState.Startup.READY,
                ready && snapshot.location==null && !snapshot.loading);
        if(!pref)return;
        if(target==null || groupFor(visit)!=category || !current(visit) || !source.loadUserAddress(target))
            ui.notice("进入时打开平台官网未能确认；请手动打开，不会重试。");
    }
    private void manualPlatformHome(GeckoHostLifecycle.Visit visit,PlatformGroup expected) {
        if(!free(visit) || backend==null){ui.notice("当前浏览空间尚未就绪");return;}
        GeckoBrowserBackend source=backend;
        GeckoBrowserState.Snapshot snapshot=source.snapshot();
        String target=GeckoHomePage.manual(expected,groupFor(visit),current(visit),
                startupStage==GeckoEntryState.Startup.READY,initializedFor(visit,source,snapshot));
        if(target==null){ui.notice("当前平台分类、空间或浏览器状态未确认");return;}
        cancelDownload();
        if(!source.loadUserAddress(target) && current(visit)) ui.notice("未能提交平台官网，不会自动重试");
    }

    // Preserve theme contrast and 48dp touch targets, including disabled action state.
    private Button compactAction(String label,View.OnClickListener listener) {
        Button b=ui.button(label,false,listener);
        b.setMinWidth(ui.dp(48));b.setMinimumWidth(ui.dp(48));b.setMinHeight(ui.dp(48));
        b.setPadding(ui.dp(7),ui.dp(4),ui.dp(7),ui.dp(4));
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[0]},
                new int[]{ui.muted,ui.teal}));
        StateListDrawable background=new StateListDrawable();
        background.addState(new int[]{-android.R.attr.state_enabled},ui.shape(ui.bg,11));
        background.addState(new int[0],new RippleDrawable(ColorStateList.valueOf((ui.teal&0xffffff)|0x30000000),
                ui.shape(ui.surface,11),null));
        b.setBackground(background);
        return b;
    }

    private void toolButton(LinearLayout row,AlertDialog dialog,GeckoHostLifecycle.Visit visit,
                            String label,Runnable action,int gap) {
        ui.share(row,ui.button(label,false,v -> handoffTool(dialog,visit,action)),gap);
    }
    private void showToolMenu(GeckoHostLifecycle.Visit visit) {
        if(!free(visit) || backend==null || lastGeneration<0)return;
        LinearLayout body=ui.box(false,16);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("账号 "+visit.lease.entry.slot+" · 工具")
                .setView(scroll).setPositiveButton("关闭",null).create();
        ui.add(body,ui.text("浏览与文件",14,ui.teal,true),4);
        LinearLayout row=ui.box(true,0);
        PlatformGroup category=groupFor(visit);
        if(GeckoHomePage.fixed(category)!=null)
            toolButton(row,dialog,visit,category.label+" 官网",()->manualPlatformHome(visit,category),0);
        toolButton(row,dialog,visit,"手动翻译",()->translate(visit),row.getChildCount()==0?0:8);
        ui.add(body,row,8);
        row=ui.box(true,0);
        toolButton(row,dialog,visit,"私有下载 / 导出",()->showDownloads(visit),0);
        toolButton(row,dialog,visit,"本站权限（只读）",()->showPermissionSnapshot(visit),8);
        ui.add(body,row,8);
        ui.add(body,ui.text("本机资料与连接",14,ui.teal,true),8);
        row=ui.box(true,0);
        toolButton(row,dialog,visit,"邮箱备注",()->showNotes(visit),0);
        toolButton(row,dialog,visit,"时区换算",()->clock(visit),8);
        ui.add(body,row,8);
        row=ui.box(true,0);
        toolButton(row,dialog,visit,"暂停网页连接",()->requireProxy(visit),0);
        toolButton(row,dialog,visit,"功能状态",()->unsupported(visit),8);
        ui.add(body,row,8);
        showModal(dialog,body);
    }

    private void handoffTool(AlertDialog dialog,GeckoHostLifecycle.Visit visit,Runnable action) {
        if(!ownsModal(dialog,visit) || backend==null || lastGeneration<0)return;
        GeckoBrowserBackend source=backend;
        long generation=lastGeneration;
        closeModal();
        if(!current(visit) || backend!=source || lastGeneration!=generation)return;
        GeckoToolGate.Ticket ticket=toolHandoff.stage(visit,source,generation,toolEpoch,action);
        if(ticket==null)return;
        toolHandoffTimeout=() -> {
            if(toolHandoff.current()==ticket){
                cancelToolHandoff();
                if(current(visit))ui.notice("界面尚未恢复焦点，未打开工具，请重试。");
            }
        };
        if(!main.postDelayed(toolHandoffTimeout,2000L) || !main.post(this::drainToolHandoff))
            cancelToolHandoff();
    }
    private void cancelToolHandoff() {
        toolHandoff.cancel();
        if(toolHandoffTimeout!=null)main.removeCallbacks(toolHandoffTimeout);
        toolHandoffTimeout=null;
    }
    private void drainToolHandoff() {
        GeckoToolGate.Ticket ticket=toolHandoff.current();
        if(ticket==null)return;
        GeckoHostLifecycle.Visit visit=life==null?null:life.visit();
        Runnable action=toolHandoff.take(ticket,visit,backend,lastGeneration,toolEpoch,
                current(visit),modal==null,hasWindowFocus());
        if(toolHandoff.current()==null && toolHandoffTimeout!=null){
            main.removeCallbacks(toolHandoffTimeout);toolHandoffTimeout=null;
        }
        if(action!=null && free(visit)) action.run();
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if(focused)drainToolHandoff();
    }

    private void renderBrowser(GeckoHostLifecycle.Visit visit) {
        lastGeneration = -1L;
        lastLocation = null;
        permissionNoticeShown = false;
        LinearLayout root = ui.box(false, 0);
        LinearLayout accountRow = ui.box(true, 4);
        Button account = compactAction("账号 " + visit.lease.entry.slot, v -> {
            if (current(visit)) endVisit(false, true, true);
        });
        account.setContentDescription("账号 " + visit.lease.entry.slot + "，关闭本空间返回选择");
        accountRow.addView(account);
        LinearLayout identity=ui.box(false,0);
        TextView alias = ui.text(visit.lease.entry.name, 14, ui.ink, true);
        alias.setSingleLine(true);
        alias.setEllipsize(TextUtils.TruncateAt.END);
        ui.add(identity,alias,0);
        ui.add(identity,ui.text("普通连接 · 无代理",11,ui.muted,false),0);
        ui.share(accountRow, identity, 4);
        fold = compactAction("工具", v -> { if (free(visit)) showToolMenu(visit); });
        fold.setContentDescription("打开此空间的本机工具菜单");
        accountRow.addView(fold);
        ui.add(root, accountRow, 0);

        LinearLayout urlRow = ui.box(true, 4);
        address = ui.field("手动输入 HTTPS 网址");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        address.setSingleLine(true);
        address.setTextDirection(View.TEXT_DIRECTION_LTR);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        address.setOnFocusChangeListener((field, focused) -> {
            if (!focused && address == field && current(visit) && lastLocation != null)
                address.setText(lastLocation);
        });
        address.setOnEditorActionListener((v, action, key) -> {
            if (action == EditorInfo.IME_ACTION_GO ||
                    (key != null && key.getKeyCode() == KeyEvent.KEYCODE_ENTER && key.getAction() == KeyEvent.ACTION_DOWN)) {
                go(visit);
                return true;
            }
            return false;
        });
        ui.share(urlRow, address, 0);
        Button go = ui.button("前往", true, v -> go(visit));
        urlRow.addView(go);
        ui.add(root, urlRow, 0);

        LinearLayout navigation = ui.box(true, 0);
        back = compactAction("后退", v -> runStep(visit, 0));
        forward = compactAction("前进", v -> runStep(visit, 1));
        reload = compactAction("刷新", v -> runStep(visit, 2));
        stop = compactAction("停止", v -> runStep(visit, 3));
        for (Button b : new Button[]{back, forward, reload, stop}) {
            b.setEnabled(false);
            ui.share(navigation, b, 0);
        }
        ui.add(root, navigation, 0);

        // Actual native tools menu does not consume webpage height.

        reported = ui.text("当前：尚无网页", 13, ui.teal, false);
        reported.setSingleLine(true);
        reported.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        ui.add(root, reported, 2);
        status = ui.text("正在准备浏览器视图；请稍候。", 14, ui.ink, false);
        ui.add(root, status, 0);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(ui.teal));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(ui.mint));
        progress.setIndeterminateTintList(ColorStateList.valueOf(ui.teal));
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(7)));
        viewport = new FrameLayout(this);
        root.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        secureRoot(root);
    }

    private void go(GeckoHostLifecycle.Visit visit) {
        if (!free(visit) || backend == null || address == null) return;
        String input = address.getText().toString();
        if (WebPolicy.address(input) == null) {
            address.setError("只接受有效 HTTPS 网址");
            return;
        }
        try {
            InputMethodManager im = getSystemService(InputMethodManager.class);
            if (im != null) im.hideSoftInputFromWindow(address.getWindowToken(), 0);
        } catch (RuntimeException ignored) {}
        address.clearFocus();
        cancelDownload();
        if (!backend.loadUserAddress(input) && current(visit)) ui.notice("未提交网址");
    }

    private boolean runStep(GeckoHostLifecycle.Visit visit, int action) {
        if (!free(visit) || backend == null) return false;
        cancelDownload();
        if (action == 0) return backend.back();
        if (action == 1) return backend.forward();
        if (action == 2) return backend.reload();
        backend.stop();
        return true;
    }

    @Override public void onStartupStage(GeckoEntryState.Startup stage) {
        if (!opening || stage == null) return;
        startupStage = stage;
        if (status != null) status.setText("正在准备："+stage.label+"…");
    }

    @Override public void onState(GeckoBrowserState.Snapshot snapshot) {
        GeckoHostLifecycle.Visit visit = life == null ? null : life.visit();
        if (!current(visit) || snapshot == null || snapshot.slot != visit.lease.entry.slot || reported == null) return;
        if (snapshot.generation != lastGeneration) {
            if (lastGeneration >= 0) { cancelDownload(); closeModal(); }
            lastGeneration = snapshot.generation;
            permissionNoticeShown = false;
        }
        if (snapshot.location != null && !snapshot.location.equals(lastLocation)) {
            if (!address.hasFocus()) address.setText(snapshot.location);
            lastLocation = snapshot.location;
        }
        String origin = WebPolicy.origin(snapshot.location);
        reported.setText(origin == null ? "当前：尚无网页" : "当前：" + origin);
        GeckoLoadFeedback.Display loadingView=snapshot.loadDisplay;
        status.setText(loadingView.text());
        progress.setVisibility(loadingView.busy() ? View.VISIBLE : View.GONE);
        if(loadingView.busy()){
            progress.setIndeterminate(loadingView.percent==null);
            if(loadingView.percent!=null)progress.setProgress(loadingView.percent);
        } else progress.setIndeterminate(false);
        back.setEnabled(snapshot.back);
        forward.setEnabled(snapshot.forward);
        reload.setEnabled(!snapshot.loading && snapshot.location != null);
        stop.setEnabled(snapshot.loading);
    }

    @Override public void confirmNavigation(GeckoBrowserState.Question question, Consumer<Boolean> answer) {
        GeckoHostLifecycle.Visit visit = life == null ? null : life.visit();
        if (!free(visit) || question == null || question.slot != visit.lease.entry.slot) {
            answer.accept(false);
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("是否离开当前来源？")
                .setMessage("从 " + question.fromOrigin + "\n前往 " + question.toOrigin +
                        "\n此确认不代表账号登录或网站身份已验证。")
                .setPositiveButton("前往", null).setNegativeButton("取消", null).create();
        navigationAnswer = answer;
        navigationQuestion = question;
        showModal(dialog, null);
        Button yes = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> answerNavigation(dialog, visit, true));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> answerNavigation(dialog, visit, false));
    }

    @Override public void onNavigationEnded(GeckoBrowserState.Question question) {
        if (question != null && navigationQuestion == question) closeModal();
    }

    private void answerNavigation(AlertDialog dialog, GeckoHostLifecycle.Visit visit, boolean allow) {
        if (modal != dialog || navigationAnswer == null) return;
        boolean approved = allow && ownsModal(dialog, visit);
        Consumer<Boolean> answer = navigationAnswer;
        navigationAnswer = null;
        navigationQuestion = null;
        closeModal();
        answer.accept(approved);
    }

    @Override public void onPermissionDenied(GeckoBrowserState.PermissionNotice notice) {
        GeckoHostLifecycle.Visit v = life == null ? null : life.visit();
        if (!current(v) || backend == null || !backend.currentPermissionNotice(notice) || permissionNoticeShown) return;
        permissionNoticeShown = true;
        ui.notice("本阶段未接入网站权限，已拒绝请求");
    }

    private void cancelPermissionRead() {
        if(permissionReadTimeout!=null) main.removeCallbacks(permissionReadTimeout);
        permissionReadTimeout=null;
        GeckoPermissionSnapshot.Ticket ticket=permissionRead;
        GeckoBrowserBackend source=permissionSource;
        permissionRead=null;permissionSource=null;
        if(ticket!=null && source!=null) source.cancelPermissions(ticket);
    }

    private void showPermissionSnapshot(GeckoHostLifecycle.Visit visit) {
        if(!free(visit) || backend==null) return;
        final GeckoBrowserBackend source=backend;
        LinearLayout body=ui.box(false,18);
        ui.add(body,ui.text("仅读取引擎报告的当前空间、当前来源的内容权限记录。不是授予权限，不代表状态已在真实设备上验收。本版本仍拒绝所有新的网页/系统权限请求。",13,ui.muted,false),6);
        TextView resultText=ui.text("正在读取当前来源的本机浏览器权限…",15,ui.ink,true);
        ui.add(body,resultText,8);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("本站权限 · 只读")
                .setView(scroll).setPositiveButton("关闭",null).create();
        showModal(dialog,body);
        GeckoPermissionSnapshot.Ticket ticket=source.readPermissions(snapshot -> {
            if(snapshot==null || permissionRead!=snapshot.ticket || permissionSource!=source ||
                    backend!=source || !ownsModal(dialog,visit) || lastGeneration!=snapshot.ticket.generation) return;
            cancelPermissionRead(); // query already consumed by the engine-side ticket
            if(snapshot.entries==null) {
                resultText.setText("权限记录的来源或空间范围未确认，未显示任何记录。");
                return;
            }
            resultText.setText("会话报告来源："+snapshot.ticket.origin+
                    (snapshot.entries.isEmpty()?"\n引擎未返回该范围的记录。":""));
            for(GeckoPermissionSnapshot.Entry entry:snapshot.entries)
                ui.add(body,ui.text(entry.kind.label+" · "+entry.value.label,15,ui.ink,false),6);
            ui.add(body,ui.text("这里只读浏览器报告的内容记录，不查询或改变系统权限，不自动批准、撤销或修改保存项。",13,ui.muted,false),8);
        });
        if(ticket==null) {
            resultText.setText("当前网页仍在加载、来源未确认或查询未完成；关闭后手工重试。");
            return;
        }
        permissionRead=ticket;permissionSource=source;
        permissionReadTimeout=() -> {
            if(permissionRead!=ticket || modal!=dialog) return;
            cancelPermissionRead();
            if(ownsModal(dialog,visit)) resultText.setText("未能确认读取结果；没有修改权限记录。");
        };
        if(!main.postDelayed(permissionReadTimeout,10000L)) {
            cancelPermissionRead();
            resultText.setText("未能确认权限读取。");
        }
    }

    private DownloadStore downloadStore(GeckoHostLifecycle.Visit visit) {
        return new DownloadStore(getNoBackupFilesDir(), this::getCacheDir, spaces, visit.lease);
    }

    @Override public boolean onDownload(GeckoBrowserBackend source, GeckoDownloadGate.Offer offer,
                                        java.io.InputStream body) {
        GeckoHostLifecycle.Visit visit = life == null ? null : life.visit();
        if (!free(visit) || source != backend || offer == null || body == null ||
                offer.generation != lastGeneration) return false;
        final GeckoPrivateDownload transfer;
        try {
            transfer=GeckoPrivateDownload.claim(this, offer, body, downloadStore(visit),
                    () -> routeCurrent() && life.locallyCurrent(visit) && source.authorizedDownload(offer),
                    () -> source.cancelDownload(offer), source.downloadLock(),
                    saved -> main.post(() -> {
                        if (current(visit) && backend == source && lastGeneration == offer.generation)
                            ui.notice(saved ? "已保存到本空间私有下载" : "未能确认下载完成；不会自动重试");
                    }));
        } catch (RuntimeException failure) { return false; }
        if (transfer == null) return false;
        pendingDownload=transfer;
        try {
            String size=offer.length < 0 ? "长度未确认，最多32 MiB" : offer.length + " 字节（最多32 MiB）";
            AlertDialog dialog = new AlertDialog.Builder(this).setTitle("保存这次网页响应？")
                    .setMessage("实际 HTTPS 响应来源：" + offer.origin + "\n" + size +
                            "\n浏览器未提供可核实的发起页面/手势归属。只在你确认后保存到当前账号私有目录，以本机生成的文件名保留；不会打开外部应用或自动导出。")
                    .setNegativeButton("拒绝", null).setPositiveButton("保存到本空间", null).create();
            showModal(dialog, null);
            Button yes=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            yes.setFilterTouchesWhenObscured(true);
            yes.setOnClickListener(v -> {
                if (pendingDownload != transfer || !ownsModal(dialog,visit) ||
                        backend != source || lastGeneration != offer.generation ||
                        !source.approveDownload(offer)) {
                    closeModal();
                    return;
                }
                pendingDownload=null;
                if (downloadTimeout != null) main.removeCallbacks(downloadTimeout);
                downloadTimeout=null;
                try {
                    closeModal();
                    if (!transfer.start()) transfer.cancel();
                } catch (RuntimeException failure) { transfer.cancel(); }
            });
            downloadTimeout=() -> { if (pendingDownload == transfer && modal == dialog) closeModal(); };
            if (!main.postDelayed(downloadTimeout,20000L)) closeModal();
        } catch (RuntimeException failure) {
            if (pendingDownload == transfer) pendingDownload=null;
            transfer.cancel();
            try { closeModal(); } catch (RuntimeException ignored) {}
        }
        return true; // stream ownership transferred even if safe UI presentation failed
    }
    private void cancelPendingDownload() {
        if (downloadTimeout != null) main.removeCallbacks(downloadTimeout);
        downloadTimeout=null;
        GeckoPrivateDownload pending=pendingDownload;
        pendingDownload=null;
        if (pending != null) pending.cancel();
    }
    private void cancelDownload() {
        GeckoPrivateDownload active=GeckoPrivateDownload.activeFor(this);
        if (active != null) active.cancel();
        if (pendingDownload != null) cancelPendingDownload();
    }
    private void showDownloads(GeckoHostLifecycle.Visit visit) {
        if (!free(visit)) return;
        LinearLayout body=ui.box(false,18);
        ui.add(body,ui.text("本空间已完整保存的私有文件。导出会关闭当前网页，再由你选择系统保存位置并确认。不会自动导出、分享或打开。",13,ui.muted,false),6);
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("本空间私有下载").setView(scroll)
                .setPositiveButton("关闭",null).create();
        try {
            java.util.List<DownloadStore.Item> files=downloadStore(visit).list();
            if (!current(visit)) return;
            for (DownloadStore.Item item:files)
                ui.add(body,ui.button(item.title()+" · "+item.size+" 字节 · 导出…",false,
                        v -> askExport(dialog,visit,item)),8);
            if (files.isEmpty()) ui.add(body,ui.text("暂时没有完整文件",14,ui.muted,false),8);
        } catch (IOException | RuntimeException unavailable) { ui.notice("本空间下载资料不可用");return; }
        showModal(dialog,body);
    }

    private int reserveExportCode() {
        synchronized (GeckoHostActivity.class) {
            // Never recycle an Android result request code across Activity/process recreation.
            // Only the small counter is persistent; never the picker ticket, selected URI or file.
            SharedPreferences prefs=getSharedPreferences("gecko-export-codes",MODE_PRIVATE);
            int code=prefs.getInt("next",GeckoExportPlan.FIRST_CODE);
            int next=GeckoExportPlan.nextCode(code);
            if(!prefs.edit().putInt("next",next).commit()) throw new IllegalStateException("export code unavailable");
            return code;
        }
    }

    private void askExport(AlertDialog list,GeckoHostLifecycle.Visit visit,DownloadStore.Item item) {
        if(!ownsModal(list,visit) || item==null || exportPlan.current()!=null) return;
        if(GeckoPrivateDownload.activeFor(this)!=null || EXPORT_WORKER.get()!=null) {
            ui.notice("请先等待或取消当前文件传输");return;
        }
        closeModal();
        if(!current(visit)) return;
        AlertDialog d=new AlertDialog.Builder(this).setTitle("导出此完整文件？")
                .setMessage(item.title()+" · "+item.size+" 字节\n将先关闭当前网页、退役浏览租约，再打开系统文档选择器。返回后还需确认写入；不会自动打开网页。")
                .setNegativeButton("取消",null).setPositiveButton("关闭网页并选择位置",null).create();
        showModal(d,null);
        Button yes=d.getButton(AlertDialog.BUTTON_POSITIVE);
        yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if(!ownsModal(d,visit) || GeckoPrivateDownload.activeFor(this)!=null || EXPORT_WORKER.get()!=null) return;
            try { downloadStore(visit).verifyExport(item,()->current(visit)); }
            catch(IOException | RuntimeException changed){ui.notice("原文件已无法核实，未打开选择器");closeModal();return;}
            Spaces.Entry entry=visit.lease.entry;
            closeModal();endVisit(false,true,false); // no Gecko runtime visit or prior lease survives picker
            if(!life.maySelect() || life.blocked() || backend!=null) { renderHall();return; }
            GeckoExportPlan.Ticket ticket=null;
            try {
                ticket=exportPlan.begin(entry,item,reserveExportCode());
                if(ticket==null) throw new IllegalStateException("no export ticket");
                renderHall();
                Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE,item.title());
                exportPlan.launched(ticket); // a failed launch may still leave a provider-created document
                startActivityForResult(intent,ticket.code);
                final GeckoExportPlan.Ticket expected=ticket;
                exportTimeout=() -> {
                    if(exportPlan.current()!=expected) return;
                    cancelExport(true);endVisit(false,true,true);
                };
                if(!main.postDelayed(exportTimeout,300000L)) {cancelExport(true);renderHall();}
            } catch(RuntimeException unavailable) {
                cancelExport(true);ui.notice("系统文档选择器不可用");renderHall();
            }
        });
    }

    private boolean grantedExport(Uri uri) {
        return uri!=null && "content".equals(uri.getScheme()) && uri.getUserInfo()==null &&
                uri.getFragment()==null && DocumentsContract.isDocumentUri(this,uri) &&
                !DocumentsContract.isTreeUri(uri) && checkUriPermission(uri,Process.myPid(),Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED;
    }

    private boolean emptyExport(Uri uri) {
        if(!grantedExport(uri)) return false;
        // Do not silently truncate an existing/non-empty or unverifiable document.
        // The provider may refuse size metadata; in that case no write is attempted.
        try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.SIZE},null,null,null)) {
            return c!=null && c.moveToFirst() && c.getColumnIndex(OpenableColumns.SIZE)>=0 &&
                    !c.isNull(c.getColumnIndex(OpenableColumns.SIZE)) &&
                    c.getLong(c.getColumnIndex(OpenableColumns.SIZE))==0 && !c.moveToNext();
        } catch(RuntimeException unavailable) { return false; }
    }

    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        super.onActivityResult(requestCode,resultCode,data);
        GeckoExportPlan.Ticket ticket=exportPlan.waitingCode(requestCode);
        if(ticket==null) return;
        boolean accepted=false;
        try {
            Uri selected=data==null?null:data.getData();
            ClipData clip=data==null?null:data.getClipData();
            boolean single=clip==null || (clip.getItemCount()==1 && selected!=null &&
                    selected.equals(clip.getItemAt(0).getUri()));
            accepted=resultCode==Activity.RESULT_OK && data!=null && single &&
                    (data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)!=0 &&
                    grantedExport(selected) && exportPlan.select(ticket,selected);
        } catch(RuntimeException unavailable) { /* reject invalid or stale grants */ }
        if(!accepted) cancelExport(true);
        if(life!=null && life.visible() && life.visit()==null) renderHall();
    }

    private void renderExportStage(LinearLayout cards) {
        GeckoExportPlan.Ticket ticket=exportPlan.current();
        if(ticket==null) return;
        ui.add(cards,ui.text("导出 · 账号 "+ticket.entry.slot+" · "+ticket.file.title(),16,ui.ink,true),10);
        if(exportPlan.waiting()) ui.add(cards,ui.text("等待系统文档选择器。浏览网页已关闭。",14,ui.muted,false),8);
        else if(exportPlan.returned(ticket)) {
            ui.add(cards,ui.text("系统已返回一个保存位置，仍未写入。请核对文件。",14,ui.muted,false),8);
            ui.add(cards,ui.button("确认导出到已选择位置",true,v -> confirmExport(ticket)),8);
        } else ui.add(cards,ui.text("文件专用处理，不会启动浏览器。",14,ui.muted,false),8);
        ui.add(cards,ui.button("取消导出",false,v -> {
            if(exportPlan.current()==ticket){cancelExport(true);endVisit(false,true,true);}
        }),8);
    }

    private void confirmExport(GeckoExportPlan.Ticket ticket) {
        if(!exportPlan.returned(ticket) || !life.maySelect() || modal!=null || !hasWindowFocus() || backend!=null) return;
        Object raw=ticket.destination();
        if(!(raw instanceof Uri)) {cancelExport(true);renderHall();return;}
        Uri destination=(Uri)raw;
        if(!grantedExport(destination)) {cancelExport(true);renderHall();return;}
        AlertDialog d=new AlertDialog.Builder(this).setTitle("写入已选择的文档？")
                .setMessage("从账号 "+ticket.entry.slot+" 的私有目录核对并保存 "+ticket.file.title()+
                        "（"+ticket.file.size+" 字节）。只写你选择的文档；取消或中断时系统目标可能为空或不完整，不自动删除或重试。")
                .setNegativeButton("取消",null).setPositiveButton("确认写入",null).create();
        exportConfirmation=ticket;showModal(d,null);
        Button yes=d.getButton(AlertDialog.BUTTON_POSITIVE);yes.setFilterTouchesWhenObscured(true);
        yes.setOnClickListener(v -> {
            if(modal!=d || exportConfirmation!=ticket || !d.isShowing() || !life.maySelect() ||
                    !exportPlan.returned(ticket) || !grantedExport(destination) || backend!=null) {
                closeModal();renderHall();return;
            }
            exportConfirmation=null;
            if(!exportPlan.approve(ticket,destination)){closeModal();cancelExport(true);renderHall();return;}
            closeModal();
            if(!EXPORT_WORKER.compareAndSet(null,ticket)) {cancelExport(true);renderHall();return;}
            // Only an idle registry can obtain a new FILE-ONLY lease. It is not the old browser lease.
            renderHall();
            final GeckoHostLifecycle.Visit fileVisit;
            try { fileVisit=life.enterFile(ticket.entry); }
            catch(IOException | RuntimeException occupied){
                EXPORT_WORKER.compareAndSet(ticket,null);cancelExport(true);renderHall();return;
            }
            try {
                DownloadStore store=downloadStore(fileVisit);
                Thread worker=new Thread(() -> {
                    boolean saved=false;
                    try {
                        saved=GeckoFileExport.write(exportPlan,ticket,store,
                                () -> life.locallyCurrent(fileVisit) && spaces.current(fileVisit.lease),
                                new GeckoFileExport.Destination() {
                                    @Override public boolean empty() { return emptyExport(destination); }
                                    @Override public java.io.OutputStream open() throws IOException {
                                        if(!grantedExport(destination)) throw new IOException("expired selected document");
                                        return getContentResolver().openOutputStream(destination,"w");
                                    }
                                });
                    } finally {
                        EXPORT_WORKER.compareAndSet(ticket,null);
                        final boolean done=saved;
                        main.post(() -> {
                            if(life.visit()==fileVisit) endVisit(false,true,false);
                            String notice=exportPlan.finish(ticket,done && !life.blocked());
                            if(notice!=null) {
                                clearExportTimeout();ui.notice(notice);
                                if(life.visible() && life.visit()==null) renderHall();
                            }
                        });
                    }
                },"paws-gecko-user-export");
                worker.setDaemon(true);worker.start();
            } catch(RuntimeException failure) {
                EXPORT_WORKER.compareAndSet(ticket,null);cancelExport(true);
                endVisit(false,true,true);
            }
        });
    }

    private void clearExportTimeout() {
        if(exportTimeout!=null) main.removeCallbacks(exportTimeout);
        exportTimeout=null;
    }
    private void cancelExport(boolean notice) {
        clearExportTimeout();exportConfirmation=null;
        String warning=exportPlan.cancel(exportPlan.current());
        if(notice && warning!=null && ui!=null) ui.notice(warning);
    }
    // Picker pause may keep only the exact local plan in this Activity, not a browser
    // or file lease; returned/confirmed/working operations are invalidated on any new pause.
    private void pauseExport() {
        if(!exportPlan.waiting()) cancelExport(true);
    }

    @Override public void onUnsupported(String capability) {
        if (foreground()) ui.notice("不满足当前私有下载条件，已拒绝");
    }

    @Override public void onLoadError(String attemptedOrigin) {
        if (!foreground() || backend==null)return;
        GeckoBrowserState.Snapshot s=backend.snapshot();
        if(s!=null && s.loadDisplay.phase==GeckoLoadFeedback.Phase.FAILED)
            ui.notice("引擎报告加载失败；不会改变证书验证");
    }

    @Override public void onClosed(boolean clean) {
        if (closing || life == null) return;
        if (opening) { openingClosed = true; return; }
        endVisit(true, clean, true);
    }

    private void clock(GeckoHostLifecycle.Visit visit) {
        if (!free(visit)) return;
        AlertDialog dialog = ClockPanel.show(ui, spaces, visit.lease, d ->
                LocalTools.currentDialog(modal, d, d.isShowing(), routeCurrent() && life.locallyCurrent(visit) && !closing));
        trackModal(dialog); // already shown; initial conversion has no preference write
    }

    private void translate(GeckoHostLifecycle.Visit visit) {
        if (!free(visit) || lastGeneration < 0) return;
        final long generation = lastGeneration;
        final long epoch = ++toolEpoch;
        GeckoManualTranslationPanel panel = new GeckoManualTranslationPanel(ui,
                d -> toolEpoch == epoch && lastGeneration == generation && ownsModal(d, visit),
                (d, render) -> renderTranslation(visit, generation, epoch, d, render));
        translation = panel;
        try { showModal(panel.dialog, panel.body); }
        catch (RuntimeException unavailable) {
            closeModal();
            ui.notice("未能打开手动翻译");
        }
    }

    private boolean renderTranslation(GeckoHostLifecycle.Visit visit, long generation, long epoch,
                                      AlertDialog dialog, Runnable render) {
        try {
            spaces.whileActive(visit.lease, () -> {
                if (toolEpoch != epoch || lastGeneration != generation || !locallyOwnsModal(dialog, visit))
                    throw new IOException("expired translation");
                render.run(); // Output TextView only; never acquire registry or call service in this closure.
            });
            return true;
        } catch (IOException | RuntimeException unavailable) {
            if (modal == dialog) closeModal();
            return false;
        }
    }

    private void unsupported(GeckoHostLifecycle.Visit visit) {
        if (!free(visit)) return;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("功能与验收边界")
                .setMessage("基础 HTTPS 浏览、本机工具和手动文本翻译；明确确认后的本空间私有下载及用户主动外导源码已接入，尚需真机验证。内置词条不需模型；Android 系统模型和服务网络行为尚未验收。网站权限、文件上传下载、网页选文翻译、密码管理、扩展和真实存储隔离尚未完成设备验收或迁移；代理要求只能暂停网页，不能保证阻断已发出或引擎后台网络；代理不可用。不提供授权或登录自动化。")
                .setPositiveButton("关闭", null).create();
        showModal(dialog, null);
    }

    private void showNotes(GeckoHostLifecycle.Visit visit) {
        if (!free(visit)) return;
        LinearLayout body = ui.box(false, 16);
        ui.add(body, ui.text("仅手动输入本机备注，不读取网页或填写登录信息。复制会写入系统剪贴板，其他获准应用可能读取。", 14, ui.muted, false), 0);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("账号 " + visit.lease.entry.slot + " · 邮箱备注")
                .setView(body).setNegativeButton("关闭", null).create();
        String[] names = {"新增或编辑", "显示 15 秒", "复制备注", "清除备注"};
        NoteAction[] actions = NoteAction.values();
        for (int i = 0; i < actions.length; i++) {
            final NoteAction action = actions[i];
            ui.add(body, ui.button(names[i], false, v -> {
                if (!ownsModal(dialog, visit)) return;
                closeModal();
                prepareNote(visit, action);
            }), 6);
        }
        showModal(dialog, body);
    }

    private void prepareNote(GeckoHostLifecycle.Visit visit, NoteAction action) {
        // Action came from an owned native modal. Focus may return asynchronously.
        if (!current(visit) || noteLoading || modal != null) return;
        long epoch = ++toolEpoch;
        noteLoading = true;
        new Thread(() -> {
            try {
                EmailNote note = new EmailNote(getNoBackupFilesDir(), spaces, visit.lease);
                if (!spaces.current(visit.lease)) throw new IOException("expired note");
                SecretKey key = action == NoteAction.CLEAR || (!note.present() && action != NoteAction.EDIT) ?
                        null : VaultKey.forNote(visit.lease.entry.id, action == NoteAction.EDIT && !note.present());
                main.post(() -> notePrepared(visit, action, epoch, note, key));
            } catch (IOException | GeneralSecurityException | RuntimeException unavailable) {
                main.post(() -> {
                    if (toolEpoch != epoch || !current(visit)) return;
                    noteLoading = false;
                    ui.notice("本机备注不可用");
                });
            }
        }, "gecko-local-note").start();
    }

    private void notePrepared(GeckoHostLifecycle.Visit visit, NoteAction action, long epoch,
                              EmailNote note, SecretKey key) {
        if (toolEpoch != epoch || !noteLoading || !current(visit)) return;
        noteLoading = false;
        if (modal != null || !hasWindowFocus()) {
            ui.notice("请返回当前空间后重试");
            return;
        }
        if (!note.present() && action != NoteAction.EDIT) { ui.notice("尚未添加本机邮箱备注"); return; }
        try {
            switch (action) {
                case EDIT: editNote(visit, note, key); break;
                case SHOW: revealNote(visit, note, key); break;
                case COPY:
                    // EmailNote holds the exact registry lease while delivering; use a local-only check here.
                    note.deliver(key, value -> {
                        if (toolEpoch != epoch || modal != null || !routeCurrent() || !life.locallyCurrent(visit) ||
                                closing || !hasWindowFocus()) throw new IllegalStateException("expired copy");
                        ClipData clip = ClipData.newPlainText("OmniPaws 本机备注", value);
                        PersistableBundle sensitive = new PersistableBundle();
                        sensitive.putBoolean("android.content.extra.IS_SENSITIVE", true);
                        clip.getDescription().setExtras(sensitive);
                        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                        if (clipboard == null) throw new IllegalStateException("clipboard unavailable");
                        clipboard.setPrimaryClip(clip);
                    });
                    ui.notice("已复制本机邮箱备注");
                    break;
                case CLEAR: clearNote(visit, note); break;
            }
        } catch (IOException | GeneralSecurityException | RuntimeException failure) {
            closeModal();
            ui.notice("未能完成本机备注操作");
        }
    }

    private void editNote(GeckoHostLifecycle.Visit visit, EmailNote note, SecretKey key)
            throws IOException, GeneralSecurityException {
        LinearLayout body = ui.box(false, 16);
        EditText draft = ui.field("仅本机邮箱备注");
        draft.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        draft.setSingleLine(true);
        draft.setFilterTouchesWhenObscured(true);
        draft.setTextClassifier(android.view.textclassifier.TextClassifier.NO_OP);
        ui.add(body, draft, 0);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("账号 " + visit.lease.entry.slot + " · 编辑备注")
                .setView(body).setPositiveButton("保存", null).setNegativeButton("取消", null).create();
        noteDraft = draft;
        showModal(dialog, body);
        if (note.present()) note.deliver(key, value -> {
            if (!locallyOwnsModal(dialog, visit)) throw new IllegalStateException("expired editor");
            draft.setText(value); // already visible secure dialog; no registry reentry
        });
        Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setFilterTouchesWhenObscured(true);
        save.setOnClickListener(v -> {
            if (!ownsModal(dialog, visit)) return;
            String next = draft.getText().toString().trim();
            if (!EmailNote.valid(next)) { draft.setError("请输入有效的邮箱备注"); return; }
            try {
                note.save(key, next);
                closeModal();
                ui.notice("已保存本机备注");
            } catch (IOException | GeneralSecurityException | RuntimeException failure) {
                closeModal();
                ui.notice("未能确认备注保存");
            }
        });
    }

    private void revealNote(GeckoHostLifecycle.Visit visit, EmailNote note, SecretKey key)
            throws IOException, GeneralSecurityException {
        LinearLayout body = ui.box(false, 16);
        TextView text = ui.text("", 16, ui.ink, false);
        text.setSaveEnabled(false);
        text.setTextIsSelectable(false);
        ui.add(body, text, 0);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("账号 " + visit.lease.entry.slot + " · 本机备注")
                .setView(body).setPositiveButton("遮挡", null).create();
        revealedNote = text;
        showModal(dialog, body);
        note.deliver(key, value -> {
            if (!locallyOwnsModal(dialog, visit)) throw new IllegalStateException("expired display");
            text.setText(value);
        });
        noteHide = () -> { if (modal == dialog) closeModal(); };
        main.postDelayed(noteHide, REVEAL_MS);
    }

    private void clearNote(GeckoHostLifecycle.Visit visit, EmailNote note) {
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("清除本机邮箱备注？")
                .setMessage("仅移除账号 " + visit.lease.entry.slot + " 这条本机备注，不删除账号、登录或系统剪贴板。")
                .setPositiveButton("清除", null).setNegativeButton("取消", null).create();
        showModal(dialog, null);
        Button clear = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        clear.setFilterTouchesWhenObscured(true);
        clear.setOnClickListener(v -> {
            if (!ownsModal(dialog, visit)) return;
            try {
                note.remove();
                closeModal();
                ui.notice("本机备注已清除");
            } catch (IOException | RuntimeException unavailable) {
                closeModal();
                ui.notice("未能确认清除");
            }
        });
    }

    private boolean locallyOwnsModal(AlertDialog dialog, GeckoHostLifecycle.Visit visit) {
        return routeCurrent() && modal == dialog && dialog.isShowing() && !closing && life.locallyCurrent(visit);
    }

    private boolean ownsModal(AlertDialog dialog, GeckoHostLifecycle.Visit visit) {
        return locallyOwnsModal(dialog, visit) && life.current(visit);
    }

    private void trackModal(AlertDialog dialog) {
        modal = dialog;
        if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d -> { if (modal == d) closeModal(); });
    }

    private void showModal(AlertDialog dialog, View protectedBody) {
        if (protectedBody != null) ui.protect(dialog, protectedBody);
        trackModal(dialog);
        dialog.show();
    }

    private void closeModal() {
        cancelToolHandoff();
        boolean cancelledExportDialog=exportConfirmation!=null;
        if(cancelledExportDialog){cancelExport(true);}
        cancelPermissionRead();
        cancelPendingDownload();
        toolEpoch++;
        if (route != null) route.dismissPrompt();
        noteLoading = false;
        GeckoManualTranslationPanel priorTranslation = translation;
        translation = null;
        if (priorTranslation != null) priorTranslation.close();
        if (noteHide != null) main.removeCallbacks(noteHide);
        noteHide = null;
        if (noteDraft != null) noteDraft.getText().clear();
        if (revealedNote != null) revealedNote.setText("");
        noteDraft = null;
        revealedNote = null;
        Consumer<Boolean> pending = navigationAnswer;
        navigationAnswer = null;
        navigationQuestion = null;
        AlertDialog old = modal;
        modal = null;
        if (old != null) {
            old.setOnDismissListener(null);
            old.dismiss();
        }
        if (pending != null) pending.accept(false);
        if(cancelledExportDialog && life!=null && life.visible() && life.visit()==null && !closing)
            renderHall();
    }

    private void endVisit(boolean alreadyClosed, boolean clean, boolean redraw) {
        if (life == null || closing) return;
        routePermit = null;
        cancelDownload();
        GeckoHostLifecycle.Visit oldVisit = life.beginClose(); // local UI/delegate identity invalidated first
        closing = true;
        boolean closed = clean;
        try {
            try { closeLobby(); } catch (RuntimeException unavailable) { closed = false; }
            try { closeModal(); } catch (RuntimeException unavailable) { closed = false; }
            GeckoBrowserBackend old = backend;
            backend = null;
            if (old != null && !alreadyClosed) {
                try { closed = old.close() && closed; }
                catch (RuntimeException | LinkageError unavailable) { closed = false; }
            }
            if (viewport != null) viewport.removeAllViews();
            if (address != null) address.setText("");
        } finally {
            if (oldVisit != null) life.finishClose(oldVisit, closed);
            viewport = null;
            address = null;
            reported = status = null;
            fold = back = forward = reload = stop = null;
            progress = null;
            lastGeneration = -1L;
            lastLocation = null;
            closing = false;
        }
        if (redraw && life.visible() && !isFinishing()) renderHall();
    }
}
