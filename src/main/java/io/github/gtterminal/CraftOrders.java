package io.github.gtterminal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.Future;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/**
 * A server-owned, one-use offer. Clients may select rows, never supply a stack, recipe,
 * quantity or inventory. Only the main server thread can interact with AE, worlds or
 * inventories. Poll the AE calculation future; never block a tick waiting for planning.
 */
public final class CraftOrders {

    static final int OFFER = 1, WORKING = 2, DONE = 3, DENIED = 4, INVALID = 5, CHANGED = 6, FAILED = 7, WAIT = 8;
    static final int READY = 9, NO_PATTERN = 10, QUEUED = 11, ACCEPTED = 12, INPUT = 13, CPU = 14, ACTIVE = 15,
        SKIP = 16, RAW = 17;
    static final int WIDTH = 7;
    private static final Map<NetHandlerPlayServer, Request> pending = Collections
        .synchronizedMap(new WeakHashMap<NetHandlerPlayServer, Request>());
    private static SimpleNetworkWrapper wire;
    private static volatile Reply latest;
    private static int serial, nonce;

    static void register(SimpleNetworkWrapper w) {
        wire = w;
        w.registerMessage(Request.class, Request.class, 2, Side.SERVER);
        w.registerMessage(Reply.class, Reply.class, 3, Side.CLIENT);
    }

    static void clear() {
        pending.clear();
        latest = null;
    }

    public static final class Request implements IMessage, IMessageHandler<Request, IMessage> {

        int window, seq, token;
        int[] bits;

        public void fromBytes(ByteBuf b) {
            if (b.readableBytes() != 25) return;
            window = b.readUnsignedByte();
            seq = b.readInt();
            token = b.readInt();
            bits = new int[4];
            for (int i = 0; i < 4; i++) bits[i] = b.readInt();
        }

        public void toBytes(ByteBuf b) {
            b.writeByte(window);
            b.writeInt(seq);
            b.writeInt(token);
            for (int v : bits) b.writeInt(v);
        }

        public IMessage onMessage(Request r, MessageContext ctx) {
            if (ctx.side == Side.SERVER && r.bits != null) pending.put(ctx.getServerHandler(), r);
            return null;
        }
    }

    public static final class Reply implements IMessage, IMessageHandler<Reply, IMessage> {

        int window, seq, token, status, unknown, omitted;
        int[] data;

        public void fromBytes(ByteBuf b) {
            int n = b.readableBytes();
            if (n < 18 || n > 18 + WIDTH * 8 * MaterialBook.TYPES || (n - 18) % (4 * WIDTH) != 0) return;
            window = b.readUnsignedByte();
            seq = b.readInt();
            token = b.readInt();
            status = b.readUnsignedByte();
            unknown = b.readInt();
            omitted = b.readInt();
            data = new int[(n - 18) / 4];
            for (int i = 0; i < data.length; i++) data[i] = b.readInt();
        }

        public void toBytes(ByteBuf b) {
            b.writeByte(window);
            b.writeInt(seq);
            b.writeInt(token);
            b.writeByte(status);
            b.writeInt(unknown);
            b.writeInt(omitted);
            for (int value : data) b.writeInt(value);
        }

        public IMessage onMessage(Reply r, MessageContext ctx) {
            if (ctx.side == Side.CLIENT && r.data != null) latest = r;
            return null;
        }
    }

    static int ask(int window, int token, java.util.BitSet selected) {
        Request r = new Request();
        r.window = window;
        r.seq = ++serial;
        r.token = token;
        r.bits = new int[4];
        if (selected != null) for (int i = 0; i < 128; i++) if (selected.get(i)) r.bits[i >>> 5] |= 1 << (i & 31);
        wire.sendToServer(r);
        return serial;
    }

    static Reply response(int window, int seq) {
        Reply r = latest;
        return r != null && r.window == window && r.seq == seq ? r : null;
    }

    private static final class Row {

        final MaterialBook.Line line;
        int need, bag, stored, active, amount, status;

        Row(MaterialBook.Line line) {
            this.line = line;
        }

        int check(EntityPlayerMP p, BoundNetwork net) throws ReflectiveOperationException {
            need = line.vacancies(p.worldObj);
            if (need < 0) return -1;
            bag = 0;
            ItemStack[] items = p.inventory.mainInventory;
            for (int i = 0; i < Math.min(36, items.length); i++) {
                ItemStack item = items[i];
                if (item != null && !item.hasTagCompound() && item.isItemEqual(line.item) && item.stackSize > 0)
                    bag += Math.min(StockView.CAP, item.stackSize);
            }
            stored = net.transfer(line.item, StockView.CAP, false, true);
            active = bag + stored >= need ? 0 : net.inProgress(line.item);
            if (active < 0 || !net.drawReady()) return -1;
            return Math.max(0, need - bag - stored - active);
        }
    }

    static boolean missing(MaterialBook book, EntityPlayerMP p, BoundNetwork source) throws UltimateWork.Reject {
        if (book == null || source == null || !source.drawReady()) return false;
        ItemStack[] bag = p.inventory.mainInventory;
        for (MaterialBook.Line line : book.lines.values()) {
            int count = line.size;
            for (int i = 0; i < Math.min(36, bag.length) && count > 0; i++) {
                ItemStack stack = bag[i];
                if (stack != null && stack.stackSize > 0 && !stack.hasTagCompound() && stack.isItemEqual(line.item))
                    count -= stack.stackSize;
            }
            if (count <= 0) continue;
            int stock = source.transfer(line.item, count, false, true);
            if (!source.drawReady()) throw new UltimateWork.Reject("network");
            if (stock < count) {
                int now = line.vacancies(p.worldObj);
                if (now < 0) throw new UltimateWork.Reject("unloaded");
                if (now > line.size - count + stock) return true;
            }
        }
        return false;
    }

    private final ArrayList<Row> rows = new ArrayList<>();
    private final MissingInputs raw = new MissingInputs();
    private ItemStack tool;
    private MaterialBook plan;
    private BoundNetwork source;
    private int window, seq, token, phase, cursor, orderCount;
    private long expires, refreshAfter;
    private Future<?> calculation;
    private int calculating = -1;
    private long deadline;

    private void send(EntityPlayerMP player, int state) {
        Reply r = new Reply();
        r.window = window;
        r.seq = seq;
        r.status = state;
        r.token = state == OFFER ? token : 0;
        r.unknown = plan == null ? 0 : plan.unknown;
        r.omitted = state == DONE ? raw.omitted : 0;
        r.data = new int[(rows.size() + (state == DONE ? raw.count() : 0)) * WIDTH];
        int i = 0;
        for (Row row : rows) {
            r.data[i++] = Ingredient.key(row.line.item);
            r.data[i++] = row.need;
            r.data[i++] = row.bag;
            r.data[i++] = row.stored;
            r.data[i++] = row.active;
            r.data[i++] = row.amount;
            r.data[i++] = row.status;
        }
        if (state == DONE) raw.emit(r.data, i);
        wire.sendTo(r, player);
    }

    void stop() {
        if (calculation != null) {
            try {
                calculation.cancel(false);
            } catch (RuntimeException ignored) {}
            calculation = null;
        }
        calculating = -1;
        token = phase = cursor = 0;
        source = null;
        tool = null;
        plan = null;
        rows.clear();
        raw.clear();
    }

    private void end(EntityPlayerMP player, int status) {
        send(player, status);
        stop();
    }

    private boolean live(TerminalMenu menu, EntityPlayerMP p) throws ReflectiveOperationException {
        return window == menu.windowId && menu.orderBook(p) == plan
            && plan != null
            && ItemStack.areItemStacksEqual(tool, p.getHeldItem())
            && source != null
            && source.canOrder();
    }

    private void offer(Request r, TerminalMenu menu, EntityPlayerMP p, long now) throws ReflectiveOperationException {
        stop();
        window = r.window;
        seq = r.seq;
        if (now < refreshAfter) {
            end(p, WAIT);
            return;
        }
        refreshAfter = now + 600000000L;
        plan = menu.orderBook(p);
        if (plan == null) {
            end(p, menu.status() == 1 ? WAIT : INVALID);
            return;
        }
        tool = p.getHeldItem()
            .copy();
        source = BoundNetwork.open(p, tool);
        if (source == null || !source.canOrder()) {
            end(p, DENIED);
            return;
        }
        for (MaterialBook.Line line : plan.lines.values()) if (line.size > 0) rows.add(new Row(line));
        if (rows.isEmpty()) {
            end(p, INVALID);
            return;
        }
        phase = WAIT;
        cursor = 0;
        expires = now + 90000000000L;
    }

    private void accept(Request r, TerminalMenu menu, EntityPlayerMP p, long now) throws ReflectiveOperationException {
        seq = r.seq;
        if (phase != OFFER || r.token == 0 || r.token != token || now > expires || !live(menu, p)) {
            end(p, CHANGED);
            return;
        }
        token = 0;
        orderCount = 0;
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            if (row.status != READY) continue;
            if ((r.bits[i >>> 5] & (1 << (i & 31))) != 0) {
                row.status = QUEUED;
                orderCount++;
            } else row.status = SKIP;
        }
        if (orderCount == 0) {
            end(p, DONE);
            return;
        }
        phase = WORKING;
        cursor = 0;
        send(p, WORKING);
    }

    private void pricing(EntityPlayerMP p) throws ReflectiveOperationException {
        long deadline = System.nanoTime() + 2000000L;
        int budget = 4;
        while (cursor < rows.size() && budget-- > 0) {
            Row row = rows.get(cursor++);
            row.amount = row.check(p, source);
            if (row.amount < 0) {
                end(p, CHANGED);
                return;
            }
            row.status = row.amount == 0 ? (row.active > 0 ? ACTIVE : 0)
                : source.craftable(row.line.item) ? READY : NO_PATTERN;
            if (System.nanoTime() > deadline) break;
        }
        if (cursor < rows.size()) return;
        // Rows with stock on hand are not shown in a missing-material dialog.
        rows.removeIf(item -> item.status == 0);
        rows.sort((a, b) -> Integer.compare(a.status, b.status));
        if (++nonce == 0) ++nonce;
        token = nonce;
        phase = OFFER;
        send(p, OFFER);
    }

    private void next(EntityPlayerMP p, long now) throws Exception {
        if (calculation != null) {
            if (!calculation.isDone()) {
                if (now > deadline) end(p, FAILED);
                return;
            }
            Row row = rows.get(calculating);
            Object job = calculation.get();
            calculation = null;
            calculating = -1;
            int stillMissing = row.check(p, source);
            if (stillMissing != row.amount || !source.craftable(row.line.item)) row.status = CHANGED;
            else {
                row.status = source.submit(job, row.line.item, row.amount);
                if (row.status == INPUT) source.missingInputs(job, raw);
            }
            send(p, WORKING);
            return;
        }
        while (cursor < rows.size()) {
            int i = cursor++;
            Row row = rows.get(i);
            if (row.status != QUEUED) continue;
            if (row.check(p, source) != row.amount || !source.craftable(row.line.item)) {
                row.status = CHANGED;
                send(p, WORKING);
                return;
            }
            calculation = source.calculate(row.line.item, row.amount);
            if (calculation == null) {
                row.status = FAILED;
                send(p, WORKING);
                return;
            }
            calculating = i;
            deadline = now + 90000000000L;
            return;
        }
        end(p, DONE);
    }

    void tick(TerminalMenu menu, EntityPlayerMP p) {
        if (menu != p.openContainer || p.playerNetServerHandler == null) return;
        long now = System.nanoTime();
        try {
            Request r = pending.remove(p.playerNetServerHandler);
            if (r != null && r.window == menu.windowId) {
                if (phase == WORKING) {
                    // Never restart or replace a running order, even on a double-click.
                    seq = r.seq;
                    send(p, WORKING);
                } else if (r.token == 0) offer(r, menu, p, now);
                else accept(r, menu, p, now);
            }
            if (phase == 0) return;
            if (phase == OFFER) {
                if (now > expires) end(p, CHANGED);
                return;
            }
            if (!live(menu, p)) {
                end(p, CHANGED);
                return;
            }
            if (phase == WAIT) pricing(p);
            else if (phase == WORKING) next(p, now);
        } catch (Exception | LinkageError problem) {
            Logger.getLogger("gtterminal")
                .log(Level.WARNING, "Stopped ME order without retry", problem);
            if (problem instanceof InterruptedException) Thread.currentThread()
                .interrupt();
            end(p, FAILED);
        }
    }
}
