package android.content;
public class ClipData {
 public android.os.PersistableBundle extras;
 public static ClipData newPlainText(String label,CharSequence text){return new ClipData();}
 public ClipData getDescription(){return this;}
 public void setExtras(android.os.PersistableBundle flags){extras=flags;}
}
