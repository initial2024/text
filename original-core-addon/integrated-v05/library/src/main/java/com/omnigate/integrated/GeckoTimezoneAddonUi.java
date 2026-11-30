package com.omnigate.integrated;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * OGTZ03 — opt-in, signed Firefox add-on research candidate.
 *
 * This is not a Gecko engine timezone implementation. A third-party extension
 * modifies webpage JS and therefore needs powerful permissions. Never install
 * automatically or bypass Gecko's Mozilla-signature and permission checks.
 * Never start Remote Agent/Marionette or open remote debugging ports.
 * Works only with an already-created ORIGINAL GeckoRuntime; no replacement.
 *
 * No claim of timezone success without BrowserLeaks/worker E2E on the phone.
 */
final class GeckoTimezoneAddonUi {
    private static final String ADDON_ID="timezoneguard@3radiance.dev";
    private static final String AMO_PAGE=
        "https://addons.mozilla.org/en-US/firefox/addon/timezone-guard/";
    // Pinned to the exact AMO v1.7 "Download file" link, verified 2026-11-19.
    private static final String SIGNED_XPI=
        "https://addons.mozilla.org/firefox/downloads/file/5224737/timezone_guard-1.7.xpi";
    private static final String FOX_ID="foxyproxy@eric.h.jung";
    private static final String FOX_PAGE="https://addons.mozilla.org/en-US/firefox/addon/foxyproxy-standard/";
    private static final String FOX_XPI="https://addons.mozilla.org/firefox/downloads/file/5198108/foxyproxy_standard-9.9.xpi";
    private static final AtomicBoolean busy=new AtomicBoolean(false);
    private GeckoTimezoneAddonUi(){}

    static void showCatalog(Activity a){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        new AlertDialog.Builder(a).setTitle("浏览器扩展 · 自愿安装")
            .setItems(new String[]{"Timezone Guard · 网页时区","FoxyProxy Standard · 代理管理"},
                (d,i)->{if(i==0)show(a);else showFox(a);})
            .setNegativeButton("关闭",null).show();
    }
    private static void showFox(Activity a){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        new AlertDialog.Builder(a).setTitle("FoxyProxy Standard 9.9 · 共享网络扩展")
            .setMessage("Mozilla 签名的第三方扩展。此运行时由多个账号空间共用，代理配置可能影响所有普通 Gecko 网页，不承诺逐空间隔离。仅使用可信代理；不要授予额外清理网页数据权限。不会自动安装或配置代理。")
            .setNeutralButton("官方说明",(d,w)->{
                try{a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(FOX_PAGE)));}
                catch(RuntimeException ignored){message(a,"无法打开官方说明");}
            })
            .setNegativeButton("关闭",null)
            .setPositiveButton("操作选项",(d,w)->new AlertDialog.Builder(a)
                .setTitle("FoxyProxy Standard")
                .setItems(new String[]{"安装官方签名扩展","查看安装状态 / 打开设置 / 卸载"},
                    (x,i)->{if(i==0)checkFoxBeforeInstall(a);else listAndManage(a,true);})
                .setNegativeButton("取消",null).show()).show();
    }
    private static void checkFoxBeforeInstall(Activity a){
        if(!busy.compareAndSet(false,true)){message(a,"已有扩展操作进行中");return;}
        HandlerThread thread=new HandlerThread("OGFOX-existing");thread.start();
        new Handler(thread.getLooper()).post(()->{
            try{
                Object ct=controller(originalRuntime());
                observe(ct.getClass().getMethod("list").invoke(ct),new Delivered(){
                    public void value(Object data){
                        thread.quitSafely();busy.set(false);
                        a.runOnUiThread(()->{
                            if(a.isFinishing()||a.isDestroyed())return;
                            if(!(data instanceof List)){message(a,"无法核验已安装扩展");return;}
                            try{
                                for(Object ext:(List<?>)data){
                                    if(FOX_ID.equals(ext.getClass().getField("id").get(ext))){
                                        message(a,"已安装唯一 FoxyProxy；沿用已有设置");
                                        listAndManage(a,true);return;
                                    }
                                }
                                offerFoxInstall(a);
                            }catch(Exception invalid){message(a,"无法核验扩展列表");}
                        });
                    }
                    public void error(Throwable error){
                        thread.quitSafely();busy.set(false);
                        a.runOnUiThread(()->message(a,"扩展查询失败；未重复安装"));
                    }
                });
            }catch(Exception failure){
                thread.quitSafely();busy.set(false);
                a.runOnUiThread(()->message(a,"请先打开普通网页初始化 Gecko"));
            }
        });
    }
    private static void offerFoxInstall(Activity a){
        new AlertDialog.Builder(a).setTitle("安装 FoxyProxy Standard 9.9？")
            .setMessage("从 Mozilla 官方下载签名 XPI，随后单独确认实际权限。扩展具有代理控制和访问网站数据的能力；代理设置可能影响其他账号空间。安装不等于代理已经可用。")
            .setNegativeButton("取消",null)
            .setPositiveButton("继续到权限确认",(d,w)->install(a,true)).show();
    }

    static void show(Activity a){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        new AlertDialog.Builder(a)
            .setTitle("共享网页时区 · 扩展试验说明")
            .setMessage("候选：Mozilla 签名的 Timezone Guard v1.7（第三方 MIT 开源）。"+
                "\\n此扩展可能读取/修改所有网站内容，并影响主网页与全部辅助 Gecko 账号。"+
                "另一 Android 工作资料不会自动继承。临时空间需单独授权扩展访问私密网页。"+
                "\\n\\n此方案不是引擎级时区修改，Date/Intl/Worker 兼容性必须真机实测。"+
                "安装只允许你主动发起，并须再次批准实际权限。"+
                "不用远程调试，不改设备时间。")
            .setNegativeButton("关闭",null)
            .setPositiveButton("查看操作选项",(d,w)->showActions(a))
            .show();
    }

    private static void showActions(Activity a){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        new AlertDialog.Builder(a)
            .setTitle("Timezone Guard · 可选操作")
            .setItems(new String[]{
                "查看 Mozilla 扩展说明与权限",
                "手动安装签名扩展（须再次批准权限）",
                "Cloudflare 验证循环 · 网站例外设置",
                "查看已安装状态 / 打开设置 / 卸载"
            },(dialog,which)->{
                if(which==0){
                    Intent i=new Intent(Intent.ACTION_VIEW,Uri.parse(AMO_PAGE));
                    try{a.startActivity(i);}catch(RuntimeException ignored){
                        message(a,"无法打开扩展介绍页面");
                    }
                }else if(which==1)offerInstall(a);
                else if(which==2)showVerificationCompatibilityGuide(a);
                else listAndManage(a);
            }).setNegativeButton("取消",null).show();
    }

    private static void message(Activity a,String m){
        if(a!=null&&!a.isDestroyed()&&!a.isFinishing())
            Toast.makeText(a,m,Toast.LENGTH_LONG).show();
    }

    /** A documented user-controlled exception, never a challenge bypass. */
    private static void showVerificationCompatibilityGuide(Activity a){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        new AlertDialog.Builder(a)
            .setTitle("Timezone Guard · Cloudflare 兼容设置")
            .setMessage("如果启用第三方时区插件后反复出现人机验证，请先在插件设置中关闭 Spoof HTTP Headers，" +
                "并将出现验证循环的网站主域名添加到 Site Exceptions（每行一个，不要填写完整 URL）。\\n\\n" +
                "例外网站及其框架会使用浏览器原生时区；其他网站仍按你选择的时区显示。" +
                "保存后完整关闭并重新打开受影响网页。请自己手动完成网站验证。" +
                "\\n\\n此操作不修改 Cookie、账号空间、登录信息，不保证任何网站一定通过验证。" +
                "如仍然循环，请关闭或卸载该扩展。")
            .setNegativeButton("返回",null)
            .setPositiveButton("打开已安装插件设置",(d,w)->listAndManage(a))
            .show();
    }

    static Object originalRuntime() throws Exception{
        Class<?> c=Class.forName("org.mozilla.geckoview.GeckoRuntime");
        Method m=c.getDeclaredMethod("getInstance");m.setAccessible(true);
        Object rt=m.invoke(null);
        if(rt==null)throw new IllegalStateException("ORIGINAL_GECKO_RUNTIME_NOT_STARTED");
        return rt;
    }
    private static Object controller(Object rt)throws Exception{
        return rt.getClass().getMethod("getWebExtensionController").invoke(rt);
    }

    private interface Delivered{void value(Object result);void error(Throwable error);}
    private static Object asyncCallback(Class<?> consumer,java.util.function.Consumer<Object> run){
        return Proxy.newProxyInstance(consumer.getClassLoader(),new Class[]{consumer},
            (proxy,m,args)->{
                if("accept".equals(m.getName())){
                    run.accept(args==null||args.length==0?null:args[0]);return null;
                }
                if("toString".equals(m.getName()))return "OGTZ03_GeckoResult_Consumer";
                if("hashCode".equals(m.getName()))return System.identityHashCode(proxy);
                if("equals".equals(m.getName()))return proxy==args[0];
                return null;
            });
    }
    private static void observe(Object result,Delivered delivered)throws Exception{
        Class<?> consumer=Class.forName("org.mozilla.geckoview.GeckoResult$Consumer");
        Object ok=asyncCallback(consumer,delivered::value);
        Object no=asyncCallback(consumer,v->delivered.error(
            v instanceof Throwable?(Throwable)v:new Exception("UNKNOWN_GECKO_ERROR")));
        result.getClass().getMethod("accept",consumer,consumer).invoke(result,ok,no);
    }
    private static Object promptResponse(boolean allow) throws Exception{
        Class<?> response=Class.forName(
            "org.mozilla.geckoview.WebExtension$PermissionPromptResponse");
        // Private-browsing access & technical data collection remain denied.
        return response.getConstructor(Boolean.class,Boolean.class,Boolean.class)
            .newInstance(allow,Boolean.FALSE,Boolean.FALSE);
    }
    private static void complete(Object pending,Object value){
        try{pending.getClass().getMethod("complete",Object.class).invoke(pending,value);}
        catch(Exception ignored){}
    }
    private static Object permissionDelegate(Activity a,Class<?> iface,boolean fox)
            throws Exception{
        return Proxy.newProxyInstance(iface.getClassLoader(),new Class[]{iface},
            (proxy,m,args)->{
                if("onInstallPromptRequest".equals(m.getName())){
                    Object pending=Class.forName("org.mozilla.geckoview.GeckoResult")
                        .getConstructor().newInstance();
                    a.runOnUiThread(()->{
                        try{
                            if(a.isDestroyed()||a.isFinishing()){
                                complete(pending,promptResponse(false));return;
                            }
                            Object extension=args[0];
                            Object id=extension.getClass().getField("id").get(extension);
                            if(!(fox?FOX_ID:ADDON_ID).equals(id)){
                                complete(pending,promptResponse(false));return;
                            }
                            String perms=java.util.Arrays.toString((String[])args[1]);
                            String origins=java.util.Arrays.toString((String[])args[2]);
                            String collection=java.util.Arrays.toString((String[])args[3]);
                            new AlertDialog.Builder(a)
                                .setTitle(fox?"确认授予 FoxyProxy 权限？":"确认授予 Timezone Guard 权限？")
                                .setMessage("来源：Mozilla Add-ons，扩展 ID 已核验。"+
                                    "\n\n权限："+perms+
                                    "\n网站访问范围："+origins+
                                    "\n数据收集权限："+collection+
                                    "\n\n此第三方扩展可能访问全部网页登录页面。"+
                                    "仅授权普通网页，不授权隐私浏览/技术数据收集。"+
                                    "同意后扩展将持续安装，直至主动卸载。")
                                .setPositiveButton("授予并安装",(d,w)->{
                                    try{complete(pending,promptResponse(true));}
                                    catch(Exception e){complete(pending,null);}
                                })
                                .setNegativeButton("拒绝",(d,w)->{
                                    try{complete(pending,promptResponse(false));}
                                    catch(Exception e){complete(pending,null);}
                                })
                                .setOnCancelListener(d->{
                                    try{complete(pending,promptResponse(false));}
                                    catch(Exception e){complete(pending,null);}
                                }).show();
                        }catch(Exception e){complete(pending,null);}
                    });
                    return pending;
                }
                if("onOptionalPrompt".equals(m.getName())||
                    "onUpdatePrompt".equals(m.getName())){
                    // Do not grant extra permissions silently.
                    return Class.forName("org.mozilla.geckoview.GeckoResult")
                        .getMethod("deny").invoke(null);
                }
                if("hashCode".equals(m.getName()))return System.identityHashCode(proxy);
                if("equals".equals(m.getName()))return proxy==args[0];
                if("toString".equals(m.getName()))return "OGTZ03_Consent_Delegate";
                return null;
            });
    }
    private static void offerInstall(Activity a){
        new AlertDialog.Builder(a)
            .setTitle("只进行一次手动扩展安装？")
            .setMessage("将从 Mozilla 官方站点获取固定版本 1.7 的签名 XPI。"+
                "\n可能影响主账号和全部辅助 Gecko 页面。"+
                "不会改变手机时区，不会打开远程调试，也不会自动开启其他插件。"+
                "\n\n安装完成之后仍须在扩展内选定 IANA 时区并真机检查。")
            .setNegativeButton("取消",null)
            .setPositiveButton("继续到权限确认",(d,w)->install(a))
            .show();
    }

    private static void install(Activity a){install(a,false);}
    private static void install(Activity a,boolean fox){
        if(!busy.compareAndSet(false,true)){message(a,"已有扩展操作进行中");return;}
        final Object ct;final Object prior;final Object delegate;
        try{
            ct=controller(originalRuntime());
            prior=ct.getClass().getMethod("getPromptDelegate").invoke(ct);
            // Global prompt delegates can be owned by other integrations:
            // never replace them, even temporarily.
            if(prior!=null)throw new IllegalStateException("EXISTING_ADDON_PROMPT_DELEGATE");
            Class<?> iface=Class.forName(
                "org.mozilla.geckoview.WebExtensionController$PromptDelegate");
            delegate=permissionDelegate(a,iface,fox);
            ct.getClass().getMethod("setPromptDelegate",iface).invoke(ct,delegate);
        }catch(Exception e){
            busy.set(false);
            message(a,"未开始安装：Gecko 扩展接口不可用或已有权限管理器");
            return;
        }
        HandlerThread thread=new HandlerThread("OGTZ03-gecko-addon");
        thread.start();
        new Handler(thread.getLooper()).post(()->{
            try{
                Object pending=ct.getClass().getMethod("install",String.class)
                    .invoke(ct,fox?FOX_XPI:SIGNED_XPI);
                observe(pending,new Delivered(){
                    private void finish(Object ext,Throwable failure){
                        a.runOnUiThread(()->{
                            try{
                                Class<?> iface=Class.forName(
                                    "org.mozilla.geckoview.WebExtensionController$PromptDelegate");
                                Object current=ct.getClass().getMethod("getPromptDelegate").invoke(ct);
                                if(current==delegate)
                                    ct.getClass().getMethod("setPromptDelegate",iface)
                                        .invoke(ct,(Object)null);
                            }catch(Exception ignored){}
                            busy.set(false);
                            if(failure!=null){
                                message(a,"插件未成功安装：签名、权限或 Gecko 兼容性验证失败");
                            }else if(ext!=null){
                                message(a,fox?"FoxyProxy 已安装；代理尚未验证，请检查设置":"扩展已安装；尚未验证网页时区效果，请设置并检测");
                                if(fox)openFoxOptions(a,ext);else openPopup(a,ext);
                            }
                        });
                        thread.quitSafely();
                    }
                    @Override public void value(Object ext){finish(ext,null);}
                    @Override public void error(Throwable e){finish(null,e);}
                });
            }catch(Exception e){
                a.runOnUiThread(()->{
                    try{
                        Class<?> iface=Class.forName(
                            "org.mozilla.geckoview.WebExtensionController$PromptDelegate");
                        Object current=ct.getClass().getMethod("getPromptDelegate").invoke(ct);
                        if(current==delegate)ct.getClass().getMethod("setPromptDelegate",iface)
                            .invoke(ct,(Object)null);
                    }catch(Exception ignored){}
                    busy.set(false);
                    message(a,"安装接口调用失败，未授权更改系统或账号");
                });
                thread.quitSafely();
            }
        });
    }

    // A guest has no saved account slot. Reuse the installed extension
    // manager without creating, selecting or persisting an account.
    static void showGuestPermissions(Activity a){
        if(a==null||a.isFinishing()||a.isDestroyed())return;
        new AlertDialog.Builder(a).setTitle("临时空间 · 扩展权限")
            .setMessage("普通账号与临时空间使用同一已安装扩展；隐私浏览访问须单独授权。")
            .setItems(new String[]{"Timezone Guard","FoxyProxy Standard"},
                (d,i)->{if(i==0)listAndManage(a);else listAndManage(a,true);})
            .setNegativeButton("取消",null).show();
    }

    private static void listAndManage(Activity a){listAndManage(a,false);}
    // Explicit UI shortcut: resolve the installed signed extension, then open
    // its own global mode page. Never select or persist a proxy on behalf of a user.
    static void quickFox(Activity a,boolean options){
        listAndManage(a,true,options?2:1);
    }
    private static void listAndManage(Activity a,boolean fox){listAndManage(a,fox,0);}
    private static void listAndManage(Activity a,boolean fox,int quick){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        if(!busy.compareAndSet(false,true)){message(a,"已有扩展操作进行中");return;}
        HandlerThread thread=new HandlerThread("OGTZ03-gecko-list");
        thread.start();
        new Handler(thread.getLooper()).post(()->{
            try{
                Object ct=controller(originalRuntime());
                Object pending=ct.getClass().getMethod("list").invoke(ct);
                observe(pending,new Delivered(){
                    @Override public void value(Object data){
                        thread.quitSafely();busy.set(false);
                        a.runOnUiThread(()->{
                            if(a.isDestroyed()||a.isFinishing())return;
                            Object found=null;
                            if(data instanceof List)for(Object ext:(List<?>)data){
                                try{
                                    if((fox?FOX_ID:ADDON_ID).equals(ext.getClass().getField("id").get(ext))){
                                        found=ext;break;
                                    }
                                }catch(Exception ignored){}
                            }
                            if(found==null){
                                if(fox&&quick!=0&&data instanceof List){
                                    showFox(a);return;
                                }
                                message(a,fox?"当前 GeckoRuntime 未安装 FoxyProxy 或无法读取扩展":"当前 GeckoRuntime 未安装 Timezone Guard");return;
                            }
                            final Object addon=found;
                            if(fox){
                                if(quick!=0){openFoxPage(a,addon,quick==1);return;}
                                Boolean allowed=privatePermission(addon,true);
                                new AlertDialog.Builder(a).setTitle("已安装：FoxyProxy Standard · 全局共享")
                                    .setItems(new String[]{"编辑代理列表（共享运行时）","选择全局代理模式（非临时标签）",
                                        allowed==null?"临时空间权限：无法核验":
                                            allowed?"撤销临时空间访问（已允许）":"允许临时空间访问（当前关闭）",
                                        "卸载 FoxyProxy"},
                                        (d,i)->{
                                            if(i==0)openFoxOptions(a,addon);
                                            else if(i==1)openFoxPage(a,addon,true);
                                            else if(i==2){
                                                if(allowed==null)message(a,"无法核验权限，未修改");
                                                else confirmPrivatePermission(a,addon,!allowed,true);
                                            }else confirmUninstall(a,addon,true);
                                        })
                                    .setNegativeButton("关闭",null).show();
                                return;
                            }
                            Boolean allowed=privatePermission(addon);
                            new AlertDialog.Builder(a)
                                .setTitle("已安装：Timezone Guard")
                                .setItems(new String[]{
                                    "打开时区设置（手机全屏 + 可搜索选择框）",
                                    allowed==null?"临时空间扩展权限：无法读取":
                                        allowed?"撤销临时空间扩展权限（已允许）":
                                        "允许在临时空间运行（当前关闭）",
                                    "卸载第三方扩展 · 恢复原生 JS 时区"
                                },(d,index)->{
                                    if(index==0)openPopup(a,addon);
                                    else if(index==1){
                                        if(allowed==null)message(a,"当前 Gecko 无法核验私密浏览权限，不修改授权");
                                        else confirmPrivatePermission(a,addon,!allowed);
                                    }else confirmUninstall(a,addon);
                                }).setNegativeButton("关闭",null).show();
                        });
                    }
                    @Override public void error(Throwable err){
                        thread.quitSafely();busy.set(false);
                        a.runOnUiThread(()->message(a,"无法读取 Gecko 已安装扩展"));
                    }
                });
            }catch(Exception e){
                thread.quitSafely();busy.set(false);
                a.runOnUiThread(()->message(a,"原版 GeckoRuntime 尚未启动或不支持扩展查询"));
            }
        });
    }
    // Do not change the default install prompt or grant private access silently.
    private static Boolean privatePermission(Object addon){return privatePermission(addon,false);}
    private static Boolean privatePermission(Object addon,boolean fox){
        try{
            if(!(fox?FOX_ID:ADDON_ID).equals(addon.getClass().getField("id").get(addon)))return null;
            Object metadata=addon.getClass().getField("metaData").get(addon);
            return metadata.getClass().getField("allowedInPrivateBrowsing").getBoolean(metadata);
        }catch(Exception unsupported){return null;}
    }
    private static void confirmPrivatePermission(Activity a,Object addon,boolean allow){
        confirmPrivatePermission(a,addon,allow,false);
    }
    private static void confirmPrivatePermission(Activity a,Object addon,boolean allow,boolean fox){
        if(a.isFinishing()||a.isDestroyed())return;
        new AlertDialog.Builder(a)
            .setTitle(allow?(fox?"允许 FoxyProxy 访问临时空间？":"允许 Timezone Guard 访问临时空间？"):"撤销临时空间访问权限？")
            .setMessage(allow
                ?"该第三方扩展可能读取或修改私密网页内容，包括登录页面；扩展自己的设置可能跨普通与临时空间保留。仅在你同意后授权。不关闭 Gecko 私密模式，不合并或复制账号 Cookie。"
                :"仅撤销此扩展的私密网页访问。FoxyProxy 的全局代理功能可能需要此权限，撤销后请检查实际网络行为。")
            .setNegativeButton("取消",null)
            .setPositiveButton(allow?"允许":"撤销",(d,w)->{
                if(!busy.compareAndSet(false,true)){message(a,"已有扩展操作进行中");return;}
                HandlerThread thread=new HandlerThread("OGTZ-private-permission");
                thread.start();
                new Handler(thread.getLooper()).post(()->{
                    try{
                        Object ct=controller(originalRuntime());
                        Class<?> wc=Class.forName("org.mozilla.geckoview.WebExtension");
                        if(privatePermission(addon,fox)==null)
                            throw new IllegalStateException("unknown_private_permission");
                        Object pending=ct.getClass()
                            .getMethod("setAllowedInPrivateBrowsing",wc,boolean.class)
                            .invoke(ct,addon,allow);
                        observe(pending,new Delivered(){
                            @Override public void value(Object updated){
                                Boolean observed=privatePermission(updated,fox);
                                thread.quitSafely();busy.set(false);
                                a.runOnUiThread(()->message(a,
                                    Boolean.valueOf(allow).equals(observed)
                                    ?(allow?"已授权临时空间；请关闭并重新打开临时网页测试":"已撤销；请关闭并重新打开临时网页")
                                    :"Gecko 未确认目标权限状态，请重新查看已安装扩展"));
                            }
                            @Override public void error(Throwable err){
                                thread.quitSafely();busy.set(false);
                                a.runOnUiThread(()->message(a,"扩展权限修改失败；请重新检查实际状态"));
                            }
                        });
                    }catch(Exception failed){
                        thread.quitSafely();busy.set(false);
                        a.runOnUiThread(()->message(a,"当前 Gecko 不支持或无法修改临时空间扩展权限"));
                    }
                });
            }).show();
    }

    private static void confirmUninstall(Activity a,Object addon){confirmUninstall(a,addon,false);}
    private static void confirmUninstall(Activity a,Object addon,boolean fox){
        new AlertDialog.Builder(a).setTitle(fox?"卸载 FoxyProxy？":"卸载 Timezone Guard？")
            .setMessage("将移除扩展及其扩展存储，原有账号 Cookie 与 GeckoSession 不清理。"+
                "\n正在打开的网页可能需要手动重新加载，才能恢复原生环境。")
            .setNegativeButton("取消",null)
            .setPositiveButton("确认卸载",(d,w)->{
                if(!busy.compareAndSet(false,true))return;
                HandlerThread thread=new HandlerThread("OGTZ03-gecko-remove");
                thread.start();
                new Handler(thread.getLooper()).post(()->{
                    try{
                        Object ct=controller(originalRuntime());
                        Class<?> wc=Class.forName("org.mozilla.geckoview.WebExtension");
                        Object p=ct.getClass().getMethod("uninstall",wc).invoke(ct,addon);
                        observe(p,new Delivered(){
                            @Override public void value(Object ignored){
                                thread.quitSafely();busy.set(false);
                                a.runOnUiThread(()->message(a,fox?"FoxyProxy 已卸载；请检查当前网络连接":"扩展已卸载；请手动重新打开网站测试"));
                            }
                            @Override public void error(Throwable e){
                                thread.quitSafely();busy.set(false);
                                a.runOnUiThread(()->message(a,"卸载失败，扩展状态未确认"));
                            }
                        });
                    }catch(Exception e){
                        thread.quitSafely();busy.set(false);
                        a.runOnUiThread(()->message(a,"卸载接口调用失败"));
                    }
                });
            }).show();
    }
    private static void openFoxOptions(Activity a,Object addon){openFoxPage(a,addon,false);}
    private static void openFoxPage(Activity a,Object addon,boolean popup){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        try{
            if(!FOX_ID.equals(addon.getClass().getField("id").get(addon)))
                throw new IllegalStateException("wrong_extension");
            Object meta=addon.getClass().getField("metaData").get(addon);
            String base=(String)meta.getClass().getField("baseUrl").get(meta);
            if(base==null||!base.matches("moz-extension://[a-fA-F0-9-]{36}/"))
                throw new IllegalStateException("INVALID_EXTENSION_ORIGIN");
            Intent i=new Intent(a,CompatSettingsActivity.class);
            i.putExtra(CompatSettingsActivity.EXTRA_TIMEZONE_ADDON_URL,base+(popup?"content/popup.html":"content/options.html"));
            a.startActivity(i);
        }catch(Exception failed){message(a,"FoxyProxy 设置页无法打开；未修改账号数据");}
    }
    private static void openPopup(Activity a,Object addon){
        if(a==null||a.isDestroyed()||a.isFinishing())return;
        try{
            Object meta=addon.getClass().getField("metaData").get(addon);
            String base=(String)meta.getClass().getField("baseUrl").get(meta);
            if(base==null||!base.startsWith("moz-extension://")||!base.endsWith("/"))
                throw new IllegalStateException("INVALID_EXTENSION_ORIGIN");
            // OGTZ07: use the already-declared app Activity rather than an
            // AlertDialog-hosted GeckoView. Activity-owned windows give
            // GeckoView a normal Android InputConnection/IME lifecycle on
            // Android 16 and OEM keyboards.
            Intent i=new Intent(a,CompatSettingsActivity.class);
            i.putExtra(CompatSettingsActivity.EXTRA_TIMEZONE_ADDON_URL,
                base+"frontend/popup.html");
            a.startActivity(i);
        }catch(Exception failed){
            message(a,"插件设置界面启动失败；原账号和插件存储未改变");
        }
    }
}
