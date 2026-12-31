package app.omnipaws.browser;

/** Activity-local document epochs. Identical URLs after a reload are different owners. */
final class PageGate {
    private long generation;
    private String address;
    private boolean closed;
    private int waiting;
    private int next;
    PageGate(int next) {
        this.next = next >= 100 && next <= 65000 ? next : 100;
    }

    synchronized int sequence() { return next; }
    synchronized void invalidate() { generation++; address = null; waiting = 0; }
    synchronized void close() { invalidate(); closed = true; }

    synchronized void visible(String url) {
        if (closed || WebPolicy.origin(url) == null) return;
        if (!url.equals(address)) invalidate();
        address = url;
    }

    // PushState/hash changes may skip onPageStarted. A foreign origin must wait for a new commit.
    synchronized boolean history(String url) {
        if (closed || address == null || address.equals(url)) return false;
        boolean same = WebPolicy.sameOrigin(address, url);
        invalidate();
        if (same) address = url;
        return true;
    }

    synchronized long stamp() { return generation; }
    synchronized boolean owns(long stamp, String url) {
        return !closed && address != null && stamp == generation && address.equals(url);
    }
    synchronized int reserve(long stamp, String url) {
        if (!owns(stamp, url) || waiting != 0 || next == 65000) return 0;
        waiting = next++;
        return waiting;
    }
    synchronized boolean take(int code, long stamp, String url) {
        if (code == 0 || waiting != code || !owns(stamp, url)) return false;
        waiting = 0;
        return true;
    }
}
