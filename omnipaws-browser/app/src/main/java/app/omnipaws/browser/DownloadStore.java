package app.omnipaws.browser;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Only complete files in the current registered space are visible. No site-provided paths or URLs. */
final class DownloadStore {
    private final Path root, dir;
    private final Spaces registry;
    private final Spaces.Lease lease;

    static final class Item {
        private final String owner, key;
        final long time, size;
        private Item(String owner, String key, BasicFileAttributes info) {
            this.owner = owner;
            this.key = key;
            size = info.size();
            time = info.lastModifiedTime().toMillis();
        }
        String title() { return "OmniPaws-" + key.substring(0, 8) + ".bin"; }
    }

    DownloadStore(File base, Spaces registry, Spaces.Lease lease) {
        this.registry = registry;
        this.lease = lease;
        if (!lease.entry.id.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("invalid id");
        root = base.toPath();
        dir = root.resolve("downloads-" + lease.entry.id);
    }

    private boolean ready(boolean create) throws IOException {
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("private root");
        if (Files.notExists(dir, LinkOption.NOFOLLOW_LINKS)) {
            if (!create) return false;
            Files.createDirectory(dir);
        }
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) throw new IOException("private folder");
        return true;
    }

    private Item inspect(Path path) throws IOException {
        String name = path.getFileName().toString();
        if (!name.matches("[a-f0-9]{32}\\.bin") || !dir.equals(path.getParent())) throw new IOException("name");
        BasicFileAttributes info = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!info.isRegularFile() || info.size() > WebPolicy.MAX_BYTES) throw new IOException("unsafe file");
        return new Item(lease.entry.id, name, info);
    }

    List<Item> list() throws IOException {
        List<Item> files = new ArrayList<>();
        registry.whileActive(lease, () -> {
            if (!ready(false)) return;
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*.bin")) {
                for (Path path : stream) files.add(inspect(path));
            }
        });
        files.sort(Comparator.comparingLong((Item item) -> item.time).reversed().thenComparing(item -> item.key));
        return files;
    }

    // local must never re-enter the registry. Only the atomic publish runs under both locks.
    void save(InputStream in, long expected, BooleanSupplier local, Object cancelLock) throws IOException {
        registry.whileActive(lease, () -> {
            if (!local.getAsBoolean()) throw new IOException("cancelled");
            ready(true);
        });
        Path tmp = Files.createTempFile(dir, "incoming-", ".part");
        try {
            try (FileChannel out = FileChannel.open(tmp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                WebPolicy.copy(in, Channels.newOutputStream(out), expected,
                        () -> local.getAsBoolean() && registry.current(lease));
                out.force(true);
            }
            registry.whileActive(lease, () -> {
                synchronized (cancelLock) {
                    if (!local.getAsBoolean() || !ready(false) ||
                            !Files.isRegularFile(tmp, LinkOption.NOFOLLOW_LINKS)) throw new IOException("cancelled");
                    Path target = dir.resolve(UUID.randomUUID().toString().replace("-", "") + ".bin");
                    if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("collision");
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                }
            });
        } finally {
            // Never sweep a directory, remove old files, or follow a replaced directory link.
            if (ready(false)) Files.deleteIfExists(tmp);
        }
    }

    void export(Item item, OutputStream out, BooleanSupplier local) throws IOException {
        if (item == null || !lease.entry.id.equals(item.owner) || !registry.current(lease)
                || !local.getAsBoolean() || !ready(false)) throw new IOException("expired selection");
        Path file = dir.resolve(item.key);
        Item now = inspect(file);
        if (now.size != item.size || now.time != item.time) throw new IOException("modified");
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            WebPolicy.copy(in, out, item.size, () -> local.getAsBoolean() && registry.current(lease));
        }
    }
}
