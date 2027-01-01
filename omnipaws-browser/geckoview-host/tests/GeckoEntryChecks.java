package app.omnipaws.browser;

import java.nio.file.Files;
import java.nio.file.Paths;

/** Synthetic entry presentation and actual existing route/registry choices; never opens a Gecko runtime. */
public final class GeckoEntryChecks {
    private static int n;
    private static void ok(boolean pass,String label){if(!pass)throw new AssertionError(label);n++;}
    private static final class Store implements GeckoRouteGate.Store {
        String value;boolean write=true;
        @Override public String read(){return value;}
        @Override public boolean write(String next){if(!write)return false;value=next;return true;}
    }
    public static void main(String[] args)throws Exception{
        ok(GeckoEntryState.button(false).equals("先确认连接") && GeckoEntryState.button(true).equals("进入"),"explicit visible route button label");
        ok(GeckoEntryState.row(false,true,true)==GeckoEntryState.Choice.STALE,"stale row cannot enter");
        ok(GeckoEntryState.row(true,false,true)==GeckoEntryState.Choice.FOCUS,"focus still required");
        ok(GeckoEntryState.row(true,true,false)==GeckoEntryState.Choice.CONFIRM,"paused row requests existing confirmation");
        ok(GeckoEntryState.row(true,true,true)==GeckoEntryState.Choice.ENTER,"ready row");
        for(int mask=0;mask<32;mask++){
            boolean ready=(mask&1)!=0,noModal=(mask&2)!=0,focus=(mask&4)!=0,route=(mask&8)!=0,permit=(mask&16)!=0;
            GeckoEntryState.Choice c=GeckoEntryState.host(ready,noModal,focus,route,permit);
            ok((c==GeckoEntryState.Choice.ENTER)==(ready&&noModal&&focus&&route&&permit),"exhaustive entry gate "+mask);
            ok((c==GeckoEntryState.Choice.CONFIRM)==(ready&&noModal&&focus&&route&&!permit),"exhaustive direct confirmation "+mask);
        }
        Store disk=new Store();GeckoRouteGate gate=new GeckoRouteGate(disk);
        Spaces registry=new Spaces(Files.createDirectory(Paths.get(args[0]).resolve("entry-flow")).toFile());
        Spaces.Entry entry=registry.create("synthetic");
        GeckoHostLifecycle life=new GeckoHostLifecycle(registry,false);life.resumed(true);life.top(true);
        ok(gate.permit()==null&&!gate.directAllowed(),"fresh start paused");
        ok(GeckoEntryState.host(life.maySelect(),true,true,true,false)==GeckoEntryState.Choice.CONFIRM,"click guides route, not auto entry");
        GeckoRouteGate.Confirmation first=gate.promptDirect();
        ok(first!=null&&!gate.directAllowed()&&registry.active(entry.slot)==null,"opening dialog alone no activation or permit");
        gate.dismissPrompt();
        ok(!gate.confirmDirect(first)&&!gate.directAllowed(),"dismissed dialog cannot enable route");
        disk.write=false;GeckoRouteGate.Confirmation failed=gate.promptDirect();
        ok(!gate.confirmDirect(failed)&&!gate.directAllowed(),"failed save stays paused");
        disk.write=true;GeckoRouteGate.Confirmation confirmed=gate.promptDirect();
        ok(gate.confirmDirect(confirmed)&&gate.directAllowed(),"user confirmed exact choice");
        ok(registry.active(entry.slot)==null && life.visit()==null,"route confirmation alone never enters");
        GeckoRouteGate.Permit permit=gate.permit();
        ok(GeckoEntryState.host(life.maySelect(),true,true,true,gate.allows(permit))==GeckoEntryState.Choice.ENTER,"second explicit click can enter");
        GeckoHostLifecycle.Visit visit=life.enter(entry);
        ok(life.current(visit),"manual selection lease");
        gate.requireProxy(()->{ok(!gate.allows(permit),"revoke before host closure");life.finishClose(life.beginClose(),true);});
        ok(registry.active(entry.slot)==null&&!gate.directAllowed(),"paused again");
        ok(!new GeckoRouteGate(disk).directAllowed(),"restart no automatic permit");
        for(int sdk:new int[]{28,29})ok(!GeckoEntryState.contentCaptureSupported(sdk),"no API30 method on old Android");
        for(int sdk:new int[]{30,31,37})ok(GeckoEntryState.contentCaptureSupported(sdk),"API30+ method allowed");
        for(GeckoEntryState.Startup stage:GeckoEntryState.Startup.values())
            ok(stage.failed().contains(stage.label) && !stage.failed().contains("Exception"),"bounded non-sensitive diagnostic stage "+stage);
        System.out.println("GECKO_ENTRY_FEEDBACK_PASS checks="+n+" route=EXPLICIT engine=NOT_RUN");
    }
}
