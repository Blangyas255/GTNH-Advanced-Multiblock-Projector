package io.github.gtterminal;

import java.lang.reflect.Field;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;

/**
 * A hint, a world block and a billable item need not share an ID. This read-only
 * helper never authorises removal. No placement, check(), harvest or random drops.
 */
final class Ingredient {

    private Ingredient() {}

    static boolean plain(ItemStack s) {
        return s != null && s.getItem() != null
            && s.stackSize == 1
            && !s.hasTagCompound()
            && Item.getIdFromItem(s.getItem()) > 0
            && s.getItemDamage() >= 0
            && s.getItemDamage() < 32767;
    }

    static int key(ItemStack s) {
        return (Item.getIdFromItem(s.getItem()) << 16) | s.getItemDamage();
    }

    private static final class Nitor {

        static final ItemStack item = read();

        static ItemStack read() {
            try {
                Field f = Class.forName("thaumcraft.common.config.ConfigItems")
                    .getField("itemResource");
                Item i = (Item) f.get(null);
                if (i != null) return new ItemStack(i, 1, 1);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {}
            return null;
        }
    }

    static boolean nitor(Block b, int m) {
        if (b == null || m != 1) return false;
        String type = b.getClass()
            .getName();
        return type.equals("thaumcraft.common.blocks.BlockAiry")
            || type.equals("makeo.gadomancy.common.blocks.BlockNode");
    }

    static boolean slab(Block b, int m) {
        return b != null && m == 8
            && b.getClass()
                .getName()
                .equals("thaumcraft.common.blocks.BlockCosmeticStoneSlab");
    }

    static ItemStack worldCost(Block b, int m) {
        if (b == null || b == Blocks.air || b == StructureLibAPI.getBlockHint() || m < 0 || m > 32766) return null;
        if (nitor(b, m)) return Nitor.item == null ? null : Nitor.item.copy();
        if (slab(b, m)) m = 0;
        Item item = Item.getItemFromBlock(b);
        if (!(item instanceof ItemBlock) || Block.getBlockFromItem(item) != b) return null;
        if ("gregtech.common.blocks.BlockMachines".equals(
            b.getClass()
                .getName()))
            return null;
        if (item.getMetadata(m) != m || (m != 0 && !item.getHasSubtypes())) return null;
        return new ItemStack(item, 1, m);
    }

    static ItemStack cost(ItemStack s) {
        if (!plain(s)) return null;
        if (s.getItem() instanceof ItemBlock) {
            Block b = Block.getBlockFromItem(s.getItem());
            if (b == Blocks.air || b == StructureLibAPI.getBlockHint()) return null;
            if (nitor(b, s.getItemDamage()) || slab(b, s.getItemDamage())) return worldCost(b, s.getItemDamage());
        }
        return s;
    }

    // A chain can contain a list of optional hatches as well as a single default
    // casing. Never use an arbitrary member of the list as a mandatory material.
    @SuppressWarnings("unchecked")
    static ItemStack exact(Object context, IStructureElement<?> element, World world, int x, int y, int z,
        ItemStack trigger, AutoPlaceEnvironment env, Block hint, int meta) {
        if (element == null || context == null || trigger == null || env == null || !world.blockExists(x, y, z))
            return null;
        try {
            IStructureElement.BlocksToPlace choices = ((IStructureElement<Object>) element)
                .getBlocksToPlace(context, world, x, y, z, trigger.copy(), env);
            if (choices == null || choices.getStacks() == null) return null;
            ItemStack selected = null;
            int n = 0;
            for (ItemStack raw : choices.getStacks()) {
                if (++n > 128) return null;
                ItemStack s = cost(raw);
                if (s == null) return null;
                if (hint != null && raw.getItem() instanceof ItemBlock
                    && Block.getBlockFromItem(raw.getItem()) == hint
                    && raw.getItemDamage() == meta) return s.copy();
                if (selected != null && !selected.isItemEqual(s)) return null;
                selected = s;
            }
            return selected == null ? null : selected.copy();
        } catch (RuntimeException | LinkageError incompatible) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static String description(Object context, Object element) {
        if (context != null && element instanceof IStructureElement) try {
            List<String> names = ((IStructureElement<Object>) element).getDescription(context);
            if (names != null && names.size() == 1 && names.get(0) != null) return names.get(0);
        } catch (RuntimeException | LinkageError ignore) {}
        return null;
    }
}
