package app.omnipaws.browser;

import java.util.Map;

/** Exact session/generation gate for a single user-confirmed ordinary HTTPS response.
 * No document/gesture claim, external export, filename, automatic retry, or network access.
 */
final class GeckoDownloadGate {
    static final class Offer {
        final Object session;
        final long generation, length;
        final String origin;
        private volatile boolean approved;
        private Offer(Object session, long generation, long length, String origin) {
            this.session = session; this.generation = generation;
            this.length = length; this.origin = origin;
        }
    }
    private volatile Offer active;

    // All explicit Content-Length values must be unambiguous and within the actual bounded copy cap.
    // Encoded/chunked body length is not asserted to equal transport length.
    static long length(Map<String,String> headers) {
        String size = null, encoding = null, transfer = null;
        if (headers != null) for (Map.Entry<String,String> entry : headers.entrySet()) {
            String key=entry.getKey(), value=entry.getValue();
            if ("Content-Length".equalsIgnoreCase(key)) {
                if (size != null || value == null) return -2;
                size=value.trim();
            } else if ("Content-Encoding".equalsIgnoreCase(key)) {
                if (encoding != null || value == null) return -2;
                encoding=value.trim();
            } else if ("Transfer-Encoding".equalsIgnoreCase(key)) {
                if (transfer != null || value == null) return -2;
                transfer=value.trim();
            }
        }
        long count=-1;
        if (size != null) {
            if (!size.matches("[0-9]{1,10}") || transfer != null) return -2;
            try { count=Long.parseLong(size); } catch (NumberFormatException malformed) { return -2; }
            if (count > WebPolicy.MAX_BYTES) return -2;
        }
        return encoding != null && !"identity".equalsIgnoreCase(encoding) ? -1 : count;
    }

    synchronized Offer offer(Object session, long generation, String uri, boolean secure,
                             int status, boolean external, Map<String,String> headers) {
        String origin=WebPolicy.origin(uri);
        long count=length(headers);
        if (active != null || session == null || generation < 0 || origin == null ||
                !secure || status != 200 || external || count < -1) return null;
        active=new Offer(session,generation,count,origin);
        return active;
    }
    synchronized boolean approve(Offer offer, Object session, long generation) {
        if (offer == null || active != offer || offer.approved || offer.session != session ||
                offer.generation != generation) return false;
        offer.approved=true; return true;
    }
    boolean authorized(Offer offer) { return offer != null && active == offer && offer.approved; }
    synchronized void cancel(Offer offer) { if (active == offer) active=null; }
    synchronized void invalidate() { active=null; }
}
