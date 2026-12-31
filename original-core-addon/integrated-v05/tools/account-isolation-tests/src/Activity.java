package android.app;
import android.content.*;
import android.os.Bundle;
public class Activity extends Context {
 public static final int RESULT_OK=-1;
 public Intent intent=new Intent(this,Activity.class);
 public Intent getIntent(){return intent;}
 private volatile boolean finishing;
 public int lastRequest=-1;
 public void setTheme(int theme){}
 public boolean isFinishing(){return finishing;}
 public boolean isDestroyed(){return false;}
 public void finish(){finishing=true;}
 public void setContentView(Object o){}
 public void runOnUiThread(Runnable r){r.run();}
 public void startActivityForResult(Intent i,int code){lastRequest=code;}
 protected void onCreate(Bundle b){}
 protected void onDestroy(){}
 protected void onResume(){}
 protected void onPause(){}
 protected void onActivityResult(int req,int result,Intent data){}
 protected void onSaveInstanceState(Bundle b){}
}
