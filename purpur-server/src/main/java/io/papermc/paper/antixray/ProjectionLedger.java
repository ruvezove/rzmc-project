package io.papermc.paper.antixray;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Per-connection/world projection history. The native delivery owner supplies
 * unique block-identity versions, validates scope and confirms only successful
 * outgoing updates. A property change alone never establishes a grant.
 * Not a packet filter or a substitute for baseline Anti-Xray.
 */
final class ProjectionLedger {
    private final int capacity;
    private final Map<ContextVisibility.Block, Long> known = new HashMap<>();
    private final Map<ContextVisibility.Block, Long> pending = new HashMap<>();
    private long frame;
    private boolean initialized, active;

    ProjectionLedger(int capacity) {
        if (capacity < 1 || capacity > 65536) throw new IllegalArgumentException("Invalid capacity");
        this.capacity = capacity;
    }

    void beginFrame(long next) {
        if (initialized && next <= frame) throw new IllegalArgumentException("Non-monotonic frame");
        initialized = active = true;
        frame = next;
        pending.clear();
    }

    boolean permits(ContextVisibility.Block block, long identity, boolean baselineAllows,
                    boolean scopeAuthorized, ContextVisibility.Decision proof) {
        Objects.requireNonNull(block);
        if (!active || !baselineAllows || !scopeAuthorized) {
            forget(block);
            return false;
        }
        if (Objects.equals(known.get(block), identity)) return true;
        if (known.containsKey(block)) forget(block);
        if (proof != ContextVisibility.Decision.REVEAL) {
            pending.remove(block);
            return false;
        }
        if (!pending.containsKey(block) && known.size() + pending.size() >= capacity) return false;
        pending.put(block, identity);
        return true;
    }

    boolean recordDelivered(long confirmedFrame, ContextVisibility.Block block, long identity) {
        if (!active || confirmedFrame != frame) return false;
        if (Objects.equals(known.get(block), identity)) return true;
        if (!Objects.equals(pending.get(block), identity)) return false;
        pending.remove(block);
        known.put(block, identity);
        return true;
    }

    void forget(ContextVisibility.Block block) {
        known.remove(block);
        pending.remove(block);
    }

    void resetScope() {
        active = false;
        known.clear();
        pending.clear();
    }
}
