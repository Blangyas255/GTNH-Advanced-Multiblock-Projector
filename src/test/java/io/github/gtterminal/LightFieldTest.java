package io.github.gtterminal;

import java.util.Arrays;
import java.util.Random;

/** Reference relaxation until stable, independent of the column frontier implementation. */
final class LightFieldTest {

    private static void sequences() {
        Random random = new Random(201706);
        for (int repetition = 0; repetition < 6; repetition++) {
            int n = 240;
            LightCalculation full = new LightCalculation(96, 80, 32, n), staged = new LightCalculation(96, 80, 32, n);
            int[] order = new int[n];
            // Keep an opaque floor inside the field so the inverse pass can
            // prove every newly exposed column, even at the volume boundary.
            Arrays.fill(full.height, 1);
            Arrays.fill(staged.height, 1);
            for (int col = 0; col < full.height.length; col++)
                full.occupancy[col * full.h] = staged.occupancy[col * full.h] = (byte) 240;
            java.util.Set<Integer> used = new java.util.HashSet<>();
            for (int i = 0; i < n; i++) {
                int at;
                do {
                    at = full
                        .cell(16 + (i / 60) * 16 + random.nextInt(16), 1 + random.nextInt(29), 16 + random.nextInt(48));
                } while (!used.add(at));
                full.changes[i] = staged.changes[i] = (at << 8) | (i % 5 == 0 ? 15 : 240);
                order[i] = i;
            }
            full.call();
            LightSequence sequence = new LightSequence(staged, order, new int[] { 60, 120, 180, 240 });
            sequence.call();
            for (LightCalculation f : sequence.frames)
                if (f.unexpected != 0) throw new AssertionError("Bad intermediate light");
            if (!Arrays.equals(staged.height, full.newHeight)) throw new AssertionError("Height changed across steps");
            for (int x = 0; x < full.w; x++) for (int z = 0; z < full.d; z++) for (int y = 0; y < full.h; y++) {
                int k = full.section(x, y, z), index = (y & 15) * 256 + (z & 15) * 16 + (x & 15);
                int sky = full.afterSun[k] == null ? full.observedSky(x, y, z)
                    : LightCalculation.get(full.afterSun[k], index);
                if (sky != staged.observedSky(x, y, z)
                    || LightCalculation.get(full.afterLamp[k], index) != staged.observedBlock(x, y, z))
                    throw new AssertionError("Light seam " + x + "," + y + "," + z);
            }
            staged.removal = true;
            for (int i = 0; i < n; i++) {
                staged.changes[i] &= ~255;
                order[i] = n - 1 - i;
            }
            LightSequence reverse = new LightSequence(staged, order, new int[] { 60, 120, 180, 240 });
            reverse.call();
            for (LightCalculation f : reverse.frames)
                if (f.unexpected != 0) throw new AssertionError("Removal snapshot");
            for (int x = 0; x < full.w; x++) for (int z = 0; z < full.d; z++) {
                if (staged.height[z * full.w + x] != 1) throw new AssertionError("Removal height");
                for (int y = 0; y < full.h; y++)
                    if (staged.observedSky(x, y, z) != (y == 0 ? 0 : 15) || staged.observedBlock(x, y, z) != 0)
                        throw new AssertionError("Removal light");
            }
        }
    }

    static void run() {
        sequences();
        Random r = new Random(771232);
        int n = 0;
        for (int test = 0; test < 180; test++) {
            int w = 3 + r.nextInt(22), d = 3 + r.nextInt(22), h = 3 + r.nextInt(23);
            LightField f = new LightField(w, d, h);
            boolean sky = test % 5 != 0;
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
                int col = z * w + x;
                f.horizon[col] = r.nextInt(h + 1);
                for (int y = 0; y < h; y++) {
                    int p = f.at(x, y, z);
                    if (r.nextInt(5) == 0) f.opacity[p] = (byte) (1 + r.nextInt(15));
                    if (r.nextInt(17) == 0) f.light[p] = (byte) r.nextInt(16);
                    if (sky && (x == 0 || z == 0 || x == w - 1 || z == d - 1 || y == 0 || y == h - 1))
                        f.sky[p] = (byte) r.nextInt(16);
                }
            }
            byte[] sun = f.sky.clone(), lamps = f.light.clone();
            if (sky) for (int z = 1; z < d - 1; z++) for (int x = 1; x < w - 1; x++)
                for (int y = Math.max(1, f.horizon[z * w + x]); y < h - 1; y++) sun[f.at(x, y, z)] = 15;
            for (byte[] ch : new byte[][] { sun, lamps }) {
                for (int pass = 0; pass < 16; pass++) {
                    boolean changed = false;
                    for (int z = 1; z < d - 1; z++) for (int x = 1; x < w - 1; x++) for (int y = 1; y < h - 1; y++) {
                        int p = f.at(x, y, z);
                        int next = Math.max(
                            Math.max(ch[p - 1], ch[p + 1]),
                            Math.max(Math.max(ch[p - h], ch[p + h]), Math.max(ch[p - h * w], ch[p + h * w])))
                            - Math.max(1, (int) f.opacity[p]);
                        if (next > ch[p]) {
                            changed = true;
                            ch[p] = (byte) next;
                        }
                    }
                    if (!changed) break;
                }
            }
            f.solve(sky);
            if (!Arrays.equals(sun, f.sky) || !Arrays.equals(lamps, f.light))
                throw new AssertionError("Light field mismatch for input " + test);
            LightField next = new LightField(f);
            Arrays.fill(next.opacity, (byte) 0);
            Arrays.fill(next.horizon, h);
            boolean internal = test % 2 == 0;
            int sourceX = internal ? 1 : 0;
            next.light[next.at(sourceX, 1, 1)] = 15;
            next.solve(true, internal);
            if (!Arrays.equals(sun, f.sky) || !Arrays.equals(lamps, f.light))
                throw new AssertionError("Reused workspace changed the first light solution");
            for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) for (int y = 0; y < h; y++) {
                int p = next.at(x, y, z);
                boolean rim = x == 0 || x == w - 1 || y == 0 || y == h - 1 || z == 0 || z == d - 1;
                int expected = rim ? 0 : Math.max(0, 17 + sourceX - x - y - z);
                if (x == sourceX && y == 1 && z == 1) expected = 15;
                if (next.sky[p] != 0 || next.light[p] != expected) throw new AssertionError("Stale light or boundary");
            }
            n += 2 * sun.length;
        }
        System.out.println(n + " lighting values match independent relaxation");
    }

    public static void main(String[] args) {
        run();
    }
}
