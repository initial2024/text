"""Compile the real panel/formatter against minimal Java service shims.
The shims test worker sequencing, not Android Binder/UI, permissions or PSS accuracy.
"""
from pathlib import Path
import subprocess, tempfile
root = Path(__file__).resolve().parents[1]
java = root/'app/src/main/java/app/omnipaws/browser'
stubs = {
 'android/app/AlertDialog': 'package android.app; public class AlertDialog { public String result; public void setMessage(CharSequence s){result=s.toString();} }',
 'android/content/Context': '''package android.content; public class Context {
   public <T> T getSystemService(Class<T> cls) { try { return cls.getDeclaredConstructor().newInstance(); } catch(Exception e) { throw new RuntimeException(e); } }
   public java.io.File getDataDir(){ return new java.io.File("synthetic-only"); }
 }''',
 'android/os/Debug': 'package android.os; public class Debug {public static class MemoryInfo {public int getTotalPss(){return 8192;}} public static void getMemoryInfo(MemoryInfo m){} }',
 'android/os/Process': 'package android.os; public class Process {public static int myUid(){return 12345;} }',
 'android/os/Looper': 'package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();} }',
 'android/os/Handler': '''package android.os; public class Handler {
  public static final java.util.concurrent.BlockingQueue<Runnable> queue=new java.util.concurrent.LinkedBlockingQueue<>();
  public Handler(Looper l){} public boolean post(Runnable r){queue.add(r);return true;} }''',
 'android/os/storage/StorageManager': '''package android.os.storage; public class StorageManager {
  public java.util.UUID getUuidForPath(java.io.File f) throws java.io.IOException { return new java.util.UUID(0,0); } }''',
 'android/app/usage/StorageStats': 'package android.app.usage; public class StorageStats {public long getAppBytes(){return 1;} public long getDataBytes(){return 2;} public long getCacheBytes(){return 1;} }',
 'android/app/usage/StorageStatsManager': '''package android.app.usage; public class StorageStatsManager {
   public static java.util.concurrent.CountDownLatch entered, release;
   public static boolean failure;
   public StorageStats queryStatsForUid(java.util.UUID volume,int uid) throws java.io.IOException {
     if (Thread.currentThread().getName().equals("main") || uid!=12345) throw new AssertionError("scope/thread");
     entered.countDown();
     try {if(!release.await(10,java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("timeout");}
     catch(InterruptedException e){throw new AssertionError(e);}
     if(failure)throw new java.io.IOException("synthetic");
     return new StorageStats();
   }}''',
 'app/omnipaws/browser/BrowserActivity': '''package app.omnipaws.browser; public class BrowserActivity {
   public android.app.AlertDialog menu; public boolean foreground, owner, shown=true;
   public android.content.Context getApplicationContext(){return new android.content.Context();}
   boolean resourcePanelCurrent(android.app.AlertDialog p){return p==menu && foreground && owner && shown;}
 }''',
 'app/omnipaws/browser/ResourceWorkerChecks': '''package app.omnipaws.browser;
 import android.app.AlertDialog;
 import android.app.usage.StorageStatsManager;
 import android.os.Handler;
 import java.util.concurrent.*;
 public class ResourceWorkerChecks {
   static int n; static void ok(boolean b){n++;if(!b)throw new AssertionError("check "+n);}
   public static void main(String[] args)throws Exception {
     for (int mode=0;mode<6;mode++){
       BrowserActivity host=new BrowserActivity(); host.foreground=host.owner=true;
       AlertDialog panel=new AlertDialog(); host.menu=panel;
       StorageStatsManager.entered=new CountDownLatch(1);
       StorageStatsManager.release=new CountDownLatch(1);
       StorageStatsManager.failure=mode==5;
       ok(ResourcePanel.begin());
       ResourcePanel.measure(host,panel);
       ok(StorageStatsManager.entered.await(10,TimeUnit.SECONDS));
       ok(!ResourcePanel.begin()); // no second in-flight call on a blocked service
       if(mode==1)host.foreground=false;
       if(mode==2)host.owner=false;
       if(mode==3)host.menu=new AlertDialog();
       if(mode==4)host.shown=false;
       StorageStatsManager.release.countDown();
       Runnable callback=Handler.queue.poll(10,TimeUnit.SECONDS);ok(callback!=null);
       ok(panel.result==null);callback.run();
       if(mode==0||mode==5){ok(panel.result.contains("8.00 MiB"));ok(panel.result.contains(mode==5?"合计（安装及代码 + 数据）：未能读取":"(3 B)"));}
       else ok(panel.result==null);
       if(mode==3)ok(host.menu.result==null);
       // Worker releases its gate finally; waiting here is for the shim only.
       long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
       while(!ResourcePanel.begin()){if(System.nanoTime()>deadline)throw new AssertionError("gate stuck");Thread.sleep(1);}
       ResourcePanel.end();ok(true);
     }
     System.out.println("RESOURCE_WORKER_SHIM_PASS checks="+n+" real_android=NOT_TESTED");
   }}'''
}
with tempfile.TemporaryDirectory() as td:
    d=Path(td)
    paths=[]
    for name, code in stubs.items():
        f=d/(name+'.java')
        f.parent.mkdir(parents=True,exist_ok=True)
        f.write_text(code,encoding='utf-8')
        paths.append(str(f))
    subprocess.run(['javac','-encoding','UTF-8','-proc:none','-d',str(d),str(java/'ResourcePanel.java'),str(java/'ResourceNumbers.java'),*paths],check=True)
    subprocess.run(['java','-Xmx32m','-cp',str(d),'app.omnipaws.browser.ResourceWorkerChecks'],check=True,timeout=80)
