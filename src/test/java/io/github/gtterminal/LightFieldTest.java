package io.github.gtterminal;

import java.util.Arrays;
import java.util.Random;

/** Reference relaxation until stable, independent of the column frontier implementation. */
final class LightFieldTest {

    static void run() {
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
            n += 2 * sun.length;
        }
        System.out.println(n + " lighting values match independent relaxation");
    }

    public static void main(String[] args) {
        run();
    }
}
