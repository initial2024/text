package com.omnigate.integrated;

import android.app.Activity;
import android.content.Context;
import android.view.inputmethod.EditorInfo;
import java.util.HashMap;
import java.util.concurrent.*;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSession.PromptDelegate.FilePrompt;
import static com.omnigate.integrated.AccountBrowserStore.*;

/** Local synthetic state only. Never opens a device, socket, account or browser. */
public final class R5Test {
    private static int checks;
    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
        checks++;
    }
    private static void denied(Runnable action,String label){
        try{action.run();throw new AssertionError(label);}
        catch(IllegalStateException expected){checks++;}
    }
    public static final class Provider {
        public String getModel(){return "glm-web";}
    }
    static final class Driver {
        final Provider provider=new Provider();
        Bridge bridge=new Bridge(provider);
    }
    static final class Bridge {
        Provider provider;
        GeckoSession session=new GeckoSession();
        Bridge(Provider p){provider=p;session.getSettings().mode=false;}
    }
    static void nativeRequests()throws Exception{
        Context c=GatewayApp.context=new Context();
        Driver d=OriginalCoreBridge.driver=new Driver();
        var p=c.getSharedPreferences("omnigate_main_executor_target_v1",0);
        var legacy=MainAccountRequestGuard.bind("glm");
        check(legacy!=null&&legacy.current()&&c.p.data.isEmpty(),"old unbound default still usable");
        denied(()->MainAccountTargetStore.request(c,"glm",0),"cannot create login from native request");
        String id=AccountBrowserSlots.newContextId();
        p.edit().putString("context",id).putString("provider","glm").putInt("slot",0).putBoolean("armed",true).commit();
        denied(()->MainAccountTargetStore.active(c),"missing registration");
        check(c.p.data.isEmpty(),"inspection does not create missing slot");
        String other=AccountBrowserSlots.newContextId();
        c.p.edit().putString("glm.0",id).putString("glm.1",other).commit();
        var before=new HashMap<>(c.p.data);
        check(!legacy.current()&&MainAccountRequestGuard.bind("glm")==null,"armed target blocks default");
        d.bridge.session.getSettings().id=id;
        var bound=MainAccountRequestGuard.bind("glm");
        check(bound!=null&&bound.current(),"original driver and selected target");
        check(MainAccountRequestGuard.bind("grok")==null,"provider mismatch");
        d.bridge.session.getSettings().mode=true;
        check(!bound.current(),"private session");
        d.bridge.session.getSettings().mode=null;
        check(!bound.current(),"unknown mode");
        d.bridge.session.getSettings().mode=false;
        d.bridge.session.open=false;
        check(!bound.current(),"closed session");
        d.bridge.session.open=true;
        var original=d.bridge.session;
        d.bridge.session=new GeckoSession();
        d.bridge.session.getSettings().id=id;
        d.bridge.session.getSettings().mode=false;
        check(!bound.current(),"session replaced with identical id");
        d.bridge.session=original;
        String unused;
        try(var handoff=new MainAccountRequestGuard.Handoff(bound)){
            check(MainAccountRequestGuard.Handoff.consume(handoff.token,MainAccountRequestGuard.bind("glm")),"local request owner matched");
            check(!MainAccountRequestGuard.Handoff.consume(handoff.token,bound),"one-shot handoff");
        }
        try(var abandoned=new MainAccountRequestGuard.Handoff(bound)){unused=abandoned.token;}
        check(!MainAccountRequestGuard.Handoff.consume(unused,bound),"cleanup before proxy consumed header");
        try(var request=new MainAccountRequestGuard.Handoff(bound)){
            var old=OriginalCoreBridge.socket;
            OriginalCoreBridge.socket=new Object();
            check(!MainAccountRequestGuard.Handoff.consume(request.token,MainAccountRequestGuard.bind("glm")),
                "new listener cannot receive previous owner's local request");
            OriginalCoreBridge.socket=old;
            check(!MainAccountRequestGuard.Handoff.consume(request.token,bound),"failed handoff cannot be reused");
        }
        String header=MainAccountRequestGuard.Handoff.HEADER;
        check(MainAccountRoutePolicy.privateHeader(header)&&MainAccountRoutePolicy.singletonHeader(header),
            "local ticket is stripped and must be unambiguous");
        var ticket=new MainAccountRequestGuard.Ticket(bound);
        check(ticket.current(),"cached answer matches owner");
        var oldBridge=d.bridge;
        d.bridge=new Bridge(d.provider);
        d.bridge.session=original;
        check(!bound.current(),"bridge replaced with same session");
        check(!ticket.current(),"bridge replacement invalidates cached answer");
        d.bridge=oldBridge;
        Object server=OriginalCoreBridge.server;
        OriginalCoreBridge.server=new Object();
        check(!ticket.current()&&!bound.current(),"replacement server using the same socket");
        OriginalCoreBridge.server=server;
        d.bridge.provider=new Provider();
        check(!bound.current(),"provider object replaced");
        d.bridge.provider=d.provider;
        OriginalCoreBridge.driver=new Driver();
        check(!bound.current(),"same owner kind, different driver");
        OriginalCoreBridge.driver=d;
        Object socket=OriginalCoreBridge.socket;
        OriginalCoreBridge.socket=new Object();
        check(!bound.current(),"same driver on a replacement socket");
        OriginalCoreBridge.socket=socket;
        try(var stream=bound.guardResponse(new java.io.ByteArrayInputStream(new byte[]{1,2}))){
            check(stream.read()==1,"unchanged response owner");
            OriginalCoreBridge.socket=new Object();
            try{stream.read(new byte[1]);throw new AssertionError("cross-owner stream");}
            catch(java.io.IOException expected){checks++;}
            try{stream.read();throw new AssertionError("false successful end of stream");}
            catch(java.io.IOException expected){checks++;}
            OriginalCoreBridge.socket=socket;
        }
        android.os.Handler.reject=true;
        try{
            check(!CompletableFuture.supplyAsync(bound::current).get(3,TimeUnit.SECONDS),
                "worker cannot fall back to Gecko calls if the UI thread rejects work");
        }finally{android.os.Handler.reject=false;}
        OriginalCoreBridge.port++;
        check(!bound.current(),"local port changed");
        check(!ticket.current(),"port changed before attachment selection");
        OriginalCoreBridge.port--;
        OriginalCoreBridge.selected="grok";
        check(!bound.current(),"selection changed");
        OriginalCoreBridge.selected="glm-web";
        OriginalCoreBridge.verified=false;
        check(!bound.current(),"owner no longer verified");
        OriginalCoreBridge.verified=true;
        check(bound.current()&&before.equals(c.p.data),"read-only registration checks");
        MainAccountTargetStore.cancel(c);
        check(MainAccountRequestGuard.bind("glm")==null,"unbound cannot inherit auxiliary login");
        MainAccountTargetStore.request(c,"glm",0);
        check(!bound.current(),"cancel then re-arm invalidates previous request");
        p.failCommit=true;
        denied(()->MainAccountTargetStore.cancel(c),"failed cancellation");
        original.getSettings().id=null;
        check(MainAccountRequestGuard.bind("glm")==null,"in-memory false cannot authorize after failed commit");
        p.failCommit=false;
        MainAccountTargetStore.cancel(c);
        check(MainAccountRequestGuard.bind("glm")!=null,"explicit successful cancellation");
        p.data.remove("armed");
        denied(()->MainAccountTargetStore.active(c),"partial binding cannot fall back");
        check(before.equals(c.p.data),"neighbor and legacy registration unchanged");
    }
    static void attachment(){
        GatewayApp.context=new Context();
        OriginalCoreBridge.driver=new Driver();
        var first=MainAccountRequestGuard.bind("glm");
        var editor=new MainAccountRequestGuard.Ticket(first);
        var draft=new MainAccountRequestGuard.ScopedText(editor,"local only");
        OverlayAttachmentDraft.setPrompt("owner one",editor);
        check(draft.read(first,"").equals("local only")&&OverlayAttachmentDraft.prompt(first).equals("owner one"),
            "visible drafts retained for current owner");
        var originalDriver=OriginalCoreBridge.driver;
        OriginalCoreBridge.driver=new Driver();
        var changed=MainAccountRequestGuard.bind("glm");
        check(draft.read(changed,"").isEmpty()&&!OverlayAttachmentDraft.prompt(changed).equals("owner one"),
            "same model cannot inherit a text or file prompt");
        OriginalCoreBridge.driver=originalDriver;
        byte[] sample={5,6};
        String old=OverlayAttachmentDraft.beginPick(first);
        String active=OverlayAttachmentDraft.beginPick(first);
        check(!OverlayAttachmentDraft.select(old,sample,"old","text/plain"),"late picker");
        check(OverlayAttachmentDraft.select(active,sample,"first","text/plain"),"current picker");
        check(!OverlayAttachmentDraft.select(active,sample,"replay","text/plain"),"one-shot selection");
        var pending=OverlayAttachmentDraft.snapshot(first);
        check(pending!=null&&pending.name.equals("first")&&pending.bytes[0]==5,"consistent immutable copy");
        OverlayAttachmentDraft.clear();
        check(!pending.current()&&!pending.publish("old","")&&OverlayTextClient.deliveries==0,"clear during send");
        String cancelled=OverlayAttachmentDraft.beginPick(first);
        OverlayAttachmentDraft.clear();
        check(!OverlayAttachmentDraft.select(cancelled,sample,"old","text/plain"),"clear during read");
        String newer=OverlayAttachmentDraft.beginPick(first);
        check(OverlayAttachmentDraft.select(newer,sample,"new","text/plain"),"new selection");
        var submission=OverlayAttachmentDraft.snapshot(first);
        check(submission.publish("example","")&&"example".equals(OverlayAttachmentDraft.reply()),"matching reply");
        String interrupted=OverlayAttachmentDraft.beginPick(first);
        OriginalCoreBridge.driver=new Driver();
        check(!OverlayAttachmentDraft.validPick(interrupted),"same model cannot inherit picker");
        OverlayAttachmentDraft.cancelPick(interrupted,"cancelled");
        check(OverlayAttachmentDraft.reply().isEmpty()&&
            OverlayAttachmentDraft.snapshot(MainAccountRequestGuard.bind("glm"))==null,"new owner cannot copy or send previous attachment");
        OverlayAttachmentDraft.clear();
    }
    static void files()throws Exception{
        var c=new ScopeTest.Host();
        String a=contextId(c,"glm",0),b=contextId(c,"glm",1);
        var s=new GeckoSession();
        var owner=new BrowserSessionOwner(c,"glm",0,a,false,()->true);
        var scope=ScopeTest.attachWindow(s,owner,a);
        GeckoBrowserTransfers.attachFilePrompt(c,s,a,owner);
        var batch=ScopeTest.stage(c,a);
        var result=ScopeTest.prompt(s);
        String token=ScopeTest.token(c);
        scope.pageChanged();
        GeckoBrowserTransfers.finish(token,c,batch.uris);
        check("dismissed".equals(result.response),"same session changed page");
        var old=s.getPromptDelegate();
        result=ScopeTest.prompt(s);
        token=ScopeTest.token(c);
        GeckoBrowserTransfers.attachFilePrompt(c,s,a,owner);
        GeckoBrowserTransfers.finish(token,c,batch.uris);
        check("dismissed".equals(result.response),"prompt delegate replaced");
        check("dismissed".equals(old.onFilePrompt(s,new FilePrompt()).response),"late obsolete delegate");
        var one=new FilePrompt();
        one.type=FilePrompt.Type.SINGLE;
        result=s.getPromptDelegate().onFilePrompt(s,one);
        token=ScopeTest.token(c);
        check(GeckoBrowserTransfers.permits(token,1)&&!GeckoBrowserTransfers.permits(token,2),"single is authoritative");
        GeckoBrowserTransfers.finish(token,c,new android.net.Uri[]{batch.uris[0],batch.uris[0]});
        check("dismissed".equals(result.response),"intent cannot promote single picker");
        var unknown=new FilePrompt();unknown.type=77;
        check("dismissed".equals(s.getPromptDelegate().onFilePrompt(s,unknown).response),"unknown mode");
        s.getSettings().id=b;
        check("dismissed".equals(ScopeTest.prompt(s).response),"other effective context");
        s.getSettings().id=a;
        GeckoBrowserDownloads.attach(c,s,a,owner);
        var response=new ScopeTest.Response();
        s.getContentDelegate().onExternalResponse(s,response);
        String dl=c.latest.getStringExtra(GeckoBrowserDownloads.EXTRA_TOKEN);
        check(GeckoBrowserDownloads.pendingInfo(dl)!=null,"download approved page still current");
        scope.pageChanged();
        check(!GeckoBrowserDownloads.accept(c,dl)&&response.closed,"expired page closes stream");
        response=new ScopeTest.Response();
        s.getSettings().mode=true;
        s.getContentDelegate().onExternalResponse(s,response);
        check(response.closed,"changed mode rejects response");
        s.getSettings().mode=false;
        result=ScopeTest.prompt(s);token=ScopeTest.token(c);
        var replacement=ScopeTest.attachWindow(s,owner,a);
        scope.close();
        GeckoBrowserTransfers.finish(token,c,batch.uris);
        check("dismissed".equals(result.response)&&replacement.getAsBoolean(),"handoff retires old ticket only");
        result=ScopeTest.prompt(s);token=ScopeTest.token(c);
        GeckoBrowserTransfers.finish(token,c,batch.uris);
        check("confirmed".equals(result.response)&&owns(c,"glm",1,b),"new page can pick a file");
        result=ScopeTest.prompt(s);token=ScopeTest.token(c);
        GeckoBrowserTransfers.blockSessionFileUploads(s);
        GeckoBrowserTransfers.finish(token,c,batch.uris);
        check("dismissed".equals(result.response),"upload authorization revoked during copy");
        replacement.close();
    }
    static void inputs(){
        Activity a=new Activity();
        var unregistered=AccountInput.slotOwner(a,"glm",0);
        check(unregistered.getAsBoolean()&&a.p.data.isEmpty(),"blank metadata field creates no login");
        String id=contextId(a,"glm",0);
        check(!unregistered.getAsBoolean(),"editor opened before registration");
        AccountInput input=new AccountInput(a,AccountInput.slotOwner(a,"glm",0));
        input.setImeOptions(EditorInfo.IME_ACTION_GO);
        EditorInfo info=new EditorInfo();
        check(input.onCreateInputConnection(info)!=null&&info.imeOptions==
            (EditorInfo.IME_ACTION_GO|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING),"IME options at connection creation");
        rotateContext(a,"glm",0,id);
        check(input.onCreateInputConnection(new EditorInfo())==null&&!input.onTextContextMenuItem(1),
            "old editor cannot start input or paste");
        var flags=AccountInput.sensitiveClip("local","synthetic").extras;
        check(flags.value&&"android.content.extra.IS_SENSITIVE".equals(flags.key),"clipboard sensitive hint");
    }
    static void transport()throws Exception{
        var gate=new RelayConnectionEpoch();gate.start();
        Object ws=new Object();long id=gate.begin();
        check(gate.attach(id,ws)&&!gate.isCurrent(id,ws),"no request before open");
        check(gate.opened(id,ws)&&!gate.opened(id,ws),"single open");
        check(gate.closing(id,ws)&&!gate.isCurrent(id,ws)&&!gate.isConnected(),"closing immediately revokes");
        check(gate.ended(id,ws)&&!gate.ended(id,ws),"one terminal callback");
        var pool=Executors.newFixedThreadPool(8);
        try{
            var start=new CountDownLatch(1);
            var work=new java.util.ArrayList<Future<Boolean>>();
            for(int i=0;i<16;i++)work.add(pool.submit(()->{start.await();return gate.claimReconnect(id);}));
            start.countDown();
            int count=0;
            for(var f:work)if(f.get(3,TimeUnit.SECONDS))count++;
            check(count==1,"single reconnect claim across 16 tasks");
        }finally{pool.shutdownNow();}
        gate.stop();
        check(gate.begin()<0&&!gate.claimReconnect(id),"stopped cannot revive");
        var ids=new RelayActiveRequestIds();
        check(ids.reserve("synthetic"),"first dispatch");
        ids.submitted("synthetic");ids.release("synthetic");
        check(!ids.reserve("synthetic"),"finished or uncertain POST replay");
        check(ids.reserve("unused"),"reserve");
        ids.release("unused");
        check(ids.reserve("unused"),"capacity rejection before dispatch is reversible");
        check(MainAccountRoutePolicy.validRoute("POST","/v1/chat/completions",10),"ordinary model post");
        check(!MainAccountRoutePolicy.validRoute("POST","/v1/other/../chat/completions",10),"ambiguous route");
        check(!MainAccountRoutePolicy.validRoute("POST","/v1/responses",0),"empty model submission");
        check(!MainAccountRoutePolicy.validRoute("GET","/v1/models",5),"GET body cannot become implicit POST");
        check(MainAccountRoutePolicy.validRoute("GET","/v1/models",0),"model list");
        for(String name:new String[]{"cookie","set-cookie","authorization","x-api-key","x-omnigate-instance-key"})
            check(MainAccountRoutePolicy.privateHeader(name),"protected header "+name);
        check(!MainAccountRoutePolicy.privateHeader("content-type"),"ordinary response metadata preserved");
    }
    public static void main(String[] args)throws Exception{
        nativeRequests();attachment();files();inputs();transport();
        System.out.println("R5 JVM PASS checks="+checks+" ANDROID_E2E=NOT_TESTED");
    }
}
