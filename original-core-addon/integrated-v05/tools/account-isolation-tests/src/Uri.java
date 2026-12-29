package android.net;
public final class Uri {
 private final java.net.URI value;
 private Uri(java.net.URI value){this.value=value;}
 public static Uri parse(String s){return new Uri(java.net.URI.create(s));}
 public static Uri fromFile(java.io.File f){return new Uri(f.toURI());}
 public String getScheme(){return value.getScheme();}
 public String getPath(){return value.getPath();}
 public String getLastPathSegment(){return new java.io.File(getPath()).getName();}
 public int hashCode(){return value.hashCode();}
 public boolean equals(Object o){return o instanceof Uri && value.equals(((Uri)o).value);}
}
