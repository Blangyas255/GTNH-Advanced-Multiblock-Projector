package io.github.gtterminal;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;

import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;

import io.github.gtterminal.UltimateWork.Reject;

/**
 * Server-side preflight for specific static structures. While preparing, no placement, item
 * extraction or reservation may occur. Only plain, exact variants in completely empty cells
 * are eligible. Interactive sockets and tile entities always go through the native visitor.
 */
final class PreparedStructure {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    static final String GOD = "tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods";
    static final String CHIP = "com.science.gtnl.common.machine.multiblock.LapotronChip";
    private final EntityPlayerMP actor;
    final World world;
    final Object owner;
    final TileEntity tile;
    final ExtendedFacing facing;
    final ItemStack trigger;
    final AutoPlaceEnvironment env;
    final MaterialBook book = new MaterialBook();
    private final boolean god, star;
    private NativePlan nativePlan;
    private boolean fallback;
    private final ArrayDeque<TerminalWalk.Cursor> pieces = new ArrayDeque<>();
    private final Map<TerminalWalk.Part, TerminalWalk.Remainder> remaining = new java.util.LinkedHashMap<>();
    private TerminalWalk.Remainder rest;
    private final IdentityHashMap<IStructureElement<?>, Character> symbols = new IdentityHashMap<>();
    private final ItemStack[] types = new ItemStack[128];
    private final Block[] blocks = new Block[128];
    private final int[] meta = new int[128], need = new int[128];
    private StructureDefinition<?> def;
    int[] xs, ys, zs;
    byte[] ids;
    private BlockSnapshot[] original;
    int count;
    private LightPreload lighting;
    private boolean collected;
    private RecentLayout recent;

    Block palette(int id) {
        return blocks[id];
    }

    int paletteMeta(int id) {
        return meta[id];
    }

    private int sockets, sorted, paid, openPorts, installedPorts, beacons, modules;
    private BatchPlacement batch;
    private SectionUpdates updates;
    private boolean ready, used;
    private Reject problem;
    private long planning;

    private static final class Unknown extends RuntimeException {

        private static final long serialVersionUID = 1L;
    }

    static boolean supported(Object machine) {
        return machine instanceof com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
    }

    int plannedCells() {
        return nativePlan == null ? count : nativePlan.cells();
    }

    boolean fast() {
        return ready && !fallback && (nativePlan == null || nativePlan.instant());
    }

    int status() {
        if (!ready) return 1;
        if (problem != null) return 3;
        if (fallback || nativePlan != null && !nativePlan.ready()) return 5;
        return nativePlan != null && !nativePlan.instant() ? 4 : 2;
    }

    PreparedStructure(EntityPlayerMP player, TileEntity controller, Object machine, ItemStack config) {
        this.actor = player;
        world = player.worldObj;
        owner = machine;
        tile = controller;
        facing = machine instanceof IAlignment ? ((IAlignment) machine).getExtendedFacing() : ExtendedFacing.DEFAULT;
        trigger = config.copy();
        String type = machine.getClass()
            .getName();
        god = GOD.equals(type);
        star = StructureMaterials.STAR.equals(type);
        if (player.capabilities.isCreativeMode || !god && !star && !CHIP.equals(type))
            nativePlan = new NativePlan(this);
        env = AutoPlaceEnvironment.fromLegacy((test, simulate, n) -> Collections.emptyMap(), player, msg -> {});
    }

    boolean matches(EntityPlayerMP player, TileEntity controller, Object machine, ItemStack config) {
        return !used && actor == player
            && tile == controller
            && (owner == machine || owner instanceof MagicStructure && machine instanceof MagicStructure
                && ((MagicStructure) owner).id.equals(((MagicStructure) machine).id))
            && world == player.worldObj
            && (!(owner instanceof IAlignment) || ((IAlignment) owner).getExtendedFacing() == facing)
            && ItemStack.areItemStacksEqual(trigger, config);
    }

    private void add(String piece, int a, int b, int c) {
        IStructureElement<?>[] layout = def.getStructureFor(piece);
        if (layout == null || layout.length > 310000) throw new Unknown();
        TerminalWalk.Part part = new TerminalWalk.Part(layout, facing, tile.xCoord, tile.yCoord, tile.zCoord, a, b, c);
        pieces.add(new TerminalWalk.Cursor(part));
        remaining.put(part, new TerminalWalk.Remainder(part));
    }

    private void init() throws ReflectiveOperationException {
        if (!god && !star) recent = RecentLayout.start(owner);
        Object data = owner.getClass()
            .getMethod("getStructureDefinition")
            .invoke(owner);
        if (!(data instanceof StructureDefinition)) throw new Unknown();
        def = (StructureDefinition<?>) data;
        if (recent != null) recent.install(def);
        for (Map.Entry<Character, ? extends IStructureElement<?>> entry : def.getElements()
            .entrySet()) symbols.put(entry.getValue(), entry.getKey());
        if (god) {
            add("beam_shaft", 63, 14, 1);
            add("first_ring", 63, 14, -59);
            if (trigger.stackSize > 1) add("second_ring", 55, 11, -67);
            if (trigger.stackSize > 2) add("third_ring", 47, 13, -76);
        } else if (star) add("main", 62, 88, 15);
        else add("main", 88, 97, 11);
        int n = 0;
        for (TerminalWalk.Cursor cur : pieces) n += cur.part.elements.length;
        if (n <= 0 || n > 330000) throw new Unknown();
        xs = new int[n];
        ys = new int[n];
        zs = new int[n];
        ids = new byte[n];
        original = new BlockSnapshot[n];
    }

    private boolean accepts(int letter, Block block, int m) {
        String type = block.getClass()
            .getName();
        if (god) return letter == 'H' ? m == 0 && type.equals("tectech.thing.block.BlockGodforgeGlass")
            : type.equals("tectech.thing.casing.BlockGodforgeCasings") && m == " 012345 7 6".charAt(letter - 'A') - '0';
        if (star) {
            switch (letter) {
                case 'A':
                case 'E':
                case 'H':
                    Option o = letter == 'A' ? Option.DILATION
                        : letter == 'E' ? Option.COMPRESSION : Option.STABILISATION;
                    ItemStack sample = StructureMaterials
                        .example(o, Settings.read(trigger, o), StructureMaterials.STAR);
                    return sample != null && Block.getBlockFromItem(sample.getItem()) == block
                        && sample.getItemDamage() == m;
                case 'B':
                    return type.equals("gtnhlanth.common.block.BlockCasing") && m == 0;
                case 'C':
                    return type.equals("goodgenerator.blocks.regularBlock.BlockCasing") && m == 4;
                case 'F':
                    return type.equals("gregtech.common.blocks.BlockCasings10") && m == 11;
                case 'G':
                    return type.equals("gregtech.common.blocks.BlockCasings8") && m == 10;
                case 'I':
                case 'J':
                case 'K':
                    return type.equals("gtnhintergalactic.block.BlockCasingDysonSwarm")
                        && m == (letter == 'I' ? 0 : letter == 'J' ? 5 : 8);
                case 'L':
                    return type.equals("tectech.thing.block.BlockQuantumGlass") && m == 0;
                default:
                    return false;
            }
        }
        switch (letter) {
            case 'A':
                return block == Blocks.iron_block && m == 0;
            case 'B':
                return type.equals("com.rwtema.extrautils.block.BlockGreenScreen");
            case 'C':
                return type.equals("gregtech.common.blocks.BlockCasings9") && m == 7;
            case 'D':
                return type.equals("gregtech.common.blocks.BlockCasings1") && m == 11;
            case 'E':
                return type.equals("gregtech.common.blocks.BlockCasings8") && m == 10;
            case 'F':
                return type.equals("com.science.gtnl.common.block.casings.glow.MetaBlockGlow") && m == 0;
            case 'G':
            case 'H':
                return block == Blocks.stained_glass;
            case 'I':
                return type.equals("gregtech.common.blocks.BlockCasings1") && m == 15;
            default:
                return false;
        }
    }

    private boolean candidate(int letter, ItemStack stack) {
        if (stack == null || stack.hasTagCompound() || !(stack.getItem() instanceof ItemBlock)) return false;
        Block block = Block.getBlockFromItem(stack.getItem());
        int m = stack.getItemDamage();
        if (block == null || block == Blocks.air
            || block.hasTileEntity()
            || m < 0
            || m > 15
            || stack.getItem()
                .getMetadata(m) != m
            || !accepts(letter, block, m)) return false;
        types[letter] = stack.copy();
        types[letter].stackSize = 1;
        blocks[letter] = block;
        meta[letter] = m;
        return true;
    }

    private void choose(IStructureElement<Object> el, int id, int x, int y, int z) {
        if (!god && !star && id == 'A' && candidate(id, new ItemStack(Blocks.iron_block))) return;
        IStructureElement.BlocksToPlace list = el.getBlocksToPlace(owner, world, x, y, z, trigger.copy(), env);
        if (list != null && list.getStacks() != null)
            for (ItemStack stack : list.getStacks()) if (candidate(id, stack)) return;
        throw new Unknown();
    }

    private void permit(int id, int x, int y, int z) throws Reject {
        if (updates != null) {
            if (!updates.clear(x, y, z)) throw new Reject(world.blockExists(x, y, z) ? "changed" : "unloaded");
        } else {
            if (!world.blockExists(x, y, z)) throw new Reject("unloaded");
            if (world.getBlock(x, y, z) != Blocks.air || world.getTileEntity(x, y, z) != null)
                throw new Reject("changed");
        }
        if (!world.canMineBlock(actor, x, y, z) || !actor.canPlayerEdit(x, y, z, 1, types[id]))
            throw new Reject("denied");
    }

    @SuppressWarnings("unchecked")
    private void visit(TerminalWalk.Cursor cur) throws Reject {
        IStructureElement<Object> el = (IStructureElement<Object>) cur.part.elements[cur.index];
        if (cur.navigate(el)) return;
        int[] pos = cur.position();
        int x = pos[0], y = pos[1], z = pos[2];
        int n = count;
        consider(el, x, y, z);
        if (count == n) rest.keep(cur.index, cur.abc[0], cur.abc[1], cur.abc[2]);
        cur.advance();
    }

    private void consider(IStructureElement<Object> el, int x, int y, int z) throws Reject {
        if (x == tile.xCoord && y == tile.yCoord && z == tile.zCoord) return;
        if (!world.blockExists(x, y, z)) throw new Reject("unloaded");
        Character code = symbols.get(el);
        if (code == null) throw new Unknown();
        int id = code;
        if (id == '~' || id == '-' || id == '+') return;
        if (god && id == 'L') {
            if (!world.isAirBlock(x, y, z)) throw new Reject("changed");
            return;
        }
        if (god && id == 'J') {
            if (world.isAirBlock(x, y, z)) modules++;
            return;
        }
        if (star && id == 'D') return;
        if (!god && !star && id == 'K') {
            if (world.isAirBlock(x, y, z)) {
                beacons++;
                book.add('K', new ItemStack(Blocks.beacon), x, y, z);
            } else if (world.getBlock(x, y, z) != Blocks.beacon && !BeaconAlias.converted(world, x, y, z))
                throw new Reject("changed");
            return;
        }
        if ((god && id == 'A') || (!god && !star && id == 'E' && sockets++ < 20)) {
            if (world.isAirBlock(x, y, z)) openPorts++;
            else if (world.getTileEntity(x, y, z) != null) installedPorts++;
            return;
        }
        if ((god ? "BCDEFGHIK" : star ? "ABCEFGHIJKL" : "ABCDEFGHI").indexOf(id) < 0) throw new Unknown();
        // Occupied material slots are never overwritten by the fast builder. An exact
        // existing block stays with the native visitor, as do real ports beyond slot 20.
        Block b = world.getBlock(x, y, z);
        if (b != Blocks.air) {
            if (!god && !star && id == 'E' && world.getTileEntity(x, y, z) != null) return;
            if (types[id] == null) choose(el, id, x, y, z);
            if (!matches(id, x, y, z)) throw new Reject("changed");
            return;
        }
        if (types[id] == null) choose(el, id, x, y, z);
        permit(id, x, y, z);
        xs[count] = x;
        ys[count] = y;
        zs[count] = z;
        ids[count] = (byte) id;
        need[id]++;
        book.add(id, types[id], x, y, z);
        original[count] = new BlockSnapshot(world, x, y, z, Blocks.air, 0, 3);
        count++;
    }

    boolean prepare(long end) {
        if (ready) return true;
        long began = System.nanoTime();
        try {
            if (nativePlan != null) {
                if (!nativePlan.prepare(end)) return false;
                ready = true;
                LOG.info(
                    "StructureLib preflight " + owner.getClass()
                        .getSimpleName()
                        + " "
                        + nativePlan.details()
                        + " in "
                        + (planning + System.nanoTime() - began) / 1e6
                        + " ms. Native placement retained.");
                return true;
            }
            if (def == null) init();
            int n = 0;
            while (!pieces.isEmpty()) {
                if ((n++ & 127) == 0 && System.nanoTime() >= end) return false;
                TerminalWalk.Cursor cur = pieces.getFirst();
                if (cur.index >= cur.part.elements.length) {
                    pieces.remove();
                    rest = null;
                    continue;
                }
                if (rest == null) rest = remaining.get(cur.part);
                visit(cur);
            }
            if (!collected) {
                collected = true;
                lighting = LightPreload.create(this);
                if (count >= 1024) batch = BatchPlacement.compatible(actor, original[0]);
            }
            boolean lightDone = lighting == null || lighting.prepare(end);
            if (batch != null) while (sorted < count) {
                if ((sorted & 255) == 0 && System.nanoTime() >= end) return false;
                int i = sorted++;
                batch.add(xs[i], ys[i], zs[i], ids[i], i, original[i]);
            }
            if (!lightDone) return false;
        } catch (Reject changed) {
            problem = changed;
        } catch (Unknown unsupported) {
            fallback = true;
            LOG.info(
                "Unrecognized structure or palette for " + owner.getClass()
                    .getName() + ", using the controller visitor");
            count = 0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError changed) {
            fallback = true;
            LOG.log(Level.FINE, "Preflight unavailable, delegating to the original controller", changed);
            count = 0;
        } finally {
            planning += System.nanoTime() - began;
        }
        ready = true;
        return true;
    }

    void discard() {
        if (lighting != null) lighting.discard();
    }

    boolean done() {
        return ready;
    }

    boolean usable() {
        return problem == null && ready && !fallback;
    }

    private boolean matches(int id, int x, int y, int z) {
        if (updates != null) return updates.ordinary(x, y, z, blocks[id], meta[id]);
        return world.getBlock(x, y, z) == blocks[id] && world.getBlockMetadata(x, y, z) == meta[id]
            && world.getTileEntity(x, y, z) == null;
    }

    private void placeGroup(BuildManager.Job job, BoundNetwork me, BatchPlacement.Group g, BulkPayment.Line[] credit)
        throws Reject {
        if (!job.valid(actor) || job.busy() || !me.ready()) throw new Reject("changed");
        int staged = 0;
        boolean accepted = false;
        try {
            for (int k = 0; k < g.count; k++) {
                int i = g.indices[k], x = xs[i], y = ys[i], z = zs[i], id = ids[i];
                if ((updates != null ? !updates.clear(x, y, z)
                    : !world.blockExists(x, y, z) || world.getBlock(x, y, z) != Blocks.air
                        || world.getTileEntity(x, y, z) != null)
                    || !world.canPlaceEntityOnSide(blocks[id], x, y, z, false, 1, null, types[id]))
                    throw new Reject("changed");
                staged = k + 1;
                int flags = updates == null ? 0 : updates.flags(x, y, z);
                if (!world.setBlock(x, y, z, blocks[id], meta[id], flags) || !matches(id, x, y, z))
                    throw new Reject("changed");
            }
            if (g.denied(actor)) throw new Reject("protected");
            if (!job.valid(actor) || job.busy()) throw new Reject("changed");
            for (int k = 0; k < g.count; k++) {
                int i = g.indices[k];
                if (!matches(ids[i], xs[i], ys[i], zs[i])) throw new Reject("changed");
            }
            for (int k = 0; k < g.count; k++) credit[ids[g.indices[k]]].spend();
            job.state.total += g.count;
            paid += g.count;
            accepted = true;
        } finally {
            if (!accepted) for (int k = staged - 1; k >= 0; k--) {
                int i = g.indices[k], id = ids[i], x = xs[i], y = ys[i], z = zs[i];
                if (!matches(id, x, y, z)) continue;
                world.setBlock(x, y, z, Blocks.air, 0, 3);
                if (matches(id, x, y, z)) {
                    credit[id].spend();
                    job.state.total++;
                    paid++;
                }
            }
        }
        for (int k = 0; k < g.count; k++) {
            int i = g.indices[k], x = xs[i], y = ys[i], z = zs[i];
            if (updates == null) world.markBlockForUpdate(x, y, z);
            else updates.mark(x, y, z);
            world.notifyBlockChange(x, y, z, Blocks.air);
        }
    }

    void apply(BuildManager.Job job, BoundNetwork me) throws Reject {
        if (used || !ready) throw new Reject("changed");
        used = true;
        if (problem != null) throw problem;
        if (fallback) return;
        if (nativePlan != null) {
            nativePlan.install(job.walk);
            return;
        }
        if (me == null) return;
        if (def != null && !god) job.walk.useDefinition(owner, def);
        if (count == 0) return;
        long t = System.nanoTime(), t1 = t, t2 = t;
        BulkPayment.Line[] credit = new BulkPayment.Line[types.length];
        if (batch != null && (sorted != count || BatchPlacement.compatible(actor, original[0]) == null)) batch = null;
        try (BulkPayment bill = new BulkPayment(actor, me)) {
            for (int id = 0; id < need.length; id++) if (need[id] > 0) {
                credit[id] = bill.line(types[id]);
                credit[id].required += need[id];
            }
            if (batch != null) {
                updates = SectionUpdates.create(world, count);
                int verified = 0;
                for (BatchPlacement.Group group : batch.groups) {
                    for (int k = 0; k < group.count; k++) {
                        int i = group.indices[k];
                        permit(ids[i], xs[i], ys[i], zs[i]);
                        if (batch.denied(xs[i], ys[i], zs[i])) throw new Reject("denied");
                    }
                    verified += group.count;
                }
                if (verified != count) throw new Reject("changed");
            } else for (int i = 0; i < count; i++) permit(ids[i], xs[i], ys[i], zs[i]);
            t1 = System.nanoTime();
            // These costs are left for the original hatch/TE visitor, never charged twice.
            if (beacons > 0) bill.line(new ItemStack(Blocks.beacon)).heldBack += beacons;
            boolean hatch = Settings.read(trigger, Option.HATCH) > 0;
            int free = hatch ? Math.max(0, (god ? 3 : 6) - installedPorts) : 0;
            if (openPorts > free && types['E'] != null) bill.line(types['E']).heldBack += openPorts - free;
            if (!hatch && modules > 0 && types['B'] != null) bill.line(types['B']).heldBack += modules;
            bill.reserve(true);
            t2 = System.nanoTime();
            if (!job.valid(actor) || job.busy()) throw new Reject("changed");
            boolean lit = lighting != null && lighting.begin();
            try {
                if (batch != null) {
                    for (BatchPlacement.Group g : batch.groups) {
                        placeGroup(job, me, g, credit);
                        if (paid >= 4096 && paid - g.count < 4096) MachineUpdates.reserve(world, count);
                    }
                } else for (int i = 0; i < count; i++) {
                    int x = xs[i], y = ys[i], z = zs[i], id = ids[i];
                    if (i == 4096) MachineUpdates.reserve(world, count);
                    if ((i & 255) == 0 && (!job.valid(actor) || job.busy() || !me.ready())) throw new Reject("changed");
                    if (!world.blockExists(x, y, z) || world.getBlock(x, y, z) != Blocks.air
                        || !world.canPlaceEntityOnSide(blocks[id], x, y, z, false, 1, null, types[id]))
                        throw new Reject("changed");
                    boolean placedOK = false;
                    try {
                        if (!world.setBlock(x, y, z, blocks[id], meta[id], 0) || !matches(id, x, y, z))
                            throw new Reject("changed");
                        if (ForgeEventFactory.onPlayerBlockPlace(actor, original[i], ForgeDirection.UP)
                            .isCanceled()) throw new Reject("protected");
                        if (!matches(id, x, y, z)) throw new Reject("changed");
                        if (job.cancelled || job.busy()
                            || actor.worldObj != world
                            || !actor.isEntityAlive()
                            || !actor.capabilities.allowEdit
                            || actor.capabilities.isCreativeMode
                            || tile.isInvalid()
                            || actor.inventory.currentItem != job.slot) throw new Reject("changed");
                        credit[id].spend();
                        paid++;
                        job.state.total++;
                        placedOK = true;
                    } finally {
                        if (!placedOK && matches(id, x, y, z)) {
                            world.setBlock(x, y, z, Blocks.air, 0, 3);
                            if (matches(id, x, y, z)) {
                                credit[id].spend();
                                paid++;
                                job.state.total++;
                            }
                        }
                    }
                    world.markBlockForUpdate(x, y, z);
                    world.notifyBlockChange(x, y, z, Blocks.air);
                }
            } finally {
                if (lit) lighting.end(paid == count);
                if (updates != null) updates.report();
            }
        } finally {
            if (paid > 0 && !god && !star) ChipCheck.touched(owner, recent);
            LOG.info(
                "Prepared " + count
                    + " cells, placed "
                    + paid
                    + " in one server tick. Forge groups="
                    + (batch == null ? count : batch.groups.size())
                    + ". Plan "
                    + planning / 1000000.0
                    + " ms, verify "
                    + (t1 - t) / 1000000.0
                    + " ms, supplies "
                    + Math.max(0, t2 - t1) / 1000000.0
                    + " ms, writes "
                    + (t2 < t1 ? 0 : (System.nanoTime() - t2) / 1000000.0)
                    + " ms.");
        }
        if (!job.valid(actor) || job.busy() || !me.drawReady()) throw new Reject("changed");
        if (paid == count) {
            if (count >= 32768 && job.walk.instant && recent != null && recent.valid() != null)
                job.builtLayout = recent;
            for (TerminalWalk.Remainder r : remaining.values()) r.install(job.walk);
        }
    }
}
