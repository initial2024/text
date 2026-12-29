package com.omnigate.integrated;

import android.content.Context;
import java.util.function.BooleanSupplier;

/** Capture the originating slot once. A window may move, an account may not. */
final class BrowserSessionOwner implements BooleanSupplier {
    private final Context app;
    private final String provider,id;
    private final int slot;
    private final boolean guest;
    private final BooleanSupplier live;

    BrowserSessionOwner(Context c,String provider,int slot,String id,boolean guest,BooleanSupplier live){
        this.app=c.getApplicationContext();
        this.provider=provider;
        this.slot=slot;
        this.id=id;
        this.guest=guest;
        this.live=live;
        if(live==null||!registered())throw new IllegalStateException("unverified_session_owner");
    }
    private boolean registered(){
        if(!AccountBrowserSlots.supported(provider))return false;
        return guest?slot==-1&&GuestFileLease.active(id):
            AccountBrowserStore.owns(app,provider,slot,id);
    }
    boolean liveOnly(){
        try{return live.getAsBoolean();}
        catch(RuntimeException closed){return false;}
    }
    @Override public boolean getAsBoolean(){return liveOnly()&&registered();}
}
