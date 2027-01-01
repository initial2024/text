package com.omnigate.integrated;
import android.content.Context;
import android.content.SharedPreferences;

/** Private slot indexes and random Gecko context IDs only; no credentials. */
final class AccountBrowserStore {
    private static final String NAME="omnigate_isolated_accounts_v1";
    private AccountBrowserStore(){}
    private static SharedPreferences prefs(Context c){
        return c.getApplicationContext().getSharedPreferences(NAME,Context.MODE_PRIVATE);
    }
    static synchronized int count(Context c,String provider){
        if(!AccountBrowserSlots.supported(provider))throw new IllegalArgumentException("provider");
        int count=prefs(c).getInt(provider+".count",2);
        if(count<1||count>AccountBrowserSlots.MAX_SLOTS)
            throw new IllegalStateException("invalid_slot_count");
        return count;
    }
    /** Per-Gecko-context IANA clock display preference.
     * The literal SYSTEM follows Android's current timezone dynamically.
     * This preference does not affect the Gecko JS environment or IP.
     */
    static synchronized String clockTimeZone(Context c,String provider,int slot){
        String id=contextId(c,provider,slot);
        return AccountClockFormat.validate(prefs(c).getString(
            "clock_timezone."+id,AccountClockFormat.SYSTEM));
    }
    static synchronized void setClockTimeZone(Context c,String provider,
            int slot,String zone){
        String id=contextId(c,provider,slot);
        String validated=AccountClockFormat.validate(zone);
        if(!prefs(c).edit().putString("clock_timezone."+id,validated).commit())
            throw new IllegalStateException("clock_timezone_persistence_failed");
    }

    /**
     * Independent local virtual clock per immutable Gecko context.
     * Deliberately NOT applied to Android System.currentTimeMillis(),
     * Gecko engine, websites, TLS, authentication or request timestamps.
     */
    static synchronized long virtualClockShift(Context c,String provider,int slot){
        String id=contextId(c,provider,slot);
        return AccountClockFormat.validateVirtualShift(prefs(c).getLong(
            "clock_virtual_shift_ms."+id,0L));
    }
    static synchronized void setVirtualClockShift(Context c,String provider,
            int slot,long deltaMs){
        String id=contextId(c,provider,slot);
        long allowed=AccountClockFormat.validateVirtualShift(deltaMs);
        if(!prefs(c).edit().putLong("clock_virtual_shift_ms."+id,allowed).commit())
            throw new IllegalStateException("virtual_clock_persistence_failed");
    }

    /** Per-slot anti-tracking preference; does not change Gecko device identity. */
    /** OFF by default: a hidden floating GeckoSession may go inactive to
     * reduce memory, but can suspend media, JS activity and model streaming.
     * This only affects the explicitly opted-in saved account.
     */
    static synchronized boolean lowMemoryOnFold(Context c,String provider,int slot){
        return prefs(c).getBoolean(
            "low_memory_on_fold."+contextId(c,provider,slot),false);
    }
    static synchronized void setLowMemoryOnFold(Context c,String provider,
            int slot,boolean value){
        String id=contextId(c,provider,slot);
        if(!prefs(c).edit().putBoolean(
                "low_memory_on_fold."+id,value).commit())
            throw new IllegalStateException("fold_memory_setting_save_failed");
    }

    /** Compatibility-first opt-in: strict external-app/new-window navigation.
     * Identity is tied to the immutable Gecko context, not a shared provider.
     */
    static synchronized boolean strictNavigation(Context c,String provider,int slot){
        return prefs(c).getBoolean("strict_nav."+
            contextId(c,provider,slot),false);
    }
    static synchronized void setStrictNavigation(Context c,String provider,
            int slot,boolean enabled){
        String id=contextId(c,provider,slot);
        if(!prefs(c).edit().putBoolean("strict_nav."+id,enabled).commit())
            throw new IllegalStateException("strict_navigation_persist_failed");
    }

    static synchronized boolean trackingProtection(Context c,String provider,int slot){
        contextId(c,provider,slot);
        return prefs(c).getBoolean(provider+"."+slot+".tracking_protection",true);
    }
    static synchronized void setTrackingProtection(Context c,String provider,
            int slot,boolean enabled){
        contextId(c,provider,slot);
        if(!prefs(c).edit().putBoolean(provider+"."+slot+".tracking_protection",
                enabled).commit())
            throw new IllegalStateException("tracking_preference_not_saved");
    }
    /**
     * Never replace, reassign or silently repair a persisted Gecko context.
     * Before using a slot, ensure no OTHER saved slot has the same ID:
     * duplicate ownership could expose a second login to the first account.
     * A broken registry is read-only blocked, not auto-rotated.
     */
    private static void assertUniqueOwner(SharedPreferences p,String owner,
            int slot,String contextId){
        for(String provider:AccountBrowserSlots.PROVIDERS){
            int n=p.getInt(provider+".count",2);
            if(n<1||n>AccountBrowserSlots.MAX_SLOTS)
                throw new IllegalStateException("invalid_saved_slot_count");
            for(int i=0;i<AccountBrowserSlots.MAX_SLOTS;i++){
                if(provider.equals(owner)&&i==slot)continue;
                String other=p.getString(provider+"."+i,null);
                if(contextId.equals(other)||contextId.equals(p.getString(GUARD+provider+"."+i,null)))
                    throw new IllegalStateException("duplicate_gecko_context_owner");
            }
        }
    }
    // This is a second ownership record, not a credential or a backup of the profile.
    // A separate, monotonic use marker. Never keep retired IDs in this file.
    private static SharedPreferences history(Context c){
        return c.getApplicationContext().getSharedPreferences(
            "omnigate_used_slots_v1",Context.MODE_PRIVATE);
    }
    private static void markUsed(Context c,String key){
        SharedPreferences h=history(c);
        if(!h.contains(key)&&!h.edit().putBoolean(key,true).commit())
            throw new IllegalStateException("slot_history_unavailable");
    }
    static synchronized boolean owns(Context c,String provider,int slot,String id){
        if(!AccountBrowserSlots.validContextId(id))return false;
        try{return id.equals(savedContextId(c,provider,slot));}
        catch(RuntimeException inconsistent){return false;}
    }
    private static final String GUARD="owner.v2.";
    private static void verifyGuard(SharedPreferences p,String key,String id){
        if(p.contains(GUARD+key)&&(id==null||!id.equals(p.getString(GUARD+key,null))))
            throw new IllegalStateException("account_owner_mismatch");
    }
    static void scheduleProtection(Context app){
        try{new Thread(()->protectExisting(app),"account-owner-check").start();}
        catch(RuntimeException failed){android.util.Log.w("OmniPawsRegistry","owner_snapshot_deferred");}
    }
    static synchronized void protectExisting(Context c){
        try{
            SharedPreferences p=prefs(c);
            SharedPreferences.Editor editor=p.edit();
            SharedPreferences used=history(c);
            SharedPreferences.Editor flags=used.edit();
            boolean flagPending=false,pending=false;
            for(String provider:AccountBrowserSlots.PROVIDERS){
                int n=count(c,provider);
                for(int i=0;i<n;i++){
                    String k=provider+"."+i;
                    if((p.contains(k)||p.contains(GUARD+k))&&!used.contains(k)){
                        flags.putBoolean(k,true);
                        flagPending=true;
                    }
                    if(p.contains(GUARD+k))continue;
                    String id=p.getString(k,null);
                    if(!AccountBrowserSlots.validContextId(id))continue;
                    try{assertUniqueOwner(p,provider,i,id);}
                    catch(IllegalStateException conflict){continue;}
                    editor.putString(GUARD+k,id);
                    pending=true;
                }
            }
            if(flagPending&&!flags.commit())throw new IllegalStateException("slot_history_unavailable");
            if(pending&&!editor.commit())throw new IllegalStateException("owner_record_write_failed");
        }catch(RuntimeException unavailable){
            android.util.Log.w("OmniPawsRegistry","owner_snapshot_pending");
        }
    }
    static synchronized String recoverable(Context c,String provider,int index){
        if(index<0||index>=count(c,provider))return null;
        SharedPreferences p=prefs(c);
        String k=provider+"."+index;
        if(p.contains(k))return null;
        String id=p.getString(GUARD+k,null);
        if(!AccountBrowserSlots.validContextId(id))return null;
        assertUniqueOwner(p,provider,index,id);
        return id;
    }
    static synchronized void restoreRegistration(Context c,String provider,int index,String expected){
        if(expected==null||!expected.equals(recoverable(c,provider,index)))
            throw new IllegalStateException("account_recovery_changed");
        markUsed(c,provider+"."+index);
        if(!prefs(c).edit().putString(provider+"."+index,expected).commit())
            throw new IllegalStateException("account_recovery_write_failed");
    }
    private static boolean hasSlotTrace(SharedPreferences p,String key){
        return p.contains(key+".tracking_protection")||p.contains(key+".manual_hour_events")||
            p.contains(key+".user_budget_utc_day")||p.contains(key+".user_budget_completed");
    }
    private static void checkUnopened(Context c,SharedPreferences p,String provider,int index){
        String key=provider+"."+index;
        if(p.contains(provider+".selected")&&p.getInt(provider+".selected",-1)==index)
            throw new IllegalStateException("selected_login_context_missing_preserve_data");
        if(index>=2||history(c).contains(key)||p.contains(GUARD+key)||hasSlotTrace(p,key))
            throw new IllegalStateException("login_context_missing_preserve_data");
    }
    /** Lookup for permission management; never initializes an unopened slot. */
    static synchronized String savedContextId(Context c,String provider,int index){
        if(index<0||index>=count(c,provider))return null;
        SharedPreferences p=prefs(c);
        String value=p.getString(provider+"."+index,null);
        if(value==null){checkUnopened(c,p,provider,index);return null;}
        if(!AccountBrowserSlots.validContextId(value))
            throw new IllegalStateException("invalid_stored_context");
        assertUniqueOwner(p,provider,index,value);
        verifyGuard(p,provider+"."+index,value);
        return value;
    }
    static synchronized String contextId(Context c,String provider,int index){
        if(index<0||index>=count(c,provider))
            throw new IllegalArgumentException("slot_index");
        String key=provider+"."+index;
        SharedPreferences p=prefs(c);
        String value=savedContextId(c,provider,index);
        if(value!=null){
            markUsed(c,key);
            if(!p.contains(GUARD+key)&&!p.edit().putString(GUARD+key,value).commit())
                throw new IllegalStateException("owner_record_write_failed");
            return value;
        }
        String created=AccountBrowserSlots.newContextId();
        assertUniqueOwner(p,provider,index,created);
        if(!p.edit().putString(GUARD+key,created).putString(key,created).commit())
            throw new IllegalStateException("context_persistence_failed");
        markUsed(c,key);
        return created;
    }
    /**
     * Retire only the selected slot after the matching Gecko context has
     * been cleared. Keep its stable slot index and user-provided label.
     */
    static synchronized void rotateContext(Context c,String provider,
            int slot,String expectedOldId){
        String key=provider+"."+slot;
        String actual=savedContextId(c,provider,slot);
        if(actual==null||!actual.equals(expectedOldId))
            throw new IllegalStateException("concurrent_context_change");
        markUsed(c,key);
        String replacement=AccountBrowserSlots.newContextId();
        assertUniqueOwner(prefs(c),provider,slot,replacement);
        String usage=key+".user_budget_";
        if(!prefs(c).edit().putString(key,replacement)
                .putString(GUARD+key,replacement)
                .remove("strict_nav."+expectedOldId).remove("low_memory_on_fold."+expectedOldId)
                .remove(key+".tracking_protection")
                .remove(usage+"utc_day").remove(usage+"completed")
                .remove(key+".manual_hour_events")
                .remove("clock_timezone."+expectedOldId)
                .remove("clock_virtual_shift_ms."+expectedOldId).commit())
            throw new IllegalStateException("context_rotation_failed");
    }

    static synchronized int create(Context c,String provider){
        int n=count(c,provider);
        if(n>=AccountBrowserSlots.MAX_SLOTS)
            throw new IllegalStateException("slot_capacity_reached");
        SharedPreferences p=prefs(c);
        String key=provider+"."+n;
        // Preserve a valid orphaned slot ID from an interrupted legacy
        // two-stage create; do not discard potentially recoverable data.
        String saved=p.getString(key,null);
        if(saved!=null&&!AccountBrowserSlots.validContextId(saved))
            throw new IllegalStateException("orphaned_context_invalid_preserve_data");
        verifyGuard(p,key,saved);
        if(saved==null&&history(c).contains(key))
            throw new IllegalStateException("orphaned_slot_missing_preserve_data");
        String id=saved!=null?saved:AccountBrowserSlots.newContextId();
        assertUniqueOwner(p,provider,n,id);
        // Single atomic preference transaction: capacity and context owner
        // cannot be persisted independently. Existing slots are untouched.
        if(!p.edit().putInt(provider+".count",n+1)
                .putString(GUARD+key,id).putString(key,id).commit())
            throw new IllegalStateException("slot_context_atomic_persistence_failed");
        // Slot and count have already committed. Never signal a failed create
        // after that point, or a retry could allocate an additional slot.
        try{markUsed(c,key);}
        catch(RuntimeException deferred){android.util.Log.w("OmniPawsRegistry","history_pending");}
        return n;
    }
    static synchronized int selected(Context c,String provider){
        int index=prefs(c).getInt(provider+".selected",0);
        return index>=0&&index<count(c,provider)?index:0;
    }
    /** Convenience open: never substitute slot 0 for a damaged or lost owner selection. */
    static synchronized int selectedForOpen(Context c,String provider){
        final int n;
        try{n=count(c,provider);}
        catch(ClassCastException invalid){throw new IllegalStateException("invalid_slot_count",invalid);}
        SharedPreferences p=prefs(c);
        String key=provider+".selected";
        if(!p.contains(key)){
            // The original first-run default applies only before any registry history.
            SharedPreferences used=history(c);
            for(int i=0;i<AccountBrowserSlots.MAX_SLOTS;i++){
                String owner=provider+"."+i;
                if(p.contains(owner)||p.contains(GUARD+owner)||used.contains(owner)||hasSlotTrace(p,owner))
                    throw new IllegalStateException("saved_selection_missing");
            }
            String last=lastSelectedProvider(c);
            if(n>2||provider.equals(last)||(last.isEmpty()&&p.contains("last_provider")))
                throw new IllegalStateException("saved_selection_missing");
            return 0;
        }
        final int index;
        try{index=p.getInt(key,-1);}
        catch(ClassCastException invalid){throw new IllegalStateException("saved_selection_invalid",invalid);}
        if(index<0||index>=n)throw new IllegalStateException("saved_selection_invalid");
        // A valid index alone cannot establish ownership. Never create a slot here.
        try{
            if(savedContextId(c,provider,index)==null)
                throw new IllegalStateException("saved_selection_missing");
        }catch(ClassCastException invalid){throw new IllegalStateException("saved_selection_invalid",invalid);}
        return index;
    }
    /** A corrupt or missing historical selection must not be shown as another account. */
    static synchronized int selectedForDisplay(Context c,String provider){
        try{
            return prefs(c).contains(provider+".selected")?selectedForOpen(c,provider):-1;
        }
        catch(RuntimeException unavailable){return -1;}
    }
    static synchronized void select(Context c,String provider,int index){
        contextId(c,provider,index);
        SharedPreferences p=prefs(c);
        String key=provider+".selected";
        java.util.Map<String,?> before=p.getAll();
        boolean saved=false;
        try{
            saved=p.edit().putInt(key,index).putString("last_provider",provider).commit();
        }finally{
            // Android publishes changes in process before reporting a disk failure.
            // Restore only our pair, including an old malformed value. Never clear the registry.
            if(!saved){
                SharedPreferences.Editor undo=p.edit();
                restoreField(undo,key,before.get(key));
                restoreField(undo,"last_provider",before.get("last_provider"));
                undo.commit(); // Best effort on disk. The original operation still failed.
            }
        }
        if(!saved)throw new IllegalStateException("selection_persistence_failed");
    }
    @SuppressWarnings("unchecked")
    private static void restoreField(SharedPreferences.Editor edit,String key,Object value){
        if(value==null)edit.remove(key);
        else if(value instanceof Integer)edit.putInt(key,(Integer)value);
        else if(value instanceof String)edit.putString(key,(String)value);
        else if(value instanceof Boolean)edit.putBoolean(key,(Boolean)value);
        else if(value instanceof Long)edit.putLong(key,(Long)value);
        else if(value instanceof Float)edit.putFloat(key,(Float)value);
        else if(value instanceof java.util.Set)edit.putStringSet(key,(java.util.Set<String>)value);
    }
    /** Reflects the last OPENED auxiliary Gecko context, never original 8787. */
    static synchronized String lastSelectedProvider(Context c){
        try{
            String provider=prefs(c).getString("last_provider","");
            return AccountBrowserSlots.supported(provider)?provider:"";
        }catch(ClassCastException invalid){return "";}
    }

    /** No guessed platform-safe count: feature OFF and budget unset by default. */
    static synchronized int voluntaryBudget(Context c,String provider){
        count(c,provider);
        int n=prefs(c).getInt(provider+".user_daily_budget",0);
        if(n<0||n>VoluntaryAccountBudget.MAX_USER_BUDGET)
            throw new IllegalStateException("budget_invalid");
        return n;
    }
    static synchronized void setVoluntaryBudget(Context c,String provider,int budget){
        count(c,provider);
        if(budget<1||budget>VoluntaryAccountBudget.MAX_USER_BUDGET)
            throw new IllegalArgumentException("budget");
        if(!prefs(c).edit().putInt(provider+".user_daily_budget",budget).commit())
            throw new IllegalStateException("budget_persist_failed");
    }
    /** Explicitly user-entered daily reference; never inferred from API RPM. */
    static synchronized int userDailyReference(Context c,String provider){
        count(c,provider);
        int value=prefs(c).getInt(provider+".reference_daily_turns",0);
        if(value<0||value>100000)
            throw new IllegalStateException("reference_daily_invalid");
        return value;
    }
    static synchronized void setUserDailyReference(Context c,String provider,int value){
        count(c,provider);
        if(value<2||value>100000)
            throw new IllegalArgumentException("reference_daily");
        if(!prefs(c).edit().putInt(provider+".reference_daily_turns",value).commit())
            throw new IllegalStateException("reference_daily_persist_failed");
    }
    /** User-owned local guard, not a claim about any web platform's rate limit. */
    static synchronized int hourlyBudget(Context c,String provider){
        count(c,provider);
        int n=prefs(c).getInt(provider+".user_hourly_budget",0);
        if(n<0||n>1000)throw new IllegalStateException("hourly_budget_invalid");
        return n;
    }
    static synchronized void setHourlyBudget(Context c,String provider,int n){
        count(c,provider);
        if(n<1||n>1000)throw new IllegalArgumentException("hourly_budget");
        if(!prefs(c).edit().putInt(provider+".user_hourly_budget",n).commit())
            throw new IllegalStateException("hourly_budget_persist_failed");
    }
    static synchronized int userHourlyReference(Context c,String provider){
        count(c,provider);
        int n=prefs(c).getInt(provider+".reference_hourly_turns",0);
        if(n<0||n>100000)throw new IllegalStateException("reference_hourly_invalid");
        return n;
    }
    static synchronized void setUserHourlyReference(Context c,String provider,int n){
        count(c,provider);
        if(n<2||n>100000)throw new IllegalArgumentException("reference_hourly");
        if(!prefs(c).edit().putInt(provider+".reference_hourly_turns",n).commit())
            throw new IllegalStateException("reference_hourly_persist_failed");
    }
    static synchronized boolean autoBudgetSwitch(Context c,String provider){
        count(c,provider);
        return prefs(c).getBoolean(provider+".user_auto_switch",false);
    }
    static synchronized void setAutoBudgetSwitch(Context c,String provider,boolean enabled){
        if(enabled&&voluntaryBudget(c,provider)<1&&hourlyBudget(c,provider)<1)
            throw new IllegalStateException("budget_not_set");
        if(!prefs(c).edit().putBoolean(provider+".user_auto_switch",enabled).commit())
            throw new IllegalStateException("auto_setting_persist_failed");
    }
    private static long utcDay(long nowMs) {
        return Math.floorDiv(nowMs,86_400_000L);
    }
    static synchronized int usesToday(Context c,String provider,int slot,long nowMs) {
        if(savedContextId(c,provider,slot)==null)return 0;
        SharedPreferences p=prefs(c);
        String prefix=provider+"."+slot+".user_budget_";
        if(p.getLong(prefix+"utc_day",Long.MIN_VALUE)!=utcDay(nowMs))
            return 0;
        int value=p.getInt(prefix+"completed",0);
        if(value<0)throw new IllegalStateException("local_count_corrupt");
        return value;
    }
    /**
     * Called ONLY after the user explicitly marks a turn completed/idle.
     * It does not inspect provider cookies or infer platform request counts.
     */
    /** Sliding sixty-minute window of MANUALLY confirmed completed turns. */
    static synchronized int usesLastHour(Context c,String provider,int slot,long nowMs){
        if(savedContextId(c,provider,slot)==null)return 0;
        return SlidingHourAcknowledgements.count(
            prefs(c).getString(provider+"."+slot+".manual_hour_events",""),nowMs);
    }
    static synchronized int[] allUsesLastHour(Context c,String provider,long nowMs){
        int[] used=new int[count(c,provider)];
        for(int i=0;i<used.length;i++)used[i]=usesLastHour(c,provider,i,nowMs);
        return used;
    }
    static synchronized int recordUserFinishedTurn(
            Context c,String provider,int slot,long nowMs) {
        if(savedContextId(c,provider,slot)==null)throw new IllegalStateException("unopened_slot");
        int before=usesToday(c,provider,slot,nowMs);
        if(before==Integer.MAX_VALUE)
            throw new IllegalStateException("usage_counter_overflow");
        String prefix=provider+"."+slot+".user_budget_";
        String hourlyKey=provider+"."+slot+".manual_hour_events";
        String events=SlidingHourAcknowledgements.append(
            prefs(c).getString(hourlyKey,""),nowMs);
        if(!prefs(c).edit()
            .putLong(prefix+"utc_day",utcDay(nowMs))
            .putInt(prefix+"completed",before+1)
            .putString(hourlyKey,events).commit())
            throw new IllegalStateException("usage_persist_failed");
        return before+1;
    }
    static synchronized int[] allUsesToday(Context c,String provider,long nowMs){
        int[] used=new int[count(c,provider)];
        for(int i=0;i<used.length;i++)used[i]=usesToday(c,provider,i,nowMs);
        return used;
    }
}
