package app.omnipaws.browser;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** One dialog, one explicit translation at a time. UI-thread confined in production. */
final class GeckoTranslationRequests {
    static final class Request {
        private Runnable cancel;
        private Request() {}
    }

    private final BooleanSupplier owner;
    private Request active;
    private boolean closed;

    GeckoTranslationRequests(BooleanSupplier owner) {
        this.owner = Objects.requireNonNull(owner);
    }

    boolean owned() { return !closed && owner.getAsBoolean(); }

    Request begin() {
        invalidate();
        return owned() ? (active = new Request()) : null;
    }

    boolean pending(Request request) {
        return request != null && request == active;
    }

    boolean live(Request request) { return pending(request) && owned(); }

    // Completion may be synchronous, or ownership may expire before start returns its cancel handle.
    void attach(Request request, Runnable cancel) {
        Objects.requireNonNull(cancel);
        if (live(request)) {
            if (request.cancel == null) request.cancel = cancel;
            else if (request.cancel != cancel) stop(cancel);
            return;
        }
        if (pending(request)) invalidate();
        stop(cancel);
    }

    // Clear identity before calling cancellation, including reentrant/duplicate results.
    boolean take(Request request) {
        if (!pending(request)) return false;
        boolean deliver = owned();
        invalidate();
        return deliver && owned();
    }

    void invalidate() {
        Request old = active;
        active = null;
        if (old != null) {
            Runnable cancel = old.cancel;
            old.cancel = null;
            stop(cancel);
        }
    }

    void close() {
        closed = true;
        invalidate();
    }

    private static void stop(Runnable cancel) {
        if (cancel != null) {
            try { cancel.run(); }
            catch (RuntimeException | LinkageError unavailable) { /* Identity already revoked. */ }
        }
    }
}
