package io.github.gtterminal;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.BlockEvent;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.IEventListener;

/**
 * Use Forge's native multi-placement contract only for homogeneous ordinary cells in a
 * single chunk section. Modded sockets always use their own item placement path. Unknown
 * listeners, block-level logging and unrecognized protection APIs mean individual events.
 */
final class BatchPlacement {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final Set<String> HANDLERS = new HashSet<>(
        Arrays.asList(
            "serverutils.data.ClaimedChunks onBlockPlace",
            "ganymedes01.etfuturum.spectator.SpectatorMode onInteract",
            "binnie.botany.Botany$EventHandler plantVanilla",
            "thaumcraft.common.lib.events.EventHandlerWorld placeBlockEvent",
            "com.thecodewarrior.catwalks.util.CommonProxy blockPlaceEvent",
            "galaxyspace.core.handler.GSEventHandler blockPlace",
            "serverutils.handlers.ServerUtilitiesPlayerEventHandler onBlockPlaceLog",
            "com.science.gtnl.common.world.WorldEvents onBlockPlaced",
            "ganymedes01.etfuturum.core.handlers.ServerEventHandler onPlaceBlock",
            "gregtech.common.handlers.OffhandToolFunctionalityHandler onPlaceEvent",
            "buildcraft.factory.BlockTankPlacementHandler onTankPlace",
            "buildcraft.robotics.map.MapManager blockPlaced",
            "com.newmaa.othtech.common.dimensions.corona.InstituteEventHandler placed",
            "com.science.gtnl.common.wireless.WirelessAutoConnect placed",
            "com.newmaa.othtech.common.dimensions.solar.SolarEnvironmentHandler onPlace",
            "com.github.namikon.blocklimiter.events.BlockPlaceEvent onBlockPlace",
            "makeo.gadomancy.common.events.EventHandlerWorld on"));
    private java.lang.invoke.MethodHandle protection;
    private final EntityPlayerMP actor;

    private BatchPlacement(EntityPlayerMP actor) {
        this.actor = actor;
    }

    private static Object field(Object obj, String name) throws ReflectiveOperationException {
        return obj.getClass()
            .getField(name)
            .get(obj);
    }

    static BatchPlacement compatible(EntityPlayerMP p, BlockSnapshot first) {
        if (Boolean.getBoolean("gtterminal.individualEvents") || p == null || p.worldObj.isRemote || p.dimension != 0)
            return null;
        try {
            BatchPlacement result = new BatchPlacement(p);
            Field id = MinecraftForge.EVENT_BUS.getClass()
                .getDeclaredField("busID");
            id.setAccessible(true);
            int bus = id.getInt(MinecraftForge.EVENT_BUS);
            BlockEvent.PlaceEvent probe = new BlockEvent.PlaceEvent(first, Blocks.air, p);
            boolean su = false;
            for (IEventListener listener : probe.getListenerList()
                .getListeners(bus)) {
                if (listener instanceof EventPriority) continue;
                String label = String.valueOf(listener);
                int end = label.indexOf('(');
                if (!label.startsWith("ASM: ") || end < 6) return null;
                String hook = label.substring(5, end)
                    .replaceFirst("@[a-fA-F0-9]+ ", " ");
                if (hook.startsWith("io.github.gtterminal.")) continue;
                if (!HANDLERS.contains(hook)) {
                    LOG.fine("Individual placement required by " + hook);
                    return null;
                }
                if (hook.equals("serverutils.data.ClaimedChunks onBlockPlace")) su = true;
            }
            if (su) {
                Object world = Class.forName("serverutils.ServerUtilitiesConfig")
                    .getField("world")
                    .get(null);
                Object log = field(world, "logging");
                if (Boolean.TRUE.equals(field(log, "block_placed")) && Boolean.TRUE.equals(
                    log.getClass()
                        .getMethod("log", EntityPlayerMP.class)
                        .invoke(log, p)))
                    return null;
                Method check = Class.forName("serverutils.data.ClaimedChunks")
                    .getMethod("blockBlockEditing", EntityPlayer.class, int.class, int.class, int.class, int.class);
                if (!java.lang.reflect.Modifier.isStatic(check.getModifiers())
                    || check.getReturnType() != boolean.class) return null;
                result.protection = java.lang.invoke.MethodHandles.publicLookup()
                    .unreflect(check);
            } else if (cpw.mods.fml.common.Loader.isModLoaded("serverutilities")) return null;
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError changed) {
            LOG.fine("Normal Forge placement required: " + changed);
            return null;
        }
    }

    boolean denied(int x, int y, int z) {
        if (protection == null) return false;
        try {
            return (boolean) protection.invokeExact((EntityPlayer) actor, x, y, z, 0);
        } catch (Throwable unavailable) {
            if (unavailable instanceof VirtualMachineError) throw (VirtualMachineError) unavailable;
            if (unavailable instanceof ThreadDeath) throw (ThreadDeath) unavailable;
            return true;
        }
    }

    // Buckets are built incrementally before the commit. There is no sorting or chunk loading
    // on the hot path. A bucket contains a single exact variant and at most 512 positions.
    static final class Group {

        int[] indices;
        final List<BlockSnapshot> snapshots;
        int count;

        Group(int n) {
            indices = new int[n];
            snapshots = new ArrayList<>(n);
        }

        void append(int position, BlockSnapshot snapshot) {
            if (count == indices.length) indices = Arrays.copyOf(indices, Math.min(LIMIT, count * 2));
            indices[count++] = position;
            snapshots.add(snapshot);
        }

        boolean denied(EntityPlayerMP p) {
            if (count == 1) return ForgeEventFactory.onPlayerBlockPlace(p, snapshots.get(0), ForgeDirection.UP)
                .isCanceled();
            return ForgeEventFactory.onPlayerMultiBlockPlace(p, snapshots, ForgeDirection.UP)
                .isCanceled();
        }
    }

    private static final int LIMIT = 512;
    private final java.util.Map<Integer, Group> latest = new java.util.HashMap<>();
    final List<Group> groups = new ArrayList<>();

    void add(int x, int y, int z, int id, int position, BlockSnapshot snapshot) {
        int key = (((x >> 4) & 1023) << 21) | (((z >> 4) & 1023) << 11) | ((y >> 4) << 7) | id;
        Group g = latest.get(key);
        if (g == null || g.count == LIMIT) {
            latest.put(key, g = new Group(16));
            groups.add(g);
        }
        g.append(position, snapshot);
    }
}
