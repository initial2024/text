package com.omnigate.integrated;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.TextView;
import java.lang.reflect.Proxy;

/** User-initiated diagnostics through the existing Gecko session, not an
 * independent HTTP client. No credentials, headers, IP, URLs or browsing
 * history are recorded by the native status handler. */
final class FoxyProxyDiagnostics {
    static final String IP_TEST="https://api.ipify.org/?format=json";
    private FoxyProxyDiagnostics(){}
    static String explanation(Object error){
        if(error==null)return "未知网络错误";
        try{
            int code=error.getClass().getField("code").getInt(error);
            String[][] names={
                {"ERROR_PROXY_CONNECTION_REFUSED","代理服务器拒绝连接"},
                {"ERROR_UNKNOWN_PROXY_HOST","无法解析代理服务器地址"},
                {"ERROR_NET_TIMEOUT","网络连接超时"},
                {"ERROR_CONNECTION_REFUSED","服务器拒绝连接"},
                {"ERROR_UNKNOWN_HOST","无法解析目标网站地址"},
                {"ERROR_NET_RESET","连接被重置"},
                {"ERROR_OFFLINE","当前网络离线"},
                {"ERROR_SECURITY_BAD_CERT","证书无效或不受信任"},
                {"ERROR_SECURITY_SSL","TLS 握手失败"}
            };
            for(String[] n:names)try{
                if(error.getClass().getField(n[0]).getInt(null)==code)return n[1]+" ("+n[0]+")";
            }catch(ReflectiveOperationException unavailable){}
        }catch(Exception unavailable){}
        return "网页请求失败，具体原因尚未确定";
    }
    // Notify WebExtensions of the actual foreground tab. This is different
    // from GeckoSession.setActive(), which controls content lifecycle.
    static void tabActive(Object session,boolean active){
        if(session==null)return;
        try{
            if(!Boolean.TRUE.equals(session.getClass().getMethod("isOpen").invoke(session)))return;
            Object runtime=GeckoTimezoneAddonUi.originalRuntime();
            Object controller=runtime.getClass().getMethod("getWebExtensionController").invoke(runtime);
            controller.getClass().getMethod("setTabActive",
                Class.forName("org.mozilla.geckoview.GeckoSession"),boolean.class)
                .invoke(controller,session,active);
        }catch(Exception unsupported){
            android.util.Log.w("OmniPawsFox","native_tab_activation_unavailable");
        }
    }
    static void load(Activity a,Object session,String url){
        if(a.isFinishing()||a.isDestroyed())return;
        try{session.getClass().getMethod("loadUri",String.class).invoke(session,url);}
        catch(Exception e){android.widget.Toast.makeText(a,"Gecko 请求未启动",android.widget.Toast.LENGTH_SHORT).show();}
    }
    static void checkIp(Activity a,Object session){
        new AlertDialog.Builder(a).setTitle("检查实际出口 IP")
            .setMessage("将在当前 Gecko 扩展设置会话访问 api.ipify.org。该服务会接收请求的出口 IP；不会提交密码。测试不使用系统浏览器或独立 HTTP 客户端。容器规则可能使普通账号的结果不同。")
            .setNegativeButton("取消",null).setPositiveButton("开始检测",(d,w)->load(a,session,IP_TEST)).show();
    }
    static void install(Activity a,Object session,TextView status)throws Exception{
        Class<?> nav=Class.forName("org.mozilla.geckoview.GeckoSession$NavigationDelegate");
        Object delegate=Proxy.newProxyInstance(nav.getClassLoader(),new Class<?>[]{nav},(o,m,args)->{
            String name=m.getName();
            if("hashCode".equals(name))return System.identityHashCode(o);
            if("equals".equals(name))return args!=null&&args.length==1&&args[0]==o;
            if("toString".equals(name))return "FoxyProxyDiagnosticsNavigation";
            if("onLoadError".equals(name)&&args!=null&&args.length>=3&&args[0]==session){
                String msg=explanation(args[2])+"\n"+GeckoPageFailureUi.detail(args[2]);
                a.runOnUiThread(()->{if(!a.isFinishing()&&!a.isDestroyed())status.setText(msg);});
                return GeckoPageFailureUi.response("WEB",args[2]);
            }
            if("onNewSession".equals(name))return null;
            return null;
        });
        session.getClass().getMethod("setNavigationDelegate",nav).invoke(session,delegate);
        Class<?> progress=Class.forName("org.mozilla.geckoview.GeckoSession$ProgressDelegate");
        Object observer=Proxy.newProxyInstance(progress.getClassLoader(),new Class<?>[]{progress},(o,m,args)->{
            String name=m.getName();
            if("hashCode".equals(name))return System.identityHashCode(o);
            if("equals".equals(name))return args!=null&&args.length==1&&args[0]==o;
            if("toString".equals(name))return "FoxyProxyDiagnosticsProgress";
            if(args!=null&&args.length>=2&&args[0]==session){
                if("onPageStart".equals(name))a.runOnUiThread(()->{
                    if(!a.isFinishing()&&!a.isDestroyed())status.setText("Gecko 正在加载；尚未验证代理。");
                });
                if("onPageStop".equals(name)&&Boolean.TRUE.equals(args[1]))a.runOnUiThread(()->{
                    if(!a.isFinishing()&&!a.isDestroyed()&&!status.getText().toString().contains("GECKO_NETWORK_ERROR"))
                        status.setText("页面加载完成。出口 IP 以检测页面实际结果为准。");
                });
            }
            return null;
        });
        session.getClass().getMethod("setProgressDelegate",progress).invoke(session,observer);
    }
}
