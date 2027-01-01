package io.github.gtterminal;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.BlockEvent;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import io.github.gtterminal.UltimateWork.Reject;

/**
 * Scan only named structure slots. Force is a single-use exchange of reviewed
 * cells, never a blanket "clear bounding box". The full scan repeats on consent.
 */
final class PlacementCheck {

    private static final int MAX_REPLACEMENTS = 32768;
    private final BuildManager.Job job;
    private final EntityPlayerMP actor;
    private final World world;
    private StructureFootprint shape;
    private Iterator<TerminalWalk.Part> pieces, creativePieces;
    private TerminalWalk.Cursor cursor;
    private final Map<Long, Clash> clashes = new LinkedHashMap<>();
    private Map<Long, Clash> approved;
    private int locked, excess;
    boolean passed;

    PlacementCheck(BuildManager.Job job) {
        this.job = job;
        actor = job.actor;
        world = job.world;
    }

    private static final class Clash {

        final int x, y, z, meta, reason;
        final Block block;
        final ItemStack replacement;

        Clash(int x, int y, int z, Block b, int meta, ItemStack next, int reason) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.block = b;
            this.meta = meta;
            replacement = next;
            this.reason = reason;
        }

        boolean same(Clash c) {
            return c != null && c.x == x
                && c.y == y
                && c.z == z
                && c.block == block
                && c.meta == meta
                && reason == 0
                && c.reason == 0
                && ItemStack.areItemStacksEqual(c.replacement, replacement);
        }

        boolean before(World w) {
            return w.blockExists(x, y, z) && w.getBlock(x, y, z) == block
                && w.getBlockMetadata(x, y, z) == meta
                && w.getTileEntity(x, y, z) == null;
        }

        ItemStack receipt() {
            if (block == Blocks.stone) return new ItemStack(Blocks.cobblestone);
            if (block == Blocks.grass) return new ItemStack(Blocks.dirt);
            return new ItemStack(block, 1, meta);
        }
    }

    // No containers, ores, fluids, NBT, multi-part blocks, custom break hooks,
    // falling blocks, conduits, other machines or unregistered add-on casings.
    static boolean removable(Block b, int meta) {
        if (meta < 0 || meta > 15) return false;
        if (b == Blocks.planks) return meta < 6;
        if (b == Blocks.wool || b == Blocks.stained_glass || b == Blocks.stained_hardened_clay) return true;
        if (b == Blocks.stonebrick) return meta < 4;
        if (b == Blocks.sandstone) return meta < 3;
        return meta == 0 && (b == Blocks.stone || b == Blocks.cobblestone
            || b == Blocks.dirt
            || b == Blocks.grass
            || b == Blocks.netherrack
            || b == Blocks.end_stone
            || b == Blocks.brick_block
            || b == Blocks.glass
            || b == Blocks.obsidian
            || b == Blocks.hardened_clay
            || b == Blocks.iron_block
            || b == Blocks.gold_block
            || b == Blocks.lapis_block
            || b == Blocks.nether_brick
            || b == Blocks.mossy_cobblestone);
    }

    private static boolean simpleTarget(ItemStack s) {
        if (!StructureFootprint.plain(s)) return false;
        Block b = Block.getBlockFromItem(s.getItem());
        if (b == null || b.hasTileEntity()
            || b.getMaterial()
                .isLiquid())
            return false;
        if (removable(b, s.getItemDamage()) || StructureMaterials.extra(b, s.getItemDamage())) return true;
        String name = b.getClass()
            .getName();
        return name.startsWith("gregtech.common.blocks.BlockCasings")
            || name.equals("tectech.thing.casing.BlockGodforgeCasings")
            || name.equals("tectech.thing.block.BlockGodforgeGlass")
            || name.equals("vazkii.botania.common.block.BlockLivingrock")
            || name.equals("thaumcraft.common.blocks.BlockCosmeticSolid")
            || name.equals("com.rwtema.extrautils.block.BlockGreenScreen");
    }

    private void inspect(IStructureElement<?> e, int x, int y, int z) throws Reject {
        if (x == job.x && y == job.y && z == job.z || e == StructureUtility.notAir()) return;
        if (!world.blockExists(x, y, z)) throw new Reject("unloaded");
        Block b = world.getBlock(x, y, z);
        if (b == Blocks.air) return;
        int meta = world.getBlockMetadata(x, y, z);
        TileEntity te = world.getTileEntity(x, y, z);
        if (shape.matches(e, x, y, z, b, meta, te)) return;
        long key = ((long) x << 38) | ((z & 0x3ffffffL) << 12) | (y & 4095);
        if (clashes.size() >= MAX_REPLACEMENTS && !clashes.containsKey(key)) {
            excess++;
            return;
        }
        boolean empty = StructureFootprint.air(e);
        ItemStack next = empty ? null : shape.candidate(e, x, y, z);
        int reason = te != null || b.hasTileEntity() ? 1
            : !removable(b, meta) || b.getMaterial()
                .isLiquid() || b.getBlockHardness(world, x, y, z) < 0 ? 2
                    : !world.canMineBlock(actor, x, y, z) || !actor.canPlayerEdit(x, y, z, job.side, job.original) ? 3
                        : !empty && !simpleTarget(next) ? 4 : 0;
        Clash clash = new Clash(x, y, z, b, meta, next, reason);
        Clash old = clashes.get(key);
        if (old != null) {
            if (reason == 0 && old.same(clash)) return;
            if (old.reason == 0) {
                clashes.put(key, new Clash(x, y, z, b, meta, null, 4));
                locked++;
            }
            return;
        }
        if (reason != 0) locked++;
        clashes.put(key, clash);
    }

    private Clash[] ordered;

    int describe(int[] view, int page) {
        if (ordered == null) {
            ordered = new Clash[clashes.size()];
            int next = 0;
            for (int pass = 0; pass < 2; pass++)
                for (Clash c : clashes.values()) if ((pass == 0) == (c.reason != 0)) ordered[next++] = c;
        }
        java.util.Arrays.fill(view, 0);
        view[0] = ordered.length + excess;
        view[1] = locked + excess;
        int start = page * PlacementPrompt.MAX_ROWS;
        for (int j = start; j < ordered.length && view[2] < PlacementPrompt.MAX_ROWS; j++) {
            Clash c = ordered[j];
            int i = 3 + 6 * view[2]++;
            view[i] = c.x;
            view[i + 1] = c.y;
            view[i + 2] = c.z;
            view[i + 3] = Block.getIdFromBlock(c.block);
            view[i + 4] = c.meta;
            view[i + 5] = c.reason;
        }
        return Math.max(1, (ordered.length + PlacementPrompt.MAX_ROWS - 1) / PlacementPrompt.MAX_ROWS);
    }

    boolean approve() {
        if (passed || approved != null || clashes.isEmpty() || locked != 0 || excess != 0) return false;
        ordered = null;
        approved = new LinkedHashMap<>(clashes);
        clashes.clear();
        shape = null;
        pieces = null;
        cursor = null;
        return true;
    }

    private void validate() throws Reject {
        if (!job.valid(actor) || job.busy() || UltimateWork.occupied(job.tile)) throw new Reject("changed");
    }

    boolean scan(long deadline) throws Reject, ReflectiveOperationException {
        if (passed) return true;
        validate();
        if (shape == null) {
            ExtendedFacing facing = job.facing == null ? ExtendedFacing.DEFAULT : job.facing;
            shape = new StructureFootprint(actor, job.target, job.tile, job.trigger, facing);
            if (shape.parts.isEmpty()) throw new Reject("noAnchor");
            pieces = shape.parts.iterator();
        }
        int step = 0;
        while (cursor != null || pieces.hasNext()) {
            if (cursor == null) cursor = new TerminalWalk.Cursor(pieces.next());
            while (cursor.index < cursor.part.elements.length) {
                if ((step++ & 127) == 0 && System.nanoTime() >= deadline) return false;
                IStructureElement<?> el = cursor.part.elements[cursor.index];
                if (cursor.navigate(el)) continue;
                int[] pos = cursor.position();
                cursor.advance();
                inspect(el, pos[0], pos[1], pos[2]);
            }
            cursor = null;
        }
        if (approved != null) {
            if (locked != 0 || excess != 0 || approved.size() != clashes.size()) throw new Reject("changed");
            for (Map.Entry<Long, Clash> e : clashes.entrySet()) if (!e.getValue()
                .same(approved.get(e.getKey()))) throw new Reject("changed");
            exchange();
            approved = null;
            clashes.clear();
            if (job.prepared != null) {
                job.prepared.discard();
                job.prepared = null;
            }
        } else if (!clashes.isEmpty()) {
            PlacementPrompt.conflict(job);
            if (!job.suspended) throw new Reject("changed");
            return false;
        }
        passed = true;
        return true;
    }

    private void checkBefore(Clash c) throws Reject {
        validate();
        if (!c.before(world) || !world.canMineBlock(actor, c.x, c.y, c.z)
            || !actor.canPlayerEdit(c.x, c.y, c.z, job.side, job.original)
            || c.replacement != null && !actor.canPlayerEdit(c.x, c.y, c.z, job.side, c.replacement))
            throw new Reject("changed");
    }

    private void exchange() throws Reject {
        MaterialRoute route = new MaterialRoute(actor, job.original);
        try {
            for (Clash c : clashes.values()) {
                checkBefore(c);
                route.plan(c.replacement, c.receipt());
            }
            route.preflight();
            for (Clash c : clashes.values()) {
                checkBefore(c);
                route.validate();
                int x = c.x, y = c.y, z = c.z;
                if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(x, y, z, world, c.block, c.meta, actor)))
                    throw new Reject("protected");
                checkBefore(c);
                Block next = c.replacement == null ? Blocks.air : Block.getBlockFromItem(c.replacement.getItem());
                int meta = c.replacement == null ? 0 : c.replacement.getItemDamage();
                BlockSnapshot old = BlockSnapshot.getBlockSnapshot(world, x, y, z);
                boolean committed = false;
                try {
                    if (next != Blocks.air) {
                        net.minecraft.util.AxisAlignedBB bounds = next.getCollisionBoundingBoxFromPool(world, x, y, z);
                        if (bounds != null && !world.checkNoEntityCollision(bounds)) throw new Reject("changed");
                    }
                    if (!world.setBlock(x, y, z, next, meta, 0)) throw new Reject("changed");
                    if (next != Blocks.air
                        && ForgeEventFactory.onPlayerBlockPlace(actor, old, ForgeDirection.getOrientation(job.side))
                            .isCanceled())
                        throw new Reject("protected");
                    validate();
                    if (world.getBlock(x, y, z) != next || world.getBlockMetadata(x, y, z) != meta
                        || world.getTileEntity(x, y, z) != null) throw new Reject("changed");
                    String issue = route.settle(c.replacement, c.receipt());
                    committed = true;
                    if (issue != null) throw new Reject(issue);
                } finally {
                    if (!committed && world.getBlock(x, y, z) == next
                        && world.getBlockMetadata(x, y, z) == meta
                        && world.getTileEntity(x, y, z) == null) world.setBlock(x, y, z, c.block, c.meta, 2);
                    world.markBlockForUpdate(x, y, z);
                    if (committed) world.notifyBlockChange(x, y, z, c.block);
                }
            }
        } finally {
            route.sync();
        }
    }

    // A normal creative construct() may replace occupied cells without a callback.
    // Only invoke placement for air, and keep matching blocks and hatches intact.
    @SuppressWarnings("unchecked")
    boolean creative(long deadline) throws Reject {
        validate();
        IStructureElement<?> socket = shape.chipSocket();
        Block casing = null;
        int nativeSockets = Settings.read(job.trigger, Option.HATCH) > 0 ? 20 : 0;
        boolean giant = ColdPreview.EARTH.equals(
            job.target.getClass()
                .getName());
        if (creativePieces == null) creativePieces = shape.parts.iterator();
        int steps = 0;
        while (cursor != null || creativePieces.hasNext()) {
            if (cursor == null) cursor = new TerminalWalk.Cursor(creativePieces.next());
            TerminalWalk.Cursor cur = cursor;
            TerminalWalk.Part piece = cur.part;
            while (cur.index < piece.elements.length) {
                if (giant && steps++ > 0 && System.nanoTime() >= deadline) return false;
                IStructureElement<Object> el = (IStructureElement<Object>) piece.elements[cur.index];
                if (cur.navigate(el)) continue;
                int[] pos = cur.position();
                cur.advance();
                int x = pos[0], y = pos[1], z = pos[2];
                if (x == job.x && y == job.y && z == job.z || el == StructureUtility.isAir()) continue;
                if (!world.blockExists(x, y, z)) throw new Reject("unloaded");
                if (world.getBlock(x, y, z) != Blocks.air) continue;
                if (!world.canMineBlock(actor, x, y, z) || !actor.canPlayerEdit(x, y, z, job.side, job.original))
                    throw new Reject("denied");
                if (world.getTileEntity(x, y, z) != null) throw new Reject("changed");
                if ((cur.index & 127) == 0) validate();
                boolean shell = el == socket && nativeSockets-- <= 0;
                if (shell && casing == null) {
                    casing = shape.chipCasing(el, x, y, z);
                    if (casing == null) throw new Reject("unsupported");
                    validate();
                    if (world.getBlock(x, y, z) != Blocks.air || world.getTileEntity(x, y, z) != null)
                        throw new Reject("changed");
                }
                BlockSnapshot snap = BlockSnapshot.getBlockSnapshot(world, x, y, z);
                if (shell) {
                    job.walk.deferredCheck = true;
                    if (!world.setBlock(x, y, z, casing, 10, 3)) throw new Reject("changed");
                } else el.placeBlock(shape.context, world, x, y, z, job.trigger.copy());
                if (world.getBlock(x, y, z) == Blocks.air) continue;
                if (ForgeEventFactory.onPlayerBlockPlace(actor, snap, ForgeDirection.getOrientation(job.side))
                    .isCanceled()) {
                    snap.restore(true, true);
                    throw new Reject("protected");
                }
            }
            cursor = null;
        }
        if (socket != null) job.validateFinal();
        return true;
    }
}
