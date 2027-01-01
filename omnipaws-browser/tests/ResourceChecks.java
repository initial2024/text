package app.omnipaws.browser;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.*;
import com.sun.management.ThreadMXBean;

/** Synthetic private files only; --baseline is a differential probe, NOT a passing release test. */
public final class ResourceChecks {
    static int checks;
    static void ok(boolean value) { if (!value) throw new AssertionError("check " + (checks+1)); checks++; }
    interface Work { void run() throws Exception; }
    static void fails(Work w) throws Exception {
        try { w.run(); } catch (IOException | CancellationException expected) { checks++; return; }
        throw new AssertionError("accepted unexpected operation at " + (checks+1));
    }
    static DownloadStore store(Path base, Path cache, Spaces spaces, Spaces.Lease lease) throws Exception {
        try {
            return DownloadStore.class.getDeclaredConstructor(File.class, java.util.function.Supplier.class, Spaces.class, Spaces.Lease.class)
                    .newInstance(base.toFile(),(java.util.function.Supplier<File>)cache::toFile,spaces,lease);
        } catch (NoSuchMethodException legacy) {
            return DownloadStore.class.getDeclaredConstructor(File.class,Spaces.class,Spaces.Lease.class)
                    .newInstance(base.toFile(),spaces,lease);
        }
    }
    static ThreadMXBean counter() {
        Object bean = ManagementFactory.getThreadMXBean();
        if (!(bean instanceof ThreadMXBean)) throw new AssertionError("requires HotSpot allocation counter");
        ThreadMXBean m = (ThreadMXBean)bean;
        m.setThreadAllocatedMemoryEnabled(true);
        return m;
    }
    // Record the real buffer length offered by WebPolicy and validate all emitted bytes.
    static final class Source extends InputStream {
        int left,max; byte value=1;
        void reset(int n) { left=n;max=0;value=1; }
        public int read() { throw new AssertionError("unbuffered"); }
        public int read(byte[] b,int off,int len) {
            max=Math.max(max,b.length); if(left==0)return -1;
            int n=Math.min(left,len); for(int i=0;i<n;i++) b[off+i]=value++;
            left-=n;return n;
        }
    }
    static final class Sink extends OutputStream {
        int count; byte value=1;
        void reset() { count=0;value=1; }
        public void write(int n) { throw new AssertionError("unbuffered"); }
        public void write(byte[] b,int off,int n) { for(int i=0;i<n;i++) if(b[off+i]!=value++)throw new AssertionError();count+=n; }
    }
    static void buffers(boolean legacy) throws Exception {
        Source in=new Source(); Sink out=new Sink();
        for(int length:new int[]{0,1,26,68,1024,32767,32768,65536}) {
            in.reset(length);out.reset();long n=WebPolicy.copy(in,out,length,()->true);
            ok(n==length && out.count==length);ok(in.max==(legacy?32768:Math.min(32768,Math.max(1,length))));
        }
        in.reset(30);out.reset();fails(()->WebPolicy.copy(in,out,29,()->true));
        in.reset(27);out.reset();fails(()->WebPolicy.copy(in,out,29,()->true));
        in.reset(1);out.reset();ok(WebPolicy.copy(in,out,-1,()->true)==1 && in.max==32768);
        ThreadMXBean m=counter();long tid=Thread.currentThread().getId();
        long[] samples=new long[7];
        for(int j=-3;j<7;j++){
            long start=m.getThreadAllocatedBytes(tid);
            for(int i=0;i<512;i++){in.reset(68);out.reset();WebPolicy.copy(in,out,68,()->true);}
            if(j>=0)samples[j]=m.getThreadAllocatedBytes(tid)-start;
        }
        Arrays.sort(samples);System.out.println("SMALL_COPY size=68 count=512 median_thread_alloc_bytes="+samples[3]);
    }
    static List<Path> parts(Path p) throws IOException {
        try(java.util.stream.Stream<Path> paths=Files.walk(p)) {
            List<Path> result=new ArrayList<>();paths.filter(x->x.getFileName().toString().endsWith(".part")).forEach(result::add);return result;
        }
    }
    static long weight(List<Path> parts) throws IOException {long result=0;for(Path p:parts)result+=Files.size(p);return result;}
    static void crash(Path run) throws Exception {
        Path base=Files.createDirectory(run.resolve("data")), cache=Files.createDirectory(run.resolve("cache"));
        Spaces s=new Spaces(base.toFile()); Spaces.Lease lease=s.activate(s.create("synthetic"));
        store(base,cache,s,lease).save(new InputStream(){
            int sent;
            public int read(){throw new AssertionError();}
            public int read(byte[] b,int off,int n) {
                if(sent==(1<<20)) Runtime.getRuntime().halt(73); // ONLY this spawned synthetic fixture JVM
                int k=Math.min(n,(1<<20)-sent);sent+=k;return k;
            }
        },-1,()->true,new Object());
        throw new AssertionError();
    }
    static void transfer(Path where, boolean legacy) throws Exception {
        Path run=Files.createDirectory(where.resolve("crash"));
        Process proc=new ProcessBuilder(Paths.get(System.getProperty("java.home"),"bin","java").toString(),
                "-Xmx32m","-cp",System.getProperty("java.class.path"),ResourceChecks.class.getName(),"crash",run.toString()).start();
        ok(proc.waitFor(20,TimeUnit.SECONDS) && proc.exitValue()==73);
        Path base=run.resolve("data"),cache=run.resolve("cache");
        long permanent=weight(parts(base)),reclaimable=weight(parts(cache));
        ok(permanent==(legacy?(1L<<20):0) && reclaimable==(legacy?0:(1L<<20)));
        System.out.println("SYNTHETIC_CRASH permanent_partial_bytes="+permanent+" reclaimable_partial_bytes="+reclaimable+
                " total_partial_bytes="+(permanent+reclaimable)+" actual_android_reclamation=NOT_TESTED");
        Spaces s=new Spaces(base.toFile()); Spaces.Lease lease=s.active(1);
        DownloadStore st=store(base,cache,s,lease);ok(st.list().isEmpty());
        byte[] sample={1,2,3};Path dir=base.resolve("downloads-"+lease.entry.id);
        if(!legacy)ok(!Files.exists(dir));
        st.save(new ByteArrayInputStream(sample),3,()->true,new Object());
        List<DownloadStore.Item> rows=st.list();ok(rows.size()==1);
        ByteArrayOutputStream o=new ByteArrayOutputStream();st.export(rows.get(0),o,()->true);ok(Arrays.equals(sample,o.toByteArray()));
        Path old=Files.write(dir.resolve("untouched.part"),sample);
        if(!legacy){
            Path previous=parts(cache).get(0);
            for(boolean unlink:new boolean[]{true,false}){
                InputStream revoked=new InputStream(){
                    boolean first=true;
                    public int read(){throw new AssertionError();}
                    public int read(byte[] b,int a,int n)throws IOException{
                        if(first){first=false; Arrays.fill(b,a,a+3,(byte)9);return 3;}
                        for(Path p:parts(cache))if(!previous.equals(p)){
                            if(unlink)Files.delete(p);else Files.write(p,new byte[0],StandardOpenOption.TRUNCATE_EXISTING);
                        }
                        return -1;
                    }
                };
                fails(()->st.save(revoked,-1,()->true,new Object()));
                ok(st.list().size()==1 && Files.size(previous)==(1<<20) && Arrays.equals(Files.readAllBytes(old),sample));
            }
            Path missing=cache.resolve("unavailable");DownloadStore unavailable=store(base,missing,s,lease);
            fails(()->unavailable.save(new ByteArrayInputStream(sample),3,()->true,new Object()));
            ok(st.list().size()==1 && !Files.exists(missing));
            String alternate = System.getenv("OMNI_TEST_OTHER_VOLUME");
            if (alternate != null) {
                Path otherDisk = Files.createTempDirectory(Paths.get(alternate), "omnipaws-synthetic-xdev-");
                try {
                    ok(!Files.getFileStore(otherDisk).equals(Files.getFileStore(base)));
                    DownloadStore cross=store(base,otherDisk,s,lease);
                    fails(()->cross.save(new ByteArrayInputStream(sample),3,()->true,new Object()));
                    ok(parts(otherDisk).isEmpty() && st.list().size()==1 && Files.size(old)==3);
                    System.out.println("CROSS_FILESYSTEM_ATOMIC_PUBLISH=REJECTED no_copy_fallback=PASS");
                } finally { Files.delete(otherDisk); }
            } else System.out.println("CROSS_FILESYSTEM_ATOMIC_PUBLISH=NOT_TESTED");
        }
        ok(Files.exists(old));
    }
    static void registry(Path root)throws Exception{
        Spaces s=new Spaces(root.toFile());Spaces.Entry a=s.create("A"),b=s.create("B");Spaces.Lease lease=s.activate(a);
        for(int i=0;i<8;i++)ok(s.current(lease));
        ok(!s.current(new Spaces.Lease(a,"00000000000000000000000000000000")));
        Path file=root.resolve("spaces.v1");byte[] good=Files.readAllBytes(file);FileTime t=Files.getLastModifiedTime(file);
        byte[] broken=good.clone();broken[broken.length-1]^=1;Files.write(file,broken);Files.setLastModifiedTime(file,t);
        ok(!s.current(lease));fails(()->s.active(a.slot));
        Files.write(file,good);Files.setLastModifiedTime(file,t);ok(s.current(lease));
        Spaces other=new Spaces(root.toFile());Spaces.Lease next=other.activate(b,lease);
        Files.setLastModifiedTime(file,t);ok(!s.current(lease));ok(s.current(next));ok(s.active(a.slot)==null);
        other.retire(next);ok(!s.current(next));
        Spaces.Lease again=other.activate(a);ok(!s.current(lease));ok(s.current(again));
        Path saved=Files.move(file,root.resolve("saved"));ok(!s.current(again));
        Files.createSymbolicLink(file,saved);ok(!s.current(again));Files.delete(file);Files.move(saved,file);
        ok(s.current(again));
        Files.write(file,new byte[4097]);ok(!s.current(again));
    }
    public static void main(String[] args)throws Exception{
        if(args[0].equals("crash")) {crash(Paths.get(args[1]));return;}
        boolean legacy=args[0].equals("--baseline");
        if(!legacy && !args[0].equals("--final"))throw new IllegalArgumentException("mode");
        Path root=Files.createDirectory(Paths.get(args[1]));buffers(legacy);transfer(root,legacy);
        registry(Files.createDirectory(root.resolve("registry")));
        System.out.println("RESOURCE_CHECK_PASS checks="+checks+" baseline="+legacy+" phone=NOT_MEASURED");
    }
}
