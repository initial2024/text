package app.omnipaws.browser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static app.omnipaws.browser.GeckoLoadFeedback.Phase.*;
import static app.omnipaws.browser.GeckoBrowserState.Decision.*;
import static app.omnipaws.browser.GeckoBrowserState.Observation.*;

/** Pure synthetic callback evidence only: never starts Gecko or contacts a website. */
final class GeckoLoadFeedbackChecks {
    private static final String A="https://first.invalid/a", B="https://first.invalid/b";
    private static int count;
    private static void ok(boolean value,String name){if(!value)throw new AssertionError(name);count++;}
    private static void check(GeckoLoadFeedback.Display d,GeckoLoadFeedback.Phase phase,Integer progress,String name){
        ok(d.phase==phase,name+" phase");
        ok(java.util.Objects.equals(d.percent,progress),name+" percent");
        ok(d.busy()==(phase==WAITING||phase==LOADING),name+" busy");
        if(progress==null)ok(!d.text().contains("%"),name+" no invented percent");
        else ok(d.text().contains(progress+"%"),name+" evidence label");
    }
    private static void check(GeckoLoadFeedback f,GeckoLoadFeedback.Phase p,Integer n,String name){check(f.display(),p,n,name);}
    public static void main(String[] args)throws Exception{
        GeckoLoadFeedback f=new GeckoLoadFeedback();
        check(f,IDLE,null,"initial");
        f.progress(87);f.ended(true,false);check(f,IDLE,null,"initial unrelated callback");
        f.submitted(A);check(f,WAITING,null,"submitted");
        f.progress(90);check(f,WAITING,null,"before page-start");
        f.accepted(A,true);f.started(A);check(f,LOADING,null,"started no synthetic zero");
        f.progress(-1);f.progress(101);check(f,LOADING,null,"bad percent");
        f.progress(0);check(f,LOADING,0,"real zero");
        f.progress(73);check(f,LOADING,73,"real progress");
        f.progress(100);check(f,LOADING,100,"real percent not completion");
        f.ended(true,true);check(f,COMPLETE,null,"real stop success");
        f.progress(25);f.ended(false,true);check(f,COMPLETE,null,"late idle callbacks");
        f.submitted(A);f.accepted(A,true);f.started(A);f.progress(42);check(f,LOADING,42,"ordered reload");
        f.ended(false,true);check(f,FAILED,null,"real false stop");
        f.submitted(B);f.accepted(B,true);f.error(B);check(f,FAILED,null,"exact navigation error");
        f.submitted(B);f.accepted(B,true);f.started(B);f.stopped();check(f,STOPPED,null,"explicit stop");
        f.started(B);f.progress(100);f.ended(true,true);f.error(B);f.locationOnly();f.cancelled();check(f,STOPPED,null,"late callbacks after stop");
        f.submitted(A);f.accepted(A,true);f.started(A);f.progress(100);check(f,LOADING,null,"same session after stop");
        f.ended(true,true);check(f,UNKNOWN,null,"cannot attribute stop after overlap");
        f.reset();f.submitted(A);f.accepted(A,true);f.started(A);f.progress(32);
        f.accepted(B,true);f.started(B);f.progress(99);check(f,LOADING,null,"redirect after start ambiguous");
        f.ended(true,true);check(f,UNKNOWN,null,"redirect old stop ambiguous");
        f.reset();f.submitted(A);f.accepted(A,true);f.accepted(B,true);f.started(B);f.progress(61);check(f,LOADING,61,"pre-start redirect");
        f.ended(true,true);check(f,COMPLETE,null,"ordered pre-start redirect");
        f.reset();f.submitted(A);f.accepted(A,true);f.started(A);f.submitted(B);f.accepted(B,true);f.started(B);
        f.progress(99);check(f,LOADING,null,"overlapped distinct nav");
        f.ended(true,true);check(f,UNKNOWN,null,"overlapped unqualified stop");
        f.reset();f.submitted(A);f.accepted(A,true);f.started(B);f.progress(84);check(f,LOADING,null,"mismatched start");
        f.ended(false,true);check(f,UNKNOWN,null,"mismatched start failure not asserted");
        f.reset();f.submitted(A);f.accepted(A,true);f.started(A);f.started(A);f.progress(87);check(f,LOADING,null,"duplicate same URL start");
        f.ended(true,true);check(f,UNKNOWN,null,"duplicate start stop unqualified");
        f.reset();f.submitted(A);f.accepted(A,true);f.error(B);check(f,UNKNOWN,null,"old URL error doesn't fail new load");
        f.reset();f.submitted(A);f.accepted(A,true);f.locationOnly();check(f,UNKNOWN,null,"same-document no actual progress");
        f.reset();f.submitted(A);f.accepted(A,true);f.ended(true,false);check(f,UNKNOWN,null,"stop without start");
        f.reset();f.accepted(A,false);f.started(A);f.ended(true,false);check(f,UNKNOWN,null,"missing pageStarted state");
        f.reset();f.submitted(A);f.accepted(A,true);f.cancelled();check(f,UNKNOWN,null,"policy cancelled is not a manual stop");

        // The actual state wires the helper only inside its existing exact session/lease gates.
        Path path=Files.createDirectory(Paths.get(args[0]).resolve("gecko-load-feedback"));
        Spaces store=new Spaces(path.toFile());Spaces.Entry a=store.create("one"), b=store.create("two");
        Spaces.Lease lease=store.activate(a);GeckoBrowserState state=new GeckoBrowserState(store);
        GeckoBrowserState.Binding binding=state.begin(lease);Object engine=new Object(),wrong=new Object();
        ok(state.attach(binding,engine),"attach");
        check(state.snapshot(binding,engine).loadDisplay,IDLE,null,"real state blank");
        ok(state.userAddress(binding,engine,A).equals(A),"manual address");
        state.progress(binding,wrong,98);check(state.snapshot(binding,engine).loadDisplay,WAITING,null,"wrong session");
        ok(state.topRequest(binding,engine,A,true,true,false,false)==ALLOW,"approved request");
        ok(state.pageStart(binding,engine,A)==CURRENT,"approved start");
        state.progress(binding,engine,65);check(state.snapshot(binding,engine).loadDisplay,LOADING,65,"actual state progress");
        state.pageStop(binding,wrong,true);check(state.snapshot(binding,engine).loadDisplay,LOADING,65,"foreign stop");
        ok(state.location(binding,engine,A)==CURRENT,"actual location");
        state.pageStop(binding,engine,true);check(state.snapshot(binding,engine).loadDisplay,COMPLETE,null,"actual state success");
        ok(state.userReload(binding,engine).equals(A),"refresh");
        ok(state.topRequest(binding,engine,A,true,false,false,false)==ALLOW,"refresh allowed");
        ok(state.pageStart(binding,engine,A)==CURRENT,"refresh actual start");
        state.progress(binding,engine,20);check(state.snapshot(binding,engine).loadDisplay,LOADING,20,"refresh progress");
        state.stop(binding,engine);state.pageStart(binding,engine,A);state.pageStop(binding,engine,true);state.progress(binding,engine,100);
        check(state.snapshot(binding,engine).loadDisplay,STOPPED,null,"actual state stopped");
        store.activate(b);
        ok(state.snapshot(binding,engine)==null,"retired lease");
        state.progress(binding,engine,100);state.pageStop(binding,engine,true);
        ok(state.snapshot(binding,engine)==null,"retired callbacks remain stale");
        System.out.println("GECKO_LOAD_FEEDBACK_PASS checks="+count+" engine=NOT_RUN network=NONE");
    }
}
