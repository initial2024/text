package android.content;
import java.util.*;
public class Intent {
 public static final int FLAG_ACTIVITY_NEW_TASK=1,FLAG_GRANT_READ_URI_PERMISSION=2;
 public static final String ACTION_OPEN_DOCUMENT="open_document";
 public static final String EXTRA_TITLE="title",CATEGORY_OPENABLE="open",ACTION_CREATE_DOCUMENT="create";
 private final Map<String,Object> m=new HashMap<>();
 public Intent(Context c,Class<?> t){}
 public Intent(String act){}
 public void putExtra(String k,String v){m.put(k,v);}
 public void putExtra(String k,String[] v){m.put(k,v);}
 public void putExtra(String k,boolean v){m.put(k,v);}
 public void putExtra(String k,int v){m.put(k,v);}
 public String getStringExtra(String k){return (String)m.get(k);}
 public int getIntExtra(String k,int d){return (int)m.getOrDefault(k,d);}
 public boolean getBooleanExtra(String k,boolean d){return (boolean)m.getOrDefault(k,d);}
 public android.net.Uri getData(){return null;}
 public void addFlags(int flags){}
 public void addCategory(String s){}
 public void setType(String s){}
}
