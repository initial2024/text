package com.omnigate.integrated;

import android.content.Context;
import android.view.inputmethod.EditorInfo;
import java.util.HashMap;
import java.util.Map;
import org.mozilla.geckoview.*;
import static com.omnigate.integrated.AccountBrowserStore.*;

/** Synthetic registry and in-process Gecko/Android fakes. No profile or network access. */
public final class WindowScopeTest {
    private static int checks;
    private static void ok(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
        checks++;
    }
    private static boolean denied(Object result){
        return result instanceof GeckoResult&&Boolean.FALSE.equals(((GeckoResult)result).response);
    }
    public static final class Request {
        public String uri="https://example.org/";
        public int target=1;
    }
    private static GeckoSession session(String id,boolean guest){
        GeckoSession s=new GeckoSession();
        s.getSettings().id=id;
        s.getSettings().mode=guest;
        return s;
    }
    private static void windows()throws Exception{
        Context c=new Context();
        String a=contextId(c,"glm",0),b=contextId(c,"glm",1);
        Map<String,Object> before=new HashMap<>(c.p.data);
        GeckoRuntime runtime=new GeckoRuntime();
        ok(GeckoEmptyLoginStorage.install(runtime),"empty autocomplete installed");
        var empty=runtime.getAutocompleteStorageDelegate();
        ok(((Object[])empty.onLoginFetch("example.org").response).length==0&&
            ((Object[])empty.onCreditCardFetch().response).length==0&&
            ((Object[])empty.onAddressFetch().response).length==0,"no shared values");
        GeckoSession s=session(a,false);
        GeckoView view=new GeckoView(),overlay=new GeckoView();
        view.setSession(s);
        boolean[] live={true};
        BrowserSessionOwner owner=new BrowserSessionOwner(c,"glm",0,a,false,()->live[0]);
        GeckoWindowScope scope=new GeckoWindowScope(owner,s,view,runtime);
        Request request=new Request();
        Object[] args={s,request};
        ok(!scope.getAsBoolean()&&denied(scope.intercept(args,false)),"unverified setup is inert");
        scope.activate();
        ok(scope.intercept(args,true)==null&&scope.intercept(args,false)==null,"current HTTPS allowed");
        ok(denied(scope.intercept(null,false))&&denied(scope.intercept(new Object[]{s},false))
            &&denied(scope.intercept(new Object[]{s,null},false)),"malformed calls denied");
        ok(denied(scope.intercept(new Object[]{session(b,false),request},false)),"foreign callback");
        request.uri="intent://example.org";
        ok(denied(scope.intercept(args,true))&&scope.intercept(args,false)==null,"opt-in policy retained");
        request.uri="https://example.org/";
        var confirm=scope.currentPage();
        ok(confirm.getAsBoolean(),"current confirmation");
        scope.pageChanged();
        ok(!confirm.getAsBoolean()&&scope.currentPage().getAsBoolean(),"delayed page action");
        AccountInput old=new AccountInput(c,scope);
        old.setText("synthetic link");
        GeckoLiveWindowHandoff.move(view,overlay,s,a);
        ok(!scope.getAsBoolean()&&denied(scope.intercept(args,false)),"detached original window");
        scope.close();
        try{scope.activate();throw new AssertionError("closed setup revived");}
        catch(IllegalStateException expected){checks++;}
        GeckoWindowScope moved=new GeckoWindowScope(owner,s,overlay,runtime);
        moved.activate();
        ok(moved.intercept(args,true)==null,"same live session in new window");
        GeckoLiveWindowHandoff.move(overlay,view,s,a);
        moved.close();
        ok(!scope.getAsBoolean()&&!moved.getAsBoolean(),"return cannot revive old attachment");
        ok(!old.onTextContextMenuItem(1)&&old.calls==0&&old.value.isEmpty(),"stale IME/menu action");
        GeckoWindowScope active=new GeckoWindowScope(owner,s,view,runtime);
        active.activate();
        ok(active.intercept(args,false)==null,"fresh window works");
        s.getSettings().mode=null;
        ok(denied(active.intercept(args,false)),"unknown mode denied");
        s.getSettings().mode=true;
        ok(denied(active.intercept(args,false)),"wrong private mode denied");
        s.getSettings().mode=false;
        s.getSettings().id=b;
        ok(denied(active.intercept(args,false)),"wrong effective ID");
        s.getSettings().id=a;
        s.open=false;
        ok(denied(active.intercept(args,false)),"closed engine");
        s.open=true;
        var expired=active.currentPage();
        live[0]=false;
        ok(denied(active.intercept(args,true)),"window no longer live");
        var unavailable=active.currentPage();
        live[0]=true;
        ok(!expired.getAsBoolean()&&!unavailable.getAsBoolean(),"old page approval revived after owner loss");
        ok(active.currentPage().getAsBoolean(),"fresh action after confirmed recovery");
        var pending=active.currentPage();
        c.p.data.remove("glm.0");
        ok(denied(active.intercept(args,false))&&!c.p.data.containsKey("glm.0"),"no repair on lookup");
        c.p.data.put("glm.0",a);
        c.p.data.put("grok.1",a);
        ok(denied(active.intercept(args,false)),"duplicate ownership");
        c.p.data.remove("grok.1");
        String replacement=AccountBrowserSlots.newContextId();
        c.p.data.put("glm.0",replacement);
        c.p.data.put("owner.v2.glm.0",replacement);
        ok(denied(active.intercept(args,false))&&b.equals(savedContextId(c,"glm",1)),"reassigned slot");
        c.p.data.putAll(before);
        ok(active.getAsBoolean(),"matching registration");
        ok(!pending.getAsBoolean(),"temporary registration loss must expire approvals");
        GeckoSession.ContentDelegate delegate=(session,response)->{};
        s.setContentDelegate(delegate);
        var transfer=GeckoWindowScope.transfer(s,a,delegate,"getContentDelegate");
        ok(transfer.getAsBoolean(),"new transfer tied to live delegate");
        s.setContentDelegate(null);
        ok(!transfer.getAsBoolean(),"removed delegate invalidates pending action");
        s.setContentDelegate(delegate);
        ok(!transfer.getAsBoolean()&&GeckoWindowScope.transfer(s,a,delegate,"getContentDelegate").getAsBoolean(),
            "restoring a delegate cannot revive its old confirmation");
        var other=new GeckoRuntime();
        ok(GeckoEmptyLoginStorage.install(other),"independent runtime");
        runtime.setAutocompleteStorageDelegate(other.getAutocompleteStorageDelegate());
        ok(denied(active.intercept(args,false))&&!GeckoEmptyLoginStorage.install(runtime)&&
            runtime.getAutocompleteStorageDelegate()==other.getAutocompleteStorageDelegate(),
            "replaced login delegate blocks without overwriting it");
        runtime.setAutocompleteStorageDelegate(empty);
        String guest=GuestFileLease.begin(c);
        GeckoSession g=session(guest,true);
        GeckoView privateView=new GeckoView();
        privateView.setSession(g);
        var temporary=new GeckoWindowScope(new BrowserSessionOwner(c,"glm",-1,guest,true,()->true),
            g,privateView,runtime);
        temporary.activate();
        ok(temporary.getAsBoolean(),"live guest");
        g.getSettings().mode=false;
        ok(!temporary.getAsBoolean(),"guest cannot use persistent mode");
        g.getSettings().mode=true;
        GuestFileLease.finish(c,guest);
        ok(!temporary.getAsBoolean(),"ended guest");
        active.close();
        GeckoSession second=session(b,false);
        GeckoView secondView=new GeckoView();
        secondView.setSession(second);
        var sibling=new GeckoWindowScope(new BrowserSessionOwner(c,"glm",1,b,false,()->true),
            second,secondView,runtime);
        sibling.activate();
        ok(sibling.getAsBoolean()&&denied(sibling.intercept(args,false)),"B rejects A's callback");
        sibling.close();
        var returnToA=new GeckoWindowScope(owner,s,view,runtime);
        returnToA.activate();
        ok(returnToA.getAsBoolean()&&denied(active.intercept(args,false))&&!sibling.getAsBoolean(),
            "A to B to A does not restore prior authority");
        ok(before.equals(c.p.data)&&GeckoRuntime.erased==null,"no neighboring writes or engine clear");
    }
    private static void input(){
        Context c=new Context();
        String id=contextId(c,"chatgpt",0);
        var ticket=LocalContextLedger.open(c,"chatgpt",0);
        AccountInput input=new AccountInput(c,()->{ticket.check(c);return true;});
        input.setImeOptions(input.getImeOptions()|EditorInfo.IME_ACTION_GO);
        ok(input.ime==(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_ACTION_GO)
            &&!input.save&&!input.freeze&&input.filtered&&input.autofill==8,"private input flags");
        ok(input.capture==android.view.View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS,
            "app-owned input excluded from content capture");
        android.os.Build.VERSION.SDK_INT=26;
        AccountInput legacy=new AccountInput(c,()->true);
        ok(legacy.capture==0&&legacy.current(),"older Android does not call newer API");
        android.os.Build.VERSION.SDK_INT=35;
        legacy.discard();
        ok(!legacy.current()&&!legacy.onTextContextMenuItem(1)&&legacy.calls==0,"discard is final");
        input.focus=false;
        ok(!input.onTextContextMenuItem(1)&&input.calls==0,"unfocused");
        input.focus=true;input.attached=false;
        ok(!input.onTextContextMenuItem(1)&&input.calls==0,"detached");
        input.attached=true;input.showing=false;
        ok(!input.onTextContextMenuItem(1)&&input.calls==0,"hidden");
        input.showing=true;
        ok(input.onTextContextMenuItem(1)&&input.calls==1,"explicit current paste");
        LocalContextLedger.save(c,ticket,true,false,false,8192,null,true);
        ok(!input.onTextContextMenuItem(1)&&input.calls==1&&input.value.isEmpty()&&!input.enabled,
            "revoked ticket rejects menu before platform call");
        AccountInput race=new AccountInput(c,()->owns(c,"chatgpt",0,id));
        race.onAction=()->c.p.data.remove("chatgpt.0");
        ok(!race.onTextContextMenuItem(1)&&race.calls==1&&race.value.isEmpty(),"change during paste");
    }
    private static void upgrade(){
        Context c=new Context();
        // Old, unguarded registrations. Keep both slots, preference keys and indices.
        String a=AccountBrowserSlots.newContextId(),b=AccountBrowserSlots.newContextId();
        var legacy=c.getSharedPreferences("omnigate_isolated_accounts_v1",0);
        legacy.edit().putString("glm.0",a).putString("glm.1",b).putInt("glm.selected",1)
            .putBoolean("glm.0.tracking_protection",false).putBoolean("strict_nav."+b,true).commit();
        Map<String,Object> first=new HashMap<>(legacy.data);
        protectExisting(c);
        ok(legacy.data.entrySet().containsAll(first.entrySet())&&legacy.data.size()==first.size()+2,
            "only guard records added");
        Context restart=new Context();
        restart.p.data.putAll(legacy.data);
        protectExisting(restart);
        ok(selected(restart,"glm")==1&&contextId(restart,"glm",0).equals(a)
            &&contextId(restart,"glm",1).equals(b),"legacy IDs and selected slot survive synthetic restart");
        ok(!trackingProtection(restart,"glm",0)&&strictNavigation(restart,"glm",1)&&
            legacy.data.equals(restart.p.data),"preferences stable and second run idempotent");
    }
    public static void main(String[] args)throws Exception{
        windows();input();upgrade();
        System.out.println("R4 WINDOW_INPUT_UPGRADE_JVM PASS checks="+checks+" ANDROID_E2E=NOT_TESTED");
    }
}
