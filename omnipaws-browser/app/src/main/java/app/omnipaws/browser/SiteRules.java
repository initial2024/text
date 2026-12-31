package app.omnipaws.browser;

import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Each ID belongs to one fixed WebView process. Transactions are serialized within that process. */
final class SiteRules {
    enum Kind { CAMERA, MICROPHONE, LOCATION }
    enum Choice { ONCE, REMEMBER, BLOCK, DENY }
    private static final Object LOCK = new Object();
    private static final String VERSION = "revision";
    private static final int LIMIT = 256;
    private final Path folder, file;
    private final String space;

    SiteRules(File directory, String id) {
        if (!id.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("bad space");
        space = id;
        folder = directory.toPath();
        file = folder.resolve("permissions-" + id);
    }

    static final class Prompt {
        final String space, origin, page, revision;
        final long generation;
        final Set<Kind> kinds;
        final boolean remembered;
        private boolean used;

        private Prompt(String id, String site, String page, String rev, long generation,
                       Set<Kind> kinds, boolean remembered) {
            space = id;
            origin = site;
            this.page = page;
            revision = rev;
            this.generation = generation;
            this.kinds = Collections.unmodifiableSet(EnumSet.copyOf(kinds));
            this.remembered = remembered;
        }
    }

    static String key(Kind kind, String origin) { return kind.name() + " " + origin; }

    private Properties read() throws IOException {
        Properties rows = new Properties();
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return rows;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 131072)
            throw new IOException("rules unavailable");
        try (InputStream in = Files.newInputStream(file)) { rows.load(in); }
        if (!rows.getProperty(VERSION, "").matches("[0-9a-f-]{36}") || rows.size() > LIMIT + 1)
            throw new IOException("invalid rules");
        for (String name : rows.stringPropertyNames()) {
            if (VERSION.equals(name)) continue;
            int split = name.indexOf(' ');
            if (split < 1) throw new IOException("invalid key");
            Kind.valueOf(name.substring(0, split));
            String origin = name.substring(split + 1);
            if (!origin.equals(WebPolicy.origin(origin))) throw new IOException("invalid origin");
            String choice = rows.getProperty(name);
            if (!"BLOCK".equals(choice) && !"REMEMBER".equals(choice)) throw new IOException("bad choice");
        }
        return rows;
    }

    private void commit(Properties rows) throws IOException {
        rows.setProperty(VERSION, UUID.randomUUID().toString());
        if (rows.size() > LIMIT + 1) throw new IOException("permission limit");
        Path tmp = Files.createTempFile(folder, "permission-", ".new");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                rows.store(out, null);
                out.getFD().sync();
            }
            if (Files.size(tmp) > 131072) throw new IOException("permission size");
            Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    Map<String, String> list() throws IOException {
        synchronized (LOCK) {
            Properties rows = read();
            Map<String, String> result = new TreeMap<>();
            for (String k : rows.stringPropertyNames())
                if (!k.equals(VERSION)) result.put(k, rows.getProperty(k));
            return result;
        }
    }

    void revoke(String key) throws IOException {
        synchronized (LOCK) {
            Properties rows = read();
            rows.remove(key);
            commit(rows); // Invalidate even an open prompt with no previous record.
        }
    }

    Prompt ask(String page, String requester, Set<Kind> kinds, long generation) throws IOException {
        String site = WebPolicy.origin(requester);
        if (site == null || !site.equals(WebPolicy.origin(page)) || kinds.isEmpty()) return null;
        URI uri = URI.create(requester);
        if ((!uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/")) ||
                uri.getRawQuery() != null || uri.getRawFragment() != null) return null;
        synchronized (LOCK) {
            Properties rows = read();
            boolean all = true;
            for (Kind kind : kinds) {
                String value = rows.getProperty(key(kind, site));
                if ("BLOCK".equals(value)) return null;
                all &= "REMEMBER".equals(value);
            }
            return new Prompt(space, site, page, rows.getProperty(VERSION, ""), generation, kinds, all);
        }
    }

    // A remembered sensitive grant still needs an explicit current click and OS permission.
    boolean decide(Prompt prompt, Choice choice, BooleanSupplier live, BooleanSupplier system)
            throws IOException {
        synchronized (LOCK) {
            if (prompt == null || prompt.used || !space.equals(prompt.space)) return false;
            prompt.used = true;
            if (choice == null || choice == Choice.DENY || !live.getAsBoolean()) return false;
            Properties rows = read();
            if (!prompt.revision.equals(rows.getProperty(VERSION, ""))) return false;
            if (choice != Choice.BLOCK && !system.getAsBoolean()) return false;
            if (choice == Choice.REMEMBER || choice == Choice.BLOCK) {
                for (Kind kind : prompt.kinds) rows.setProperty(key(kind, prompt.origin), choice.name());
                if (!live.getAsBoolean()) return false;
                commit(rows);
            }
            return choice != Choice.BLOCK && live.getAsBoolean() && system.getAsBoolean();
        }
    }
}
