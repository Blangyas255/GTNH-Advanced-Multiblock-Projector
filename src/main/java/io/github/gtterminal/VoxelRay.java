package io.github.gtterminal;

/**
 * Inverse of the orthographic preview, followed by an exact grid traversal.
 * Screen Y is down, Minecraft Y is up. The near plane has positive eye-space Z.
 */
final class VoxelRay {

    private final int[] size = new int[3], cell = new int[3], step = new int[3];
    private final double[] origin = new double[3], dir = new double[3], edge = new double[3], delta = new double[3];
    private double exit;
    private int remaining;

    int x() {
        return cell[0];
    }

    int y() {
        return cell[1];
    }

    int z() {
        return cell[2];
    }

    VoxelRay(int sx, int sy, int sz, double yaw, double pitch, double screenX, double screenY) {
        size[0] = sx;
        size[1] = sy;
        size[2] = sz;
        double cy = Math.cos(Math.toRadians(yaw)), ay = Math.sin(Math.toRadians(yaw));
        double cp = Math.cos(Math.toRadians(pitch)), ap = Math.sin(Math.toRadians(pitch));
        origin[0] = sx * .5 + screenX * cy - screenY * ap * ay;
        origin[1] = sy * .5 - screenY * cp;
        origin[2] = sz * .5 + screenX * ay + screenY * ap * cy;
        dir[0] = ay * cp;
        dir[1] = -ap;
        dir[2] = -cy * cp;
        double enter = -Double.MAX_VALUE;
        exit = Double.MAX_VALUE;
        for (int i = 0; i < 3; i++) {
            if (size[i] <= 0 || size[i] > 65536) return;
            if (Math.abs(dir[i]) < 1e-10) {
                if (origin[i] < 0 || origin[i] >= size[i]) return;
                dir[i] = 0;
                delta[i] = edge[i] = Double.POSITIVE_INFINITY;
                continue;
            }
            step[i] = dir[i] > 0 ? 1 : -1;
            double a = -origin[i] / dir[i], b = (size[i] - origin[i]) / dir[i];
            enter = Math.max(enter, Math.min(a, b));
            exit = Math.min(exit, Math.max(a, b));
            delta[i] = 1 / Math.abs(dir[i]);
        }
        if (!(exit > enter)) return;
        for (int i = 0; i < 3; i++) {
            cell[i] = Math.max(0, Math.min(size[i] - 1, (int) Math.floor(origin[i] + (enter + 1e-7) * dir[i])));
            if (dir[i] != 0) edge[i] = (cell[i] + (step[i] > 0 ? 1 : 0) - origin[i]) / dir[i];
        }
        remaining = sx + sy + sz;
    }

    boolean valid() {
        return remaining > 0;
    }

    void next() {
        double next = Math.min(edge[0], Math.min(edge[1], edge[2]));
        if (next + 1e-9 >= exit) {
            remaining = 0;
            return;
        }
        remaining--;
        for (int i = 0; i < 3; i++) if (edge[i] <= next + 1e-9) {
            cell[i] += step[i];
            edge[i] += delta[i];
            if (cell[i] < 0 || cell[i] >= size[i]) remaining = 0;
        }
    }
}
