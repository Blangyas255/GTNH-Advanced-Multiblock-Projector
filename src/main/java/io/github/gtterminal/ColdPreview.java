package io.github.gtterminal;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * A fresh, unregistered GT controller. No world of a player is attached to this object.
 * The lifetime of the dummy is one Guide, including fallback material queries.
 */
@SideOnly(Side.CLIENT)
public final class ColdPreview {

    static final String EARTH = "com.science.gtnl.common.machine.multiblock.GenerationEarthEngine";
    static final int Y = 128;
    final IConstructable machine;
    final World world;
    final ExtendedFacing basis;
    List<TemplatePieces.Piece> pieces;
    private static final ThreadLocal<ColdPreview> ACTIVE = new ThreadLocal<>();
    private final ArrayList<Hint> hints = new ArrayList<>();
    private boolean unresolved, air;

    boolean emptyHint() {
        return air && !unresolved;
    }

    private static final class Hint {

        final int x, y, z;
        final ItemStack item;
        final short[] tint;

        Hint(int x, int y, int z, ItemStack item, short[] tint) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.item = item;
            this.tint = tint;
        }
    }

    private ColdPreview(Blueprint.Spec spec) throws ReflectiveOperationException {
        Class<?> gt = Class.forName("gregtech.api.interfaces.tileentity.IGregTechTileEntity");
        Class<?> meta = Class.forName("gregtech.api.interfaces.metatileentity.IMetaTileEntity");
        TileEntity tile = (TileEntity) Class.forName("gregtech.api.metatileentity.BaseMetaTileEntity")
            .getConstructor()
            .newInstance();
        world = (World) Class.forName("gregtech.common.GTDummyWorld")
            .getConstructor()
            .newInstance();
        world.isRemote = true;
        tile.setWorldObj(world);
        tile.xCoord = 0;
        tile.yCoord = Y;
        tile.zCoord = 0;
        tile.getClass()
            .getMethod("setMetaTileID", short.class)
            .invoke(tile, (short) spec.id);
        Object m = meta.getMethod("newMetaEntity", gt)
            .invoke(spec.example, tile);
        if (!(m instanceof IConstructable) || m == spec.example || m.getClass() != spec.example.getClass())
            throw new IllegalArgumentException();
        Object attached = meta.getMethod("getBaseMetaTileEntity")
            .invoke(m);
        if (attached != null && attached != tile) throw new IllegalArgumentException();
        if (attached == null) meta.getMethod("setBaseMetaTileEntity", gt)
            .invoke(m, tile);
        if (meta.getMethod("getBaseMetaTileEntity")
            .invoke(m) != tile) throw new IllegalArgumentException();
        machine = (IConstructable) m;
        basis = m instanceof IAlignment ? ((IAlignment) m).getExtendedFacing() : ExtendedFacing.DEFAULT;
    }

    static ColdPreview create(Blueprint.Spec spec, ItemStack trigger) {
        if (ACTIVE.get() != null || spec.id <= 0) return null;
        try {
            ColdPreview c = new ColdPreview(spec);
            IStructureDefinition<?> definition = null;
            try {
                Object d = c.machine.getClass()
                    .getMethod("getStructureDefinition")
                    .invoke(c.machine);
                if (d instanceof IStructureDefinition) definition = (IStructureDefinition<?>) d;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError noDefinition) {}
            ACTIVE.set(c);
            try {
                ItemStack query = trigger.copy();
                if (EARTH.equals(spec.name)) com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor
                    .setChannelData(query, "structure_render", 1);
                c.pieces = TemplatePieces.read(c.machine, definition, c.world, query, c.basis, Y);
            } finally {
                ACTIVE.remove();
            }
            return c.pieces != null || !c.hints.isEmpty() ? c : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError | AssertionError unsupported) {
            return null;
        }
    }

    // Some controllers (e.g. the cleanroom) draw blocks directly without named pieces.
    public static boolean block(World w, int x, int y, int z, Block b, int meta, short[] tint) {
        ColdPreview c = ACTIVE.get();
        if (c == null || w != c.world) return false;
        if (b == Blocks.air || b == StructureLibAPI.getBlockHint() && meta == StructureLibAPI.HINT_BLOCK_META_AIR) {
            c.air = true;
            return true;
        }
        c.air = false;
        if (c.hints.size() >= 262144) throw new IllegalArgumentException("Preview limit");
        ItemStack item = Ingredient.worldCost(b, meta);
        if (item == null) c.unresolved = true;
        else c.hints.add(new Hint(x, y - Y, z, item, tint == null ? null : tint.clone()));
        return true;
    }

    public static boolean custom(World w) {
        ColdPreview c = ACTIVE.get();
        if (c == null || w != c.world) return false;
        c.unresolved = true;
        return true;
    }

    boolean drawDirect(PreviewMesh mesh) {
        for (Hint h : hints) {
            net.minecraft.util.IIcon[] faces = PreviewMaterial.icons(h.item);
            if (faces == null) {
                unresolved = true;
                continue;
            }
            PreviewMesh.Cell cell = mesh.put(h.x, h.y, h.z, faces, h.tint, 0);
            if (cell == null) unresolved = true;
            else cell.sample = h.item;
        }
        hints.clear();
        return !unresolved;
    }

    @SuppressWarnings("unchecked")
    ItemStack suggestion(IStructureElement<?> element, int x, int y, int z, ItemStack trigger) {
        if (ACTIVE.get() != null) return null;
        hints.clear();
        unresolved = false;
        air = false;
        ACTIVE.set(this);
        try {
            ((IStructureElement<Object>) element).spawnHint(machine, world, x, y + Y, z, trigger.copy());
            if (!hints.isEmpty()) air = false;
            if (unresolved || hints.size() != 1) return null;
            Hint h = hints.get(0);
            return h.x == x && h.y == y && h.z == z ? h.item : null;
        } catch (RuntimeException | LinkageError | AssertionError ignored) {
            return null;
        } finally {
            ACTIVE.remove();
            hints.clear();
        }
    }
}
