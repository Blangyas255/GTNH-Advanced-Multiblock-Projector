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

    static int positionCapacity(int size) {
        int needed = Math.max(0, Math.min(size, MAX));
        int cap = 512;
        while (cap < 2 * needed) cap *= 2;
        return cap;
    }

    private MaintenanceTiming() {}
}
