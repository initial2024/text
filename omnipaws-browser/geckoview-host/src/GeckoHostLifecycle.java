package app.omnipaws.browser;

import java.io.IOException;
import java.util.Objects;

/** Native host lifecycle and lease sequencing, pure Java. No engine or Android objects. */
final class GeckoHostLifecycle {
    static final class Visit {
        final Spaces.Lease lease;
        private Visit(Spaces.Lease lease) { this.lease = lease; }
    }

    private final Spaces registry;
    private volatile boolean resumed, top, destroyed, blocked;
    private volatile Visit current;
    private Visit closing; // guarded by this; phase transitions run on UI thread in the host

    GeckoHostLifecycle(Spaces registry, boolean initiallyTop) {
        this.registry = Objects.requireNonNull(registry);
        top = initiallyTop;
    }

    synchronized void resumed(boolean value) { resumed = value; }
    synchronized void top(boolean value) { top = value; }
    synchronized void destroyed() { destroyed = true; resumed = false; top = false; }

    boolean visible() { return resumed && top && !destroyed; }
    boolean foreground() { return visible() && !blocked; }
    synchronized boolean maySelect() { return foreground() && current == null && closing == null; }
    boolean blocked() { return blocked; }
    Visit visit() { return current; }

    // Only a user's explicit selection can enter. Never re-open an old session automatically.
    synchronized Visit enter(Spaces.Entry entry) throws IOException {
        if (!maySelect() || entry == null) throw new IOException("not ready to enter space");
        current = new Visit(registry.activate(entry));
        return current;
    }

    // File processing after the browser has actually closed. This cannot replace any active lease.
    synchronized Visit enterFile(Spaces.Entry entry) throws IOException {
        if (!maySelect() || entry == null) throw new IOException("not ready for file-only selection");
        current = new Visit(registry.activateIfIdle(entry));
        return current;
    }

    // Lock-free local predicate: safe inside Spaces.whileActive. Never acquire this
    // monitor or reenter registry while the cross-process lease lock is held.
    boolean locallyCurrent(Visit visit) { return foreground() && visit != null && visit == current; }

    boolean current(Visit visit) {
        return locallyCurrent(visit) && registry.current(visit.lease) && locallyCurrent(visit);
    }

    // UI/delegates become stale before the caller closes the engine.
    synchronized Visit beginClose() {
        if (closing != null || current == null) return null;
        closing = current;
        current = null;
        return closing;
    }

    // Caller must close or conclusively dispose the engine first. A failed close
    // retires the old lease but prevents another activation in this host.
    synchronized boolean finishClose(Visit visit, boolean engineClean) {
        if (visit == null || visit != closing) return false;
        if (!engineClean) blocked = true;
        try { registry.retire(visit.lease); } // Never retires a successor's exact ticket.
        catch (IOException | RuntimeException unavailable) { blocked = true; }
        finally { closing = null; }
        return !blocked;
    }
}
