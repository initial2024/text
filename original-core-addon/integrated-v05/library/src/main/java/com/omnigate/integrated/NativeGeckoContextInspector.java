package com.omnigate.integrated;

import android.app.Activity;
import java.lang.reflect.Field;

/**
 * Exact v1.0.5 native DEX contract (read-only):
 * MainActivity.{browser,driver,server};
 * ProviderBrowser.{bridge,session,view,provider};
 * WebDriver.{bridge,provider};
 * GeckoBridge.session; ApiServer.{driver,provider}.
 *
 * No heuristic object graph scans, no cookie access. Context is immutable
 * after GeckoSession.open(). Unknown/different references FAIL CLOSED.
 */
final class NativeGeckoContextInspector {
    private NativeGeckoContextInspector(){}
    /** Gecko 153 checks the UI thread in isOpen(). Never hold a registry
     * monitor while a worker waits, and never submit anything on timeout. */
    private static boolean onUi(java.util.concurrent.Callable<Boolean> check){
        android.os.Looper main=android.os.Looper.getMainLooper();
        java.util.concurrent.FutureTask<Boolean> task=new java.util.concurrent.FutureTask<>(check);
        try{
            if(android.os.Looper.myLooper()==main)return check.call();
            if(!new android.os.Handler(main).post(task))return false;
            return task.get(1500,java.util.concurrent.TimeUnit.MILLISECONDS);
        }catch(InterruptedException interrupted){
            Thread.currentThread().interrupt();
            return false;
        }catch(Exception unavailable){return false;}
        finally{task.cancel(false);}
    }
    static final class Endpoint {
        final Object host,server,driver,socket;
        Endpoint(Object host,Object server,Object driver,Object socket){
            this.host=host;this.server=server;this.driver=driver;this.socket=socket;
        }
        boolean same(Endpoint other){
            return other!=null&&host==other.host&&server==other.server&&driver==other.driver&&socket==other.socket;
        }
    }
    private static Object field(Object object,String name)throws Exception{
        if(object==null)throw new IllegalStateException("native_owner_null");
        Field f=object.getClass().getDeclaredField(name);
        f.setAccessible(true);
        Object v=f.get(object);
        if(v==null)throw new IllegalStateException("native_field_null");
        return v;
    }
    /** A default-context driver must not be confused with an auxiliary
     * login. Keep object identity only for the duration of this request. */
    static final class Identity {
        private final Object driver,bridge,session,provider;
        private final String channel,context;
        Identity(Object driver,String channel,String context)throws Exception{
            this.driver=driver;
            this.channel=channel;
            this.context=context;
            this.provider=field(driver,"provider");
            this.bridge=field(driver,"bridge");
            this.session=field(bridge,"session");
            if(!matches(driver))throw new IllegalStateException("native_identity_unverified");
        }
        Object session(){return session;}
        Object bridge(){return bridge;}
        Object provider(){return provider;}
        boolean matches(Object candidate){
            return onUi(()->matchesOnUi(candidate));
        }
        private boolean matchesOnUi(Object candidate){
            try{
                if(candidate!=driver||field(candidate,"provider")!=provider||
                    field(candidate,"bridge")!=bridge||field(bridge,"session")!=session||
                    field(bridge,"provider")!=provider||!AccountBrowserSlots.nativeExecutorSupported(channel))
                    return false;
                Object model=provider.getClass().getMethod("getModel").invoke(provider);
                return model instanceof String&&channel.equals(ProviderRiskScopes.fromModel((String)model))
                    &&normalSession(session,context);
            }catch(Exception lost){return false;}
        }
    }
    private static boolean normalSession(Object session,String expected)throws Exception{
        Class<?> gecko=Class.forName("org.mozilla.geckoview.GeckoSession");
        if(!gecko.isInstance(session)||!Boolean.TRUE.equals(gecko.getMethod("isOpen").invoke(session)))
            return false;
        Object settings=gecko.getMethod("getSettings").invoke(session);
        if(settings==null||!Boolean.FALSE.equals(settings.getClass()
                .getMethod("getUsePrivateMode").invoke(settings)))return false;
        Object actual=settings.getClass().getMethod("getContextId").invoke(settings);
        return expected==null ? actual==null||"".equals(actual) : expected.equals(actual);
    }
    static boolean exactMainMatch(Activity main,Object originalDriver,
            String desiredProvider,String desiredContext){
        return onUi(()->mainOnUi(main,originalDriver,desiredProvider,desiredContext));
    }
    private static boolean mainOnUi(Activity main,Object originalDriver,
            String desiredProvider,String desiredContext){
        if(main==null||originalDriver==null||
            !AccountBrowserSlots.supported(desiredProvider)||
            !AccountBrowserSlots.validContextId(desiredContext))return false;
        try{
            Object currentDriver=field(main,"driver");
            if(currentDriver!=originalDriver)return false;
            Object server=field(main,"server");
            if(field(server,"driver")!=originalDriver)return false;

            Object browser=field(main,"browser");
            Object webBridge=field(originalDriver,"bridge");
            if(field(browser,"bridge")!=webBridge)return false;

            Object session=field(webBridge,"session");
            if(field(browser,"session")!=session)return false;
            Object view=field(browser,"view");
            Class<?> cls=Class.forName("org.mozilla.geckoview.GeckoView");
            if(!cls.isInstance(view)||cls.getMethod("getSession").invoke(view)!=session)
                return false;

            // The actual native API server, WebDriver and browser must
            // share the SAME provider enum object, not merely Prefs text.
            Object prov=field(originalDriver,"provider");
            if(prov!=field(browser,"provider")||prov!=field(server,"provider"))
                return false;
            Object model=prov.getClass().getMethod("getModel").invoke(prov);
            if(!(model instanceof String)||
                !desiredProvider.equals(ProviderRiskScopes.fromModel((String)model)))
                return false;

            return normalSession(session,desiredContext);
        }catch(Throwable unknown){
            return false;
        }
    }
    /**
     * Exact v1.0.8 original OverlayService owner. Its browserView field is
     * different from MainActivity's view but points to ProviderBrowser.view.
     * Only the actual socket owner driver is eligible. No cookie reads.
     */
    static boolean exactOverlayMatch(android.app.Service overlay,Object originalDriver,
            String desiredProvider,String desiredContext){
        return onUi(()->overlayOnUi(overlay,originalDriver,desiredProvider,desiredContext));
    }
    private static boolean overlayOnUi(android.app.Service overlay,Object originalDriver,
            String desiredProvider,String desiredContext){
        if(overlay==null||originalDriver==null||
            !AccountBrowserSlots.supported(desiredProvider)||
            !AccountBrowserSlots.validContextId(desiredContext))return false;
        try{
            if(field(overlay,"driver")!=originalDriver)return false;
            Object server=field(overlay,"server");
            if(field(server,"driver")!=originalDriver)return false;
            Object provider=field(overlay,"provider");
            if(provider!=field(originalDriver,"provider"))return false;
            Object browserView=field(overlay,"browserView");
            Object browser=field(overlay,"browser");
            Object bridge=field(originalDriver,"bridge");
            if(field(browser,"bridge")!=bridge)return false;
            Object session=field(bridge,"session");
            if(field(browser,"session")!=session)return false;
            Object view=field(browser,"view");
            if(browserView!=view)return false;
            Class<?> geckoView=Class.forName("org.mozilla.geckoview.GeckoView");
            if(!geckoView.isInstance(view)||
                geckoView.getMethod("getSession").invoke(view)!=session)return false;
            if(provider!=field(browser,"provider")||provider!=field(server,"provider"))
                return false;
            Object model=provider.getClass().getMethod("getModel").invoke(provider);
            if(!(model instanceof String)||
                !desiredProvider.equals(ProviderRiskScopes.fromModel((String)model)))
                return false;
            return normalSession(session,desiredContext);
        }catch(Throwable unknown){
            return false;
        }
    }

}
