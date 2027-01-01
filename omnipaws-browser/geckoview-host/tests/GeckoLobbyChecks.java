package app.omnipaws.browser;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicBoolean;

/** No browser/runtime/Android classes: exact synthetic lobby and dialog ownership. */
public final class GeckoLobbyChecks {
    private static int n;
    private static void ok(boolean result, String label) {
        if (!result) throw new AssertionError(label);
        n++;
    }

    public static void main(String[] args) throws Exception {
        Spaces spaces = new Spaces(Files.createDirectory(Paths.get(args[0]).resolve("lobby")).toFile());
        Spaces.Entry a = spaces.createDefault("general");
        Spaces.Entry b = spaces.createDefault("grok");
        GeckoHostLifecycle life = new GeckoHostLifecycle(spaces, false);
        GeckoLobbyGate gate = new GeckoLobbyGate(life::maySelect);
        Object first = new Object(), second = new Object(), replacement = new Object();
        ok(!gate.live() && !gate.open(first), "before foreground");
        life.resumed(true);
        ok(!gate.canAct(), "not top resumed");
        life.top(true);
        ok(gate.canAct() && !gate.open(null), "only non-null dialog");
        Object rowsA = gate.publishRows();
        ok(gate.ownsRows(rowsA), "initial presentation");
        Object rowsB = gate.publishRows();
        ok(!gate.ownsRows(rowsA) && gate.ownsRows(rowsB), "stale filtered row cannot act");
        gate.invalidateRows();
        ok(!gate.ownsRows(rowsB) && !gate.ownsRows(null), "failed refresh revokes old rows");
        rowsB = gate.publishRows();
        ok(gate.ownsRows(rowsB), "fresh registration refresh");
        ok(gate.open(first) && gate.owns(first) && !gate.canAct(), "one current dialog");
        ok(!gate.ownsRows(rowsB) && gate.publishRows() == null, "modal blocks row actions");
        ok(!gate.open(second) && !gate.owns(second), "cannot overwrite current dialog");
        gate.dismiss(second);
        ok(gate.owns(first), "stale dismiss cannot close current");
        gate.dismiss(first);
        ok(gate.canAct() && !gate.owns(first), "dismiss revokes previous");
        ok(gate.open(second), "new dialog");
        gate.dismiss(first);
        ok(gate.owns(second) && !gate.owns(first), "token not reused");
        life.top(false);
        ok(!gate.owns(second) && !gate.canAct(), "lost foreground");
        gate.close();
        life.top(true);
        ok(!gate.canAct() && !gate.owns(second) && !gate.open(replacement) && !gate.ownsRows(rowsB), "closed gate never reopens");
        GeckoLobbyGate next = new GeckoLobbyGate(life::maySelect);
        ok(next.canAct() && !next.owns(second), "new hall is distinct");
        ok(next.open(replacement) && next.owns(replacement), "new hall dialog");
        next.dismiss(replacement);
        GeckoHostLifecycle.Visit visit = life.enter(a);
        ok(!next.canAct() && !next.open(first), "browser visit blocks hall");
        next.close();
        ok(life.current(visit), "lobby close doesn't touch lease");
        ok(life.finishClose(life.beginClose(), true), "engine/lease release");
        ok(!next.canAct(), "old hall stays closed after return");
        GeckoLobbyGate after = new GeckoLobbyGate(life::maySelect);
        ok(after.canAct(), "manual return creates new hall");
        Spaces.Card c = spaces.cards().stream().filter(card -> card.entry.same(b)).findFirst().get();
        spaces.archive(c, true);
        try {
            life.enter(b);
            throw new AssertionError("stale archived row activated");
        } catch (java.io.IOException blocked) { n++; }
        ok(after.canAct(), "archive cannot cause accidental browser entry");
        AtomicBoolean present = new AtomicBoolean(true);
        GeckoLobbyGate modal = new GeckoLobbyGate(present::get);
        ok(modal.open(first), "initial fake parent");
        present.set(false);
        ok(!modal.owns(first), "host modal invalidates action predicate");
        modal.close(); present.set(true);
        ok(!modal.owns(first), "cancel and recreation deny previous callback");
        System.out.println("GECKO_LOBBY_GATE_PASS checks=" + n + " network=NONE engine=NOT_RUN");
    }
}
