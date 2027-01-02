package org.rzmc.playit;

import java.util.function.Supplier;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;
import org.rzmc.playit.api.PlayitTunnelService;

/**
 * Owns exactly one lazily created provider for this plugin lifecycle.
 * No factory call, registration or start occurs unless all explicit gates pass.
 * All lifecycle calls are on the server thread; the real provider must be async.
 */
final class OwnedProviderControl<T extends PlayitTunnelService> {
    @FunctionalInterface
    interface StartOperation<T> {
        boolean request(T provider, boolean explicitlyEnabled, boolean reviewedLoopbackPolicy);
    }

    private final Plugin owner;
    private final ServicesManager services;
    private final Supplier<T> factory;
    private final StartOperation<T> starter;
    private T owned;
    private boolean closed;
    private boolean starting;
    private boolean attemptOutstanding;

    OwnedProviderControl(Plugin owner, ServicesManager services, Supplier<T> factory,
            StartOperation<T> starter) {
        this.owner = owner;
        this.services = services;
        this.factory = factory;
        this.starter = starter;
    }

    StatusProbe.State start(boolean enabled, boolean testOptIn, boolean ownerReviewed,
            boolean actualLocalPolicyEligible) {
        if (closed || !enabled || !owner.isEnabled()) {
            return StatusProbe.State.DISABLED;
        }
        // The reviewed flag is an explicit operator assertion, not proof.
        // The genuine core independently validates the actual server policy again.
        if (starting || !testOptIn || !ownerReviewed || !actualLocalPolicyEligible) {
            return StatusProbe.State.START_BLOCKED;
        }
        starting = true;
        try {
            if (owned == null) {
                for (RegisteredServiceProvider<PlayitTunnelService> registration
                        : services.getRegistrations(PlayitTunnelService.class)) {
                    if (registration.getPlugin() == owner) {
                        return StatusProbe.State.AMBIGUOUS_PROVIDER;
                    }
                }
                T candidate = factory.get();
                if (candidate == null) {
                    return StatusProbe.State.NO_PROVIDER;
                }
                owned = candidate;
                services.register(PlayitTunnelService.class, candidate, owner, ServicePriority.Normal);
            }

            // Registration callbacks may change the registry. Recheck before start.
            if (closed || !hasExactOwnedRegistration()) {
                return StatusProbe.State.PROVIDER_CHANGED;
            }
            if (attemptOutstanding && !"STOPPED".equals(owned.status()) && !"BLOCKED".equals(owned.status())) {
                return StatusProbe.State.START_BLOCKED;
            }
            // Only a stopped or preflight-blocked provider can accept another explicit attempt.
            attemptOutstanding = starter.request(owned, enabled, ownerReviewed);
            return attemptOutstanding ? StatusProbe.State.START_REQUESTED : StatusProbe.State.START_BLOCKED;
        } catch (RuntimeException | LinkageError failure) {
            // A provider may have queued resources before throwing; request its own async stop.
            close();
            return StatusProbe.State.PROVIDER_ERROR;
        } finally {
            starting = false;
        }
    }

    boolean canBeginEnrollment() {
        if (closed || starting) {
            return false;
        }
        if (owned == null) {
            return true;
        }
        try {
            // ERROR may include incomplete transport cleanup. Do not overlap
            // enrollment with uncertain resources; require a terminal safe state.
            return switch (owned.status()) {
                case "DISABLED", "BLOCKED", "STOPPED" -> true;
                default -> false;
            };
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    boolean hasOwnedProvider() {
        return owned != null;
    }

    StatusProbe.State stop() {
        if (closed || owned == null) {
            return StatusProbe.State.NO_PROVIDER;
        }
        try {
            // Availability is readiness, not lifecycle ownership. An UNVERIFIED
            // or STARTING attempt must be stoppable even when isAvailable is false.
            owned.stop();
            return StatusProbe.State.STOP_REQUESTED;
        } catch (RuntimeException | LinkageError failure) {
            return StatusProbe.State.PROVIDER_ERROR;
        }
    }

    void serviceUnregistered(RegisteredServiceProvider<?> registration) {
        if (registration.getService() == PlayitTunnelService.class
                && registration.getPlugin() == owner && registration.getProvider() == owned) {
            // Fail closed if an active observer/service registration disappeared.
            // Retain this instance to prevent starting a second one in this lifecycle.
            stop();
        }
    }

    T ownedProvider() { return owned; }

    boolean close() {
        closed = true;
        T provider = owned;
        owned = null;
        if (provider == null) {
            return true;
        }
        boolean ok = true;
        try {
            provider.stop();
        } catch (RuntimeException | LinkageError failure) {
            ok = false;
        }
        try {
            services.unregister(PlayitTunnelService.class, provider);
        } catch (RuntimeException | LinkageError failure) {
            ok = false;
        }
        return ok;
    }

    private boolean hasExactOwnedRegistration() {
        int ownRegistrations = 0;
        boolean exact = false;
        for (RegisteredServiceProvider<PlayitTunnelService> registration
                : services.getRegistrations(PlayitTunnelService.class)) {
            if (registration.getPlugin() == owner) {
                ownRegistrations++;
                exact |= registration.getProvider() == owned;
            }
        }
        return ownRegistrations == 1 && exact;
    }
}
