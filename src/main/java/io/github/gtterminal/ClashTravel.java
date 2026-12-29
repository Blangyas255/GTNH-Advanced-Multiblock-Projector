package io.github.gtterminal;

import java.lang.reflect.Method;
import java.util.WeakHashMap;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.living.EnderTeleportEvent;

/**
 * A jump to a reported obstruction, scoped to a live server-side review.
 * The client may select an entry, never a destination. No commands or chunks loaded.
 */
final class ClashTravel {

    private ClashTravel() {}

    static final int OK = 1, BLOCKED = 2, STALE = 3, UNSAFE = 4, WAIT = 5;
    private static final WeakHashMap<EntityPlayerMP, Long> next = new WeakHashMap<>();

    private static final class Claims {

        private static final Method check;
        private static final boolean unknown;
        static {
            Method m = null;
            boolean bad = false;
            try {
                m = Class.forName("serverutils.data.ClaimedChunks")
                    .getMethod("blockBlockEditing", EntityPlayer.class, int.class, int.class, int.class, int.class);
            } catch (ClassNotFoundException absent) {
                bad = cpw.mods.fml.common.Loader.isModLoaded("serverutilities");
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
                bad = true;
            }
            check = m;
            unknown = bad;
        }
    }

    private static boolean allowed(EntityPlayerMP p, int x, int y, int z) throws ReflectiveOperationException {
        World w = p.worldObj;
        return !Claims.unknown && w.blockExists(x, y, z)
            && w.canMineBlock(p, x, y, z)
            && p.canPlayerEdit(x, y, z, 1, p.getHeldItem())
            && (Claims.check == null
                || Boolean.FALSE.equals(Claims.check.invoke(null, p, x, y, z, w.getBlockMetadata(x, y, z))));
    }

    private static boolean canStand(EntityPlayerMP p, int x, int y, int z) throws ReflectiveOperationException {
        World w = p.worldObj;
        if (y <= 0 || y + 1 >= w.getHeight()
            || !w.blockExists(x - 2, y, z - 2)
            || !w.blockExists(x - 2, y, z + 2)
            || !w.blockExists(x + 2, y, z - 2)
            || !w.blockExists(x + 2, y, z + 2)
            || w.getBlock(x, y, z) != Blocks.air
            || w.getBlock(x, y + 1, z) != Blocks.air) return false;
        Block floor = w.getBlock(x, y - 1, z);
        if (floor == Blocks.air || floor == Blocks.cactus
            || floor == Blocks.fire
            || floor == Blocks.portal
            || floor == Blocks.end_portal
            || floor == Blocks.web
            || floor == Blocks.soul_sand
            || floor.getMaterial()
                .isLiquid()
            || !floor.getMaterial()
                .blocksMovement()
            || w.getTileEntity(x, y - 1, z) != null
            || !World.doesBlockHaveSolidTopSurface(w, x, y - 1, z)) return false;
        AxisAlignedBB top = floor.getCollisionBoundingBoxFromPool(w, x, y - 1, z);
        if (top == null || top.maxY != y
            || top.minX > x + .15
            || top.maxX < x + .85
            || top.minZ > z + .15
            || top.maxZ < z + .85) return false;
        double half = Math.max(.33, p.width * .5 + .02);
        if (half >= .5 || p.height > 2) return false;
        AxisAlignedBB body = AxisAlignedBB.getBoundingBox(
            x + .5 - half,
            y,
            z + .5 - half,
            x + .5 + half,
            y + Math.max(1.85, p.height),
            z + .5 + half);
        return w.getCollidingBoundingBoxes(p, body)
            .isEmpty() && !w.isAnyLiquid(body)
            && w.getEntitiesWithinAABBExcludingEntity(p, body)
                .isEmpty()
            && allowed(p, x, y - 1, z)
            && allowed(p, x, y, z)
            && allowed(p, x, y + 1, z);
    }

    private static boolean same(World w, int[] v, int i) {
        return w.blockExists(v[i], v[i + 1], v[i + 2])
            && Block.getIdFromBlock(w.getBlock(v[i], v[i + 1], v[i + 2])) == v[i + 3]
            && w.getBlockMetadata(v[i], v[i + 1], v[i + 2]) == v[i + 4];
    }

    static int visit(EntityPlayerMP p, TerminalMenu menu, int[] v, int i) {
        if (p instanceof FakePlayer || p.ridingEntity != null
            || p.riddenByEntity != null
            || p.isPlayerSleeping()
            || p.isDead
            || p.playerNetServerHandler == null
            || p.openContainer != menu
            || menu.prompt == null
            || menu.prompt.order
            || !menu.canInteractWith(p)
            || v[i + 5] == 3) return BLOCKED;
        int tx = v[i], ty = v[i + 1], tz = v[i + 2];
        World w = p.worldObj;
        if (p.getDistanceSq(tx + .5, ty + .5, tz + .5) > 512 * 512 || !same(w, v, i)) return STALE;
        long now = System.nanoTime();
        if (next.containsKey(p) && now < next.get(p)) return WAIT;
        next.put(p, now + 900000000L);
        try {
            if (!allowed(p, tx, ty, tz)) return BLOCKED;
            int fx = 0, fy = 0, fz = 0;
            double score = Double.MAX_VALUE;
            for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                int r2 = dx * dx + dz * dz;
                if (r2 == 0 || r2 > 16) continue;
                for (int dy = -3; dy <= 3; dy++) {
                    int x = tx + dx, y = ty + dy, z = tz + dz;
                    double cost = Math.abs(r2 - 4) + Math.abs(dy + .5) * 3
                        + Math.min(1, p.getDistanceSq(x + .5, y, z + .5) / 50000);
                    if (cost >= score || p.getDistanceSq(x + .5, y, z + .5) < .16 || !canStand(p, x, y, z)) continue;
                    fx = x;
                    fy = y;
                    fz = z;
                    score = cost;
                }
            }
            if (score == Double.MAX_VALUE) return UNSAFE;
            double x = fx + .5, z = fz + .5;
            EnderTeleportEvent event = new EnderTeleportEvent(p, x, fy, z, 0);
            if (MinecraftForge.EVENT_BUS.post(event) || event.targetX != x
                || event.targetY != fy
                || event.targetZ != z
                || event.attackDamage != 0) return BLOCKED;
            if (p.worldObj != w || p.openContainer != menu
                || !menu.canInteractWith(p)
                || p.ridingEntity != null
                || !same(w, v, i)
                || !allowed(p, tx, ty, tz)
                || !canStand(p, fx, fy, fz)) return STALE;
            double dx = tx + .5 - x, dz = tz + .5 - z;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            float pitch = (float) Math
                .toDegrees(Math.atan2(fy + p.getEyeHeight() - ty - .5, Math.sqrt(dx * dx + dz * dz)));
            // Closing releases the paused job. Never resume a force action from the new location.
            p.closeScreen();
            if (p.worldObj != w || !p.isEntityAlive() || p.openContainer != p.inventoryContainer) return STALE;
            p.motionX = p.motionY = p.motionZ = 0;
            p.fallDistance = 0;
            p.playerNetServerHandler.setPlayerLocation(x, fy, z, yaw, pitch);
            return OK;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            return BLOCKED;
        }
    }
}
