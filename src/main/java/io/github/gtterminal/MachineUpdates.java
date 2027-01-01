package io.github.gtterminal;

import java.lang.reflect.Method;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.world.World;

/**
 * GT5 walks the whole connected machine once per tick containing a casing update.
 * Keep the exact seeds of two verified large static structures together. No update
 * manager flags are changed and no cable, tile, neighbour, or unrelated update is
 * intercepted. A partial/cancelled operation also sends every seed back to GT5.
 */
public final class MachineUpdates {

    private static final ThreadLocal<MachineUpdates> ACTIVE = new ThreadLocal<>();
    private static final int CAPACITY = MaintenanceTiming.MAX;
    private static final Logger LOG = Logger.getLogger("gtterminal");
    private final World world;
    private int x, y, z, count;
    private final IsolatedCasings.Bounds footprint = new IsolatedCasings.Bounds();
    private boolean removing, disabled;
    private int[] seeds;
    private Object manager;
    private Method enabled, local, send;

    private MachineUpdates(World world) {
        this.world = world;
    }

    static MachineUpdates forTarget(World world, Object owner) {
        if (world == null || world.isRemote || owner == null || Boolean.getBoolean("gtterminal.disableBatchUpdates"))
            return null;
        String name = owner.getClass()
            .getName();
        if (!"com.science.gtnl.common.machine.multiblock.LapotronChip".equals(name)
            && !"com.science.gtnl.common.machine.multiblock.RealArtificialStar".equals(name)) return null;
        return new MachineUpdates(world);
    }

    // Do this only once the first real callbacks have already queued their updates.
    // The queue and the contents of the set are entirely owned by GT. Reserving space on
    // its live fastutil set saves repeated buffer growth during a six-figure operation.
    static void reserve(World w, int size) {
        if (size < 16384 || size > MaintenanceTiming.MAX
            || w.isRemote
            || Boolean.getBoolean("gtterminal.disableBatchUpdates")) return;
        try {
            Object proxy = Class.forName("gregtech.GTMod")
                .getField("proxy")
                .get(null);
            Object manager = proxy.getClass()
                .getMethod("getRunnableUpdateManager")
                .invoke(proxy);
            Class<?> type = manager.getClass();
            if (!"gregtech.api.threads.RunnableUpdateManager".equals(type.getName())) return;
            java.lang.reflect.Field field = type.getDeclaredField("machineUpdates");
            field.setAccessible(true);
            Object handler = ((java.util.Map<?, ?>) field.get(manager)).get(w);
            if (handler == null || !"gregtech.api.threads.RunnableMachineUpdate".equals(
                handler.getClass()
                    .getName()))
                return;
            field = handler.getClass()
                .getDeclaredField("visited");
            field.setAccessible(true);
            Object seen = field.get(handler);
            if ("it.unimi.dsi.fastutil.longs.LongOpenHashSet".equals(
                seen.getClass()
                    .getName())
                && ((java.util.Set<?>) seen).size() >= 64)
                seen.getClass()
                    .getMethod("ensureCapacity", int.class)
                    .invoke(seen, Math.min(300000, ((java.util.Set<?>) seen).size() + size + (size >> 1)));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError skip) {}
    }

    static boolean write(MachineUpdates scope, World world, int x, int y, int z, Block block, int meta, int flags) {
        if (scope == null) return world.setBlock(x, y, z, block, meta, flags);
        scope.begin(x, y, z, block == net.minecraft.init.Blocks.air);
        try {
            return world.setBlock(x, y, z, block, meta, flags);
        } finally {
            scope.end();
        }
    }

    void begin(int x, int y, int z, boolean removing) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.removing = removing;
        if (!removing) footprint.include(x, y, z);
        if (ACTIVE.get() != null) throw new IllegalStateException("Nested terminal update");
        ACTIVE.set(this);
    }

    void end() {
        ACTIVE.remove();
        if (count >= CAPACITY) flush();
    }

    public static boolean queue(Object sender, World w, int x, int y, int z) {
        MachineUpdates scope = ACTIVE.get();
        if (scope == null || scope.disabled
            || scope.world != w
            || scope.x != x
            || scope.y != y
            || scope.z != z
            || scope.count >= CAPACITY) return false;
        try {
            Block b = w.getBlock(x, y, z);
            String type = b.getClass()
                .getName();
            if (!((scope.removing && b == net.minecraft.init.Blocks.air)
                || type.startsWith("gregtech.common.blocks.BlockCasings")
                || type.startsWith("com.science.gtnl.common.block.casings."))) return false;
            if (w.getTileEntity(x, y, z) != null) return false;
            if (scope.manager == null) {
                Class<?> c = sender.getClass();
                scope.send = c.getMethod("setMachineUpdateValues", World.class, int.class, int.class, int.class);
                scope.enabled = c.getMethod("isEnabled");
                scope.local = c.getMethod("isCurrentThreadEnabled");
                scope.manager = sender;
                scope.seeds = new int[4096 * 3];
            }
            if (scope.manager != sender || !(Boolean) scope.enabled.invoke(sender)
                || !(Boolean) scope.local.invoke(sender)) return false;
            int i = scope.count * 3;
            if (i == scope.seeds.length) scope.seeds = java.util.Arrays.copyOf(scope.seeds, i * 2);
            scope.seeds[i] = x;
            scope.seeds[i + 1] = y;
            scope.seeds[i + 2] = z;
            scope.count++;
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unsupported) {
            scope.disabled = true;
            return false;
        }
    }

    void finishCasings(net.minecraft.tileentity.TileEntity tile) {
        if (count < 1024 || disabled || Boolean.getBoolean("gtterminal.nativeCasingWalk")) return;
        try {
            if (IsolatedCasings.notifyVerified(world, tile, seeds, count, footprint)) {
                LOG.info("Verified isolated machine connections for " + count + " casing updates");
                count = 0;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            LOG.log(Level.INFO, "Using GT update queue", unavailable);
        }
    }

    // The final removal and the FINISH phase occur on separate ticks. Dispatch
    // the older part of the queue only after the final break bill has settled.
    private int sent;

    void afterLastBreak() {
        if (count >= 32768 && sent == 0) forward(count / 2);
    }

    void flush() {
        if (count > sent) forward(count);
        count = sent = 0;
    }

    private void forward(int limit) {
        int i = sent * 3;
        try {
            for (; i < limit * 3; i += 3) send.invoke(manager, world, seeds[i], seeds[i + 1], seeds[i + 2]);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            disabled = true;
            LOG.log(Level.WARNING, "Could not forward GT5 updates, returning to native updates", e);
            try {
                Method fallback = Class.forName("gregtech.api.GregTechAPI")
                    .getMethod("causeMachineUpdate", World.class, int.class, int.class, int.class);
                for (; i < limit * 3; i += 3) fallback.invoke(null, world, seeds[i], seeds[i + 1], seeds[i + 2]);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                LOG.log(Level.SEVERE, "GT5 rejected machine update replay", failure);
            }
        } finally {
            sent = i / 3;
        }
    }
}
