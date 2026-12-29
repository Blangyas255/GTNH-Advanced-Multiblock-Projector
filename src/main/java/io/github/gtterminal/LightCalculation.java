package io.github.gtterminal;

import java.util.concurrent.Callable;

/** Worker input. Only numbers and arrays, captured on the owning server thread. */
final class LightCalculation implements Callable<LightCalculation> {

    final int w, d, h, nx, nz, ny;
    final int[] height, changes;
    final byte[] occupancy;
    final byte[][] beforeSun, beforeLamp, afterSun, afterLamp;
    int[] newHeight;
    int edits, changedSections, unexpected, unexpectedSky;
    int sample = -1, expected, observed;

    private void mismatch(int cell, int old, int actual, boolean sky) {
        unexpected++;
        if (sky) unexpectedSky++;
        if (sample == -1) {
            sample = cell;
            expected = old;
            observed = actual;
        }
    }

    boolean removal;
    long elapsed;

    LightCalculation(int width, int depth, int heightCount, int n) {
        w = width;
        d = depth;
        h = heightCount;
        nx = w >> 4;
        nz = d >> 4;
        ny = h >> 4;
        height = new int[w * d];
        occupancy = new byte[w * d * h];
        int sections = nx * nz * ny;
        beforeSun = new byte[sections][];
        beforeLamp = new byte[sections][];
        afterSun = new byte[sections][];
        afterLamp = new byte[sections][];
        changes = new int[n];
    }

    int section(int x, int y, int z) {
        return ((z >> 4) * nx + (x >> 4)) * ny + (y >> 4);
    }

    int cell(int x, int y, int z) {
        return (x + z * w) * h + y;
    }

    static int get(byte[] data, int i) {
        return data == null ? 0 : (data[i >>> 1] >>> ((i & 1) << 2)) & 15;
    }

    static void set(byte[] data, int i, int value) {
        int shift = (i & 1) << 2;
        data[i >>> 1] = (byte) (data[i >>> 1] & ~(15 << shift) | value << shift);
    }

    static void merge(byte[] before, byte[] after, byte[] live) {
        for (int a = 0; a < after.length; a++) {
            int diff = before[a] ^ after[a];
            if (diff == 0) continue;
            int mask = ((diff & 15) == 0 ? 0 : 15) | ((diff & 240) == 0 ? 0 : 240);
            live[a] = (byte) ((live[a] & ~mask) | (after[a] & mask));
        }
    }

    private static int voxel(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }

    int observedSky(int x, int y, int z) {
        byte[] raw = beforeSun[section(x, y, z)];
        return raw == null ? (height[z * w + x] <= y ? 15 : 0) : get(raw, voxel(x, y, z));
    }

    int observedBlock(int x, int y, int z) {
        return get(beforeLamp[section(x, y, z)], voxel(x, y, z));
    }

    private LightField solve(boolean after) {
        LightField f = new LightField(w, d, h);
        int[] top = after ? newHeight : height;
        System.arraycopy(top, 0, f.horizon, 0, top.length);
        for (int i = 0; i < occupancy.length; i++) {
            int info = occupancy[i] & 255;
            if (info != 0) {
                f.opacity[i] = (byte) (info >>> 4);
                f.light[i] = (byte) (info & 15);
            }
        }
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            boolean edge = x == 0 || z == 0 || x == w - 1 || z == d - 1;
            for (int y = 0; y < h; y += edge ? 1 : h - 1) {
                int p = cell(x, y, z);
                f.sky[p] = (byte) observedSky(x, y, z);
                f.light[p] = (byte) observedBlock(x, y, z);
            }
        }
        f.solve(true);
        return f;
    }

    @Override
    public LightCalculation call() {
        long began = System.nanoTime();
        LightField prior = solve(false);
        newHeight = height.clone();
        for (int code : changes) {
            int cell = code >>> 8, col = cell / h;
            occupancy[cell] = (byte) code;
            if ((code & 240) != 0) newHeight[col] = Math.max(newHeight[col], cell % h + 1);
        }
        if (removal) {
            // A removed top block can expose a whole interval of sky. Re-evaluate each touched
            // column once after all the removals have been applied to the private light field.
            for (int code : changes) {
                int n = code >>> 8, c = n / h;
                if (n % h + 1 != newHeight[c]) continue;
                int y = newHeight[c];
                while (y > 0 && (occupancy[c * h + y - 1] & 240) == 0) y--;
                if (y == 0) throw new IllegalArgumentException("Removal exposes a column beyond the snapshot");
                newHeight[c] = y;
            }
        }
        LightField result = solve(true);
        // Only touch channels where inserting the new geometry changes the fixed point.
        // Unrelated, even already-stale, light data is left exactly as we found it.
        boolean[] touched = new boolean[afterSun.length];
        for (int c = 0; c < height.length; c++) {
            int x = c % w, z = c / w;
            for (int y = 0, at = c * h; y < h; y++, at++) {
                boolean sky = prior.sky[at] != result.sky[at], glow = prior.light[at] != result.light[at];
                if (!sky && !glow) continue;
                int section = section(x, y, z);
                if (!touched[section]) {
                    touched[section] = true;
                    changedSections++;
                    if (beforeSun[section] == null) {
                        byte[] map = afterSun[section] = new byte[2048];
                        for (int a = 0; a < 16; a++) for (int b = 0; b < 16; b++) {
                            int first = height[((z & ~15) + b) * w + (x & ~15) + a] - (y & ~15);
                            for (int k = Math.max(first, 0); k < 16; k++) set(map, k << 8 | b << 4 | a, 15);
                        }
                    } else afterSun[section] = beforeSun[section].clone();
                    afterLamp[section] = beforeLamp[section] == null ? new byte[2048] : beforeLamp[section].clone();
                }
                edits++;
                if (sky) {
                    if (observedSky(x, y, z) != prior.sky[at]) mismatch(at, prior.sky[at], observedSky(x, y, z), true);
                    set(afterSun[section], voxel(x, y, z), result.sky[at]);
                }
                if (glow) {
                    if (observedBlock(x, y, z) != prior.light[at])
                        mismatch(at, prior.light[at], observedBlock(x, y, z), false);
                    set(afterLamp[section], voxel(x, y, z), result.light[at]);
                }
            }
        }
        elapsed = System.nanoTime() - began;
        return this;
    }
}
