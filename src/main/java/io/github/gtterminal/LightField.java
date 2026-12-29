package io.github.gtterminal;

import java.util.Arrays;

/**
 * Pure, bounded integer model of the two 1.7 light channels. There is no World/Chunk/
 * Entity reference in this class. Y runs fastest, allowing the direct sky interval
 * of a whole column to be initialized without walking block objects.
 */
final class LightField {

    final int width, depth, height, columns;
    final int[] horizon;
    final byte[] opacity, sky, light;
    private final int[] used = new int[16];
    private final int[][] buckets = new int[16][];
    private final int stride;

    LightField(int w, int d, int h) {
        if (w < 3 || h < 3 || d < 3 || w > 512 || d > 512 || h > 256 || w * d * h > 15000000)
            throw new IllegalArgumentException("Light volume");
        width = w;
        depth = d;
        height = h;
        columns = w * d;
        stride = w * h;
        horizon = new int[columns];
        opacity = new byte[columns * h];
        sky = new byte[opacity.length];
        light = new byte[opacity.length];
    }

    int at(int x, int y, int z) {
        return (z * width + x) * height + y;
    }

    // Keep values on the outside faces fixed to the unmodified world.
    void solve(boolean sunlight) {
        if (sunlight) {
            for (int z = 1; z + 1 < depth; z++) for (int x = 1; x + 1 < width; x++) {
                int c = z * width + x, start = c * height;
                int low = Math.max(1, horizon[c]);
                if (low >= height - 1) continue;
                Arrays.fill(sky, start + low, start + height - 1, (byte) 15);
                // A sky column is a contiguous light source. Only a potential side
                // exposure or its bottom voxel needs to enter the propagation queues.
                int high = Math
                    .max(Math.max(horizon[c - 1], horizon[c + 1]), Math.max(horizon[c - width], horizon[c + width]));
                high = Math.min(height - 1, Math.max(low + 1, high));
                for (int y = low; y < high; y++) push(15, start + y);
            }
            boundaries(sky);
            spread(sky);
        }
        boundaries(light);
        for (int z = 1; z + 1 < depth; z++) for (int x = 1; x + 1 < width; x++) {
            int start = (z * width + x) * height;
            for (int p = start + 1, end = start + height - 1; p < end; p++) if (light[p] > 1) push(light[p], p);
        }
        spread(light);
    }

    private void boundaries(byte[] values) {
        for (int z = 0; z < depth; z++) for (int x = 0; x < width; x++) {
            int start = (z * width + x) * height;
            if (x == 0 || x == width - 1 || z == 0 || z == depth - 1) {
                if ((x == 0 || x == width - 1) && (z == 0 || z == depth - 1)) continue;
                int offset = x == 0 ? height : x == width - 1 ? -height : z == 0 ? stride : -stride;
                for (int p = start + 1, end = start + height - 1; p < end; p++)
                    if (values[p] > 1) update(values, p + offset, values[p]);
            } else {
                update(values, start + 1, values[start]);
                update(values, start + height - 2, values[start + height - 1]);
            }
        }
    }

    private void push(int level, int pos) {
        int n = used[level]++;
        int[] items = buckets[level];
        if (items == null) items = buckets[level] = new int[256];
        if (n == items.length) items = buckets[level] = Arrays.copyOf(items, n * 2);
        items[n] = pos;
    }

    private void spread(byte[] values) {
        for (int level = 15; level > 1; level--) {
            int[] queue = buckets[level];
            for (int index = 0; index < used[level]; index++) {
                int p = queue[index];
                if (values[p] != level) continue;
                int col = p / height, y = p - col * height;
                int z = col / width, x = col - z * width;
                if (x > 1) update(values, p - height, level);
                if (x < width - 2) update(values, p + height, level);
                if (z > 1) update(values, p - stride, level);
                if (z < depth - 2) update(values, p + stride, level);
                if (y > 1) update(values, p - 1, level);
                if (y < height - 2) update(values, p + 1, level);
            }
            used[level] = 0;
        }
    }

    private void update(byte[] values, int p, int level) {
        if (values[p] >= level - 1) return;
        int next = level - Math.max(1, (int) opacity[p]);
        if (next <= values[p]) return;
        values[p] = (byte) next;
        if (next > 1) push(next, p);
    }
}
