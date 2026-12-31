package android.content;
import java.io.*;
import java.util.*;
public class Context {
 public static final int MODE_PRIVATE=0;
 public final SharedPreferences p=new SharedPreferences();
 private final Map<String,SharedPreferences> other=new HashMap<>();
 public Context getApplicationContext(){return this;}
 public SharedPreferences getSharedPreferences(String name,int mode){
  return "omnigate_isolated_accounts_v1".equals(name)?p:other.computeIfAbsent(name,k->new SharedPreferences());
 }
 private File dir(String n){File f=new File(System.getProperty("test.root"),n);f.mkdirs();return f;}
 public File getCacheDir(){return dir("cache");}
 public File getNoBackupFilesDir(){return dir("app");}
 public boolean stopService(Intent i){return true;}
 public void startActivity(Intent i){throw new AssertionError();}
 public Context resolver=this;
 public Context getContentResolver(){return resolver;}
 public String getType(android.net.Uri u){throw new AssertionError();}
 public android.database.Cursor query(android.net.Uri u,String[] projection,String s,String[] args,String order){
  throw new AssertionError();
 }
 public java.util.function.Supplier<OutputStream> output;
 public OutputStream openOutputStream(android.net.Uri u,String mode){
  if(output==null)throw new AssertionError();
  return output.get();
 }
 public InputStream openInputStream(android.net.Uri u){throw new AssertionError();}
}
