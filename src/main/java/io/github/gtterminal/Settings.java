package io.github.gtterminal;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;

final class Settings {

    private static final String PREFIX = "gtterminal.";
    // GregTech5U coil metadata is not in tier order. E.g. HSS-S uses metadata 9.
    private static final int[] TIER_BY_META = { 1, 2, 3, 4, 5, 7, 8, 10, 11, 6, 9, 12, 13, 14 };

    static boolean ultimate(ItemStack item) {
        return item != null && item.getItem() instanceof TerminalItem && item.getItem() == AdvancedTerminal.ultimate;
    }

    static int preferred(ItemStack item) {
        if (item == null || !item.hasTagCompound()) return 0;
        int id = item.getTagCompound()
            .getInteger(PREFIX + "port");
        return id > 0 && id < 32767 ? id : 0;
    }

    static void prefer(ItemStack item, int id) {
        if (id > 0 && id < 32767) {
            if (!item.hasTagCompound()) item.setTagCompound(new NBTTagCompound());
            item.getTagCompound()
                .setInteger(PREFIX + "port", id);
        } else if (item.hasTagCompound()) item.getTagCompound()
            .removeTag(PREFIX + "port");
    }

    static ItemStack port(int id) {
        if (id <= 0 || id >= 32767) return null;
        try {
            Class<?> gt = Class.forName("gregtech.api.GregTechAPI");
            Object[] registry = (Object[]) gt.getField("METATILEENTITIES")
                .get(null);
            if (id >= registry.length || !Class.forName("gregtech.api.metatileentity.implementations.MTEHatch")
                .isInstance(registry[id])) return null;
            return new ItemStack(
                (Block) gt.getField("sBlockMachines")
                    .get(null),
                1,
                id);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    static int mirror(ItemStack item) {
        if (!ultimate(item) || !item.hasTagCompound()) return 0;
        int n = item.getTagCompound()
            .getInteger(PREFIX + "mirror");
        return n == 1 || n == 2 ? n : 0;
    }

    static com.gtnewhorizon.structurelib.alignment.enumerable.Flip flip(ItemStack item) {
        int n = mirror(item);
        return n == 0 ? null
            : n == 1 ? com.gtnewhorizon.structurelib.alignment.enumerable.Flip.HORIZONTAL
                : com.gtnewhorizon.structurelib.alignment.enumerable.Flip.NONE;
    }

    static void setMirror(ItemStack item, int n) {
        if (!ultimate(item)) return;
        if (!item.hasTagCompound()) item.setTagCompound(new NBTTagCompound());
        if (n == 1 || n == 2) item.getTagCompound()
            .setInteger(PREFIX + "mirror", n);
        else item.getTagCompound()
            .removeTag(PREFIX + "mirror");
        if (item.getTagCompound()
            .hasNoTags()) item.setTagCompound(null);
    }

    static int read(ItemStack item, Option option) {
        if (option.channel) {
            if (!ChannelDataAccessor.hasSubChannel(item, option.key)) return 0;
            return option == Option.HATCH ? 1 : option.clamp(ChannelDataAccessor.getChannelData(item, option.key));
        }
        return item.hasTagCompound() ? option.clamp(
            item.getTagCompound()
                .getInteger(PREFIX + option.key),
            option == Option.MASTER && ultimate(item)) : option.min;
    }

    static void set(ItemStack item, Option option, int value) {
        int n = option.clamp(value, option == Option.MASTER && ultimate(item));
        if (option.channel) {
            if (n == 0) ChannelDataAccessor.unsetChannelData(item, option.key);
            else ChannelDataAccessor.setChannelData(item, option.key, n);
        } else if (n == option.min) {
            if (!item.hasTagCompound()) return;
            item.getTagCompound()
                .removeTag(PREFIX + option.key);
            if (item.getTagCompound()
                .hasNoTags()) item.setTagCompound(null);
        } else {
            if (!item.hasTagCompound()) item.setTagCompound(new NBTTagCompound());
            item.getTagCompound()
                .setInteger(PREFIX + option.key, n);
        }
    }

    static ItemStack trigger(ItemStack hand, EntityPlayer player) {
        return trigger(hand, player.inventory.mainInventory);
    }

    static ItemStack trigger(ItemStack hand, ItemStack[] inventory) {
        ItemStack copy = hand.copy();
        // StructureLib duplicates triggers during traversal. Keep saved profiles on the tool.
        if (copy.hasTagCompound()) {
            NBTTagCompound root = copy.getTagCompound();
            root.removeTag(PREFIX + "planBook");
            root.removeTag(Blueprint.KEY);
            root.removeTag(PREFIX + "requirePlan");
            for (int i = 0; i < 3; i++) root.removeTag(PREFIX + "config" + i);
        }
        copy.stackSize = read(hand, Option.MASTER);
        // Keep all user-defined channels, clamping only those edited here.
        for (Option option : Option.ALL) {
            if (option.channel && ChannelDataAccessor.hasSubChannel(copy, option.key))
                set(copy, option, read(hand, option));
        }
        if (read(copy, Option.COIL) == 0) {
            int tier = autoCoil(inventory);
            if (tier > 0) set(copy, Option.COIL, tier);
        }
        return copy;
    }

    // This GTNL layout checks the presence of an indicator even in survivalConstruct().
    // Scope the default to the temporary trigger, never a saved preset or another controller.
    static void forController(ItemStack trigger, Object target) {
        if (target == null) return;
        switch (target.getClass()
            .getName()) {
            case "tectech.thing.metaTileEntity.multi.MTEEyeOfHarmony":
            case "com.science.gtnl.common.machine.multiblock.RealArtificialStar":
                defaults(trigger, "time_dilation", "spacetime_compression", "stabilisation");
                break;
            case StructureMaterials.TOWER:
                defaults(trigger, "essentia_cell");
                break;
            case "com.newmaa.othtech.common.machine.OTESunFactory":
                defaults(trigger, "glass", "sfg");
                break;
            case "com.gtnh.processingplus.machines.MTE_CAC":
                defaults(trigger, "glass", "solenoid");
                break;
            case "com.science.gtnl.common.machine.multiblock.LapotronChip":
                defaults(trigger, "machine_casing", "height", "length");
                // fall through
            case ColdPreview.EARTH:
            case "com.science.gtnl.common.machine.multiblock.LibraryOfRuina":
            case "com.science.gtnl.common.machine.multiblock.wireless.TreeDiagram":
                if (!ChannelDataAccessor.hasSubChannel(trigger, "structure_render"))
                    ChannelDataAccessor.setChannelData(trigger, "structure_render", 1);
        }
    }

    // Match StructureLib's own numerical fallback without repeating the missing-channel
    // warning every time a large build is resumed. Never infer a flag or save these values.
    private static void defaults(ItemStack trigger, String... keys) {
        for (String key : keys) if (!ChannelDataAccessor.hasSubChannel(trigger, key))
            ChannelDataAccessor.setChannelData(trigger, key, trigger.stackSize);
    }

    static int autoCoil(ItemStack[] slots) {
        int[] totals = new int[15];
        // Do not infer the tier from Backhand's additional offhand slot.
        for (int i = 0; i < Math.min(36, slots.length); i++) {
            ItemStack stack = slots[i];
            if (stack == null || stack.stackSize < 1 || !(stack.getItem() instanceof ItemBlock)) continue;
            Block block = Block.getBlockFromItem(stack.getItem());
            if (block == null || !block.getClass()
                .getName()
                .equals("gregtech.common.blocks.BlockCasings5")) continue;
            int meta = stack.getItemDamage();
            if (meta >= 0 && meta < TIER_BY_META.length) totals[TIER_BY_META[meta]] += stack.stackSize;
        }
        int best = 0;
        for (int tier = 1; tier <= 14; tier++) if (totals[tier] > totals[best]) best = tier;
        return best;
    }

    private Settings() {}
}
