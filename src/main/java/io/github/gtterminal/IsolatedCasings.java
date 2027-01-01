package io.github.gtterminal;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

// Fast completion only for an isolated, fully built controller. An air shell
// blocks GT traversal. All possible receivers inside must be reachable
// from the original seeds. If either proof fails the native queue gets every seed.
final class IsolatedCasings {

    private IsolatedCasings() {}

    static final class Bounds {

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        void include(int x, int y, int z) {
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
        }
    }

    private static boolean fallback(String reason) {
        java.util.logging.Logger.getLogger("gtterminal")
            .info("Native GT casing walk: " + reason);
        return false;
    }

    static boolean notifyVerified(World w, TileEntity host, int[] seeds, int count, Bounds footprint)
        throws ReflectiveOperationException {
        if (w.getClass() != WorldServer.class || count < 1) return false;
        // Include all visited positions, including glass and shell material which
        // never emitted a GT update. A nonempty outside surface requires fallback.
        footprint.include(host.xCoord, host.yCoord, host.zCoord);
        int x0 = footprint.minX - 2, y0 = footprint.minY - 2, z0 = footprint.minZ - 2;
        int x1 = footprint.maxX + 2, y1 = footprint.maxY + 2, z1 = footprint.maxZ + 2;
        int width = x1 - x0 + 1, depth = z1 - z0 + 1, plane = width * depth;
        if (y0 < 0 || y1 > 255 || width > 256 || depth > 256) return false;
        Class<?> receiver = Class.forName("gregtech.api.interfaces.tileentity.IMachineBlockUpdateable");
        Class<?> pipe = Class.forName("gregtech.api.metatileentity.BaseMetaPipeEntity");
        Class<?> hatch = Class.forName("gregtech.api.metatileentity.implementations.MTEHatch");
        List<TileEntity> targets = new ArrayList<>();
        for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
            if (!w.blockExists(cx << 4, y0, cz << 4)) return false;
            Chunk c = w.getChunkFromChunkCoords(cx, cz);
            if (c == null || c.getClass() != Chunk.class || !c.isChunkLoaded) return false;
            for (Object value : c.chunkTileEntityMap.values()) {
                if (!(value instanceof TileEntity)) return false;
                TileEntity t = (TileEntity) value;
                int x = t.xCoord, y = t.yCoord, z = t.zCoord;
                if (x < x0 || x > x1 || y < y0 || y > y1 || z < z0 || z > z1) continue;
                if (x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1 || pipe.isInstance(t))
                    return fallback("edge device or pipe");
                if (!receiver.isInstance(t)) continue;
                if (t.isInvalid() || w.getTileEntity(x, y, z) != t
                    || !t.getClass()
                        .getName()
                        .equals("gregtech.api.metatileentity.BaseMetaTileEntity"))
                    return false;
                if (t != host && !hatch.isInstance(
                    t.getClass()
                        .getMethod("getMetaTileEntity")
                        .invoke(t)))
                    return false;
                targets.add(t);
            }
            int xa = Math.max(x0, cx << 4), xb = Math.min(x1, (cx << 4) + 15), za = Math.max(z0, cz << 4),
                zb = Math.min(z1, (cz << 4) + 15);
            for (int x = xa; x <= xb; x++) for (int z = za; z <= zb; z++) {
                int delta = x == x0 || x == x1 || z == z0 || z == z1 ? 1 : y1 - y0;
                for (int y = y0; y <= y1; y += delta)
                    if (c.getBlock(x & 15, y, z & 15) != Blocks.air) return fallback("nonempty outer layer");
            }
        }
        if (!targets.contains(host) || targets.size() > 64) return fallback("receiver set");
        BitSet touched = new BitSet(plane * (y1 - y0 + 1));
        for (int i = 0; i < count * 3; i += 3)
            touched.set(seeds[i] - x0 + (seeds[i + 2] - z0) * width + (seeds[i + 1] - y0) * plane);
        // Several hatches may be next to one another. Only propagate through
        // receivers whose own GT contract explicitly allows a recursive walk.
        List<TileEntity> pending = new ArrayList<>(targets);
        java.lang.reflect.Method recurse = receiver.getMethod("isMachineBlockUpdateRecursive");
        while (!pending.isEmpty()) {
            int before = pending.size();
            for (java.util.Iterator<TileEntity> it = pending.iterator(); it.hasNext();) {
                TileEntity t = it.next();
                int at = t.xCoord - x0 + (t.zCoord - z0) * width + (t.yCoord - y0) * plane;
                if (!touched.get(at - 1) && !touched.get(at + 1)
                    && !touched.get(at - width)
                    && !touched.get(at + width)
                    && !touched.get(at - plane)
                    && !touched.get(at + plane)) continue;
                if (Boolean.TRUE.equals(recurse.invoke(t))) touched.set(at);
                it.remove();
            }
            if (pending.size() == before) return fallback("unproven path");
        }
        java.lang.reflect.Method send = receiver.getMethod("onMachineBlockUpdate");
        for (TileEntity t : targets) send.invoke(t);
        return true;
    }
}
