package app.omnipaws.browser;

import java.util.Objects;

/** Application-wide, local host navigation gate. Deliberately has NO proxy provider.
 *  Transitions run on the default process UI thread; allows() is lock-free for callbacks.
 *  No network, endpoint, account, DNS, TLS or identity operations. */
final class GeckoRouteGate {
    interface Store {
        String read();
        boolean write(String state);
    }
    enum Mode { CHOICE_REQUIRED, DIRECT, PROXY_REQUIRED }
    static final String DIRECT_RECORD = "omnipaws-route-v1:direct";
    static final String REQUIRED_RECORD = "omnipaws-route-v1:required";
    static final class Permit { private Permit() {} }
    static final class Confirmation { private Confirmation() {} }
    private final Store store;
    private Confirmation pending;
    private boolean changing;
    private volatile Permit permit;
    private Mode mode;
    private boolean saved;

    GeckoRouteGate(Store store) {
        this.store = Objects.requireNonNull(store);
        // A previous successful direct choice is NOT an automatic direct permission
        // after restart. A failed required write might have left the old disk value.
        String restored = read();
        mode = REQUIRED_RECORD.equals(restored) ? Mode.PROXY_REQUIRED : Mode.CHOICE_REQUIRED;
        saved = REQUIRED_RECORD.equals(restored) || DIRECT_RECORD.equals(restored);
    }
    Mode mode() { return mode; } // UI thread only
    boolean saved() { return saved; } // UI thread; known store result, not a route test
    Permit permit() { return permit; }
    boolean allows(Permit candidate) { return candidate != null && candidate == permit; }
    boolean directAllowed() { return permit != null; }

    /** Explicit user request to require a currently unavailable browser proxy.
     *  Invalidate permissions before asking the host to close; persist only that intent.
     *  Close callbacks cannot turn this state into a direct connection. */
    void requireProxy(Runnable halt) {
        Objects.requireNonNull(halt);
        if (changing) return;
        changing = true;
        pending = null;
        permit = null;
        mode = Mode.PROXY_REQUIRED;
        saved = false;
        try { halt.run(); }
        finally {
            try { saved = persist(REQUIRED_RECORD); }
            finally { changing = false; }
        }
    }

    /** A local native dialog owns this short-lived choice. It is not a route proof. */
    Confirmation promptDirect() {
        if (changing || permit != null) return null;
        pending = new Confirmation();
        return pending;
    }
    void dismissPrompt() { pending = null; }

    /** Only after the user explicitly confirms the matching native choice, while
     *  no visit is open. This cancels any proxy requirement. No other method
     *  can issue a browsing permit. */
    boolean confirmDirect(Confirmation choice) {
        if (changing || choice == null || choice != pending || permit != null) return false;
        pending = null;
        changing = true;
        try {
            saved = false;
            if (!persist(DIRECT_RECORD)) {
                // A failed cancellation never turns a required mode into an allowed mode.
                if (mode != Mode.PROXY_REQUIRED) mode = Mode.CHOICE_REQUIRED;
                return false;
            }
            mode = Mode.DIRECT;
            saved = true;
            permit = new Permit();
            return true;
        } finally { changing = false; }
    }

    private boolean persist(String record) {
        try { return store.write(record) && record.equals(store.read()); }
        catch (RuntimeException unavailable) { return false; }
    }
    private String read() {
        try { return store.read(); }
        catch (RuntimeException unavailable) { return null; }
    }
}
