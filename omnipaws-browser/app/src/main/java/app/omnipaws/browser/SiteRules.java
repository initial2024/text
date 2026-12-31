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
    interface BeforePublish { void run() throws IOException; }
    private final BeforePublish beforePublish;

    SiteRules(File directory, String id) {
        this(directory, id, () -> {});
    }

    // Test seam runs after a complete temporary write and before acquiring the lease lock.
    SiteRules(File directory, String id, BeforePublish beforePublish) {
        if (!id.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("bad space");
        space = id;
        folder = directory.toPath();
        file = folder.resolve("permissions-" + id);
        this.beforePublish = Objects.requireNonNull(beforePublish);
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

    private Path stage(Properties rows) throws IOException {
        rows.setProperty(VERSION, UUID.randomUUID().toString());
        if (rows.size() > LIMIT + 1) throw new IOException("permission limit");
        Path tmp = Files.createTempFile(folder, "permission-", ".new");
        boolean ready = false;
        try {
            try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                rows.store(out, null);
                out.getFD().sync();
            }
            if (Files.size(tmp) > 131072) throw new IOException("permission size");
            ready = true;
            return tmp;
        } finally {
            if (!ready) Files.deleteIfExists(tmp);
        }
    }

    private boolean bound(Spaces registry, Spaces.Lease lease) {
        return registry != null && lease != null && space.equals(lease.entry.id);
    }

    // Lock order is SiteRules.LOCK -> Spaces lease lock. The supplied predicate must
    // only inspect local lifecycle/document state and OS permissions, never Spaces.
    private boolean publish(Properties rows, String revision, Spaces registry,
                            Spaces.Lease lease, BooleanSupplier allowed) throws IOException {
        Path tmp = stage(rows);
        try {
            beforePublish.run();
            boolean[] committed = {false};
            registry.whileActive(lease, () -> {
                if (!revision.equals(read().getProperty(VERSION, "")) || !allowed.getAsBoolean()) return;
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                committed[0] = true;
            });
            return committed[0];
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

    void revoke(String key, Spaces registry, Spaces.Lease lease,
                BooleanSupplier localLive) throws IOException {
        synchronized (LOCK) {
            if (!bound(registry, lease) || !localLive.getAsBoolean()) throw new IOException("expired revocation");
            Properties rows = read();
            String revision = rows.getProperty(VERSION, "");
            rows.remove(key);
            // Invalidate even an open prompt with no previous record, but only
            // publish while the originating space still owns its exact lease.
            if (!publish(rows, revision, registry, lease, localLive))
                throw new IOException("expired revocation");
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
    boolean decide(Prompt prompt, Choice choice, Spaces registry, Spaces.Lease lease,
                   BooleanSupplier localLive, BooleanSupplier system) throws IOException {
        synchronized (LOCK) {
            if (prompt == null || prompt.used || !space.equals(prompt.space) || !bound(registry, lease)) return false;
            prompt.used = true;
            if (choice == null || choice == Choice.DENY || !localLive.getAsBoolean()) return false;
            Properties rows = read();
            if (!prompt.revision.equals(rows.getProperty(VERSION, ""))) return false;
            BooleanSupplier allowed = () -> localLive.getAsBoolean() &&
                    (choice == Choice.BLOCK || system.getAsBoolean());
            if (!allowed.getAsBoolean()) return false;
            if (choice == Choice.REMEMBER || choice == Choice.BLOCK) {
                for (Kind kind : prompt.kinds) rows.setProperty(key(kind, prompt.origin), choice.name());
                return publish(rows, prompt.revision, registry, lease, allowed) && choice != Choice.BLOCK;
            }
            boolean[] approved = {false};
            registry.whileActive(lease, () -> approved[0] =
                    prompt.revision.equals(read().getProperty(VERSION, "")) && allowed.getAsBoolean());
            return approved[0];
        }
    }
}
