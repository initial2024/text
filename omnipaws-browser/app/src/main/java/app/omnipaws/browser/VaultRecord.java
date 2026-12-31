package app.omnipaws.browser;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** One snapshot per manual request. Only the fixed owner process handles an ID. */
final class VaultRecord {
    static final int LIMIT = 512;
    private static final int IV = 12, TAG = 16;
    private static long revision; // guarded by Spaces. Also invalidates absent -> present -> absent.
    final String site;
    private final Spaces registry;
    private final Spaces.Lease lease;
    private final Path file;
    private final byte[] binding;
    private byte[] original;
    private long version;

    VaultRecord(File folder, Spaces spaces, Spaces.Lease active, String page)
            throws IOException, GeneralSecurityException {
        site = WebPolicy.origin(page);
        if (site == null || !active.entry.id.matches("[0-9a-f]{32}")) throw new IOException();
        registry = spaces;
        lease = active;
        binding = ("OmniPaws/v1/" + lease.entry.id + "/" + site).getBytes(StandardCharsets.UTF_8);
        StringBuilder name = new StringBuilder("vault-");
        for (byte b : MessageDigest.getInstance("SHA-256").digest(binding))
            name.append(Integer.toHexString(256 + (b & 255)).substring(1));
        file = folder.toPath().resolve(name.toString());
        registry.whileActive(lease, () -> {
            version = revision;
            original = read();
        });
    }

    boolean exists() { return original != null; }

    private byte[] read() throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4096)
            throw new IOException("invalid record");
        return Files.readAllBytes(file);
    }

    private void check(BooleanSupplier live) throws IOException {
        if (!live.getAsBoolean() || version != revision || !Arrays.equals(original, read()))
            throw new IOException("stale request");
    }

    Cipher prepare(SecretKey key, boolean write) throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        if (write) cipher.init(Cipher.ENCRYPT_MODE, key);
        else {
            if (!exists() || original.length < 1 + IV + TAG + 8 || original[0] != 1)
                throw new IOException("invalid envelope");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG * 8, original, 1, IV));
        }
        return cipher;
    }

    void save(Cipher authorized, CharSequence user, CharSequence secret, BooleanSupplier live)
            throws GeneralSecurityException, IOException {
        int u = user.length(), p = secret.length();
        if (u < 1 || u > LIMIT || p < 1 || p > LIMIT || !live.getAsBoolean()) throw new IOException();
        byte[] iv = authorized.getIV();
        if (iv == null || iv.length != IV) throw new IOException();
        ByteBuffer plain = ByteBuffer.allocate(4 + 2 * (u + p));
        byte[] sealed;
        try {
            plain.putShort((short)u).putShort((short)p);
            for (int i = 0; i < u; i++) plain.putChar(user.charAt(i));
            for (int i = 0; i < p; i++) plain.putChar(secret.charAt(i));
            authorized.updateAAD(binding);
            sealed = authorized.doFinal(plain.array());
        } finally { Arrays.fill(plain.array(), (byte)0); }
        Path tmp = Files.createTempFile(file.getParent(), "sealed-", ".new");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                out.write(1);
                out.write(iv);
                out.write(sealed);
                out.getFD().sync();
            }
            registry.whileActive(lease, () -> {
                check(live);
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                revision++;
            });
        } finally { Files.deleteIfExists(tmp); }
    }

    interface Viewer { void show(char[] user, char[] password); }

    void view(Cipher authorized, BooleanSupplier live, Viewer viewer)
            throws GeneralSecurityException, IOException {
        registry.whileActive(lease, () -> check(live));
        authorized.updateAAD(binding);
        byte[] plain = authorized.doFinal(original, 1 + IV, original.length - 1 - IV);
        try {
            ByteBuffer buf = ByteBuffer.wrap(plain);
            int u = buf.getShort(), p = buf.getShort();
            if (u < 1 || u > LIMIT || p < 1 || p > LIMIT || buf.remaining() != 2 * (u + p))
                throw new IOException();
            char[] user = new char[u], password = new char[p];
            try {
                buf.asCharBuffer().get(user).get(password);
                registry.whileActive(lease, () -> {
                    check(live);
                    viewer.show(user, password);
                });
            } finally {
                Arrays.fill(user, '\0');
                Arrays.fill(password, '\0');
            }
        } finally { Arrays.fill(plain, (byte)0); }
    }

    void forget(BooleanSupplier live) throws IOException {
        registry.whileActive(lease, () -> {
            check(live);
            Files.delete(file);
            revision++;
        });
    }
}
