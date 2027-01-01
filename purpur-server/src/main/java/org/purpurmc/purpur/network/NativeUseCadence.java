package org.purpurmc.purpur.network;

/** Per-owner, server-tick admission using the current item's real recharge. */
public final class NativeUseCadence {
    private int last, pendingTick;
    private boolean hasLast, pending;

    public boolean begin(int serverTick, int currentRechargeTicks) {
        if (currentRechargeTicks < 1) throw new IllegalArgumentException("Invalid recharge");
        if (pending || (hasLast && Integer.compareUnsigned(serverTick - last, currentRechargeTicks) < 0)) return false;
        pendingTick = serverTick;
        pending = true;
        return true;
    }

    public void complete(boolean accepted) {
        if (!pending) throw new IllegalStateException("No pending item use");
        if (accepted) {
            last = pendingTick;
            hasLast = true;
        }
        pending = false;
    }

    public boolean acquire(int serverTick, int currentRechargeTicks) {
        if (!begin(serverTick, currentRechargeTicks)) return false;
        complete(true);
        return true;
    }
}
