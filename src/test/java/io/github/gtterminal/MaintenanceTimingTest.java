package io.github.gtterminal;

import java.lang.reflect.Constructor;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;

import io.github.gtterminal.MaintenanceTiming.Phase;

final class MaintenanceTimingTest {

    static void run() {
        protectedAreas();
        placementOrder();
        positions();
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
        for (int total : new int[] { 1, 1536, 1537, 8192, 19847, 60001, 175770, 262144 }) {
            int last = 0;
            for (int cut : MaintenanceTiming.removalEnds(total)) {
                TerminalTest.check(cut > last && cut <= total && cut - last <= 12288);
                last = cut;
            }
            TerminalTest.check(last == total);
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

    private static void positions() {
        UltimateWork.Positions seen = new UltimateWork.Positions();
        TerminalTest.check(seen.add(0, 0, 0) && seen.add(0, 256, 0) && seen.add(0, 4095, 0));
        TerminalTest.check(!seen.add(0, 256, 0));
        seen = new UltimateWork.Positions();
        int[] offsets = { -30000000, -8192, -4, 0, 4, 8192, 29999996 };
        for (int pass = 0; pass < 2; pass++) {
            for (int x : offsets) for (int z : offsets) for (int y = 0; y < 256; y += 7) {
                int a = x + (y & 3), b = z + ((y >> 2) & 3);
                TerminalTest.check(seen.add(a, y, b) == (pass == 0));
            }
        }
        seen = new UltimateWork.Positions();
        Set<Integer> expected = new HashSet<>();
        Random random = new Random(996);
        for (int n = 0; n < 80000; n++) {
            int x = random.nextInt(48) - 24, y = random.nextInt(256), z = random.nextInt(48) - 24;
            TerminalTest.check(seen.add(x, y, z) == expected.add((x * 48 + z) * 256 + y));
        }
        for (int x = -4; x < 0; x++) for (int y = 252; y < 256; y++) for (int z = -4; z < 0; z++) {
            TerminalTest.check(seen.add(x, y, z) == expected.add((x * 48 + z) * 256 + y));
            TerminalTest.check(!seen.add(x, y, z));
        }
    }

    private static void placementOrder() {
        BatchPlacement batch;
        try {
            // Exercise the group index in isolation, without instantiating a world or posting events.
            Constructor<BatchPlacement> constructor = BatchPlacement.class.getDeclaredConstructor(EntityPlayerMP.class);
            constructor.setAccessible(true);
            batch = constructor.newInstance((Object) null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < 2048; i++) {
            batch.add((i / 16 - 64) * 16, 5, -1, i % 16, pass * 2048 + i, null);
        }
        TerminalTest.check(batch.groups.size() == 2048);
        for (int i = 0; i < 2048; i++) {
            BatchPlacement.Group g = batch.groups.get(i);
            TerminalTest.check(g.count == 2 && g.indices[0] == i && g.indices[1] == i + 2048);
        }
        for (int i = 0; i < 1023; i++) batch.add(-1024, 5, -1, 0, 4096 + i, null);
        TerminalTest.check(batch.groups.size() == 2050 && batch.groups.get(0).count == 512);
        BatchPlacement.Group full = batch.groups.get(2048), tail = batch.groups.get(2049);
        TerminalTest.check(full.count == 512 && full.indices[0] == 4606 && full.indices[511] == 5117);
        TerminalTest.check(tail.count == 1 && tail.indices[0] == 5118);
    }

    private static void protectedAreas() {
        UltimateWork.ProtectedAreas areas = new UltimateWork.ProtectedAreas();
        areas.add(new double[] { -16.5, 64, 15.5, 0.5 });
        TerminalTest.check(areas.contains(-17, 64, 16) && areas.contains(-16, 64, 15));
        TerminalTest.check(!areas.contains(-16, 65, 15) && !areas.contains(240, 64, 15));
        TerminalTest.check(areas.contains(-16, 64, 15));
        areas.add(new double[] { -16, 65, 15, 0 });
        TerminalTest.check(areas.contains(-16, 65, 15));
        areas.clear();
        TerminalTest.check(!areas.contains(-16, 64, 15));
        Random r = new Random(12345);
        double[][] boxes = new double[150][];
        for (int i = 0; i < boxes.length; i++) {
            boxes[i] = new double[] { r.nextInt(800) - 400.5, r.nextInt(256), r.nextInt(800) - 400,
                r.nextInt(48) + .5 };
            areas.add(boxes[i]);
        }
        for (int i = 0; i < 20000; i++) {
            int x = r.nextInt(1024) - 512, y = r.nextInt(256), z = r.nextInt(1024) - 512;
            boolean expected = false;
            for (double[] b : boxes) {
                if (Math.abs(x - b[0]) <= b[3] && Math.abs(y - b[1]) <= b[3] && Math.abs(z - b[2]) <= b[3])
                    expected = true;
            }
            TerminalTest.check(areas.contains(x, y, z) == expected);
        }
    }
}
