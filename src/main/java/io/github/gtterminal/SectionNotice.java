package io.github.gtterminal;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.INetHandler;
import net.minecraft.network.NetworkManager;
import net.minecraft.world.WorldServer;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.network.FMLNetworkEvent;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/** A render hint only. Vanilla packets remain authoritative for blocks, tiles and lighting. */
public final class SectionNotice implements IMessage, IMessageHandler<SectionNotice, IMessage> {

    private static final String CHANNEL = "gtterm_draw1";
    private static final Logger LOG = Logger.getLogger(CHANNEL);
    private static final int MAX = 1024;
    private static final Set<NetworkManager> peers = Collections
        .synchronizedSet(Collections.newSetFromMap(new WeakHashMap<NetworkManager, Boolean>()));
    private static final ArrayDeque<SectionNotice> outgoing = new ArrayDeque<>();
    static final ArrayBlockingQueue<SectionNotice> incoming = new ArrayBlockingQueue<>(8);
    private static SimpleNetworkWrapper wire;

    int dimension, size;
    int transaction;
    private static int sequence;
    static final ArrayBlockingQueue<SectionNotice> boundaries = new ArrayBlockingQueue<>(32);

    static final class Area {

        private final int[] xs = new int[MAX], zs = new int[MAX], masks = new int[MAX];
        private int used;
        private boolean oversized;

        void add(int x, int y, int z) {
            if (oversized || y < 0 || y > 255) return;
            int a = x >> 4, b = z >> 4;
            int slot = (a * 31 + b) & (MAX - 1);
            while (masks[slot] != 0 && (xs[slot] != a || zs[slot] != b)) slot = (slot + 1) & (MAX - 1);
            if (masks[slot] == 0) {
                if (used >= MAX - 1) {
                    oversized = true;
                    return;
                }
                used++;
                xs[slot] = a;
                zs[slot] = b;
            }
            masks[slot] |= 1 << (y >> 4);
        }
    }

    static SectionNotice open(net.minecraft.world.World source, Area area) {
        if (!(source instanceof WorldServer) || area == null || area.oversized || area.used == 0) return null;
        SectionNotice note = new SectionNotice();
        note.world = (WorldServer) source;
        note.dimension = source.provider.dimensionId;
        note.x = area.xs;
        note.z = area.zs;
        note.bits = area.masks;
        if (++sequence <= 0) sequence = 1;
        note.transaction = sequence;
        note.broadcast();
        if (Boolean.getBoolean("gtterminal.traceDisplay"))
            cpw.mods.fml.common.FMLLog.info("Opened display %d for %d columns", sequence, area.used);
        return note;
    }

    void finish() {
        if (transaction <= 0) return;
        transaction = -transaction;
        outgoing.add(this);
    }

    int[] x, z, bits;
    INetHandler connection;
    private WorldServer world;

    public SectionNotice() {}

    static void register() {
        wire = NetworkRegistry.INSTANCE.newSimpleChannel(CHANNEL);
        wire.registerMessage(SectionNotice.class, SectionNotice.class, 0, Side.CLIENT);
        FMLCommonHandler.instance()
            .bus()
            .register(new SectionNotice());
    }

    @SubscribeEvent
    public void registration(FMLNetworkEvent.CustomPacketRegistrationEvent<?> event) {
        if (event.manager == null || !event.registrations.contains(CHANNEL)) return;
        if ("REGISTER".equals(event.operation)) peers.add(event.manager);
        else if ("UNREGISTER".equals(event.operation)) peers.remove(event.manager);
    }

    static void clear() {
        outgoing.clear();
        incoming.clear();
        boundaries.clear();
        peers.clear();
    }

    static void afterCommit(WorldServer w, int[] xs, int[] zs, int[] masks) {
        if (outgoing.size() >= 8) return;
        SectionNotice hint = new SectionNotice();
        hint.world = w;
        hint.dimension = w.provider.dimensionId;
        hint.x = xs;
        hint.z = zs;
        hint.bits = masks;
        outgoing.add(hint);
    }

    // Called at server END before new terminal writes, after PlayerManager has
    // flushed the preceding tick. Never disclose changes in unwatched chunks.
    static void sendPending() {
        while (!outgoing.isEmpty()) {
            outgoing.removeFirst()
                .broadcast();
        }
    }

    private void broadcast() {
        SectionNotice hint = this;
        for (Object viewer : world.playerEntities) {
            if (!(viewer instanceof EntityPlayerMP)) continue;
            EntityPlayerMP p = (EntityPlayerMP) viewer;
            if (p.worldObj != world || p.playerNetServerHandler == null
                || !peers.contains(p.playerNetServerHandler.netManager)
                    && !p.playerNetServerHandler.netManager.isLocalChannel())
                continue;
            try {
                SectionNotice copy = new SectionNotice();
                copy.allocate(hint.dimension, MAX);
                copy.transaction = transaction;
                for (int i = 0; i < hint.bits.length; i++) {
                    if (hint.bits[i] == 0 || !world.getPlayerManager()
                        .isPlayerWatchingChunk(p, hint.x[i], hint.z[i])) continue;
                    copy.x[copy.size] = hint.x[i];
                    copy.z[copy.size] = hint.z[i];
                    copy.bits[copy.size++] = hint.bits[i];
                }
                if (copy.size > 0 || transaction < 0) wire.sendTo(copy, p);
            } catch (RuntimeException | LinkageError unavailable) {
                LOG.fine("Skipped optional section notice: " + unavailable);
            }
        }
    }

    private void allocate(int dim, int n) {
        dimension = dim;
        size = 0;
        x = new int[n];
        z = new int[n];
        bits = new int[n];
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeInt(dimension);
        if (transaction != 0) buf.writeInt(transaction);
        for (int i = 0; i < size; i++) {
            buf.writeInt(x[i]);
            buf.writeInt(z[i]);
            buf.writeShort(bits[i]);
        }
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        size = 0;
        x = null;
        int n = buf.readableBytes() - 4;
        transaction = 0;
        if (n < 0 || n > 10 * MAX + 4) return;
        int dim = buf.readInt();
        if (n % 10 == 4) {
            transaction = buf.readInt();
            if (transaction == 0 || transaction == Integer.MIN_VALUE) return;
            n -= 4;
        }
        if (n % 10 != 0 || (n == 0 && transaction >= 0)) return;
        allocate(dim, n / 10);
        for (int i = 0; i < x.length; i++) {
            x[i] = buf.readInt();
            z[i] = buf.readInt();
            bits[i] = buf.readUnsignedShort();
            if (bits[i] == 0 || Math.abs((long) x[i]) > 1875000 || Math.abs((long) z[i]) > 1875000) return;
        }
        size = x.length;
    }

    @Override
    public IMessage onMessage(SectionNotice notice, MessageContext ctx) {
        if (ctx.side == Side.CLIENT
            && (notice.size > 0 || notice.transaction < 0 && notice.x != null && notice.x.length == 0)) {
            notice.connection = ctx.netHandler;
            if (notice.transaction == 0) incoming.offer(notice);
            else boundaries.offer(notice);
        }
        return null;
    }
}
