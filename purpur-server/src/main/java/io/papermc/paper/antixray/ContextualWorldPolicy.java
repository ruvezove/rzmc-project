package io.papermc.paper.antixray;

import io.papermc.paper.configuration.type.EngineMode;
import java.util.Collection;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable owner-captured criteria for contextual candidates, independent of world or packet access.
 * Capture must use the effective native controller generation and the existing ore-only allowlist.
 * This is not an authorization to disclose a candidate; ordinary protection and visible geometry remain independent.
 */
final class ContextualWorldPolicy<T> {
    private final UUID worldId;
    private final long generation;
    private final boolean active;
    private final int minSectionY,maxSectionYExclusive;
    private final Set<T> candidateKinds;

    private ContextualWorldPolicy(UUID worldId,long generation,boolean active,int minSectionY,int maxSectionYExclusive,Set<T> candidateKinds){
        this.worldId=worldId;this.generation=generation;this.active=active;this.minSectionY=minSectionY;
        this.maxSectionYExclusive=maxSectionYExclusive;this.candidateKinds=Set.copyOf(candidateKinds);
    }

    /**
     * Called only on the owner thread, with the controller's effective configuration, not mutable reload settings.
     * The caller supplies the stable ore identities already supported by the contextual implementation.
     */
    static <T> ContextualWorldPolicy<T> capture(UUID worldId,long generation,boolean contextualRequested,
        boolean baselineActive,EngineMode effectiveMode,int effectiveMaxBlockHeight,int worldMinSectionY,int worldSectionCount,
        Collection<? extends T> effectiveHiddenBlocks,Set<? extends T> contextualOreKinds){
        Objects.requireNonNull(worldId);Objects.requireNonNull(effectiveMode);
        Objects.requireNonNull(effectiveHiddenBlocks);Objects.requireNonNull(contextualOreKinds);
        if(worldSectionCount<1||(long)worldMinSectionY+worldSectionCount>Integer.MAX_VALUE)throw new IllegalArgumentException("Invalid world section extent");
        final boolean active=contextualRequested&&baselineActive&&effectiveMode==EngineMode.HIDE;
        // The native controller uses a section-aligned exclusive upper bound, including for negative heights.
        final int maxSectionYExclusive=Math.min(effectiveMaxBlockHeight>>4,worldMinSectionY+worldSectionCount);
        final Set<T> intersection=new HashSet<>();
        if(active){for(T block:effectiveHiddenBlocks)if(block!=null&&contextualOreKinds.contains(block))intersection.add(block);}
        return new ContextualWorldPolicy<>(worldId,generation,active,worldMinSectionY,maxSectionYExclusive,intersection);
    }

    boolean active(){return active;}
    Set<T> candidateKinds(){return candidateKinds;}
    boolean coversCandidate(UUID world,long generation,int y,T kind){
        final int sy=y>>4;
        return active&&this.generation==generation&&worldId.equals(world)&&sy>=minSectionY&&sy<maxSectionYExclusive
            &&kind!=null&&candidateKinds.contains(kind);
    }
}
