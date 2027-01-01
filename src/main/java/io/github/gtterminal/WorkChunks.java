package io.github.gtterminal;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.ForgeChunkManager;
import net.minecraftforge.common.ForgeChunkManager.Ticket;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

// Server thread only. Never accept chunk coordinates from a client.
final class WorkChunks {

    private static final ArrayDeque<Lease> retiring = new ArrayDeque<>();

    private static final class Lease {

        final Ticket ticket;
        final ArrayDeque<ChunkCoordIntPair> held = new ArrayDeque<>();

        Lease(Ticket t) {
            ticket = t;
        }
    }

    private final ArrayDeque<Lease> leases = new ArrayDeque<>();
    private final HashSet<ChunkCoordIntPair> unique = new HashSet<>();
    private Iterator<TerminalWalk.Part> parts;
    private TerminalWalk.Cursor cursor;
    private Iterator<ChunkCoordIntPair> pending;
    private int previousX = Integer.MIN_VALUE, previousZ;
    private boolean ready, closed;

    // The Forge overload is absent in the standalone vanilla verification jar.
    private static final java.lang.reflect.Method ASYNC = findAsync();

    private static java.lang.reflect.Method findAsync() {
        try {
            return ChunkProviderServer.class.getMethod("loadChunk", int.class, int.class, Runnable.class);
        } catch (NoSuchMethodException | SecurityException unavailable) {
            return null;
        }
    }

    // Callbacks only publish completion. World, tickets and jobs stay on the server thread.
    private static final class Read implements Runnable {

        final ChunkCoordIntPair key;
        final long started = System.nanoTime();
        final AtomicBoolean done = new AtomicBoolean();

        Read(ChunkCoordIntPair key) {
            this.key = key;
        }

        public void run() {
            done.set(true);
        }
    }

    private final ArrayDeque<Read> reads = new ArrayDeque<>();

    private void checkReads(World world) throws UltimateWork.Reject {
        for (Iterator<Read> it = reads.iterator(); it.hasNext();) {
            Read read = it.next();
            if (read.done.get()) {
                verify(world, read.key);
                it.remove();
            } else if (System.nanoTime() - read.started > 30000000000L) throw new UltimateWork.Reject("unloaded");
        }
    }

    private static void verify(World world, ChunkCoordIntPair key) throws UltimateWork.Reject {
        if (!world.blockExists(key.chunkXPos << 4, 64, key.chunkZPos << 4)) throw new UltimateWork.Reject("unloaded");
    }

    static void register(Object mod) {
        ForgeChunkManager.setForcedChunkLoadingCallback(
            mod,
            (tickets, world) -> { for (Ticket stale : tickets) ForgeChunkManager.releaseTicket(stale); });
    }

    boolean prepare(EntityPlayerMP actor, TileEntity tile, IConstructable target, ItemStack trigger,
        ExtendedFacing facing, long deadline) throws UltimateWork.Reject {
        if (closed) throw new UltimateWork.Reject("unloaded");
        if (ready) return true;
        if (parts == null) {
            try {
                parts = new StructureFootprint(actor, target, tile, trigger, facing).parts.iterator();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
                // Uninspectable native builders still check loaded state per block.
                ready = true;
                return true;
            }
        }
        while (cursor != null || parts.hasNext()) {
            if (cursor == null) cursor = new TerminalWalk.Cursor(parts.next());
            while (cursor.index < cursor.part.elements.length) {
                if ((cursor.index & 511) == 0 && System.nanoTime() >= deadline) return false;
                if (cursor.navigate(cursor.part.elements[cursor.index])) continue;
                int[] pos = cursor.position();
                if (pos[1] >= 0 && pos[1] < 256) include(pos[0] >> 4, pos[2] >> 4, tile);
                cursor.advance();
            }
            cursor = null;
        }
        if (pending == null) pending = unique.iterator();
        World world = actor.worldObj;
        checkReads(world);
        int cold = 0;
        long reserve = 0;
        while (pending.hasNext()) {
            long start = System.nanoTime();
            if (start + reserve >= deadline || reads.size() >= 6 || cold >= 12) return false;
            ChunkCoordIntPair key = pending.next();
            pin(world, key);
            if (!world.blockExists(key.chunkXPos << 4, 64, key.chunkZPos << 4)) {
                cold++;
                load(world, key);
            }
            // Ticket changes can get more expensive as Forge's forced set grows.
            reserve = (reserve + System.nanoTime() - start) / 2;
        }
        if (!reads.isEmpty()) return false;
        unique.clear();
        parts = null;
        pending = null;
        ready = true;
        return true;
    }

    private void include(int x, int z, TileEntity tile) throws UltimateWork.Reject {
        if (x == previousX && z == previousZ) return;
        previousX = x;
        previousZ = z;
        if (Math.abs(x - (tile.xCoord >> 4)) > 64 || Math.abs(z - (tile.zCoord >> 4)) > 64
            || Math.abs(x) >= 1875000
            || Math.abs(z) >= 1875000) throw new UltimateWork.Reject("unloaded");
        unique.add(new ChunkCoordIntPair(x, z));
        if (unique.size() > 4096) throw new UltimateWork.Reject("unloaded");
    }

    private void pin(World world, ChunkCoordIntPair key) throws UltimateWork.Reject {
        Lease lease = leases.peekLast();
        if (lease == null
            || lease.ticket.getChunkListDepth() > 0 && lease.held.size() >= lease.ticket.getChunkListDepth()) {
            Ticket t = ForgeChunkManager.requestTicket(AdvancedTerminal.instance, world, ForgeChunkManager.Type.NORMAL);
            if (t == null) throw new UltimateWork.Reject("unloaded");
            lease = new Lease(t);
            leases.addLast(lease);
        }
        ForgeChunkManager.forceChunk(lease.ticket, key);
        lease.held.addLast(key);
    }

    private void load(World world, ChunkCoordIntPair key) throws UltimateWork.Reject {
        if (!(world instanceof WorldServer)) throw new UltimateWork.Reject("unloaded");
        ChunkProviderServer provider = ((WorldServer) world).theChunkProviderServer;
        if (ASYNC == null) {
            provider.loadChunk(key.chunkXPos, key.chunkZPos);
        } else {
            Read read = new Read(key);
            try {
                ASYNC.invoke(provider, key.chunkXPos, key.chunkZPos, read);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Chunk read failed", failure);
            }
            if (!read.done.get()) {
                reads.add(read);
                return;
            }
        }
        verify(world, key);
    }

    private SectionNotice visual;
    private boolean announced;

    void beginDisplay(World w, SectionNotice.Area area) {
        if (announced || closed) return;
        announced = true;
        visual = SectionNotice.open(w, area);
    }

    void close() {
        if (visual != null) {
            visual.finish();
            visual = null;
        }
        retiring.addAll(leases);
        leases.clear();
        closed = true;
        reads.clear();
        parts = null;
        pending = null;
        cursor = null;
        unique.clear();
    }

    static void drain(boolean stopping) {
        long end = System.nanoTime() + 1200000L;
        while (!retiring.isEmpty()) {
            Lease lease = retiring.peekFirst();
            if (!lease.held.isEmpty()) ForgeChunkManager.unforceChunk(lease.ticket, lease.held.removeFirst());
            if (lease.held.isEmpty()) ForgeChunkManager.releaseTicket(retiring.removeFirst().ticket);
            if (!stopping && System.nanoTime() >= end) break;
        }
    }
}
