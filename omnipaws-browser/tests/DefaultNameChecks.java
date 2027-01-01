package app.omnipaws.browser;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class DefaultNameChecks {
    private static int checks;
    interface Op { void run() throws Exception; }
    private static void ok(boolean good, String what) {
        checks++; if (!good) throw new AssertionError(what);
    }
    private static void reject(Op op, Class<? extends Exception> type) throws Exception {
        try { op.run(); }
        catch (Exception ex) { ok(type.isInstance(ex), "expected "+type+", got "+ex); return; }
        throw new AssertionError("not rejected");
    }
    private static String group(Spaces s, Spaces.Entry requested) throws IOException {
        for (Map.Entry<Spaces.Entry,String> e : s.categories().entrySet())
            if (e.getKey().same(requested)) return e.getValue();
        return null;
    }
    private static Process peer(Path root, String action) throws IOException {
        return new ProcessBuilder(System.getProperty("java.home")+File.separator+"bin"+File.separator+"java",
            "-Xmx24m", "-cp", System.getProperty("java.class.path"), DefaultNameChecks.class.getName(),
            root.toString(), action).redirectErrorStream(true).start();
    }
    private static int exit(Process p) throws Exception {
        if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("peer timeout"); }
        return p.exitValue();
    }
    public static void main(String[] args) throws Exception {
        Path root=Paths.get(args[0]);
        if (args.length>1) {
            Spaces other=new Spaces(root.toFile());
            try {
                if ("default".equals(args[1])) other.createDefault("grok");
                else other.create("账号1", "grok");
            } catch (IllegalArgumentException duplicate) { System.exit(7); }
            return;
        }
        Files.createDirectories(root);
        Path first=Files.createDirectory(root.resolve("first"));
        Spaces s=new Spaces(first.toFile());
        Spaces.Entry one=s.createDefault("grok"), two=s.createDefault("grok"), three=s.createDefault("claude");
        ok(one.name.equals("账号1") && two.name.equals("账号2") && three.name.equals("账号3"),"global defaults under original invariant");
        ok("grok".equals(group(s,one)) && "claude".equals(group(s,three)),"group independent");
        Spaces.Lease lease=s.activate(one);
        Spaces.Entry renamed=s.rename(one,"个人使用");
        ok(renamed.same(one)&&renamed.suffix().equals(one.suffix())&&s.current(lease),"rename preserves identity and active ticket");
        ok(s.list().get(1).name.equals("账号2"),"other names untouched");
        Spaces.Entry four=s.createDefault("grok");
        ok(four.slot==4&&four.name.equals("账号4"),"no recycled ordinal after rename");
        ok(new Spaces(first.toFile()).list().get(0).name.equals("个人使用"),"restart preserves manual alias");
        byte[] old=Files.readAllBytes(first.resolve("spaces.v1"));
        reject(()->s.create(" ", "grok"),IllegalArgumentException.class);
        reject(()->s.create("账号2","claude"),IllegalArgumentException.class);
        reject(()->s.createDefault("bad"),IllegalArgumentException.class);
        ok(Arrays.equals(old,Files.readAllBytes(first.resolve("spaces.v1"))),"failed creations unchanged");
        Spaces faulty=new Spaces(first.toFile(),(from,to)->{throw new IOException("synthetic");});
        reject(()->faulty.createDefault("grok"),IOException.class);
        ok(Arrays.equals(old,Files.readAllBytes(first.resolve("spaces.v1")))&&s.current(lease),"failed commit restored");
        Path collision=Files.createDirectory(root.resolve("collision"));
        Spaces c=new Spaces(collision.toFile());
        Spaces.Entry existing=c.create("账号2","grok");c.archive(c.cards().get(0),true);
        Spaces.Entry second=c.createDefault("grok");
        ok(second.slot==2&&second.name.equals("账号3"),"archived custom occupies proposed alias");
        ok(c.cards().get(0).hidden&&c.list().get(0).same(existing)&&c.list().get(0).name.equals("账号2"),"archived identity untouched");
        byte[] before=Files.readAllBytes(collision.resolve("spaces.v1"));
        c.archive(c.cards().get(0),false);
        ok(!c.cards().get(0).hidden&&Arrays.equals(before,Files.readAllBytes(collision.resolve("spaces.v1"))),"restoring does not rename");
        Spaces.Entry next=c.createDefault("claude");
        ok(next.slot==3&&next.name.equals("账号4"),"collision still safe across groups");
        Path peers=Files.createDirectory(root.resolve("peers"));
        List<Process> processes=new ArrayList<>();
        for (int i=0;i<Spaces.LIMIT;i++) processes.add(peer(peers,"default"));
        for (Process p:processes) ok(exit(p)==0,"parallel same-platform create");
        Spaces p=new Spaces(peers.toFile()); Set<String> ids=new HashSet<>(),suffixes=new HashSet<>(),names=new HashSet<>();
        ok(p.list().size()==Spaces.LIMIT,"bounded capacity");
        for (Spaces.Entry e:p.list()) {
            ok(e.name.equals("账号"+e.slot)&&names.add(e.name),"each name allocated atomically");
            ok(ids.add(e.id)&&suffixes.add(e.suffix())&&"grok".equals(group(p,e)),"unique IDs, suffix, category");
        }
        byte[] full=Files.readAllBytes(peers.resolve("spaces.v1"));
        reject(()->p.createDefault("grok"),IllegalStateException.class);
        ok(Arrays.equals(full,Files.readAllBytes(peers.resolve("spaces.v1"))),"full rejected unchanged");
        Path race=Files.createDirectory(root.resolve("mixed-race"));
        Process putDefault=peer(race,"default"), putCustom=peer(race,"custom");
        int d=exit(putDefault),m=exit(putCustom);
        Spaces r=new Spaces(race.toFile());
        ok(d==0&&(m==0||m==7),"mixed manual/default competition");
        ok(r.list().size()==(m==0?2:1),"mixed race cardinality");
        boolean matches=true;
        for(Spaces.Entry e:r.list()) matches &= e.name.equals("账号"+e.slot);
        ok(matches,"mixed race no duplicate");
        System.out.println("DEFAULT_NAME_PASS checks="+checks+" child_processes=10 archive=REVERSIBLE registry_format=UNCHANGED");
    }
}
