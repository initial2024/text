package app.omnipaws.browser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Pure synthetic registry/ownership tests; no androidx, Android or Gecko object is loaded. */
public final class GeckoProbeChecks {
    private static final String FIRST = GeckoProbeOwnership.FIXTURE_ORIGIN + "/one";
    private static final String SECOND = GeckoProbeOwnership.FIXTURE_ORIGIN + "/two";
    private static int checks;

    private interface Call { void run() throws Exception; }

    private static void check(boolean value, String what) {
        if (!value) throw new AssertionError(what);
        checks++;
    }

    private static void rejected(Call op, String what) throws Exception {
        try { op.run(); }
        catch (IOException expected) { checks++; return; }
        throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createDirectory(Paths.get(args[0]).resolve("gecko-ownership"));
        Spaces registry = new Spaces(folder.toFile());
        Spaces.Entry a = registry.create("synthetic A"), b = registry.create("synthetic B");
        GeckoProbeOwnership guard = new GeckoProbeOwnership(registry);
        Spaces.Lease a1 = registry.activate(a);
        rejected(() -> guard.begin(null), "null lease");
        rejected(() -> guard.begin(new Spaces.Lease(b, a1.ticket)), "not active");
        rejected(() -> guard.begin(new Spaces.Lease(a, "bad")), "bad launch ticket");
        rejected(() -> guard.begin(new Spaces.Lease(new Spaces.Entry(a.slot, "bad", a.name), a1.ticket)),
                "bad context id");
        String wrongTicket = (a1.ticket.charAt(0) == '0' ? '1' : '0') + a1.ticket.substring(1);
        Spaces.Lease fake = new Spaces.Lease(a, wrongTicket);
        rejected(() -> guard.begin(fake), "forged ticket");

        GeckoProbeOwnership.Ticket t1 = guard.begin(a1);
        Object firstSession = new Object(), secondSession = new Object();
        check(t1.contextId.equals("omnipaws-space-v1-" + a.id), "context bound to immutable registry id");
        check(!t1.contextId.contains(a.name), "no account name in context");
        // Exact prefix + persistent id and the lease-rotation test below exclude transient tickets.
        rejected(() -> guard.begin(a1), "single live ticket");
        check(guard.owns(t1), "current ticket");
        check(guard.allowTopLevel(t1, firstSession, firstSession, true, FIRST), "fixture navigation");
        check(guard.allowTopLevel(t1, firstSession, firstSession, true,
                "HTTPS://OMNIPAWS-PROBE.INVALID:443/two"), "normalized fixture origin");
        check(!guard.allowTopLevel(t1, firstSession, secondSession, true, FIRST), "wrong callback session");
        check(!guard.allowTopLevel(t1, null, null, true, FIRST), "null sessions");
        check(!guard.allowTopLevel(t1, firstSession, firstSession, false, FIRST), "noncurrent window");
        for (String bad : new String[]{null, "", "http://omnipaws-probe.invalid",
                "https://omnipaws-probe.invalid:444/", "https://omnipaws-probe.invalid.evil.invalid/",
                "https://other.invalid/", "https://user@omnipaws-probe.invalid/",
                "https://other.invalid@omnipaws-probe.invalid/", "https://omnipaws-probe.invalid\\bad",
                "https://omnipaws-probe.invalid/\n", "about:blank", "data:text/plain,x",
                "file:///tmp/test", "content://provider/test", "javascript:alert(1)", "intent://test"}) {
            check(!guard.allowTopLevel(t1, firstSession, firstSession, true, bad), "nonfixture denied");
        }

        // Refreshing a lease for the same registry entry invalidates the old callback
        // without changing the persistent context identifier.
        Spaces.Lease a2 = registry.activate(a, a1);
        check(!guard.owns(t1) && !guard.allowTopLevel(t1, firstSession, firstSession, true, FIRST),
                "expired same-space lease");
        rejected(() -> guard.begin(a2), "cannot replace before owner closes");
        guard.end(t1);
        GeckoProbeOwnership.Ticket t2 = guard.begin(a2);
        check(t2.contextId.equals(t1.contextId), "context stable over lease rotation");
        guard.end(t1);
        check(guard.owns(t2), "late close cannot clear replacement");

        // Deterministically delay a synthetic callback until the real registry switch completes.
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch entered = new CountDownLatch(1), proceed = new CountDownLatch(1);
        Spaces.Lease b1;
        try {
            Future<Boolean> callback = worker.submit(() -> {
                entered.countDown();
                if (!proceed.await(5, TimeUnit.SECONDS)) throw new AssertionError("callback timeout");
                return guard.allowTopLevel(t2, secondSession, secondSession, true, SECOND);
            });
            try {
                if (!entered.await(5, TimeUnit.SECONDS)) throw new AssertionError("fixture timeout");
                b1 = registry.activate(b, a2);
            } finally { proceed.countDown(); }
            check(!callback.get(5, TimeUnit.SECONDS), "stale callback after switch");
        } finally { worker.shutdownNow(); }

        rejected(() -> guard.begin(b1), "old ticket must be released first");
        guard.end(t2);
        GeckoProbeOwnership.Ticket t3 = guard.begin(b1);
        check(!t3.contextId.equals(t2.contextId), "different immutable ids use different contexts");
        check(guard.allowTopLevel(t3, secondSession, secondSession, true, SECOND), "active new space");
        guard.end(t2);
        check(guard.owns(t3), "old close cannot retire another space");
        check(!guard.allowTopLevel(t2, firstSession, firstSession, true, FIRST), "old callback denied");
        check(!guard.allowTopLevel(t3, secondSession, firstSession, true, FIRST), "stale engine identity");
        registry.retire(b1);
        check(!guard.owns(t3), "retired space");
        check(!guard.allowTopLevel(t3, secondSession, secondSession, true, SECOND), "retired navigation denied");
        guard.end(t3);

        Spaces.Lease a3 = registry.activate(a);
        GeckoProbeOwnership.Ticket t4 = guard.begin(a3);
        check(t4.contextId.equals(t1.contextId), "reopening original space preserves context");
        Files.write(folder.resolve("spaces.v1"), new byte[]{0});
        check(!guard.owns(t4) && !guard.allowTopLevel(t4, firstSession, firstSession, true, FIRST),
                "registry corruption fails closed");
        guard.end(t4);
        rejected(() -> guard.begin(a3), "cannot reopen corrupt registry");
        System.out.println("GECKO_PROBE_OWNERSHIP_PASS checks=" + checks + " engine=NOT_RUN network=NONE");
    }
}
