package com.omnigate.integrated;

import java.net.URI;
import java.util.Locale;

/** Layout-only calculations, with no access to account state or network. */
final class BrowserViewport {
    private BrowserViewport() {}

    // The incoming budget excludes the 48dp header. Reserve at least 1.5
    // button rows for the status and footer before sharing space with tools.
    static int panelLimit(int remaining, int row, int cap) {
        int usable = Math.max(0, remaining - row - row / 2);
        return Math.min(cap, usable / 2);
    }

    // A summary of the last reported site, never an authentication assertion.
    // Do not present paths, query tokens or userinfo in the compact header.
    static String siteLabel(String address) {
        if (address == null || address.length() > 8192) return "网址";
        try {
            URI uri = new URI(address);
            String scheme = uri.getScheme(), host = uri.getHost();
            int port = uri.getPort();
            if (host == null || uri.getRawUserInfo() != null || port > 65535 || port == 0 ||
                !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) return "网址";
            return scheme.toLowerCase(Locale.ROOT) + "://" + host.toLowerCase(Locale.ROOT) +
                    (port < 0 ? "" : ":" + port);
        } catch (Exception invalid) { return "网址"; }
    }
}
