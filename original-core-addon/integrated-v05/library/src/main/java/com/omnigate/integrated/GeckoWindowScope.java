package com.omnigate.integrated;

import java.util.function.BooleanSupplier;

/**
 * UI-thread authority for one attachment of a live session. File transfers can
 * follow the session across windows, but navigation, input and menus must not.
 */
final class GeckoWindowScope implements BooleanSupplier {
    // UI thread only. A new attachment supersedes its predecessor even if the
    // old window closes *after* the handoff. Workers never inspect Gecko views.
    private static final java.util.IdentityHashMap<Object,GeckoWindowScope> active =
        new java.util.IdentityHashMap<>();
    private final BrowserSessionOwner owner;
    private final Object session,view,runtime;
    private boolean ready,closed;
    private long page;

    GeckoWindowScope(BrowserSessionOwner owner,Object session,Object view,Object runtime){
        this.owner=owner;
        this.session=session;
        this.view=view;
        this.runtime=runtime;
        if(!matches())throw new IllegalStateException("unverified_gecko_window");
    }

    // No UI, menu or navigation callback may act while delegates are being
    // installed. A failed setup must never leave a partially usable window.
    void activate(){
        if(!matches())throw new IllegalStateException("gecko_window_changed_during_setup");
        GeckoWindowScope prior=active.put(session,this);
        if(prior!=null&&prior!=this)prior.closed=true;
        ready=true;
    }

    @Override public boolean getAsBoolean(){
        if(!ready)return false;
        if(matches())return true;
        // Once loss of ownership is observed, old page approvals may never
        // recover, even if registration or the view is restored in place.
        pageChanged();
        return false;
    }

    private boolean matches(){
        if(closed||!owner.matches(session)||!GeckoEmptyLoginStorage.verified(runtime))return false;
        try{return view.getClass().getMethod("getSession").invoke(view)==session;}
        catch(Exception unavailable){return false;}
    }

    void close(){
        closed=true;
        if(active.get(session)==this)active.remove(session);
    }

    /** Capture the exact initiating page for a pending picker or approval.
     * An accepted download can still finish under its session's disk lease. */
    static BooleanSupplier transfer(Object session,String id,Object delegate,String getter){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())return ()->false;
        GeckoWindowScope scope=active.get(session);
        if(scope==null||!scope.owner.hasId(id))return ()->false;
        BooleanSupplier page=scope.currentPage();
        return new BooleanSupplier(){
            private boolean valid=true;
            @Override public boolean getAsBoolean(){
                if(!valid||!page.getAsBoolean())return false;
                try{valid=session.getClass().getMethod(getter).invoke(session)==delegate;}
                catch(Exception unavailable){valid=false;}
                return valid;
            }
        };
    }
    void pageChanged(){page++;}
    BooleanSupplier currentPage(){
        if(!getAsBoolean())return ()->false;
        final long generation=page;
        return ()->generation==page&&getAsBoolean()&&generation==page;
    }

    // null is an ALLOW in the Gecko navigation API. Reject malformed calls
    // explicitly even when the optional strict URL policy is disabled.
    Object intercept(Object[] args,boolean strict){
        boolean valid=args!=null&&args.length==2&&args[0]==session&&args[1]!=null;
        return GeckoAccountNavigationGuard.intercept(valid?args[1]:null,
            ()->valid&&getAsBoolean(),strict);
    }
}
