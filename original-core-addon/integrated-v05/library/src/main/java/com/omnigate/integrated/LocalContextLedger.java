package com.omnigate.integrated;

import android.content.Context;
import android.content.SharedPreferences;

/** Manual estimates only. All writes use the same lock as slot rotation.
 * A dialog is valid for one app/profile, slot owner and consent revision. */
final class LocalContextLedger {
    private static final String FILE="omnigate_user_owned_context_notes_v1";
    // A failed commit can already be visible in memory. Do not authorize
    // cross-account reads until this provider has a confirmed save.
    private static final java.util.WeakHashMap<SharedPreferences,java.util.Set<String>> unconfirmed=
        new java.util.WeakHashMap<>();
    private LocalContextLedger(){}
    private static SharedPreferences preferences(Context c){
        return c.getApplicationContext().getSharedPreferences(FILE,Context.MODE_PRIVATE);
    }
    private static String group(String provider){
        if(!AccountBrowserSlots.supported(provider))throw new IllegalArgumentException("provider");
        return "provider."+provider;
    }
    private static String key(String id){return "context."+id;}
    private static long version(SharedPreferences p,String k){
        long n=p.getLong(k,0);
        if(n<0)throw new IllegalStateException("consent_revision_invalid");
        return n;
    }
    static final class Ticket {
        final String provider,id;
        final int slot;
        private final Context app;
        private final long revision;
        private Ticket(Context c,String provider,int slot,String id,long rev){
            this.app=c.getApplicationContext();this.provider=provider;
            this.slot=slot;this.id=id;revision=rev;
        }
        void check(Context c){
            synchronized(AccountBrowserStore.class){
                if(app!=c.getApplicationContext()||
                    !AccountBrowserStore.owns(c,provider,slot,id)||
                    revision!=version(preferences(c),group(provider)+".revision"))
                    throw new IllegalStateException("stale_consent");
            }
        }
        void checkSummary(Context c){
            synchronized(AccountBrowserStore.class){
                check(c);
                if(!providerAggregationEnabled(c,provider)||!participates(c,provider,slot))
                    throw new IllegalStateException("summary_consent_required");
            }
        }
    }
    static Ticket open(Context c,String provider,int slot){
        synchronized(AccountBrowserStore.class){
            String id=AccountBrowserStore.savedContextId(c,provider,slot);
            if(id==null)throw new IllegalStateException("unopened_slot");
            return new Ticket(c,provider,slot,id,version(preferences(c),group(provider)+".revision"));
        }
    }
    static boolean enabled(Context c,String provider,int slot){
        synchronized(AccountBrowserStore.class){
            String id=AccountBrowserStore.savedContextId(c,provider,slot);
            return id!=null&&preferences(c).getBoolean(key(id)+".enabled",false);
        }
    }
    static boolean providerAggregationEnabled(Context c,String provider){
        synchronized(AccountBrowserStore.class){
            SharedPreferences p=preferences(c);
            java.util.Set<String> blocked=unconfirmed.get(p);
            return (blocked==null||!blocked.contains(provider))&&p.getBoolean(group(provider)+".aggregate",false);
        }
    }
    static boolean participates(Context c,String provider,int slot){
        synchronized(AccountBrowserStore.class){
            String id=AccountBrowserStore.savedContextId(c,provider,slot);
            if(id==null)return false;
            SharedPreferences p=preferences(c);
            String k=key(id);
            return providerAggregationEnabled(c,provider)&&p.getBoolean(k+".enabled",false)&&
                p.getBoolean(k+".include_provider",false)&&
                version(p,k+".join_epoch")==version(p,group(provider)+".epoch");
        }
    }
    private static void setGroup(SharedPreferences.Editor e,SharedPreferences p,
            String provider,boolean allow){
        String g=group(provider);
        // Epoch zero preserves old opt-ins. A revocation invalidates even
        // temporarily missing slots, without enumerating untrusted raw IDs.
        if(!allow&&p.getBoolean(g+".aggregate",false))
            e.putLong(g+".epoch",Math.addExact(version(p,g+".epoch"),1L));
        e.putBoolean(g+".aggregate",allow);
    }
    private static void commit(SharedPreferences.Editor e,SharedPreferences p,String provider){
        String k=group(provider)+".revision";
        e.putLong(k,Math.addExact(version(p,k),1L));
        java.util.Set<String> blocked=unconfirmed.computeIfAbsent(p,ignored->new java.util.HashSet<>());
        blocked.add(provider);
        try{
            if(!e.commit())throw new IllegalStateException("local_context_save_failed");
            blocked.remove(provider);
        }finally{
            if(blocked.contains(provider)){
                // A later write of this preferences file can also persist
                // failed in-memory edits. Invalidate that entire consent
                // generation now, without touching any login or saved note.
                String g=group(provider);
                long epoch=version(p,g+".epoch");
                p.edit().putBoolean(g+".aggregate",false)
                    .putLong(g+".epoch",epoch==Long.MAX_VALUE?-1L:epoch+1L)
                    .commit(); // best effort only, never report success
            }
        }
    }
    static void setProviderAggregationEnabled(Context c,String provider,boolean value){
        synchronized(AccountBrowserStore.class){
            SharedPreferences p=preferences(c);
            SharedPreferences.Editor e=p.edit();
            setGroup(e,p,provider,value);
            commit(e,p,provider);
        }
    }
    /** Validate the full form before one preferences transaction. No chat text is persisted. */
    static Ticket save(Context c,Ticket ticket,boolean on,boolean aggregate,boolean join,
            int window,CharSequence text,boolean replace){
        if(window!=0&&(window<4096||window>2000000))throw new IllegalArgumentException("invalid_window");
        if(join&&!on)throw new IllegalStateException("enable_account_statistics_first");
        if(join&&!aggregate)throw new IllegalStateException("enable_provider_aggregation_first");
        if(text!=null&&!on)throw new IllegalStateException("manual_statistics_opt_in_required");
        long amount=text==null?0:LocalContextEstimator.estimate(text);
        if(text!=null&&amount<=0)throw new IllegalArgumentException("empty_manual_text");
        synchronized(AccountBrowserStore.class){
            ticket.check(c);
            String k=key(ticket.id),g=group(ticket.provider);
            SharedPreferences p=preferences(c);
            SharedPreferences.Editor e=p.edit();
            setGroup(e,p,ticket.provider,aggregate);
            e.putBoolean(k+".enabled",on).putBoolean(k+".include_provider",join)
                .putInt(k+".window",window);
            if(join)e.putLong(k+".join_epoch",version(p,g+".epoch"));
            if(text!=null){
                long before=replace?0:p.getLong(k+".estimated",0);
                if(before<0)throw new IllegalStateException("invalid_local_count");
                e.putLong(k+".estimated",Long.MAX_VALUE-before<amount?Long.MAX_VALUE:before+amount);
            }
            commit(e,p,ticket.provider);
            return open(c,ticket.provider,ticket.slot);
        }
    }
    static void setEnabled(Context c,String provider,int slot,boolean value){
        synchronized(AccountBrowserStore.class){
            SharedPreferences p=preferences(c);
            String k=key(open(c,provider,slot).id);
            SharedPreferences.Editor e=p.edit().putBoolean(k+".enabled",value);
            if(!value)e.putBoolean(k+".include_provider",false);
            commit(e,p,provider);
        }
    }
    static void setParticipates(Context c,String provider,int slot,boolean value){
        synchronized(AccountBrowserStore.class){
            save(c,open(c,provider,slot),enabled(c,provider,slot),providerAggregationEnabled(c,provider),
                value,window(c,provider,slot),null,false);
        }
    }
    static java.util.List<Contribution> contributions(Context c,String provider){
        synchronized(AccountBrowserStore.class){
            if(!providerAggregationEnabled(c,provider))return java.util.Collections.emptyList();
            java.util.ArrayList<Contribution> list=new java.util.ArrayList<>();
            int n=AccountBrowserStore.count(c,provider);
            for(int i=0;i<n;i++){
                String id=AccountBrowserStore.savedContextId(c,provider,i);
                if(id==null)continue;
                if(!participates(c,provider,i))continue;
                long amount=used(c,provider,i);
                int max=window(c,provider,i);
                if(amount<0||max<0)throw new IllegalStateException("invalid_local_count");
                list.add(new Contribution(open(c,provider,i),amount,max));
            }
            return java.util.Collections.unmodifiableList(list);
        }
    }
    static boolean current(Context c,String provider,java.util.List<Contribution> entries){
        if(entries==null||entries.isEmpty())return false;
        synchronized(AccountBrowserStore.class){
            try{
                for(Contribution item:entries){
                    if(!item.ticket.provider.equals(provider))return false;
                    item.ticket.checkSummary(c);
                }
                return true;
            }catch(RuntimeException stale){return false;}
        }
    }
    static final class Contribution {
        final Ticket ticket;
        final int slot,userWindow;
        final long estimated;
        Contribution(Ticket ticket,long estimated,int userWindow){
            this.ticket=ticket;slot=ticket.slot;this.estimated=estimated;this.userWindow=userWindow;
        }
    }
    static long combinedEstimate(Context c,String provider){
        return total(contributions(c,provider));
    }
    static long total(java.util.List<Contribution> entries){
        long total=0;
        for(Contribution entry:entries)
            total=Long.MAX_VALUE-entry.estimated<total?Long.MAX_VALUE:total+entry.estimated;
        return total;
    }
    static long used(Context c,String provider,int slot){
        synchronized(AccountBrowserStore.class){
            String id=AccountBrowserStore.savedContextId(c,provider,slot);
            return id==null?0:preferences(c).getLong(key(id)+".estimated",0);
        }
    }
    static int window(Context c,String provider,int slot){
        synchronized(AccountBrowserStore.class){
            String id=AccountBrowserStore.savedContextId(c,provider,slot);
            return id==null?0:preferences(c).getInt(key(id)+".window",0);
        }
    }
    static void setWindow(Context c,String provider,int slot,int tokens){
        synchronized(AccountBrowserStore.class){
            save(c,open(c,provider,slot),enabled(c,provider,slot),providerAggregationEnabled(c,provider),
                participates(c,provider,slot),tokens,null,false);
        }
    }
    static long record(Context c,String provider,int slot,CharSequence text,boolean replace){
        if(text==null)throw new IllegalArgumentException("empty_manual_text");
        synchronized(AccountBrowserStore.class){
            save(c,open(c,provider,slot),enabled(c,provider,slot),providerAggregationEnabled(c,provider),
                participates(c,provider,slot),window(c,provider,slot),text,replace);
            return used(c,provider,slot);
        }
    }
    static void resetCount(Context c,String provider,int slot){
        synchronized(AccountBrowserStore.class){
            SharedPreferences p=preferences(c);
            commit(p.edit().remove(key(open(c,provider,slot).id)+".estimated"),p,provider);
        }
    }
    static String handoffPrompt(){
        // Only generate a user-owned instruction. No reading messages from
        // GeckoView or automatic sending to a website.
        return "请为当前对话制作一份用于新聊天无缝接续的【上下文交接摘要】。\n"+
            "请只根据本对话中确实出现的信息总结，禁止猜测或杜撰。请覆盖：\n"+
            "1. 用户的最终目标、当前任务、优先级及已经明确的偏好；\n"+
            "2. 已经核实的事实、完成的工作和可以复核的证据；\n"+
            "3. 重要决策、设计限制、安全边界、尚未解决的问题；\n"+
            "4. 接下来最具体的3至7项操作和验收标准；\n"+
            "5. 关键项目名、文件名、代码位置、版本号和错误码（仅确有提及时）；\n"+
            "6. 重要上下文冲突、信息不确定性及必须重新核验的内容。\n"+
            "不要写入密码、API Key、Cookie、会话 Token、短信验证码或其他敏感数据；"+
            "如这些内容曾出现，只描述其类别而不重复明文。\n"+
            "请先输出不超过1200字的可复制交接版，再列出下一步执行清单。"+
            "最后标注：哪些信息无法根据当前可见上下文确认。"+
            "不要以已经完成为名虚构没有验证的功能。";
    }
}
