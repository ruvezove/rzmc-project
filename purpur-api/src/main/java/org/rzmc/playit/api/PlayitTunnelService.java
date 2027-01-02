package org.rzmc.playit.api;

/**
 * Lifecycle and health view of an optional Playit integration.
 * Registration of a provider is not proof that a tunnel is available.
 */
public interface PlayitTunnelService {
    /** True only when a validated provider reports a usable active service. */
    boolean isAvailable();

    /** Returns a short, non-sensitive description of current service state. */
    String status();

    /** Requests an idempotent stop of this provider. */
    void stop();
}
