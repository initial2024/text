package android.os;
public class Handler {
 public Handler(Looper l){}
 public static boolean reject;
 public boolean post(Runnable r){if(reject)return false;r.run();return true;}
 public void postDelayed(Runnable r,long ms){}
 public void removeCallbacks(Runnable r){}
}
