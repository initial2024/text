package app.omnipaws.browser;

import java.io.*;
import java.nio.file.*;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.*;

/** A synthetic delivery sink replaces the OS clipboard. No user or device access. */
public final class NoteChecks {
    private static final String A = "sample.one" + '@' + "example.invalid";
    private static final String B = "sample.two" + '@' + "example.invalid";
    private static int checks;
    private static void ok(boolean value) {
        if (!value) throw new AssertionError("note check " + (checks + 1));
        checks++;
    }

    interface Action { void run() throws Exception; }

    private static void refused(Action action) throws Exception {
        try { action.run(); }
        catch (IOException | GeneralSecurityException expected) { checks++; return; }
        throw new AssertionError("should have failed closed");
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectory(Paths.get(args[0]).resolve("notes"));
        File folder = root.toFile();
        Spaces s = new Spaces(folder);
        Spaces.Entry a = s.create("A"), b = s.create("B");
        Spaces.Lease lease = s.activate(a);
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey keyA = generator.generateKey(), keyB = generator.generateKey();
        AtomicReference<String> sink = new AtomicReference<>();
        EmailNote blank = new EmailNote(folder, s, lease);
        ok(!blank.present());
        refused(() -> blank.deliver(keyA, sink::set));
        for (String bad : new String[]{"", "none", "@", "a@", "@b", A+"@x", "\n"+A,
                "\u202e"+A, A+" ", "a".repeat(255)+A}) refused(() -> blank.save(keyA, bad));
        blank.save(keyA, A);
        refused(() -> blank.save(keyA, B));
        Spaces restarted = new Spaces(folder);
        EmailNote loaded = new EmailNote(folder, restarted, restarted.active(1));
        ok(loaded.present() && sink.get() == null);
        loaded.deliver(keyA, sink::set);
        ok(A.equals(sink.getAndSet(null)));
        refused(() -> loaded.deliver(keyB, sink::set));
        Spaces.Lease next = s.activate(b, lease);
        refused(() -> s.activate(a, lease));
        refused(() -> loaded.deliver(keyA, sink::set));
        refused(() -> loaded.save(keyA, B));
        EmailNote second = new EmailNote(folder, s, next);
        ok(!second.present() && sink.get() == null);
        second.save(keyB, B);
        new EmailNote(folder, s, next).deliver(keyB, sink::set);
        ok(B.equals(sink.getAndSet(null)));
        Path fileA = root.resolve("note-" + a.id), fileB = root.resolve("note-" + b.id);
        byte[] saved = Files.readAllBytes(fileB);
        Files.write(fileB, Files.readAllBytes(fileA));
        refused(() -> new EmailNote(folder, s, next).deliver(keyA, sink::set));
        Files.write(fileB, saved);
        Spaces.Lease back = s.activate(a, next);
        refused(() -> loaded.deliver(keyA, sink::set));
        ok(sink.get() == null);
        new EmailNote(folder, s, back).deliver(keyA, sink::set);
        ok(A.equals(sink.getAndSet(null)));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 16; i++) {
                EmailNote old = new EmailNote(folder, s, back);
                EmailNote competing = new EmailNote(folder, s, back);
                CyclicBarrier together = new CyclicBarrier(2);
                Future<Boolean> left = pool.submit(() -> write(together, old, keyA, A));
                Future<Boolean> right = pool.submit(() -> write(together, competing, keyA, B));
                boolean first = left.get(5, TimeUnit.SECONDS);
                ok(first ^ right.get(5, TimeUnit.SECONDS));
                refused(() -> old.deliver(keyA, sink::set));
                ok(sink.get() == null);
                new EmailNote(folder, s, back).deliver(keyA, sink::set);
                ok((first ? A : B).equals(sink.getAndSet(null)));
            }
            EmailNote delayed = new EmailNote(folder, s, back);
            CountDownLatch release = new CountDownLatch(1);
            Future<Boolean> late = pool.submit(() -> {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError();
                try { delayed.deliver(keyA, sink::set); return true; }
                catch (IOException expired) { return false; }
            });
            Spaces.Lease now = s.activate(b, back);
            release.countDown();
            ok(!late.get(5, TimeUnit.SECONDS) && sink.get() == null);
            s.retire(back);
            ok(s.current(now));
            new EmailNote(folder, s, now).deliver(keyB, sink::set);
            ok(B.equals(sink.get()));
        } finally { pool.shutdownNow(); }
        deleteChecks(root, s, a, b, keyA, keyB);
        ok("https://site.invalid/".equals(WebPolicy.paste(" https://SITE.invalid:443 ")));
        for (String bad : new String[]{A, "example.invalid", "http://site.invalid", "file:///x",
                "javascript:alert(1)", "https://" + A, "x".repeat(8193)}) ok(WebPolicy.paste(bad) == null);
        System.out.println("PRIVACY_NOTE_PASS checks=" + checks + " writer_races=16 delete_races=8 clipboard=SYNTHETIC");
    }

    private static void deleteChecks(Path root, Spaces spaces, Spaces.Entry a, Spaces.Entry b,
                                     SecretKey keyA, SecretKey keyB) throws Exception {
        File folder = root.toFile();
        Path fileA = root.resolve("note-" + a.id), fileB = root.resolve("note-" + b.id);
        byte[] savedB = Files.readAllBytes(fileB);
        Spaces.Lease activeA = spaces.activate(a, spaces.active(b.slot));
        EmailNote prior = new EmailNote(folder, spaces, activeA);
        byte[] before = Files.readAllBytes(fileA);
        ok(prior.present() && Arrays.equals(before, Files.readAllBytes(fileA))); // No delete from snapshot.
        new EmailNote(folder, spaces, activeA).save(keyA, A);
        byte[] updated = Files.readAllBytes(fileA);
        ok(!Arrays.equals(before, updated));
        refused(prior::remove);
        ok(Arrays.equals(updated, Files.readAllBytes(fileA))); // Old confirmation cannot erase an update.

        EmailNote expired = new EmailNote(folder, spaces, activeA);
        Spaces.Lease activeB = spaces.activate(b, activeA);
        refused(expired::remove);
        ok(Arrays.equals(updated, Files.readAllBytes(fileA)) &&
                Arrays.equals(savedB, Files.readAllBytes(fileB)));
        Spaces.Lease current = spaces.activate(a, activeB);
        EmailNote confirmed = new EmailNote(folder, spaces, current);
        // A failed decryption is not a prerequisite to delete. The deletion method
        // takes no key and only compares the ciphertext snapshot under the lease.
        refused(() -> confirmed.deliver(keyB, ignored -> { throw new AssertionError(); }));
        confirmed.remove();
        ok(!Files.exists(fileA) && Arrays.equals(savedB, Files.readAllBytes(fileB)));
        refused(confirmed::remove);
        refused(() -> confirmed.save(keyA, B));
        EmailNote absent = new EmailNote(folder, spaces, current);
        ok(!absent.present());
        refused(absent::remove);
        absent.save(keyA, A);
        ok(Files.exists(fileA));

        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 8; i++) {
                EmailNote baseline = new EmailNote(folder, spaces, current);
                if (!baseline.present()) baseline.save(keyA, A);
                EmailNote removing = new EmailNote(folder, spaces, current);
                EmailNote saving = new EmailNote(folder, spaces, current);
                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<Boolean> removed = workers.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    try { removing.remove(); return true; }
                    catch (IOException stale) { return false; }
                });
                Future<Boolean> written = workers.submit(() -> write(barrier, saving, keyA, B));
                boolean deletionWon = removed.get(5, TimeUnit.SECONDS);
                ok(deletionWon ^ written.get(5, TimeUnit.SECONDS));
                if (deletionWon) ok(!Files.exists(fileA));
                else {
                    AtomicReference<String> value = new AtomicReference<>();
                    new EmailNote(folder, spaces, current).deliver(keyA, value::set);
                    ok(B.equals(value.get()));
                }
                ok(Arrays.equals(savedB, Files.readAllBytes(fileB)));
            }
        } finally { workers.shutdownNow(); }
        Spaces.Lease other = spaces.activate(b, current);
        AtomicReference<String> value = new AtomicReference<>();
        new EmailNote(folder, spaces, other).deliver(keyB, value::set);
        ok(B.equals(value.get()));
    }

    private static boolean write(CyclicBarrier barrier, EmailNote value, SecretKey key, String label)
            throws Exception {
        barrier.await(5, TimeUnit.SECONDS);
        try { value.save(key, label); return true; }
        catch (IOException stale) { return false; }
    }
}
