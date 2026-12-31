package app.omnipaws.browser;

/**
 * An in-memory, Activity-local presentation model; never loads or persists a URL.
 * The editable field is a draft; an engine callback cannot replace it while editing.
 */
final class AddressBarState {
    private String latest = "", confirmedOrigin;
    private boolean focused, edited;

    void focus(boolean value) { focused = value; }
    void edited() { edited = true; }
    boolean holding() { return focused || edited; }
    String replacement() { return holding() ? null : latest; }
    String committedOrigin() { return confirmedOrigin; }

    void observe(String url, boolean committed) {
        if (WebPolicy.origin(url) == null) return;
        latest = url;
        confirmedOrigin = committed ? WebPolicy.origin(url) : null;
    }

    // Callers use the engine-confirmed document only, not a typed address, for site tools.
    void unconfirmed() { confirmedOrigin = null; }

    void discard() { focused = false; edited = false; }

    void submit(String canonicalTarget) {
        if (WebPolicy.origin(canonicalTarget) == null) throw new IllegalArgumentException("invalid address");
        discard();
        observe(canonicalTarget, false);
    }
}
