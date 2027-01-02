package org.rzmc.playit.internal;

import gg.playit.ForwardingSocketCompatLayer;
import gg.playit.Platform;
import gg.playit.PlayitAgent;
import io.netty.channel.socket.SocketChannel;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.Server;
import org.rzmc.playit.api.PlayitTunnelService;
import org.slf4j.Logger;
import org.slf4j.helpers.NOPLogger;

/**
 * Experimental native provider for the restricted, pre-provisioned Minecraft-only companion mode.
 * Created disabled, and never claims end-to-end readiness from a vendor address/status callback.
 */
public final class ExperimentalPlayitTunnelService implements PlayitTunnelService {
    private enum State { DISABLED, STARTING, CONNECTING, TUNNEL_REGISTERED, FORWARDING, UNVERIFIED, STOPPING, STOPPED, ERROR, BLOCKED }
    private final Server server;
    private volatile State state = State.DISABLED;
    private Attempt attempt;

    private ExperimentalPlayitTunnelService(Server server) {
        this.server = Objects.requireNonNull(server);
    }

    /** Construction does not load credentials, register accounts, create tunnels, or connect. */
    public static ExperimentalPlayitTunnelService create(Server server) {
        return new ExperimentalPlayitTunnelService(server);
    }

    /** Independently verify native online authentication or pinned, mandatory AuthMe admission. */
    public static boolean gameAdmissionReady(Server server) {
        return server.getOnlineMode() || OfflineAuthMeAdmission.ready(server, true);
    }

    /**
     * Trusted owner-controlled, experimental-polygon entry point. The second argument is a
     * reviewed owner acknowledgement of loopback identity policy, not an automatic certification.
     * Returns true only when a background attempt was queued; it is not a readiness result.
     */
    public synchronized boolean start(boolean explicitlyEnabled, boolean loopbackPolicyVerified) {
        if (this.attempt != null) {
            return false;
        }
        if (!explicitlyEnabled) {
            this.state = State.DISABLED;
            return false;
        }
        int port = this.server.getPort();
        if (!MinecraftOnlyStartPolicy.allows(explicitlyEnabled, loopbackPolicyVerified,
                gameAdmissionReady(this.server), this.server.hasWhitelist(), this.server.isWhitelistEnforced(),
                this.server.isStopping(), this.server.getIp(), port)) {
            this.state = State.BLOCKED;
            return false;
        }
        Path container = this.server.getWorldContainer().toPath().toAbsolutePath().normalize();
        if (!ExclusivePlayitAttempt.tryAcquire()) {
            this.state = State.BLOCKED;
            return false;
        }
        Attempt next = new Attempt(port, container);
        this.attempt = next;
        this.state = State.STARTING;
        try {
            Thread.ofVirtual().name("RZMC-Playit-experimental").start(() -> runAttempt(next));
            return true;
        } catch (RuntimeException unavailable) {
            this.attempt = null;
            this.state = State.ERROR;
            ExclusivePlayitAttempt.release();
            return false;
        }
    }

    @Override
    public boolean isAvailable() {
        // The vendor mode lacks authoritative end-to-end readiness. No fake active status.
        return false;
    }

    @Override
    public String status() {
        return this.state.name();
    }

    /** Signal the owned worker without waiting on Bukkit's main thread. */
    @Override
    public synchronized void stop() {
        if (this.attempt != null) {
            requestStop(this.attempt, false);
        } else if (this.state != State.ERROR && this.state != State.BLOCKED) {
            this.state = State.STOPPED;
        }
    }

    private synchronized boolean beginRun(Attempt current) {
        if (this.attempt != current || current.stopped()) return false;
        this.state = State.CONNECTING;
        return true;
    }

    private synchronized void registered(Attempt current) {
        if (this.attempt != current || current.stopped()) return;
        current.accepting = true;
        if (current.registered.getCount() != 0) {
            this.state = State.TUNNEL_REGISTERED;
            current.registered.countDown();
        }
    }

    private synchronized void localConnected(Attempt current) {
        if (this.attempt == current && current.accepting && !current.stopped()) this.state = State.FORWARDING;
    }

    private synchronized void requestStop(Attempt current, boolean failure) {
        if (this.attempt != current) return;
        if (failure) current.failed = true;
        current.accepting = false;
        this.state = State.STOPPING;
        current.stop.countDown();
    }

    private void runAttempt(Attempt current) {
        PlayitAgent agent = null;
        MinecraftOnlyPlatform platform = null;
        boolean constructing = false;
        boolean cleanupConfirmed = true;
        boolean interrupted = false;
        try {
            if (current.stopped()) return;
            String key = PrivateAgentKeyStore.readExisting(current.container);
            if (current.stopped()) return;
            platform = new MinecraftOnlyPlatform(current, key);
            // Deliberately requires the restricted vendored MIT companion mode.
            // No legacy constructor or automatic enrollment fallback exists here.
            constructing = true;
            agent = new PlayitAgent(platform, true);
            constructing = false;
            platform.clearKey();
            if (current.stopped()) return;
            if (agent.getClaimCode() != null) {
                throw new IOException("Pre-provisioned agent validation failed");
            }
            InetSocketAddress target = new InetSocketAddress(
                InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), current.port);
            platform.attach(target, agent);
            if (!beginRun(current)) return;
            agent.run();
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
            while (!current.stopped() && current.registered.getCount() != 0
                    && System.nanoTime() < deadline) {
                current.stop.await(1, TimeUnit.SECONDS);
            }
            if (!current.stopped() && current.registered.getCount() != 0) {
                requestStop(current, true);
            } else if (!current.stopped()) {
                current.stop.await();
            }
        } catch (InterruptedException interruptedFailure) {
            requestStop(current, !current.stopped());
            interrupted = true;
        } catch (IOException | RuntimeException unavailable) {
            // Never include vendor exceptions, credentials, endpoint data or addresses in logs/status.
            requestStop(current, true);
        } finally {
            current.accepting = false;
            if (platform != null) platform.clearKey();
            if (agent != null) {
                try {
                    agent.close();
                } catch (IOException | RuntimeException cleanupFailure) {
                    current.failed = true;
                    cleanupConfirmed = false;
                }
            }
            if (constructing) {
                current.failed = true; // Constructor failure might leave partial resources; fail closed.
                cleanupConfirmed = false;
            }
            if (cleanupConfirmed) ExclusivePlayitAttempt.release();
            synchronized (this) {
                if (this.attempt == current) {
                    this.attempt = null;
                    this.state = current.failed ? State.ERROR : State.STOPPED;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private final class MinecraftOnlyPlatform implements Platform {
        private final Attempt current;
        private String key;
        private volatile ForwardingSocketCompatLayer forwarding;
        private InetSocketAddress target;

        MinecraftOnlyPlatform(Attempt current, String key) {
            this.current = current;
            this.key = key;
        }

        void attach(InetSocketAddress target, PlayitAgent agent) {
            this.target = target;
            this.forwarding = new ForwardingSocketCompatLayer("minecraft-java", target, agent,
                () -> localConnected(this.current));
        }

        void clearKey() { this.key = null; }
        @Override public Logger getLogger() { return NOPLogger.NOP_LOGGER; }
        @Override public String getVersion() { return "0.1.2-rzmc.15"; }
        @Override public String getAgentKey() { return this.key; }
        @Override public void writeAgentKey(String ignored) throws IOException {
            throw new IOException("Automatic enrollment is disabled");
        }
        @Override public boolean shouldUseEpoll() { return false; }
        @Override public Path getCustomTunnelsConfigPath() {
            throw new UnsupportedOperationException("Custom routes disabled in Minecraft-only mode");
        }
        @Override public void tunnelAddressInformation(String ignored) { /* Not proof of readiness. */ }
        @Override public void notifyError() { requestStop(this.current, true); }
        @Override public void controlRegistered() { registered(this.current); }

        @Override
        public void newMinecraftConnection(InetSocketAddress peer, SocketChannel channel) {
            ForwardingSocketCompatLayer layer = this.forwarding;
            if (!this.current.accepting || layer == null
                    || (!server.getOnlineMode() && !OfflineAuthMeAdmission.ready(server, false))) {
                channel.close();
                return;
            }
            try {
                // Public MIT companion forwarder only. The existing Minecraft TCP listener
                // processes the normal handshake/login; do not inject or spoof remote identity.
                layer.receivedConnection(this.target, peer, channel);
            } catch (RuntimeException failed) {
                channel.close();
                requestStop(this.current, true);
            }
        }
    }

    private static final class Attempt {
        final int port;
        final Path container;
        final CountDownLatch stop = new CountDownLatch(1);
        final CountDownLatch registered = new CountDownLatch(1);
        volatile boolean accepting;
        volatile boolean failed;
        Attempt(int port, Path container) {
            this.port = port;
            this.container = container;
        }
        boolean stopped() { return this.stop.getCount() == 0; }
    }
}
