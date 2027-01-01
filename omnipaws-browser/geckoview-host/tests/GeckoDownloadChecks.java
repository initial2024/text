package app.omnipaws.browser;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Pure simulations: actual registry / atomic private store + response identity; no engine or Android. */
public final class GeckoDownloadChecks {
    private static int n;
    private static void ok(boolean value,String label) {
        if (!value) throw new AssertionError(label);
        n++;
    }
    private static void waitFor(BooleanSupplier test, String label) throws Exception {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while (!test.getAsBoolean() && System.nanoTime()<until) Thread.sleep(5);
        ok(test.getAsBoolean(),label);
    }
    private interface BooleanSupplier { boolean getAsBoolean() throws Exception; }

    private static final class Body extends InputStream {
        final AtomicInteger reads=new AtomicInteger(), closes=new AtomicInteger();
        final byte[] bytes;
        final CountDownLatch entered=new CountDownLatch(1), release;
        int offset;
        Body(byte[] content, boolean blocked) {
            bytes=content; release=new CountDownLatch(blocked?1:0);
        }
        @Override public int read() throws IOException {
            byte[] b=new byte[1];int got=read(b,0,1); return got<0?-1:b[0]&255;
        }
        @Override public int read(byte[] b,int start,int len) throws IOException {
            reads.incrementAndGet();entered.countDown();
            try { if(!release.await(5,TimeUnit.SECONDS)) throw new IOException("synthetic reader stalled"); }
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
            if(closes.get()>0) throw new IOException("closed");
            if(offset==bytes.length)return -1;
            int got=Math.min(len,bytes.length-offset);
            System.arraycopy(bytes,offset,b,start,got);offset+=got;return got;
        }
        @Override public void close(){closes.incrementAndGet();release.countDown();}
    }

    private static GeckoPrivateDownload claim(Object host, GeckoDownloadGate gate, GeckoDownloadGate.Offer offer,
                                                Body body, DownloadStore store, AtomicBoolean local,
                                                AtomicReference<Boolean> completed) {
        return GeckoPrivateDownload.claim(host,offer,body,store,
                () -> local.get() && gate.authorized(offer),
                () -> gate.cancel(offer),gate,
                completed::set);
    }
    public static void main(String[] args) throws Exception {
        GeckoDownloadGate g=new GeckoDownloadGate();
        Object session=new Object(), other=new Object();
        String uri="https://download.example.invalid/file?synthetic=1";
        Map<String,String> type=Map.of("Content-Length","4");
        ok(g.offer(session,1,"http://example.invalid",true,200,false,type)==null,"HTTP denied");
        ok(g.offer(session,1,uri,false,200,false,type)==null,"not secure");
        ok(g.offer(session,1,uri,true,206,false,type)==null,"partial response");
        ok(g.offer(session,1,uri,true,302,false,type)==null,"redirect response");
        ok(g.offer(session,1,uri,true,200,true,type)==null,"external request");
        ok(g.offer(session,1,uri,true,200,false,Map.of("Content-Length", "33554433"))==null,"over cap");
        ok(g.offer(session,1,uri,true,200,false,Map.of("Content-Length","4","content-length","5"))==null,"duplicate length");
        ok(g.offer(session,1,uri,true,200,false,Map.of("Content-Length","4, 4"))==null,"ambiguous length");
        ok(g.offer(session,1,uri,true,200,false,Map.of("Content-Length","4","Transfer-Encoding","chunked"))==null,"conflicting length");
        ok(GeckoDownloadGate.length(Map.of("Content-Length","4","Content-Encoding","gzip"))==-1,"encoded unknown actual length");
        ok(GeckoDownloadGate.length(Collections.emptyMap())==-1,"unknown bounded");
        GeckoDownloadGate.Offer a=g.offer(session,1,uri,true,200,false,type);
        ok(a!=null && a.origin.equals("https://download.example.invalid") && a.length==4 && !g.authorized(a),"actual response origin, no path/query disclosure");
        ok(g.offer(session,1,uri,true,200,false,type)==null,"one response ticket");
        ok(!g.approve(a,other,1) && !g.approve(a,session,2),"wrong session and generation");
        ok(g.approve(a,session,1) && g.authorized(a) && !g.approve(a,session,1),"one explicit approval");
        g.invalidate();ok(!g.authorized(a),"navigation invalidated");
        GeckoDownloadGate.Offer b=g.offer(session,2,uri,true,200,false,type);
        g.cancel(a);ok(g.approve(b,session,2) && g.authorized(b),"stale cancel doesn't revoke successor");g.cancel(b);

        Path root=Files.createDirectory(Paths.get(args[0]).resolve("gecko-downloads"));
        Path cache=Files.createDirectory(root.resolve("cache"));
        Spaces spaces=new Spaces(root.toFile());
        Spaces.Entry left=spaces.create("synthetic A"), right=spaces.create("synthetic B");
        Spaces.Lease lease=spaces.activate(left);
        DownloadStore store=new DownloadStore(root.toFile(),cache::toFile,spaces,lease);
        GeckoBrowserState state=new GeckoBrowserState(spaces);
        GeckoBrowserState.Binding binding=state.begin(lease);
        ok(state.attach(binding,session),"actual state attached");
        ok(state.download(binding,other,uri,true,200,false,type)==null,"wrong state session");
        GeckoDownloadGate.Offer stateFirst=state.download(binding,session,uri,true,200,false,type);
        ok(stateFirst!=null && state.approveDownload(binding,session,stateFirst),"state owner explicit approval");
        state.stop(binding,session);
        ok(!state.authorizedDownload(stateFirst),"state stop revokes before publish");
        GeckoDownloadGate.Offer stateNext=state.download(binding,session,uri,true,200,false,type);
        ok(stateNext!=null && !state.approveDownload(binding,session,stateFirst)
                && state.approveDownload(binding,session,stateNext),"old state token cannot approve successor");
        state.close(binding);
        ok(!state.authorizedDownload(stateNext),"state close revokes");
        Object host=new Object();AtomicBoolean local=new AtomicBoolean(true);
        AtomicReference<Boolean> result=new AtomicReference<>();
        b=g.offer(session,3,uri,true,200,false,type);
        Body stream=new Body(new byte[]{1,2,3,4},false);
        GeckoPrivateDownload job=claim(host,g,b,stream,store,local,result);
        ok(job!=null && stream.reads.get()==0 && !job.start(),"pending does not read before approval");
        ok(claim(other,g,b,new Body(new byte[0],false),store,local,result)==null,"process-wide exclusivity");
        ok(g.approve(b,session,3) && job.start(),"manual start");
        final GeckoPrivateDownload first=job;
        waitFor(() -> result.get()!=null && GeckoPrivateDownload.activeFor(host)==null,"first completion");
        ok(Boolean.TRUE.equals(result.get()) && stream.closes.get()==1 && store.list().size()==1,"complete private save once");
        ok(!first.start(),"completed ticket cannot start again");
        spaces.retire(lease);
        Spaces.Lease leaseB=spaces.activate(right);
        DownloadStore otherStore=new DownloadStore(root.toFile(),cache::toFile,spaces,leaseB);
        ok(otherStore.list().isEmpty(),"no file in B");
        spaces.retire(leaseB);
        lease=spaces.activate(left);
        store=new DownloadStore(root.toFile(),cache::toFile,spaces,lease);
        ok(store.list().size()==1,"A retained");

        result.set(null); b=g.offer(session,4,uri,true,200,false,type);
        Body pending=new Body(new byte[]{3,4,5,6},false);
        job=claim(host,g,b,pending,store,local,result);ok(job!=null,"pending cancellation case");
        job.cancel();job.cancel();
        waitFor(() -> GeckoPrivateDownload.activeFor(host)==null,"pending cancel fully closed");
        ok(pending.reads.get()==0 && pending.closes.get()==1 && result.get()==null && store.list().size()==1,"reject prompt reads nothing");

        result.set(null);b=g.offer(session,5,uri,true,200,false,type);
        Body blocked=new Body(new byte[]{5,6,7,8},true);
        job=claim(host,g,b,blocked,store,local,result);
        ok(job!=null && g.approve(b,session,5) && job.start(),"long read started");
        ok(blocked.entered.await(5,TimeUnit.SECONDS),"real asynchronous synthetic read");
        g.invalidate();job.cancel();
        waitFor(() -> result.get()!=null && GeckoPrivateDownload.activeFor(host)==null,"revocation completion");
        ok(Boolean.FALSE.equals(result.get()) && blocked.closes.get()==1 && store.list().size()==1,"revoked read cannot publish");

        result.set(null);b=g.offer(session,6,uri,true,200,false,type);
        Body shortBody=new Body(new byte[]{1,2},false);
        job=claim(host,g,b,shortBody,store,local,result);
        ok(g.approve(b,session,6)&&job.start(),"truncation attempt");
        waitFor(() -> result.get()!=null && GeckoPrivateDownload.activeFor(host)==null,"truncated completed");
        ok(Boolean.FALSE.equals(result.get()) && store.list().size()==1 && shortBody.closes.get()==1,"truncated discarded");
        // Cross-process registry replacement is independent of the local UI cancellation.
        // Even if the in-memory offer remains approved, the real lease check must reject it.
        result.set(null); b=g.offer(session,7,uri,true,200,false,type);
        Body replaced=new Body(new byte[]{7,8,9,0},true);
        job=claim(host,g,b,replaced,store,local,result);
        ok(g.approve(b,session,7)&&job.start(),"lease replacement test");
        ok(replaced.entered.await(5,TimeUnit.SECONDS),"old session inside read");
        spaces.retire(lease); leaseB=spaces.activate(right);
        replaced.release.countDown();
        waitFor(() -> result.get()!=null && GeckoPrivateDownload.activeFor(host)==null,"old lease transfer settled");
        otherStore=new DownloadStore(root.toFile(),cache::toFile,spaces,leaseB);
        ok(Boolean.FALSE.equals(result.get()) && otherStore.list().isEmpty(),"replacement lease cannot publish into B");
        spaces.retire(leaseB); lease=spaces.activate(left);
        store=new DownloadStore(root.toFile(),cache::toFile,spaces,lease);
        ok(store.list().size()==1,"old A data preserved after interrupted save");

        final GeckoDownloadGate.Offer parallel=g.offer(session,8,uri,true,200,false,type);
        final DownloadStore parallelStore=store;
        ExecutorService contenders=Executors.newFixedThreadPool(8);
        CountDownLatch fire=new CountDownLatch(1);
        java.util.List<Future<GeckoPrivateDownload>> attempts=new ArrayList<>();
        for(int i=0;i<8;i++) attempts.add(contenders.submit(() -> {
            fire.await(5,TimeUnit.SECONDS);
            Body candidate=new Body(new byte[]{1,1,1,1},false);
            GeckoPrivateDownload picked=claim(host,g,parallel,candidate,parallelStore,local,new AtomicReference<>());
            if(picked==null)candidate.close(); // caller retains ownership of rejected stream
            return picked;
        }));
        fire.countDown();int winners=0;GeckoPrivateDownload winner=null;
        for(Future<GeckoPrivateDownload> f:attempts){
            GeckoPrivateDownload got=f.get(5,TimeUnit.SECONDS);
            if(got!=null){winners++;winner=got;}
        }
        contenders.shutdownNow();
        ok(winners==1 && winner!=null,"eight-way concurrent claim admits exactly one");
        winner.cancel();waitFor(() -> GeckoPrivateDownload.activeFor(host)==null,"concurrent winner cancelled cleanly");
        ok(store.list().size()==1,"no unconfirmed concurrent file");
        try(java.util.stream.Stream<Path> files=Files.list(cache)){ok(files.findAny().isEmpty(),"only unpublished temporary files removed");}
        System.out.println("GECKO_PRIVATE_DOWNLOAD_PASS checks="+n+" synthetic=YES engine=NOT_RUN network=NONE");
    }
}
