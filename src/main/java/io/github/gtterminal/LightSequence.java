package io.github.gtterminal;

import java.util.concurrent.Callable;

// Build a chain of local optical snapshots on the lighting worker. Only immutable
// indices and numeric data cross the thread boundary. One chunk of padding covers
// the full horizontal reach of a Minecraft light source, including skylight.
final class LightSequence implements Callable<LightCalculation> {

    final LightCalculation source;
    final int[] order, ends;
    final LightCalculation[] frames;
    private final boolean[] edited;

    LightSequence(LightCalculation source, int[] order, int[] ends) {
        this.source = source;
        this.order = order;
        this.ends = ends;
        frames = new LightCalculation[ends.length];
        edited = new boolean[source.beforeSun.length];
    }

    public LightCalculation call() {
        long start = System.nanoTime(), volume = 0;
        int first = 0;
        for (int i = 0; i < ends.length; i++) {
            int end = ends[i];
            int minX = source.w, minZ = source.d, maxX = 0, maxZ = 0;
            for (int k = first; k < end; k++) {
                int col = (source.changes[order[k]] >>> 8) / source.h;
                int x = col % source.w, z = col / source.w;
                minX = Math.min(minX, x);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x);
                maxZ = Math.max(maxZ, z);
            }
            int x0 = (minX & ~15) - 16, z0 = (minZ & ~15) - 16;
            int width = (maxX | 15) + 17 - x0, depth = (maxZ | 15) + 17 - z0;
            volume += (long) width * depth * source.h;
            if (x0 < 0 || z0 < 0 || x0 + width > source.w || z0 + depth > source.d || volume > 96000000L)
                throw new IllegalArgumentException("Lighting region budget");
            LightCalculation f = new LightCalculation(width, depth, source.h, end - first);
            frames[i] = f;
            f.removal = source.removal;
            f.offsetX = x0;
            f.offsetZ = z0;
            f.priorEdits = new byte[f.beforeSun.length][];
            for (int z = 0; z < depth; z++) {
                int col = (z0 + z) * source.w + x0;
                System.arraycopy(source.height, col, f.height, z * width, width);
                System.arraycopy(source.occupancy, col * f.h, f.occupancy, z * width * f.h, width * f.h);
            }
            for (int z = 0; z < depth; z += 16) for (int x = 0; x < width; x += 16) for (int y = 0; y < f.h; y += 16) {
                int a = source.section(x + x0, y, z + z0), b = f.section(x, y, z);
                f.beforeSun[b] = source.beforeSun[a];
                f.beforeLamp[b] = source.beforeLamp[a];
                if (edited[a]) {
                    byte[] expected = f.priorEdits[b] = new byte[4096];
                    for (int j = 0; j < 256; j++) {
                        int pos = f.cell(x + (j & 15), y, z + (j >> 4));
                        for (int ly = 0; ly < 16; ly++) expected[j + (ly << 8)] = f.occupancy[pos + ly];
                    }
                }
            }
            for (int k = first; k < end; k++) {
                int code = source.changes[order[k]], at = code >>> 8, col = at / source.h;
                int x = col % source.w, z = col / source.w, y = at % source.h;
                f.changes[k - first] = (f.cell(x - x0, y, z - z0) << 8) | (code & 255);
                edited[source.section(x, y, z)] = true;
                source.occupancy[at] = (byte) code;
            }
            f.call();
            for (int z = 0; z < depth; z++) {
                System.arraycopy(f.newHeight, z * width, source.height, (z + z0) * source.w + x0, width);
            }
            for (int z = 0; z < depth; z += 16) for (int x = 0; x < width; x += 16) for (int y = 0; y < f.h; y += 16) {
                int a = source.section(x + x0, y, z + z0), b = f.section(x, y, z);
                if (f.afterSun[b] != null) {
                    source.beforeSun[a] = f.afterSun[b];
                    source.beforeLamp[a] = f.afterLamp[b];
                }
            }
            source.changedSections += f.changedSections;
            source.edits += f.edits;
            first = end;
        }
        source.elapsed = System.nanoTime() - start;
        return source;
    }
}
