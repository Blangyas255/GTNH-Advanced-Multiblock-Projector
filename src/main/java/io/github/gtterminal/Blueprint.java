package io.github.gtterminal;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.github.gtterminal.UltimateWork.Reject;
import io.netty.buffer.ByteBuf;

/**
 * A layout contains only catalogue entries, alignments, bounded settings and relative offsets.
 * A projection is not a placement permission. Each controller needs its own
 * normal, in-reach Forge use event. No client block lists or absolute coordinates.
 */
public final class Blueprint {

    static final int MAX = 12, STRIDE = 25, LIMIT = 512;
    static final String KEY = "gtterminal.layout";
    private static SimpleNetworkWrapper wire;
    private static final Map<NetHandlerPlayServer, Request> requests = Collections
        .synchronizedMap(new WeakHashMap<NetHandlerPlayServer, Request>());
    private static final Map<EntityPlayerMP, Run> jobs = new WeakHashMap<>();
    static volatile State latest;
    private static int serial;
    private static final Map<NetHandlerPlayServer, Turn> turns = Collections
        .synchronizedMap(new WeakHashMap<NetHandlerPlayServer, Turn>());
    private static final Map<NetHandlerPlayServer, Air> sights = Collections
        .synchronizedMap(new WeakHashMap<NetHandlerPlayServer, Air>());

    static void register(SimpleNetworkWrapper w) {
        wire = w;
        w.registerMessage(Request.class, Request.class, 4, Side.SERVER);
        w.registerMessage(State.class, State.class, 5, Side.CLIENT);
        w.registerMessage(Turn.class, Turn.class, 6, Side.SERVER);
        w.registerMessage(Air.class, Air.class, 7, Side.SERVER);
    }

    static void clear() {
        requests.clear();
        turns.clear();
        sights.clear();
        jobs.clear();
        latest = null;
    }

    static final class Spec {

        final ItemStack item;
        final Object example;
        final String name;
        final int id;
        final boolean survival;

        Spec(ItemStack s, Object machine, String expected, int index) {
            item = s;
            example = machine;
            name = expected;
            id = index;
            survival = machine instanceof ISurvivalConstructable;
        }

        boolean matches(TileEntity tile, Object target) {
            return id > 0 ? target != null && name.equals(
                target.getClass()
                    .getName())
                && Plans.id(tile) == id : target instanceof MagicStructure && name.equals(((MagicStructure) target).id);
        }

        boolean allowed(ExtendedFacing face) {
            if (face == null || face.getFlip() != Flip.NONE && face.getFlip() != Flip.HORIZONTAL) return false;
            try {
                if (example instanceof IAlignment) return ((IAlignment) example).isNewExtendedFacingValid(face);
                return id < 0 ? face == ExtendedFacing.DEFAULT : face == ExtendedFacing.of(face.getDirection());
            } catch (RuntimeException | LinkageError error) {
                return false;
            }
        }
    }

    static Spec lookup(int id) {
        try {
            if (id < 0 && id >= -3) return MagicStructure.example(id);
            if (id < 1 || id > 32766) return null;
            Class<?> gt = Class.forName("gregtech.api.GregTechAPI");
            Object[] table = (Object[]) gt.getField("METATILEENTITIES")
                .get(null);
            if (id >= table.length || !(table[id] instanceof IConstructable)) return null;
            Block b = (Block) gt.getField("sBlockMachines")
                .get(null);
            ItemStack item = new ItemStack(b, 1, id);
            if (!(item.getItem() instanceof ItemBlock)) return null;
            return new Spec(
                item,
                table[id],
                table[id].getClass()
                    .getName(),
                id);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    static final class Node {

        final Spec spec;
        ExtendedFacing facing;
        int x, y, z;
        // Zero inherits the controller plan. Overrides store a validated value plus one.
        final int[] values = new int[Option.ALL.length];
        int port;

        Node(Spec s, ExtendedFacing f) {
            spec = s;
            facing = f;
        }

        void inherit(Node n) {
            System.arraycopy(n.values, 0, values, 0, values.length);
            port = n.port;
        }

        void set(Option o, int level) {
            if (o.numeric() || o == Option.HATCH) values[o.ordinal()] = level < 0 ? 0 : 1 + o.clamp(level, true);
        }

        void apply(ItemStack stack) {
            for (Option o : Option.ALL) {
                int v = values[o.ordinal()];
                if (v != 0) Settings.set(stack, o, v - 1);
            }
            if (port != 0) Settings.prefer(stack, port - 1);
        }

        ItemStack configuration(ItemStack hand) {
            ItemStack config = hand.copy();
            for (int i = 0; i < Plans.LIMIT; i++) {
                NBTTagCompound saved = Plans.entry(config, i);
                if (saved != null && saved.getInteger("id") == spec.id
                    && saved.getString("owner")
                        .equals(spec.name)) {
                    Plans.load(config, i);
                    break;
                }
            }
            Settings.set(config, Option.MODE, 0);
            Settings.set(config, Option.HATCH, Settings.read(hand, Option.HATCH));
            apply(config);
            Settings.setMirror(
                config,
                !(spec.example instanceof IAlignment) ? 0 : facing.getFlip() == Flip.HORIZONTAL ? 1 : 2);
            return config;
        }

        void write(int[] a, int i) {
            a[i] = spec.id;
            a[i + 1] = spec.name.hashCode();
            a[i + 2] = facing.ordinal();
            a[i + 3] = x;
            a[i + 4] = y;
            a[i + 5] = z;
            a[i + 6] = 1;
            a[i + 7] = port;
            System.arraycopy(values, 0, a, i + 8, values.length);
        }

        static Node read(int[] a, int i) {
            if (i < 0 || i + STRIDE > a.length || a[i + 2] < 0 || a[i + 2] >= ExtendedFacing.VALUES.length) return null;
            for (int j = 3; j < 6; j++) if (a[i + j] < -LIMIT || a[i + j] > LIMIT) return null;
            Spec spec = lookup(a[i]);
            if (spec == null || a[i + 1] != spec.name.hashCode()) return null;
            Node node = new Node(spec, ExtendedFacing.VALUES[a[i + 2]]);
            node.x = a[i + 3];
            node.y = a[i + 4];
            node.z = a[i + 5];
            if (a[i + 6] != 1 || a[i + 7] < 0 || a[i + 7] >= 32768) return null;
            node.port = a[i + 7];
            if (node.port > 1 && Settings.port(node.port - 1) == null) return null;
            for (Option o : Option.ALL) {
                int v = a[i + 8 + o.ordinal()];
                if (v == 0) continue;
                if (v < 1 || (!o.numeric() && o != Option.HATCH) || o.clamp(v - 1, true) != v - 1) return null;
                node.values[o.ordinal()] = v;
            }
            return node;
        }
    }

    static int[] layout(ItemStack hand) {
        if (hand != null && hand.hasTagCompound()) {
            int[] data = hand.getTagCompound()
                .getIntArray(KEY);
            if (data.length <= MAX * STRIDE && data.length % STRIDE == 0) return data;
            // The old six-word layout and this format have disjoint nonempty lengths for <=12 hosts.
            if (data.length <= MAX * 6 && data.length % 6 == 0) {
                int[] upgraded = new int[data.length / 6 * STRIDE];
                for (int i = 0; i < data.length / 6; i++) {
                    System.arraycopy(data, i * 6, upgraded, i * STRIDE, 6);
                    upgraded[i * STRIDE + 6] = 1;
                }
                return upgraded;
            }
        }
        return new int[0];
    }

    static void send(int window, int[] data, boolean start, boolean choose) {
        Request r = new Request();
        r.window = window;
        r.data = data;
        r.start = start;
        r.choose = choose;
        wire.sendToServer(r);
    }

    public static final class Request implements IMessage, IMessageHandler<Request, IMessage> {

        int window;
        boolean start, choose;
        int[] data;

        public void fromBytes(ByteBuf b) {
            int n = b.readableBytes();
            if (n < 2 || n > 2 + 4 * STRIDE * MAX || (n - 2) % (4 * STRIDE) != 0) return;
            window = b.readUnsignedByte();
            int action = b.readUnsignedByte();
            if (action > 2) return;
            start = action > 0;
            choose = action == 2;
            data = new int[(n - 2) / 4];
            for (int i = 0; i < data.length; i++) data[i] = b.readInt();
        }

        public void toBytes(ByteBuf b) {
            b.writeByte(window);
            b.writeByte(choose ? 2 : start ? 1 : 0);
            for (int v : data) b.writeInt(v);
        }

        public IMessage onMessage(Request r, MessageContext ctx) {
            if (ctx.side == Side.SERVER && r.data != null) requests.put(ctx.getServerHandler(), r);
            return null;
        }
    }

    // Absolute turns are scoped to one server-issued placement. Multiple scroll events
    // before the next server tick coalesce into one final orientation.
    static void turn(State state, int angle, int sequence) {
        Turn t = new Turn();
        t.session = state.session;
        t.sequence = sequence;
        t.angle = angle;
        wire.sendToServer(t);
    }

    public static final class Turn implements IMessage, IMessageHandler<Turn, IMessage> {

        int session, sequence, angle = -1;

        public void fromBytes(ByteBuf b) {
            if (b.readableBytes() != 9) return;
            session = b.readInt();
            sequence = b.readInt();
            angle = b.readUnsignedByte();
        }

        public void toBytes(ByteBuf b) {
            b.writeInt(session);
            b.writeInt(sequence);
            b.writeByte(angle);
        }

        public IMessage onMessage(Turn t, MessageContext ctx) {
            if (ctx.side == Side.SERVER && t.session != 0 && t.sequence > 0 && t.angle >= 0 && t.angle < 4)
                turns.put(ctx.getServerHandler(), t);
            return null;
        }
    }

    // An air use must ALSO pass Forge's normal air-click event. Coordinates are
    // comparison-only; the server computes the destination from its own eye ray.
    static void sight(State s, int[] aim, int sequence) {
        Air a = new Air();
        a.session = s.session;
        a.sequence = sequence;
        a.x = aim[0];
        a.y = aim[1];
        a.z = aim[2];
        wire.sendToServer(a);
    }

    public static final class Air implements IMessage, IMessageHandler<Air, IMessage> {

        int session, sequence, x, y, z;

        public void fromBytes(ByteBuf b) {
            if (b.readableBytes() != 20) return;
            session = b.readInt();
            sequence = b.readInt();
            x = b.readInt();
            y = b.readInt();
            z = b.readInt();
        }

        public void toBytes(ByteBuf b) {
            b.writeInt(session);
            b.writeInt(sequence);
            b.writeInt(x);
            b.writeInt(y);
            b.writeInt(z);
        }

        public IMessage onMessage(Air a, MessageContext ctx) {
            if (ctx.side == Side.SERVER && a.session != 0 && a.sequence >= 0 && a.y >= 0 && a.y < 256)
                sights.put(ctx.getServerHandler(), a);
            return null;
        }
    }

    public static final class State implements IMessage, IMessageHandler<State, IMessage> {

        int index = -1, x, y, z, dim, slot, session, sequence, angle;

        public void fromBytes(ByteBuf b) {
            if (b.readableBytes() != 27) return;
            index = b.readByte();
            slot = b.readByte();
            dim = b.readInt();
            x = b.readInt();
            y = b.readInt();
            z = b.readInt();
            session = b.readInt();
            sequence = b.readInt();
            angle = b.readUnsignedByte();
            if (angle > 3 || session == 0 || sequence < 0) index = -1;
        }

        public void toBytes(ByteBuf b) {
            b.writeByte(index);
            b.writeByte(slot);
            b.writeInt(dim);
            b.writeInt(x);
            b.writeInt(y);
            b.writeInt(z);
            b.writeInt(session);
            b.writeInt(sequence);
            b.writeByte(angle);
        }

        public IMessage onMessage(State s, MessageContext ctx) {
            if (ctx.side == Side.CLIENT) latest = s;
            return null;
        }
    }

    private static void tell(EntityPlayerMP p, String key, Object... info) {
        p.addChatMessage(new ChatComponentTranslation("gtterminal.blue." + key, info));
    }

    static void update(TerminalMenu menu, EntityPlayerMP p) {
        if (p.openContainer != menu || menu.side >= 0 || menu.review || p.playerNetServerHandler == null) return;
        Request r = requests.remove(p.playerNetServerHandler);
        if (r == null || r.window != menu.windowId || !menu.canInteractWith(p)) return;
        ItemStack hand = p.getHeldItem();
        if (!Settings.ultimate(hand) || r.start && r.data.length == 0) return;
        Node[] entries = new Node[r.data.length / STRIDE];
        for (int i = 0; i < entries.length; i++) {
            Node node = Node.read(r.data, i * STRIDE);
            if (node == null || !node.spec.allowed(node.facing)
                || r.start && !p.capabilities.isCreativeMode && !node.spec.survival) {
                tell(p, "invalid");
                return;
            }
            for (int j = 0; j < i; j++)
                if (node.x == entries[j].x && node.y == entries[j].y && node.z == entries[j].z) {
                    tell(p, "overlap");
                    return;
                }
            entries[i] = node;
        }
        cancel(p, false);
        if (r.data.length == 0) {
            if (hand.hasTagCompound()) hand.getTagCompound()
                .removeTag(KEY);
        } else {
            if (!hand.hasTagCompound()) hand.setTagCompound(new NBTTagCompound());
            hand.getTagCompound()
                .setIntArray(KEY, r.data.clone());
        }
        p.inventory.markDirty();
        p.inventoryContainer.detectAndSendChanges();
        if (!r.start) return;
        p.closeScreen();
        Run job = new Run(p, entries, r.choose);
        jobs.put(p, job);
        job.sync(p);
        tell(p, r.choose ? "choose" : "armed");
    }

    private static final class Run {

        ItemStack hand;
        TerminalMenu waiting;
        final int slot, dim;
        final Node[] original;
        final int session;
        Node[] entries;
        int sequence, angle, airAge;
        int[] sight;
        final boolean creative, choose;
        int index, x, y, z;
        boolean placing, building;
        TileEntity pending;
        int side, age;

        Run(EntityPlayerMP p, Node[] list, boolean choose) {
            this.choose = choose;
            hand = p.getHeldItem()
                .copy();
            slot = p.inventory.currentItem;
            dim = p.dimension;
            if (++serial == 0) ++serial;
            session = serial;
            original = entries = list;
            creative = p.capabilities.isCreativeMode;
        }

        boolean valid(EntityPlayerMP p) {
            return p.dimension == dim && p.capabilities.isCreativeMode == creative
                && TerminalMenu.validHand(p, slot)
                && ItemStack.areItemStacksEqual(hand, p.getHeldItem())
                && (waiting == null ? p.openContainer == p.inventoryContainer
                    : p.openContainer == waiting && waiting.canInteractWith(p));
        }

        void sync(EntityPlayerMP p) {
            State view = new State();
            view.slot = slot;
            view.dim = dim;
            view.index = index;
            view.session = session;
            view.sequence = sequence;
            view.angle = angle;
            if (index > 0) {
                view.x = x;
                view.y = y;
                view.z = z;
            }
            wire.sendTo(view, p);
        }
    }

    private static void rotate(EntityPlayerMP p, Run run) {
        Turn t = turns.remove(p.playerNetServerHandler);
        if (t == null || t.session != run.session || t.sequence <= run.sequence) return;
        run.sequence = t.sequence;
        if (run.index == 0 && run.waiting == null && run.pending == null && !run.placing && !run.building) {
            Node[] next = BlueprintGeometry.rotated(run.original, t.angle);
            if (next != null) {
                run.entries = next;
                run.angle = t.angle;
            } else tell(p, "rotation");
        }
        run.sync(p);
    }

    static boolean air(EntityPlayerMP p) {
        Run run = jobs.get(p);
        if (run == null) return false;
        if (p.isSneaking()) {
            if (run.building) AdvancedTerminal.BUILDS.cancel(p);
            cancel(p, true);
            return true;
        }
        if (run.building) return true;
        if (run.pending != null || run.waiting != null || run.placing || !run.valid(p)) return true;
        rotate(p, run);
        run.sight = BlueprintGeometry.aim(p);
        run.airAge = 0;
        return true;
    }

    private static void advance(EntityPlayerMP p, Run run) {
        if (++run.index >= run.entries.length) {
            cancel(p, false);
            return;
        }
        run.sync(p);
        Node next = run.entries[run.index];
        tell(p, "next", run.index + 1, run.entries.length, run.x + next.x, run.y + next.y, run.z + next.z);
    }

    // For a composite blueprint, pause at each actual controller until the user confirms
    // its material choices. Closing or switching away cancels the remaining points.
    static void settings(EntityPlayerMP p, TileEntity tile, IConstructable machine, ItemStack draft) {
        Run r = jobs.get(p);
        if (r == null || !r.placing || r.index < 0 || r.index >= r.entries.length) return;
        Node n = r.entries[r.index];
        if (n.spec.matches(tile, machine)) n.apply(draft);
    }

    static void accepted(EntityPlayerMP p, TerminalMenu menu, ItemStack hand, int mode) {
        Run run = jobs.get(p);
        if (run == null || run.waiting != menu) return;
        if (mode != 0 || run.slot != p.inventory.currentItem) {
            cancel(p, false);
            return;
        }
        run.waiting = null;
        run.hand = hand.copy(); // includes the new per-controller plan saved by the menu
        run.building = true;
    }

    static void hold(EntityPlayerMP p, TerminalMenu menu) {
        Run run = jobs.get(p);
        if (run != null) run.waiting = menu;
    }

    static void release(EntityPlayerMP p, TerminalMenu menu, boolean continuing) {
        Run run = jobs.get(p);
        if (run == null || run.waiting != menu) return;
        run.waiting = null;
        run.building = continuing;
        if (!continuing) run.sync(p);
    }

    static void finished(EntityPlayerMP p, boolean built) {
        Run run = jobs.get(p);
        if (run == null || !run.building || run.waiting != null) return;
        run.building = false;
        if (built) advance(p, run);
        else run.sync(p);
    }

    static void dismissed(EntityPlayerMP p, TerminalMenu menu) {
        Run run = jobs.get(p);
        if (run != null && run.waiting == menu) {
            run.waiting = null;
            run.building = false;
            run.sync(p);
        }
    }

    static void reset(EntityPlayerMP p) {
        jobs.remove(p);
        if (p.playerNetServerHandler != null) {
            requests.remove(p.playerNetServerHandler);
            turns.remove(p.playerNetServerHandler);
            sights.remove(p.playerNetServerHandler);
        }
    }

    static boolean cancel(EntityPlayerMP p, boolean notify) {
        if (jobs.remove(p) == null) return false;
        if (p.playerNetServerHandler != null) {
            turns.remove(p.playerNetServerHandler);
            sights.remove(p.playerNetServerHandler);
            wire.sendTo(new State(), p);
        }
        if (notify) tell(p, "cancel");
        return true;
    }

    static void tick() {
        if (jobs.isEmpty()) return;
        for (EntityPlayerMP p : new java.util.ArrayList<>(jobs.keySet())) {
            Run run = jobs.get(p);
            if (run == null || run.placing) continue;
            if (!run.valid(p)) {
                cancel(p, false);
                continue;
            }
            rotate(p, run);
            if (run.building || run.waiting != null) {
                if (run.waiting == null && !AdvancedTerminal.BUILDS.working(p)) finished(p, false);
                continue;
            }
            if (run.sight != null) {
                Air a = sights.remove(p.playerNetServerHandler);
                if (a == null && ++run.airAge < 12) continue;
                int[] q = run.sight;
                run.sight = null;
                if (a == null || a.session != run.session
                    || a.sequence != run.sequence
                    || a.x != q[0]
                    || a.y != q[1]
                    || a.z != q[2]
                    || !java.util.Arrays.equals(q, BlueprintGeometry.aim(p))
                    || p.isSneaking()) {
                    tell(p, "aimChanged");
                    continue;
                }
                click(p, p.getHeldItem(), p.worldObj, q[0], q[1], q[2], 1, .5f, .5f, .5f, true);
                continue;
            }
            if (run.pending == null) continue;
            try {
                TileEntity host = run.pending;
                int x = host.xCoord, y = host.yCoord, z = host.zCoord;
                World w = p.worldObj;
                if (host.isInvalid() || !p.capabilities.allowEdit
                    || !w.blockExists(x, y, z)
                    || w.getTileEntity(x, y, z) != host
                    || p.getDistanceSq(x + .5, y + .5, z + .5) > 64
                    || !w.canMineBlock(p, x, y, z)
                    || !p.canPlayerEdit(x, y, z, run.side, p.getHeldItem())) {
                    cancel(p, false);
                    tell(p, "denied");
                    continue;
                }
                Node node = run.entries[run.index];
                IConstructable target = BuildManager.resolve(host, run.side);
                if (!node.spec.matches(host, target)) {
                    cancel(p, false);
                    tell(p, "hostOnly");
                    continue;
                }
                if (AdvancedTerminal.BUILDS.occupied(p) || host instanceof net.minecraft.inventory.IInventory
                    && !((net.minecraft.inventory.IInventory) host).isUseableByPlayer(p)) {
                    if (++run.age < 12) continue;
                    cancel(p, false);
                    tell(p, "denied");
                    continue;
                }
                if (!align(host, target, node, true)) {
                    cancel(p, false);
                    tell(p, "orientation");
                    continue;
                }
                run.placing = true;
                run.pending = null;
                start(p, run, host, target, run.side, true);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
                cancel(p, false);
                tell(p, "error");
                Logger.getLogger("gtterminal")
                    .log(Level.WARNING, "Controller did not initialize", ex);
            } finally {
                run.placing = false;
            }
        }
    }

    static boolean click(EntityPlayerMP p, ItemStack hand, World w, int x, int y, int z, int side, float u, float v,
        float h) {
        return click(p, hand, w, x, y, z, side, u, v, h, false);
    }

    private static boolean click(EntityPlayerMP p, ItemStack hand, World w, int x, int y, int z, int side, float u,
        float v, float h, boolean air) {
        Run run = jobs.get(p);
        if (run == null) return false;
        run.sight = null;
        if (run.waiting != null || run.pending != null
            || run.placing
            || run.building
            || AdvancedTerminal.BUILDS.occupied(p)) {
            tell(p, "busy");
            return true;
        }
        if (!run.valid(p)) {
            cancel(p, false);
            return true;
        }
        if (!p.capabilities.allowEdit || w != p.worldObj
            || side < 0
            || side >= 6
            || !w.blockExists(x, y, z)
            || p.getDistanceSq(x + .5, y + .5, z + .5) > 64
            || !w.canMineBlock(p, x, y, z)) {
            tell(p, "denied");
            return true;
        }
        rotate(p, run);
        run.placing = true;
        try {
            Node n = run.entries[run.index];
            TileEntity base = w.getTileEntity(x, y, z);
            IConstructable target = BuildManager.resolve(base, side);
            boolean reuse = n.spec.matches(base, target);
            if (air && (!reuse && (base != null || w.getBlock(x, y, z) != Blocks.air) || !clearRay(p, x, y, z))) {
                tell(p, "aimChanged");
                return true;
            }
            if (!reuse && target != null) {
                tell(p, "wrongHost");
                return true;
            }
            ForgeDirection d = ForgeDirection.getOrientation(side);
            boolean here = reuse || air;
            int ax = here ? x : x + d.offsetX, ay = here ? y : y + d.offsetY, az = here ? z : z + d.offsetZ;
            if (run.index > 0 && (ax != run.x + n.x || ay != run.y + n.y || az != run.z + n.z)) {
                tell(p, "next", run.index + 1, run.entries.length, run.x + n.x, run.y + n.y, run.z + n.z);
                return true;
            }
            if (ay < 0 || ay >= w.getHeight()
                || !w.blockExists(ax, ay, az)
                || p.getDistanceSq(ax + .5, ay + .5, az + .5) > 64
                || !w.canMineBlock(p, ax, ay, az)
                || !p.canPlayerEdit(ax, ay, az, side, hand)) {
                tell(p, "denied");
                return true;
            }
            if (!reuse) {
                Block clicked = w.getBlock(x, y, z);
                if (!air && (clicked == Blocks.air || clicked == Blocks.snow_layer
                    || clicked.getMaterial()
                        .isReplaceable())
                    || w.getBlock(ax, ay, az) != Blocks.air
                    || w.getTileEntity(ax, ay, az) != null
                    || !p.canPlayerEdit(ax, ay, az, side, n.spec.item)
                    || !w.canPlaceEntityOnSide(
                        Block.getBlockFromItem(n.spec.item.getItem()),
                        ax,
                        ay,
                        az,
                        false,
                        side,
                        p,
                        n.spec.item)) {
                    tell(p, "blocked");
                    return true;
                }
                try {
                    if (!place(p, run, n, w, x, y, z, side, u, v, h, ax, ay, az)) return true;
                } catch (Reject shortfall) {
                    if (!run.creative && "missing".equals(shortfall.reason)
                        && Settings.read(hand, Option.SOURCE) == 1
                        && BoundNetwork.linked(hand)) {
                        PlacementPrompt.controller(p, n.spec.item, ax, ay, az, side);
                        return true;
                    }
                    throw shortfall;
                }
                base = w.getTileEntity(ax, ay, az);
                target = BuildManager.resolve(base, side);
            }
            if (!run.valid(p) || !n.spec.matches(base, target)
                || (!reuse || run.entries.length > 1) && !align(base, target, n, reuse)) {
                tell(p, reuse ? "orientation" : "hostOnly");
                return true;
            }
            if (!reuse) {
                // GT5 does not grant access until the second tile tick. The normal checks
                // still apply, at the same real tile, with the same held terminal.
                run.pending = base;
                run.side = side;
                run.age = 0;
                return true;
            }
            start(p, run, base, target, side, !reuse);
        } catch (Reject rejected) {
            p.addChatMessage(rejected.message);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            cancel(p, false);
            tell(p, "error");
            Logger.getLogger("gtterminal")
                .log(Level.WARNING, "Stopped layout on a controller error", ex);
        } finally {
            run.placing = false;
        }
        return true;
    }

    private static void start(EntityPlayerMP p, Run run, TileEntity base, IConstructable target, int side,
        boolean fresh) {
        World w = p.worldObj;
        int ax = base.xCoord, ay = base.yCoord, az = base.zCoord;
        Node n = run.entries[run.index];
        ItemStack hand = p.getHeldItem();
        ItemStack config = n.configuration(hand);
        if (!fresh) Settings.setMirror(config, 0);
        if (run.index == 0) {
            run.x = ax - n.x;
            run.y = ay - n.y;
            run.z = az - n.z;
        }
        if (run.choose) {
            // A GUI open packet can otherwise overtake the end-of-tick block sync.
            // Send the same two packets as a normal block update to this player first.
            if (fresh) {
                p.playerNetServerHandler
                    .sendPacket(new net.minecraft.network.play.server.S23PacketBlockChange(ax, ay, az, w));
                net.minecraft.network.Packet description = base.getDescriptionPacket();
                if (description != null) p.playerNetServerHandler.sendPacket(description);
            }
            cpw.mods.fml.common.network.internal.FMLNetworkHandler
                .openGui(p, AdvancedTerminal.instance, TerminalMenu.LAYOUT + side, w, ax, ay, az);
            if (p.openContainer instanceof TerminalMenu && ((TerminalMenu) p.openContainer).layout)
                run.waiting = (TerminalMenu) p.openContainer;
            else cancel(p, false);
        } else {
            run.building = true;
            AdvancedTerminal.BUILDS.execute(p, hand, base, side, target, config, null, true);
        }
    }

    private static boolean clearRay(EntityPlayerMP p, int x, int y, int z) {
        net.minecraft.util.Vec3 eye = net.minecraft.util.Vec3
            .createVectorHelper(p.posX, p.posY + p.getEyeHeight(), p.posZ);
        net.minecraft.util.Vec3 aim = p.getLook(1f);
        return p.worldObj.rayTraceBlocks(
            eye,
            eye.addVector(
                aim.xCoord * BlueprintGeometry.RANGE,
                aim.yCoord * BlueprintGeometry.RANGE,
                aim.zCoord * BlueprintGeometry.RANGE),
            true) == null
            && eye.squareDistanceTo(net.minecraft.util.Vec3.createVectorHelper(x + .5, y + .5, z + .5)) <= 25;
    }

    static ExtendedFacing existing(TileEntity base, IConstructable target) {
        if (target instanceof MagicStructure) return ExtendedFacing.DEFAULT;
        if (target instanceof IAlignment) return ((IAlignment) target).getExtendedFacing();
        try {
            return ExtendedFacing.of(
                (ForgeDirection) base.getClass()
                    .getMethod("getFrontFacing")
                    .invoke(base));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    private static boolean align(TileEntity base, IConstructable target, Node node, boolean existing)
        throws ReflectiveOperationException {
        if (target instanceof MagicStructure) return true;
        Class<?> turn = Class.forName("gregtech.api.interfaces.tileentity.ITurnable");
        ForgeDirection front = node.facing.getDirection();
        if (!turn.isInstance(base)) return false;
        if (turn.getMethod("getFrontFacing")
            .invoke(base) != front) {
            if (existing) return false;
            turn.getMethod("setFrontFacing", ForgeDirection.class)
                .invoke(base, front);
            if (turn.getMethod("getFrontFacing")
                .invoke(base) != front) return false;
        }
        if (target instanceof IAlignment) {
            IAlignment a = (IAlignment) target;
            if (a.getExtendedFacing() != node.facing && (existing || !a.checkedSetExtendedFacing(node.facing)))
                return false;
            if (a.getExtendedFacing() != node.facing) return false;
        }
        return true;
    }

    private static boolean place(EntityPlayerMP p, Run r, Node n, World w, int x, int y, int z, int side, float u,
        float v, float h, int ax, int ay, int az) throws Reject {
        ItemStack cost = n.spec.item.copy();
        boolean direct = !r.creative && Settings.read(r.hand, Option.SOURCE) == 1 && BoundNetwork.linked(r.hand);
        if (!r.creative && (!MaterialRoute.reclaim(p) || !BulkPayment.reclaim(p, p.getHeldItem()))) return false;
        BoundNetwork grid = direct ? BoundNetwork.open(p, r.hand) : null;
        boolean bag = false, used = false;
        try (BulkPayment payment = new BulkPayment(p, grid)) {
            BulkPayment.Line line = null;
            if (direct) {
                line = payment.line(cost);
                line.required = 1;
                payment.reserve(true);
            } else if (!r.creative) {
                if (MaterialRoute.move(p.inventory.mainInventory, cost, 1, false) != 1)
                    throw new Reject("missing", cost.getDisplayName(), 1);
                bag = true;
            }
            if (!r.valid(p) || w.getBlock(ax, ay, az) != Blocks.air) {
                tell(p, "blocked");
                return false;
            }
            ItemStack copy = cost.copy();
            try {
                // Native ItemBlock + ForgeHooks (place, protection events, rollback, owner NBT).
                boolean ok = copy.tryPlaceItemIntoWorld(p, w, x, y, z, side, u, v, h);
                if (!ok) {
                    tell(p, "denied");
                    return false;
                }
                used = true;
                return true;
            } finally {
                if (copy.stackSize == 0 || w.getBlock(ax, ay, az) == Block.getBlockFromItem(cost.getItem()))
                    used = true;
                if (used && line != null) line.spend();
            }
        } finally {
            if (bag) {
                if (!used && MaterialRoute.move(p.inventory.mainInventory, cost, 1, true) != 1)
                    MaterialRoute.hold(p, cost);
                p.inventory.markDirty();
                p.inventoryContainer.detectAndSendChanges();
            }
        }
    }
}
