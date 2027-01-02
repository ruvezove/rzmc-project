package org.rzmc.playit.internal;

import gg.playit.Platform;
import gg.playit.PlayitAgent;
import gg.playit.proto.rest.ClaimFailure;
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
    private enum State {
        IDLE, KEY_PRESENT, STARTING, WAITING_FOR_MANUAL_APPROVAL, CONTROL_CONNECTING, CONTROL_REGISTERED,
        STOPPING, ACCEPTED, STOPPED, ERROR, BLOCKED,
        REJECTED, ERROR_VERSION_TOO_LONG, ERROR_INVALID_CODE, ERROR_CODE_EXPIRED, ERROR_API_SETUP,
        ERROR_API_EXCHANGE, ERROR_HTTP, ERROR_RESPONSE, ERROR_NETWORK, ERROR_TIMEOUT,
        ERROR_KEY_STORAGE, ERROR_CONSOLE, ERROR_AGENT_INIT, ERROR_CONTROL_CONNECT, ERROR_CLEANUP
    }
    private final Server server;
    private volatile State state = State.IDLE;
    private ClaimAttempt attempt;

    private ExperimentalPlayitEnrollment(Server server) { this.server = Objects.requireNonNull(server); }
    public static ExperimentalPlayitEnrollment create(Server server) { return new ExperimentalPlayitEnrollment(server); }
    public String status() { return this.state.name(); }

    /** Local metadata is not proof of a valid remote agent, and does not read the key. */
    public static String localCredentialStatus(Server server) {
        try {
            Path container = server.getWorldContainer().toPath().toAbsolutePath().normalize();
            return PrivateAgentKeyStore.hasPrivateKey(container) ? "KEY_PRESENT" : "NO_ENROLLMENT";
        } catch (IOException | RuntimeException unavailable) {
            return "ERROR_KEY_STORAGE";
        }
    }

    public enum KeyRemoval { REMOVED, ABSENT, BUSY, BLOCKED, ERROR_KEY_STORAGE }

    /** The exclusive lifecycle guard excludes an active or incompletely closed agent. */
    public static KeyRemoval removeLocalKey(Server server, ConsoleCommandSender caller) {
        if (caller == null || caller != server.getConsoleSender() || System.console() == null
                || server.isStopping()) return KeyRemoval.BLOCKED;
        if (!ExclusivePlayitAttempt.tryAcquire()) return KeyRemoval.BUSY;
        try {
            Path container = server.getWorldContainer().toPath().toAbsolutePath().normalize();
            return PrivateAgentKeyStore.removeExisting(container) ? KeyRemoval.REMOVED : KeyRemoval.ABSENT;
        } catch (IOException | RuntimeException unavailable) {
            return KeyRemoval.ERROR_KEY_STORAGE;
        } finally {
            ExclusivePlayitAttempt.release();
        }
    }

    /** Local interactive OS console only; no logger, chat, claim-link getter or fallback. */
    public synchronized boolean beginClaim(ConsoleCommandSender caller, boolean explicitlyEnabled,
                                           boolean loopbackPolicyVerified) {
        if (this.attempt != null) return false;
        Console console = System.console();
        if (caller == null || caller != this.server.getConsoleSender() || console == null
                || !LocalEnrollmentPolicy.allows(explicitlyEnabled, loopbackPolicyVerified,
                    this.server.hasWhitelist(), this.server.isWhitelistEnforced(),
                    this.server.isStopping(), this.server.getIp(), this.server.getPort())) {
            this.state = State.BLOCKED;
            return false;
        }
        Path container = this.server.getWorldContainer().toPath().toAbsolutePath().normalize();
        final boolean resume;
        try {
            resume = PrivateAgentKeyStore.hasPrivateKey(container);
        } catch (IOException | RuntimeException unavailable) {
            this.state = State.ERROR_KEY_STORAGE;
            return false;
        }
        if (!ExclusivePlayitAttempt.tryAcquire()) {
            this.state = State.BLOCKED;
            return false;
        }
        ClaimAttempt next = new ClaimAttempt(console, container, resume);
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
        State failureState = State.ERROR_KEY_STORAGE;
        boolean constructing = false;
        boolean cleanupConfirmed = true;
        boolean interrupted = false;
        try {
            if (current.stopped()) return;
            PrivateAgentKeyStore store = current.resume ? null : PrivateAgentKeyStore.prepareNew(current.container);
            String storedKey = current.resume ? PrivateAgentKeyStore.readExisting(current.container) : null;
            if (current.stopped()) return;
            ClaimPlatform platform = new ClaimPlatform(current, store, storedKey);
            storedKey = null;
            failureState = State.ERROR_AGENT_INIT;
            // The control-only factory cannot accept data channels, even after a tunnel is configured.
            constructing = true;
            agent = PlayitAgent.controlOnly(platform);
            constructing = false;
            platform.clearKey();
            if (current.stopped()) return;
            if (current.resume) {
                if (agent.getClaimCode() != null) throw new IOException("Existing agent not validated");
                accepted = true;
            } else {
            String code = agent.getClaimCode();
            if (code == null || !code.matches("[A-Za-z0-9_-]{1,128}")) throw new IOException("No valid claim challenge available");
            // Show the challenge only after Playit accepts the setup request.
            failureState = State.ERROR_NETWORK;
            PlayitAgent.ClaimStep initial = agent.claimStep();
            if (current.stopped()) return;
            if (initial != PlayitAgent.ClaimStep.NotDone) {
                failureState = initial == PlayitAgent.ClaimStep.Rejected ? State.REJECTED : State.ERROR_API_SETUP;
                failed = true;
                return;
            }
            failureState = State.ERROR_CONSOLE;
            synchronized (this) {
                if (this.attempt != current || current.stopped()) return;
                // Do not use Bukkit's console logger: it may persist into the server log.
                current.console.writer().println("Открой официальную страницу Playit в своём браузере для подтверждения:");
                current.console.writer().println("https://playit.gg/claim/" + code);
                current.console.writer().flush();
                if (current.console.writer().checkError()) throw new IOException("Interactive console output unavailable");
                platform.linkDisplayed = true;
                this.state = State.WAITING_FOR_MANUAL_APPROVAL;
            }
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
            while (!current.stopped() && System.nanoTime() < deadline) {
                failureState = State.ERROR_NETWORK;
                PlayitAgent.ClaimStep result = agent.claimStep();
                if (result == PlayitAgent.ClaimStep.Accepted) {
                    accepted = platform.written;
                    if (!accepted) {
                        failureState = State.ERROR_KEY_STORAGE;
                        throw new IOException("Key not persisted");
                    }
                    break;
                }
                if (current.stopped()) break;
                if (result == PlayitAgent.ClaimStep.Rejected) {
                    failureState = State.REJECTED;
                    failed = true;
                    break;
                }
                current.stop.await(5, TimeUnit.SECONDS);
            }
            if (!accepted && !current.stopped() && !failed) {
                failed = true;
                failureState = State.ERROR_TIMEOUT;
            }
            }
            if (accepted && !failed && !current.stopped()) {
                failureState = State.ERROR_CONTROL_CONNECT;
                synchronized (this) {
                    if (this.attempt != current || current.stopped()) return;
                    this.state = State.CONTROL_CONNECTING;
                }
                agent.run();
                long registrationDeadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
                while (!current.stopped() && current.registered.getCount() != 0
                        && System.nanoTime() < registrationDeadline) {
                    current.stop.await(1, TimeUnit.SECONDS);
                }
                if (!current.stopped() && current.registered.getCount() != 0) {
                    failed = true;
                    failureState = State.ERROR_TIMEOUT;
                } else if (!current.stopped()) {
                    synchronized (this) {
                        if (this.attempt == current && !current.stopped()) this.state = State.CONTROL_REGISTERED;
                    }
                    current.stop.await();
                }
            }
        } catch (ClaimFailure unavailable) {
            failed = true;
            failureState = switch (unavailable.reason()) {
                case VERSION_TOO_LONG -> State.ERROR_VERSION_TOO_LONG;
                case INVALID_CODE -> State.ERROR_INVALID_CODE;
                case CODE_EXPIRED -> State.ERROR_CODE_EXPIRED;
                case API_SETUP -> State.ERROR_API_SETUP;
                case API_EXCHANGE -> State.ERROR_API_EXCHANGE;
                case HTTP -> State.ERROR_HTTP;
                case RESPONSE -> State.ERROR_RESPONSE;
            };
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
                    this.state = !cleanupConfirmed ? State.ERROR_CLEANUP :
                        current.failed ? State.ERROR : failed ? failureState : accepted ? State.ACCEPTED : State.STOPPED;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static final class ClaimAttempt {
        final Console console;
        final Path container;
        final boolean resume;
        final CountDownLatch stop = new CountDownLatch(1);
        final CountDownLatch registered = new CountDownLatch(1);
        volatile boolean failed;
        ClaimAttempt(Console console, Path container, boolean resume) {
            this.console = console;
            this.container = container;
            this.resume = resume;
        }
        boolean stopped() { return stop.getCount() == 0; }
    }

    private static final class ClaimPlatform implements Platform {
        private final ClaimAttempt current;
        private final PrivateAgentKeyStore store;
        private boolean written;
        private boolean linkDisplayed;
        private String storedKey;
        ClaimPlatform(ClaimAttempt current, PrivateAgentKeyStore store, String storedKey) {
            this.current = current;
            this.store = store;
            this.storedKey = storedKey;
        }
        void clearKey() { this.storedKey = null; }
        @Override public Logger getLogger() { return NOPLogger.NOP_LOGGER; }
        @Override public String getVersion() { return "0.1.2-rzmc.11"; }
        @Override public String getAgentKey() { return this.storedKey; }
        @Override public void writeAgentKey(String key) throws IOException {
            if (this.current.stopped() || this.written || !this.linkDisplayed || this.store == null) throw new IOException("Enrollment no longer accepting");
            this.store.writeNew(key);
            this.written = true;
        }
        @Override public boolean shouldUseEpoll() { return false; }
        @Override public Path getCustomTunnelsConfigPath() { throw new UnsupportedOperationException("Custom routes disabled"); }
        @Override public void tunnelAddressInformation(String ignored) { /* Never report readiness. */ }
        @Override public void notifyError() { this.current.failed = true; this.current.stop.countDown(); }
        @Override public void controlRegistered() { this.current.registered.countDown(); }
        @Override public void newMinecraftConnection(InetSocketAddress peer, SocketChannel channel) { channel.close(); notifyError(); }
    }
}
