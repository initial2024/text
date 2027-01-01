package com.omnigate.integrated;

import android.app.Activity;
import android.content.res.Configuration;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;

/**
 * OmniGate's own unified, branded launcher. Does not replace any original
 * provider implementation, original WebDriver, or third-party tunnel code.
 * The third-party AI Gateway page remains reachable as "原版模型界面".
 */
public final class OmniGateHomeActivity extends Activity {
    private static final int BG=0xFFF5F1FC, CARD=0xFFFFFFFF;
    private static final int VIOLET=0xFF7050C9, CYAN=0xFF426A80;
    private static final int MUTED=0xFF625978, INK=0xFF302448;
    private LinearLayout page;
    private ScrollView pageScroll;
    private TextView localStatus, publicStatus, nativeStatus, ownerStatus, accountStatus, modeStatus;
    private boolean checking;
    private int dp(float x){return Math.round(getResources().getDisplayMetrics().density*x);}
    private GradientDrawable background(int c,int rad){
        GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(rad));return d;
    }
    private GradientDrawable gradient(int a,int b,int radius){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        g.setCornerRadius(dp(radius));return g;
    }
    private TextView txt(String value,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(OmniGateAppLanguage.tr(this,value));v.setTextColor(color);
        v.setTextSize(size);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        return v;
    }
    private void add(LinearLayout to,View view,int margin){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.bottomMargin=dp(margin);to.addView(view,p);
    }
    private LinearLayout card(LinearLayout to){
        LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14),dp(14),dp(14),dp(10));c.setBackground(background(CARD,22));
        add(to,c,10);return c;
    }
    private Button button(LinearLayout to,String label,boolean primary,Runnable action){
        Button b=new Button(this);b.setAllCaps(false);
        b.setText(OmniGateAppLanguage.tr(this,label));b.setTextSize(14);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        b.setTextColor(primary?Color.WHITE:INK);
        b.setMinHeight(dp(48));b.setPadding(dp(10),dp(8),dp(10),dp(8));
        b.setBackground(primary?gradient(VIOLET,0xFF5943A9,18):background(0xFFF0EAFB,16));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(7);
        to.addView(b,p);b.setOnClickListener(v->action.run());return b;
    }
    private void pair(LinearLayout to,String first,Runnable firstAction,String second,Runnable secondAction){
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        add(to,row,0);
        Button a=button(row,first,false,firstAction);
        Button b=button(row,second,false,secondAction);
        LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,-2,1f);
        left.rightMargin=dp(7);left.bottomMargin=dp(7);
        LinearLayout.LayoutParams right=new LinearLayout.LayoutParams(0,-2,1f);
        right.bottomMargin=dp(7);
        a.setLayoutParams(left);b.setLayoutParams(right);
    }

    private static final class Diamond extends View {
        private final Paint p=new Paint(3);
        Diamond(Activity a){super(a);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            android.graphics.drawable.Drawable icon=getContext().getApplicationInfo()
                .loadIcon(getContext().getPackageManager());
            if(icon!=null){
                icon.setBounds(0,0,getWidth(),getHeight());icon.draw(c);return;
            }
            float w=getWidth(),h=getHeight();
            float cx=w/2f,cy=h/2f,r=Math.min(w,h)*.43f;
            p.setStyle(Paint.Style.FILL);p.setColor(0xFF6951F6);
            c.drawRoundRect(cx-r,cy-r,cx+r,cy+r,r*.25f,r*.25f,p);
            Path outer=new Path();outer.moveTo(cx,cy-r*.69f);
            outer.lineTo(cx+r*.62f,cy);outer.lineTo(cx,cy+r*.69f);
            outer.lineTo(cx-r*.62f,cy);outer.close();
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(Math.max(3f,r*.08f));
            p.setStrokeJoin(Paint.Join.ROUND);p.setColor(Color.WHITE);c.drawPath(outer,p);
            Path inner=new Path();inner.moveTo(cx,cy-r*.34f);
            inner.lineTo(cx+r*.32f,cy);inner.lineTo(cx,cy+r*.34f);
            inner.lineTo(cx-r*.32f,cy);inner.close();
            p.setColor(0xFF86E9EF);p.setStrokeWidth(Math.max(2f,r*.045f));
            c.drawPath(inner,p);p.setStyle(Paint.Style.FILL);
        }
    }
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        FrameLayout root=new FrameLayout(this);root.setBackgroundColor(BG);
        setContentView(root);
        ScrollView sc=new ScrollView(this);pageScroll=sc;sc.setFillViewport(true);
        sc.setVerticalScrollBarEnabled(false);
        root.addView(sc,new FrameLayout.LayoutParams(-1,-1));
        page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14),dp(18),dp(14),dp(18));
        sc.addView(page);

        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        Diamond logo=new Diamond(this);
        logo.setContentDescription("OmniPaws 星云传送屋");
        header.addView(logo,new LinearLayout.LayoutParams(dp(64),dp(64)));
        LinearLayout names=new LinearLayout(this);names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(14),0,0,0);
        add(names,txt("OmniPaws",27,INK,true),1);
        add(names,txt("独立账号 · 自在浏览",13,MUTED,false),0);
        header.addView(names);add(page,header,12);

        LinearLayout browser=card(page);
        browser.setBackground(gradient(0xFFFFFFFF,0xFFF0E7FF,24));
        button(browser,"打开网页 · 账号 / 访客",true,
            ()->IsolatedGeckoBrowser.showPicker(this));
        pair(browser,"账号管理",()->AccountManagerUi.show(this),
            "系统隔离",()->AndroidProfileSafetyCenter.show(this));
        pair(browser,"浏览器扩展",()->GeckoTimezoneAddonUi.showCatalog(this),
            "更多设置",()->startActivity(new Intent(this,CompatSettingsActivity.class)));
        pair(browser,"🦊 代理快捷设置",()->GeckoTimezoneAddonUi.quickFox(this,false),
            "独立密码管理中心",()->LocalPasswordCenter.launch(this,null,-1));
        // Keep optional prose below every ordinary browser action. Existing
        // safety/connection states and all action-specific confirmations stay visible.
        Button browserHelp=button(browser,"浏览使用说明 ▸",false,()->{});
        LinearLayout browserHelpBody=new LinearLayout(this);
        browserHelpBody.setOrientation(LinearLayout.VERTICAL);
        browserHelpBody.setVisibility(View.GONE);
        browser.addView(browserHelpBody);
        add(browserHelpBody,txt("今天想去哪里？",22,INK,true),4);
        add(browserHelpBody,txt("选择你的账号空间，或开启一次临时访客。",13,MUTED,false),12);
        browserHelp.setOnClickListener(v->{
            boolean expand=browserHelpBody.getVisibility()!=View.VISIBLE;
            browserHelpBody.setVisibility(expand?View.VISIBLE:View.GONE);
            browserHelp.setText(OmniGateAppLanguage.tr(this,
                expand?"浏览使用说明 ▾":"浏览使用说明 ▸"));
        });
        LinearLayout mode=card(page);
        add(mode,txt("运行模式",15,INK,true),4);
        modeStatus=txt("",13,MUTED,false);
        add(mode,modeStatus,4);

        LinearLayout advanced=card(page);
        Button fold=button(advanced,"高级网关功能 ▸",false,()->{});
        LinearLayout advancedBody=new LinearLayout(this);
        advancedBody.setOrientation(LinearLayout.VERTICAL);
        advancedBody.setVisibility(View.GONE);
        advanced.addView(advancedBody);
        fold.setOnClickListener(v->{
            boolean expand=advancedBody.getVisibility()!=View.VISIBLE;
            advancedBody.setVisibility(expand?View.VISIBLE:View.GONE);
            fold.setText(expand?"高级网关功能 ▾":"高级网关功能 ▸");
        });
        Button enable=button(advancedBody,"启用 / 停止 API 与网关",false,()->{
            if(GatewayApp.autoStartEnabled()){
                GatewayApp.setAutoStartEnabled(false);refresh();
            }else new AlertDialog.Builder(this).setTitle("启用本地 API？")
                .setMessage("允许本地 8787 监听和后续自动恢复；公网 Relay 仍须另外开启。")
                .setNegativeButton("取消",null)
                .setPositiveButton("启用",(d,w)->{
                    GatewayApp.setAutoStartEnabled(true);
                    AutoStartRuntime.requestRefresh();refresh();
                }).show();
        });

        LinearLayout main=card(advancedBody);
        main.setBackground(gradient(0xFFF7F1FF,0xFFFFFFFF,22));
        add(main,txt("网关控制台",20,INK,true),5);
        add(main,txt("让模型、私有 API 与公网 Relay 各自保持清晰的归属。",12,MUTED,false),14);
        localStatus=txt("本地代理：检查中…",14,INK,true);add(main,localStatus,7);
        publicStatus=txt("我的 Cloudflare Relay：检查中…",13,0xFF4F527E,false);add(main,publicStatus,7);
        nativeStatus=txt("原版模型 API：检查中…",13,0xFF4F527E,false);add(main,nativeStatus,5);
        ownerStatus=txt("WebDriver 归属：检查中…",12,0xFF785220,false);add(main,ownerStatus,14);
        button(main,"刷新运行状态",true,()->refresh());
        button(main,"应用界面语言 · 系统设置",false,()->{
            if(android.os.Build.VERSION.SDK_INT<33){
                new AlertDialog.Builder(this)
                    .setMessage("Android 13 之前不提供系统应用语言页面")
                    .setPositiveButton("确定",null).show();
                return;
            }
            try{
                Intent settings=new Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS);
                settings.setData(android.net.Uri.parse("package:"+getPackageName()));
                startActivity(settings);
            }catch(RuntimeException e){
                new AlertDialog.Builder(this)
                    .setMessage("系统未开放当前应用的语言设置。请检查 Android 版本与应用配置。")
                    .setPositiveButton("确定",null).show();
            }
        });
        add(main,txt("应用信息中的语言选项保留中文和英文；只调整浏览器后续网页请求的语言偏好。"+
            "OmniGate 原生界面固定简体中文，不自动翻译第三方网站。",
            11,MUTED,false),7);
        accountStatus=txt("账号空间：读取中…",13,CYAN,true);
        add(main,accountStatus,9);
        // Browser and account controls are already visible above.
        button(main,"主执行账号 · 前往原版模型页",false,
            ()->openOriginal("com.deepseek2.app.ui.MainActivity"));
        button(main,"清除主执行目标 · 恢复原版登录路由",false,()->
            new AlertDialog.Builder(this)
                .setTitle("清除主执行目标？")
                .setMessage("清除后恢复原版 WebDriver 的登录路由。"+
                    "不会删除隔离账号、Cookie 或会话数据，也不能清除平台风控熔断。")
                .setNegativeButton("取消",null)
                .setPositiveButton("仅清除绑定目标",(d,w)->{
                    try{MainAccountTargetStore.cancel(this);refresh();}
                    catch(RuntimeException ex){
                        new AlertDialog.Builder(this).setTitle("未能清除")
                            .setMessage(ex.getClass().getSimpleName())
                            .setPositiveButton("确定",null).show();
                    }
                }).show());
        add(main,txt("主执行会话与隔离浏览器不同。切换后需确认原版模型页的登录身份，"+
            "未确认前不得视为已切换 API 发送账号。",12,MUTED,false),7);

        LinearLayout network=card(advancedBody);
        add(network,txt("我的公网穿透",19,INK,true),8);
        add(network,txt(GatewayApp.relayBaseUrl().isEmpty()
            ? "公网 Relay 地址：尚未配置"
            : "公网 Relay 地址：已在本机配置（APK 不预置）",12,CYAN,true),9);
        add(network,txt("这是 OmniGate 自有地址。原版页面内的 dpdns.org 属于另一套旧隧道，不会替换或修改 Cloudflare Relay。",12,MUTED,false),13);
        button(network,"打开 Relay 与密钥设置",false,
            ()->RelayQuickSettings.show(this));
        button(network,"重连已授权的 Cloudflare Relay",true,()->{
            if(!GatewayApp.tunnelEnabled()){
                new AlertDialog.Builder(this)
                    .setTitle("公网穿透尚未授权")
                    .setMessage("请在高级配置中确认开启现有 Cloudflare Relay。"+
                        "不会自动打开原版第三方隧道。")
                    .setPositiveButton("前往设置",(d,w)->
                        RelayQuickSettings.show(this))
                    .setNegativeButton("取消",null).show();
                return;
            }
            if(!RelayRuntime.isConnected())RelayRuntime.restart();
            refresh();
        });

        LinearLayout original=card(advancedBody);
        add(original,txt("原版模型界面",19,INK,true),7);
        add(original,txt("保留 AI Gateway 原版全部模型及网页功能。"+
            "原版悬浮窗可拥有独立 WebDriver；不自动关闭或重定向其任务。",12,MUTED,false),13);
        button(original,"进入 ChatGPT 模型界面",true,()->openOriginal(
            "com.deepseek2.app.ui.MainActivity"));
        button(original,"模型 / 提供商选择",false,()->openOriginal(
            "com.deepseek2.app.ui.ProviderActivity"));
        button(original,"处理 409：检查原版悬浮服务并安全交接",false,()->confirmOwnerHandoff());

        add(advancedBody,txt("版本说明 · 原版和 OmniGate 兼容层相互独立；"+
            "409 表示原版会话归属仍未验证，绝不自动截停模型对话。",11,MUTED,false),0);
        if(b!=null){
            int y=b.getInt("omnigate_scroll_y",0);
            sc.post(()->sc.scrollTo(0,Math.max(0,y)));
        }

        // Real home-screen entrance animation, not an APK splash claim.
        header.setAlpha(0f);header.setTranslationY(dp(28));
        header.animate().alpha(1f).translationY(0).setDuration(480).start();
        main.setAlpha(0f);main.setTranslationY(dp(38));
        main.animate().alpha(1f).translationY(0).setStartDelay(110)
            .setDuration(520).start();
        network.setAlpha(0f);network.setTranslationY(dp(45));
        network.animate().alpha(1f).translationY(0).setStartDelay(230)
            .setDuration(480).start();
        original.setAlpha(0f);original.setTranslationY(dp(45));
        original.animate().alpha(1f).translationY(0).setStartDelay(330)
            .setDuration(480).start();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        if(pageScroll!=null)state.putInt("omnigate_scroll_y",pageScroll.getScrollY());
        super.onSaveInstanceState(state);
    }
    @Override public void onConfigurationChanged(Configuration config){
        super.onConfigurationChanged(config);
        OmniGateBrowserLanguage.syncIfExisting(this);
        if(pageScroll!=null)pageScroll.requestLayout();
    }
    @Override protected void onResume(){
        super.onResume();
        OmniGateBrowserLanguage.syncIfExisting(this);
        AutoStartRuntime.onActivityVisible(this);
        refresh();
    }
    private void openOriginal(String cls){
        if(!GatewayApp.autoStartEnabled()){
            new AlertDialog.Builder(this).setTitle("原版网关功能已关闭")
                .setMessage("原版模型页可能自行启动其原生 API；普通浏览请使用首页独立账号。若确需使用原版网关，请先手动启用。")
                .setPositiveButton("返回",null).show();
            return;
        }
        try{
            Intent i=new Intent();i.setClassName(getPackageName(),cls);
            i.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT|
                Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        }catch(RuntimeException e){
            new AlertDialog.Builder(this).setTitle("模型界面未启动")
                .setMessage(e.getClass().getSimpleName())
                .setPositiveButton("确定",null).show();
        }
    }
    private void refresh(){
        if(modeStatus!=null)modeStatus.setText(
            "本地 8787："+(LocalProxyRuntime.isListening()?"已监听":GatewayApp.autoStartEnabled()?"已授权":"关闭")+
            "  ·  Relay："+(RelayRuntime.isConnected()?"已连接":GatewayApp.tunnelEnabled()?"已授权":"关闭"));
        if(accountStatus!=null){
            String last=AccountBrowserStore.lastSelectedProvider(this);
            String label="未打开独立账号";
            if(!last.isEmpty()){
                int selected=AccountBrowserStore.selectedForDisplay(this,last);
                label=last.toUpperCase(java.util.Locale.ROOT)+
                    (selected<0?" · 上次账号未确认":" · 独立账号 "+(selected+1));
            }
            accountStatus.setText("独立账号："+label+
                "\n主执行模型："+OriginalCoreBridge.activeProviderModel()+
                "\n正在核验执行绑定…");
        }
        if(checking)return;checking=true;
        localStatus.setText("本地 8787："+(LocalProxyRuntime.isListening()?"已启动":
            GatewayApp.autoStartEnabled()?"已授权，未监听":"已关闭 · 浏览器模式"));
        publicStatus.setText("Cloudflare："+(RelayRuntime.isConnected()?
            "WebSocket 已连接":GatewayApp.tunnelEnabled()?"已授权，连接中":"未授权开启"));
        if(!GatewayApp.autoStartEnabled()){
            nativeStatus.setText("原版 API：未请求启动");
            ownerStatus.setText("高级网关功能默认关闭");
            if(accountStatus!=null)accountStatus.setText(
                accountStatus.getText().toString().replace("正在核验执行绑定…","浏览器模式"));
            checking=false;
            return;
        }
        new Thread(()->{
            JSONObject state=OriginalCoreBridge.diagnoseVisibleHostSocket();
            String route=OriginalCoreBridge.observedRouteState(state);
            boolean running=OriginalCoreBridge.nativeOwnerRunning();
            int port=OriginalCoreBridge.configuredPort();
            String binding=MainAccountRequestGuard.state(this);
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                if(accountStatus!=null)accountStatus.setText(
                    accountStatus.getText().toString().replace("正在核验执行绑定…",binding));
                nativeStatus.setText("原版 API："+port+" · "+(running?"实例运行":"当前主界面未持有"));
                ownerStatus.setText("WebDriver："+("main_socket_and_driver_match".equals(route)?
                    "已验证，模型界面可用":
                    "待验证（"+route+"）；不会发送到未知实例"));
                checking=false;
            });
        },"omnigate-home-owner-check").start();
    }
    private void confirmOwnerHandoff(){
        new AlertDialog.Builder(this).setTitle("安全交接原版模型运行时")
            .setMessage("只有你确认原版悬浮窗没有正在生成的回答、上传或工具调用，"+
                "才能结束它自己的 WebDriver 并将 API 交给模型主界面。"+
                "这不是无损热迁移，可能结束悬浮会话。不能确认时请取消。")
            .setNegativeButton("取消",null)
            .setPositiveButton("确认悬浮窗空闲，交接",(d,w)->{
                new Thread(()->{
                    String result=OriginalCoreBridge.requestMainOwnerHandoff(this);
                    runOnUiThread(()->new AlertDialog.Builder(this)
                        .setTitle("交接请求状态").setMessage(result)
                        .setPositiveButton("确定",null).show());
                },"omnigate-user-owner-handoff").start();
            }).show();
    }
}
