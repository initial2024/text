package app.omnipaws.browser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

/** Synthetic exact native lifecycle and request identities, not Android system service behavior. */
public final class GeckoTranslationChecks {
    private static int checks;

    private static void ok(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
        checks++;
    }

    private static final class Fixture {
        final Object dialog = new Object();
        Object modal = dialog;
        long generation = 1, epoch = 1;
        final GeckoHostLifecycle host;
        final GeckoHostLifecycle.Visit visit;
        final GeckoTranslationRequests gate;
        Fixture(GeckoHostLifecycle host, GeckoHostLifecycle.Visit visit) {
            this.host = host;
            this.visit = visit;
            gate = new GeckoTranslationRequests(() ->
                    modal == dialog && generation == 1 && epoch == 1 && host.current(visit));
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectory(Paths.get(args[0]).resolve("translation-requests"));
        Spaces registry = new Spaces(root.toFile());
        Spaces.Entry a = registry.create("synthetic A"), b = registry.create("synthetic B");
        GeckoHostLifecycle host = new GeckoHostLifecycle(registry, true);
        host.resumed(true);
        GeckoHostLifecycle.Visit first = host.enter(a);
        Fixture f = new Fixture(host, first);
        AtomicInteger cancels = new AtomicInteger();
        GeckoTranslationRequests.Request r = f.gate.begin();
        ok(r != null && f.gate.live(r), "manual request with current visit");
        f.gate.attach(r, cancels::incrementAndGet);
        ok(f.gate.take(r) && cancels.get() == 1, "first completion releases cancellation");
        ok(!f.gate.take(r) && cancels.get() == 1, "duplicate cannot deliver twice");

        GeckoTranslationRequests.Request old = f.gate.begin();
        f.gate.attach(old, cancels::incrementAndGet);
        GeckoTranslationRequests.Request next = f.gate.begin();
        ok(next != old && cancels.get() == 2, "direction/retry invalidates old");
        ok(!f.gate.take(old) && f.gate.live(next), "late result doesn't cancel successor");
        f.gate.invalidate(); // TextWatcher or system-checkbox change
        ok(!f.gate.take(next), "edit/option change blocks old result");
        f.gate.attach(next, cancels::incrementAndGet);
        ok(cancels.get() == 3, "late cancellation handle after edit canceled immediately");

        GeckoTranslationRequests.Request synchronous = f.gate.begin();
        ok(f.gate.take(synchronous), "callback before cancellation handle returned");
        f.gate.attach(synchronous, cancels::incrementAndGet);
        ok(cancels.get() == 4, "late handle for already completed request");
        GeckoTranslationRequests.Request reentrant = f.gate.begin();
        f.gate.attach(reentrant, () -> {
            ok(!f.gate.take(reentrant), "identity revoked before cancellation callback");
            cancels.incrementAndGet();
        });
        ok(f.gate.take(reentrant) && cancels.get() == 5, "only outer result wins");

        GeckoTranslationRequests.Request failedCleanup = f.gate.begin();
        f.gate.attach(failedCleanup, () -> { throw new IllegalStateException("synthetic cancellation"); });
        f.gate.invalidate();
        ok(!f.gate.take(failedCleanup), "cancellation failure cannot restore ownership");

        GeckoTranslationRequests.Request deadline = f.gate.begin();
        f.gate.attach(deadline, cancels::incrementAndGet);
        ok(f.gate.take(deadline), "deadline consumes exactly same request");
        ok(!f.gate.take(deadline) && cancels.get() == 6, "late response cannot overwrite timeout");

        GeckoTranslationRequests.Request nav = f.gate.begin();
        f.gate.attach(nav, cancels::incrementAndGet);
        f.generation++;
        ok(!f.gate.take(nav) && cancels.get() == 7, "new navigation generation denies response");
        ok(f.gate.begin() == null, "stale generation cannot submit again");
        f.gate.close(); // actual onState closes/clears the entire panel
        ok(!f.gate.owned(), "closed panel not resurrected");

        Fixture newer = new Fixture(host, first);
        GeckoTranslationRequests.Request wrongModal = newer.gate.begin();
        newer.gate.attach(wrongModal, cancels::incrementAndGet);
        newer.modal = new Object();
        ok(!newer.gate.take(wrongModal) && cancels.get() == 8, "replaced modal denies previous response");
        newer.gate.close();

        Fixture epoch = new Fixture(host, first);
        GeckoTranslationRequests.Request wrongEpoch = epoch.gate.begin();
        epoch.gate.attach(wrongEpoch, cancels::incrementAndGet);
        epoch.epoch++;
        ok(!epoch.gate.take(wrongEpoch) && cancels.get() == 9, "revoked tool epoch");
        epoch.gate.close();

        Fixture paused = new Fixture(host, first);
        GeckoTranslationRequests.Request wait = paused.gate.begin();
        paused.gate.attach(wait, cancels::incrementAndGet);
        host.resumed(false);
        ok(!paused.gate.live(wait), "pause invalid before cancellation");
        paused.gate.close();
        ok(cancels.get() == 10 && !paused.gate.take(wait), "pause cancels pending result");
        ok(host.beginClose() == first && host.finishClose(first, true), "retire old activation");
        host.resumed(true);
        GeckoHostLifecycle.Visit second = host.enter(a);
        ok(second != first && second.lease.entry.same(first.lease.entry), "same space fresh visit");
        ok(paused.gate.begin() == null, "old panel never resumes even same space");

        Fixture switched = new Fixture(host, second);
        GeckoTranslationRequests.Request remote = switched.gate.begin();
        switched.gate.attach(remote, cancels::incrementAndGet);
        Spaces.Lease foreign = registry.activate(b, second.lease);
        ok(!switched.gate.live(remote) && !switched.gate.take(remote), "external lease revocation denies result");
        ok(cancels.get() == 11 && switched.gate.begin() == null, "foreign space cannot start old request");
        switched.gate.close();
        ok(host.beginClose() == second && host.finishClose(second, true), "retire stale local lease only");
        ok(registry.current(foreign), "do not retire foreign successor");

        GeckoHostLifecycle.Visit last = host.enter(b);
        Fixture top = new Fixture(host, last);
        GeckoTranslationRequests.Request late = top.gate.begin();
        host.top(false);
        top.gate.attach(late, cancels::incrementAndGet);
        ok(cancels.get() == 12 && !top.gate.take(late), "late handle on top loss canceled immediately");
        top.gate.close();
        host.destroyed();
        ok(host.beginClose() == last && host.finishClose(last, true), "destroy cleanup");
        ok(!top.gate.owned() && top.gate.begin() == null, "destroyed owner denied");

        ok("登录".equals(LocalTools.lookup("  Sign in  ", true)), "existing local vocabulary en-zh");
        ok("Sign in".equals(LocalTools.lookup("登录", false)), "existing local vocabulary zh-en");
        ok(LocalTools.lookup("not a synthetic entry", true) == null, "unknown text not invented");
        System.out.println("GECKO_TRANSLATION_PASS checks=" + checks +
                " android=NOT_RUN engine=NOT_RUN network=NONE");
    }
}
