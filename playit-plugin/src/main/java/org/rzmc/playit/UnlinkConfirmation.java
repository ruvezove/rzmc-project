package org.rzmc.playit;

import java.util.concurrent.TimeUnit;

/** Only the local console can arm or consume this one-shot confirmation. */
final class UnlinkConfirmation {
    private boolean armed;
    private long requested;

    void arm(long now) {
        requested = now;
        armed = true;
    }

    boolean consume(long now) {
        boolean confirmed = armed && now - requested < TimeUnit.SECONDS.toNanos(30);
        armed = false;
        return confirmed;
    }

    void cancel() {
        armed = false;
    }
}
