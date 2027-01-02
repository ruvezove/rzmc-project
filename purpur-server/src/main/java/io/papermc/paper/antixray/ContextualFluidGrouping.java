package io.papermc.paper.antixray;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * Pure selection over owner-verified ordinary fluid evidence; not a world state, render, or packet implementation.
 * Cavity membership and actual visibility are externally proven facts, never inferred from fluid connectivity.
 */
final class ContextualFluidGrouping {
    static final int MAX_SNAPSHOT_CELLS=8192;
    private static final int[][] FACES={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private ContextualFluidGrouping() {}

    enum FluidKind { WATER,LAVA }
    enum Mode { INDIVIDUAL,GROUP }
    enum GroupStatus { NOT_REQUESTED,NO_VISIBLE_SEED,OUTSIDE_CURRENT_CAVITY,STALE_SCOPE,DEFERRED,CONFIRMED }
    record Position(int x,int y,int z) {
        Position offset(int[] direction){return new Position(Math.addExact(x,direction[0]),Math.addExact(y,direction[1]),Math.addExact(z,direction[2]));}
    }
    record Scope(UUID worldId,UUID viewerId,long generation,OptionalLong currentCavity) {
        Scope {Objects.requireNonNull(worldId);Objects.requireNonNull(viewerId);Objects.requireNonNull(currentCavity);}
    }
    /** Ordinary fluid block only. Group eligibility and neighborhood completeness require independent owner proof. */
    record Evidence(FluidKind kind,OptionalLong cavity,boolean actuallyVisible,boolean groupEligible,boolean neighborhoodComplete) {
        Evidence {
            Objects.requireNonNull(kind);Objects.requireNonNull(cavity);
            if(groupEligible&&cavity.isEmpty())throw new IllegalArgumentException("Group eligibility requires a verified cavity");
        }
    }
    /** Immutable bounded snapshot for one viewer and one owner generation. Missing cells are not disclosure candidates. */
    record Snapshot(Scope scope,Map<Position,Evidence> cells,int maxCells) {
        Snapshot {
            Objects.requireNonNull(scope);Objects.requireNonNull(cells);
            if(maxCells<1||maxCells>MAX_SNAPSHOT_CELLS||cells.size()>maxCells)throw new IllegalArgumentException("Fluid snapshot exceeds its resource budget");
            cells=Map.copyOf(cells);
        }
    }
    record Selection(Set<Position> individual,Set<Position> additional,GroupStatus groupStatus) {
        Selection {
            individual=Set.copyOf(individual);additional=Set.copyOf(additional);Objects.requireNonNull(groupStatus);
            if(individual.size()>1||!java.util.Collections.disjoint(individual,additional)
                ||(groupStatus!=GroupStatus.CONFIRMED&&!additional.isEmpty()))throw new IllegalArgumentException("Invalid selection");
        }
    }

    static Selection select(Snapshot snapshot,Scope scope,Position seed,Mode mode,int groupBudget){
        Objects.requireNonNull(snapshot);Objects.requireNonNull(scope);Objects.requireNonNull(seed);Objects.requireNonNull(mode);
        if(!snapshot.scope.equals(scope))return new Selection(Set.of(),Set.of(),GroupStatus.STALE_SCOPE);
        Evidence initial=snapshot.cells.get(seed);
        if(initial==null||!initial.actuallyVisible)return new Selection(Set.of(),Set.of(),GroupStatus.NO_VISIBLE_SEED);
        if(mode==Mode.INDIVIDUAL)return new Selection(Set.of(seed),Set.of(),GroupStatus.NOT_REQUESTED);
        if(scope.currentCavity.isEmpty()||!scope.currentCavity.equals(initial.cavity))return new Selection(Set.of(seed),Set.of(),GroupStatus.OUTSIDE_CURRENT_CAVITY);
        if(!initial.groupEligible||groupBudget<1||groupBudget>snapshot.maxCells)return deferred(seed);

        final Set<Position> members=new HashSet<>();
        final ArrayDeque<Position> frontier=new ArrayDeque<>();
        members.add(seed);frontier.add(seed);
        while(!frontier.isEmpty()){
            Position current=frontier.removeFirst();
            Evidence evidence=snapshot.cells.get(current);
            if(!evidence.neighborhoodComplete)return deferred(seed);
            for(int[] face:FACES){
                final Position adjacent;
                try{adjacent=current.offset(face);}catch(ArithmeticException ex){return deferred(seed);}
                Evidence neighbor=snapshot.cells.get(adjacent);
                // Scope and fluid identity are independent of path connectivity.
                if(neighbor==null||neighbor.kind!=initial.kind||!scope.currentCavity.equals(neighbor.cavity))continue;
                if(!neighbor.groupEligible)return deferred(seed);
                if(members.contains(adjacent))continue;
                if(members.size()>=groupBudget)return deferred(seed);
                members.add(adjacent);frontier.addLast(adjacent);
            }
        }
        members.remove(seed);
        return new Selection(Set.of(seed),members,GroupStatus.CONFIRMED);
    }
    private static Selection deferred(Position seed){return new Selection(Set.of(seed),Set.of(),GroupStatus.DEFERRED);}
}
