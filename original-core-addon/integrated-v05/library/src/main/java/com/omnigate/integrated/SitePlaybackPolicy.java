package com.omnigate.integrated;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Policy for autoplay alone. No Android/media permission or network access. */
final class SitePlaybackPolicy {
    enum Kind { AUDIBLE, MUTED }
    private SitePlaybackPolicy() {}

    /** Canonical HTTPS origin, never a path, query, fragment, or userinfo. */
    static String origin(String input) {
        if (input == null || input.length() > 8192) return null;
        try {
            URI u = new URI(input);
            String host = u.getHost();
            int port = u.getPort();
            if (u.isOpaque() || !"https".equalsIgnoreCase(u.getScheme()) ||
                    host == null || host.isEmpty() || u.getRawUserInfo() != null ||
                    port < -1 || port == 0 || port > 65535 ||
                    u.getRawAuthority() == null || u.getRawAuthority().endsWith(":")) return null;
            return "https://" + host.toLowerCase(Locale.ROOT) +
                    (port < 0 || port == 443 ? "" : ":" + port);
        } catch (Exception invalid) {
            return null;
        }
    }

    static final class Scope {
        final String profile, origin;
        final Kind kind;
        private Scope(String profile, String origin, Kind kind) {
            this.profile = profile; this.origin = origin; this.kind = kind;
        }
        static Scope of(String profile, String uri, Kind kind) {
            String origin = SitePlaybackPolicy.origin(uri);
            return AccountBrowserSlots.validContextId(profile) && origin != null && kind != null
                    ? new Scope(profile, origin, kind) : null;
        }
        @Override public boolean equals(Object obj) {
            if (!(obj instanceof Scope)) return false;
            Scope b = (Scope) obj;
            return profile.equals(b.profile) && origin.equals(b.origin) && kind == b.kind;
        }
        @Override public int hashCode() { return Objects.hash(profile, origin, kind); }
    }

    enum Duration { NO_DECISION, PRIVATE_SESSION, UNTIL_REVOKED }

    static boolean mayRemember(boolean privateMode, Duration duration) {
        return privateMode ? duration == Duration.PRIVATE_SESSION : duration == Duration.UNTIL_REVOKED;
    }

    /** Gecko may give a trusted principal with origin attributes appended. */
    static boolean samePrincipal(Scope scope, String principal) {
        if (scope == null) return false;
        if (principal == null || principal.isEmpty()) return true; // absent on supported older engines
        int attributes = principal.indexOf('^');
        return scope.origin.equals(origin(attributes < 0 ? principal : principal.substring(0, attributes)));
    }

    /** UI-thread owned. At most one visible dialog and bounded duplicate requests. */
    static final class Requests<T> {
        private static final int MAX_QUEUED = 8, MAX_DUPLICATES = 16;
        private final Map<Scope, ArrayList<T>> waiting = new LinkedHashMap<>();
        private final ArrayDeque<Scope> order = new ArrayDeque<>();
        boolean add(Scope scope, T request) {
            if (scope == null || request == null) return false;
            ArrayList<T> batch = waiting.get(scope);
            if (batch == null) {
                if (waiting.size() >= MAX_QUEUED) return false;
                batch = new ArrayList<>();
                waiting.put(scope, batch);
                order.add(scope);
            }
            if (batch.size() >= MAX_DUPLICATES) return false;
            batch.add(request);
            return true;
        }
        Scope next() { return order.peekFirst(); }
        T first(Scope s) {
            ArrayList<T> batch = waiting.get(s);
            return batch == null || batch.isEmpty() ? null : batch.get(0);
        }
        List<T> resolve(Scope s) {
            ArrayList<T> batch = waiting.remove(s);
            if (batch == null) return new ArrayList<>();
            order.remove(s);
            return batch;
        }
        List<T> cancelAll() {
            ArrayList<T> all = new ArrayList<>();
            for (Scope scope : order) all.addAll(waiting.get(scope));
            waiting.clear(); order.clear();
            return all;
        }
    }
}
