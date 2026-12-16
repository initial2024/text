package com.omnigate.integrated;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

final class AccountSpaceProxyGateTest {
    private static int checks;

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
        checks++;
    }

    private static void rejection(Runnable input, String name) {
        try {
            input.run();
        } catch (IllegalArgumentException expected) {
            checks++;
            return;
        }
        throw new AssertionError(name);
    }

    public static void main(String[] arguments) throws Exception {
        var owner = new Object();
        var wrong = new Object();
        var off = new AccountSpaceProxyGate();
        var selected = off.begin(owner, true);
        check(!off.acknowledge(selected, owner, 10, true), "unverified adapter");
        check(off.decide(selected, owner, 10) == AccountSpaceProxyGate.Decision.BLOCK,
                "unverified selected must not fall back");
        check(off.close(selected, owner), "clear blocked session");

        var unselected = off.begin(wrong, false);
        check(off.decide(unselected, wrong, 22) ==
                AccountSpaceProxyGate.Decision.LEAVE_EXISTING_ROUTE, "opt-out unchanged");
        check(off.decide(unselected, owner, 22) ==
                AccountSpaceProxyGate.Decision.BLOCK, "opt-out not a bypass for others");
        check(!off.acknowledge(unselected, wrong, 22, true), "opt-out can't configure proxy");
        check(off.close(unselected, wrong), "close opt-out");

        var fixture = new AccountSpaceProxyGate(true); // synthetic native adapter stub only
        var ticket = fixture.begin(owner, true);
        check(fixture.decide(ticket, owner, 10) ==
                AccountSpaceProxyGate.Decision.BLOCK, "start blocks before attestation");
        check(!fixture.acknowledge(ticket, wrong, 10, true), "forged owner denied");
        check(fixture.acknowledge(ticket, owner, 10, true), "valid fixture route");
        check(fixture.decide(ticket, owner, 10) ==
                AccountSpaceProxyGate.Decision.USE_SELECTED_AUTHENTICATED_PROXY, "same tab allowed");
        check(fixture.decide(ticket, wrong, 10) ==
                AccountSpaceProxyGate.Decision.BLOCK, "other owner even when tab same");
        check(fixture.decide(ticket, owner, -1) ==
                AccountSpaceProxyGate.Decision.BLOCK, "unattributed request blocked");
        check(fixture.decide(ticket, owner, 11) ==
                AccountSpaceProxyGate.Decision.BLOCK, "other tab blocked");
        check(!fixture.close(ticket, wrong), "other owner cannot close");
        try {
            fixture.begin(wrong, true);
            throw new AssertionError("overlap allowed");
        } catch (IllegalStateException expected) {
            checks++;
        }
        check(!fixture.acknowledge(ticket, owner, 11, true), "contradictory tab retires");
        check(!fixture.acknowledge(ticket, owner, 10, true), "cannot re-arm retired ticket");
        check(fixture.decide(ticket, owner, 10) == AccountSpaceProxyGate.Decision.BLOCK,
                "contradictory proof stays blocked");
        check(fixture.close(ticket, owner), "close retired session");

        var old = fixture.begin(owner, true);
        check(fixture.acknowledge(old, owner, 10, true), "next session ready");
        var afterClose = new CountDownLatch(1);
        var lateAck = new AtomicBoolean(true);
        var callback = new Thread(() -> {
            try {
                afterClose.await();
                lateAck.set(fixture.acknowledge(old, owner, 10, true));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        callback.start();
        try {
            check(fixture.routeLost(old, owner), "revoke route on disconnect");
            check(fixture.decide(old, owner, 10) == AccountSpaceProxyGate.Decision.BLOCK,
                    "disconnect never changes route to direct");
            check(fixture.close(old, owner), "finish teardown");
            var fresh = fixture.begin(owner, true);
            check(fixture.decide(fresh, owner, 10) == AccountSpaceProxyGate.Decision.BLOCK,
                    "reopened session must acknowledge independently");
            afterClose.countDown();
            callback.join(1000);
            check(!callback.isAlive() && !lateAck.get(), "late ack doesn't cross session");
            check(!fixture.close(old, owner), "late close doesn't cross session");
            check(!fixture.acknowledge(fresh, owner, 10, false), "disconnected proxy denied");
            check(!fixture.acknowledge(fresh, owner, 10, true), "auth failure requires new session");
            check(fixture.close(fresh, owner), "exit releases owned session");
        } finally {
            afterClose.countDown();
        }

        var http = AccountSpaceLoopbackEndpoint.Protocol.HTTP_CONNECT;
        var socks = AccountSpaceLoopbackEndpoint.Protocol.SOCKS5;
        check(AccountSpaceLoopbackEndpoint.parse(http, "127.0.0.1", "12340").protocol() == http,
                "IPv4 HTTP CONNECT");
        check(AccountSpaceLoopbackEndpoint.parse(socks, "::1", "12341").port() == 12341,
                "IPv6 SOCKS5");
        for (String host : new String[]{"localhost", "0.0.0.0", "127.0.0.2", "[::1]",
                "https://127.0.0.1", "user@127.0.0.1", "example.test", "::",
                "2001:db8::1", "192.0.2.1", "127.0.0.1 "}) {
            rejection(() -> AccountSpaceLoopbackEndpoint.parse(http, host, "12340"),
                    "disallow noncanonical loopback");
        }
        for (String port : new String[]{"1","1023","0","01234","65536","1601","1604","8787",
                "1e4","1234/auth","1234\n","655355","-1234"}) {
            rejection(() -> AccountSpaceLoopbackEndpoint.parse(socks,"::1",port),
                    "reject unsafe/reserved/malformed port");
        }
        rejection(() -> AccountSpaceLoopbackEndpoint.parse(null,"::1","12340"),
                "no implicit protocol");
        System.out.println("ACCOUNT_SPACE_PROXY_POLICY_SYNTHETIC_PASS: " + checks);
    }
}
