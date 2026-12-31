package app.omnipaws.browser;

/** A private tool owns one committed document until a pause, dismissal or navigation. */
final class ToolGuard {
    private final PageGate gate;
    private Ticket active;

    ToolGuard(PageGate gate) { this.gate = gate; }

    static final class Ticket {
        final long page;
        final String origin;
        private boolean waiting = true;
        private Ticket(long generation, String site) { page = generation; origin = site; }
    }

    synchronized Ticket open(String page, boolean allowed) {
        long stamp = gate.stamp();
        if (!allowed || active != null || !gate.owns(stamp, page)) return null;
        Ticket token = new Ticket(stamp, WebPolicy.origin(page));
        if (!gate.hold(token, stamp, page)) return null;
        active = token;
        return active;
    }

    synchronized boolean live(Ticket token, String page) {
        return token != null && token == active && gate.owns(token.page, page);
    }

    synchronized boolean take(Ticket token, String page) {
        if (!live(token, page) || !token.waiting) return false;
        token.waiting = false;
        return true;
    }

    synchronized void dismiss(Ticket token) {
        if (token != null && token == active) {
            gate.release(token);
            active = null;
        }
    }
    synchronized boolean busy() { return active != null; }
}
