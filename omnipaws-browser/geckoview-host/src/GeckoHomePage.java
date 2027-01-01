package app.omnipaws.browser;

import java.util.EnumSet;
import java.util.Objects;

/** Local per-platform preference, only fixed known HTTPS homepages and an exact visit.
 * No engine, account credentials, credentials lookup, automatic space selection or network access here.
 */
final class GeckoHomePage {
    interface Store {
        Object read(String key);
        boolean write(String key,boolean enabled);
    }
    private final Store store;
    private final EnumSet<PlatformGroup> unconfirmed=EnumSet.noneOf(PlatformGroup.class);
    GeckoHomePage(Store store){this.store=Objects.requireNonNull(store);}
    static String fixed(PlatformGroup group) {
        return group==null || WebPolicy.origin(group.home)==null?null:group.home;
    }
    boolean enabled(PlatformGroup group) {
        if(fixed(group)==null || unconfirmed.contains(group))return false;
        try{return Boolean.TRUE.equals(store.read(group.id));}
        catch(RuntimeException unavailable){return false;}
    }
    boolean set(PlatformGroup group,boolean expected,boolean enabled) {
        if(fixed(group)==null || this.enabled(group)!=expected)return false;
        try{
            if(store.write(group.id,enabled)&&Boolean.valueOf(enabled).equals(store.read(group.id))){
                unconfirmed.remove(group);return true;
            }
        }catch(RuntimeException unavailable){/* fail closed */}
        unconfirmed.add(group);return false;
    }

    /** Created only for a user's manual browser-space entry, not file-only/alternate selections. */
    static final class Attempt {
        private final Object visit;
        private boolean used;
        Attempt(Object visit){this.visit=Objects.requireNonNull(visit);}
        String once(Object observed,PlatformGroup group,boolean enabled,boolean routeAndLease,
                    boolean attached,boolean initialNavigation) {
            if(used || observed!=visit)return null;
            used=true; // no retry on any unavailable condition or subsequent callback
            return enabled && routeAndLease && attached && initialNavigation ? fixed(group):null;
        }
    }
    static String manual(PlatformGroup expected,PlatformGroup current,boolean routeAndLease,
                         boolean attached,boolean initialized) {
        return expected!=null && current==expected && routeAndLease && attached && initialized?
                fixed(expected):null;
    }
}
