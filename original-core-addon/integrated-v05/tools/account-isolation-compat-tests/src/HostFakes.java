package com.omnigate.integrated;
import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoSession;
final class GatewayApp {
 static Context context=new Context();
 static Context applicationContext(){return context;}
 static String localApiHeader(){return "SYNTHETIC_HEADER";}
}
final class OriginalCoreBridge {
 static volatile ScopeCompatTest.Driver driver=new ScopeCompatTest.Driver();
 static volatile Object socket=new Object(),server=new Object();
 static NativeGeckoContextInspector.Endpoint verifiedEndpoint(){return new NativeGeckoContextInspector.Endpoint(GatewayApp.context,server,driver,socket);}
 static String activeProviderModel(){return "glm-web";}
 static int configuredPort(){return 1604;}
 static boolean isExactActiveApiOwner(){return true;}
 static boolean verifiedActiveDriverUsesContext(String provider,String context){return context.equals(driver.bridge.session.getSettings().id);}
 static boolean originalHostAlive(){return true;}
 static JSONObject diagnoseActiveNativeOwner(){return new JSONObject().put("verified",true);}
 static boolean isListening(){return true;}
 static boolean isPortConflicted(){return false;}
}
final class LocalProxyRuntime {
 static volatile int starts, opens;
 static volatile boolean listening;
 static volatile boolean startAllowed=true;
 static volatile Runnable onStart;
 static final Object owner=new Object();
 static boolean start(){starts++;if(!startAllowed)return false;listening=true;if(onStart!=null)onStart.run();return true;}
 static boolean isListening(){return listening;}
 static Object owner(){return listening?owner:null;}
 static void requireOwner(Object expected)throws IOException{if(expected==null||expected!=owner())throw new IOException("fake stale listener");}
 static HttpURLConnection open(Object expected,URL url)throws IOException{
   requireOwner(expected);opens++;
   // No socket or external request. Never delegates to URL.openConnection.
   return new HttpURLConnection(url){
     @Override public void connect(){}
     @Override public void disconnect(){}
     @Override public boolean usingProxy(){return false;}
     @Override public OutputStream getOutputStream(){return new ByteArrayOutputStream();}
     @Override public int getResponseCode(){return 200;}
     @Override public InputStream getInputStream(){return new ByteArrayInputStream("SYNTHETIC_RESPONSE".getBytes(StandardCharsets.UTF_8));}
   };
 }
}
