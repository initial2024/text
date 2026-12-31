package app.omnipaws.browser;

import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import com.sun.management.ThreadMXBean;

/** Synthetic-only registry cost and revocation checks. No network or user files. */
public final class RegistryCostChecks {
    private static final int COUNT = 2 * (WebPolicy.MAX_BYTES / 32768 + 1);
    private static final class Generated extends InputStream {
        int left = WebPolicy.MAX_BYTES;
        long read;
        public int read() { throw new AssertionError("unbuffered"); }
        public int read(byte[] data, int offset, int len) {
            if (left == 0) return -1;
            int n = Math.min(left, len);
            left -= n; read += n; return n;
        }
    }
    private static final class Sink extends OutputStream {
        long written;
        public void write(int value) { throw new AssertionError("unbuffered"); }
        public void write(byte[] data, int offset, int len) { written += len; }
    }
    private static long[] trial(BooleanSupplier probe, ThreadMXBean allocations) throws IOException {
        AtomicInteger count = new AtomicInteger();
        Generated source = new Generated(); Sink sink = new Sink();
        long id = Thread.currentThread().getId();
        long allocated = allocations == null ? -1 : allocations.getThreadAllocatedBytes(id);
        long start = System.nanoTime();
        long n = WebPolicy.copy(source, sink, WebPolicy.MAX_BYTES,
                () -> { count.incrementAndGet(); return probe.getAsBoolean(); });
        long elapsed = System.nanoTime() - start;
        long consumed = allocated < 0 ? -1 : allocations.getThreadAllocatedBytes(id) - allocated;
        if (count.get() != COUNT || n != WebPolicy.MAX_BYTES || sink.written != n || source.read != n)
            throw new AssertionError("changed probe or byte count");
        return new long[]{elapsed, consumed};
    }
    private static void measure(String label, BooleanSupplier probe, ThreadMXBean allocations) throws IOException {
        for (int i = 0; i < 3; i++) trial(probe, allocations);
        long[] times = new long[7], bytes = new long[7];
        for (int i = 0; i < times.length; i++) {
            long[] t = trial(probe, allocations); times[i] = t[0]; bytes[i] = t[1];
        }
        Arrays.sort(times); Arrays.sort(bytes);
        System.out.printf(Locale.ROOT, "REGISTRY_COST %s probes_per_transfer=%d median_ms=%.3f median_thread_alloc_bytes=%d samples=7%n",
                label, COUNT, times[3] / 1e6, bytes[3]);
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createDirectory(Paths.get(args[0]).resolve("registry-cost"));
        Spaces registry = new Spaces(dir.toFile());
        Spaces.Entry a = registry.create("A"), b = registry.create("B");
        for (int i = 2; i < Spaces.LIMIT; i++) registry.create("space" + i);
        Spaces.Lease lease = registry.activate(a);
        java.lang.management.ThreadMXBean base = ManagementFactory.getThreadMXBean();
        ThreadMXBean allocations = base instanceof ThreadMXBean ? (ThreadMXBean) base : null;
        if (allocations != null && allocations.isThreadAllocatedMemorySupported()) {
            try { allocations.setThreadAllocatedMemoryEnabled(true); }
            catch (RuntimeException unavailable) { allocations = null; }
        } else allocations = null;
        measure("constant", () -> true, allocations);
        measure("actual_registry", () -> registry.current(lease), allocations);
        Sink sink = new Sink();
        InputStream switching = new InputStream() {
            int reads;
            public int read() { throw new AssertionError("unbuffered"); }
            public int read(byte[] data, int offset, int len) throws IOException {
                if (++reads == 2) registry.activate(b, lease);
                return len;
            }
        };
        try {
            WebPolicy.copy(switching, sink, -1, () -> registry.current(lease));
            throw new AssertionError("expired owner did not cancel");
        } catch (CancellationException expected) {
            if (sink.written != 32768 || registry.current(lease)) throw new AssertionError("stale write");
        }
        System.out.println("REGISTRY_COST_PASS checks=3 transfer=GENERATED switch_mid_read=PASS network=NONE");
    }
}
