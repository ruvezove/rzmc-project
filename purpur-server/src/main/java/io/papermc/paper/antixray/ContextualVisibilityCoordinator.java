package io.papermc.paper.antixray;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** A synchronous native component. Actual delivery lifecycle ownership remains external.
 * No revision or authorization result is retained across calls.
 */
final class ContextualVisibilityCoordinator {
    private final ContextualPolicySettings settings;
    private final NativeVisibilityAdapter adapter;

    ContextualVisibilityCoordinator(MinecraftServer server, NativeVisibilityAdapter.AuthoritativeScope scope,
                                    ContextualPolicySettings settings) {
        this.settings = Objects.requireNonNull(settings);
        this.adapter = settings.enabled() ? new NativeVisibilityAdapter(server,scope,
            settings.maxRange(),settings.globalReadsPerTick(),settings.playerReadsPerTick(),
            settings.maxCandidates(),settings.maxTrackedPlayers()) : null;
    }

    NativeVisibilityAdapter.BatchResult classify(ServerPlayer player,
            List<NativeVisibilityAdapter.Candidate> candidates) {
        Objects.requireNonNull(candidates);
        // Disabled mode means the existing caller must keep its own baseline path;
        // this coordinator is only for additional decisions in opt-in mode.
        if (!settings.enabled() || adapter == null || candidates.size() > settings.maxCandidates())
            return new NativeVisibilityAdapter.BatchResult(List.of(),candidates.size());
        return adapter.classifyBatch(player,candidates);
    }

    static boolean permits(ContextualPolicySettings settings,boolean baselineAllows,boolean scopeAuthorized,
                           ContextVisibility.Decision decision) {
        return ContextualDisclosureGate.permits(settings.enabled(),baselineAllows,scopeAuthorized,decision);
    }
}
