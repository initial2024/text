package org.mozilla.geckoview;
public class GeckoRuntime {
 public static boolean available=true;
 public static String erased;
 public static GeckoRuntime getInstance(){return available?new GeckoRuntime():null;}
 public GeckoRuntime getStorageController(){return this;}
 public void clearDataForSessionContext(String id){erased=id;}
}
