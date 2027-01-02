package org.rzmc.playit.internal;

import gg.playit.Platform;
import gg.playit.PlayitAgent;
import io.netty.channel.socket.SocketChannel;
import java.io.Console;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.slf4j.Logger;
import org.slf4j.helpers.NOPLogger;

/** Explicit, separate operator-only enrollment; never starts the Playit data plane. */
public final class ExperimentalPlayitEnrollment {
    private enum State { IDLE, STARTING, WAITING_FOR_MANUAL_APPROVAL, STOPPING, ACCEPTED, STOPPED, ERROR, BLOCKED }
    private final Server server;
    private volatile State state = State.IDLE;
    private ClaimAttempt attempt;

    private ExperimentalPlayitEnrollment(Server server) { this.server = Objects.requireNonNull(server); }
    public static ExperimentalPlayitEnrollment create(Server server) { return new ExperimentalPlayitEnrollment(server); }
    public String status() { return this.state.name(); }

    /** Local interactive OS console only; no logger, chat, claim-link getter or fallback. */
    public synchronized boolean beginClaim(ConsoleCommandSender caller, boolean explicitlyEnabled,
                                           boolean loopbackPolicyVerified) {
        if (this.attempt != null) return false;
        Console console = System.console();
        if (caller == null || caller != this.server.getConsoleSender() || console == null
                || !MinecraftOnlyStartPolicy.allows(explicitlyEnabled, loopbackPolicyVerified,
                    this.server.getOnlineMode(), this.server.hasWhitelist(), this.server.isWhitelistEnforced(),
                    this.server.isStopping(), this.server.getIp(), this.server.getPort())) {
            this.state = State.BLOCKED;
            return false;
        }
        Path container = this.server.getWorldContainer().toPath().toAbsolutePath().normalize();
        if (!ExclusivePlayitAttempt.tryAcquire()) {
            this.state = State.BLOCKED;
            return false;
        }
        ClaimAttempt next = new ClaimAttempt(console, container);
        this.attempt = next;
        this.state = State.STARTING;
        try {
            Thread.ofVirtual().name("RZMC-Playit-enrollment").start(() -> runClaim(next));
            return true;
        } catch (RuntimeException failure) {
            this.attempt = null;
            this.state = State.ERROR;
            ExclusivePlayitAttempt.release();
            return false;
        }
    }

    public synchronized void stop() {
        if (this.attempt != null) {
            this.state = State.STOPPING;
            this.attempt.stop.countDown();
        }
    }

    private void runClaim(ClaimAttempt current) {
        PlayitAgent agent = null;
        boolean accepted = false;
        boolean failed = false;
        boolean constructing = false;
        boolean cleanupConfirmed = true;
        boolean interrupted = false;
        try {
            if (current.stopped()) return;
            PrivateAgentKeyStore store = PrivateAgentKeyStore.prepareNew(current.container);
            if (current.stopped()) return;
            ClaimPlatform platform = new ClaimPlatform(current, store);
            // No prior key is read. Only the pinned restricted official claim state machine is used.
            constructing = true;
            agent = new PlayitAgent(platform, true);
            constructing = false;
            if (current.stopped()) return;
            String code = agent.getClaimCode();
            if (code == null || !code.matches("[A-Za-z0-9_-]{1,128}")) throw new IOException("No valid claim challenge available");
            synchronized (this) {
                if (this.attempt != current || current.stopped()) return;
                // Do not use Bukkit's console logger: it may persist into the server log.
                current.console.writer().println("Open the official Playit claim page in your own browser to approve:");
                current.console.writer().println("https://playit.gg/claim/" + code);
                current.console.writer().flush();
                if (current.console.writer().checkError()) throw new IOException("Interactive console output unavailable");
                this.state = State.WAITING_FOR_MANUAL_APPROVAL;
            }
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
            while (!current.stopped() && System.nanoTime() < deadline) {
                PlayitAgent.ClaimStep result = agent.claimStep();
                if (result == PlayitAgent.ClaimStep.Accepted) {
                    accepted = platform.written;
                    if (!accepted) throw new IOException("Key not persisted");
                    break;
                }
                if (current.stopped() || result == PlayitAgent.ClaimStep.Rejected) break;
                current.stop.await(5, TimeUnit.SECONDS);
            }
            if (!accepted && !current.stopped()) failed = true;
        } catch (IOException | RuntimeException unavailable) {
            failed = true;
        } catch (InterruptedException interruptedFailure) {
            failed = !current.stopped();
            interrupted = true;
        } finally {
            if (agent != null) {
                try { agent.close(); } catch (IOException | RuntimeException cleanupFailure) {
                    failed = true;
                    cleanupConfirmed = false;
                }
            }
            if (constructing) {
                failed = true;
                cleanupConfirmed = false;
            }
            if (cleanupConfirmed) ExclusivePlayitAttempt.release();
            synchronized (this) {
                if (this.attempt == current) {
                    this.attempt = null;
                    this.state = (failed || current.failed) ? State.ERROR : accepted ? State.ACCEPTED : State.STOPPED;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static final class ClaimAttempt {
        final Console console;
        final Path container;
        final CountDownLatch stop = new CountDownLatch(1);
        volatile boolean failed;
        ClaimAttempt(Console console, Path container) { this.console = console; this.container = container; }
        boolean stopped() { return stop.getCount() == 0; }
    }

    private static final class ClaimPlatform implements Platform {
        private final ClaimAttempt current;
        private final PrivateAgentKeyStore store;
        private boolean written;
        ClaimPlatform(ClaimAttempt current, PrivateAgentKeyStore store) { this.current = current; this.store = store; }
        @Override public Logger getLogger() { return NOPLogger.NOP_LOGGER; }
        @Override public String getVersion() { return "RZMC-experimental"; }
        @Override public String getAgentKey() { return null; }
        @Override public void writeAgentKey(String key) throws IOException {
            if (this.current.stopped() || this.written) throw new IOException("Enrollment no longer accepting");
            this.store.writeNew(key);
            this.written = true;
        }
        @Override public boolean shouldUseEpoll() { return false; }
        @Override public Path getCustomTunnelsConfigPath() { throw new UnsupportedOperationException("Custom routes disabled"); }
        @Override public void tunnelAddressInformation(String ignored) { /* Never report readiness. */ }
        @Override public void notifyError() { this.current.failed = true; this.current.stop.countDown(); }
        @Override public void newMinecraftConnection(InetSocketAddress peer, SocketChannel channel) { channel.close(); notifyError(); }
    }
}
