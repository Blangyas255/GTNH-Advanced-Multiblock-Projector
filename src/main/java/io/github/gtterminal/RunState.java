package io.github.gtterminal;

/** StructureLib counts elements, which need not be individual blocks. */
final class RunState {

    enum Result {

        MORE("started"),
        DONE("done"),
        UNSUPPORTED("unsupported"),
        BLOCKED("blocked"),
        BATCH("batch"),
        UNLOADED("unloaded");

        final String key;

        Result(String key) {
            this.key = key;
        }
    }

    final boolean continuous;
    private int emptyPasses;
    int rounds;
    long total;

    RunState(boolean continuous) {
        this.continuous = continuous;
    }

    Result accept(int built) {
        return accept(built, Math.max(0, built), false, false, false, false);
    }

    Result accept(int built, int consumed, boolean sliced, boolean walked, boolean stopped, boolean unloaded) {
        rounds++;
        // Multi-piece controllers can sum -1 from each completed ring and omit the shaft entirely.
        // Debit counts take precedence over a misleading net result.
        total += consumed > 0 ? consumed : Math.max(built, 0);
        if (unloaded) return Result.UNLOADED;
        if (consumed > 0) {
            emptyPasses = 0;
            return continuous ? Result.MORE : Result.BATCH;
        }
        if (built > 0 && ++emptyPasses > 3) return Result.BLOCKED;
        if (sliced && continuous) return Result.MORE;
        if (built > 0) return continuous ? Result.MORE : Result.BATCH;
        if (walked) return stopped ? Result.BLOCKED : Result.DONE;
        if (built == -1) return Result.DONE;
        if (built < 0) return Result.UNSUPPORTED;
        return Result.BLOCKED;
    }
}
