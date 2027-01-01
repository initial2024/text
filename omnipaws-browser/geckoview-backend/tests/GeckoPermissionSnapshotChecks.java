package app.omnipaws.browser;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.*;

/** Pure exact-scope permission read projection and real synthetic registry state transitions. */
public final class GeckoPermissionSnapshotChecks {
    private static int checks;
    private static void ok(boolean v,String label){if(!v)throw new AssertionError(label);checks++;}
    private static GeckoPermissionSnapshot.Raw raw(GeckoPermissionSnapshot.Ticket t,
            GeckoPermissionSnapshot.Kind kind, GeckoPermissionSnapshot.Value value) {
        return new GeckoPermissionSnapshot.Raw(t.uri,t.contextId,null,false,kind,value);
    }
    private static boolean failed(GeckoPermissionSnapshot.Ticket t,GeckoPermissionSnapshot.Raw row){
        return GeckoPermissionSnapshot.checked(t,Collections.singletonList(row)).entries==null;
    }
    public static void main(String[] args)throws Exception{
        String location="https://permissions.example.invalid/synthetic";
        Object session=new Object(),other=new Object();
        GeckoPermissionSnapshot.Ticket t=new GeckoPermissionSnapshot.Ticket(new Object(),session,1,location,"space-A");
        GeckoPermissionSnapshot.Raw ask=raw(t,GeckoPermissionSnapshot.Kind.STORAGE,GeckoPermissionSnapshot.Value.ASK);
        GeckoPermissionSnapshot.Raw deny=raw(t,GeckoPermissionSnapshot.Kind.LOCATION,GeckoPermissionSnapshot.Value.DENY);
        GeckoPermissionSnapshot result=GeckoPermissionSnapshot.checked(t,List.of(ask,deny));
        ok(result.entries!=null && result.entries.size()==2 && result.entries.get(0).kind==GeckoPermissionSnapshot.Kind.LOCATION,"own scoped, stable kind order");
        ok(result.ticket==t && result.entries.get(0).value==GeckoPermissionSnapshot.Value.DENY,"ticket preserved");
        ok(GeckoPermissionSnapshot.checked(t,List.of()).entries.isEmpty(),"verified empty response");
        ok(GeckoPermissionSnapshot.checked(t,null).entries==null,"null failure");
        ok(failed(t,null),"missing record");
        ok(failed(t,new GeckoPermissionSnapshot.Raw(location,"space-B",null,false,ask.kind,ask.value)),"different context");
        ok(failed(t,new GeckoPermissionSnapshot.Raw(location,null,null,false,ask.kind,ask.value)),"no context");
        ok(failed(t,new GeckoPermissionSnapshot.Raw("https://other.example.invalid",t.contextId,null,false,ask.kind,ask.value)),"different origin");
        ok(failed(t,new GeckoPermissionSnapshot.Raw("http://permissions.example.invalid",t.contextId,null,false,ask.kind,ask.value)),"different scheme");
        ok(failed(t,new GeckoPermissionSnapshot.Raw("https://permissions.example.invalid:9443",t.contextId,null,false,ask.kind,ask.value)),"different port");
        ok(failed(t,new GeckoPermissionSnapshot.Raw(location,t.contextId,"https://third.example.invalid",false,ask.kind,ask.value)),"third party");
        ok(failed(t,new GeckoPermissionSnapshot.Raw(location,t.contextId,null,true,ask.kind,ask.value)),"private mode");
        ok(failed(t,new GeckoPermissionSnapshot.Raw(location,t.contextId,null,false,null,ask.value)),"unknown kind");
        ok(failed(t,new GeckoPermissionSnapshot.Raw(location,t.contextId,null,false,ask.kind,null)),"unknown value");
        ok(GeckoPermissionSnapshot.checked(t,List.of(ask,ask)).entries==null,"duplicate kinds");
        ok(GeckoPermissionSnapshot.checked(t,List.of(ask,new GeckoPermissionSnapshot.Raw(location,"space-B",null,false,deny.kind,deny.value))).entries==null,"reject whole mixed scope");
        ok(GeckoPermissionSnapshot.checked(t,Collections.nCopies(100,ask)).entries==null,"unbounded response rejected");
        try{result.entries.clear();throw new AssertionError("mutable projection");}catch(UnsupportedOperationException good){checks++;}

        Spaces spaces=new Spaces(Files.createDirectory(Paths.get(args[0]).resolve("permission-query")).toFile());
        Spaces.Entry a=spaces.create("synthetic A"),b=spaces.create("synthetic B");
        Spaces.Lease lease=spaces.activate(a);
        GeckoBrowserState state=new GeckoBrowserState(spaces);
        GeckoBrowserState.Binding binding=state.begin(lease);
        ok(state.attach(binding,session),"exact session attached");
        ok(state.beginPermissions(binding,session)==null,"no reported location");
        ok(state.userAddress(binding,session,location)!=null,"manual synthetic navigation");
        ok(state.beginPermissions(binding,session)==null,"not while pending");
        state.topRequest(binding,session,location,true,true,true,false);
        state.pageStart(binding,session,location);
        state.location(binding,session,location);
        state.pageStop(binding,session,true);
        ok(state.beginPermissions(binding,other)==null,"wrong session");
        t=state.beginPermissions(binding,session);
        ok(t!=null && t.contextId.equals(binding.contextId) && t.origin.equals("https://permissions.example.invalid"),"real scoped read ticket");
        ok(state.beginPermissions(binding,session)==null,"one outstanding query");
        ok(state.finishPermissions(t) && !state.finishPermissions(t),"single consumed answer");
        GeckoPermissionSnapshot.Ticket cancelled=state.beginPermissions(binding,session);
        state.cancelPermissions(cancelled);
        t=state.beginPermissions(binding,session);
        state.cancelPermissions(cancelled);
        ok(t!=null && state.finishPermissions(t),"late cancel cannot clear successor");
        t=state.beginPermissions(binding,session);
        state.stop(binding,session);
        ok(!state.finishPermissions(t),"stop invalidates read");
        t=state.beginPermissions(binding,session);
        ok(t!=null,"fresh read after stop");
        spaces.retire(lease);spaces.activate(b);
        ok(!state.finishPermissions(t),"changed lease denies late result");
        state.close(binding);
        System.out.println("GECKO_PERMISSION_SNAPSHOT_PASS checks="+checks+" access=READ_ONLY engine=NOT_RUN");
    }
}
