package android.os;
public class Bundle {
 private final java.util.Map<String,Boolean> flags=new java.util.HashMap<>();
 public boolean getBoolean(String key,boolean fallback){return flags.getOrDefault(key,fallback);}
 public void putBoolean(String key,boolean value){flags.put(key,value);}
 public String getString(String s){return null;}
 public void putString(String k,String v){}
}
