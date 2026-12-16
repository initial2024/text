package com.omnigate.integrated;

/**
 * Input boundary for the first app-only bridge. Values are parsed as fields,
 * not as URLs; never resolves DNS, connects, serializes or logs its inputs.
 * A future adapter must authenticate the loopback service before use.
 */
final class AccountSpaceLoopbackEndpoint {
    enum Protocol { HTTP_CONNECT, SOCKS5 }

    private final Protocol protocol;
    private final String loopbackLiteral;
    private final int port;

    private AccountSpaceLoopbackEndpoint(Protocol protocol, String loopbackLiteral, int port) {
        this.protocol = protocol;
        this.loopbackLiteral = loopbackLiteral;
        this.port = port;
    }

    static AccountSpaceLoopbackEndpoint parse(Protocol protocol, String host, String portText) {
        if (protocol == null || (!"127.0.0.1".equals(host) && !"::1".equals(host))
                || portText == null || !portText.matches("[1-9][0-9]{0,4}")) {
            throw new IllegalArgumentException("invalid proxy fields");
        }
        int port = Integer.parseInt(portText);
        // Do not let the browser proxy attach to pre-existing API / sidecar listeners.
        if (port < 1024 || port > 65535 || port == 8787 || port == 1601 || port == 1604) {
            throw new IllegalArgumentException("invalid proxy port");
        }
        return new AccountSpaceLoopbackEndpoint(protocol, host, port);
    }

    Protocol protocol() { return protocol; }
    String loopbackLiteral() { return loopbackLiteral; }
    int port() { return port; }
}
