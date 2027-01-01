package app.omnipaws.browser;

import java.nio.file.*;
import java.io.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

public final class LedgerChecks {
    private static int checks;
    private static final long NOW = Instant.parse("2026-01-01T00:30:00Z").toEpochMilli();
    private static void check(boolean pass, String why) {
        if (!pass) throw new AssertionError(why);
        checks++;
    }
    interface Action { void run() throws Exception; }
    private static void deny(Action action) throws Exception {
        try { action.run(); throw new AssertionError("invalid action accepted"); }
        catch (IllegalArgumentException | IllegalStateException | IOException expected) { checks++; }
    }
    private static Ledger.Quota q(String service, String left, long at) {
        return new Ledger.Quota("glm", service, "3.0000", left, "次", "等待恢复", "UTC", NOW, at);
    }
    private static Ledger book(Spaces db, int slot) throws Exception {
        return Ledger.read(db.cards().get(slot-1));
    }
    private static void clocks() throws Exception {
        for (int h : new int[]{1,3,5,12,24,72})
            check(Ledger.refreshTime("" + h, "UTC", NOW) == NOW + h*3600000L, "relative");
        check(Ledger.refreshTime("", "UTC", NOW) == 0, "manual");
        check(Ledger.refreshTime("2025-12-31 18:30", "America/Los_Angeles", NOW) == NOW + 7200000L, "previous year");
        check(Ledger.refreshTime("2026-01-02 00:30", "Asia/Shanghai", NOW) == NOW + 16*3600000L, "next day");
        check(LocalTools.convert("2026-01-01 00:30", ZoneOffset.UTC, ZoneId.of("America/Los_Angeles"))
                .contains("2025-12-31 16:30"), "clock previous year");
        check(LocalTools.convert("2026-11-01 01:30",ZoneId.of("America/New_York"),ZoneOffset.UTC)
                .split("\n").length == 2, "shows both offsets");
        for (String raw : new String[]{"0","73","999","-1","2026-03-08 02:15","2026-11-01 01:15",
                "2026-02-29 10:00","2026-12-32 12:33","2026-05-01 25:00"})
            deny(() -> Ledger.refreshTime(raw, "America/New_York", NOW));
        long before = Instant.parse("2026-03-08T06:30:00Z").toEpochMilli();
        Ledger.Quota dst = new Ledger.Quota("glm","test","0","1","次","","America/New_York",
                before, Ledger.refreshTime("1", "America/New_York", before));
        check(dst.summary(before).contains("01:30 -05:00") && dst.summary(before).contains("03:30 -04:00"),"DST jump");
        deny(() -> q("old","1",NOW));
        deny(() -> q("future","1",NOW+72*3600000L+1));
        deny(() -> new Ledger.Quota("glm","test","0","1","次","","fake/id",NOW,0));
    }
    private static void states() throws Exception {
        check(q("A","1.0200",0).left.equals("1.02"),"normalized");
        check(q("A","0.0000",0).state(NOW)==Ledger.State.EMPTY,"zero");
        check(q("A","",0).state(NOW)==Ledger.State.UNKNOWN,"unknown");
        check(q("A","2",NOW+1).state(NOW)==Ledger.State.AVAILABLE,"available");
        check(q("A","2",NOW+1).state(NOW+1)==Ledger.State.EXPIRED,"refresh boundary");
        check(q("A","0",NOW+1).state(NOW+2)==Ledger.State.EXPIRED,"no inferred refill");
        check(q("A","2",0).state(NOW-1)==Ledger.State.UNKNOWN,"time moved back");
        for (String n : new String[]{"-0","-1","1e2","NaN","1,000","1234567890","1.00001","1\n2","1\u202e2"})
            deny(() -> q("A",n,0));
        for (String n : new String[]{""," ","a\u202eb","a\u0001b","a\ud800b","abcdefghijklmnopqrstuvwxy"})
            deny(() -> q(n,"1",0));
    }
    private static int peer(String[] args) throws Exception {
        Spaces db = new Spaces(new File(args[1]));
        Spaces.Card old = db.cards().get(0);
        if (args[0].equals("read")) {
            if (!old.hidden || db.categories().size()!=1 || db.list().size()!=2) return 8;
            try { db.activate(old.entry); return 9; } catch (IOException expected) { return 0; }
        }
        if (!old.revision.equals(args[2])) return 7;
        try { Ledger.read(old).profile(args[3],"").commit(db); return 0; }
        catch (IOException stale) { return 7; }
    }
    private static Process fork(String... operation) throws Exception {
        List<String> args = new ArrayList<>(Arrays.asList(System.getProperty("java.home")+"/bin/java",
                "-Xmx24m","-cp",System.getProperty("java.class.path"),LedgerChecks.class.getName()));
        args.addAll(Arrays.asList(operation));
        return new ProcessBuilder(args).inheritIO().start();
    }
    private static void registry(Path root) throws Exception {
        Spaces db = new Spaces(root.toFile());
        Spaces.Entry a = db.create("A","glm"), b = db.create("B","glm");
        Path main = root.resolve("spaces.v1");
        byte[] registry = Files.readAllBytes(main);
        Ledger before = book(db,1);
        Ledger after = before.profile("alpha,工作","本地测试")
                .edit(null,q("uno","0",0)).edit(null,q("two","1",0))
                .edit(null,q("three","",0)).edit(null,q("four","12",NOW+1));
        after.commit(db);
        deny(() -> before.profile("stale","").commit(db));
        Ledger one = book(db,1);
        check(one.tags.equals("alpha,工作") && one.rows().size()==4 && one.note.equals("本地测试"),"persist");
        check(book(db,2).rows().isEmpty(),"other space empty");
        deny(() -> one.profile("x,y,x",""));
        deny(() -> one.profile("x,y,z,w,v",""));
        deny(() -> one.profile("12345678901234567",""));
        deny(() -> one.profile("x","a".repeat(141)));
        deny(() -> one.edit(null,q("UnO","2",0)));
        deny(() -> one.edit(null,new Ledger.Quota("grok","same","1","","次","","UTC",NOW,0)));
        book(db,2).edit(null, q("uno","9999",0)).commit(db);
        Ledger two = book(db,2);
        deny(() -> two.edit(one.rows().get(0),null));
        List<Ledger> all = Arrays.asList(one,two);
        List<Ledger.Row> rows = Ledger.ordered(all,true,NOW+1);
        check(rows.size()==5 && rows.get(0).quota.service.equals("two") && rows.get(1).book==two &&
              rows.get(2).quota.state(NOW+1)==Ledger.State.UNKNOWN &&
              rows.get(3).quota.state(NOW+1)==Ledger.State.EXPIRED &&
              rows.get(4).quota.state(NOW+1)==Ledger.State.EMPTY,"stable partition, no numeric comparison");
        check(Ledger.ordered(all,false,NOW).get(0).quota.service.equals("uno"),"natural order");
        one.edit(one.rows().get(0),q("uno","4",0)).commit(db);
        check(book(db,1).rows().get(0).left.equals("4") && book(db,2).rows().get(0).left.equals("9999"),"latest only");
        Ledger original = book(db,1);
        db.categorize(a,"glm","claude");
        check(book(db,1).rows().isEmpty(),"reclassification does not transfer balances");
        deny(() -> original.profile("x","").commit(db));
        db.categorize(a,"claude","glm");
        check(book(db,1).rows().size()==4,"group recovery");
        Ledger current = book(db,1);
        current.edit(current.rows().get(2),null).commit(db);
        check(book(db,1).rows().size()==3 && book(db,1).tags.equals("alpha,工作"),"explicit clear one");
        check(Arrays.equals(registry,Files.readAllBytes(main)),"v1 unchanged");
        Spaces.Lease active = db.activate(a);
        Spaces.Card visible = db.cards().get(0);
        deny(() -> db.archive(visible,true));
        check(db.current(active),"active untouched");
        db.retire(active);
        Path record = root.resolve("card-v1-"+a.id);
        byte[] durable = Files.readAllBytes(record);
        Spaces broken = new Spaces(root.toFile(), (from,to) -> { throw new IOException("fault"); });
        deny(() -> broken.archive(visible,true));
        deny(() -> book(broken,1).profile("failed","").commit(broken));
        check(Arrays.equals(durable, Files.readAllBytes(record)), "rollback");
        db.archive(visible,true);
        check(fork("read",root.toString()).waitFor()==0,"restart archive");
        check(db.list().get(0).same(a) && db.list().get(1).same(b) && PlatformGroup.displays(db).get(0).entry.same(b),"no renumber");
        deny(() -> db.activate(a));
        deny(() -> book(db,1));
        deny(() -> db.rename(a,"other"));
        deny(() -> db.categorize(a,"glm","grok"));
        deny(() -> db.archive(visible,true));
        deny(() -> db.create("A"));
        check(!db.current(active) && Arrays.equals(registry,Files.readAllBytes(main)),"no revival");
        Spaces.Entry c = db.create("C");
        check(c.slot==3 && !c.suffix().equals(a.suffix()),"no reuse");
        Spaces.Card hidden = db.cards().get(0);
        db.archive(hidden,false);
        deny(() -> db.archive(hidden,false));
        deny(() -> db.archive(visible,true));
        check(book(db,1).rows().size()==3 && db.list().get(0).suffix().equals(a.suffix()),"restore");
        String rev = db.cards().get(0).revision;
        Process x = fork("write",root.toString(),rev,"X"), y = fork("write",root.toString(),rev,"Y");
        int first = x.waitFor(), second = y.waitFor();
        check((first==0&&second==7)||(first==7&&second==0),"one writer");
        byte[] bytes = Files.readAllBytes(record);
        Files.write(root.resolve("card-v1-"+b.id),bytes);
        check(db.cards().get(1).damaged() && db.categories().size()==2 &&
                db.categories().keySet().stream().noneMatch(b::same),"isolate a foreign card");
        deny(() -> db.activate(b));
        bytes[bytes.length-1] ^= 1;
        Files.write(record,bytes);
        deny(() -> db.activate(a));
        check(db.cards().get(0).damaged() && db.categories().size()==1 &&
                db.categories().keySet().iterator().next().same(c),"isolate damaged sidecars");
        deny(() -> db.archive(db.cards().get(0),false));
        check(db.list().size()==3,"slot table still readable");
    }
    private static List<Integer> lobby(List<PlatformGroup.Display> snapshot, PlatformGroup group, String query, long now) {
        List<PlatformGroup.Display> found = new ArrayList<>();
        for (PlatformGroup.Display row : snapshot) if (row.group == group && PlatformGroup.matches(group,row.entry,query))
            found.add(row);
        Ledger.prioritizeLobbyGroup(found,now);
        List<Integer> slots = new ArrayList<>();
        for (PlatformGroup.Display row : found) slots.add(row.entry.slot);
        return slots;
    }
    private static void lobbyChecks(Path root) throws Exception {
        Spaces db = new Spaces(root.toFile());
        Spaces.Entry a=db.create("one","glm"), b=db.create("two","glm"), c=db.create("three","glm");
        db.create("four","glm"); db.create("five","chatgpt"); db.create("six","glm");
        book(db,1).edit(null,q("standard","0",0)).commit(db);
        book(db,2).edit(null,q("standard","0",0)).edit(null,q("extra","0.001",NOW+60000)).commit(db);
        book(db,3).edit(null,q("standard","90000",0)).commit(db);
        book(db,5).edit(null,new Ledger.Quota("chatgpt","plan","","3","hours","","UTC",NOW,0)).commit(db);
        db.archive(db.cards().get(5),true);
        byte[] before = Files.readAllBytes(root.resolve("spaces.v1"));
        List<PlatformGroup.Display> original = Ledger.lobbySnapshot(db.cards());
        check(lobby(original,PlatformGroup.GLM,"",NOW).equals(Arrays.asList(2,3,1,4)),"actual lobby retains same-tier order");
        check(lobby(original,PlatformGroup.GLM,"",NOW+60000).equals(Arrays.asList(3,1,2,4)),"expiry checked at render");
        check(lobby(original,PlatformGroup.GLM,"",NOW-1).equals(Arrays.asList(1,2,3,4)),"future stamp not available");
        check(lobby(original,PlatformGroup.GLM,"账号2",NOW).equals(Arrays.asList(2)),"search still selects own entry");
        check(lobby(original,PlatformGroup.CHATGPT,"",NOW).equals(Arrays.asList(5)),"one group only");
        check(original.size()==5 && db.list().size()==6 && db.active(a.slot)==null,"no hidden or automatic launch");
        db.categorize(b,"glm","chatgpt");
        List<PlatformGroup.Display> changed = Ledger.lobbySnapshot(db.cards());
        check(lobby(changed,PlatformGroup.CHATGPT,"",NOW).equals(Arrays.asList(5,2)),"no quota across categories");
        db.categorize(b,"chatgpt","glm");
        db.saveCard(db.cards().get(2),new byte[]{1,2,3});
        List<PlatformGroup.Display> damaged=Ledger.lobbySnapshot(db.cards());
        check(lobby(damaged,PlatformGroup.GLM,"",NOW).equals(Arrays.asList(2,1,3,4)),"bad optional ledger not marked available");
        check(Arrays.equals(before,Files.readAllBytes(root.resolve("spaces.v1"))) && db.list().get(2).suffix().equals(c.suffix()),
                "presentation never writes identity or slot table");
    }
    private static void race(Path root) throws Exception {
        Spaces db = new Spaces(root.toFile());
        Spaces.Entry e = db.create("A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i=0; i<32; i++) {
                Spaces.Card c = db.cards().get(0);
                CountDownLatch start = new CountDownLatch(1);
                Future<Boolean> archive = pool.submit(() -> {
                    start.await();
                    try { db.archive(c,true); return true; } catch (IOException stale) { return false; }
                });
                Future<Spaces.Lease> activate = pool.submit(() -> {
                    start.await();
                    try { return new Spaces(root.toFile()).activate(e); }
                    catch (IOException stale) { return null; }
                });
                start.countDown();
                boolean hidden = archive.get(10, TimeUnit.SECONDS);
                Spaces.Lease lease = activate.get(10, TimeUnit.SECONDS);
                check(hidden == (lease == null) && db.cards().get(0).hidden == hidden &&
                        (hidden ? db.active(1)==null : db.current(lease)), "archive/activation atomic");
                if (hidden) db.archive(db.cards().get(0),false);
                else db.retire(lease);
            }
        } finally { pool.shutdownNow(); }
        for (int n=2;n<=8;n++) db.create("space"+n);
        db.archive(db.cards().get(0),true);
        deny(() -> db.create("ninth"));
        check(db.categories().size()==7 && db.list().size()==8,"archived still reserved");
    }
    public static void main(String[] args) throws Exception {
        if (args.length > 1) { System.exit(peer(args)); return; }
        clocks();
        states();
        Path root = Paths.get(args[0]);
        registry(Files.createDirectory(root.resolve("cards")));
        race(Files.createDirectory(root.resolve("race")));
        lobbyChecks(Files.createDirectory(root.resolve("lobby")));
        System.out.println("LEDGER_JVM_PASS checks="+checks+" restart_process=1 writers=2 archive_races=32 device=NOT_TESTED");
    }
}
