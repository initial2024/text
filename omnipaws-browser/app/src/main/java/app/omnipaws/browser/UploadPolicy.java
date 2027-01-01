package app.omnipaws.browser;

import java.util.*;
import java.util.function.Predicate;

/** The website can narrow the picker hint. It never supplies a URI or a permission. */
final class UploadPolicy {
    static final int LIMIT = 10;
    private UploadPolicy() {}

    static String[] types(String[] requested) {
        Set<String> values = new LinkedHashSet<>();
        if (requested != null && requested.length <= 32) for (String group : requested) {
            if (group == null || group.length() > 512) continue;
            for (String part : group.split(",")) {
                String type = part.trim().toLowerCase(Locale.ROOT);
                switch (type) {
                    case "*/*": return new String[]{"*/*"};
                    case ".jpeg": case ".jpg": type = "image/jpeg"; break;
                    case ".png": type = "image/png"; break;
                    case ".webp": type = "image/webp"; break;
                    case ".heic": type = "image/heic"; break;
                    case ".gif": type = "image/gif"; break;
                    case ".txt": type = "text/plain"; break;
                    case ".csv": type = "text/csv"; break;
                    case ".pdf": type = "application/pdf"; break;
                    case ".zip": type = "application/zip"; break;
                    case ".doc": type = "application/msword"; break;
                    case ".docx": type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; break;
                    case ".xlsx": type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"; break;
                    default:
                        if (!type.matches("[a-z0-9]{1,32}/([a-z0-9][a-z0-9+._-]{0,95}|\\*)")) continue;
                }
                values.add(type);
                if (values.size() > 32) return new String[]{"*/*"};
            }
        }
        if (values.isEmpty()) values.add("*/*");
        return values.toArray(new String[0]);
    }

    static <T> boolean selected(List<T> uris, boolean multiple, Predicate<T> allowed) {
        if (uris.isEmpty() || uris.size() > (multiple ? LIMIT : 1)) return false;
        Set<T> seen = new HashSet<>();
        for (T uri : uris)
            if (uri == null || !seen.add(uri) || !allowed.test(uri)) return false;
        return true;
    }
}
