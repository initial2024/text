package android.app;
public class AlertDialog {
 public interface ButtonListener {void click(Object d,int which);}
 public static class Builder {
  public Builder(Activity h){}
  public Builder setTitle(String s){return this;}
  public Builder setMessage(String s){return this;}
  public Builder setNegativeButton(String s,ButtonListener listener){return this;}
  public Builder setPositiveButton(String s,ButtonListener listener){return this;}
  public void show(){throw new AssertionError();}
 }
}
