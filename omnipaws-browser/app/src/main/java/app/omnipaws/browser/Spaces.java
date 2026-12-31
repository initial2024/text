package app.omnipaws.browser;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import java.util.regex.Pattern;

/** One small, private registry. No URLs, cookies, passwords or page state. */
final class Spaces {
    static final int LIMIT = 8;
    private static final int MAGIC = 0x50415701;
    private static final Pattern TOKEN = Pattern.compile("[a-f0-9]{32}");
    private static final Object MONITOR = new Object();
    private final Path root, data, marker;
    private final Replace replace;
    interface Replace { void move(Path from, Path to) throws IOException; }

    Spaces(File folder) {
        this(folder, (from, to) -> Files.move(from, to,
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING));
    }

    Spaces(File folder, Replace replace) {
        root = folder.toPath();
        data = root.resolve("spaces.v1");
        marker = root.resolve("registered");
        this.replace = replace;
    }

    static final class Entry {
        final int slot;
        final String id, name;
        Entry(int slot, String id, String name) {
            this.slot = slot;
            this.id = id;
            this.name = name;
        }
        String suffix() { return "paws_" + slot + "_" + id; }
        boolean same(Entry e) { return e != null && slot == e.slot && id.equals(e.id); }
    }

    static final class Lease {
        final Entry entry;
        final String ticket;
        Lease(Entry entry, String ticket) { this.entry = entry; this.ticket = ticket; }
    }

    private static final class State {
        final List<Entry> entries = new ArrayList<>();
        Lease active;
        Entry at(int slot) {
            return slot > 0 && slot <= entries.size() ? entries.get(slot - 1) : null;
        }
    }

    static int processSlot(String pkg, String process) {
        for (int i = 1; i <= LIMIT; i++) if ((pkg + ":space" + i).equals(process)) return i;
        return 0;
    }

    private static String fresh() { return UUID.randomUUID().toString().replace("-", ""); }

    static String label(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.length() > 24) return null;
        for (int i = 0; i < s.length();) {
            int c = s.codePointAt(i);
            if (Character.isISOControl(c) || Character.getType(c) == Character.FORMAT ||
                    Character.getType(c) == Character.SURROGATE || c == 0x2028 || c == 0x2029) return null;
            i += Character.charCount(c);
        }
        return s;
    }

    List<Entry> list() throws IOException {
        return locked(s -> Collections.unmodifiableList(s.entries));
    }

    Map<Entry, String> categories() throws IOException {
        return locked(s -> {
            Map<Entry, String> rows = new LinkedHashMap<>();
            for (Entry entry : s.entries) {
                String group;
                try { group = readCategory(entry); }
                catch (IOException | RuntimeException unavailable) { group = null; }
                rows.put(entry, group);
            }
            return Collections.unmodifiableMap(rows);
        });
    }

    static boolean validCategory(String id) {
        return id != null && Arrays.asList("deepseek", "glm", "chatgpt", "grok", "claude", "general").contains(id);
    }

    Entry create(String name) throws IOException { return create(name, "general"); }

    Entry create(String name, String group) throws IOException {
        String value = label(name);
        if (value == null || !validCategory(group)) throw new IllegalArgumentException("invalid presentation");
        return locked(s -> {
            if (s.entries.size() >= LIMIT) throw new IllegalStateException("full");
            String id = fresh();
            for (Entry e : s.entries) {
                if (e.name.equalsIgnoreCase(value)) throw new IllegalArgumentException("duplicate");
                if (e.id.equals(id)) throw new IOException("identity collision");
            }
            Entry e = new Entry(s.entries.size() + 1, id, value);
            s.entries.add(e);
            commit(s);
            // Separate presentation data; if writing it fails, the already registered
            // space remains usable as general. Never recycle or reset that entry.
            if (!"general".equals(group)) writeCategory(e, group);
            return e;
        });
    }

    Entry rename(Entry entry, String name) throws IOException {
        String value = label(name);
        if (value == null) throw new IllegalArgumentException("invalid name");
        return locked(s -> {
            Entry current = requireEntry(s, entry);
            if (!entry.name.equals(current.name)) throw new IOException("name changed");
            if (value.equals(current.name)) return current;
            for (Entry e : s.entries)
                if (!e.same(current) && e.name.equalsIgnoreCase(value))
                    throw new IllegalArgumentException("duplicate");
            Entry updated = new Entry(current.slot, current.id, value);
            s.entries.set(current.slot - 1, updated);
            if (s.active != null && s.active.entry.same(current))
                s.active = new Lease(updated, s.active.ticket);
            commit(s);
            return updated;
        });
    }

    void categorize(Entry requested, String expected, String group) throws IOException {
        if (!validCategory(group)) throw new IllegalArgumentException("invalid category");
        locked(s -> {
            Entry entry = requireEntry(s, requested);
            String current;
            try { current = readCategory(entry); }
            catch (IOException | RuntimeException damaged) { current = null; }
            if (!Objects.equals(expected, current)) throw new IOException("category changed");
            if (!group.equals(current)) writeCategory(entry, group);
            return null;
        });
    }

    String category(Lease lease) throws IOException {
        return locked(s -> {
            if (lease == null || s.active == null || !s.active.ticket.equals(lease.ticket) ||
                    !s.active.entry.same(lease.entry)) throw new IOException("expired lease");
            return readCategory(s.active.entry);
        });
    }

    private Entry requireEntry(State s, Entry entry) throws IOException {
        if (entry == null || !entry.same(s.at(entry.slot))) throw new IOException("registration changed");
        return s.at(entry.slot);
    }

    // Category never becomes part of the persisted browser identity or storage suffix.
    private Path categoryPath(Entry entry) { return root.resolve("space-category-" + entry.id); }

    private String readCategory(Entry entry) throws IOException {
        Path path = categoryPath(entry);
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return "general";
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 32)
            throw new IOException("category unavailable");
        String group = new String(Files.readAllBytes(path), StandardCharsets.US_ASCII);
        if (!validCategory(group)) throw new IOException("invalid category");
        return group;
    }

    private void writeCategory(Entry entry, String group) throws IOException {
        Path path = categoryPath(entry);
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS) &&
                !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("category unavailable");
        Path tmp = Files.createTempFile(root, "category-", ".new");
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp.toFile())) {
                stream.write(group.getBytes(StandardCharsets.US_ASCII));
                stream.getFD().sync();
            }
            replace.move(tmp, path);
        } finally { Files.deleteIfExists(tmp); }
    }

    Lease activate(Entry entry) throws IOException { return activate(entry, null); }

    Lease activate(Entry entry, Lease previous) throws IOException {
        return locked(s -> {
            if (previous != null && (s.active == null || !s.active.ticket.equals(previous.ticket) ||
                    !s.active.entry.same(previous.entry))) throw new IOException("expired selection");
            if (!entry.same(s.at(entry.slot))) throw new IOException("registration changed");
            s.active = new Lease(s.at(entry.slot), fresh());
            commit(s);
            return s.active;
        });
    }

    Lease active(int slot) throws IOException {
        return locked(s -> s.active != null && s.active.entry.slot == slot ? s.active : null);
    }

    boolean current(Lease lease) {
        if (lease == null) return false;
        try {
            Lease now = active(lease.entry.slot);
            return now != null && now.entry.same(lease.entry) && now.ticket.equals(lease.ticket);
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    interface OwnedAction { void run() throws IOException; }

    // Serialize vault commits with switches in the launcher process. Never re-enter locked().
    void whileActive(Lease lease, OwnedAction action) throws IOException {
        locked(s -> {
            if (lease == null || s.active == null || !s.active.ticket.equals(lease.ticket) ||
                    !s.active.entry.same(lease.entry)) throw new IOException("expired lease");
            action.run();
            return null;
        });
    }

    void retire(Lease lease) throws IOException {
        if (lease == null) return;
        locked(s -> {
            if (s.active != null && s.active.ticket.equals(lease.ticket) &&
                    s.active.entry.same(lease.entry)) {
                s.active = null;
                commit(s);
            }
            return null;
        });
    }

    private interface Operation<T> { T run(State state) throws IOException; }

    private <T> T locked(Operation<T> action) throws IOException {
        synchronized (MONITOR) {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw new IOException("no private directory");
            try (FileChannel channel = FileChannel.open(root.resolve("spaces.lock"),
                     StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                 FileLock ignored = channel.lock()) {
                return action.run(read());
            }
        }
    }

    private State read() throws IOException {
        State state = new State();
        if (Files.notExists(data, LinkOption.NOFOLLOW_LINKS) &&
                Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return state;
        if (!Files.isRegularFile(data, LinkOption.NOFOLLOW_LINKS) || Files.size(data) > 4096)
            throw new IOException("registry unavailable");
        byte[] bytes = Files.readAllBytes(data);
        if (bytes.length < 10) throw new IOException("truncated registry");
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length - 4);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != MAGIC) throw new IOException("unknown schema");
            int n = in.readUnsignedByte();
            if (n == 0 || n > LIMIT) throw new IOException("bad count");
            for (int slot = 1; slot <= n; slot++) {
                String id = in.readUTF(), name = in.readUTF();
                if (!TOKEN.matcher(id).matches() || !name.equals(label(name))) throw new IOException("bad entry");
                for (Entry e : state.entries) if (e.id.equals(id) || e.name.equalsIgnoreCase(name))
                    throw new IOException("duplicate entry");
                state.entries.add(new Entry(slot, id, name));
            }
            int active = in.readUnsignedByte();
            if (active != 0) {
                String ticket = in.readUTF();
                if (active > n || !TOKEN.matcher(ticket).matches()) throw new IOException("bad lease");
                state.active = new Lease(state.at(active), ticket);
            }
            if (in.readInt() != (int) crc.getValue() || in.read() != -1) throw new IOException("bad checksum");
        }
        return state;
    }

    private void commit(State s) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buffer);
        out.writeInt(MAGIC);
        out.writeByte(s.entries.size());
        for (Entry entry : s.entries) {
            out.writeUTF(entry.id);
            out.writeUTF(entry.name);
        }
        out.writeByte(s.active == null ? 0 : s.active.entry.slot);
        if (s.active != null) out.writeUTF(s.active.ticket);
        CRC32 crc = new CRC32();
        crc.update(buffer.toByteArray());
        out.writeInt((int) crc.getValue());
        Path tmp = Files.createTempFile(root, "spaces-", ".new");
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp.toFile())) {
                buffer.writeTo(stream);
                stream.getFD().sync();
            }
            replace.move(tmp, data);
        } finally {
            Files.deleteIfExists(tmp);
        }
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) Files.createFile(marker);
    }
}
