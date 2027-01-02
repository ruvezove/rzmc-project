package org.purpurmc.purpur.util;

import ca.spottedleaf.common.time.TickTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;

/** Server-owned TPS windows. Call while holding the native tick statistics lock. */
public final class NativeTpsTracker {
    private final Window fiveSeconds = new Window(TimeUnit.SECONDS.toNanos(5));
    private final Window oneMinute = new Window(TimeUnit.MINUTES.toNanos(1));
    private final Window fiveMinutes = new Window(TimeUnit.MINUTES.toNanos(5));
    private final Window fifteenMinutes = new Window(TimeUnit.MINUTES.toNanos(15));
    private Snapshot snapshot;
    private long snapshotInterval;

    public void add(TickTime tick) {
        fiveSeconds.add(tick);
        oneMinute.add(tick);
        fiveMinutes.add(tick);
        fifteenMinutes.add(tick);
        snapshot = null;
    }

    public void invalidate() { snapshot = null; }

    public Snapshot snapshot(long tickInterval) {
        if (snapshot == null || snapshotInterval != tickInterval) {
            snapshot = current(tickInterval);
            snapshotInterval = tickInterval;
        }
        return snapshot;
    }

    public Snapshot current(long tickInterval) {
        return new Snapshot(fiveSeconds.average(tickInterval), oneMinute.average(tickInterval),
            fiveMinutes.average(tickInterval), fifteenMinutes.average(tickInterval));
    }

    public record Snapshot(double fiveSeconds, double oneMinute, double fiveMinutes, double fifteenMinutes) {
        public double[] toArray() {
            return new double[] {fiveSeconds, oneMinute, fiveMinutes, fifteenMinutes};
        }
    }

    private static final class Window {
        private final long interval;
        private final ArrayDeque<TickTime> ticks = new ArrayDeque<>();
        private final ArrayList<TickTime> missingPrevious = new ArrayList<>();
        private int missingHead;
        private long durationSum;

        private Window(long interval) { this.interval = interval; }

        private void add(TickTime tick) {
            TickTime first;
            // Match TickData's time window including the boundary and long arithmetic.
            while ((first = ticks.peekFirst()) != null && tick.tickStart() - first.tickEnd() > interval) {
                ticks.removeFirst();
                if (first.hasLastTick()) durationSum -= first.differenceFromLastTick(0L);
                else { missingPrevious.set(missingHead++, null); }
            }
            if (missingHead == missingPrevious.size()) {
                if (missingHead != 0) { missingPrevious.clear(); missingHead = 0; }
            } else if (missingHead >= 64 && missingHead >= missingPrevious.size() / 2) {
                missingPrevious.subList(0, missingHead).clear();
                missingHead = 0;
            }
            ticks.addLast(tick);
            if (tick.hasLastTick()) durationSum += tick.differenceFromLastTick(0L);
            else missingPrevious.add(tick);
        }

        private double average(long tickInterval) {
            if (ticks.isEmpty()) return 1.0E9 / (double) tickInterval;
            long total = durationSum;
            // For an initial or discontinuous tick, native fallback depends on the requested tick rate.
            for (int i = missingHead, size = missingPrevious.size(); i < size; i++) total += missingPrevious.get(i).differenceFromLastTick(tickInterval);
            return (double) ticks.size() / ((double) total / 1.0E9D);
        }
    }
}