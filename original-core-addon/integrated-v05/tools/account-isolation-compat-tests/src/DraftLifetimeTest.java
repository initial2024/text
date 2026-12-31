package com.omnigate.integrated;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static com.omnigate.integrated.ScopeCompatTest.binding;
import static com.omnigate.integrated.ScopeCompatTest.switchDriver;

/** Exercise the actual compatibility classes. Only the host and Android boundary are synthetic. */
public final class DraftLifetimeTest {
    private static int passed, failed;

    private static void check(boolean ok, String what) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + what);
    }

    private static void edit(MainAccountRequestGuard.Ticket ticket, String value) {
        OverlayTextClient.setDraft("text-" + value, ticket);
        OverlayAttachmentDraft.setPrompt("prompt-" + value, ticket);
    }

    private static boolean select(MainAccountRequestGuard.Binding b) {
        return OverlayAttachmentDraft.select(OverlayAttachmentDraft.beginPick(b),
                new byte[]{1,2}, "synthetic.txt", "text/plain");
    }

    private static void staleBinding() {
        var a = binding();
        var editor = new MainAccountRequestGuard.Ticket(a);
        edit(editor, "one");
        check(OverlayTextClient.draft(a).equals("text-one") &&
                OverlayAttachmentDraft.prompt(a).equals("prompt-one"), "current editor round trip");
        check(select(a), "current selection");
        var first = OverlayAttachmentDraft.snapshot(a);
        check(first != null && first.question.equals("prompt-one") && first.bytes[1] == 2 &&
                first.publish("answer", "receipt-one"), "current submission round trip");
        var originalDriver = OriginalCoreBridge.driver;
        var originalSocket = OriginalCoreBridge.socket;
        switchDriver();
        check(!OverlayTextClient.draft(a).equals("text-one"), "held text binding expires");
        check(!OverlayAttachmentDraft.prompt(a).equals("prompt-one"), "held prompt binding expires");
        check(OverlayAttachmentDraft.snapshot(a) == null, "held binding cannot take a new copy");
        OriginalCoreBridge.driver = originalDriver;
        OriginalCoreBridge.socket = originalSocket;
        check(OverlayAttachmentDraft.reply().equals("answer"), "rejected snapshot preserves earlier result");

        switchDriver();
        var b = binding();
        var next = new MainAccountRequestGuard.Ticket(b);
        edit(next, "two");
        var fresh = OverlayAttachmentDraft.beginPick(b);
        edit(editor, "late");
        check(OverlayTextClient.draft(b).equals("text-two"), "late editor preserves current text");
        check(OverlayAttachmentDraft.prompt(b).equals("prompt-two"), "late editor preserves current prompt");
        check(OverlayAttachmentDraft.beginPick(a) == null, "stale picker launch refused");
        check(OverlayAttachmentDraft.validPick(fresh), "refusal does not replace live picker");
        OverlayAttachmentDraft.clear();
    }

    private static void receiptLifetime() throws Exception {
        var b = binding();
        LocalProxyRuntime.listening = true;
        var editor = new MainAccountRequestGuard.Ticket(b);
        OverlayTextClient.send("synthetic", editor);
        ScopeCompatTest.waitDone();
        check(OverlayTextClient.lastSuccess() && OverlayTextClient.lastHttp() == 200, "text receipt recorded");
        check(select(b) && OverlayAttachmentDraft.snapshot(b).publish("first", "receipt-a"),
                "attachment receipt recorded");
        var pending = OverlayAttachmentDraft.beginPick(b);
        OverlayAttachmentDraft.cancelPick(pending, "cancelled");
        check(OverlayTextClient.status().contains("receipt-a") && OverlayTextClient.response().equals("first"),
                "picker cancellation retains last selection");
        check(select(b) && !OverlayTextClient.status().contains("receipt-a"),
                "replacement retires old evidence");
        var second = OverlayAttachmentDraft.snapshot(b);
        check(second.publish("second", "receipt-b"), "replacement can publish");
        var retry = OverlayAttachmentDraft.snapshot(b);
        check(!OverlayTextClient.status().contains("receipt-b") && OverlayTextClient.response().isEmpty(),
                "new submission retires old evidence");
        check(retry.publish("third", "receipt-c"), "new submission can publish");
        int revision = OverlayTextClient.revision();
        OverlayAttachmentDraft.clear();
        check(!OverlayTextClient.status().contains("receipt-c") &&
                !OverlayTextClient.status().contains("5 / 5"), "clear removes evidence and lengths");
        check(revision != OverlayTextClient.revision(), "clear signals text panel refresh");
        check(OverlayTextClient.lastSuccess() && OverlayTextClient.lastHttp() == 200,
                "attachment clear preserves separate text receipt");
        check(select(b) && OverlayAttachmentDraft.snapshot(b).publish("fourth", "receipt-d"),
                "new attachment after clear");
        OverlayTextClient.send("synthetic-next", editor);
        ScopeCompatTest.waitDone();
        OverlayAttachmentDraft.clear();
        check(OverlayTextClient.response().equals("synthetic-response") && OverlayTextClient.status().contains("HTTP 200"),
                "attachment cleanup leaves a newer plain text answer alone");
    }

    private static void revocation() {
        var before = binding();
        var editor = new MainAccountRequestGuard.Ticket(before);
        edit(editor, "old");
        MainAccountTargetStore.cancel(GatewayApp.context);
        var after = binding();
        check(!OverlayTextClient.draft(before).equals("text-old") &&
                !OverlayAttachmentDraft.prompt(before).equals("prompt-old"), "target revision invalidates held views");
        edit(new MainAccountRequestGuard.Ticket(after), "current");
        edit(editor, "revoked");
        check(OverlayTextClient.draft(after).equals("text-current") &&
                OverlayAttachmentDraft.prompt(after).equals("prompt-current"), "same driver cannot restore revoked editor");
    }

    private static void delayedEdits() throws Exception {
        var worker = Executors.newSingleThreadExecutor();
        int intact = 0;
        try {
            for (int i = 0; i < 32; i++) {
                var old = new MainAccountRequestGuard.Ticket(binding());
                var released = new CountDownLatch(1);
                var late = worker.submit(() -> {
                    if (!released.await(5, TimeUnit.SECONDS)) throw new AssertionError("handoff timeout");
                    edit(old, "stale");
                    return true;
                });
                switchDriver();
                var live = binding();
                edit(new MainAccountRequestGuard.Ticket(live), "next");
                released.countDown();
                late.get(5, TimeUnit.SECONDS);
                if (OverlayTextClient.draft(live).equals("text-next") &&
                        OverlayAttachmentDraft.prompt(live).equals("prompt-next")) intact++;
            }
        } finally {
            worker.shutdownNow();
        }
        check(intact == 32, "delayed callbacks after handoff, intact=" + intact + "/32");
    }

    public static void main(String[] args) throws Exception {
        staleBinding();
        receiptLifetime();
        revocation();
        delayedEdits();
        System.out.println("SYNTHETIC_DRAFT_LIFETIME pass=" + passed + " fail=" + failed +
                " handoffs=32 android=false real_network=false");
        if (failed != 0) throw new AssertionError("draft lifetime regressions");
    }
}
