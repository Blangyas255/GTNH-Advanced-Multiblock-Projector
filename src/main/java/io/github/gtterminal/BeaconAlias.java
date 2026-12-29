package io.github.gtterminal;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

/** Only for GTNL's vanilla beacon letter. Et Futurum upgrades this tile in place on its first tick. */
public final class BeaconAlias implements IStructureElement<Object> {

    private final IStructureElement<Object> original;

    private BeaconAlias(IStructureElement<Object> element) {
        original = element;
    }

    // Don't change another mod's custom elements or other revisions with a different K binding.
    public static IStructureElement<Object> adapt(IStructureElement<Object> element) {
        if (element == null || element.getClass() != StructureUtility.ofBlockAnyMeta(Blocks.beacon)
            .getClass()) return element;
        try {
            BlocksToPlace plan = element.getBlocksToPlace(null, null, 0, 0, 0, null, null);
            if (plan == null || plan.getStacks() == null) return element;
            java.util.Iterator<ItemStack> it = plan.getStacks()
                .iterator();
            if (!it.hasNext()) return element;
            ItemStack s = it.next();
            if (s == null || it.hasNext() || Block.getBlockFromItem(s.getItem()) != Blocks.beacon) return element;
            return new BeaconAlias(element);
        } catch (RuntimeException | LinkageError changed) {
            return element;
        }
    }

    public static boolean converted(World w, int x, int y, int z) {
        Block b = w.getBlock(x, y, z);
        return b != null && "ganymedes01.etfuturum.blocks.BlockNewBeacon".equals(
            b.getClass()
                .getName())
            && w.getBlockMetadata(x, y, z) == 0
            && w.getTileEntity(x, y, z) instanceof TileEntityBeacon;
    }

    public boolean check(Object t, World w, int x, int y, int z) {
        return original.check(t, w, x, y, z) || converted(w, x, y, z);
    }

    public boolean couldBeValid(Object t, World w, int x, int y, int z, ItemStack trigger) {
        return converted(w, x, y, z) || original.couldBeValid(t, w, x, y, z, trigger);
    }

    public boolean spawnHint(Object t, World w, int x, int y, int z, ItemStack trigger) {
        return original.spawnHint(t, w, x, y, z, trigger);
    }

    public boolean placeBlock(Object t, World w, int x, int y, int z, ItemStack trigger) {
        return converted(w, x, y, z) || original.placeBlock(t, w, x, y, z, trigger);
    }

    public BlocksToPlace getBlocksToPlace(Object t, World w, int x, int y, int z, ItemStack trigger,
        AutoPlaceEnvironment env) {
        return original.getBlocksToPlace(t, w, x, y, z, trigger, env);
    }

    public PlaceResult survivalPlaceBlock(Object t, World w, int x, int y, int z, ItemStack trigger,
        AutoPlaceEnvironment env) {
        return converted(w, x, y, z) ? PlaceResult.SKIP : original.survivalPlaceBlock(t, w, x, y, z, trigger, env);
    }

    public java.util.List<String> getDescription(Object t) {
        return original.getDescription(t);
    }
}
