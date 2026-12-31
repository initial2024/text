package app.omnipaws.browser;

import java.io.IOException;
import java.util.Objects;

/** Pure compile-probe ownership and fixture policy. No engine or network access. */
final class GeckoProbeOwnership {
    // Reserved name, never a real account service. Device use is not authorized by this profile.
    static final String FIXTURE_ORIGIN = "https://omnipaws-probe.invalid";
    private final Spaces registry;
    private Ticket active;

    GeckoProbeOwnership(Spaces registry) {
        this.registry = Objects.requireNonNull(registry);
    }

    static final class Ticket {
        final Spaces.Lease lease;
        final String contextId;
        private Ticket(Spaces.Lease lease, String contextId) {
            this.lease = lease;
            this.contextId = contextId;
        }
    }

    // Never call from within Spaces.whileActive: current() takes the registry file lock.
    synchronized Ticket begin(Spaces.Lease lease) throws IOException {
        if (active != null || lease == null || lease.entry == null ||
                lease.entry.slot < 1 || lease.entry.slot > Spaces.LIMIT ||
                lease.entry.id == null || !lease.entry.id.matches("[a-f0-9]{32}") ||
                lease.ticket == null || !lease.ticket.matches("[a-f0-9]{32}") ||
                !registry.current(lease)) {
            throw new IOException("probe requires a current registered space and no active session");
        }
        // Stable for this immutable registry entry even when its lease changes.
        // Never use the name, email note, password, URL or transient launch ticket.
        active = new Ticket(lease, "omnipaws-space-v1-" + lease.entry.id);
        return active;
    }

    synchronized boolean owns(Ticket ticket) {
        return ticket != null && active == ticket && registry.current(ticket.lease);
    }

    synchronized void end(Ticket ticket) {
        if (ticket != null && active == ticket) active = null;
    }

    static boolean fixture(String uri) {
        return FIXTURE_ORIGIN.equals(WebPolicy.origin(uri));
    }

    synchronized boolean allowTopLevel(Ticket ticket, Object expectedSession, Object callbackSession,
                                       boolean currentWindow, String uri) {
        return currentWindow && expectedSession != null && expectedSession == callbackSession &&
                fixture(uri) && owns(ticket);
    }
}
