package org.rzmc.playit;

import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.command.ConsoleCommandSender;

/** Explicitly requested, owned enrollment; never opens a transport. */
final class EnrollmentControl<T> {
    enum State {
        DISABLED, NO_ENROLLMENT, CLAIM_REQUESTED, CLAIM_BLOCKED, TRANSPORT_BUSY,
        IDLE, KEY_PRESENT, STARTING, WAITING_FOR_MANUAL_APPROVAL, CONTROL_CONNECTING, CONTROL_REGISTERED,
        STOPPING, ACCEPTED, STOPPED,
        ERROR, BLOCKED, CANCEL_REQUESTED, UNKNOWN, PROVIDER_ERROR, REJECTED,
        ERROR_VERSION_TOO_LONG, ERROR_INVALID_CODE, ERROR_CODE_EXPIRED, ERROR_API_SETUP,
        ERROR_API_EXCHANGE, ERROR_HTTP, ERROR_RESPONSE, ERROR_NETWORK, ERROR_TIMEOUT,
        ERROR_KEY_STORAGE, ERROR_CONSOLE, ERROR_AGENT_INIT, ERROR_CONTROL_CONNECT, ERROR_CLEANUP
    }

    @FunctionalInterface
    interface Begin<T> {
        boolean request(T enrollment, ConsoleCommandSender caller, boolean explicitlyEnabled,
                boolean reviewedLoopbackPolicy);
    }

    private final Supplier<T> factory;
    private final Begin<T> begin;
    private final Function<T, String> status;
    private final Consumer<T> stop;
    private final Supplier<String> localStatus;
    private T owned;
    private boolean requesting;
    private boolean closed;

    EnrollmentControl(Supplier<T> factory, Begin<T> begin, Function<T, String> status,
            Consumer<T> stop) {
        this(factory, begin, status, stop, () -> "NO_ENROLLMENT");
    }

    EnrollmentControl(Supplier<T> factory, Begin<T> begin, Function<T, String> status,
            Consumer<T> stop, Supplier<String> localStatus) {
        this.factory = factory;
        this.begin = begin;
        this.status = status;
        this.stop = stop;
        this.localStatus = localStatus;
    }

    State claim(ConsoleCommandSender actualLocalConsole, boolean enabled, boolean testOptIn,
            boolean ownerReviewed, boolean localPolicyEligible, boolean transportIdle) {
        if (closed || !enabled) {
            return State.DISABLED;
        }
        if (!transportIdle) {
            return State.TRANSPORT_BUSY;
        }
        if (requesting || !testOptIn || !ownerReviewed || !localPolicyEligible) {
            return State.CLAIM_BLOCKED;
        }
        requesting = true;
        try {
            State stored = localState();
            if (stored == State.KEY_PRESENT || stored == State.ERROR_KEY_STORAGE) return stored;
            if (owned == null) {
                owned = factory.get();
                if (owned == null) {
                    return State.NO_ENROLLMENT;
                }
            } else if (!isTerminal(readState())) {
                return State.CLAIM_BLOCKED;
            }
            if (begin.request(owned, actualLocalConsole, enabled, ownerReviewed)) return State.CLAIM_REQUESTED;
            State result = readState();
            return result == State.KEY_PRESENT || result == State.ERROR_KEY_STORAGE
                ? result : State.CLAIM_BLOCKED;
        } catch (RuntimeException | LinkageError failure) {
            close();
            return State.PROVIDER_ERROR;
        } finally {
            requesting = false;
        }
    }

    State status() {
        if (closed) {
            return State.DISABLED;
        }
        if (owned == null) {
            try { return localState(); }
            catch (RuntimeException | LinkageError failure) { return State.PROVIDER_ERROR; }
        }
        try {
            return readState();
        } catch (RuntimeException | LinkageError failure) {
            return State.PROVIDER_ERROR;
        }
    }

    boolean canStartTransport() {
        if (closed || requesting) {
            return false;
        }
        if (owned == null) {
            return true;
        }
        try {
            return isTerminal(readState());
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    void forgetStoppedEnrollment() {
        if (canStartTransport()) owned = null;
    }

    State cancel() {
        if (closed || owned == null) {
            return State.NO_ENROLLMENT;
        }
        try {
            stop.accept(owned);
            return State.CANCEL_REQUESTED;
        } catch (RuntimeException | LinkageError failure) {
            return State.PROVIDER_ERROR;
        }
    }

    boolean close() {
        closed = true;
        T previous = owned;
        owned = null;
        if (previous == null) {
            return true;
        }
        try {
            stop.accept(previous);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    private State localState() {
        String value = localStatus.get();
        if ("KEY_PRESENT".equals(value)) return State.KEY_PRESENT;
        if ("NO_ENROLLMENT".equals(value)) return State.NO_ENROLLMENT;
        if ("ERROR_KEY_STORAGE".equals(value)) return State.ERROR_KEY_STORAGE;
        return State.UNKNOWN;
    }

    private State readState() {
        String value = status.apply(owned);
        if (value == null) {
            return State.UNKNOWN;
        }
        // A fixed allow-list; never echo or log provider-originated strings.
        return switch (value) {
            case "IDLE" -> State.IDLE;
            case "KEY_PRESENT" -> State.KEY_PRESENT;
            case "STARTING" -> State.STARTING;
            case "WAITING_FOR_MANUAL_APPROVAL" -> State.WAITING_FOR_MANUAL_APPROVAL;
            case "CONTROL_CONNECTING" -> State.CONTROL_CONNECTING;
            case "CONTROL_REGISTERED" -> State.CONTROL_REGISTERED;
            case "STOPPING" -> State.STOPPING;
            case "ACCEPTED" -> State.ACCEPTED;
            case "STOPPED" -> State.STOPPED;
            case "ERROR" -> State.ERROR;
            case "REJECTED" -> State.REJECTED;
            case "ERROR_VERSION_TOO_LONG" -> State.ERROR_VERSION_TOO_LONG;
            case "ERROR_INVALID_CODE" -> State.ERROR_INVALID_CODE;
            case "ERROR_CODE_EXPIRED" -> State.ERROR_CODE_EXPIRED;
            case "ERROR_API_SETUP" -> State.ERROR_API_SETUP;
            case "ERROR_API_EXCHANGE" -> State.ERROR_API_EXCHANGE;
            case "ERROR_HTTP" -> State.ERROR_HTTP;
            case "ERROR_RESPONSE" -> State.ERROR_RESPONSE;
            case "ERROR_NETWORK" -> State.ERROR_NETWORK;
            case "ERROR_TIMEOUT" -> State.ERROR_TIMEOUT;
            case "ERROR_KEY_STORAGE" -> State.ERROR_KEY_STORAGE;
            case "ERROR_CONSOLE" -> State.ERROR_CONSOLE;
            case "ERROR_AGENT_INIT" -> State.ERROR_AGENT_INIT;
            case "ERROR_CONTROL_CONNECT" -> State.ERROR_CONTROL_CONNECT;
            case "ERROR_CLEANUP" -> State.ERROR_CLEANUP;
            case "BLOCKED" -> State.BLOCKED;
            default -> State.UNKNOWN;
        };
    }

    private static boolean isTerminal(State state) {
        // Contract of the pinned core: only these states mean no
        // enrollment attempt remains. Unknown data fails closed.
        return state == State.IDLE || state == State.KEY_PRESENT || state == State.BLOCKED || state == State.ACCEPTED
            || state == State.STOPPED || state == State.ERROR || state == State.REJECTED
            || (state.name().startsWith("ERROR_") && state != State.ERROR_CLEANUP);
    }
}
