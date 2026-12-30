package com.omnigate.integrated;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Human-readable, single-launcher API console. Original GeckoView remains untouched.
 * Starts local 8787 inside app process explicitly; optional foreground service for
 * background lifetime. No automatic provider-level network launch.
 */
public final class CompatSettingsActivity extends Activity {
    private static final String LOCAL_URL = "http://127.0.0.1:8787/v1";
    static final String EXTRA_TIMEZONE_ADDON_URL =
        "com.omnigate.integrated.extra.TIMEZONE_ADDON_URL";
    static final String EXTRA_PASSWORD_MODE="com.omnigate.integrated.extra.PASSWORD_MODE";
    private static final int VAULT_AUTH=557;
    private boolean passwordMode;
    private Runnable pendingVaultAuthentication;
    void requestVaultAuthentication(Runnable action){
        if(!passwordMode||isFinishing()||isDestroyed()||pendingVaultAuthentication!=null)return;
        android.app.KeyguardManager lock=getSystemService(android.app.KeyguardManager.class);
        if(lock==null||!lock.isDeviceSecure())return;
        Intent verify=lock.createConfirmDeviceCredentialIntent("解锁独立密码库","仅用于本机身份验证，不使用系统密码管理器");
        if(verify==null)return;
        pendingVaultAuthentication=action;
        try{startActivityForResult(verify,VAULT_AUTH);}
        catch(RuntimeException failure){pendingVaultAuthentication=null;toast("锁屏验证无法启动");}
    }
    private boolean openPasswordMode(){
        if(!getIntent().getBooleanExtra(EXTRA_PASSWORD_MODE,false))return false;
        passwordMode=true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout root=vertical();root.setPadding(dp(18),dp(20),dp(18),dp(20));
        root.setBackgroundColor(0xFFF4F6FC);
        margin(root,text("独立密码管理中心",24,0xFF342B58,true),12);
        margin(root,text("按已初始化账号空间隔离；需要设备锁屏验证。原生保存与填充须明确授权；不使用系统密码库或上传密码。",14,0xFF586080,false),12);
        Button choose=button(root,"选择账号空间",true);
        choose.setOnClickListener(v->LocalPasswordCenter.pick(this));
        Button close=button(root,"返回",false);close.setOnClickListener(v->finish());
        setContentView(root);
        String fillToken=getIntent().getStringExtra("vault_fill_token");
        if(fillToken!=null){
            root.post(()->LocalPasswordCenter.consumeNativeFill(this,fillToken));
            return true;
        }
        String saveToken=getIntent().getStringExtra("vault_save_token");
        if(saveToken!=null){
            root.post(()->LocalPasswordCenter.consumeNativeSave(this,saveToken));
            return true;
        }
        String provider=getIntent().getStringExtra("vault_provider");
        int slot=getIntent().getIntExtra("vault_slot",-1);
        String expected=getIntent().getStringExtra("vault_expected_owner");
        if(provider!=null&&slot>=0)root.post(()->LocalPasswordCenter.show(this,provider,slot,expected));
        return true;
    }
    private static final int PICK_DOCUMENT = 556;
    private static final int MAX_FILE_BYTES = 8 * 1024 * 1024;
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextView serviceState, healthState, uploadState, replyState, publicStatus;
    private boolean timezoneAddonMode;
    private boolean foxAddonMode;

    // Dedicated settings context only. Never use a provider/account/guest context ID.
    // Persist before opening the session; failed writes must not silently create ephemeral choices.
    private synchronized String sharedFoxSettingsContext(){
        android.content.SharedPreferences p=getApplicationContext()
            .getSharedPreferences("og_fox_settings_context_v1",Context.MODE_PRIVATE);
        String id=p.getString("context_id",null);
        if(AccountBrowserSlots.validContextId(id))return id;
        id=AccountBrowserSlots.newContextId();
        if(!p.edit().putString("context_id",id).commit())
            throw new IllegalStateException("FOX_SETTINGS_CONTEXT_WRITE_FAILED");
        return id;
    }
    private Object timezoneAddonSession, timezoneAddonView, timezoneAddonTextInput;
    private java.util.concurrent.atomic.AtomicReference<android.app.AlertDialog>
        timezoneAddonChoiceDialog;
    private EditText upstreamKey, publicKey, relayKey, relayBaseUrl, prompt;
    private Spinner models;
    private TextView localBadge, upstreamBadge, upstreamGuide;
    private MainAccountRequestGuard.Ticket pendingPicker;
    private volatile MainAccountRequestGuard.Ticket selectedOwner;
    private boolean attachmentSending;
    private Uri selectedUri;
    private String selectedName;
    private String selectedMime;
    private boolean lastHealthOk = false;

    private int dp(int n) {
        return (int)(getResources().getDisplayMetrics().density * n + 0.5f);
    }

    private GradientDrawable background(int fill, int radius, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        if (border != 0) d.setStroke(dp(1), border);
        return d;
    }

    private LinearLayout vertical() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(OmniGateAppLanguage.tr(this,value));
        v.setTextColor(color);
        v.setTextSize(size);
        if (bold) v.setTypeface(null, Typeface.BOLD);
        return v;
    }

    private void margin(LinearLayout parent, View child, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                -1, -2);
        p.bottomMargin = dp(bottom);
        parent.addView(child, p);
    }

    private LinearLayout panel(LinearLayout page, String title, String subtitle) {
        LinearLayout p = vertical();
        p.setBackground(background(Color.WHITE, 18, 0xFFE6E8F2));
        p.setPadding(dp(14), dp(15), dp(14), dp(14));
        margin(page, p, 12);
        margin(p, text(title, 17, 0xFF1D2442, true), 4);
        margin(p, text(subtitle, 12, 0xFF697187, false), 10);
        return p;
    }

    private Button button(LinearLayout parent, String label, boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(OmniGateAppLanguage.tr(this,label));
        b.setTextSize(13);
        b.setTextColor(primary ? Color.WHITE : 0xFF3D49AE);
        b.setBackground(background(primary ? 0xFF4B43DA : 0xFFEBEEFF, 14, 0));
        b.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(43));
        p.bottomMargin = dp(8);
        parent.addView(b, p);
        return b;
    }

    private LinearLayout rowButtons(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        margin(parent, r, 7);
        return r;
    }

    private Button rowButton(LinearLayout row, String label, boolean primary) {
        Button b = new Button(this);
        b.setText(OmniGateAppLanguage.tr(this,label));
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setTextColor(primary ? Color.WHITE : 0xFF3948AB);
        b.setBackground(background(primary ? 0xFF5144E8 : 0xFFF1F2FE, 12, 0));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1);
        p.rightMargin = dp(5);
        row.addView(b, p);
        return b;
    }

    private TextView statusBadge(LinearLayout parent, String label) {
        TextView b = text(label, 12, 0xFF3D4381, true);
        b.setPadding(dp(12), dp(9), dp(12), dp(9));
        b.setBackground(background(0xFFF2F3FA, 12, 0));
        margin(parent, b, 6);
        return b;
    }

    private EditText field(LinearLayout parent, String label, String value, boolean secret) {
        margin(parent, text(label, 12, 0xFF3A405A, true), 4);
        EditText e = new AccountInput(this,()->!isFinishing()&&!isDestroyed());
        e.setSingleLine(true);
        e.setTextSize(14);
        e.setTextColor(0xFF252A41);
        e.setBackground(background(0xFFF3F5FA, 12, 0xFFE5E9F2));
        e.setPadding(dp(14), dp(9), dp(14), dp(9));
        if (secret) e.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (value != null) e.setText(value);
        margin(parent, e, 10);
        return e;
    }

    /** Explicit reveal/copy controls: no secret in logs or /health.
     * Clipboard sharing occurs ONLY after tapping Copy.
     */
    private void addKeyControls(LinearLayout panel, EditText field, String keyType) {
        LinearLayout actions = rowButtons(panel);
        Button reveal = rowButton(actions, "显示", false);
        Button copySaved = rowButton(actions, "复制已保存", false);
        reveal.setOnClickListener(v -> {
            boolean hidden = field.getTransformationMethod()!=null;
            int selection=field.getSelectionStart();
            field.setTransformationMethod(hidden?null:
                PasswordTransformationMethod.getInstance());
            reveal.setText(hidden?"隐藏":"显示");
            if(selection>=0)field.setSelection(
                Math.min(selection,field.length()));
        });
        copySaved.setOnClickListener(v -> {
            String saved = "public".equals(keyType)
                ? GatewayApp.apiKey()
                : "upstream".equals(keyType)
                ? GatewayApp.upstreamApiKey()
                : GatewayApp.relayKey();
            if(saved==null || saved.isEmpty()){
                toast("没有已保存的 Key；上游留空时读取原版保存的 Key");
                return;
            }
            ClipboardManager cb=(ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
            if(cb==null){toast("无法访问系统剪贴板");return;}
            cb.setPrimaryClip(AccountInput.sensitiveClip(
                "OmniGate 已保存密钥",saved));
            toast("已复制已保存的 Key；剪贴板属于敏感数据，请及时清理");
        });
    }

    /** Defaults remain disabled; this is a personal guard, NOT a platform cap. */
    private void showApiHourlyPicker(){
        final String[] providers={"deepseek","glm","chatgpt","grok","claude"};
        final String[] names={"DeepSeek 网页适配","GLM 网页适配","ChatGPT 网页适配",
            "Grok 网页适配","Claude 官方 API"};
        new android.app.AlertDialog.Builder(this)
            .setTitle("本地 API · 滚动每小时请求预算")
            .setItems(names,(dialog,which)->showApiHourlyEditor(providers[which],names[which]))
            .setNegativeButton("取消",null).show();
    }
    private void showApiHourlyEditor(String provider,String display){
        LinearLayout content=vertical();
        content.setPadding(dp(18),dp(8),dp(18),0);
        TextView guide=text("只限制此应用经 8787 实际提交的请求，"+
            "不代表该平台每小时安全额度。默认关闭(0)，与官方 Token/RPM/TPM 限流独立。"+
            "设置后开始累计滚动60分钟请求，失败尝试可能占用本地次数。",12,0xFF53627F,false);
        margin(content,guide,8);
        EditText official=new EditText(this);
        official.setInputType(InputType.TYPE_CLASS_NUMBER);
        official.setSingleLine(true);
        official.setHint("官方明确公布的每小时请求额度（可空）");
        margin(content,official,6);
        EditText custom=new EditText(this);
        custom.setInputType(InputType.TYPE_CLASS_NUMBER);
        custom.setSingleLine(true);
        custom.setHint("本地小时请求上限 0–500（0=关闭）");
        int prior=LocalHourlyApiQuota.limit(this,provider);
        custom.setText(Integer.toString(prior));
        margin(content,custom,7);
        TextView used=text("本地记录："+LocalHourlyApiQuota.used(this,provider,
            System.currentTimeMillis())+" 次/最近60分钟",12,0xFF56627D,true);
        margin(content,used,4);
        new android.app.AlertDialog.Builder(this)
            .setTitle(display+" · 个人请求预算")
            .setView(content)
            .setNegativeButton("取消",null)
            .setNeutralButton("应用80%建议",(d,w)->{
                try{
                    int ref=Integer.parseInt(official.getText().toString().trim());
                    if(ref<2||ref>100000)throw new IllegalArgumentException("reference");
                    int suggested=(int)Math.min(LocalHourlyApiQuota.MAX_LIMIT,ref*80L/100L);
                    LocalHourlyApiQuota.setLimit(this,provider,suggested);
                    toast(display+" 本地请求预算："+suggested+" 次/小时");
                }catch(RuntimeException invalid){
                    toast("需要你确认并输入官方每小时请求额度；不能从每日或 RPM 猜测");
                }
            })
            .setPositiveButton("保存自定义",(d,w)->{
                try{
                    int value=Integer.parseInt(custom.getText().toString().trim());
                    LocalHourlyApiQuota.setLimit(this,provider,value);
                    toast(display+(value==0?" 本地小时上限已关闭":
                        " 本地小时上限："+value+" 次"));
                }catch(RuntimeException invalid){
                    toast("无效额度：填写 0–500 次/滚动60分钟");
                }
            }).show();
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    /**
     * OGTZ07: display the signed WebExtension settings in this Activity's
     * own window. This avoids a GeckoView nested in AlertDialog, which can
     * lose Android's served-view/InputConnection state on Android 16/OEM IMEs.
     */
    private boolean openTimezoneAddonActivityMode(){
        Intent launch=getIntent();
        String url=launch==null?null:launch.getStringExtra(EXTRA_TIMEZONE_ADDON_URL);
        if(url==null)return false;
        timezoneAddonMode=true;
        final boolean foxOptions=url.matches("moz-extension://[a-fA-F0-9-]{36}/content/(options|popup)[.]html");
        foxAddonMode=foxOptions;
        if(!foxOptions&&(!url.startsWith("moz-extension://")||
            !url.endsWith("/frontend/popup.html"))){
            Toast.makeText(this,"插件设置地址无效",Toast.LENGTH_LONG).show();
            finish();
            return true;
        }
        getWindow().clearFlags(
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        getWindow().setSoftInputMode(
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE |
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED);
        getWindow().setStatusBarColor(0xFF1E1E2E);
        getWindow().setNavigationBarColor(0xFF1E1E2E);
        try{
            Object runtime=GeckoTimezoneAddonUi.originalRuntime();
            Class<?> b=Class.forName("org.mozilla.geckoview.GeckoSessionSettings$Builder");
            Object builder=b.getConstructor().newInstance();
            b.getMethod("contextId",String.class).invoke(builder,
                foxOptions?sharedFoxSettingsContext():AccountBrowserSlots.newContextId());
            b.getMethod("userAgentMode",int.class).invoke(builder,0);
            b.getMethod("viewportMode",int.class).invoke(builder,0);
            Object settings=b.getMethod("build").invoke(builder);
            Class<?> gs=Class.forName("org.mozilla.geckoview.GeckoSession");
            Class<?> gss=Class.forName("org.mozilla.geckoview.GeckoSessionSettings");
            Class<?> gr=Class.forName("org.mozilla.geckoview.GeckoRuntime");
            Object session=gs.getConstructor(gss).newInstance(settings);
            // Register ownership before any operation that may throw.
            timezoneAddonSession=session;
            timezoneAddonChoiceDialog=new java.util.concurrent.atomic.AtomicReference<>();
            GeckoAddonChoicePrompts.install(this,session,timezoneAddonChoiceDialog,foxOptions);
            gs.getMethod("open",gr).invoke(session,runtime);
            Class<?> gv=Class.forName("org.mozilla.geckoview.GeckoView");
            Object gecko=gv.getConstructor(Context.class).newInstance(this);
            timezoneAddonView=gecko;
            gv.getMethod("setSession",gs).invoke(gecko,session);
            View browser=(View)gecko;
            browser.setFocusable(true);
            browser.setFocusableInTouchMode(true);

            LinearLayout page=vertical();
            page.setBackgroundColor(0xFF1E1E2E);
            LinearLayout bar=new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            int pad=dp(12);
            bar.setPadding(pad,pad,pad,pad);
            if(foxOptions){
                getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
                GeckoVaultFormHint.disableSystemAutofill(browser);
            }
            TextView title=text(foxOptions?(url.endsWith("/popup.html")?"FoxyProxy · 全局代理模式":"FoxyProxy · 共享代理设置"):"Timezone Guard · 网页时区设置",17,0xFFCDD6F4,true);
            bar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            Button done=new Button(this);
            done.setAllCaps(false);done.setText("完成");
            done.setOnClickListener(v->finish());
            bar.addView(done,new LinearLayout.LayoutParams(-2,-2));
            page.addView(bar);
            TextView note=text(foxOptions?(url.endsWith("/popup.html")?
                "请使用插件上方全局模式单选项；Tab Proxy 仅用于当前标签。容器选择依赖 Firefox 容器标识，不能视为 OmniPaws 账号空间。PAC 在此 Android 内核不受支持。":
                "编辑代理列表后请使用插件自己的 Save 保存；容器规则尚未验证与 OmniPaws 空间对应。全局代理请返回模式页。仅使用可信代理。"):"输入框由 GeckoView 原生 InputConnection 直接连接系统键盘；"+
                "选择时区后点 Save & Apply。建议保持 Spoof HTTP Headers 关闭。",
                12,0xFFA6ADC8,false);
            note.setPadding(pad,0,pad,pad);
            page.addView(note);
            if(foxOptions){
                final String base=url.substring(0,url.indexOf("/content/")+1);
                LinearLayout tools=new LinearLayout(this);tools.setOrientation(LinearLayout.HORIZONTAL);
                String[] labels={"模式","设置","Log","IP 检测"};
                for(int k=0;k<labels.length;k++){
                    final int index=k;
                    Button tool=new Button(this);tool.setAllCaps(false);tool.setText(labels[k]);
                    tool.setTextSize(12);tool.setMinWidth(0);tool.setMinimumWidth(0);
                    tool.setPadding(0,0,0,0);
                    tools.addView(tool,new LinearLayout.LayoutParams(0,dp(42),1f));
                    tool.setOnClickListener(v->{
                        if(index==3){FoxyProxyDiagnostics.checkIp(this,session);return;}
                        String destination=base+(index==0?"content/popup.html":
                            index==1?"content/options.html":"content/options.html?log");
                        FoxyProxyDiagnostics.load(this,session,destination);
                    });
                }
                page.addView(tools);
                TextView diagnostic=text("代理连接尚未验证。上方 IP 检测与 Log 不依赖插件通知或新标签页。",12,0xFFA6ADC8,false);
                diagnostic.setPadding(pad,0,pad,dp(5));
                page.addView(diagnostic);
                FoxyProxyDiagnostics.install(this,session,diagnostic);
            }
            page.addView(browser,new LinearLayout.LayoutParams(-1,0,1));
            setContentView(page);

            Object input=gs.getMethod("getTextInput").invoke(session);
            timezoneAddonTextInput=input;
            Class<?> delegate=Class.forName(
                "org.mozilla.geckoview.GeckoSession$TextInputDelegate");
            // Explicit null restores GeckoView's built-in IMM forwarding.
            input.getClass().getMethod("setDelegate",delegate)
                .invoke(input,new Object[]{null});
            input.getClass().getMethod("setView",View.class).invoke(input,browser);
            try{gs.getMethod("setActive",boolean.class).invoke(session,true);}
            catch(ReflectiveOperationException ignored){}
            browser.post(()->{
                if(browser.isAttachedToWindow()&&browser.hasWindowFocus()){
                    browser.requestFocus();
                    android.view.inputmethod.InputMethodManager imm=
                        (android.view.inputmethod.InputMethodManager)
                            getSystemService(Context.INPUT_METHOD_SERVICE);
                    if(imm!=null)imm.restartInput(browser);
                }
            });
            if(foxOptions)FoxyProxyDiagnostics.tabActive(session,true);
            gs.getMethod("loadUri",String.class).invoke(session,url);
        }catch(Exception failure){
            Toast.makeText(this,"插件设置页启动失败；账号数据未清理",Toast.LENGTH_LONG).show();
            finish();
        }
        return true;
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        if(openPasswordMode())return;
        GatewayApp.initialize(getApplicationContext());
        if(openTimezoneAddonActivityMode())return;
        getWindow().setStatusBarColor(0xFFF4F6FC);
        getWindow().setNavigationBarColor(0xFFF4F6FC);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        ScrollView scroller = new ScrollView(this);
        scroller.setFillViewport(true);
        scroller.setBackgroundColor(0xFFF4F6FC);
        LinearLayout page = vertical();
        page.setPadding(dp(14), dp(12), dp(14), dp(24));
        scroller.addView(page);
        setContentView(scroller);

        LinearLayout hero = vertical();
        GradientDrawable gradient = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[]{0xFF5842A6, 0xFF7A56BE, 0xFF7050C9});
        gradient.setCornerRadius(dp(22));
        hero.setBackground(gradient);
        hero.setPadding(dp(19), dp(17), dp(19), dp(18));
        margin(page, hero, 14);
        margin(hero, text("OmniPaws", 24, Color.WHITE, true), 3);
        margin(hero, text("浏览器与账号设置", 13, 0xFFE5E7FF, false), 7);
        margin(hero, text("网关默认关闭，可在高级设置开启", 12, 0xFFD6E9FF, false), 0);

        // Visible immediately when entering Settings, without scrolling
        // through API/Relay controls or expanding hidden Advanced options.
        Button accountEntry=button(page,"打开网页 · 账号 / 访客",true);
        accountEntry.setOnClickListener(v->IsolatedGeckoBrowser.showPicker(this));
        Button accountManager=button(page,"账号管理",false);
        accountManager.setOnClickListener(v->AccountManagerUi.show(this));
        Button vaultEntry=button(page,"独立密码管理中心",false);
        vaultEntry.setOnClickListener(v->LocalPasswordCenter.launch(this,null,-1));
        margin(page,text("DeepSeek / GLM / ChatGPT / Grok / Claude｜网页登录独立存储；"+
            "不会切换原版 8787 模型执行账号",12,0xFF637086,false),8);
        Button addonEntry=button(page,"浏览器扩展 / 权限",false);
        addonEntry.setOnClickListener(v->GeckoTimezoneAddonUi.showCatalog(this));
        Button foxEntry=button(page,"🦊 FoxyProxy 快捷设置",false);
        foxEntry.setOnClickListener(v->GeckoTimezoneAddonUi.quickFox(this,false));
        foxEntry.setOnLongClickListener(v->{GeckoTimezoneAddonUi.quickFox(this,true);return true;});
        Button advancedEntry=button(page,"高级 API 与网关 ▸",false);
        LinearLayout gatewaySection=vertical();
        margin(page,gatewaySection,8);
        gatewaySection.setVisibility(View.GONE);
        advancedEntry.setOnClickListener(v->{
            boolean expand=gatewaySection.getVisibility()!=View.VISIBLE;
            gatewaySection.setVisibility(expand?View.VISIBLE:View.GONE);
            advancedEntry.setText(expand?"高级 API 与网关 ▾":"高级 API 与网关 ▸");
        });
        Button localHourEntry=button(gatewaySection,"API 本地每小时请求上限（分别设置）",false);
        localHourEntry.setOnClickListener(v->showApiHourlyPicker());
        margin(gatewaySection,text("官方 API RPM/TPM 响应头达到 80% 时按官方重置时间暂停；"+
            "这里另设本地滚动60分钟请求次数。网页 Token 无可信统计，不能替代官方额度。"+
            "关闭本地上限不会清除官方熔断。",12,0xFF637086,false),8);

        LinearLayout connection = panel(gatewaySection, "本地 API 服务", "仅监听手机本机 127.0.0.1，默认不暴露到公网");
        localBadge = statusBadge(connection, "○ 8787 检查中");
        upstreamBadge = statusBadge(connection, "○ 1601 检查中");
        serviceState = text("", 12, 0xFF637086, false);
        margin(connection, serviceState, 9);
        LinearLayout actions = rowButtons(connection);
        Button start = rowButton(actions, "启动 8787", true);
        start.setOnClickListener(v -> startLocalServer());
        Button stop = rowButton(actions, "停止服务", false);
        stop.setOnClickListener(v -> {
            // "Stop" is an explicit revocation: do not restart the listener
            // as soon as this activity is resumed again.
            GatewayApp.setAutoStartEnabled(false);
            GatewayApp.setBackgroundKeepAliveEnabled(false);
            GatewayApp.setTunnelEnabled(false);
            RelayRuntime.stop();
            stopService(new Intent(this, SidecarService.class));
            LocalProxyRuntime.stop();
            serviceState.setText("服务已停止");
            healthState.setText("未连接");
            updateState();
        });
        android.widget.CheckBox autoStart = new android.widget.CheckBox(this);
        autoStart.setText("打开应用自动启动 8787；原 Relay 已授权时自动连接");
        autoStart.setChecked(GatewayApp.autoStartEnabled());
        margin(connection,autoStart,5);
        autoStart.setOnCheckedChangeListener((button,checked)->{
            GatewayApp.setAutoStartEnabled(checked);
            if(checked)AutoStartRuntime.requestRefresh();
            else {updateState();refreshRelayStatus();}
        });
        android.widget.CheckBox keepAlive = new android.widget.CheckBox(this);
        keepAlive.setText("通知保活（可选）：允许 Android 前台服务维持后台连接");
        keepAlive.setChecked(GatewayApp.backgroundKeepAliveEnabled());
        margin(connection,keepAlive,5);
        keepAlive.setOnCheckedChangeListener((button,checked)->{
            if(checked && !GatewayApp.autoStartEnabled()){
                keepAlive.setChecked(false);
                toast("请先开启自动启动 8787");
                return;
            }
            GatewayApp.setBackgroundKeepAliveEnabled(checked);
            if(checked)AutoStartRuntime.onActivityVisible(this);
            else toast("下次启动不再申请通知保活；可用停止服务彻底结束");
        });
        margin(connection,text("自动恢复仅在 OmniGate 应用进程启动时生效。"+
            "Android 强制停止、关机重启后未打开应用、或系统终止后台进程时，"+
            "公网可能离线；不能保证永久在线。通知保活可能需要系统许可。",
            11,0xFF8C6321,false),7);
        Button health = button(connection, "检测 /health 连接", false);
        health.setOnClickListener(v -> probeHealth());
        healthState = text("未执行 HTTP 测试", 12, 0xFF59657E, false);
        margin(connection, healthState, 5);
        upstreamGuide = text("", 12, 0xFF91601C, false);
        margin(connection, upstreamGuide, 8);
        Button originalApi = button(connection, "修复端口冲突并启动原 API", true);
        originalApi.setOnClickListener(v -> {
            String outcome = OriginalCoreBridge.requestExplicitNativeStart(this);
            if (outcome.contains("失败") || outcome.contains("停止启动") ||
                    outcome.contains("无法") || outcome.contains("不一致")) {
                upstreamGuide.setText(outcome);
                toast(outcome);
            } else {
                upstreamGuide.setText(outcome);
            }
            updateState();
        });
        Button handoffMain=button(connection,
            "在模型主界面接管 1601（关闭旧悬浮运行时，需确认）",false);
        handoffMain.setOnClickListener(v->
            new android.app.AlertDialog.Builder(this)
                .setTitle("将原版 API 归还模型主界面？")
                .setMessage("原版悬浮窗和模型主界面各自创建 WebDriver 和 ApiServer。" +
                    "原版的「返回主界面」会关闭悬浮窗自己的浏览器运行时。" +
                    "如果悬浮窗正在生成、上传、调用工具或处理图片，"+
                    "此操作会导致它被中断。请先在悬浮窗确认任务全部结束。" +
                    "\n\n确认后仅调用原版的返回行为；等 1601 真实释放，"+
                    "再尝试让主界面接管。不能证明归属时不会绕过 409。"+
                    "如果你不确定悬浮窗是否空闲，点击取消。")
                .setNegativeButton("取消",null)
                .setPositiveButton("已确认悬浮窗空闲，执行交接",
                    (dialog,which)->{
                        upstreamGuide.setText("正在核查原网页是否空闲；不停止生成");
                        new Thread(()->{
                            String outcome=OriginalCoreBridge
                                .requestMainOwnerHandoff(this);
                            main.post(()->{
                                if(isDestroyed() || isFinishing())return;
                                upstreamGuide.setText(outcome);
                                main.postDelayed(()->{
                                    if(!isDestroyed()){
                                        upstreamGuide.setText(
                                            OriginalCoreBridge.handoffStatus());
                                        updateState();
                                    }
                                },7200);
                            });
                        },"omnigate-handoff-precheck").start();
                    }).show()
        );
        margin(connection,text("仅用于原悬浮服务争用 1601 的情况。" +
            "这不是无损热迁移：原版返回动作会结束悬浮 WebDriver。"+
            "为了保护正在生成的对话，绝不自动运行。",
            11,0xFF9A6221,false),8);
        // Explicit recovery only: never evict the unknown 1601 listener.
        // A port migration must not run during a model response.
        Button fallbackPort=button(connection,
            "1601 被占用：安全使用备用原生端口（需确认）",false);
        fallbackPort.setOnClickListener(v->{
            if(OriginalCoreBridge.originalOverlayActive()){
                new android.app.AlertDialog.Builder(this)
                    .setTitle("原版悬浮服务仍在运行")
                    .setMessage("继续换到 1603、1604 等端口不会解决独立 ApiServer"+
                        " 争用问题。请先确认悬浮窗没有正在进行的任务，"+
                        "再使用上方「在模型主界面接管 1601」按钮。"+
                        "不能确认空闲时应取消，不关闭网页。")
                    .setPositiveButton("知道了",null)
                    .show();
                return;
            }
            new android.app.AlertDialog.Builder(this)
                .setTitle("使用原版 API 备用端口？")
                .setMessage("当前 1601 可连接，但并非由可见 MainActivity 持有。" +
                    "仅在网页空闲时尝试把原版 API 改到 1602–1610 的空闲端口。" +
                    "不杀进程、不停止原网页、不清除登录数据；" +
                    "8787 自动读取新的原生端口。" +
                    "如果原页面正在生成回答，请取消。")
                .setNegativeButton("取消",null)
                .setPositiveButton("检查并切换",(dialog,which)->{
                    fallbackPort.setEnabled(false);
                    originalApi.setEnabled(false);
                    upstreamGuide.setText(
                        "正在核对原网页、端口归属和生成状态；不会中断旧请求");
                    new Thread(()->{
                        String result=OriginalCoreBridge.prepareAlternatePortOnExplicitConsent();
                        main.post(()->{
                            if(isDestroyed() || isFinishing())return;
                            fallbackPort.setEnabled(true);
                            originalApi.setEnabled(true);
                            if(result.startsWith("ALTERNATE_PORT_PREPARED")) {
                                String started=OriginalCoreBridge
                                    .requestExplicitNativeStart(this);
                                upstreamGuide.setText(result+"。"+started+
                                    "；返回原模型页后再次核对 1601 归属/当前端口。");
                            } else upstreamGuide.setText(result);
                            updateState();
                        });
                    },"omnigate-alternate-native-port-check").start();
                }).show();
        });
        Button originalOverlay = button(connection, "打开原版悬浮窗（可能需要授权）", false);
        originalOverlay.setOnClickListener(v -> {
            String result = OriginalCoreBridge.requestOriginalOverlay(this);
            toast(result);
        });
        Button originalPage = button(connection, "选择/打开原版 AI 网页会话", false);
        originalPage.setOnClickListener(v -> {
            try {
                Intent i = new Intent();
                i.setClassName(getPackageName(), "com.deepseek2.app.ui.ProviderActivity");
                startActivity(i);
            } catch (RuntimeException ex) {
                toast("网页入口失败：" + ex.getClass().getSimpleName());
            }
        });
        Button isolatedAccountSwitch=button(connection,
            "独立账号槽位：DeepSeek / GLM / ChatGPT / Grok / Claude",false);
        isolatedAccountSwitch.setOnClickListener(v->
            IsolatedGeckoBrowser.showPicker(this));

        // Claude browser accounts are manual-only Gecko contexts.
        // A system browser would defeat the app's isolated multi-account UX;
        // do not offer an 8787 Claude-Web model here.
        Button claudeWeb=button(connection,
            "Claude 网页登录 · 手动选择隔离账号（不支持 API）",false);
        claudeWeb.setOnClickListener(v->IsolatedGeckoBrowser.show(this,"claude"));

        LinearLayout api = panel(gatewaySection, "客户端连接", "Minis、DSH 等客户端填写以下信息");
        margin(api, text(LOCAL_URL, 14, 0xFF323B83, true), 10);
        Button copy = button(api, "复制 Base URL", false);
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(AccountInput.sensitiveClip("OmniGate API", LOCAL_URL));
                toast("地址已复制");
            }
        });
        margin(api, text("本机 8787 使用当前 Android 安装独有的 Local Key；公网 Relay 使用另一个公网 API Key。"+
            "不同工作资料、系统用户或分身不能复制旧的 Bearer test；请分别在各实例内复制 Local Key。"+
            "原版内部端口和密钥不交给 Minis/DSH。",
            12, 0xFF3A405A, true), 8);
        margin(api, text("公网 Base URL: " + GatewayApp.effectivePublicUrl() + "/v1",
            12, 0xFF323B83, false), 8);
        Button copyPublicAddress=button(api,"复制公网 Base URL",false);
        copyPublicAddress.setOnClickListener(v->{
            ClipboardManager cb=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
            if(cb!=null){cb.setPrimaryClip(AccountInput.sensitiveClip("OmniGate 公网 Base URL",
                GatewayApp.effectivePublicUrl()+"/v1"));toast("公网地址已复制");}
        });
        Button copyLocalKey=button(api,"复制当前安装的本地 8787 Key",false);
        copyLocalKey.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
            .setTitle("本安装专用本地 API Key")
            .setMessage("这个密钥通过 Android Keystore 派生，只用于本安装的 127.0.0.1:8787。"+
                "不同系统用户及工作资料需要分别读取自己的 Key；手机厂商分身是否完全隔离仍需实测。"+
                "旧的 Bearer test/任意非空 Key 已被禁用。复制到剪贴板可能被其他应用读取。")
            .setNegativeButton("取消",null)
            .setPositiveButton("复制",(d,w)->{
                try{
                    ClipboardManager cb=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
                    if(cb!=null){
                        cb.setPrimaryClip(AccountInput.sensitiveClip(
                            "OmniGate 本安装 Local Key",GatewayApp.localApiKey()));
                        toast("当前安装的 Local Key 已复制");
                    }
                }catch(RuntimeException unavailable){
                    toast("Android Keystore 不可用，拒绝使用不安全的本地 Key");
                }
            }).show());
        Button copyClientKey=button(api,"复制公网 Relay API Key",false);
        copyClientKey.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
            .setTitle("复制公网 Relay API Key")
            .setMessage("仅用于已授权的公网 Relay 客户端。这个 Key 不能替代本安装专用的 8787 Local Key。"+
                "本地 8787 不再接受任意非空 Key。剪贴板可能被其他应用访问。")
            .setNegativeButton("取消",null)
            .setPositiveButton("复制",(d,w)->{
                ClipboardManager cb=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
                if(cb!=null){cb.setPrimaryClip(AccountInput.sensitiveClip(
                    "OmniGate 公网 API Key",GatewayApp.apiKey()));toast("公网 Key 已复制");}
            }).show());
        margin(api, text("目标模型", 12, 0xFF3A405A, true), 6);
        models = new Spinner(this);
        String[] modelNames = {"deepseek-chat", "chatgpt-web", "grok-web-fast", "glm-web-flash"};
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(
            this, android.R.layout.simple_spinner_dropdown_item, modelNames) {
            @Override public View getView(int position, View convertView,
                                           android.view.ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(0xFF1D2442);
                view.setTextSize(14);
                view.setPadding(dp(12), dp(12), dp(12), dp(12));
                return view;
            }
            @Override public View getDropDownView(int position, View convertView,
                                                   android.view.ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(0xFF1D2442);
                view.setBackgroundColor(Color.WHITE);
                view.setTextSize(14);
                view.setPadding(dp(12), dp(12), dp(12), dp(12));
                return view;
            }
        };
        models.setAdapter(adapter);
        String currentModel=OriginalCoreBridge.activeProviderModel();
        for(int i=0;i<modelNames.length;i++){
            if(modelNames[i].equals(currentModel)){models.setSelection(i);break;}
        }
        models.setBackground(background(0xFFF3F5FC, 12, 0xFFE5E9F2));
        margin(api, models, 2);

        LinearLayout files = panel(gatewaySection, "图片与文件",
            "原版网页注入：打开会话 → 上传附件 → 等待网站确认 → 发送问题");
        TextView sessionHint = text(
            "注意：选择文件只在本机完成；需要先进入对应 AI 提供商网页并保持可用登录状态。",
            12, 0xFF8A5937, true);
        margin(files, sessionHint, 9);
        Button openProvider = button(files, "先打开 AI 提供商网页", false);
        openProvider.setOnClickListener(v -> {
            try {
                Intent web = new Intent();
                web.setClassName(getPackageName(),
                    "com.deepseek2.app.ui.ProviderActivity");
                startActivity(web);
            } catch (RuntimeException ex) {
                toast("打开网页选择失败：" + ex.getClass().getSimpleName());
            }
        });
        Button pick = button(files, "选择图片 / 文件", false);
        pick.setOnClickListener(v -> openPicker());
        uploadState = text("尚未选择文件（最大 8 MiB）", 13, 0xFF65708F, false);
        margin(files, uploadState, 10);
        prompt = field(files, "附带问题", "请描述附件内容。", false);
        Button send = button(files, "发送附件到已打开的模型会话（测试）", true);
        send.setOnClickListener(v -> sendAttachment());
        replyState = text("尚未发送；上游接收成功需要真实回复验证", 12, 0xFF68718A, false);
        margin(files, replyState, 10);
        margin(files, text("也可以在模型网页的悬浮小窗使用 API／文件注入双页签。原版注入依赖网页 file input 和网站上传完成迹象。只有成功回复并经网页确认，"
          + "才能标记附件送达；如果网站不支持附件或要求登录，本功能不会绕过。", 12, 0xFF68718A, false), 0);

        Button expand = button(gatewaySection, "高级配置  ▾  密钥与公网选项", false);
        LinearLayout settings = panel(gatewaySection, "高级配置", "本地 8787 Key 由 Android Keystore 独立生成；这里设置上游与公网 Key");
        settings.setVisibility(View.GONE);
        expand.setOnClickListener(v -> {
            boolean show = settings.getVisibility() != View.VISIBLE;
            settings.setVisibility(show ? View.VISIBLE : View.GONE);
            expand.setText(show ? "高级配置  ▴  点击折叠" : "高级配置  ▾  密钥与公网选项");
        });
        margin(settings,text("本地 Local Key、公网 API Key、上游 Key、Relay 配对 Key 不能互换：公网 Key 给公网客户端；"+
            "原版上游 Key 可留空自动读取；Relay 配对 Key 只负责公网设备连接。",
            12,0xFF976012,true),8);
        upstreamKey = field(settings,"原版上游 Key（1601/1602，可留空）",
            GatewayApp.upstreamApiKey(),true);
        addKeyControls(settings,upstreamKey,"upstream");
        Button clearUpstream=button(settings,
            "清空上游覆盖 Key（使用原版已保存的 Key）",false);
        clearUpstream.setOnClickListener(v->{
            upstreamKey.setText("");
            toast("已清空输入框；还须点击保存配置才能生效");
        });
        publicKey = field(settings,"公网 API Key（供 Minis 使用）",
            GatewayApp.apiKey(),true);
        addKeyControls(settings,publicKey,"public");
        relayBaseUrl=field(settings,"公网 Relay HTTPS 地址（本机自行配置）",
            GatewayApp.relayBaseUrl(),false);
        relayKey = field(settings,"Relay 配对 Key（连接 Cloudflare）",
            GatewayApp.relayKey(),true);
        addKeyControls(settings,relayKey,"relay");
        Button save = button(settings, "保存配置", true);
        save.setOnClickListener(v -> saveConfig());

        LinearLayout riskPanel=panel(settings,"请求风控与熔断",
            "按官方响应头冷却；网页模型、Claude API、Relay 独立；自动模型重试为 0");
        TextView riskInfo=text(
            SidecarProxyServer.redactedRiskStatus()+
            "；Relay："+CloudflareRelayClient.redactedRiskStatus(),
            12,0xFF555D79,false);
        margin(riskPanel,riskInfo,6);
        Button refreshRisk=button(riskPanel,"刷新脱敏风控状态",false);
        refreshRisk.setOnClickListener(v->riskInfo.setText(
            SidecarProxyServer.redactedRiskStatus()+
            "；Relay："+CloudflareRelayClient.redactedRiskStatus()));
        Button reviewRisk=button(riskPanel,"人工复核后解除硬熔断",false);
        reviewRisk.setOnClickListener(v->new android.app.AlertDialog.Builder(this)
            .setTitle("选择已排查的上游")
            .setItems(new String[]{"原版网页模型（全局）","DeepSeek","ChatGPT","Grok","GLM","本地 Claude API","自有 Relay"},
                (dialog,which)->new android.app.AlertDialog.Builder(this)
                .setTitle("确认已处理平台限制？")
                .setMessage("仅在已核查官方账号、鉴权及平台规则后使用。"+
                    "不会绕过挑战验证、不会自动重发失败的模型请求，"+
                    "也不能提前结束有效的 Retry-After 冷却。")
                .setNegativeButton("取消",null)
                .setPositiveButton("已核查，解除硬熔断",(d,w)->{
                    try{
                        String[] riskNames={"native","deepseek","chatgpt",
                            "grok","glm","claude","relay"};
                        if(which==6)CloudflareRelayClient.reviewRiskAfterExplicitConfirmation();
                        else SidecarProxyServer.reviewRiskAfterExplicitConfirmation(riskNames[which]);
                        riskInfo.setText(SidecarProxyServer.redactedRiskStatus()+
                            "；Relay："+CloudflareRelayClient.redactedRiskStatus());
                    }catch(RuntimeException e){toast("风控状态操作失败；未自动重试");}
                }).show())
            .show());

        margin(settings,text("本机已配置公网地址（不内置）："+
            GatewayApp.effectivePublicUrl()+"/v1",12,0xFF323B83,true),8);
        Button copyPublic = button(settings,"复制本机配置的公网 Base URL",false);
        copyPublic.setOnClickListener(v -> {
            ClipboardManager cb=(ClipboardManager)getSystemService(
                Context.CLIPBOARD_SERVICE);
            if(cb!=null)cb.setPrimaryClip(AccountInput.sensitiveClip(
                "OmniGate HTTPS API",GatewayApp.effectivePublicUrl()+"/v1"));
        });
        publicStatus=text(
            GatewayApp.tunnelEnabled()
                ? "公网穿透已配置启用；状态："+GatewayApp.tunnelStatus()
                : "公网穿透默认关闭；本机 8787 不受影响",
            12,0xFF65708F,false);
        margin(settings,publicStatus,8);
        Button connectPublic=button(settings,
            "立即连接 / 重连已配置 Relay",true);
        connectPublic.setOnClickListener(v->{
            if(!GatewayApp.tunnelEnabled()){
                publicStatus.setText("请先明确开启公网开关；尚未连接");
                return;
            }
            if(GatewayApp.relayKey().length()<24 || GatewayApp.relayBaseUrl().isEmpty()){
                publicStatus.setText("HTTPS 地址或配对 Key 未配置；未连接");
                return;
            }
            if(RelayRuntime.isConnected()){
                refreshRelayStatus();
                return;
            }
            RelayRuntime.restart();
            refreshRelayStatus();
        });
        Button refreshPublic=button(settings,"刷新 Relay 实际连接状态",false);
        refreshPublic.setOnClickListener(v->refreshRelayStatus());
        Button togglePublic=button(settings,"手动开启 / 关闭原有穿透",false);
        togglePublic.setOnClickListener(v -> {
            if(GatewayApp.tunnelEnabled()){
                GatewayApp.setTunnelEnabled(false);
                RelayRuntime.stop();
                refreshRelayStatus();
                return;
            }
            if(GatewayApp.relayKey().length()<24 || GatewayApp.relayBaseUrl().isEmpty()){
                publicStatus.setText("需要先保存 HTTPS 地址及配对 Key；未连接");
                return;
            }
            new android.app.AlertDialog.Builder(this)
                .setTitle("开启现有 OmniGate 公网穿透？")
                .setMessage("使用 "+GatewayApp.effectivePublicUrl()+
                    "/v1。此操作会在当前应用进程内建立唯一 Relay WebSocket，"+
                    "不依赖前台服务启动成功。公网必须使用独立 API Key，"+
                    "后台可能被 Android 回收，不保证一直在线。")
                .setNegativeButton("取消",null)
                .setPositiveButton("确认连接",(dialog,which)->{
                    GatewayApp.setAutoStartEnabled(true);
                    GatewayApp.setTunnelEnabled(true);
                    try {
                        RelayRuntime.ensureStarted();
                        refreshRelayStatus();
                    } catch(RuntimeException e){
                        GatewayApp.setTunnelEnabled(false);
                        RelayRuntime.stop();
                        publicStatus.setText("Relay 初始化失败："+
                            e.getClass().getSimpleName()+"；开关已恢复关闭");
                    }
                }).show();
        });

        LinearLayout note = panel(gatewaySection, "连续生成", "代理不按固定时间主动截停");
        margin(note, text("8787 不设读取截止时间；原 1601、网站及 Android 后台仍可能中断。", 12, 0xFF5C6582, false), 0);

        updateState();
    }

    @Override protected void onDestroy(){
        pendingVaultAuthentication=null;
        pendingPicker=null;
        selectedOwner=null;
        if(timezoneAddonMode){
            if(foxAddonMode)FoxyProxyDiagnostics.tabActive(timezoneAddonSession,false);
            if(timezoneAddonChoiceDialog!=null)
                GeckoAddonChoicePrompts.release(timezoneAddonChoiceDialog);
            if(timezoneAddonSession!=null){
                try{timezoneAddonSession.getClass().getMethod("setActive",boolean.class)
                    .invoke(timezoneAddonSession,false);}catch(Exception ignored){}
            }
            if(timezoneAddonTextInput!=null){
                try{timezoneAddonTextInput.getClass().getMethod("setView",View.class)
                    .invoke(timezoneAddonTextInput,new Object[]{null});}
                catch(Exception ignored){}
            }
            if(timezoneAddonView!=null){
                try{timezoneAddonView.getClass().getMethod("releaseSession")
                    .invoke(timezoneAddonView);}catch(Exception ignored){}
            }
            if(timezoneAddonSession!=null){
                try{timezoneAddonSession.getClass().getMethod("close")
                    .invoke(timezoneAddonSession);}catch(Exception ignored){}
            }
            timezoneAddonSession=null;timezoneAddonView=null;timezoneAddonTextInput=null;
        }
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        if(passwordMode)return;
        if(selectedOwner!=null&&!selectedOwner.current())discardSelection();
        OmniGateBrowserLanguage.syncIfExisting(this);
        if (localBadge != null && upstreamBadge != null) updateState();
        refreshRelayStatus();
    }

    private void refreshRelayStatus() {
        if(publicStatus==null)return;
        boolean toggle=GatewayApp.tunnelEnabled();
        boolean started=RelayRuntime.isStarted();
        boolean connected=RelayRuntime.isConnected();
        publicStatus.setText("公网开关="+(toggle?"开启":"关闭")+
            "；Relay 客户端="+(started?"已启动":"未启动")+
            "；WebSocket="+(connected?"已连接":"未连接")+
            "；状态="+GatewayApp.tunnelStatus()+
            "。仅端口可达不代表模型 API 可用。");
    }

    private void updateState() {
        if (serviceState == null) return;
        boolean local = LocalProxyRuntime.isListening();
        boolean upstream = GatewayApp.autoStartEnabled() && SidecarProxyServer.isUpstreamReachable();
        boolean owned = GatewayApp.autoStartEnabled() && OriginalCoreBridge.nativeOwnerRunning();
        int nativePort = OriginalCoreBridge.configuredPort();
        localBadge.setText(local ? "● 本地 8787 · 已监听" : "○ 本地 8787 · 已停止");
        localBadge.setTextColor(local ? 0xFF136A48 : 0xFF664D87);
        localBadge.setBackground(background(local ? 0xFFE0F7ED : 0xFFF1EDF7, 12, 0));
        boolean conflicted = OriginalCoreBridge.isPortConflicted();
        upstreamBadge.setText(conflicted
            ? "● 端口冲突：原核心和代理都配置为 8787"
            : owned && upstream ? "● 原核心 " + nativePort + " · 服务运行且 TCP 可连接"
            : upstream ? "● " + nativePort + " TCP 已连通，但原版服务归属未确认"
            : "● 原核心 " + nativePort + " · 当前不可连接");
        upstreamBadge.setTextColor(owned && upstream ? 0xFF136A48 : 0xFF966317);
        upstreamBadge.setBackground(background(owned && upstream ? 0xFFE0F7ED : 0xFFFFF3E1, 12, 0));
        serviceState.setText((local ? "8787 已监听" : "8787 未启动")
            + " · " + OriginalCoreBridge.nativeLifecycleState());
        upstreamGuide.setText(conflicted
            ? "8787→8787 自循环。请点击下方修复按钮；原版页面端口字段与保存设置必须一致。"
            : owned && upstream ? "原版 MainActivity.server.isRunning=true，"
                + nativePort + " TCP 已连接。仍需要真实模型回复才能证明 API 有效。"
            : "原版网页聊天与 API 服务独立。请点击下方按钮恢复原版 MainActivity；"
                + "不要关闭该模型页，因为原版 onDestroy 会调用 stopServer。状态："
                + OriginalCoreBridge.lastStartStatus());
    }

    private void startLocalServer() {
        GatewayApp.setAutoStartEnabled(true);
        if (!LocalProxyRuntime.start()) {
            updateState();
            healthState.setText("无法绑定 8787，可能被独立 Sidecar 占用");
            return;
        }
        updateState();
        // Foreground service is never started implicitly here; user must
        // separately authorize the optional notification keepalive.
        healthState.setText("本地服务已启动；下次应用启动自动恢复；后台保活取决于系统");
        probeHealth();
    }

    private void probeHealth() {
        if(!GatewayApp.autoStartEnabled()){
            healthState.setText("本地 API 已关闭；未进行端口探测");return;
        }
        final var healthOwner=LocalProxyRuntime.owner();
        if(healthOwner==null){
            healthState.setText("本应用未监听 8787，未发送鉴权信息");return;
        }
        healthState.setText("正在读取 /health …");
        new Thread(() -> {
            HttpURLConnection c = null;
            String result;
            try {
                c = LocalProxyRuntime.open(healthOwner,new URL("http://127.0.0.1:8787/health"));
                c.setRequestProperty("Authorization",GatewayApp.localApiHeader());
                c.setConnectTimeout(3000);
                c.setReadTimeout(3000);
                LocalProxyRuntime.requireOwner(healthOwner);
                int code = c.getResponseCode();
                try (InputStream in = c.getInputStream()) {
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (b.size() >= 8192) break;
                        b.write(buf, 0, Math.min(n, 8192 - b.size()));
                    }
                    JSONObject reply = new JSONObject(b.toString("UTF-8"));
                    boolean alive = code == 200 && reply.optBoolean("ok", false);
                    boolean upstream = reply.optBoolean("upstreamReachable", false);
                    boolean owned = reply.optBoolean("originalServerRunning", false);
                    boolean host = reply.optBoolean("originalOwnerAlive", false);
                    boolean conflict = reply.optBoolean("portConflict", false);
                    int target = OriginalCoreBridge.configuredPort();
                    result = alive
                        ? (conflict
                            ? "8787 正常；端口冲突，原服务不能使用同一个端口。"
                            : (owned && upstream)
                                ? "8787 正常 · 原版 server.isRunning=true · " + target +
                                  " TCP 可连接（模型回复尚未验收）"
                                : "8787 正常 · 原版宿主 " + (host?"存活":"不存在")
                                  + " · 原版 server.isRunning=" + owned
                                  + " · " + target + " TCP=" + upstream +
                                  "；先恢复原版模型页，不能据此宣布 API 可用。")
                        : "HTTP " + code + " · 本地健康检查未通过";
                }
            } catch (Exception e) {
                result = "不可访问: " + e.getClass().getSimpleName()
                    + "。检查是否已经启动、或端口被旧 Sidecar 占用。";
            } finally {
                if (c != null) c.disconnect();
            }
            String captured = result;
            main.post(() -> {
                if (!isDestroyed()) {
                    if(!LocalProxyRuntime.owns(healthOwner)){
                        healthState.setText("本地服务已变化，请重新检查");
                        return;
                    }
                    healthState.setText(captured);
                    healthState.setTextColor(captured.contains("server.isRunning=true")
                        ? 0xFF216B51 : 0xFFA65831);
                    updateState();
                }
            });
        }, "omnigate-health").start();
    }

    private void saveConfig() {
        String upstream=upstreamKey.getText().toString().trim();
        String publicApi=publicKey.getText().toString().trim();
        String relay=relayKey.getText().toString().trim();
        // Fail closed against accidentally persisting a public client credential
        // into the original native 1601/1602 API auth override.
        if(!upstream.isEmpty() && upstream.equals(publicApi)) {
            new android.app.AlertDialog.Builder(this)
                .setTitle("公网 Key 与原版上游 Key 相同")
                .setMessage("你把同一把公网密钥填入了两个不同层级。"+
                    "原版服务器可能因此返回 Invalid API key。"+
                    "建议清空上游覆盖项，让 OmniGate 读取原版已有密钥。"+
                    "本操作不会清空登录数据，也不会修改 Relay 配对 Key。")
                .setNegativeButton("取消",null)
                .setNeutralButton("仍然保存",(dialog,which)->
                    persistConfig(upstream,publicApi,relay))
                .setPositiveButton("清空上游并保存",(dialog,which)->{
                    upstreamKey.setText("");
                    persistConfig("",publicApi,relay);
                }).show();
            return;
        }
        persistConfig(upstream,publicApi,relay);
    }

    private void persistConfig(String upstream,String publicApi,String relay) {
        try {
            // Validate all inputs before writing any of the three settings.
            if(publicApi.length()<12 || publicApi.length()>256 ||
                upstream.length()>256 ||
                (!relay.isEmpty() && (relay.length()<24 || relay.length()>256)) ||
                (upstream+publicApi+relay).contains("\\n") ||
                (upstream+publicApi+relay).contains("\\r")) {
                toast("密钥长度或格式不正确；所有配置均未修改");
                return;
            }
            String previousRelayKey=GatewayApp.relayKey();
            String previousRelayUrl=GatewayApp.relayBaseUrl();
            String base=GatewayApp.normalizeRelayBase(relayBaseUrl.getText().toString());
            GatewayApp.saveRelayPair(base,relay);
            GatewayApp.setUpstreamApiKey(upstream);
            GatewayApp.setApiKey(publicApi);
            if(GatewayApp.tunnelEnabled() &&
                (!previousRelayKey.equals(GatewayApp.relayKey()) ||
                !previousRelayUrl.equals(GatewayApp.relayBaseUrl()))) {
                RelayRuntime.restart();
            }
            refreshRelayStatus();
            toast("配置已保存；上游 Key="+
                (upstream.isEmpty()?"自动读取原版":"手动覆盖"));
        } catch (RuntimeException e) {
            toast("保存失败：" + e.getClass().getSimpleName());
        }
    }

    private void discardSelection(){
        selectedOwner=null;
        selectedUri=null;
        selectedName=selectedMime=null;
        uploadState.setText("会话已变化，请重新选择附件");
        replyState.setText("");
    }

    private void openPicker() {
        if(pendingPicker!=null||attachmentSending){toast("正在处理上一次附件操作");return;}
        var binding=MainAccountRequestGuard.bind(ProviderRiskScopes.fromModel(OriginalCoreBridge.activeProviderModel()));
        if(binding==null){uploadState.setText("请先确认原版会话，再选择附件");return;}
        pendingPicker=new MainAccountRequestGuard.Ticket(binding);
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, PICK_DOCUMENT);
        } catch (RuntimeException e) {
            pendingPicker=null;
            uploadState.setText("文件选择器失败：" + e.getClass().getSimpleName());
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if(requestCode==VAULT_AUTH){
            Runnable action=pendingVaultAuthentication;pendingVaultAuthentication=null;
            if(passwordMode&&resultCode==RESULT_OK&&action!=null&&!isFinishing()&&!isDestroyed())action.run();
            return;
        }
        if(passwordMode||requestCode != PICK_DOCUMENT||isFinishing()||isDestroyed())return;
        var owner=pendingPicker;
        pendingPicker=null;
        if(owner==null)return;
        discardSelection();
        if(!owner.current())return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            uploadState.setText("已取消文件选择");
            return;
        }
        Uri chosen=data.getData();
        if(!"content".equals(chosen.getScheme())){uploadState.setText("文件来源无效");return;}
        try{selectedMime=getContentResolver().getType(chosen);}
        catch(RuntimeException denied){uploadState.setText("无法读取文件类型");return;}
        if (selectedMime == null) selectedMime = "application/octet-stream";
        selectedName = "attachment";
        try (Cursor cursor = getContentResolver().query(chosen,
            new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
            null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && !cursor.isNull(idx)) selectedName = cursor.getString(idx);
                int size = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (size >= 0 && !cursor.isNull(size) &&
                    cursor.getLong(size) > MAX_FILE_BYTES) {
                    selectedUri = null;
                    uploadState.setText("超过 8 MiB 上限，请选择其他附件");
                    return;
                }
            }
        } catch (Exception ignored) {
        }
        if(!owner.current())return;
        selectedOwner=owner;
        selectedUri=chosen;
        uploadState.setText("已选：" + selectedName + " · " + selectedMime);
    }

    private void sendAttachment() {
        if(attachmentSending||pendingPicker!=null){toast("已有附件操作，未重复提交");return;}
        if (selectedUri == null) {
            uploadState.setText("请先选择图片或文件");
            return;
        }
        final var localOwner=LocalProxyRuntime.owner();
        if (localOwner==null) {
            uploadState.setText("请先启动本地 8787 服务");
            return;
        }
        if (!SidecarProxyServer.isUpstreamReachable()) {
            replyState.setText("附件仅完成本机选择；原 API 不可连接。请先启动原核心。");
            updateState();
            return;
        }
        if (!OriginalCoreBridge.diagnoseActiveNativeOwner()
                .optBoolean("verified",false)) {
            replyState.setText("原生 API 的主界面或悬浮窗 WebDriver 归属尚未验证。"+
                "只完成文件选择，未发送。请查看 /health。");
            return;
        }
        String active = OriginalCoreBridge.activeProviderModel();
        String selected = models.getSelectedItem() == null
            ? "" : models.getSelectedItem().toString();
        if (active.isEmpty()) {
            replyState.setText("暂无法确认原核心已激活哪个模型；请先打开网页并测试普通文本。"
                + "为避免附件投递错会话，本次没有提交。");
            return;
        }
        if (!active.equals(selected)) {
            replyState.setText("模型不匹配：原核心当前为 " + active
                + "，设置页选择了 " + selected
                + "。请先切换原网页提供商或调整模型选项。未提交附件。");
            return;
        }
        var binding=MainAccountRequestGuard.bind(ProviderRiskScopes.fromModel(active));
        var owner=selectedOwner;
        if(owner==null||!owner.matches(binding)){discardSelection();return;}
        attachmentSending=true;
        Uri uri = selectedUri;
        String name = selectedName;
        String mime = selectedMime;
        String question = prompt.getText().toString().trim();
        String model = models.getSelectedItem().toString();
        replyState.setText("已验证端口、会话宿主和模型匹配；正在按原版 V2 网页注入协议"
            + "等待附件回执。过程中不主动截停生成。");
        new Thread(() -> {
            HttpURLConnection c = null;
            String result;
            try(var handoff=new MainAccountRequestGuard.Handoff(binding)) {
                binding.requireCurrent();
                LocalProxyRuntime.requireOwner(localOwner);
                ByteArrayOutputStream file = new ByteArrayOutputStream();
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("无法读取附件");
                    byte[] b = new byte[8192]; int n;
                    while ((n = in.read(b)) != -1) {
                        if (file.size() + n > MAX_FILE_BYTES)
                            throw new java.io.IOException("附件超过 8 MiB");
                        file.write(b, 0, n);
                    }
                }
                JSONObject entry = new JSONObject()
                    .put("id", UUID.randomUUID().toString())
                    .put("name", name)
                    .put("mime", mime)
                    .put("current", true)
                    .put("data", Base64.encodeToString(file.toByteArray(), Base64.NO_WRAP));
                JSONObject envelope = new JSONObject()
                    .put("v", 2)
                    .put("prompt", question.isEmpty() ? "请查看附件" : question)
                    .put("rolloverPrompt", question)
                    .put("attachments", new JSONArray().put(entry));
                String text = "<<<DSH_WEB_RELAY_V2_ATTACHMENT_ENVELOPE>>>"
                    + Base64.encodeToString(envelope.toString()
                        .getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP)
                    + "<<<END_DSH_WEB_RELAY_V2_ATTACHMENT_ENVELOPE>>>";
                JSONObject json = new JSONObject()
                    .put("model", model)
                    .put("stream", false)
                    .put("messages", new JSONArray().put(new JSONObject()
                        .put("role", "user").put("content", text)));
                byte[] body = json.toString().getBytes(StandardCharsets.UTF_8);
                c = LocalProxyRuntime.open(localOwner,new URL(LOCAL_URL + "/chat/completions"));
                c.setConnectTimeout(10000);
                c.setReadTimeout(0);
                c.setRequestMethod("POST");
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty(MainAccountRequestGuard.Handoff.HEADER,handoff.token);
                c.setRequestProperty("Authorization", GatewayApp.localApiHeader());
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                binding.requireCurrent();
                LocalProxyRuntime.requireOwner(localOwner);
                if(selectedOwner!=owner)throw new java.io.IOException("attachment_owner_lost");
                try (OutputStream output = c.getOutputStream()) {
                    binding.requireCurrent();
                    LocalProxyRuntime.requireOwner(localOwner);
                    if(selectedOwner!=owner)throw new java.io.IOException("attachment_owner_lost");
                    output.write(body);
                }
                int code = c.getResponseCode();
                InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                if (in != null) try (InputStream source = in) {
                    byte[] chunk = new byte[4096]; int n;
                    while ((n = source.read(chunk)) >= 0)
                        if (b.size() < 10000) b.write(chunk, 0, Math.min(n, 10000-b.size()));
                }
                result = "HTTP " + code + " · " + b.toString("UTF-8")
                    + "\n仅有 HTTP 响应不等于附件已被网站上传。";
            } catch (Exception ex) {
                result = "发送未确认，未自动重试：" + ex.getClass().getSimpleName();
            } finally {
                if (c != null) c.disconnect();
            }
            String captured = result;
            main.post(() -> {
                attachmentSending=false;
                if(isDestroyed()||isFinishing()||owner!=selectedOwner)return;
                if(!owner.current()){discardSelection();return;}
                replyState.setText(captured);
            });
        }, "omnigate-attachment").start();
    }
}
