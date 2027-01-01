package app.omnipaws.browser;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Only complete files in the current registered space are visible. No site-provided paths or URLs. */
final class DownloadStore {
    private final Path root, dir;
    private final Supplier<File> cacheFolder;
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

    DownloadStore(File base, Supplier<File> cacheDirectory, Spaces registry, Spaces.Lease lease) {
        this.registry = registry;
        this.lease = lease;
        if (!lease.entry.id.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("invalid id");
        root = base.toPath();
        cacheFolder = cacheDirectory;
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
        if (expected < -1 || expected > WebPolicy.MAX_BYTES) throw new IOException("invalid length");
        File folder = cacheFolder.get(); // Resolve private cache only for an explicit private save.
        if (folder == null) throw new IOException("private cache unavailable");
        Path cache = folder.toPath();
        registry.whileActive(lease, () -> {
            if (!local.getAsBoolean()) throw new IOException("cancelled");
            ready(false); // validate an existing download folder; do not create one for a failed transfer
            if (!Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS)) throw new IOException("private cache");
        });
        // Unpublished transfers are disposable. If the OS kills this process, their
        // space is reclaimable cache, not permanent downloads. Never sweep old files.
        Path tmp = Files.createTempFile(cache, "paws-incoming-", ".part");
        try {
            final long copied;
            try (FileChannel out = FileChannel.open(tmp, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                copied = WebPolicy.copy(in, Channels.newOutputStream(out), expected,
                        () -> local.getAsBoolean() && registry.current(lease));
                out.force(true);
            }
            registry.whileActive(lease, () -> {
                synchronized (cancelLock) {
                    if (!local.getAsBoolean() || !Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS) ||
                            !Files.isRegularFile(tmp, LinkOption.NOFOLLOW_LINKS)) throw new IOException("cancelled");
                    if (Files.size(tmp) != copied) throw new IOException("incomplete staging file");
                    ready(true);
                    Path target = dir.resolve(UUID.randomUUID().toString().replace("-", "") + ".bin");
                    if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("collision");
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                }
            });
        } finally {
            // Never sweep a directory, remove old files, or follow a replaced directory link.
            if (Files.isDirectory(cache, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(tmp);
        }
    }

    private Path checkedExport(Item item, BooleanSupplier local) throws IOException {
        if (item == null || !lease.entry.id.equals(item.owner) || !registry.current(lease)
                || !local.getAsBoolean() || !ready(false)) throw new IOException("expired selection");
        Path file = dir.resolve(item.key);
        Item now = inspect(file);
        if (now.size != item.size || now.time != item.time) throw new IOException("modified");
        return file;
    }

    /** Validate the source before a separately user-confirmed destination is opened. */
    void verifyExport(Item item, BooleanSupplier local) throws IOException { checkedExport(item, local); }

    void export(Item item, OutputStream out, BooleanSupplier local) throws IOException {
        Path file = checkedExport(item, local); // repeat after the destination has been opened
        try (InputStream in = Files.newInputStream(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            WebPolicy.copy(in, out, item.size, () -> local.getAsBoolean() && registry.current(lease));
        }
    }
}
