package io.papermc.paper.antixray;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Native-owned immutable settings. Existing mode stays off unless explicitly enabled. */
record ContextualPolicySettings(boolean enabled, int maxRange, int globalReadsPerTick,
                                int playerReadsPerTick, int maxCandidates, int maxTrackedPlayers) {
    private static final Set<String> KEYS = Set.of(
        "enabled", "max-range", "global-reads-per-tick", "player-reads-per-tick",
        "max-candidates", "max-tracked-players");

    ContextualPolicySettings {
        if (maxRange < 1 || maxRange > 1024 || globalReadsPerTick < 1 ||
            globalReadsPerTick > 1_000_000 || playerReadsPerTick < 1 ||
            playerReadsPerTick > globalReadsPerTick || maxCandidates < 1 ||
            maxCandidates > 8192 || maxTrackedPlayers < 1 || maxTrackedPlayers > 65536) {
            throw new IllegalArgumentException("Invalid contextual policy resource limit");
        }
    }

    static ContextualPolicySettings defaults() {
        return new ContextualPolicySettings(false,128,16000,4000,512,128);
    }

    /** Strict typed input from a future native configuration binding, not client input. */
    static ContextualPolicySettings load(Map<String,?> values) {
        Objects.requireNonNull(values);
        if (!KEYS.containsAll(values.keySet())) throw new IllegalArgumentException("Unknown contextual setting");
        ContextualPolicySettings d = defaults();
        Object enabled = values.containsKey("enabled") ? values.get("enabled") : d.enabled;
        if (!(enabled instanceof Boolean flag)) throw new IllegalArgumentException("enabled must be a boolean");
        return new ContextualPolicySettings(flag, integer(values,"max-range",d.maxRange),
            integer(values,"global-reads-per-tick",d.globalReadsPerTick),
            integer(values,"player-reads-per-tick",d.playerReadsPerTick),
            integer(values,"max-candidates",d.maxCandidates),
            integer(values,"max-tracked-players",d.maxTrackedPlayers));
    }

    private static int integer(Map<String,?> values,String key,int fallback) {
        if (!values.containsKey(key)) return fallback;
        Object value = values.get(key);
        if (!(value instanceof Integer n)) throw new IllegalArgumentException(key + " must be an integer");
        return n;
    }
}
