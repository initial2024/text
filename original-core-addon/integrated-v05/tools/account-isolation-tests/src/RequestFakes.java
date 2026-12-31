package com.omnigate.integrated;

import android.content.Context;

/** Only the native owner discovery seam is simulated. */
final class OverlayTextClient {
    static int deliveries;
    static MainAccountRequestGuard.Ticket displayed;
    static void forgetAttachmentReply(MainAccountRequestGuard.Ticket ticket){
        if(displayed==ticket)displayed=null;
    }
    static void presentAttachmentReply(String text,String evidence,MainAccountRequestGuard.Ticket ticket){
        displayed=ticket;
        deliveries++;
    }
}
final class GatewayApp {
    static Context context;
    static Context applicationContext(){return context;}
}
final class OriginalCoreBridge {
    static R5Test.Driver driver;
    static boolean verified=true;
    static int port=1604;
    static String selected="glm-web";
    static String activeProviderModel(){return selected;}
    static Object socket=new Object(),server=new Object();
    static NativeGeckoContextInspector.Endpoint verifiedEndpoint(){
        return verified?new NativeGeckoContextInspector.Endpoint(GatewayApp.context,server,driver,socket):null;
    }
    static int configuredPort(){return port;}
    static boolean isExactActiveApiOwner(){return verified;}
    static boolean verifiedActiveDriverUsesContext(String provider,String context){
        return verified&&context.equals(driver.bridge.session.getSettings().id);
    }
}
