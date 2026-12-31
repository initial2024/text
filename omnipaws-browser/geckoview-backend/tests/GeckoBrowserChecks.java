package app.omnipaws.browser;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static app.omnipaws.browser.GeckoBrowserState.Decision.*;
import static app.omnipaws.browser.GeckoBrowserState.Observation.*;
import static app.omnipaws.browser.GeckoBrowserState.PermissionKind.*;

/** Synthetic state/registry tests only: never instantiates Android or Gecko or loads any URL. */
public final class GeckoBrowserChecks {
    private static final String A = "https://first.invalid/home";
    private static final String B = "https://second.invalid/start";
    private static final String C = "https://third.invalid/page";
    private static int checks;
    private static void ok(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    private interface Action { void run() throws Exception; }
    private static void rejected(Action action) throws Exception {
        try { action.run(); }
        catch (IOException expected) { checks++; return; }
        throw new AssertionError("expected rejection");
    }

    private static GeckoBrowserState.Decision top(GeckoBrowserState state, GeckoBrowserState.Binding binding,
                    Object session, String url, boolean direct, boolean gesture, boolean redirect) {
        return state.topRequest(binding, session, url, true, direct, gesture, redirect);
    }

    private static void loaded(GeckoBrowserState state, GeckoBrowserState.Binding binding,
                               Object session, String url) {
        ok(state.pageStart(binding, session, url) == CURRENT, "known page start");
        ok(state.location(binding, session, url) == CURRENT, "known location");
        state.progress(binding, session, 71);
        state.pageStop(binding, session, true);
        GeckoBrowserState.Snapshot snap = state.snapshot(binding, session);
        ok(snap != null && snap.location.equals(url) && !snap.loading &&
                snap.progress == 71 && Boolean.TRUE.equals(snap.lastPageStopSuccess), "advisory engine state");
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createDirectory(Paths.get(args[0]).resolve("gecko-browser-state"));
        Spaces registry = new Spaces(folder.toFile());
        Spaces.Entry a = registry.create("one"), b = registry.create("two");
        Spaces.Lease a1 = registry.activate(a);
        GeckoBrowserState state = new GeckoBrowserState(registry);
        Object engine = new Object(), wrong = new Object();
        rejected(() -> state.begin(new Spaces.Lease(b, a1.ticket)));
        GeckoBrowserState.Binding chosen = state.begin(a1);
        ok(chosen.contextId.equals("omnipaws-space-v1-" + a.id), "immutable registered context");
        rejected(() -> state.begin(a1));
        ok(state.attach(chosen, engine) && !state.attach(chosen, wrong), "one exact engine identity");
        ok(state.live(chosen, engine) && !state.live(chosen, wrong), "engine identity");
        ok(state.location(chosen, engine, "about:blank") == IGNORE, "initial blank not displayed as a site");
        ok(state.snapshot(chosen, engine).location == null, "initial blank address");

        for (String bad : new String[]{"http://first.invalid", "javascript:alert(1)", "file:///tmp/test",
                "content://provider/test", "data:text/plain,x", "intent://other", "about:blank",
                "https://user@first.invalid/", "https://first.invalid:65536/", "https://first.invalid/\n"}) {
            ok(top(state, chosen, engine, bad, false, true, false) == DENY, "unsafe top-level URI");
            ok(!state.subframe(chosen, engine, bad, false), "unsafe subframe URI");
        }
        ok(top(state, chosen, engine, A, true, false, false) == DENY, "unrequested direct navigation");
        ok(top(state, chosen, engine, A, false, false, true) == DENY, "redirect without accepted chain");
        ok(state.userAddress(chosen, engine, "FIRST.INVALID:443/home").equals(A), "manual HTTPS canonicalization");
        ok(state.snapshot(chosen, engine).location == null, "submitted address is not loaded URL");
        ok(top(state, chosen, wrong, A, true, false, false) == DENY, "foreign callback cannot consume address");
        ok(state.topRequest(chosen, engine, A, false, true, false, false) == DENY, "new target denied");
        ok(top(state, chosen, engine, B, true, false, false) == DENY, "direct target mismatch");
        ok(top(state, chosen, engine, A, true, false, false) == ALLOW, "one explicit direct request");
        ok(top(state, chosen, engine, A, true, false, false) == DENY, "no direct replay");
        ok(state.pageStart(chosen, engine, A) == CURRENT, "page start after accepted direct");
        ok(state.snapshot(chosen, engine).location == null, "start does not claim current URL");
        ok(top(state, chosen, engine, B, false, false, true) == ALLOW, "HTTPS cross-origin server redirect in chain");
        loaded(state, chosen, engine, B);
        ok(state.subframe(chosen, engine, A, false), "ordinary HTTPS frame");
        ok(!state.subframe(chosen, engine, A, true), "new window from frame denied");

        ok(top(state, chosen, engine, C, false, true, false) == ALLOW, "explicit user gesture cross-origin");
        loaded(state, chosen, engine, C);
        String same = "https://third.invalid/next";
        ok(top(state, chosen, engine, same, false, false, false) == ALLOW, "ordinary same-origin navigation");
        // An automatic same-origin navigation must not make an independent cross-origin redirect trusted.
        ok(top(state, chosen, engine, A, false, false, true) == CONFIRM, "unmediated cross-origin redirect requires native choice");
        GeckoBrowserState.Question refused = state.question(chosen, engine);
        ok(refused != null && refused.fromOrigin.equals("https://third.invalid") &&
                refused.toOrigin.equals("https://first.invalid"), "question shows origins");
        ok(!state.answer(refused, engine, false) && !state.answer(refused, engine, true), "denial consumes answer");

        ok(top(state, chosen, engine, A, false, false, false) == CONFIRM, "unsolicited cross-origin confirmation");
        GeckoBrowserState.Question late = state.question(chosen, engine);
        ok(state.location(chosen, engine, same) == CURRENT, "actual same-origin location changes epoch");
        ok(!state.answer(late, engine, true), "stale answer after location change");
        ok(top(state, chosen, engine, A, false, false, false) == CONFIRM, "new prompt");
        GeckoBrowserState.Question accepted = state.question(chosen, engine);
        ok(state.answer(accepted, engine, true) && !state.answer(accepted, engine, true), "current explicit native choice once");
        loaded(state, chosen, engine, A);
        ok(state.location(chosen, engine, "https://surprise.invalid/") == REJECT,
                "unapproved actual cross-origin location rejected");
        ok(state.location(chosen, engine, "http://first.invalid") == REJECT, "unexpected HTTP location rejected");

        state.history(chosen, engine, A, B, C);
        state.hint(chosen, engine, false, true);
        state.hint(chosen, engine, true, true);
        ok(state.snapshot(chosen, engine).back && state.snapshot(chosen, engine).forward, "adjacent history actions");
        ok(state.userHistory(chosen, engine, false).equals(B), "explicit history target");
        ok(top(state, chosen, engine, C, false, true, false) == DENY, "history cannot authorize another target via gesture");
        ok(top(state, chosen, engine, B, false, false, false) == ALLOW, "exact previous history target");
        loaded(state, chosen, engine, B);
        state.history(chosen, engine, B, "file:///bad", A);
        ok(!state.snapshot(chosen, engine).back && state.snapshot(chosen, engine).forward, "unsafe history target disabled");
        state.history(chosen, engine, C, A, B);
        ok(!state.snapshot(chosen, engine).back && !state.snapshot(chosen, engine).forward, "stale history index disabled");
        state.history(chosen, engine, B, null, A);
        ok(state.userHistory(chosen, engine, true).equals(A), "explicit forward target");
        ok(top(state, chosen, engine, A, false, false, false) == ALLOW, "forward request");
        loaded(state, chosen, engine, A);
        ok(state.userReload(chosen, engine).equals(A), "explicit reload target");
        ok(top(state, chosen, engine, A, false, false, false) == ALLOW, "reload request");
        loaded(state, chosen, engine, A);
        state.history(chosen, engine, A, A + "#old", null);
        ok(state.userHistory(chosen, engine, false).equals(A + "#old"), "same-document history command");
        ok(state.location(chosen, engine, A + "#old") == CURRENT && !state.snapshot(chosen, engine).loading,
                "same-document history without page start");
        ok(state.userReload(chosen, engine).equals(A + "#old"), "reload after same-document navigation");
        state.stop(chosen, engine);
        ok(top(state, chosen, engine, A + "#old", true, false, false) == DENY, "stop invalidates command");

        GeckoBrowserState.PermissionNotice content = state.deniedPermission(chosen, engine, CONTENT,
                0, A, chosen.contextId, false, null);
        ok(content != null && !content.canGrant && content.topOrigin.equals("https://first.invalid") &&
                content.requesterOrigin.equals("https://first.invalid") && state.currentNotice(content, engine),
                "same-space origin-bound denial notice");
        ok(state.deniedPermission(chosen, engine, CONTENT, 0, A, null, false, null) == null,
                "missing content context");
        ok(state.deniedPermission(chosen, engine, CONTENT, 0, B, chosen.contextId, false, null) == null,
                "foreign requester");
        ok(state.deniedPermission(chosen, engine, CONTENT, 0, A, chosen.contextId, true, null) == null,
                "unexpected private-mode context");
        ok(state.deniedPermission(chosen, engine, CONTENT, 0, A, chosen.contextId, false, B) == null,
                "third-party permission not presented");
        GeckoBrowserState.PermissionNotice os = state.deniedPermission(chosen, engine, ANDROID,
                -1, A, null, false, null);
        ok(os != null && os.requesterOrigin == null && !os.canGrant, "Android callback origin never inferred");
        GeckoBrowserState.PermissionNotice media = state.deniedPermission(chosen, engine, MEDIA,
                -1, A, null, false, null);
        ok(media != null && !media.canGrant, "media denial notice");
        ok(state.location(chosen, engine, A) == CURRENT && !state.currentNotice(content, engine),
                "same origin address change invalidates old notice");

        ok(top(state, chosen, engine, B, false, false, false) == CONFIRM, "prompt before space switch");
        GeckoBrowserState.Question oldQuestion = state.question(chosen, engine);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        CountDownLatch ready = new CountDownLatch(1), proceed = new CountDownLatch(1);
        Spaces.Lease b1;
        try {
            Future<Boolean> lateChoice = pool.submit(() -> {
                ready.countDown();
                if (!proceed.await(5, TimeUnit.SECONDS)) throw new AssertionError("late decision timeout");
                return state.answer(oldQuestion, engine, true);
            });
            try {
                ok(ready.await(5, TimeUnit.SECONDS), "late callback is waiting");
                b1 = registry.activate(b, a1);
            } finally { proceed.countDown(); }
            ok(!lateChoice.get(5, TimeUnit.SECONDS), "late choice denied after real registry switch");
        } finally { pool.shutdownNow(); }
        ok(!state.live(chosen, engine) && state.snapshot(chosen, engine) == null, "expired space state hidden");
        ok(top(state, chosen, engine, A, false, true, false) == DENY, "expired gesture");
        ok(!state.subframe(chosen, engine, A, false) && !state.currentNotice(media, engine), "expired frame/notice");
        state.close(chosen);
        GeckoBrowserState.Binding next = state.begin(b1);
        Object replacement = new Object();
        ok(state.attach(next, replacement) && !next.contextId.equals(chosen.contextId), "new distinct context");
        state.close(chosen);
        ok(state.live(next, replacement), "stale close cannot affect new session");
        ok(state.location(chosen, engine, A) == STALE, "foreign location callback ignored");
        ok(top(state, chosen, engine, A, false, true, false) == DENY, "foreign old session navigation");
        state.close(next);
        Spaces.Lease a2 = registry.activate(a, b1);
        GeckoBrowserState.Binding reopened = state.begin(a2);
        ok(reopened.contextId.equals(chosen.contextId) && state.attach(reopened, new Object()),
                "space context stable on reopening with new lease");
        state.close(reopened);
        System.out.println("GECKO_BROWSER_STATE_PASS checks=" + checks + " engine=NOT_RUN network=NONE permissions=DENIED");
    }
}
