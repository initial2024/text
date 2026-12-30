package com.omnigate.integrated;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;
import java.util.UUID;

/** Service-owned settings. Does not replace com.deepseek2.app.App. */
public final class GatewayApp {
    // No user-owned domain or credential is embedded in the public APK.
    // Explicitly supplied HTTPS relay endpoint is kept only on the device.
    private static volatile Context context;
    // Process-only cache; Keystore-backed source remains non-exportable.
    private static volatile String cachedLocalApiKey;
    private static volatile String localApiStatus = "未启动";
    private static volatile String tunnelStatus = "未启动";
    private GatewayApp() {}
    public static void initialize(Context ctx) {
        if (ctx == null) throw new IllegalArgumentException("context null");
        context = ctx.getApplicationContext();
        migrateBrowserDefault();
    }
    public static Context applicationContext() {
        return context;
    }
    private static SharedPreferences prefs() {
        Context c=context;
        if (c==null) throw new IllegalStateException("OmniGate integrated context not initialized");
        return c.getSharedPreferences("omnigate_integrated_compat", Context.MODE_PRIVATE);
    }
    public static String localApiStatus(){return localApiStatus;}
    public static void setLocalApiStatus(String v){localApiStatus=v==null?"":v;}
    public static String tunnelStatus(){return tunnelStatus;}
    public static void setTunnelStatus(String v){tunnelStatus=v==null?"":v;}
    // One-time migration deliberately revokes legacy automatic startup
    // preferences, not saved relay endpoints, keys, or browser data.
    private static synchronized void migrateBrowserDefault(){
        SharedPreferences p=prefs();
        if(!p.getBoolean("browser_default_v1",false)){
            p.edit().putBoolean("auto_start_local_enabled",false)
                .putBoolean("background_keepalive_enabled",false)
                .putBoolean("relay_enabled",false)
                .putBoolean("browser_default_v1",true).commit();
        }
    }
    public static boolean autoStartEnabled(){
        return prefs().getBoolean("browser_default_v1",false)
            && prefs().getBoolean("auto_start_local_enabled",false);
    }
    public static void setAutoStartEnabled(boolean value){
        if(value){
            prefs().edit().putBoolean("auto_start_local_enabled",true).commit();
            return;
        }
        prefs().edit().putBoolean("auto_start_local_enabled",false)
            .putBoolean("background_keepalive_enabled",false)
            .putBoolean("relay_enabled",false).commit();
        // Revoke permission before stopping so concurrent start paths fail.
        RelayRuntime.stop();
        Context c=context;
        try{
            if(c!=null)c.stopService(new android.content.Intent(c,SidecarService.class));
        }finally{
            LocalProxyRuntime.stop();
        }
    }
    // Opt-in notification foreground service: Android may reject it. This
    // preference never overrides background-start restrictions.
    public static boolean backgroundKeepAliveEnabled(){
        return autoStartEnabled() && prefs().getBoolean("background_keepalive_enabled",false);
    }
    public static void setBackgroundKeepAliveEnabled(boolean value){
        prefs().edit().putBoolean("background_keepalive_enabled",value && autoStartEnabled()).apply();
    }
    private static volatile boolean pairingUncertain;
    /** The saved secret and origin are one authorization. Never send the
     * previous origin's key to a newly typed host by implicit reuse. */
    static void saveRelayPair(String origin,String value){
        String next=normalizeRelayBase(origin);
        String key=value==null?"":value.trim();
        if(!key.isEmpty()&&(key.length()<24||key.length()>256||key.contains("\n")||key.contains("\r")))
            throw new IllegalArgumentException("invalid_relay_key");
        synchronized(RelayRuntime.class){
            String old=relayBaseUrl(),prior=relayKey();
            if(!key.isEmpty()&&!old.equals(next)&&key.equals(prior))
                throw new IllegalArgumentException("relay_key_requires_new_pair");
            if(!pairingUncertain&&old.equals(next)&&key.equals(prior))return;
            SharedPreferences p=prefs();
            SharedPreferences.Editor restore=p.edit();
            for(String field:new String[]{"relay_base_url","relay_key","custom_public_url"}){
                if(p.contains(field))restore.putString(field,p.getString(field,""));
                else restore.remove(field);
            }
            if(p.contains("custom_public_url_verified"))
                restore.putBoolean("custom_public_url_verified",p.getBoolean("custom_public_url_verified",false));
            else restore.remove("custom_public_url_verified");
            RelayRuntime.stop();
            pairingUncertain=true;
            if(!p.edit().putString("relay_base_url",next).putString("relay_key",key)
                    .remove("custom_public_url").remove("custom_public_url_verified").commit()){
                // Best effort restore. Remain stopped even if this also fails.
                restore.commit();
                throw new IllegalStateException("relay_pair_not_saved");
            }
            pairingUncertain=false;
        }
    }
    public static boolean tunnelEnabled(){return !pairingUncertain&&autoStartEnabled() && prefs().getBoolean("relay_enabled",false);}
    public static void setTunnelEnabled(boolean enabled){
        synchronized(RelayRuntime.class){
            boolean allow=enabled&&autoStartEnabled();
            prefs().edit().putBoolean("relay_enabled",allow).apply();
            if(!allow)RelayRuntime.stop();
        }
    }
    public static String relayKey(){return prefs().getString("relay_key","");}
    public static void setRelayKey(String v) {
        synchronized(RelayRuntime.class){saveRelayPair(relayBaseUrl(),v);}
    }
    /**
     * Per-Android-UID local 8787 credential. HMAC key is non-exportable in
     * AndroidKeyStore and differs across real OS users/work profiles.
     * Do not store the derived token in SharedPreferences/Android backup.
     * OEM clone wrappers that reuse a UID/keystore namespace cannot be
     * independently guaranteed as distinct instances.
     */
    public static synchronized String localApiKey(){
        if(cachedLocalApiKey!=null)return cachedLocalApiKey;
        try{
            final String alias="omnigate.local8787.hmac.v1";
            java.security.KeyStore store=java.security.KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            javax.crypto.SecretKey key=(javax.crypto.SecretKey)store.getKey(alias,null);
            if(key==null){
                javax.crypto.KeyGenerator generator=javax.crypto.KeyGenerator.getInstance(
                    android.security.keystore.KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
                    "AndroidKeyStore");
                generator.init(new android.security.keystore.KeyGenParameterSpec.Builder(
                    alias,android.security.keystore.KeyProperties.PURPOSE_SIGN).build());
                key=generator.generateKey();
            }
            javax.crypto.Mac mac=javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(key);
            byte[] digest=mac.doFinal(
                "OmniGate local API bearer key v1 / this Android keystore owner"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            cachedLocalApiKey="oglocal-"+android.util.Base64.encodeToString(digest,
                android.util.Base64.URL_SAFE|
                android.util.Base64.NO_WRAP|
                android.util.Base64.NO_PADDING);
            java.util.Arrays.fill(digest,(byte)0);
            return cachedLocalApiKey;
        }catch(java.security.GeneralSecurityException|java.io.IOException failure){
            // A missing owner key must never reopen localhost-any-nonempty.
            throw new IllegalStateException("local_auth_keystore_unavailable",failure);
        }
    }
    public static String localApiHeader(){return "Bearer "+localApiKey();}
    public static boolean localApiKeyMatches(String candidate){
        if(candidate==null||candidate.length()<20||candidate.length()>100)return false;
        String expected=localApiKey();
        return java.security.MessageDigest.isEqual(
            expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            candidate.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public static String apiKey(){
        String s=prefs().getString("api_key","");
        if(s.length()>=12)return s;
        s="og-"+UUID.randomUUID().toString().replace("-","")+UUID.randomUUID().toString().replace("-","");
        prefs().edit().putString("api_key",s).apply();
        return s;
    }
    public static void setApiKey(String v){
        String s=v==null?"":v.trim();
        if(s.length()<12||s.length()>256||s.contains("\n")||s.contains("\r"))throw new IllegalArgumentException("Public API Key length 12..256, no newlines");
        prefs().edit().putString("api_key",s).apply();
    }
    public static String upstreamApiKey(){return prefs().getString("upstream_api_key","");}
    public static void setUpstreamApiKey(String v){
        String s=v==null?"":v.trim();
        if(s.length()>256||s.contains("\n")||s.contains("\r"))throw new IllegalArgumentException("Invalid upstream key");
        prefs().edit().putString("upstream_api_key",s).apply();
    }
    public static String relayBaseUrl(){
        // Treat restored preferences like form input. Do not retarget a key
        // to the legacy origin when the primary entry is present but invalid.
        try{
            SharedPreferences p=prefs();
            String v=p.getString("relay_base_url","");
            if(!v.isEmpty())return normalizeRelayBase(v);
            return p.getBoolean("custom_public_url_verified",false)
                ? normalizeRelayBase(p.getString("custom_public_url","")) : "";
        }catch(IllegalArgumentException|ClassCastException invalid){return "";}
    }
    public static String normalizeRelayBase(String text){
        String value=text==null?"":text.trim();
        if(value.isEmpty())return "";
        if(value.length()>255)throw new IllegalArgumentException("relay_url_too_long");
        try{
            java.net.URI url=new java.net.URI(value);
            if(!"https".equalsIgnoreCase(url.getScheme()) ||
                url.getHost()==null || url.getHost().isEmpty() ||
                url.getRawUserInfo()!=null || url.getRawQuery()!=null ||
                url.getRawFragment()!=null || url.getPort()!=-1 ||
                (url.getRawPath()!=null && !url.getRawPath().isEmpty()
                && !"/".equals(url.getRawPath())))
                throw new IllegalArgumentException("relay_https_origin_required");
            String host=url.getHost().toLowerCase(java.util.Locale.ROOT);
            // No DNS lookup. Reject ambiguous numeric spellings and local
            // literals before constructing the authenticated WebSocket URL.
            String name=host.endsWith(".")?host.substring(0,host.length()-1):host;
            if("localhost".equals(name)||name.endsWith(".localhost")||
                (name.matches("[0-9.]+")&&(name.startsWith("127.")||name.startsWith("0.")||
                    name.split("[.]",-1).length!=4||name.matches(".*(?:^|[.])0[0-9]+.*")))||
                localIpv6(name))
                throw new IllegalArgumentException("relay_public_host_required");
            return "https://"+host;
        }catch(java.net.URISyntaxException bad){
            throw new IllegalArgumentException("relay_url_invalid");
        }
    }
    private static boolean localIpv6(String name){
        if(!name.startsWith("["))return false;
        if(name.indexOf('%')>=0)return true;
        try{
            // URI already validated bracketed numeric IPv6. No hostnames.
            java.net.InetAddress ip=java.net.InetAddress.getByName(name.substring(1,name.length()-1));
            return ip.isAnyLocalAddress()||ip.isLoopbackAddress();
        }catch(java.net.UnknownHostException invalid){return true;}
    }
    public static void setRelayBaseUrl(String text){
        synchronized(RelayRuntime.class){saveRelayPair(text,relayKey());}
    }
    public static String effectivePublicUrl(){return relayBaseUrl();}
    public static String relayWebSocketUrl(){
        String origin=relayBaseUrl();
        return origin.isEmpty()?"":"wss://"+origin.substring("https://".length())+"/__device";
    }
    /** Legacy setter retained only for source compatibility. Not auto-verified. */
    public static String customPublicUrl(){return relayBaseUrl();}
    public static void setCustomPublicUrl(String v,boolean verified){
        if(verified)setRelayBaseUrl(v);
        else prefs().edit().putString("custom_public_url",
            normalizeRelayBase(v)).putBoolean("custom_public_url_verified",false).commit();
    }

}
