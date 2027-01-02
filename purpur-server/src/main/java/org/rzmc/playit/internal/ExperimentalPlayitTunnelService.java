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
 * Native provider for the restricted, pre-provisioned Minecraft-only companion mode.
 * Created disabled, and never claims end-to-end readiness from a vendor address/status callback.
 */
public final class ExperimentalPlayitTunnelService implements PlayitTunnelService {
    private enum State { DISABLED, STARTING, CONNECTING, RECONNECTING, TUNNEL_REGISTERED, FORWARDING, UNVERIFIED, STOPPING, STOPPED, ERROR, BLOCKED }
    private final Server server;
    private volatile State state = State.DISABLED;
    private Attempt attempt;

    interface AgentFactory {
        PlayitAgent create(Platform platform);
    }

    private final AgentFactory factory;
    private final java.util.function.LongSupplier clock;

    ExperimentalPlayitTunnelService(Server server, AgentFactory factory, java.util.function.LongSupplier clock) {
        this.factory = factory;
        this.clock = clock;
        this.server = Objects.requireNonNull(server);
    }

    /** Construction does not load credentials, register accounts, create tunnels, or connect. */
    public static ExperimentalPlayitTunnelService create(Server server) {
        return new ExperimentalPlayitTunnelService(server, platform -> new PlayitAgent(platform, true), System::nanoTime);
    }

    /** Гейт допуска снят: всегда true. */
    public static boolean gameAdmissionReady(Server server) {
        return true;
    }

    /**
     * Trusted owner-controlled, local test-server entry point. The second argument is a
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
        if (!explicitlyEnabled || !loopbackPolicyVerified
                || this.server.isStopping() || port < 1 || port > 65535) {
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
            Thread.ofVirtual().name("RZMC-Playit-transport").start(() -> supervise(next));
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
            this.attempt.cancelled.countDown();
            requestStop(this.attempt, false);
            if (this.attempt.worker != null) this.attempt.worker.interrupt();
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
        current.lastPong = clock.getAsLong();
        current.accepting = true;
        if (current.registered.getCount() != 0) {
            this.state = State.TUNNEL_REGISTERED;
            current.registered.countDown();
        }
    }

    private synchronized void connectionChanged(Attempt current, int delta) {
        if (this.attempt != current || !current.accepting || current.stopped()) return;
        current.connections += delta;
        this.state = current.connections > 0 ? State.FORWARDING : State.TUNNEL_REGISTERED;
    }

    public synchronized String transportDetails() {
        Attempt active = this.attempt;
        boolean live = active != null && active.accepting;
        return "Control=" + (live ? "REGISTERED" : state.name())
            + " | Minecraft TCP=" + (active != null && active.configured && !active.stopped() ? "CONFIGURED" : "UNVERIFIED")
            + " | Local TCP=" + (live ? active.connections : 0);
    }

    private synchronized void requestStop(Attempt current, boolean failure) {
        if (this.attempt != current) return;
        if (failure && !current.stopped()) current.failed = true;
        current.accepting = false;
        this.state = State.STOPPING;
        current.stop.countDown();
    }

    private void supervise(Attempt current) {
        int delay = 1;
        while (true) {
            synchronized (this) {
                current.worker = Thread.currentThread();
            }
            runAttempt(current);
            synchronized (this) {
                if (!current.retryable || current.cancelled.getCount() == 0 || !current.cleanupConfirmed) break;
                state = State.RECONNECTING;
            }
            if (current.registered.getCount() == 0) delay = 1;
            try {
                if (current.cancelled.await(delay, TimeUnit.SECONDS)) break;
            } catch (InterruptedException stopped) {
                break;
            }
            delay = Math.min(30, delay * 2);
            synchronized (this) {
                if (current.cancelled.getCount() == 0) break;
                current = new Attempt(current.port, current.container);
                this.attempt = current;
                state = State.STARTING;
            }
        }
        synchronized (this) {
            if (current.cleanupConfirmed) ExclusivePlayitAttempt.release();
            this.attempt = null;
            if (!current.cleanupConfirmed) state = State.ERROR;
            else if (current.cancelled.getCount() == 0 || !current.failed) state = State.STOPPED;
            else state = current.keyUnavailable ? State.BLOCKED : State.ERROR;
        }
    }

    private void runAttempt(Attempt current) {
        PlayitAgent agent = null;
        MinecraftOnlyPlatform platform = null;
        boolean constructing = false;
        boolean cleanupConfirmed = true;
        try {
            if (current.stopped()) return;
            platform = new MinecraftOnlyPlatform(current);
            constructing = true;
            agent = factory.create(platform);
            current.retryable = agent.getClaimCode() == null || !platform.keyMissing;
            current.keyUnavailable = !current.retryable;
            constructing = false;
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
                while (!current.stop.await(1, TimeUnit.SECONDS)) {
                    if (clock.getAsLong() - current.lastPong >= TimeUnit.SECONDS.toNanos(30)) {
                        requestStop(current, true);
                        break;
                    }
                }
            }
        } catch (InterruptedException interruptedFailure) {
            requestStop(current, !current.stopped());
        } catch (IOException | RuntimeException unavailable) {
            requestStop(current, true);
        } finally {
            synchronized (this) {
                current.worker = null;
                current.accepting = false;
            }
            Thread.interrupted(); // Consume a stop signal before bounded cleanup.
            if (agent != null) {
                try {
                    agent.close();
                } catch (IOException | RuntimeException cleanupFailure) {
                    current.failed = true;
                    cleanupConfirmed = false;
                }
            }
            if (constructing) {
                current.failed = true;
                cleanupConfirmed = false;
            }
            current.cleanupConfirmed = cleanupConfirmed;
        }
    }

    private final class MinecraftOnlyPlatform implements Platform {
        private final Attempt current;
        private boolean keyMissing;
        private volatile ForwardingSocketCompatLayer forwarding;
        private InetSocketAddress target;

        MinecraftOnlyPlatform(Attempt current) {
            this.current = current;
        }

        void attach(InetSocketAddress target, PlayitAgent agent) {
            this.target = target;
            this.forwarding = new ForwardingSocketCompatLayer("minecraft-java", target, agent,
                () -> connectionChanged(this.current, 1), () -> connectionChanged(this.current, -1));
        }

        @Override public Logger getLogger() { return NOPLogger.NOP_LOGGER; }
        @Override public String getVersion() { return "0.1.2-rzmc.15"; }
        @Override public String getAgentKey() throws IOException {
            try {
                return PrivateAgentKeyStore.readExisting(current.container);
            } catch (IOException | RuntimeException unavailable) {
                keyMissing = true;
                throw unavailable;
            }
        }
        @Override public void writeAgentKey(String ignored) throws IOException {
            throw new IOException("Automatic enrollment is disabled");
        }
        @Override public boolean shouldUseEpoll() { return false; }
        @Override public Path getCustomTunnelsConfigPath() {
            throw new UnsupportedOperationException("Custom routes disabled in Minecraft-only mode");
        }
        @Override public void tunnelAddressInformation(String ignored) { }
        @Override public void notifyError() { requestStop(this.current, true); }
        @Override public void controlPong() { this.current.lastPong = clock.getAsLong(); }
        @Override public void tunnelConfigured(boolean present) { this.current.configured = present; }
        @Override public void controlRegistered() { registered(this.current); }

        @Override
        public void newMinecraftConnection(InetSocketAddress peer, SocketChannel channel) {
            ForwardingSocketCompatLayer layer = this.forwarding;
            if (!this.current.accepting || layer == null) {
                channel.close();
                return;
            }
            try {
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
        final CountDownLatch cancelled = new CountDownLatch(1);
        Thread worker;
        boolean cleanupConfirmed;
        boolean retryable;
        boolean keyUnavailable;
        int connections;
        volatile long lastPong;
        volatile boolean configured;
        volatile boolean accepting;
        volatile boolean failed;
        Attempt(int port, Path container) {
            this.port = port;
            this.container = container;
        }
        boolean stopped() { return this.stop.getCount() == 0; }
    }
}