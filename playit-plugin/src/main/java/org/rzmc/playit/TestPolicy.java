package org.rzmc.playit;

import org.bukkit.Server;

/** Experimental local test policy only; core revalidates independently. */
final class TestPolicy {
    private TestPolicy() {}

    static boolean eligible(Server server) {
        try {
            int port = server.getPort();
            return server.getOnlineMode() && server.hasWhitelist() && server.isWhitelistEnforced()
                && "127.0.0.1".equals(server.getIp()) && port >= 1 && port <= 65535
                && !server.isStopping();
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }
}
