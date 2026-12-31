package app.omnipaws.browser;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static app.omnipaws.browser.SiteRules.Choice.*;
import static app.omnipaws.browser.SiteRules.Kind.*;

public final class SourceChecks {
    private static int checks;
    private static final String PAGE = "https://site.invalid/home";
    private static final String ORIGIN = "https://site.invalid";
    private static final Set<SiteRules.Kind> CAMERA_ONLY = EnumSet.of(CAMERA);
    private interface Call { void run() throws Exception; }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
        checks++;
    }

    private static void rejects(Call op, Class<? extends Exception> error, String label) throws Exception {
        try { op.run(); } catch (Exception e) {
            if (!error.isInstance(e)) throw e;
            checks++;
            return;
        }
        throw new AssertionError(label);
    }

    private static Process peer(Path root, String action) throws IOException {
        return new ProcessBuilder(Paths.get(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx48m", "-cp", System.getProperty("java.class.path"), SourceChecks.class.getName(),
                root.toString(), action).inheritIO().start();
    }

    private static void spaces(Path root) throws Exception {
        Path dir = Files.createDirectory(root.resolve("spaces"));
        Spaces store = new Spaces(dir.toFile());
        check(store.list().isEmpty(), "new install");
        for (String invalid : new String[]{"", "   ", "a\u202eb", "a\nb", "1234567890123456789012345"})
            rejects(() -> store.create(invalid), IllegalArgumentException.class, "invalid label");
        Spaces.Entry a = store.create("First");
        Spaces.Entry b = store.create("Second");
        rejects(() -> store.create("FIRST"), IllegalArgumentException.class, "duplicate");
        check(!a.suffix().equals(b.suffix()) && !a.suffix().contains("First"), "opaque directories");
        check(new Spaces(dir.toFile()).list().get(0).same(a), "durable identity");
        for (int i = 1; i <= Spaces.LIMIT; i++)
            check(Spaces.processSlot("a", "a:space" + i) == i, "explicit slot");
        for (String wrong : new String[]{"a", "a:space0", "a:space01", "aa:space1", "a:space9", "a:space1x"})
            check(Spaces.processSlot("a", wrong) == 0, "unknown process");
        Spaces.Lease old = store.activate(a);
        Spaces.Lease now = store.activate(b);
        check(!store.current(old) && store.current(now), "handoff");
        store.retire(old);
        check(store.current(now), "late close cannot clear successor");
        Spaces.Lease next = store.activate(b);
        check(!store.current(now) && store.current(next), "same slot relaunch");
        rejects(() -> store.activate(new Spaces.Entry(2, a.id, a.name)), IOException.class, "forged entry");
        byte[] original = Files.readAllBytes(dir.resolve("spaces.v1"));
        Spaces failing = new Spaces(dir.toFile(), (from, to) -> { throw new IOException("injected"); });
        rejects(() -> failing.create("third"), IOException.class, "failed write");
        rejects(() -> failing.activate(a), IOException.class, "failed switch");
        check(Arrays.equals(original, Files.readAllBytes(dir.resolve("spaces.v1"))) && store.current(next),
                "atomic rollback preserves committed lease");
        byte[] corrupt = original.clone();
        corrupt[8] ^= 1;
        Files.write(dir.resolve("spaces.v1"), corrupt);
        check(!store.current(next), "corrupt registration fails closed");
        rejects(() -> store.create("other"), IOException.class, "no implicit recovery");
        Files.write(dir.resolve("spaces.v1"), original);
        check(store.current(next), "synthetic restore");
        Files.move(dir.resolve("spaces.v1"), dir.resolve("kept"));
        rejects(store::list, IOException.class, "missing registry");
        Files.createSymbolicLink(dir.resolve("spaces.v1"), dir.resolve("kept"));
        rejects(store::list, IOException.class, "registry symlink");

        Path concurrent = Files.createDirectory(root.resolve("parallel"));
        List<Process> peers = new ArrayList<>();
        for (int n = 0; n < Spaces.LIMIT; n++) peers.add(peer(concurrent, "worker" + n));
        for (Process proc : peers)
            check(proc.waitFor(20, TimeUnit.SECONDS) && proc.exitValue() == 0, "parallel writer");
        Spaces shared = new Spaces(concurrent.toFile());
        Set<String> ids = new HashSet<>(), names = new HashSet<>();
        for (Spaces.Entry entry : shared.list()) { ids.add(entry.suffix()); names.add(entry.name); }
        check(ids.size() == 8 && names.size() == 8, "all unique and retained");
        rejects(() -> shared.create("ninth"), IllegalStateException.class, "no recycling");
        System.out.println("SPACES checks=" + checks + " concurrent_processes=8");
    }

    private static void sites(Path root) throws Exception {
        int start = checks;
        Path dir = Files.createDirectory(root.resolve("site"));
        Spaces registry = new Spaces(dir.toFile());
        Spaces.Entry a = registry.create("one"), b = registry.create("two");
        Spaces.Lease lease = registry.activate(a);
        SiteRules rules = new SiteRules(dir.toFile(), a.id);
        SiteRules neighbor = new SiteRules(dir.toFile(), b.id);
        PageGate page = new PageGate(100);
        page.visible(PAGE);
        long epoch = page.stamp();
        for (String bad : new String[]{"http://site.invalid", "https://site.invalid:444",
                "https://site.invalid.evil.invalid", "https://site.invalid@evil.invalid",
                "https://else.invalid", "https://site.invalid/path", "file:///page",
                "https://site.invalid/?other", "https://site.invalid#x", "null", "data:text/html,x"})
            check(rules.ask(PAGE, bad, CAMERA_ONLY, epoch) == null, "foreign or malformed frame");
        SiteRules.Prompt first = rules.ask(PAGE, "HTTPS://SITE.INVALID:443/", CAMERA_ONLY, epoch);
        check(first != null && !first.remembered && ORIGIN.equals(first.origin), "canonical origin");
        check(!rules.decide(first, DENY, registry, lease, () -> true, () -> true), "deny once");
        check(!rules.decide(first, ONCE, registry, lease, () -> true, () -> true), "denial consumes callback");
        check(rules.list().isEmpty(), "no persistence on deny once");
        SiteRules.Prompt once = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, epoch);
        check(rules.decide(once, ONCE, registry, lease, () -> true, () -> true) && rules.list().isEmpty(), "allow once");
        check(!rules.decide(once, ONCE, registry, lease, () -> true, () -> true), "no callback replay");
        SiteRules.Prompt saved = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, epoch);
        check(!neighbor.decide(saved, REMEMBER, registry, lease, () -> true, () -> true), "wrong space");
        check(rules.decide(saved, REMEMBER, registry, lease, () -> true, () -> true), "explicit grant");
        check(!neighbor.ask(PAGE, ORIGIN, CAMERA_ONLY, epoch).remembered, "same origin other space");
        check(!rules.ask(PAGE, ORIGIN, EnumSet.of(LOCATION), epoch).remembered, "different category");
        check(!rules.ask(PAGE, ORIGIN, EnumSet.of(CAMERA, MICROPHONE), epoch).remembered, "partial coverage");
        check(!rules.ask("https://other.invalid", "https://other.invalid", CAMERA_ONLY, epoch).remembered,
                "different site");
        check(!rules.ask("https://site.invalid:444", "https://site.invalid:444", CAMERA_ONLY, epoch).remembered,
                "different port");
        Process restart = peer(dir, "restart");
        check(restart.waitFor(20, TimeUnit.SECONDS) && restart.exitValue() == 0, "restart reopens exact record");
        SiteRules.Prompt again = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, epoch);
        check(again.remembered && !rules.decide(again, ONCE, registry, lease, () -> true, () -> false), "OS permission withdrawn");
        SiteRules.Prompt background = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, epoch);
        check(!rules.decide(background, ONCE, registry, lease, () -> false, () -> true), "background");
        SiteRules.Prompt stale = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, epoch);
        page.invalidate();
        page.visible(PAGE);
        check(!rules.decide(stale, ONCE, registry, lease, () -> page.owns(stale.generation, PAGE), () -> true), "same URL reload");
        SiteRules.Prompt switched = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, page.stamp());
        Spaces.Lease other = registry.activate(b);
        rejects(() -> rules.decide(switched, REMEMBER, registry, lease, () -> true, () -> true),
                IOException.class, "switched session");
        Spaces.Lease resumed = registry.activate(a, other);
        SiteRules.Prompt block = rules.ask(PAGE, ORIGIN, EnumSet.of(MICROPHONE), page.stamp());
        check(!rules.decide(block, BLOCK, registry, resumed, () -> true, () -> false), "persistent refusal");
        check(new SiteRules(dir.toFile(), a.id).ask(PAGE, ORIGIN, EnumSet.of(MICROPHONE), page.stamp()) == null,
                "blocked after reopen");
        check(rules.list().size() == 2 && neighbor.list().isEmpty(), "scoped management");
        String camera = SiteRules.key(CAMERA, ORIGIN);
        ExecutorService worker = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 32; i++) {
                SiteRules.Prompt late = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, page.stamp());
                CountDownLatch pending = new CountDownLatch(1);
                Future<Boolean> decision = worker.submit(() -> {
                    if (!pending.await(5, TimeUnit.SECONDS)) throw new AssertionError("timeout");
                    return rules.decide(late, REMEMBER, registry, resumed, () -> true, () -> true);
                });
                new SiteRules(dir.toFile(), a.id).revoke(camera, registry, resumed, () -> true);
                pending.countDown();
                check(!decision.get(5, TimeUnit.SECONDS) && !rules.list().containsKey(camera), "revoke wins");
            }
            SiteRules.Prompt shared = rules.ask(PAGE, ORIGIN, CAMERA_ONLY, page.stamp());
            Callable<Boolean> duplicate = () -> rules.decide(shared, ONCE, registry, resumed, () -> true, () -> true);
            Future<Boolean> f = worker.submit(duplicate), g = worker.submit(duplicate);
            check(f.get() ^ g.get(), "exactly one callback");
        } finally { worker.shutdownNow(); }
        check(rules.list().size() == 1 && neighbor.list().isEmpty(), "unrelated record retained");
        rules.revoke(SiteRules.key(MICROPHONE, ORIGIN), registry, resumed, () -> true);
        check(rules.ask(PAGE, ORIGIN, EnumSet.of(MICROPHONE), page.stamp()) != null, "revocation restores ask");
        Files.write(dir.resolve("permissions-" + a.id), new byte[]{1});
        rejects(rules::list, IOException.class, "corrupt permission storage");
        System.out.println("SITE_PERMISSIONS checks=" + (checks - start) + " revocation_rounds=32 restart_process=1");
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) throw new IOException("fixture latch timeout");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    private static void peerOk(Path root, String action) throws Exception {
        Process process = peer(root, action);
        if (!process.waitFor(20, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("peer timed out: " + action);
        }
        check(process.exitValue() == 0, "peer completed: " + action);
    }

    // A real child process switches the durable lease while A has a fully written
    // temporary permissions file. The test seam never runs with the lease held.
    private static void stalePublication(Path dir, Spaces registry, Spaces.Entry a,
                                         SiteRules.Choice choice, ExecutorService worker) throws Exception {
        Spaces.Lease first = registry.active(a.slot);
        Path file = dir.resolve("permissions-" + a.id);
        byte[] before = Files.readAllBytes(file);
        CountDownLatch staged = new CountDownLatch(1), release = new CountDownLatch(1);
        SiteRules delayed = new SiteRules(dir.toFile(), a.id, () -> {
            staged.countDown();
            await(release);
        });
        SiteRules.Prompt request = choice == null ? null : delayed.ask(PAGE, ORIGIN, CAMERA_ONLY, 1);
        if (choice != null) check(request != null, "fixture has valid prompt");
        Future<Boolean> rejected = worker.submit(() -> {
            try {
                if (choice == null)
                    delayed.revoke(SiteRules.key(CAMERA, ORIGIN), registry, first, () -> true);
                else delayed.decide(request, choice, registry, first, () -> true, () -> true);
                return false; // The expired lease must fail at the publish guard.
            } catch (IOException expired) {
                if (!"expired lease".equals(expired.getMessage())) throw expired;
                return true;
            }
        });
        try {
            await(staged);
            peerOk(dir, "switch-second");
            check(!registry.current(first) && registry.active(2) != null, "switch precedes publication");
        } finally { release.countDown(); }
        check(rejected.get(20, TimeUnit.SECONDS), "expired lease rejected at publication");
        check(Arrays.equals(before, Files.readAllBytes(file)), "old record unchanged after stale staged write");
        registry.activate(a, registry.active(2));
    }

    private static void siteTransactions(Path root) throws Exception {
        int start = checks;
        Path dir = Files.createDirectory(root.resolve("site-transactions"));
        Spaces registry = new Spaces(dir.toFile());
        Spaces.Entry a = registry.create("one"), b = registry.create("two");
        Spaces.Lease initial = registry.activate(a);
        SiteRules rules = new SiteRules(dir.toFile(), a.id);
        check(rules.decide(rules.ask(PAGE, ORIGIN, EnumSet.of(MICROPHONE), 1),
                REMEMBER, registry, initial, () -> true, () -> true), "seed unrelated permission");
        Path file = dir.resolve("permissions-" + a.id);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            stalePublication(dir, registry, a, REMEMBER, worker);
            stalePublication(dir, registry, a, BLOCK, worker);
            check(!rules.list().containsKey(SiteRules.key(CAMERA, ORIGIN)), "no stale grant or block");

            Spaces.Lease active = registry.active(a.slot);
            check(rules.decide(rules.ask(PAGE, ORIGIN, CAMERA_ONLY, 1), REMEMBER,
                    registry, active, () -> true, () -> true), "commit while A owns lease");
            byte[] committed = Files.readAllBytes(file);
            peerOk(dir, "switch-second");
            check(Arrays.equals(committed, Files.readAllBytes(file)), "earlier valid commit survives switch");
            registry.activate(a, registry.active(2));
            stalePublication(dir, registry, a, null, worker);
            check(rules.list().containsKey(SiteRules.key(CAMERA, ORIGIN)), "stale revoke preserves record");

            Spaces.Lease now = registry.active(a.slot);
            CountDownLatch staged = new CountDownLatch(1), release = new CountDownLatch(1);
            SiteRules pending = new SiteRules(dir.toFile(), a.id, () -> {
                staged.countDown();
                await(release);
            });
            SiteRules.Prompt prompt = pending.ask(PAGE, ORIGIN, CAMERA_ONLY, 1);
            Future<Boolean> decision = worker.submit(() -> pending.decide(prompt, REMEMBER,
                    registry, now, () -> true, () -> true));
            byte[] revoked;
            try {
                await(staged);
                // Separate JVM: a same-space revocation wins before A publishes
                // even though its original SiteRules monitor is process-local.
                peerOk(dir, "revoke-camera");
                revoked = Files.readAllBytes(file);
            } finally { release.countDown(); }
            check(!decision.get(20, TimeUnit.SECONDS), "new revision rejects staged grant");
            check(Arrays.equals(revoked, Files.readAllBytes(file)) &&
                    !rules.list().containsKey(SiteRules.key(CAMERA, ORIGIN)), "revocation not overwritten");

            AtomicBoolean visible = new AtomicBoolean(true);
            SiteRules hidden = new SiteRules(dir.toFile(), a.id, () -> visible.set(false));
            check(!hidden.decide(hidden.ask(PAGE, ORIGIN, CAMERA_ONLY, 1),
                    REMEMBER, registry, now, visible::get, () -> true), "navigation during staging");
            check(Arrays.equals(revoked, Files.readAllBytes(file)), "navigation keeps prior bytes");

            AtomicBoolean granted = new AtomicBoolean(true);
            SiteRules withdrawn = new SiteRules(dir.toFile(), a.id, () -> granted.set(false));
            check(!withdrawn.decide(withdrawn.ask(PAGE, ORIGIN, CAMERA_ONLY, 1),
                    REMEMBER, registry, now, () -> true, granted::get), "OS permission withdrawn during staging");
            check(Arrays.equals(revoked, Files.readAllBytes(file)), "OS withdrawal keeps prior bytes");

            SiteRules failing = new SiteRules(dir.toFile(), a.id, () -> { throw new IOException("injected"); });
            rejects(() -> failing.decide(failing.ask(PAGE, ORIGIN, CAMERA_ONLY, 1),
                    REMEMBER, registry, now, () -> true, () -> true), IOException.class, "failure after staging");
            check(Arrays.equals(revoked, Files.readAllBytes(file)), "failure keeps prior bytes");
            check(!Files.exists(dir.resolve("permissions-" + b.id)), "neighbor has no permission record");
            try (java.util.stream.Stream<Path> paths = Files.list(dir)) {
                check(paths.noneMatch(p -> p.getFileName().toString().endsWith(".new")), "staged files removed");
            }
        } finally { worker.shutdownNow(); }
        System.out.println("SITE_LEASE_TRANSACTIONS checks=" + (checks - start) + " peers=REAL_JVM");
    }

    private static void documents() throws Exception {
        int start = checks;
        for (String bad : new String[]{"", "http://site.invalid", "javascript:alert(0)", "file:///tmp/x",
                "content://provider/root", "https://site.invalid@wrong.invalid/", "https://x.invalid:65536",
                "https://a.invalid\\@b.invalid", "https://a.invalid/\n", "https://a.invalid/\u202e"})
            check(WebPolicy.origin(bad) == null, "blocked URL");
        check("https://site.invalid/a%2Fb".equals(WebPolicy.address("SITE.INVALID:443/a%2Fb")), "normalize host");
        check(WebPolicy.sameOrigin(PAGE, ORIGIN + ":443/a") && !WebPolicy.sameOrigin(PAGE, ORIGIN + ":444/a"),
                "same origin downloads");
        PageGate gate = new PageGate(100);
        check(gate.reserve(gate.stamp(), PAGE) == 0, "no file before commit");
        gate.visible(PAGE);
        long gen = gate.stamp();
        int code = gate.reserve(gen, PAGE);
        check(code != 0 && gate.reserve(gen, PAGE) == 0, "one chooser");
        check(!gate.take(code + 1, gen, PAGE) && gate.take(code, gen, PAGE) &&
                !gate.take(code, gen, PAGE), "reject stale and replay");
        int previous = gate.reserve(gen, PAGE);
        check(gate.history(ORIGIN + "/second") && !gate.take(previous, gen, PAGE), "pushState rejects old callback");
        check(gate.owns(gate.stamp(), ORIGIN + "/second"), "same origin can continue after pushState");
        check(gate.history("https://other.invalid") && !gate.owns(gate.stamp(), "https://other.invalid"),
                "foreign history needs real page commit");
        gate.visible(PAGE);
        gen = gate.stamp();
        int stale = gate.reserve(gen, PAGE);
        gate.invalidate();
        gate.visible(PAGE);
        check(!gate.take(stale, gen, PAGE), "navigation invalidation");
        PageGate restored = new PageGate(gate.sequence());
        restored.visible(PAGE);
        check(restored.reserve(restored.stamp(), PAGE) != stale, "no code reuse on recreation");
        gate.close();
        gate.visible(PAGE);
        check(!gate.owns(gate.stamp(), PAGE), "closed document");
        byte[] in = new byte[80001];
        new Random(1).nextBytes(in);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        check(WebPolicy.copy(new ByteArrayInputStream(in), out, in.length, () -> true) == in.length &&
                Arrays.equals(out.toByteArray(), in), "byte equality");
        rejects(() -> WebPolicy.copy(new ByteArrayInputStream(in), out, in.length + 1, () -> true),
                IOException.class, "truncation");
        rejects(() -> WebPolicy.copy(new ByteArrayInputStream(in), out, WebPolicy.MAX_BYTES + 1, () -> true),
                IOException.class, "too large");
        AtomicBoolean owner = new AtomicBoolean(true);
        ByteArrayInputStream late = new ByteArrayInputStream(in) {
            @Override public int read(byte[] b, int o, int n) {
                owner.set(false);
                return super.read(b, o, n);
            }
        };
        out.reset();
        rejects(() -> WebPolicy.copy(late, out, -1, owner::get), CancellationException.class, "late read");
        check(out.size() == 0, "no stale writes");
        // Unknown provider sizes must also be bounded without a file-sized allocation.
        class Generated extends InputStream {
            int left = WebPolicy.MAX_BYTES;
            int largest;
            public int read() { throw new AssertionError("unbuffered"); }
            public int read(byte[] bytes, int at, int n) {
                largest = Math.max(largest, n);
                if (left == 0) return -1;
                int used = Math.min(n, left);
                left -= used;
                return used;
            }
        }
        Generated exact = new Generated(), excess = new Generated();
        excess.left++;
        OutputStream sink = new OutputStream() {
            public void write(int value) { throw new AssertionError("unbuffered"); }
            public void write(byte[] data, int at, int n) {}
        };
        check(WebPolicy.copy(exact, sink, -1, () -> true) == WebPolicy.MAX_BYTES, "exact boundary");
        check(exact.largest <= 32768, "bounded buffer");
        rejects(() -> WebPolicy.copy(excess, sink, -1, () -> true), IOException.class, "unknown-size excess");
        System.out.println("NAVIGATION_FILES checks=" + (checks - start));
    }

    private static void tools() throws Exception {
        int start = checks;
        ZoneId ny = ZoneId.of("America/New_York"), utc = ZoneId.of("UTC");
        ZoneId original = ZoneId.systemDefault();
        String overlap = LocalTools.convert("2026-11-01 01:30", ny, utc);
        check(overlap.contains("05:30") && overlap.contains("06:30"), "fall back");
        rejects(() -> LocalTools.convert("2026-03-08 02:30", ny, utc), DateTimeException.class, "spring gap");
        rejects(() -> LocalTools.convert("2026-02-29 09:00", ny, utc), DateTimeException.class, "invalid date");
        check(LocalTools.convert("2026-12-31 20:00", utc, ZoneId.of("Asia/Shanghai")).contains("2027-01-01 04:00"),
                "cross year");
        check(original.equals(ZoneId.systemDefault()), "system clock unchanged");
        Object priorDialog = new Object(), nextDialog = new Object();
        check(LocalTools.currentDialog(priorDialog, priorDialog, true, true), "owned clock dialog");
        check(!LocalTools.currentDialog(nextDialog, priorDialog, true, true), "obsolete dialog identity");
        check(!LocalTools.currentDialog(priorDialog, priorDialog, false, true), "dismissed clock dialog");
        check(!LocalTools.currentDialog(priorDialog, priorDialog, true, false), "background clock dialog");
        check(!LocalTools.currentDialog(null, priorDialog, true, true), "closed clock slot");
        check(!LocalTools.currentDialog(null, null, true, true), "no dialog");
        check("登录".equals(LocalTools.lookup("Sign in", true)), "English");
        check("Download".equals(LocalTools.lookup("下载", false)), "Chinese");
        check(LocalTools.lookup("unknown synthetic phrase", true) == null, "no invented translation");
        System.out.println("LOCAL_TOOLS checks=" + (checks - start));
    }

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        if (args.length == 2) {
            Spaces s = new Spaces(root.toFile());
            if ("restart".equals(args[1])) {
                SiteRules r = new SiteRules(root.toFile(), s.list().get(0).id);
                SiteRules.Prompt p = r.ask(PAGE, ORIGIN, CAMERA_ONLY, 1);
                if (!p.remembered || r.decide(p, DENY, s, s.active(1), () -> true, () -> true))
                    throw new AssertionError();
            } else if ("switch-second".equals(args[1])) {
                Spaces.Lease first = s.active(1);
                if (first == null || s.list().size() != 2) throw new AssertionError("bad switch fixture");
                s.activate(s.list().get(1), first);
            } else if ("revoke-camera".equals(args[1])) {
                Spaces.Lease first = s.active(1);
                if (first == null) throw new AssertionError("bad revoke fixture");
                SiteRules r = new SiteRules(root.toFile(), first.entry.id);
                r.revoke(SiteRules.key(CAMERA, ORIGIN), s, first, () -> true);
            } else s.create(args[1]);
            return;
        }
        spaces(root);
        sites(root);
        siteTransactions(root);
        documents();
        tools();
        System.out.println("SOURCE_JVM_PASS checks=" + checks + " network=NONE android=NOT_TESTED");
    }
}
