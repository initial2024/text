package app.omnipaws.browser;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

/** Fixed platform preference and one manual-entry attempt. Only local registry and synthetic tokens. */
public final class GeckoHomePageChecks {
    private static int n;
    private static void ok(boolean v,String label){if(!v)throw new AssertionError(label);n++;}
    private static final class Store implements GeckoHomePage.Store {
        final Map<String,Object> values=new HashMap<>();
        boolean save=true,roundtrip=true;
        @Override public Object read(String key){return values.get(key);}
        @Override public boolean write(String key,boolean value){if(roundtrip)values.put(key,value);return save;}
    }
    public static void main(String[] args)throws Exception{
        Store store=new Store();GeckoHomePage homes=new GeckoHomePage(store);
        for(PlatformGroup group:PlatformGroup.values()){
            ok(!homes.enabled(group),"default false "+group);
            String fixed=GeckoHomePage.fixed(group);
            if(group==PlatformGroup.GENERAL)ok(fixed==null,"general no fixed target");
            else ok(group.home.equals(fixed) && WebPolicy.origin(fixed)!=null,"only recognized fixed HTTPS "+group);
        }
        ok(!homes.enabled(null)&&!homes.set(null,false,true)&&!homes.set(PlatformGroup.GENERAL,false,true),"no unknown/general preference");
        ok(homes.set(PlatformGroup.CLAUDE,false,true)&&homes.enabled(PlatformGroup.CLAUDE),"explicit enable");
        ok(!homes.enabled(PlatformGroup.CHATGPT)&&!homes.enabled(PlatformGroup.GROK),"per-category independent");
        ok(new GeckoHomePage(store).enabled(PlatformGroup.CLAUDE),"verified saved preference");
        ok(!homes.set(PlatformGroup.CLAUDE,false,false)&&homes.enabled(PlatformGroup.CLAUDE),"stale expected preference rejected");
        ok(homes.set(PlatformGroup.CLAUDE,true,false)&&!homes.enabled(PlatformGroup.CLAUDE),"explicit disable");
        store.values.put(PlatformGroup.GROK.id,"true");
        ok(!homes.enabled(PlatformGroup.GROK),"damaged type default off");
        store.save=false;
        ok(!homes.set(PlatformGroup.CHATGPT,false,true)&&!homes.enabled(PlatformGroup.CHATGPT),"unconfirmed write fails closed locally");
        store.save=true;store.roundtrip=false;
        ok(!homes.set(PlatformGroup.GLM,false,true)&&!homes.enabled(PlatformGroup.GLM),"readback mismatch stays off");
        store.roundtrip=true;
        ok(homes.set(PlatformGroup.GLM,false,true)&&homes.enabled(PlatformGroup.GLM),"new explicit verified enable");

        Object visit=new Object(),other=new Object();
        GeckoHomePage.Attempt ticket=new GeckoHomePage.Attempt(visit);
        ok(ticket.once(other,PlatformGroup.CLAUDE,true,true,true,true)==null,"wrong visit rejected");
        ok(PlatformGroup.CLAUDE.home.equals(ticket.once(visit,PlatformGroup.CLAUDE,true,true,true,true)),"explicit-entry fixed home");
        ok(ticket.once(visit,PlatformGroup.CLAUDE,true,true,true,true)==null,"no duplicate automatic home");
        for(int mask=0;mask<16;mask++){
            boolean enabled=(mask&1)!=0,route=(mask&2)!=0,attached=(mask&4)!=0,ready=(mask&8)!=0;
            ticket=new GeckoHomePage.Attempt(visit);
            String got=ticket.once(visit,PlatformGroup.DEEPSEEK,enabled,route,attached,ready);
            ok((got!=null)==(enabled&&route&&attached&&ready),"all automatic predicates "+mask);
            ok(ticket.once(visit,PlatformGroup.DEEPSEEK,true,true,true,true)==null,"consume even failed attempt "+mask);
        }
        ok(new GeckoHomePage.Attempt(visit).once(visit,PlatformGroup.GENERAL,true,true,true,true)==null,"unknown target never navigates");
        for(int mask=0;mask<8;mask++){
            boolean route=(mask&1)!=0,attached=(mask&2)!=0,ready=(mask&4)!=0;
            ok((GeckoHomePage.manual(PlatformGroup.GROK,PlatformGroup.GROK,route,attached,ready)!=null)==(route&&attached&&ready),"manual gating "+mask);
        }
        ok(GeckoHomePage.manual(PlatformGroup.GROK,PlatformGroup.CLAUDE,true,true,true)==null,"changed category");
        ok(GeckoHomePage.manual(PlatformGroup.GENERAL,PlatformGroup.GENERAL,true,true,true)==null,"general cannot launch");
        ok(GeckoHomePage.manual(null,PlatformGroup.CLAUDE,true,true,true)==null,"no approved category");

        Spaces registry=new Spaces(Files.createDirectory(Paths.get(args[0]).resolve("home-registry")).toFile());
        Spaces.Entry a=registry.create("synthetic A","claude"),b=registry.create("synthetic B","grok");
        Spaces.Lease old=registry.activate(a);
        PlatformGroup actual=PlatformGroup.parse(registry.category(old));
        ok(actual==PlatformGroup.CLAUDE,"actual registered category");
        registry.retire(old);Spaces.Lease next=registry.activate(b);
        boolean denied=false;try{registry.category(old);}catch(java.io.IOException expected){denied=true;}
        ok(denied && PlatformGroup.parse(registry.category(next))==PlatformGroup.GROK,"old lease cannot supply target");
        registry.retire(next);
        System.out.println("GECKO_PLATFORM_HOME_PASS checks="+n+" fixed=HTTPS engine=NOT_RUN network=NONE");
    }
}
