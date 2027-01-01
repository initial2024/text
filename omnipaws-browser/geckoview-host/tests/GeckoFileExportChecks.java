package app.omnipaws.browser;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Only synthetic private bytes and fake users' destinations; no Android URI grants or picker. */
public final class GeckoFileExportChecks {
    private static int n;
    private static void ok(boolean v,String label){if(!v)throw new AssertionError(label);n++;}
    private static final class Destination implements GeckoFileExport.Destination {
        int inspected,opened; boolean empty=true;
        Runnable beforeOpen=()->{};
        final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        @Override public boolean empty(){inspected++;beforeOpen.run();return empty;}
        @Override public OutputStream open(){opened++;return bytes;}
    }
    private static GeckoExportPlan.Ticket ready(GeckoExportPlan p,Spaces.Entry e,DownloadStore.Item f,int code,Object uri){
        GeckoExportPlan.Ticket t=p.begin(e,f,code);
        if(t==null || !p.select(t,uri) || !p.approve(t,uri))throw new AssertionError("ready fixture");
        return t;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createDirectory(Paths.get(args[0]).resolve("gecko-export"));
        Path cache=Files.createDirectory(root.resolve("cache"));
        Spaces spaces=new Spaces(root.toFile());
        Spaces.Entry a=spaces.create("synthetic A"),b=spaces.create("synthetic B");
        GeckoHostLifecycle life=new GeckoHostLifecycle(spaces,true);life.resumed(true);
        GeckoHostLifecycle.Visit old=life.enter(a);
        DownloadStore oldStore=new DownloadStore(root.toFile(),cache::toFile,spaces,old.lease);
        oldStore.save(new ByteArrayInputStream(new byte[]{1,2,3,4}),4,()->true,new Object());
        DownloadStore.Item item=oldStore.list().get(0);
        try { life.enterFile(a);throw new AssertionError("cannot replace browser visit"); }catch(IOException safe){n++;}
        ok(life.finishClose(life.beginClose(),true) && spaces.active(a.slot)==null,"old engine lease retired before picker");
        GeckoExportPlan p=new GeckoExportPlan();Object uri=new Object();
        int code=GeckoExportPlan.FIRST_CODE;
        ok(GeckoExportPlan.nextCode(code)==code+1,"monotonic request code");
        try{GeckoExportPlan.nextCode(GeckoExportPlan.LIMIT_CODE);throw new AssertionError("code wrap");}catch(IllegalArgumentException safe){n++;}
        GeckoExportPlan.Ticket t=p.begin(a,item,code);
        p.launched(t);
        ok(p.waiting() && spaces.active(a.slot)==null,"only picker ticket, no retained lease");
        ok(p.waitingCode(code+1)==null && p.waitingCode(code)==t,"unique exact request code");
        ok(!p.approve(t,uri),"cannot approve before selected result");
        GeckoExportPlan recreated=new GeckoExportPlan();
        ok(recreated.waitingCode(code)==null && !recreated.approve(t,uri),"activity recreation drops old ticket");
        ok(p.select(t,uri) && !p.select(t,new Object()),"exact single returned result");
        ok(!p.approve(t,new Object()) && p.returned(t),"mismatched destination identity");
        // Existing registry lease from another selection must not be replaced.
        Spaces.Lease occupied=spaces.activate(b);
        try{life.enterFile(a);throw new AssertionError("overrode occupied lease");}catch(IOException safe){n++;}
        ok(spaces.current(occupied),"other lease untouched");
        spaces.retire(occupied);
        GeckoHostLifecycle.Visit file=life.enterFile(a);
        ok(file.lease!=old.lease && !file.lease.ticket.equals(old.lease.ticket),"fresh file-only lease");
        DownloadStore current=new DownloadStore(root.toFile(),cache::toFile,spaces,file.lease);
        Destination fake=new Destination();
        ok(!GeckoFileExport.write(p,t,current,()->life.current(file),fake) && fake.inspected==0 && fake.opened==0,
                "no destination before second confirmation");
        ok(p.approve(t,uri) && !p.approve(t,uri),"one explicit second confirmation");
        ok(GeckoFileExport.write(p,t,current,()->life.current(file),fake) && Arrays.equals(fake.bytes.toByteArray(),new byte[]{1,2,3,4}),
                "real private store exact export");
        ok(p.finish(t,true)!=null && p.finish(t,true)==null,"completion once");
        ok(life.finishClose(life.beginClose(),true),"retire file-only lease");
        // New ticket; stale request and destination cannot affect the successor.
        GeckoExportPlan.Ticket next=p.begin(a,item,code+1);p.launched(next);
        ok(p.waitingCode(code)==null && !p.select(t,uri) && p.cancel(t)==null,"stale old result and dismissal rejected");
        ok(p.select(next,uri) && p.approve(next,uri),"successor exact confirmation");
        GeckoHostLifecycle.Visit second=life.enterFile(a);
        DownloadStore secondStore=new DownloadStore(root.toFile(),cache::toFile,spaces,second.lease);
        Destination nonempty=new Destination();nonempty.empty=false;
        ok(!GeckoFileExport.write(p,next,secondStore,()->life.current(second),nonempty) && nonempty.inspected==1 && nonempty.opened==0,
                "nonempty/unverified destination never opened");
        ok(p.finish(next,false)!=null,"failed external target feedback");
        life.finishClose(life.beginClose(),true);
        // Wrong account item may not open even an empty chosen destination.
        GeckoExportPlan.Ticket wrong=ready(p,b,item,code+2,uri);
        GeckoHostLifecycle.Visit bv=life.enterFile(b);
        DownloadStore bStore=new DownloadStore(root.toFile(),cache::toFile,spaces,bv.lease);
        Destination untouched=new Destination();
        ok(!GeckoFileExport.write(p,wrong,bStore,()->life.current(bv),untouched) && untouched.inspected==0 && untouched.opened==0,
                "cross-space item rejected before destination metadata or output");
        p.finish(wrong,false);life.finishClose(life.beginClose(),true);
        // Cancel while metadata is being checked. Destination opens zero times.
        GeckoExportPlan.Ticket cancel=ready(p,a,item,code+3,uri);
        GeckoHostLifecycle.Visit cv=life.enterFile(a);
        DownloadStore cStore=new DownloadStore(root.toFile(),cache::toFile,spaces,cv.lease);
        Destination interrupted=new Destination();
        interrupted.beforeOpen=()->p.cancel(cancel);
        ok(!GeckoFileExport.write(p,cancel,cStore,()->life.current(cv),interrupted)&&interrupted.inspected==1&&interrupted.opened==0,
                "cancel between target verification and opening");
        ok(p.finish(cancel,true)==null,"no stale successful notification");
        life.finishClose(life.beginClose(),true);
        // Real private file modification after destination metadata. The second source check must reject.
        Path privatePath;
        try(java.util.stream.Stream<Path> files=Files.list(root.resolve("downloads-"+a.id))) {privatePath=files.filter(f->f.toString().endsWith(".bin")).findFirst().get();}
        GeckoExportPlan.Ticket modified=ready(p,a,item,code+4,uri);
        GeckoHostLifecycle.Visit mv=life.enterFile(a);
        DownloadStore mStore=new DownloadStore(root.toFile(),cache::toFile,spaces,mv.lease);
        Destination changed=new Destination();
        changed.beforeOpen=()->{try{Files.write(privatePath,new byte[]{8,9});}catch(IOException failure){throw new RuntimeException(failure);}};
        ok(!GeckoFileExport.write(p,modified,mStore,()->life.current(mv),changed) && changed.inspected==1 && changed.opened==0,
                "source changed before write, rechecked and target untouched");
        p.finish(modified,false);
        DownloadStore.Item now=mStore.list().get(0);
        life.finishClose(life.beginClose(),true);
        // Lease replacement during streaming may leave a partial user destination; never call it success.
        GeckoExportPlan.Ticket lose=ready(p,a,now,code+5,uri);
        GeckoHostLifecycle.Visit lv=life.enterFile(a);
        DownloadStore lStore=new DownloadStore(root.toFile(),cache::toFile,spaces,lv.lease);
        AtomicInteger writes=new AtomicInteger();
        final AtomicReference<Spaces.Lease> replacement=new AtomicReference<>();
        GeckoFileExport.Destination lost=new GeckoFileExport.Destination(){
            @Override public boolean empty(){return true;}
            @Override public OutputStream open(){return new OutputStream(){
                @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
                @Override public void write(byte[] bytes,int off,int len)throws IOException {
                    writes.incrementAndGet();spaces.retire(lv.lease);replacement.set(spaces.activateIfIdle(b));
                }
            };}
        };
        ok(!GeckoFileExport.write(p,lose,lStore,()->life.locallyCurrent(lv)&&spaces.current(lv.lease),lost) && writes.get()==1,
                "streaming full/partial write with revoked lease is not reported successful");
        ok(p.finish(lose,false)!=null && p.finish(lose,true)==null,"once-only failure feedback");
        life.finishClose(life.beginClose(),true);
        ok(replacement.get()!=null && spaces.current(replacement.get()),"retiring old file-only ticket does not retire successor");
        spaces.retire(replacement.get());
        // Concurrent exclusive selection never replaces an already active worker.
        ExecutorService pool=Executors.newFixedThreadPool(6);CountDownLatch start=new CountDownLatch(1);
        List<Future<Spaces.Lease>> attempts=new ArrayList<>();
        for(int i=0;i<6;i++)attempts.add(pool.submit(()->{
            start.await();
            try{return spaces.activateIfIdle(a);}catch(IOException occupiedAgain){return null;}
        }));
        start.countDown();int winners=0;Spaces.Lease winning=null;
        for(Future<Spaces.Lease> f:attempts){Spaces.Lease got=f.get(5,TimeUnit.SECONDS);if(got!=null){winners++;winning=got;}}
        pool.shutdownNow();
        ok(winners==1 && spaces.current(winning),"six concurrent exclusive acquisitions admit one");
        spaces.retire(winning);
        System.out.println("GECKO_FILE_EXPORT_PASS checks="+n+" picker=NOT_RUN engine=NOT_RUN network=NONE");
    }
}
