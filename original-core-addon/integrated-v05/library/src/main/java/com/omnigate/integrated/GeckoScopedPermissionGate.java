package com.omnigate.integrated;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.util.Log;
import android.widget.Toast;
import java.lang.reflect.Proxy;
import java.util.function.BooleanSupplier;

/**
 * Auxiliary Gecko session site permission gate.
 * Android OS permissions are NEVER requested/granted by this component.
 * A website grant cannot upgrade the Android application's permission set.
 * User choices apply solely to the owned GeckoSession/contextId.
 */
final class GeckoScopedPermissionGate {
    private static final String TAG="OmniGateSitePerm";
    private GeckoScopedPermissionGate() {}

    private static Class<?> load(String name)throws Exception {
        return Class.forName(name);
    }
    private static Object newResult(Object decision)throws Exception {
        Object result=load("org.mozilla.geckoview.GeckoResult")
            .getConstructor().newInstance();
        result.getClass().getMethod("complete",Object.class).invoke(result,decision);
        return result;
    }
    private static int constant(Class<?> type,String name)throws Exception{
        return type.getField(name).getInt(null);
    }
    /**
     * Site permission contextId from Gecko must match the selected slot,
     * not a shared default/foreign profile.
     */
    static boolean install(Context c,Object ownedSession,String contextId,BooleanSupplier owner){
        return install(c,ownedSession,contextId,false,owner);
    }
    static boolean install(Context c,Object ownedSession,String contextId,boolean guest,BooleanSupplier owner){
        if(c==null||ownedSession==null||owner==null||
            !AccountBrowserSlots.validSessionId(contextId)||guest!=AccountBrowserSlots.isGuestId(contextId))
            throw new IllegalArgumentException("site_permission_context_invalid");
        try {
            // A delayed lookup or dialog must not outlive its delegate, even
            // during a handoff that retains the same session and context.
            final java.lang.reflect.Method getter=ownedSession.getClass().getMethod("getPermissionDelegate");
            final Object[] registered=new Object[1];
            BooleanSupplier currentOwner=()->{
                try{return registered[0]!=null&&getter.invoke(ownedSession)==registered[0]&&owner.getAsBoolean();}
                catch(Exception unavailable){return false;}
            };
            final GeckoPlaybackPermissions.Prompt prompts = c instanceof Activity
                    ? new GeckoPlaybackPermissions.Prompt((Activity)c,ownedSession,contextId,guest,currentOwner) : null;
            Class<?> delegate=load("org.mozilla.geckoview.GeckoSession$PermissionDelegate");
            Class<?> content=load("org.mozilla.geckoview.GeckoSession$PermissionDelegate$ContentPermission");
            Object impl=Proxy.newProxyInstance(delegate.getClassLoader(),
                new Class<?>[]{delegate},(proxy,method,args)->{
                    String event=method.getName();
                    if("hashCode".equals(event))return System.identityHashCode(proxy);
                    if("equals".equals(event))return args!=null&&args.length>0&&proxy==args[0];
                    if("toString".equals(event))return "OmniGateScopedPermissionGate";
                    if(args==null||args.length<2)return null;
                    if("onAndroidPermissionsRequest".equals(event)){
                        if(args.length<3)return null;
                        Object callback=args[2];
                        // This callback is an app-wide Android capability,
                        // NOT a contextId-scoped website permission. Even if
                        // the app has hardware grants from another workflow,
                        // a web account cannot silently inherit them.
                        callback.getClass().getMethod("reject").invoke(callback);
                        return null;
                    }
                    if("onContentPermissionRequest".equals(event)){
                        int deny=constant(content,"VALUE_DENY");
                        if(args[0]!=ownedSession||prompts==null||!currentOwner.getAsBoolean())return newResult(deny);
                        try{return prompts.request(args[1]);}
                        catch(Exception invalid){return newResult(deny);}
                    }
                    if("onMediaPermissionRequest".equals(event)){
                        // Camera/microphone are physical device resources.
                        // For now reject them entirely until Android hardware
                        // lifecycle revocation passes actual device testing.
                        if(args.length>4)reject(args[4]);
                        return null;
                    }
                    return null;
                });
            registered[0]=impl;
            ownedSession.getClass().getMethod("setPermissionDelegate",delegate)
                .invoke(ownedSession,impl);
            Object installed=getter.invoke(ownedSession);
            if(installed!=impl)throw new IllegalStateException("gecko_permission_owner_mismatch");
            if(prompts!=null)prompts.rememberRegistration();
            return true;
        }catch(Throwable unavailable){
            // A failed permission hook may not fall back to Gecko defaults:
            // callers abort and close the auxiliary session.
            Log.w(TAG,"site_permission_gate_unavailable",unavailable);
            throw new IllegalStateException("gecko_permission_gate_unavailable",unavailable);
        }
    }

    /**
     * Reset only persisted Gecko website permissions belonging to this slot.
     * No site cookies, authentication state or Android OS permissions are
     * deleted; the matching open session is closed first to stop active media.
     */
    static void offerReset(Activity activity,String provider,int slot){
        if(activity==null||activity.isFinishing()||activity.isDestroyed()||
            !AccountBrowserSlots.supported(provider)||
            slot<0||slot>=AccountBrowserStore.count(activity,provider))return;
        final String id;
        try{id=AccountBrowserStore.savedContextId(activity,provider,slot);}
        catch(RuntimeException invalid){
            Toast.makeText(activity,"空间登记异常，请先核对账号",Toast.LENGTH_LONG).show();
            return;
        }
        if(id==null){
            Toast.makeText(activity,"尚未打开的空间无需重置",Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(activity)
            .setTitle("重置当前账号空间的网页权限")
            .setMessage("仅重置此 Gecko 账号空间已保存的网页允许/拒绝记录，"+
                "不清除 Cookie、登录数据、下载文件或其他账号空间。"+
                "\\n为停止正在进行的网页相机、麦克风等操作，当前网页会话将被关闭；"+
                "需要你再次手动打开。Android 系统权限仍须在系统设置中管理。")
            .setNegativeButton("取消",null)
            .setPositiveButton("关闭当前网页并重置",(d,w)->resetStored(activity,id,provider,slot))
            .show();
    }
    private static void checkOwner(Activity activity,String id,String provider,int slot){
        if(activity.isFinishing()||activity.isDestroyed()||
           !AccountBrowserStore.owns(activity,provider,slot,id))
            throw new IllegalStateException("permission_owner_changed");
    }
    private static void resetStored(Activity activity,String id,String provider,int slot){
        try{
            checkOwner(activity,id,provider,slot);
            AccountStorageCleaner.closeCurrentPage(provider,slot);
            checkOwner(activity,id,provider,slot);
            Class<?> runtime=load("org.mozilla.geckoview.GeckoRuntime");
            java.lang.reflect.Method getter=runtime.getDeclaredMethod("getInstance");
            getter.setAccessible(true);
            Object existing=getter.invoke(null);
            if(existing==null)throw new IllegalStateException("gecko_runtime_not_ready");
            Object storage=runtime.getMethod("getStorageController").invoke(existing);
            Object result=storage.getClass().getMethod("getAllPermissions").invoke(storage);
            Class<?> listener=load("org.mozilla.geckoview.GeckoResult$Consumer");
            Class<?> content=load(
                "org.mozilla.geckoview.GeckoSession$PermissionDelegate$ContentPermission");
            int prompt=constant(content,"VALUE_PROMPT");
            Object ok=Proxy.newProxyInstance(listener.getClassLoader(),
                new Class<?>[]{listener},(proxy,method,args)->{
                    if(!"accept".equals(method.getName()))return null;
                    int count=0;
                    try{
                        if(args==null||args.length!=1||!(args[0] instanceof java.util.List))
                            throw new IllegalStateException("invalid_permission_list");
                        checkOwner(activity,id,provider,slot);
                        java.util.List<?> perms=(java.util.List<?>)args[0];
                        if(perms.size()>4096)throw new IllegalStateException("permission_list_too_large");
                        for(Object p:perms){
                            if(p==null||!content.isInstance(p))continue;
                            String actual=(String)content.getField("contextId").get(p);
                            if(!id.equals(actual)||content.getField("privateMode").getBoolean(p))continue;
                            if(content.getField("value").getInt(p)==prompt)continue;
                            synchronized(AccountBrowserStore.class){
                                checkOwner(activity,id,provider,slot);
                                storage.getClass().getMethod("setPermission",content,int.class)
                                    .invoke(storage,p,prompt);
                                count++;
                            }
                        }
                        final int updated=count;
                        activity.runOnUiThread(()->Toast.makeText(activity,
                            "仅当前空间已提交 "+updated+" 项网页权限重置；系统权限没有变化",
                            Toast.LENGTH_LONG).show());
                    }catch(Throwable failure){
                        activity.runOnUiThread(()->Toast.makeText(activity,
                            "权限重置未全部完成："+failure.getClass().getSimpleName(),
                            Toast.LENGTH_LONG).show());
                    }
                    return null;
                });
            Object fail=Proxy.newProxyInstance(listener.getClassLoader(),
                new Class<?>[]{listener},(proxy,method,args)->{
                    if("accept".equals(method.getName()))
                        activity.runOnUiThread(()->Toast.makeText(activity,
                            "读取 Gecko 网页权限失败，未尝试跨账号清除",
                            Toast.LENGTH_LONG).show());
                    return null;
                });
            result.getClass().getMethod("accept",listener,listener)
                .invoke(result,ok,fail);
        }catch(Throwable error){
            Toast.makeText(activity,"无法安全重置："+
                error.getClass().getSimpleName()+"；不会清除其他账号",
                Toast.LENGTH_LONG).show();
        }
    }

    private static void reject(Object callback){
        try{callback.getClass().getMethod("reject").invoke(callback);}
        catch(Throwable ignored){}
    }
}
