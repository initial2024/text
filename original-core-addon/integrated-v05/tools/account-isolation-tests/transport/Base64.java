package android.util;
public final class Base64 {
    public static final int DEFAULT=0,NO_WRAP=2,URL_SAFE=8,NO_PADDING=1;
    public static byte[] decode(String s,int flags){return java.util.Base64.getDecoder().decode(s);}
    private static final java.util.IdentityHashMap<byte[],Boolean> buffers=new java.util.IdentityHashMap<>();
    public static int inputArrays(){return buffers.size();}
    public static String encodeToString(byte[] b,int flags){return encodeToString(b,0,b.length,flags);}
    public static String encodeToString(byte[] b,int offset,int count,int flags){
        buffers.put(b,Boolean.TRUE);
        return java.util.Base64.getEncoder().encodeToString(java.util.Arrays.copyOfRange(b,offset,offset+count));
    }
}
