package com.omnigate.integrated;
class GeckoDownloadApprovalActivity {}
class IsolatedGeckoBrowser {
 static boolean ownsLiveSession(Object s){return false;}
 static String guest; static boolean ownsGuestContext(String id){return id.equals(guest);}
 static boolean closeIfMatchesForErase(String p,int slot){return false;}
 static boolean healthy=true;
 static boolean ownerHealthy(){return healthy;}
}
class ClaudeFloatingOverlay extends IsolatedGeckoBrowser {}
class LocalPasswordCenter {
 static String erased;
 static void erase(android.content.Context c,String id){erased=id;}
}
class GeckoFilePickerActivity {}
