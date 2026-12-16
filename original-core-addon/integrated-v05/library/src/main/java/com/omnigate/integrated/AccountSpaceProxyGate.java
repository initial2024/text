package com.omnigate.integrated;

import java.util.Objects;

/**
 * Offline policy for a future native session adapter. Does not open sockets, read
 * settings, change proxy preferences or collect destinations. Not wired into
 * the production browser: the shipping Gecko bridge must first prove that it
 * can attribute and block all traffic exposed by a managed session.
 */
final class AccountSpaceProxyGate {
    enum Decision {
        BLOCK,
        LEAVE_EXISTING_ROUTE,
        USE_SELECTED_AUTHENTICATED_PROXY
    }

    /** Per-session identity; never serialized to a request, URL, log or backup. */
    static final class Ticket {
        private Ticket() {}
    }

    private final boolean nativeAdapterVerified;
    private Ticket current;
    private Object owner;
    private boolean selected;
    private boolean ready;
    private boolean retired;
    private int tab = -1;

    AccountSpaceProxyGate() {
        this(false);
    }

    /**
     * Package-level seam for contract tests or a future independently validated
     * adapter. It is not a persisted toggle, preference, or runtime hint.
     */
    AccountSpaceProxyGate(boolean nativeAdapterVerified) {
        this.nativeAdapterVerified = nativeAdapterVerified;
    }

    /** Start a new app-owned session. Refuse overlap until the old owner closes. */
    synchronized Ticket begin(Object sessionOwner, boolean explicitlySelected) {
        Objects.requireNonNull(sessionOwner, "session owner");
        if (current != null) throw new IllegalStateException("previous session still owned");
        owner = sessionOwner;
        selected = explicitlySelected;
        current = new Ticket();
        return current;
    }

    /**
     * Acknowledgment must come from the host adapter over a trusted session
     * channel, after authenticated route setup, before any site navigation.
     * A tab number obtained from a page, focused tab or URL is not proof.
     */
    synchronized boolean acknowledge(Ticket ticket, Object sessionOwner, int nativeTab,
                                     boolean authenticatedProxyReady) {
        if (!matches(ticket, sessionOwner) || retired || !selected ||
                !nativeAdapterVerified) return false;
        if (nativeTab < 0 || !authenticatedProxyReady || (ready && tab != nativeTab)) {
            // Once a purported binding is contradictory, require real teardown.
            retire();
            return false;
        }
        ready = true;
        tab = nativeTab;
        return true;
    }

    /**
     * Decision input is the native owner and per-request tab binding, not a
     * cookieStoreId, last active tab, host name or user-supplied space label.
     * If attribution is missing, never infer a direct or shared route.
     */
    synchronized Decision decide(Ticket ticket, Object sourceOwner, int sourceTab) {
        if (!matches(ticket, sourceOwner) || retired) return Decision.BLOCK;
        if (!selected) return Decision.LEAVE_EXISTING_ROUTE;
        if (!ready || sourceTab < 0 || sourceTab != tab) return Decision.BLOCK;
        return Decision.USE_SELECTED_AUTHENTICATED_PROXY;
    }

    /**
     * Permanently retire this binding on loss of route or attribution. Retain
     * ownership for teardown only; a late acknowledgment cannot reactivate it.
     */
    synchronized boolean routeLost(Ticket ticket, Object sessionOwner) {
        if (!matches(ticket, sessionOwner)) return false;
        retire();
        return true;
    }

    private void retire() {
        retired = true;
        ready = false;
        tab = -1;
    }

    /** Close only the exact owned session after host teardown is confirmed. */
    synchronized boolean close(Ticket ticket, Object sessionOwner) {
        if (!matches(ticket, sessionOwner)) return false;
        current = null;
        owner = null;
        ready = false;
        selected = false;
        retired = false;
        tab = -1;
        return true;
    }

    private boolean matches(Ticket ticket, Object sessionOwner) {
        return current != null && ticket == current && sessionOwner == owner;
    }
}
