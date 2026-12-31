package app.omnipaws.browser;

import android.content.Context;
import android.content.SharedPreferences;

/** Only the distinct host's single default process uses this isolated preferences file.
 * An unreadable or unknown record cannot grant a direct browsing permit. */
final class GeckoRoutePreferences implements GeckoRouteGate.Store {
    private static final String FILE = "gecko_route_intent_v1";
    private static final String KEY = "selection";
    private final Context context;
    GeckoRoutePreferences(Context context) { this.context = context.getApplicationContext(); }
    private SharedPreferences prefs() { return context.getSharedPreferences(FILE, Context.MODE_PRIVATE); }
    @Override public String read() {
        Object value = prefs().getAll().get(KEY);
        return value instanceof String ? (String)value : null;
    }
    @Override public boolean write(String state) {
        return prefs().edit().putString(KEY, state).commit();
    }
}
