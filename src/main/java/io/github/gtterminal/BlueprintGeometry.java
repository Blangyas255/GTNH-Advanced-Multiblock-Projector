package io.github.gtterminal;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

/**
 * Exact signed permutations shared by the controller plan, HUD and frustum.
 * A cell's centre, not its lower corner, is the pivot. No world coordinates are
 * accepted from the client as a placement request.
 */
final class BlueprintGeometry {

    static final double RANGE = 4.0;
    static final BlueprintGeometry ID = new BlueprintGeometry(1, 0, 0, 0, 1, 0, 0, 0, 1);
    final int xx, xy, xz, yx, yy, yz, zx, zy, zz, dx, dy, dz, det;

    private BlueprintGeometry(int a, int b, int c, int d, int e, int f, int g, int h, int i) {
        xx = a;
        xy = b;
        xz = c;
        yx = d;
        yy = e;
        yz = f;
        zx = g;
        zy = h;
        zz = i;
        dx = (1 - a - b - c) / 2;
        dy = (1 - d - e - f) / 2;
        dz = (1 - g - h - i) / 2;
        det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (Math.abs(det) != 1) throw new IllegalArgumentException("Invalid axes");
    }

    static BlueprintGeometry between(ExtendedFacing from, ExtendedFacing to) {
        if (from == to) return ID;
        int[] abc = new int[3];
        int[][] m = new int[3][3];
        for (int i = 0; i < 3; i++) {
            int[] axis = new int[3];
            axis[i] = 1;
            from.getOffsetABC(axis, abc);
            to.getWorldOffset(abc, m[i]);
        }
        return new BlueprintGeometry(m[0][0], m[1][0], m[2][0], m[0][1], m[1][1], m[2][1], m[0][2], m[1][2], m[2][2]);
    }

    int x(int a, int b, int c) {
        return xx * a + xy * b + xz * c;
    }

    int y(int a, int b, int c) {
        return yx * a + yy * b + yz * c;
    }

    int z(int a, int b, int c) {
        return zx * a + zy * b + zz * c;
    }

    // Column-major order for OpenGL. Translation compensates for the cell centre.
    void put(java.nio.FloatBuffer out) {
        out.clear();
        out.put(xx)
            .put(yx)
            .put(zx)
            .put(0)
            .put(xy)
            .put(yy)
            .put(zy)
            .put(0)
            .put(xz)
            .put(yz)
            .put(zz)
            .put(0)
            .put(dx)
            .put(dy)
            .put(dz)
            .put(1);
        out.flip();
    }

    private static ForgeDirection quarter(ForgeDirection d, int axis) {
        int x = d.offsetX, y = d.offsetY, z = d.offsetZ;
        int a = axis == 0 ? x : axis == 1 ? -z : -y, b = axis == 0 ? -z : axis == 1 ? y : x,
            c = axis == 0 ? y : axis == 1 ? x : z;
        for (ForgeDirection f : ForgeDirection.VALID_DIRECTIONS)
            if (f.offsetX == a && f.offsetY == b && f.offsetZ == c) return f;
        throw new IllegalArgumentException("Invalid axis");
    }

    static ExtendedFacing turn(ExtendedFacing from, int axis, int turns) {
        if (axis < 0 || axis > 2) return null;
        ForgeDirection forward = from.getRelativeForwardInWorld(), up = from.getRelativeUpInWorld();
        for (int k = 0; k < (turns & 3); k++) {
            forward = quarter(forward, axis);
            up = quarter(up, axis);
        }
        for (ExtendedFacing f : ExtendedFacing.VALUES)
            if (f.getFlip() == from.getFlip() && f.getRelativeForwardInWorld() == forward
                && f.getRelativeUpInWorld() == up) return f;
        return null;
    }

    static Blueprint.Node[] rotated(Blueprint.Node[] original, int turns) {
        if (turns < 0 || turns > 3 || original.length == 0) return null;
        if (turns == 0) return original;
        Blueprint.Node[] result = new Blueprint.Node[original.length];
        for (int i = 0; i < result.length; i++) {
            Blueprint.Node n = original[i];
            ExtendedFacing f = turn(n.facing, 1, turns);
            if (f == null || !n.spec.allowed(f)) return null;
            Blueprint.Node r = new Blueprint.Node(n.spec, f);
            r.inherit(n);
            r.x = n.x;
            r.y = n.y;
            r.z = n.z;
            for (int k = 0; k < turns; k++) {
                int x = r.x;
                r.x = -r.z;
                r.z = x;
            }
            result[i] = r;
        }
        return result;
    }

    static int next(Blueprint.Node[] nodes, int current, int direction) {
        for (int k = 1; k <= 3; k++) {
            int test = (current + k * direction) & 3;
            if (rotated(nodes, test) != null) return test;
        }
        return current;
    }

    static int[] ray(double x, double y, double z, double a, double b, double c) {
        return new int[] { (int) Math.floor(x + RANGE * a), (int) Math.floor(y + RANGE * b),
            (int) Math.floor(z + RANGE * c) };
    }

    static int[] aim(EntityPlayer p) {
        Vec3 look = p.getLook(1f);
        // Forge 1.7 uses eye coordinates on the local client and feet on the server.
        double y = p.worldObj.isRemote ? p.getPosition(1f).yCoord : p.posY + p.getEyeHeight();
        return ray(p.posX, y, p.posZ, look.xCoord, look.yCoord, look.zCoord);
    }

    private BlueprintGeometry() {
        throw new AssertionError();
    }
}
