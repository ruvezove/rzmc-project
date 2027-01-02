package org.rzmc.playit;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;
import org.rzmc.playit.api.PlayitTunnelService;

/**
 * Explicit, session-local observer of a provider owned by the adapter.
 * No provider registration or transport is created by this class.
 * Call all methods on the ordinary Bukkit command/lifecycle thread.
 */
final class StatusProbe {
    enum State {
        DISABLED,
        DETACHED,
        ATTACHED,
        NO_PROVIDER,
        AMBIGUOUS_PROVIDER,
        PROVIDER_CHANGED,
        UNAVAILABLE,
        STOPPED,
        STARTING,
        CONNECTING,
        RECONNECTING,
        TUNNEL_REGISTERED,
        FORWARDING,
        START_REQUESTED,
        START_BLOCKED,
        UNVERIFIED,
        BLOCKED,
        RUNNING,
        STOPPING,
        STOP_REQUESTED,
        ERROR,
        UNKNOWN,
        PROVIDER_ERROR
    }

    private final Plugin expectedOwner;
    private final ServicesManager services;
    private boolean enabled;
    private PlayitTunnelService attached;

    StatusProbe(Plugin expectedOwner, ServicesManager services, boolean enabled) {
        this.expectedOwner = expectedOwner;
        this.services = services;
        this.enabled = enabled;
    }

    State attach() {
        attached = null;
        if (!enabled) {
            return State.DISABLED;
        }
        try {
            Lookup lookup = lookup();
            if (lookup.provider() == null) {
                return lookup.state();
            }
            attached = lookup.provider();
            return State.ATTACHED;
        } catch (RuntimeException | LinkageError failure) {
            return State.PROVIDER_ERROR;
        }
    }

    State detach() {
        attached = null;
        return enabled ? State.DETACHED : State.DISABLED;
    }

    void disable() {
        enabled = false;
        attached = null;
    }

    void serviceUnregistered(RegisteredServiceProvider<?> registration) {
        if (registration.getService() == PlayitTunnelService.class
            && registration.getPlugin() == expectedOwner
            && registration.getProvider() == attached) {
            attached = null;
        }
    }

    void ownerDisabled(Plugin owner) {
        if (owner == expectedOwner) {
            disable();
        }
    }

    /** Reports the exact owned core binding independently of transport readiness. */
    State attachmentStatus() {
        if (!enabled || attached == null) return State.DETACHED;
        try {
            if (lookup().provider() == attached) return State.ATTACHED;
        } catch (RuntimeException | LinkageError ignored) {
            // A stale or failed registration is never considered attached.
        }
        attached = null;
        return State.DETACHED;
    }

    State status() {
        if (!enabled) {
            return State.DISABLED;
        }
        if (attached == null) {
            return State.DETACHED;
        }
        try {
            Lookup lookup = lookup();
            if (lookup.provider() != attached) {
                attached = null;
                return lookup.provider() == null ? lookup.state() : State.PROVIDER_CHANGED;
            }
            // Cached provider status only: the canonical contract requires safe, non-sensitive state.
            boolean available = attached.isAvailable();
            String state = attached.status();
            if (state == null) {
                return State.UNKNOWN;
            }
            return switch (state) {
                case "STOPPED" -> State.STOPPED;
                case "STARTING" -> State.STARTING;
                case "CONNECTING" -> State.CONNECTING;
                case "RECONNECTING" -> State.RECONNECTING;
                case "TUNNEL_REGISTERED" -> State.TUNNEL_REGISTERED;
                case "FORWARDING" -> State.FORWARDING;
                case "RUNNING" -> available ? State.RUNNING : State.UNAVAILABLE;
                case "STOPPING" -> State.STOPPING;
                case "UNVERIFIED" -> State.UNVERIFIED;
                case "BLOCKED" -> State.BLOCKED;
                case "DISABLED" -> State.DISABLED;
                case "ERROR" -> State.ERROR;
                case "UNAVAILABLE" -> State.UNAVAILABLE;
                default -> State.UNKNOWN;
            };
        } catch (RuntimeException | LinkageError failure) {
            // Never expose a provider's free-form diagnostic or exception.
            attached = null;
            return State.PROVIDER_ERROR;
        }
    }

    private Lookup lookup() {
        if (!expectedOwner.isEnabled()) {
            return new Lookup(State.NO_PROVIDER, null);
        }

        PlayitTunnelService candidate = null;
        // RZMC supplies the canonical class. Only registrations owned by our
        // exact Plugin instance qualify, not another plugin's claimed provider.
        for (RegisteredServiceProvider<PlayitTunnelService> registration
                : services.getRegistrations(PlayitTunnelService.class)) {
            if (registration.getPlugin() != expectedOwner) {
                continue;
            }
            if (candidate != null) {
                return new Lookup(State.AMBIGUOUS_PROVIDER, null);
            }
            candidate = registration.getProvider();
        }

        return candidate == null ? new Lookup(State.NO_PROVIDER, null)
            : new Lookup(State.ATTACHED, candidate);
    }

    private record Lookup(State state, PlayitTunnelService provider) {}
}
