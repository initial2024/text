package android.content;
import java.util.*;
public class SharedPreferences {
 public boolean failCommit;
 public final Map<String,Object> data=new HashMap<>();
 public Map<String,?> getAll(){return new HashMap<>(data);}
 public boolean contains(String k){return data.containsKey(k);}
 public int getInt(String k,int v){return (int)data.getOrDefault(k,v);}
 public long getLong(String k,long v){return (long)data.getOrDefault(k,v);}
 public String getString(String k,String v){return (String)data.getOrDefault(k,v);}
 public boolean getBoolean(String k,boolean v){return (boolean)data.getOrDefault(k,v);}
 @SuppressWarnings("unchecked") public Set<String> getStringSet(String k,Set<String> v){return (Set<String>)data.getOrDefault(k,v);}
 public Editor edit(){return new Editor();}
 public class Editor {
  Map<String,Object> changes=new HashMap<>();
  public Editor putString(String k,String v){changes.put(k,v);return this;}
  public Editor putStringSet(String k,Set<String> v){changes.put(k,v);return this;}
  public void apply(){commit();}
  public Editor putInt(String k,int v){changes.put(k,v);return this;}
  public Editor putFloat(String k,float v){changes.put(k,v);return this;}
  public Editor putLong(String k,long v){changes.put(k,v);return this;}
  public Editor putBoolean(String k,boolean v){changes.put(k,v);return this;}
  public Editor remove(String k){changes.put(k,null);return this;}
  public boolean commit(){changes.forEach((k,v)->{if(v==null)data.remove(k);else data.put(k,v);});return !failCommit;}
 }
}
