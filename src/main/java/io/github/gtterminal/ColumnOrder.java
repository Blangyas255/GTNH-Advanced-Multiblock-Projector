package io.github.gtterminal;

/**
 * A stable spatial index over one StructureLib piece. Used only for two audited,
 * fixed shapes. All native visitors, absolute offsets and permissions are preserved.
 * Group nearby sky columns so the light engine and the client update a compact region
 * per tick. No lighting, block callbacks, packet delivery or chunk generation is bypassed.
 */
final class ColumnOrder {

    private static final int SHIFT = 0, ROW = 512;

    // Bit interleaving keeps whole columns and most successive columns in the same chunk.
    private static int spread(int n) {
        n = (n | (n << 8)) & 0x00ff00ff;
        n = (n | (n << 4)) & 0x0f0f0f0f;
        n = (n | (n << 2)) & 0x33333333;
        return (n | (n << 1)) & 0x55555555;
    }

    private final int[] head = new int[ROW * ROW], tail = new int[ROW * ROW], next, coord;
    private final boolean reverse;
    private TerminalWalk.Cursor scan;
    private int group;
    boolean ready, ordinary;

    ColumnOrder(TerminalWalk.Part part, boolean remove) {
        scan = new TerminalWalk.Cursor(part);
        int n = part.elements.length;
        next = new int[n];
        coord = new int[n];
        reverse = remove;
    }

    private boolean append(int index, int a, int b, int c, int x, int z) {
        if (a < -512 || b < -512 || c < -512 || a > 511 || b > 511 || c > 511) return false;
        // Removing a whole narrow column at once forces repeated sky changes at its four
        // borders. Work on 8 by 8 regions on the way out, one vertical column on the way in.
        int shift = reverse ? 3 : SHIFT;
        int i = (x >> shift) - (scan.part.x >> shift) + ROW / 2;
        int j = (z >> shift) - (scan.part.z >> shift) + ROW / 2;
        if (i < 0 || j < 0 || i >= ROW || j >= ROW) return false;
        int g = spread(i) | (spread(j) << 1);
        coord[index] = ((a + 512) << 20) | ((b + 512) << 10) | (c + 512);
        int value = index + 1;
        if (reverse) {
            next[index] = head[g];
            head[g] = value;
        } else {
            if (head[g] == 0) head[g] = value;
            else next[tail[g] - 1] = value;
            tail[g] = value;
        }
        return true;
    }

    boolean plan(TerminalWalk.Cursor out, long deadline) {
        // Navigation is a pure operation over the element array; never probe a block or
        // call an add-on mutator while preparing this index. Yield even on the very first pass.
        int steps = 0;
        while (scan.index < next.length) {
            if ((++steps & 127) == 0 && System.nanoTime() >= deadline) return false;
            if (scan.navigate(scan.part.elements[scan.index])) continue;
            int[] p = scan.position();
            int[] a = scan.abc;
            if (!append(scan.index, a[0], a[1], a[2], p[0], p[2])) {
                ready = ordinary = true;
                scan = null;
                return true;
            }
            scan.advance();
        }
        scan = null;
        ready = true;
        advance(out);
        return true;
    }

    void advance(TerminalWalk.Cursor out) {
        while (group < head.length && head[group] == 0) group++;
        if (group == head.length) {
            out.index = next.length;
            return;
        }
        out.index = head[group] - 1;
        head[group] = next[out.index];
        int v = coord[out.index];
        out.abc[0] = (v >>> 20) - 512;
        out.abc[1] = ((v >>> 10) & 1023) - 512;
        out.abc[2] = (v & 1023) - 512;
    }
}
