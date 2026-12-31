package app.omnipaws.browser;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.Stream;
import javax.crypto.*;
import static app.omnipaws.browser.SiteRules.Choice.*;
import static app.omnipaws.browser.SiteRules.Kind.*;

/** Ephemeral synthetic records. No Android keys, network, APKs or external providers. */
public final class PrivacyChecks {
    private static final String PAGE = "https://Site.invalid:443/first";
    private static final String SITE = "https://site.invalid";
    private static final String INPUT = "模拟㊣ Sample-42";
    private static final String NAME = "synthetic-1";
    private static int checks;

    private static void ok(boolean pass, String what) {
        if (!pass) throw new AssertionError(what);
        checks++;
    }

    interface Action { void run() throws Exception; }

    private static void refused(Action a) throws Exception {
        try { a.run(); }
        catch (IOException | GeneralSecurityException rejected) { checks++; return; }
        throw new AssertionError("unexpected acceptance");
    }

    private static void save(VaultRecord record, SecretKey key) throws Exception {
        record.save(record.prepare(key, true), NAME, INPUT, () -> true);
    }

    private static void open(VaultRecord record, SecretKey key) throws Exception {
        char[][] retained = new char[2][];
        record.view(record.prepare(key, false), () -> true, (u, p) -> {
            ok(Arrays.equals(u, NAME.toCharArray()) && Arrays.equals(p, INPUT.toCharArray()), "round trip");
            retained[0] = u;
            retained[1] = p;
        });
        ok(Arrays.equals(retained[0], new char[NAME.length()]) &&
                Arrays.equals(retained[1], new char[INPUT.length()]), "scratch arrays cleared");
    }

    private static List<Path> records(Path root) throws IOException {
        try (Stream<Path> paths = Files.list(root)) {
            return paths.filter(p -> p.getFileName().toString().startsWith("vault-")).toList();
        }
    }

    private static void vault(Path root) throws Exception {
        int start = checks;
        File dir = root.toFile();
        Spaces spaces = new Spaces(dir);
        Spaces.Entry a = spaces.create("One"), b = spaces.create("Two");
        Spaces.Lease first = spaces.activate(a);
        KeyGenerator keys = KeyGenerator.getInstance("AES");
        keys.init(256);
        SecretKey one = keys.generateKey(), two = keys.generateKey();
        refused(() -> new VaultRecord(dir, spaces, first, "http://site.invalid"));
        VaultRecord initial = new VaultRecord(dir, spaces, first, PAGE);
        ok(!initial.exists() && SITE.equals(initial.site), "fresh normalized origin");
        refused(() -> initial.save(initial.prepare(one, true), NAME, "", () -> true));
        refused(() -> initial.save(initial.prepare(one, true), NAME, "q".repeat(513), () -> true));
        refused(() -> initial.save(initial.prepare(one, true), NAME, INPUT, () -> false));
        ok(records(root).isEmpty(), "no plaintext fallback");
        save(initial, one);
        refused(() -> save(initial, one));
        Path file = records(root).get(0);
        byte[] firstBytes = Files.readAllBytes(file);
        ok(firstBytes.length == 1 + 12 + 16 + 4 + 2 * (NAME.length() + INPUT.length()), "bounded record");
        ok(!new String(firstBytes, StandardCharsets.ISO_8859_1).contains(NAME) &&
                !new String(firstBytes, StandardCharsets.ISO_8859_1).contains(SITE), "no plain labels");
        Spaces restart = new Spaces(dir);
        VaultRecord same = new VaultRecord(dir, restart, restart.active(a.slot), SITE + "/elsewhere");
        open(same, one);
        refused(() -> open(same, two));
        refused(() -> same.view(same.prepare(one, false), () -> false, (u,p) -> { throw new AssertionError(); }));
        AtomicInteger turns = new AtomicInteger();
        refused(() -> same.save(same.prepare(one, true), NAME, INPUT, () -> turns.incrementAndGet() == 1));
        ok(Arrays.equals(firstBytes, Files.readAllBytes(file)), "rollback after sealing");
        try (Stream<Path> paths = Files.list(root)) {
            ok(paths.noneMatch(p -> p.getFileName().toString().endsWith(".new")), "temp released");
        }
        VaultRecord otherPort = new VaultRecord(dir, spaces, first, SITE + ":8443/");
        ok(!otherPort.exists() && !new VaultRecord(dir, spaces, first, "https://sub.site.invalid/").exists(),
                "unrelated origins");
        save(otherPort, one);
        Path other = records(root).stream().filter(p -> !p.equals(file)).findFirst().orElseThrow();
        Files.write(other, firstBytes);
        refused(() -> open(new VaultRecord(dir, spaces, first, SITE + ":8443/"), one));
        Spaces.Lease second = spaces.activate(b);
        refused(() -> new VaultRecord(dir, spaces, first, PAGE));
        refused(() -> same.forget(() -> true));
        refused(() -> save(same, one));
        VaultRecord secondSite = new VaultRecord(dir, spaces, second, PAGE);
        ok(!secondSite.exists(), "B cannot see A");
        save(secondSite, two);
        open(new VaultRecord(dir, spaces, second, PAGE), two);
        Path fileB = records(root).stream().filter(p -> !p.equals(file) && !p.equals(other)).findFirst().orElseThrow();
        Files.write(fileB, firstBytes);
        refused(() -> open(new VaultRecord(dir, spaces, second, PAGE), one));
        Spaces.Lease again = spaces.activate(a);
        refused(() -> open(same, one));
        open(new VaultRecord(dir, spaces, again, PAGE), one);

        byte[] tampered = firstBytes.clone();
        tampered[tampered.length - 1] ^= 1;
        for (byte[] invalid : new byte[][]{tampered, new byte[1], new byte[4097]}) {
            Files.write(file, invalid);
            refused(() -> open(new VaultRecord(dir, spaces, again, PAGE), one));
        }
        Files.write(file, firstBytes);
        VaultRecord before = new VaultRecord(dir, spaces, again, PAGE);
        VaultRecord changed = new VaultRecord(dir, spaces, again, PAGE);
        save(changed, one);
        ok(!Arrays.equals(firstBytes, Files.readAllBytes(file)), "fresh enrollment IV");
        refused(() -> before.forget(() -> true));
        refused(() -> open(before, one));
        VaultRecord current = new VaultRecord(dir, spaces, again, PAGE);
        refused(() -> current.forget(() -> false));
        current.forget(() -> true);
        ok(!Files.exists(file) && Files.exists(fileB) && Files.exists(other), "only current record removed");
        refused(() -> save(current, one));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 12; i++) {
                VaultRecord x = new VaultRecord(dir, spaces, again, PAGE);
                VaultRecord y = new VaultRecord(dir, spaces, again, PAGE);
                CyclicBarrier gate = new CyclicBarrier(2);
                List<Future<Boolean>> results = new ArrayList<>();
                for (VaultRecord r : new VaultRecord[]{x,y}) results.add(pool.submit(() -> {
                    gate.await(5, TimeUnit.SECONDS);
                    try { save(r, one); return true; }
                    catch (IOException stale) { return false; }
                }));
                ok(results.get(0).get() ^ results.get(1).get(), "one winning writer");
            }
        } finally { pool.shutdownNow(); }
        open(new VaultRecord(dir, spaces, again, PAGE), one);
        System.out.println("PRIVACY_VAULT checks=" + (checks-start) + " writer_races=12 store=JCA_SYNTHETIC");
    }

    private static void prompts(Path root) throws Exception {
        int start = checks;
        PageGate gate = new PageGate(100);
        ToolGuard guard = new ToolGuard(gate);
        ok(guard.open(PAGE, true) == null, "uncommitted");
        gate.visible(PAGE);
        long stamp = gate.stamp();
        ok(guard.open(PAGE, false) == null, "background");
        ToolGuard.Ticket first = guard.open(PAGE, true);
        ok(first != null && guard.open(PAGE, true) == null && gate.reserve(stamp, PAGE) == 0, "mutual exclusion");
        ok(!guard.take(first, SITE) && guard.take(first, PAGE) && !guard.take(first, PAGE), "single completion");
        guard.dismiss(first);
        int code = gate.reserve(stamp, PAGE);
        ok(code != 0 && guard.open(PAGE, true) == null, "picker excludes tool");
        ok(!gate.returned(code, stamp, PAGE) && !gate.launch(code+1, stamp, PAGE), "unsolicited results");
        ok(gate.launch(code, stamp, PAGE) && !gate.launch(code, stamp, PAGE), "launch once");
        ok(!gate.returned(code+1, stamp, PAGE) && gate.returned(code, stamp, PAGE) &&
                !gate.returned(code, stamp, PAGE), "return once");
        int old = gate.reserve(stamp, PAGE);
        ok(gate.launch(old, stamp, PAGE), "valid second launch");
        gate.invalidate();
        gate.visible(PAGE);
        ok(!gate.returned(old, stamp, PAGE), "reload discards picker");
        ToolGuard.Ticket newer = guard.open(PAGE, true);
        guard.dismiss(first);
        ok(guard.live(newer, PAGE) && !guard.take(first, PAGE), "old close cannot affect new session");
        gate.history(SITE+"/hash");
        ok(!guard.live(newer, SITE+"/hash"), "history");
        guard.dismiss(newer);
        gate.visible(PAGE);
        ToolGuard.Ticket paused = guard.open(PAGE, true);
        guard.dismiss(paused);
        ok(!guard.take(paused, PAGE), "late biometric or selection after pause");
        for (int i = 0; i < 1000; i++) {
            ToolGuard.Ticket operation = guard.open(PAGE, true);
            if (operation == null) throw new AssertionError("leaked reservation");
            guard.dismiss(operation);
        }
        ok(!guard.busy() && gate.reserve(gate.stamp(), PAGE) != 0, "released after repeated dismiss");
        gate.close();
        ok(guard.open(PAGE, true) == null, "destroyed");

        Spaces registry = new Spaces(root.toFile());
        Spaces.Lease active = registry.active(1);
        SiteRules rules = new SiteRules(root.toFile(), active.entry.id);
        Set<SiteRules.Kind> camera = EnumSet.of(CAMERA);
        SiteRules.Prompt multi = rules.ask(PAGE, SITE, EnumSet.of(CAMERA, MICROPHONE), 1);
        SiteRules.Prompt block = rules.ask(PAGE, SITE, camera, 1);
        ok(!rules.decide(block, BLOCK, registry, active, () -> true, () -> false), "record explicit block");
        ok(!rules.decide(multi, REMEMBER, registry, active, () -> true, () -> true) && rules.list().size() == 1, "late mixed grant");
        ok(rules.ask(PAGE, SITE, EnumSet.of(MICROPHONE, CAMERA), 2) == null, "blocked component");
        SiteRules.Prompt pending = rules.ask(PAGE, SITE, EnumSet.of(MICROPHONE), 2);
        rules.revoke(SiteRules.key(CAMERA, SITE), registry, active, () -> true);
        ok(!rules.decide(pending, ONCE, registry, active, () -> true, () -> true), "revoked while pending");
        ok(rules.list().isEmpty(), "no revival");
        ok(PageSelection.previewable("Sign in") && PageSelection.previewable("中\n英"), "preview");
        for (String bad : new String[]{null, " ", "x".repeat(2001), "\u202eabc", "x\0", "\ud800"})
            ok(!PageSelection.previewable(bad), "unsafe preview");
        System.out.println("PRIVACY_PROMPTS checks=" + (checks-start) + " dismiss_cycles=1000");
    }

    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        vault(root);
        prompts(root);
        Files.writeString(root.resolve("selection.js"), PageSelection.SCRIPT);
        System.out.println("PRIVACY_JVM_PASS checks=" + checks + " keystore=NOT_TESTED android=NOT_TESTED");
    }
}
