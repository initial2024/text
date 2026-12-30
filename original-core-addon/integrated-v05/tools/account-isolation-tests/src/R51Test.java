package com.omnigate.integrated;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.inputmethod.EditorInfo;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.concurrent.*;
import static com.omnigate.integrated.AccountBrowserStore.*;

/** Synthetic, process-local callbacks. The SAF sink never opens a real URI. */
public final class R51Test {
    private static int checks;
    private static void check(boolean value,String message){
        if(!value)throw new AssertionError(message);
        checks++;
    }

    static void relay()throws Exception{
        RelayActiveRequestIds ids=new RelayActiveRequestIds();
        check(ids.reserve("slow"),"original request");
        ids.submitted("slow");
        for(int i=0;i<520;i++){
            String id="completed-"+i;
            if(!ids.reserve(id))throw new AssertionError("unrelated admission");
            ids.submitted(id);
            ids.release(id);
        }
        check(!ids.reserve("slow"),"in-flight replay after history pressure");
        ids.release("slow");
        check(!ids.reserve("slow"),"a just-finished POST must retain its replay window");
        check(ids.reserve("completed-0"),"oldest completed entries stay bounded");
        ids.release("completed-0");
        check(ids.count()==0,"active ID cleanup");
        var pool=Executors.newFixedThreadPool(8);
        try{
            for(int round=0;round<32;round++){
                String id="race-"+round;
                var barrier=new CyclicBarrier(8);
                var futures=new java.util.ArrayList<Future<Boolean>>();
                for(int i=0;i<8;i++)futures.add(pool.submit(()->{
                    barrier.await(3,TimeUnit.SECONDS);
                    if(!ids.reserve(id))return false;
                    ids.submitted(id);
                    ids.release(id);
                    return true;
                }));
                int submissions=0;
                for(var item:futures)if(item.get(5,TimeUnit.SECONDS))submissions++;
                check(submissions==1&&ids.count()==0,"one writer even across release");
            }
        }finally{pool.shutdownNow();}
    }

    static void editor(){
        var c=new android.app.Activity();
        String first=contextId(c,"glm",0),other=contextId(c,"glm",1);
        var field=new AccountInput(c,AccountInput.slotOwner(c,"glm",0));
        var old=field.onCreateInputConnection(new EditorInfo());
        check(old.commitText("first",1)&&"first".contentEquals(old.getTextBeforeCursor(8,0)),"normal input");
        var next=field.onCreateInputConnection(new EditorInfo());
        check(!old.commitText("late",1)&&old.getTextBeforeCursor(8,0)==null,"retired input connection");
        check(next.commitText("second",1)&&"second".equals(field.value),"new input connection");
        rotateContext(c,"glm",0,first);
        check(next.getTextBeforeCursor(8,0)==null&&!next.commitText("stale",1),"account changed while typing");
        check("second".equals(field.value)&&owns(c,"glm",1,other),"neighbor and original input intact");
        next.closeConnection();
        check(field.closes==1,"stale connection still cleans up");
        var owned=new AccountInput(c,()->true);
        var input=owned.onCreateInputConnection(new EditorInfo());
        owned.discard();
        check(!input.commitText("delayed",1)&&owned.value.isEmpty(),"discard rejects pending input");
        var rebound=new AccountInput(c,()->true);
        var previous=rebound.onCreateInputConnection(new EditorInfo());
        rebound.onDetachedFromWindow();
        check(!previous.commitText("late",1),"detaching retires existing input");
        var current=rebound.onCreateInputConnection(new EditorInfo());
        previous.closeConnection();
        check(current.commitText("current",1),"late close cannot retire new connection");
        current.closeConnection();
        check(!current.commitText("late",1),"closed connection revoked");
    }

    static void upload(){
        var c=new ScopeTest.Host();
        String id=contextId(c,"glm",0);
        var s=new org.mozilla.geckoview.GeckoSession();
        var owner=new BrowserSessionOwner(c,"glm",0,id,false,()->true);
        var window=ScopeTest.attachWindow(s,owner,id);
        GeckoBrowserTransfers.attachFilePrompt(c,s,id,owner);
        var result=ScopeTest.prompt(s);
        String token=ScopeTest.token(c);
        check(GeckoBrowserTransfers.copying(token,id),"copy permitted before revocation");
        GeckoBrowserTransfers.blockSessionFileUploads(s);
        check(!GeckoBrowserTransfers.copying(token,id),"revocation must stop staging immediately");
        GeckoBrowserTransfers.finish(token,c,null);
        check("dismissed".equals(result.response),"blocked request cancelled once");
        window.close();
    }

    static void export(boolean revoke,boolean closeError)throws Exception{
        var a=new GeckoDownloadManagerActivity();
        String id=contextId(a,"glm",0),neighbor=contextId(a,"glm",1);
        byte[] source=new byte[65537];
        Arrays.fill(source,(byte)71);
        var folder=GeckoBrowserDownloads.directory(a,id).toPath();
        Files.createDirectories(folder);
        var path=Files.write(folder.resolve("fixture.txt"),source);
        GeckoDownloadManagerActivity.bind(a.intent,"glm",0,id);
        a.onCreate(null);
        var start=a.getClass().getDeclaredMethod("exportFile",String.class);
        start.setAccessible(true);
        start.invoke(a,"fixture.txt");
        var issued=new CompletableFuture<Thread>();
        var opened=new java.util.concurrent.atomic.AtomicInteger();
        var sink=new ByteArrayOutputStream(){
            public void write(byte[] data,int off,int length){
                super.write(data,off,length);
                if(revoke&&size()==length)rotateContext(a,"glm",0,id);
            }
            public void close()throws IOException{
                if(closeError)throw new IOException("synthetic close failure");
                super.close();
            }
        };
        a.output=()->{
            opened.incrementAndGet();
            issued.complete(Thread.currentThread());
            return sink;
        };
        Intent reply=new Intent("fixture"){
            @Override public Uri getData(){return Uri.parse("content://fixture/destination");}
        };
        android.widget.Toast.last="";
        a.onActivityResult(943,-1,reply);
        a.onActivityResult(943,-1,reply);
        Thread worker=issued.get(5,TimeUnit.SECONDS);
        worker.join(5000);
        check(!worker.isAlive()&&opened.get()==1,"single SAF destination");
        if(revoke)check(sink.size()==16384,"no additional chunks after owner revocation");
        else check(Arrays.equals(source,sink.toByteArray()),"exact confirmed export");
        check(android.widget.Toast.last.contains("已另存")==(!revoke&&!closeError),"report success only after close");
        check(Arrays.equals(Files.readAllBytes(path),source)&&owns(a,"glm",1,neighbor),"no private file or neighbor mutation");
        a.onDestroy();
    }

    static void binding()throws Exception{
        Context c=GatewayApp.context=new Context();
        OriginalCoreBridge.driver=new R5Test.Driver();
        String id=contextId(c,"glm",0),other=contextId(c,"glm",1);
        var initial=new java.util.HashMap<>(c.p.data);
        var prefs=c.getSharedPreferences("omnigate_main_executor_target_v1",0);
        var pool=Executors.newFixedThreadPool(6);
        try{
            for(int r=0;r<24;r++){
                var before=MainAccountRequestGuard.bind("glm");
                check(before!=null,"old unbound account still usable");
                try(var token=new MainAccountRequestGuard.Handoff(before)){
                    var start=new CountDownLatch(1);
                    var tasks=new java.util.ArrayList<Future<Boolean>>();
                    for(int n=0;n<6;n++)tasks.add(pool.submit(()->{
                        start.await();
                        return MainAccountRequestGuard.Handoff.consume(token.token,before);
                    }));
                    start.countDown();
                    int claims=0;
                    for(var result:tasks)if(result.get(4,TimeUnit.SECONDS))claims++;
                    check(claims==1,"single local handoff claim");
                }
                MainAccountTargetStore.request(c,"glm",0);
                prefs.failCommit=true;
                try{MainAccountTargetStore.cancel(c);throw new AssertionError("failed write accepted");}
                catch(IllegalStateException expected){/* expected */}
                check(!before.current()&&MainAccountRequestGuard.bind("glm")==null,"uncertain cancellation quarantined");
                prefs.failCommit=false;
                MainAccountTargetStore.cancel(c);
                check(!before.current()&&initial.equals(c.p.data)&&owns(c,"glm",0,id)&&owns(c,"glm",1,other),
                    "explicit recovery cannot revive old tickets or change accounts");
            }
        }finally{pool.shutdownNow();}
    }

    public static void main(String[] args)throws Exception{
        android.os.Looper.getMainLooper();
        int failures=0;
        for(String test:new String[]{"relay","editor","upload","normal","revoked","close","binding"}){
            try{
                switch(test){
                    case "relay" -> relay();
                    case "editor" -> editor();
                    case "upload" -> upload();
                    case "normal" -> export(false,false);
                    case "revoked" -> export(true,false);
                    case "close" -> export(false,true);
                    case "binding" -> binding();
                }
            }catch(AssertionError problem){
                failures++;
                System.err.println("FAIL "+test+" "+problem.getMessage());
            }
        }
        if(failures>0)throw new AssertionError("failed groups="+failures);
        System.out.println("R5.1 JVM PASS checks="+checks+" relay_races=32 handoff_races=24 ANDROID=NOT_TESTED");
    }
}
