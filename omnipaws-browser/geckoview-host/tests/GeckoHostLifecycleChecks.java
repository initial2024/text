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

/** Synthetic lifecycle/registry checks; no Android/Gecko, user data or network. */
public final class GeckoHostLifecycleChecks {
    private static int checks;
    private interface Action { void run() throws Exception; }
    private static void ok(boolean pass, String label) {
        if (!pass) throw new AssertionError(label);
        checks++;
    }

    private static void rejected(Action action, String label) throws Exception {
        try { action.run(); }
        catch (IOException expected) { checks++; return; }
        throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectory(Paths.get(args[0]).resolve("host-lifecycle"));
        Spaces registry = new Spaces(root.toFile());
        Spaces.Entry a = registry.create("synthetic A"), b = registry.create("synthetic B");
        GeckoHostLifecycle host = new GeckoHostLifecycle(registry, false);
        rejected(() -> host.enter(a), "no auto entry before resume");
        host.resumed(true);
        rejected(() -> host.enter(a), "not top-resumed");
        host.top(true);
        ok(host.maySelect() && host.visit() == null, "foreground still needs explicit user choice");
        GeckoHostLifecycle.Visit first = host.enter(a);
        ok(first.lease.entry.same(a) && host.current(first), "selected registered lease");
        rejected(() -> host.enter(b), "no concurrent visit");
        registry.whileActive(first.lease, () ->
                ok(host.locallyCurrent(first), "local predicate does not reenter registry"));

        // Losing top/resumed state invalidates callbacks even before actual engine disposal.
        host.top(false);
        ok(!host.locallyCurrent(first) && !host.current(first), "top loss");
        GeckoHostLifecycle.Visit closing = host.beginClose();
        ok(closing == first && !host.current(first) && host.visit() == null, "invalidate before engine close");
        host.top(true);
        rejected(() -> host.enter(b), "must wait for engine disposal");
        ok(registry.current(first.lease), "old ticket retained until actual close completion");
        ok(host.finishClose(closing, true) && !registry.current(first.lease), "retire only after clean close");
        ok(host.maySelect(), "manual selection available again");
        GeckoHostLifecycle.Visit second = host.enter(b);
        ok(host.current(second) && !host.current(first), "different active visit");
        ok(!host.finishClose(closing, true) && registry.current(second.lease), "stale completion cannot retire new visit");

        // Pause while a native asynchronous operation is waiting.
        ExecutorService worker = Executors.newSingleThreadExecutor();
        CountDownLatch waiting = new CountDownLatch(1), release = new CountDownLatch(1);
        try {
            Future<Boolean> late = worker.submit(() -> {
                waiting.countDown();
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("fixture timeout");
                return host.current(second);
            });
            try {
                ok(waiting.await(5, TimeUnit.SECONDS), "late callback waiting");
                host.resumed(false);
                ok(!host.foreground() && !host.current(second), "pause immediately invalidates operation");
                GeckoHostLifecycle.Visit old = host.beginClose();
                ok(old == second && host.finishClose(old, true), "paused engine close and retire");
                host.resumed(true);
                ok(host.visit() == null, "no automatic session reopen");
            } finally { release.countDown(); }
            ok(!late.get(5, TimeUnit.SECONDS), "late operation cannot use previous space");
        } finally { worker.shutdownNow(); }

        GeckoHostLifecycle.Visit third = host.enter(a);
        Spaces.Lease foreign = registry.activate(b, third.lease);
        ok(host.locallyCurrent(third) && !host.current(third), "external registry switch fails closed");
        ok(host.beginClose() == third && host.finishClose(third, true), "stale owner cleanup");
        ok(registry.current(foreign), "do not retire external successor");
        GeckoHostLifecycle.Visit fourth = host.enter(a);
        ok(host.current(fourth), "fresh manual selection");
        ok(host.beginClose() == fourth && !host.finishClose(fourth, false), "failed engine cleanup poisons host");
        ok(host.blocked() && !registry.current(fourth.lease), "failed engine invalidates old ticket");
        rejected(() -> host.enter(b), "no blind retry after failed cleanup");
        host.destroyed();
        ok(!host.foreground() && host.visit() == null, "destroyed host remains closed");

        // Fresh host can enter only after an independent explicit selection.
        GeckoHostLifecycle fresh = new GeckoHostLifecycle(registry, true);
        fresh.resumed(true);
        ok(fresh.visit() == null && fresh.maySelect(), "new host is a hall, not an auto browser");
        GeckoHostLifecycle.Visit last = fresh.enter(b);
        fresh.destroyed();
        ok(!fresh.current(last) && fresh.beginClose() == last, "destroy invalidates and permits disposal");
        ok(fresh.finishClose(last, true) && !registry.current(last.lease), "destroy cleanup retires exact ticket");
        rejected(() -> fresh.enter(a), "destroyed host cannot reactivate");
        System.out.println("GECKO_HOST_LIFECYCLE_PASS checks=" + checks + " engine=NOT_RUN android=NOT_RUN network=NONE");
    }
}
