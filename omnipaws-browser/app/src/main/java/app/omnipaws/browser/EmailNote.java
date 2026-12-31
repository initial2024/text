package app.omnipaws.browser;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.function.Consumer;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Manual label only. Never consumed by navigation, login, scripts or suggestions. */
final class EmailNote {
    private final Path file;
    private final Spaces registry;
    private final Spaces.Lease lease;
    private final byte[] scope;
    private byte[] prior;

    EmailNote(File root, Spaces registry, Spaces.Lease lease) throws IOException {
        this.registry = registry;
        this.lease = lease;
        String id = lease.entry.id;
        if (!id.matches("[0-9a-f]{32}")) throw new IOException();
        file = root.toPath().resolve("note-" + id);
        scope = ("OmniPaws/email/v1/" + id).getBytes(StandardCharsets.UTF_8);
        registry.whileActive(lease, () -> prior = snapshot());
    }

    static boolean valid(String note) {
        if (note == null || note.length() > 254) return false;
        int split = note.indexOf('@');
        if (split <= 0 || split == note.length() - 1 || note.lastIndexOf('@') != split) return false;
        for (int i = 0; i < note.length();) {
            int c = note.codePointAt(i);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c) ||
                    Character.getType(c) == Character.SURROGATE || Character.getType(c) == Character.FORMAT)
                return false;
            i += Character.charCount(c);
        }
        return true;
    }

    boolean present() { return prior != null; }

    private byte[] snapshot() throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 1024)
            throw new IOException();
        return Files.readAllBytes(file);
    }

    private void current() throws IOException {
        if (!Arrays.equals(prior, snapshot())) throw new IOException("note changed");
    }

    void deliver(SecretKey key, Consumer<String> use) throws IOException, GeneralSecurityException {
        if (!present() || prior.length < 32 || prior[0] != 1) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, prior, 1, 12));
        cipher.updateAAD(scope);
        byte[] bytes = cipher.doFinal(prior, 13, prior.length - 13);
        try {
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (!valid(text)) throw new IOException();
            // The final delivery (including an explicit copy) cannot race a space activation.
            registry.whileActive(lease, () -> { current(); use.accept(text); });
        } finally { Arrays.fill(bytes, (byte)0); }
    }

    void remove() throws IOException {
        if (!present()) throw new IOException("no note");
        registry.whileActive(lease, () -> {
            current();
            Files.delete(file);
        });
    }

    void save(SecretKey key, String note) throws IOException, GeneralSecurityException {
        if (!valid(note)) throw new IOException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(scope);
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != 12) throw new IOException();
        byte[] bytes = note.getBytes(StandardCharsets.UTF_8);
        byte[] ciphertext;
        try { ciphertext = cipher.doFinal(bytes); }
        finally { Arrays.fill(bytes, (byte)0); }
        Path tmp = Files.createTempFile(file.getParent(), "note", ".new");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp.toFile())) {
                out.write(1);
                out.write(iv);
                out.write(ciphertext);
                out.getFD().sync();
            }
            registry.whileActive(lease, () -> {
                current();
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            });
        } finally { Files.deleteIfExists(tmp); }
    }
}
