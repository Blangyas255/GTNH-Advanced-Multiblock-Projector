package io.github.gtterminal;

import java.lang.reflect.Method;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

/**
 * Optional fixed footprints. No registry replacements, scanning by material, crafting
 * recipes, wand actions or progression changes. Only the clicked tile is the anchor.
 */
final class MagicStructure implements ISurvivalConstructable {

    static final String PLATE = "vazkii.botania.common.block.tile.TileTerraPlate";
    static final String BLOOD = "WayofTime.alchemicalWizardry.common.tileEntity.TEAltar";
    static final String MATRIX = "thaumcraft.common.tiles.TileInfusionMatrix";
    private static final String TC = "thaumcraft.common.config.ConfigBlocks";
    private final TileEntity anchor;
    final String id;
    private final IStructureDefinition<TileEntity> model;
    private final int[][] offsets;
    private final Block device, stone;
    private final Method test;

    static boolean accepts(TileEntity te) {
        if (te == null) return false;
        String key = te.getClass()
            .getName();
        return key.equals(PLATE) || key.equals(BLOOD) || key.equals(MATRIX);
    }

    static MagicStructure forTile(TileEntity te) {
        if (!accepts(te)) return null;
        try {
            return new MagicStructure(te);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unsupported) {
            return null;
        }
    }

    private static Block field(String type, String name) throws ReflectiveOperationException {
        Block b = (Block) Class.forName(type)
            .getField(name)
            .get(null);
        if (b == null) throw new IllegalArgumentException(name);
        return b;
    }

    static Blueprint.Spec example(int id) throws ReflectiveOperationException {
        String name = id == -1 ? PLATE : id == -2 ? BLOOD : MATRIX;
        Block b = id == -1 ? field("vazkii.botania.common.block.ModBlocks", "terraPlate")
            : id == -2 ? field("WayofTime.alchemicalWizardry.ModBlocks", "blockAltar") : field(TC, "blockStoneDevice");
        ItemStack s = new ItemStack(b, 1, id == -3 ? 2 : 0);
        if (!(s.getItem() instanceof net.minecraft.item.ItemBlock)) return null;
        TileEntity empty = (TileEntity) Class.forName(name)
            .getConstructor()
            .newInstance();
        return new Blueprint.Spec(s, new MagicStructure(empty), name, id);
    }

    TileEntity context() {
        return anchor;
    }

    @SuppressWarnings("unchecked")
    private MagicStructure(TileEntity te) throws ReflectiveOperationException {
        anchor = te;
        id = te.getClass()
            .getName();
        if (BLOOD.equals(id)) {
            IMultiblockInfoContainer<?> provider = IMultiblockInfoContainer.get(te.getClass());
            if (provider == null) throw new IllegalArgumentException("No registered blood altar");
            Method access = provider.getClass()
                .getDeclaredMethod("structureAltar");
            access.setAccessible(true);
            model = (IStructureDefinition<TileEntity>) access.invoke(provider);
            offsets = (int[][]) Class.forName("WayofTime.alchemicalWizardry.compat.structurelib.AltarStructure")
                .getField("TIER_OFFSET")
                .get(null);
            if (offsets.length != 6 || model == null) throw new IllegalArgumentException("Unknown altar layout");
            test = te.getClass()
                .getMethod("getTier");
            device = stone = null;
        } else if (PLATE.equals(id)) {
            device = null;
            stone = field("vazkii.botania.common.block.ModBlocks", "livingrock");
            // Rows go down. The first array index runs from front to back.
            model = StructureDefinition.<TileEntity>builder()
                .addShape("base", new String[][] { { "   ", "RLR" }, { " ~ ", "LRL" }, { "   ", "RLR" } })
                .addElement('L', StructureUtility.ofBlock(Blocks.lapis_block, 0))
                .addElement('R', StructureUtility.ofBlock(stone, 0))
                .build();
            offsets = new int[][] { { 1, 0, 1 } };
            test = te.getClass()
                .getDeclaredMethod("hasValidPlatform");
            test.setAccessible(true);
        } else {
            device = field(TC, "blockStoneDevice");
            stone = field(TC, "blockCosmeticSolid");
            model = StructureDefinition.<TileEntity>builder()
                .addShape(
                    "base",
                    new String[][] { { "   ", "S S", "B B" }, { " ~ ", "   ", " P " }, { "   ", "S S", "B B" } })
                .addElement('P', StructureUtility.ofBlock(device, 1))
                .addElement('S', StructureUtility.ofBlock(stone, 6))
                .addElement('B', StructureUtility.ofBlock(stone, 7))
                .build();
            offsets = new int[][] { { 1, 0, 1 } };
            test = Class.forName("thaumcraft.common.items.wands.WandManager")
                .getMethod("fitInfusionAltar", World.class, int.class, int.class, int.class);
        }
    }

    private int levels(ItemStack trigger) {
        return offsets.length == 1 ? 1 : Math.min(offsets.length, Math.max(2, trigger.stackSize));
    }

    private String piece(int n) {
        return offsets.length == 1 ? "base" : "tier" + (n + 1);
    }

    private boolean loaded() {
        World w = anchor.getWorldObj();
        int r = BLOOD.equals(id) ? 11 : 1;
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++)
            if (!w.blockExists(anchor.xCoord + x, anchor.yCoord, anchor.zCoord + z)) return false;
        return !anchor.isInvalid() && w.getTileEntity(anchor.xCoord, anchor.yCoord, anchor.zCoord) == anchor;
    }

    boolean busy() {
        try {
            if (anchor.isInvalid()) return true;
            Class<?> type = anchor.getClass();
            switch (id) {
                case PLATE:
                    return ((Number) type.getMethod("getCurrentMana")
                        .invoke(anchor)).intValue() != 0;
                case MATRIX:
                    return type.getField("crafting")
                        .getBoolean(anchor);
                case BLOOD:
                    if ((Boolean) type.getMethod("isActive")
                        .invoke(anchor)
                        || ((Number) type.getMethod("getProgress")
                            .invoke(anchor)).intValue() > 0)
                        return true;
                    if (anchor instanceof IInventory) {
                        IInventory slots = (IInventory) anchor;
                        for (int i = 0; i < slots.getSizeInventory(); i++)
                            if (slots.getStackInSlot(i) != null) return true;
                    }
                    return false;
                default:
                    return true;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            return true;
        }
    }

    boolean activated() throws ReflectiveOperationException {
        return MATRIX.equals(id) && (Boolean) anchor.getClass()
            .getMethod("validLocation")
            .invoke(anchor);
    }

    /**
     * A new Blood Magic altar reports tier zero until its normal periodic check.
     * Ask that same tile to recalculate once after the physical edit. Never force
     * a tier or touch LP, a running recipe, an unloaded neighbour or a preview.
     */
    void afterEdit() {
        if (!BLOOD.equals(id)) return;
        try {
            World w = anchor.getWorldObj();
            if (w == null || w.isRemote || !loaded() || busy()) return;
            Class<?> type = anchor.getClass();
            if (((Number) type.getMethod("getCurrentBlood")
                .invoke(anchor)).intValue() != 0) return;
            type.getMethod("checkAndSetAltar")
                .invoke(anchor);
            anchor.markDirty();
            w.markBlockForUpdate(anchor.xCoord, anchor.yCoord, anchor.zCoord);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unsupported) {
            // Other versions retain their own periodic check.
        }
    }

    int formed() throws ReflectiveOperationException {
        if (!loaded()) return 0;
        if (BLOOD.equals(id)) return Math.min(offsets.length, ((Number) test.invoke(anchor)).intValue());
        if (PLATE.equals(id)) return (Boolean) test.invoke(anchor) ? 1 : 0;
        if (activated()) return 2;
        return (Boolean) test
            .invoke(null, anchor.getWorldObj(), anchor.xCoord - 1, anchor.yCoord - 2, anchor.zCoord - 1) ? 1 : 0;
    }

    java.util.List<TerminalWalk.Part> layout(ItemStack trigger) {
        java.util.List<TerminalWalk.Part> pieces = new java.util.ArrayList<>();
        for (int i = 0; i < levels(trigger); i++) {
            int[] a = offsets[i];
            pieces.add(
                new TerminalWalk.Part(
                    model.getStructureFor(piece(i)),
                    ExtendedFacing.DEFAULT,
                    anchor.xCoord,
                    anchor.yCoord,
                    anchor.zCoord,
                    a[0],
                    a[1],
                    a[2]));
        }
        return pieces;
    }

    boolean capture(Set<TerminalWalk.Part> parts) throws ReflectiveOperationException {
        int n = formed();
        if (n < 1 || (BLOOD.equals(id) && n < 2)) return false;
        int count = BLOOD.equals(id) ? n : 1;
        for (int i = 0; i < count; i++) {
            int[] a = offsets[i];
            parts.add(
                new TerminalWalk.Part(
                    model.getStructureFor(piece(i)),
                    ExtendedFacing.DEFAULT,
                    anchor.xCoord,
                    anchor.yCoord,
                    anchor.zCoord,
                    a[0],
                    a[1],
                    a[2]));
        }
        return !parts.isEmpty();
    }

    /** All coordinates have already come from the anchor's real footprint. */
    boolean knownMaterial(Block b, int meta) {
        if (PLATE.equals(id)) return b == Blocks.lapis_block || b == stone;
        if (MATRIX.equals(id)) return b == stone && (meta == 6 || meta == 7);
        return false;
    }

    ItemStack pillarTop(Block b, int meta, int y) {
        if (!MATRIX.equals(id) || b != device || meta != 4 || y != anchor.yCoord - 1) return null;
        return new ItemStack(stone, 1, 6);
    }

    StructuralPart device(TileEntity at, Block b, int meta) {
        if (!MATRIX.equals(id) || b != device) return null;
        return StructuralPart.thaum(at, b, meta);
    }

    int radius() {
        return BLOOD.equals(id) ? 11 : 1;
    }

    public void construct(ItemStack trigger, boolean hints) {
        if (!hints) {
            if (busy() || !loaded()) return;
            try {
                if (activated()) return;
            } catch (ReflectiveOperationException changed) {
                return;
            }
        }
        for (int i = 0; i < levels(trigger); i++) {
            int[] a = offsets[i];
            model.buildOrHints(
                anchor,
                trigger,
                piece(i),
                anchor.getWorldObj(),
                ExtendedFacing.DEFAULT,
                anchor.xCoord,
                anchor.yCoord,
                anchor.zCoord,
                a[0],
                a[1],
                a[2],
                hints);
        }
    }

    public int survivalConstruct(ItemStack trigger, int budget, ISurvivalBuildEnvironment env) {
        if (busy() || !loaded()) return 0;
        try {
            if (activated()) return -1;
        } catch (ReflectiveOperationException unsupported) {
            return 0;
        }
        int made = 0;
        boolean complete = true;
        for (int i = 0; i < levels(trigger) && made < budget; i++) {
            int[] a = offsets[i];
            int n = model.survivalBuild(
                anchor,
                trigger,
                piece(i),
                anchor.getWorldObj(),
                ExtendedFacing.DEFAULT,
                anchor.xCoord,
                anchor.yCoord,
                anchor.zCoord,
                a[0],
                a[1],
                a[2],
                budget - made,
                env,
                true);
            if (n >= 0) complete = false;
            if (n > 0) made += n;
        }
        return complete ? -1 : made;
    }

    public String[] getStructureDescription(ItemStack trigger) {
        return new String[0];
    }
}
