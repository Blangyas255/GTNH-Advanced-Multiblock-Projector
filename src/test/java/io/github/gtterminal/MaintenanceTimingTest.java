package io.github.gtterminal;

import io.github.gtterminal.MaintenanceTiming.Phase;

final class MaintenanceTimingTest {

    static void run() {
        for (Phase before : Phase.values())
            for (Phase after : Phase.values()) for (int r = 0; r <= 1; r++) for (int b = 0; b <= 1; b++) {
                boolean reviewed = r == 1, burst = b == 1;
                boolean ok = MaintenanceTiming.continueNow(before, after, reviewed, burst);
                if (before == Phase.REVIEW || after == Phase.REVIEW
                    || before == after
                    || before == Phase.APPLY
                    || after == Phase.FINISH) TerminalTest.check(!ok);
                if (after == Phase.APPLY) TerminalTest.check(ok == (before == Phase.PLAN && reviewed && burst));
                if (ok) {
                    if (!reviewed) TerminalTest.check(
                        before == Phase.CAPTURE && after == Phase.SCAN || before == Phase.SCAN && after == Phase.PLAN);
                    else TerminalTest.check(
                        burst && (before == Phase.RECHECK && after == Phase.PLAN
                            || before == Phase.PLAN && after == Phase.APPLY));
                }
            }
        for (boolean b : new boolean[] { true, false }) {
            TerminalTest.check(MaintenanceTiming.continueNow(Phase.CAPTURE, Phase.SCAN, false, b));
            TerminalTest.check(MaintenanceTiming.continueNow(Phase.SCAN, Phase.PLAN, false, b));
            TerminalTest.check(MaintenanceTiming.continueNow(Phase.RECHECK, Phase.PLAN, true, b) == b);
        }
        for (int n = -4; n <= 262150; n++) {
            int cap = MaintenanceTiming.positionCapacity(n);
            int count = Math.max(0, Math.min(n, 262144));
            TerminalTest.check(
                cap >= 512 && cap <= 524288
                    && (cap & (cap - 1)) == 0
                    && cap >= 2 * count
                    && (cap == 512 || cap / 2 < 2 * count));
        }
        TerminalTest.check(MaintenanceTiming.positionCapacity(Integer.MAX_VALUE) == 524288);
        TerminalTest.check(MaintenanceTiming.positionCapacity(Integer.MIN_VALUE) == 512);
    }
}
