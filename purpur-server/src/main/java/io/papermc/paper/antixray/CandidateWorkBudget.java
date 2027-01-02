package io.papermc.paper.antixray;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Candidate admission accounting only; no authority or geometry is retained. */
final class CandidateWorkBudget {
    private final int perPlayer, global, maxPlayers;
    private final Map<UUID,Integer> used = new HashMap<>();
    private boolean initialized;
    private int tick, total;

    CandidateWorkBudget(int perPlayer,int maxPlayers) {
        if (perPlayer<1||perPlayer>8192||maxPlayers<1||maxPlayers>65536)
            throw new IllegalArgumentException("Invalid candidate budget");
        this.perPlayer=perPlayer;
        this.maxPlayers=maxPlayers;
        this.global=Math.min(8192,perPlayer*maxPlayers);
    }

    boolean reserve(int now,UUID player,int count) {
        if (player==null||count<0||count>perPlayer) return false;
        if (!initialized||tick!=now) {
            initialized=true;tick=now;total=0;used.clear();
        }
        if (count==0) return true;
        if (!used.containsKey(player)&&used.size()>=maxPlayers) return false;
        int prior=used.getOrDefault(player,0);
        if (count>perPlayer-prior||count>global-total) return false;
        used.put(player,prior+count);total+=count;
        return true;
    }
}
