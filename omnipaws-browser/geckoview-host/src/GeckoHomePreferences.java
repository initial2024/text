package app.omnipaws.browser;

import android.content.Context;
import android.content.SharedPreferences;

/** Distinct package-private preference file. Contains only known category booleans, no URL or account. */
final class GeckoHomePreferences implements GeckoHomePage.Store {
    private final SharedPreferences prefs;
    GeckoHomePreferences(Context context){
        SharedPreferences ready;
        try { ready=context.getSharedPreferences("gecko-platform-home-v1",Context.MODE_PRIVATE); }
        catch(RuntimeException unavailable) { ready=null; }
        prefs=ready;
    }
    @Override public Object read(String key){return prefs==null?null:prefs.getBoolean(key,false);}
    @Override public boolean write(String key,boolean enabled){return prefs!=null && prefs.edit().putBoolean(key,enabled).commit();}
}
