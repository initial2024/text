package org.mozilla.geckoview;
public class GeckoRuntime {
 private Autocomplete.StorageDelegate storage;
 public Autocomplete.StorageDelegate getAutocompleteStorageDelegate(){return storage;}
 public void setAutocompleteStorageDelegate(Autocomplete.StorageDelegate next){storage=next;}
 public static boolean available=true;
 public static String erased;
 public static GeckoRuntime getInstance(){return available?new GeckoRuntime():null;}
 public GeckoRuntime getStorageController(){return this;}
 public void clearDataForSessionContext(String id){erased=id;}
}
