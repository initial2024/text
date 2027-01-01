package app.omnipaws.browser;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class FileChecks {
    private static int checks;
    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("failed at " + (checks + 1));
        checks++;
    }
    private interface Operation { void run() throws Exception; }
    private static void deny(Operation op) throws Exception {
        try { op.run(); }
        catch (IOException | CancellationException expected) { checks++; return; }
        throw new AssertionError("not rejected " + (checks + 1));
    }
    private static final byte[] PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
    private static final byte[] TEXT = "OmniPaws synthetic upload\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);

    public static void main(String[] args) throws Exception {
        check(Arrays.equals(UploadPolicy.types(new String[]{".png, IMAGE/JPEG", "image/jpeg", ".txt"}),
                new String[]{"image/png","image/jpeg","text/plain"}));
        check(UploadPolicy.types(new String[]{"image/*"})[0].equals("image/*"));
        check(UploadPolicy.types(new String[]{"\n../../path", "file://example.invalid"})[0].equals("*/*"));
        check(UploadPolicy.types(new String[]{".pdf", "*/*"})[0].equals("*/*"));
        check(UploadPolicy.types(null)[0].equals("*/*"));
        List<String> selected = Arrays.asList("image", "text");
        check(UploadPolicy.selected(selected, true, v -> true));
        check(!UploadPolicy.selected(selected, false, v -> true));
        check(!UploadPolicy.selected(selected, true, "image"::equals));
        check(!UploadPolicy.selected(Arrays.asList("image", "image"), true, v -> true));
        check(!UploadPolicy.selected(Arrays.asList("image", null), true, v -> true));
        check(!UploadPolicy.selected(Collections.emptyList(), true, v -> true));
        List<String> many = new ArrayList<>();
        for (int i = 0; i < UploadPolicy.LIMIT; i++) many.add("file" + i);
        check(UploadPolicy.selected(many, true, v -> true));
        many.add("overflow");
        check(!UploadPolicy.selected(many, true, v -> true));

        String url = "https://synthetic.invalid/page";
        PageGate gate = new PageGate(100);
        int nativeCode = gate.localCode(gate.stamp());
        check(nativeCode == 100);
        gate.visible(url);
        long original = gate.stamp();
        int first = gate.reserve(original, url);
        check(first > nativeCode && gate.launch(first, original, url));
        check(gate.localCode(original) == 0);
        check(!gate.returned(nativeCode, original, url));
        check(gate.returned(first, original, url));
        check(!gate.returned(first, original, url));
        int stale = gate.reserve(original, url);
        check(gate.launch(stale, original, url));
        gate.invalidate();
        gate.visible(url);
        check(!gate.returned(stale, original, url) && gate.localCode(original) == 0);
        int next = gate.sequence();
        gate.close();
        check(gate.localCode(gate.stamp()) == 0);
        PageGate recreated = new PageGate(next);
        check(recreated.localCode(recreated.stamp()) > stale);
        check(new PageGate(65000).localCode(0) == 0);

        File root = Files.createDirectory(Paths.get(args[0])).toFile();
        File cache = Files.createDirectory(root.toPath().resolve("cache")).toFile();
        Spaces registry = new Spaces(root);
        Spaces.Entry a = registry.create("A"), b = registry.create("B");
        Spaces.Lease owner = registry.activate(a);
        DownloadStore originalStore = new DownloadStore(root, () -> cache, registry, owner);
        check(originalStore.list().isEmpty());
        originalStore.save(new ByteArrayInputStream(PNG), PNG.length, () -> true, gate);
        DownloadStore.Item item = originalStore.list().get(0);
        check(item.size == PNG.length && item.time > 0 && item.title().matches("OmniPaws-[a-f0-9]{8}\\.bin"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        originalStore.export(item, bytes, () -> true);
        check(Arrays.equals(bytes.toByteArray(), PNG));
        deny(() -> originalStore.save(new ByteArrayInputStream(PNG), PNG.length + 1, () -> true, gate));
        deny(() -> originalStore.save(new ByteArrayInputStream(PNG), WebPolicy.MAX_BYTES + 1L, () -> true, gate));
        deny(() -> originalStore.save(new ByteArrayInputStream(PNG), -2, () -> true, gate));
        deny(() -> originalStore.save(new ByteArrayInputStream(PNG), -1, () -> false, gate));
        deny(() -> originalStore.export(item, bytes, () -> false));
        Path folder = root.toPath().resolve("downloads-" + a.id);
        try (java.util.stream.Stream<Path> paths = Files.list(folder)) {
            check(paths.count() == 1);
        }
        Path decoy = Files.write(folder.resolve("unfinished.part"), TEXT);
        check(originalStore.list().size() == 1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch ready = new CountDownLatch(1), go = new CountDownLatch(1);
            InputStream paused = new ByteArrayInputStream(TEXT) {
                @Override public int read(byte[] data, int off, int n) {
                    ready.countDown();
                    try { if (!go.await(5, TimeUnit.SECONDS)) throw new AssertionError(); }
                    catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
                    return super.read(data, off, n);
                }
            };
            Future<Boolean> interrupted = pool.submit(() -> {
                try { originalStore.save(paused, -1, () -> true, gate); return false; }
                catch (CancellationException | IOException revoked) { return true; }
            });
            check(ready.await(5, TimeUnit.SECONDS));
            Spaces.Lease foreign = new Spaces(root).activate(b, owner);
            go.countDown();
            check(interrupted.get(5, TimeUnit.SECONDS));
            DownloadStore other = new DownloadStore(root, () -> cache, registry, foreign);
            check(other.list().isEmpty());
            deny(originalStore::list);
            deny(() -> originalStore.export(item, bytes, () -> true));
            deny(() -> other.export(item, bytes, () -> true));
            check(bytes.size() == PNG.length);
            other.save(new ByteArrayInputStream(TEXT), -1, () -> true, gate);
            check(other.list().get(0).size == TEXT.length);

            Spaces reopened = new Spaces(root);
            Spaces.Lease newOwner = reopened.activate(a, foreign);
            DownloadStore reopenedStore = new DownloadStore(root, () -> cache, reopened, newOwner);
            check(reopenedStore.list().size() == 1 && Files.exists(decoy));
            deny(originalStore::list);
            check(reopenedStore.list().get(0).title().equals(item.title()));
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 8; i++) tasks.add(pool.submit(() -> {
                reopenedStore.save(new ByteArrayInputStream(TEXT), -1, () -> true, gate);
                return null;
            }));
            for (Future<?> task : tasks) task.get(5, TimeUnit.SECONDS);
            check(reopenedStore.list().size() == 9);
            AtomicBoolean current = new AtomicBoolean(true);
            OutputStream canceled = new ByteArrayOutputStream() {
                @Override public void write(byte[] b, int o, int n) { current.set(false); }
            };
            deny(() -> reopenedStore.export(item, canceled, current::get));
            Path link = Files.createSymbolicLink(folder.resolve("ffffffffffffffffffffffffffffffff.bin"), decoy);
            deny(reopenedStore::list);
            Files.delete(link);
            Path saved = Files.move(folder, root.toPath().resolve("preserved"));
            Files.createSymbolicLink(folder, saved);
            deny(reopenedStore::list);
            deny(() -> reopenedStore.export(item, bytes, () -> true));
            deny(() -> reopenedStore.save(new ByteArrayInputStream(TEXT), -1, () -> true, gate));
            check(Arrays.equals(TEXT, Files.readAllBytes(saved.resolve("unfinished.part"))));
        } finally { pool.shutdownNow(); }
        System.out.println("FILE_JVM_PASS checks=" + checks +
                " concurrent_saves=8 inputs=PNG+TXT network=NONE android_picker=NOT_TESTED webview=NOT_TESTED");
    }
}
