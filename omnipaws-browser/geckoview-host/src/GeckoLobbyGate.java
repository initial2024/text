package app.omnipaws.browser;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** UI-thread-only identity gate for a single local lobby, not a browser or permission ticket. */
final class GeckoLobbyGate {
    private final BooleanSupplier hostReady;
    private boolean closed;
    private Object dialog, presentation;
    GeckoLobbyGate(BooleanSupplier hostReady) {
        this.hostReady = Objects.requireNonNull(hostReady);
    }
    boolean live() { return !closed && hostReady.getAsBoolean(); }
    boolean canAct() { return live() && dialog == null; }
    boolean open(Object token) {
        if (token == null || !canAct()) return false;
        dialog = token;
        return true;
    }
    boolean owns(Object token) { return token != null && live() && token == dialog; }
    Object publishRows() {
        if (!canAct()) return null;
        presentation = new Object();
        return presentation;
    }
    boolean ownsRows(Object token) { return token != null && canAct() && token == presentation; }
    void invalidateRows() { presentation = null; }
    void dismiss(Object token) { if (token == dialog) dialog = null; }
    void close() { closed = true; dialog = null; presentation = null; }
}
