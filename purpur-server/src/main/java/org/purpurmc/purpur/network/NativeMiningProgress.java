package org.purpurmc.purpur.network;

/** Per-target native digging simulation: each observed server tick uses the current vanilla destruction rate. */
public final class NativeMiningProgress {
    public enum Mode {
        STRICT, LEGACY;
        public static Mode parse(String raw) {
            return raw != null && LEGACY.name().equalsIgnoreCase(raw.trim()) ? LEGACY : STRICT;
        }
    }
    private boolean active;
    private int lastTick;
    private double progress;

    public void start(int tick, float first) {
        active = true;
        lastTick = tick;
        progress = bounded(first);
    }

    public float advance(int tick, float nativeRate) {
        if (!active) return 0.0F;
        if (tick != lastTick) {
            lastTick = tick;
            progress = Math.min(1.0, progress + bounded(nativeRate));
        }
        return (float) progress;
    }

    /** A completion request terminates the session, whether or not enough native work was done. */
    public boolean finish(int tick, float nativeRate) {
        return finish(tick, nativeRate, Mode.STRICT);
    }

    public boolean finish(int tick, float nativeRate, Mode mode) {
        // Use the historical vanilla completion tolerance, not delayed or stale mining sessions.
        final float completion = mode == Mode.LEGACY ? 0.7F : 1.0F;
        final boolean complete = active && advance(tick, nativeRate) >= completion;
        reset();
        return complete;
    }

    public void reset() {
        active = false;
        progress = 0.0F;
    }

    /** An ordinary abort already emits the same visual clear; preserve plugin-observed events. */
    public static boolean canReuseAbortClear(boolean active, boolean delayed, boolean sameTarget, boolean progressListeners) {
        return active && !delayed && sameTarget && !progressListeners;
    }

    private static float bounded(float value) {
        return Float.isFinite(value) ? Math.clamp(value, 0.0F, 1.0F) : 0.0F;
    }
}
