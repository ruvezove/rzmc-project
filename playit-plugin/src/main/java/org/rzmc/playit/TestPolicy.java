package org.rzmc.playit;

import org.bukkit.Server;

/** Local transport admission policy; core revalidates independently. */
final class TestPolicy {
    private TestPolicy() {}

    static boolean eligible(Server server) {
        try {
            int port = server.getPort();
            return "127.0.0.1".equals(server.getIp()) && port >= 1 && port <= 65535
                && !server.isStopping();
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }
}
