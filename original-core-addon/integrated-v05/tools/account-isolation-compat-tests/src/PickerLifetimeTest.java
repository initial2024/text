package com.omnigate.integrated;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import static com.omnigate.integrated.ScopeCompatTest.binding;
import static com.omnigate.integrated.ScopeCompatTest.switchDriver;

/** Runs the production picker callbacks with a synthetic resolver, no device or URI access. */
public final class PickerLifetimeTest {
    private static int passed, failed;

    private static void check(boolean ok, String what) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + what);
    }

    static final class Source extends Context {
        int queries, opens, reads, closes;
        Runnable duringType, duringQuery, duringOpen, duringRead, secondRead;
        boolean fail;
        int remaining = 3;

        @Override public String getType(Uri uri) {
            if (duringType != null) duringType.run();
            return "text/plain";
        }
        @Override public Cursor query(Uri u, String[] columns, String s, String[] args, String order) {
            queries++;
            if (duringQuery != null) duringQuery.run();
            return null; // Provider offers no file size.
        }
        @Override public InputStream openInputStream(Uri uri) {
            opens++;
            if (duringOpen != null) duringOpen.run();
            return new InputStream() {
                @Override public int read() { throw new AssertionError("use bounded reads"); }
                @Override public int read(byte[] b, int off, int count) throws IOException {
                    reads++;
                    if (reads == 1 && duringRead != null) duringRead.run();
                    if (reads == 2 && secondRead != null) secondRead.run();
                    if (fail) throw new IOException("synthetic failure");
                    if (remaining == 0) return -1;
                    b[off] = 42;
                    int n = Math.min(count, remaining);
                    remaining -= n;
                    return n;
                }
                @Override public void close() { closes++; }
            };
        }
    }

    private static OverlayDocumentPickerActivity start(String token, Source source) {
        var activity = new OverlayDocumentPickerActivity();
        activity.resolver = source;
        activity.intent.putExtra(OverlayDocumentPickerActivity.TOKEN, token);
        activity.onCreate(null);
        return activity;
    }

    private static void result(OverlayDocumentPickerActivity activity) {
        var intent = new Intent(Intent.ACTION_OPEN_DOCUMENT) {
            @Override public Uri getData() { return Uri.parse("content://synthetic.invalid/document"); }
        };
        activity.onActivityResult(activity.lastRequest, activity.RESULT_OK, intent);
    }

    private static void finish(OverlayDocumentPickerActivity activity) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!activity.isFinishing() && System.nanoTime() < deadline) Thread.sleep(1);
        if (!activity.isFinishing()) throw new AssertionError("picker timed out");
        activity.onDestroy();
    }

    private static void pick(Source source) throws Exception {
        var a = start(OverlayAttachmentDraft.beginPick(binding()), source);
        result(a);
        finish(a);
    }

    private static void interruptRead(boolean handoff) throws Exception {
        var started = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        Source source = new Source();
        source.duringRead = () -> {
            started.countDown();
            try {
                if (!resume.await(5, TimeUnit.SECONDS)) throw new AssertionError("waiting for cancellation");
            } catch (InterruptedException e) { throw new AssertionError(e); }
        };
        var a = start(OverlayAttachmentDraft.beginPick(binding()), source);
        result(a);
        if (!started.await(5, TimeUnit.SECONDS)) throw new AssertionError("worker not started");
        String next;
        try {
            if (handoff) switchDriver(); else OverlayAttachmentDraft.clear();
            next = handoff ? null : OverlayAttachmentDraft.beginPick(binding());
        } finally {
            resume.countDown();
        }
        finish(a);
        String cause = handoff ? "handoff" : "clear";
        check(source.reads == 1 && source.closes == 1, cause + " during read stops before next read");
        if (next != null) {
            check(OverlayAttachmentDraft.validPick(next), "older activity cannot cancel newer picker");
            OverlayAttachmentDraft.cancelPick(next, "cancelled");
        }
        check(OverlayAttachmentDraft.snapshot(binding()) == null, cause + " prevents publication");
    }

    public static void main(String[] args) throws Exception {
        var type = new Source();
        type.duringType = ScopeCompatTest::switchDriver;
        pick(type);
        check(type.queries == 0 && type.opens == 0, "handoff during type prevents query and open");

        var query = new Source();
        query.duringQuery = OverlayAttachmentDraft::clear;
        pick(query);
        check(query.opens == 0, "clear during metadata prevents open");
        check(OverlayAttachmentDraft.status().equals("未选择文件"), "stale progress cannot replace cleared state");

        var open = new Source();
        open.duringOpen = OverlayAttachmentDraft::clear;
        pick(open);
        check(open.reads == 0 && open.closes == 1, "clear during open closes without reading");
        interruptRead(false);
        interruptRead(true);

        var revoked = new Source();
        revoked.remaining = 150000;
        revoked.secondRead = () -> MainAccountTargetStore.cancel(GatewayApp.context);
        pick(revoked);
        check(revoked.reads == 2 && revoked.closes == 1 && OverlayAttachmentDraft.snapshot(binding()) == null,
                "target revocation at second chunk stops further reads");

        var ok = new Source();
        var a = start(OverlayAttachmentDraft.beginPick(binding()), ok);
        result(a);
        result(a);
        finish(a);
        var selected = OverlayAttachmentDraft.snapshot(binding());
        check(ok.opens == 1 && ok.closes == 1 && selected != null &&
                selected.bytes.length == 3 && selected.bytes[0] == 42, "duplicate result accepted once");
        var failedRead = new Source();
        failedRead.fail = true;
        pick(failedRead);
        check(failedRead.closes == 1 && OverlayAttachmentDraft.snapshot(binding()).bytes.length == 3,
                "failed replacement preserves earlier selection");
        var limit = new Source();
        limit.remaining = 8 * 1024 * 1024;
        pick(limit);
        check(limit.closes == 1 && OverlayAttachmentDraft.snapshot(binding()).bytes.length == 8 * 1024 * 1024,
                "exact limit accepted without provider metadata");
        OverlayAttachmentDraft.clear();
        var tooLarge = new Source();
        tooLarge.remaining = 8 * 1024 * 1024 + 1;
        pick(tooLarge);
        check(tooLarge.closes == 1 && OverlayAttachmentDraft.snapshot(binding()) == null,
                "over limit rejected without provider metadata");
        check(LocalProxyRuntime.starts == 0 && LocalProxyRuntime.opens == 0, "picker never sends");
        System.out.println("SYNTHETIC_PICKER_LIFETIME pass=" + passed + " fail=" + failed +
                " android=false real_documents=false");
        if (failed != 0) throw new AssertionError("picker lifetime regressions");
    }
}
