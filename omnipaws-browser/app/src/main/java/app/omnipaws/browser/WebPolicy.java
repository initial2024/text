package app.omnipaws.browser;

import java.io.*;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Pure policy shared by the address bar, navigation, file prompts and exports. */
final class WebPolicy {
    static final int MAX_BYTES = 32 * 1024 * 1024;
    private WebPolicy() {}

    static String address(String input) {
        if (input == null) return null;
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (!s.contains("://")) s = "https://" + s;
        String origin = origin(s);
        if (origin == null) return null;
        URI uri = URI.create(s);
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        return origin + path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery()) +
                (uri.getRawFragment() == null ? "" : "#" + uri.getRawFragment());
    }

    // Clipboard contents never trigger navigation or implicit searches.
    static String paste(String raw) {
        if (raw == null || raw.length() > 8192 || !raw.trim().regionMatches(true, 0, "https://", 0, 8))
            return null;
        return address(raw);
    }

    static String origin(String url) {
        if (url == null || url.length() > 8192 || url.indexOf('\\') >= 0) return null;
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT) return null;
        }
        try {
            URI u = URI.create(url);
            if (!"https".equalsIgnoreCase(u.getScheme()) || u.getRawUserInfo() != null ||
                    u.getHost() == null || u.getRawAuthority().contains("%") ||
                    u.getRawAuthority().endsWith(":") || u.getPort() > 65535 || u.getPort() == 0) return null;
            int port = u.getPort();
            return "https://" + u.getHost().toLowerCase(Locale.ROOT) +
                    (port == -1 || port == 443 ? "" : ":" + port);
        } catch (IllegalArgumentException bad) { return null; }
    }

    static boolean sameOrigin(String page, String target) {
        String site = origin(page);
        return site != null && site.equals(origin(target));
    }

    static long copy(InputStream in, OutputStream out, long expected, BooleanSupplier current)
            throws IOException {
        if (expected > MAX_BYTES || expected < -1) throw new IOException("invalid length");
        // Preserve bounded streaming and the final EOF/ownership check even for an empty file.
        int capacity = expected < 0 ? 32768 : (int)Math.max(1L, Math.min(32768L, expected));
        byte[] buf = new byte[capacity];
        long total = 0;
        while (current.getAsBoolean()) {
            int n = in.read(buf);
            if (!current.getAsBoolean()) break;
            if (n < 0) {
                if (expected != -1 && expected != total) throw new IOException("truncated file");
                return total;
            }
            if (n == 0 || total + n > MAX_BYTES || (expected >= 0 && total + n > expected))
                throw new IOException("invalid size");
            out.write(buf, 0, n);
            total += n;
        }
        throw new CancellationException("owner changed");
    }
}
