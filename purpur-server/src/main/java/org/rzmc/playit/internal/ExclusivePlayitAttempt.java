package org.rzmc.playit.internal;

import java.util.concurrent.atomic.AtomicBoolean;

/** One owned attempt per core classloader. A failed/unverified cleanup retains the gate. */
final class ExclusivePlayitAttempt {
    private static final AtomicBoolean HELD = new AtomicBoolean();
    private ExclusivePlayitAttempt() {}
    static boolean tryAcquire() { return HELD.compareAndSet(false, true); }
    static void release() { HELD.set(false); }
}
