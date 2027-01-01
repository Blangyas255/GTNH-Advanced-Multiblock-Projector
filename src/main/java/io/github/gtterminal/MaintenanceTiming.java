package io.github.gtterminal;

/**
 * A transition can reuse only the time already granted to the same job.
 * Deliberately never traverses REVIEW, retries a failed step, or enters FINISH.
 */
final class MaintenanceTiming {

    enum Phase {
        CAPTURE,
        SCAN,
        REVIEW,
        RECHECK,
        PLAN,
        APPLY,
        FINISH
    }

    static boolean continueNow(Phase before, Phase after, boolean reviewed, boolean burst) {
        switch (before) {
            case CAPTURE:
                return after == Phase.SCAN && !reviewed;
            case SCAN:
                return after == Phase.PLAN && !reviewed;
            case RECHECK:
                return after == Phase.PLAN && reviewed && burst;
            case PLAN:
                return after == Phase.APPLY && reviewed && burst;
            default:
                return false;
        }
    }

    static final int MAX = 262144;
    // The fast path aims to finish in a single tick. A pathological callback
    // may exhaust this budget; settle and resume only at a safe group boundary.
    static final long COMMIT_NANOS = 1000000000L;

    // Leave time for lighting, inventory sync and the remaining server handlers.
    // Jobs share one absolute deadline, including when a second player starts.
    static long fastDeadline(long tickStart, long now, long ordinary) {
        return Math.max(ordinary, Math.min(tickStart + 38000000L, now + 34000000L));
    }

    static int[] removalEnds(int n) {
        if (n <= 0 || n > MAX) throw new IllegalArgumentException("removal size");
        int first = Math.min(1536, n), step = n > 60000 ? 11264 : 5120;
        int[] cuts = new int[1 + (n - first + step - 1) / step];
        for (int i = 0; i < cuts.length; i++) cuts[i] = Math.min(n, first + i * step);
        return cuts;
    }

    static int positionCapacity(int size) {
        int needed = Math.max(0, Math.min(size, MAX));
        int cap = 512;
        while (cap < 2 * needed) cap *= 2;
        return cap;
    }

    private MaintenanceTiming() {}
}
