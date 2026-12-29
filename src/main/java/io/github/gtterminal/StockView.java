package io.github.gtterminal;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;

import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/** Read-only, bounded ME stock snapshots. No NBT, world coordinates or build requests on this channel. */
public final class StockView {

    static final int MAX = 64, CAP = 1000000, CRAFT = 1 << 24;
    private static final Map<NetHandlerPlayServer, Query> pending = Collections
        .synchronizedMap(new WeakHashMap<NetHandlerPlayServer, Query>());
    private static SimpleNetworkWrapper wire;
    private static volatile Reply latest;
    private static int sequence;

    static void register() {
        wire = NetworkRegistry.INSTANCE.newSimpleChannel("gtterm_stock");
        wire.registerMessage(Query.class, Query.class, 0, Side.SERVER);
        wire.registerMessage(Reply.class, Reply.class, 1, Side.CLIENT);
        Blueprint.register(wire);
        CraftOrders.register(wire);
    }

    static void clear() {
        pending.clear();
        latest = null;
        Blueprint.clear();
        CraftOrders.clear();
    }

    public abstract static class Values implements IMessage {

        int window, serial;
        int[] fields;

        public void fromBytes(ByteBuf buf) {
            fields = null;
            int n = buf.readableBytes();
            if (n < 5 || n > 5 + 4 * MAX || (n - 5) % 4 != 0) return;
            window = buf.readUnsignedByte();
            serial = buf.readInt();
            fields = new int[(n - 5) / 4];
            for (int i = 0; i < fields.length; i++) fields[i] = buf.readInt();
        }

        public void toBytes(ByteBuf buf) {
            buf.writeByte(window);
            buf.writeInt(serial);
            for (int v : fields) buf.writeInt(v);
        }
    }

    public static final class Query extends Values implements IMessageHandler<Query, IMessage> {

        @Override
        public IMessage onMessage(Query q, MessageContext ctx) {
            if (ctx.side == Side.SERVER && q.fields != null && q.fields.length > 0)
                pending.put(ctx.getServerHandler(), q);
            return null;
        }
    }

    public static final class Reply extends Values implements IMessageHandler<Reply, IMessage> {

        @Override
        public IMessage onMessage(Reply r, MessageContext ctx) {
            if (ctx.side == Side.CLIENT && r.fields != null) latest = r;
            return null;
        }
    }

    static int ask(int window, int[] ids) {
        Query q = new Query();
        q.window = window;
        q.serial = ++sequence;
        q.fields = ids;
        wire.sendToServer(q);
        return q.serial;
    }

    static int[] response(int window, int serial) {
        Reply r = latest;
        return r != null && r.serial == serial && r.window == window ? r.fields : null;
    }

    // Only the server thread, only the same open preview. Coalesce rapid UI changes
    // and split larger requests to limit the work on a heavily populated network.
    private long next;
    private Query query;
    private int index;
    private Reply result;
    private BoundNetwork source;
    private ItemStack held;

    void update(TerminalMenu menu, EntityPlayerMP p) {
        if (p.openContainer != menu || p.playerNetServerHandler == null) return;
        if (query == null) {
            if (System.nanoTime() < next) return;
            query = pending.remove(p.playerNetServerHandler);
            if (query == null) return;
            if (query.window != menu.windowId || !menu.canInteractWith(p)) {
                query = null;
                return;
            }
            next = System.nanoTime() + 450000000L;
            held = p.getHeldItem()
                .copy();
            result = new Reply();
            result.window = query.window;
            result.serial = query.serial;
            result.fields = new int[query.fields.length];
            Arrays.fill(result.fields, -1);
            source = Settings.read(held, Option.SOURCE) == 1 && BoundNetwork.linked(held) ? BoundNetwork.open(p, held)
                : null;
            index = 0;
        }
        if (source == null || !menu.canInteractWith(p)
            || !ItemStack.areItemStacksEqual(p.getHeldItem(), held)
            || !source.drawReady()) {
            result.fields = new int[0];
        } else {
            long end = System.nanoTime() + 1000000L;
            int max = Math.min(index + 16, query.fields.length);
            while (index < max && System.nanoTime() < end) {
                int key = query.fields[index];
                if (key > 0) {
                    Item item = Item.getItemById(key >>> 16);
                    int meta = key & 65535;
                    if (item != null && meta < 32767) {
                        try {
                            ItemStack sample = new ItemStack(item, 1, meta);
                            int stored = source.transfer(sample, CAP, false, true);
                            result.fields[index] = stored | (source.craftable(sample) ? CRAFT : 0);
                        } catch (RuntimeException | LinkageError unsupported) {
                            result.fields[index] = -1;
                        }
                    }
                }
                index++;
            }
            if (index < query.fields.length) return;
            if (!source.drawReady()) result.fields = new int[0];
        }
        wire.sendTo(result, p);
        query = null;
        result = null;
        source = null;
        held = null;
    }
}
