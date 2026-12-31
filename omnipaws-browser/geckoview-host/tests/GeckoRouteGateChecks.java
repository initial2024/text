package app.omnipaws.browser;

/** Offline state and ownership tests: no Android, browser, proxy, or network. */
public final class GeckoRouteGateChecks {
    private static int checks;
    private static void check(boolean condition, String label) {
        checks++;
        if (!condition) throw new AssertionError(label);
    }
    private static final class MemoryStore implements GeckoRouteGate.Store {
        String record;
        String wrongRead;
        boolean failWrite, throwWrite, throwRead, pretendWrite;
        int writes;
        MemoryStore(String record) { this.record = record; }
        @Override public String read() {
            if (throwRead) throw new IllegalStateException("synthetic read failure");
            return wrongRead == null ? record : wrongRead;
        }
        @Override public boolean write(String value) {
            writes++;
            if (throwWrite) throw new IllegalStateException("synthetic write failure");
            if (failWrite) return false;
            if (!pretendWrite) record = value;
            return true;
        }
    }
    private static boolean direct(GeckoRouteGate gate) {
        return gate.confirmDirect(gate.promptDirect());
    }
    public static void main(String[] args) {
        final String d = GeckoRouteGate.DIRECT_RECORD, r = GeckoRouteGate.REQUIRED_RECORD;
        for (String record : new String[]{null, "", "corrupt", "TRUE", d, r}) {
            GeckoRouteGate gate = new GeckoRouteGate(new MemoryStore(record));
            check(!gate.directAllowed(), "startup never auto permits");
            check(gate.permit() == null && !gate.allows(null), "startup null permit");
            check(gate.mode() == (r.equals(record) ? GeckoRouteGate.Mode.PROXY_REQUIRED :
                    GeckoRouteGate.Mode.CHOICE_REQUIRED), "startup mode");
            check(gate.saved() == (r.equals(record) || d.equals(record)), "startup storage evidence");
        }
        MemoryStore s = new MemoryStore(null);
        GeckoRouteGate gate = new GeckoRouteGate(s);
        check(!gate.confirmDirect(null) && s.writes == 0, "no user confirmation");
        GeckoRouteGate.Confirmation stale = gate.promptDirect();
        GeckoRouteGate.Confirmation current = gate.promptDirect();
        check(!gate.confirmDirect(stale) && s.writes == 0, "superseded dialog");
        gate.dismissPrompt();
        check(!gate.confirmDirect(current) && s.writes == 0, "dismissed dialog");
        check(direct(gate) && gate.saved() && d.equals(s.record), "explicit direct saved");
        GeckoRouteGate.Permit first = gate.permit();
        check(gate.mode() == GeckoRouteGate.Mode.DIRECT && gate.allows(first), "permit valid");
        check(gate.promptDirect() == null, "no confirmation while direct");
        check(!new GeckoRouteGate(s).allows(first), "not valid in a restored gate");
        final int[] halts = {0};
        int oldWrites = s.writes;
        gate.requireProxy(() -> {
            halts[0]++;
            check(!gate.allows(first) && !gate.directAllowed(), "revoke before halt");
            check(s.writes == oldWrites, "halt before persistence");
            check(gate.mode() == GeckoRouteGate.Mode.PROXY_REQUIRED, "required during halt");
            check(!direct(gate), "reentrant callback cannot permit direct");
        });
        check(halts[0] == 1 && r.equals(s.record) && gate.saved(), "required persisted");
        check(new GeckoRouteGate(s).mode() == GeckoRouteGate.Mode.PROXY_REQUIRED, "required restored");
        check(!new GeckoRouteGate(s).directAllowed(), "required restored blocks");
        stale = gate.promptDirect();
        gate.requireProxy(() -> halts[0]++);
        check(!gate.confirmDirect(stale), "proxy request invalidates old confirmation");
        check(halts[0] == 2 && !gate.directAllowed(), "repeated halt blocks");
        s.failWrite = true;
        check(!direct(gate) && !gate.saved() && !gate.directAllowed(), "cancel write false");
        check(gate.mode() == GeckoRouteGate.Mode.PROXY_REQUIRED && r.equals(s.record), "cancel false stays required");
        s.failWrite = false;
        check(direct(gate) && gate.saved(), "explicit cancellation succeeds");
        GeckoRouteGate.Permit second = gate.permit();
        check(!gate.allows(first) && gate.allows(second), "old permit never revived");
        s.failWrite = true;
        gate.requireProxy(() -> {});
        check(!gate.directAllowed() && !gate.saved() && d.equals(s.record), "failed required write remains blocked");
        GeckoRouteGate reopened = new GeckoRouteGate(s);
        check(!reopened.directAllowed() && reopened.mode() == GeckoRouteGate.Mode.CHOICE_REQUIRED,
                "old direct disk value cannot restore permit after failed required write");
        s.failWrite = false;
        s.throwWrite = true;
        check(!direct(gate) && !gate.directAllowed(), "write throws stays blocked");
        s.throwWrite = false;
        s.pretendWrite = true;
        s.record = r;
        check(!direct(gate) && !gate.saved() && !gate.directAllowed(), "unmatched readback blocked");
        s.pretendWrite = false;
        s.throwRead = true;
        check(!direct(gate) && !gate.directAllowed(), "readback throws stays blocked");
        check(!new GeckoRouteGate(s).directAllowed(), "read exception startup");
        s.throwRead = false;
        check(direct(gate), "explicit confirmation after storage recovery");
        try {
            gate.requireProxy(() -> { throw new IllegalStateException("synthetic close failure"); });
            throw new AssertionError("close failure swallowed");
        } catch (IllegalStateException expected) {
            check(!gate.directAllowed() && gate.saved() && r.equals(s.record), "halt failure still persists intent");
        }
        for (int i = 0; i < 200; i++) {
            check(direct(gate), "cycle explicit confirmation");
            GeckoRouteGate.Permit last = gate.permit();
            check(gate.allows(last) && !gate.allows(first), "cycle unique direct permit");
            gate.requireProxy(() -> check(!gate.allows(last), "cycle stale callback"));
            check(gate.mode() == GeckoRouteGate.Mode.PROXY_REQUIRED && !gate.directAllowed(), "cycle blocked");
        }
        System.out.println("GECKO_ROUTE_GATE_PASS checks=" + checks +
                " network=NONE provider=NOT_AVAILABLE");
    }
}
