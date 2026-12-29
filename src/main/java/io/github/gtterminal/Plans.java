package io.github.gtterminal;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

/**
 * Server-owned, bounded controller preferences. Never store coordinates, cells,
 * payment data, ME links, work modes or third-party NBT in a plan.
 */
final class Plans {

    private static final String BOOK = "gtterminal.planBook", ASK = "gtterminal.requirePlan";
    static final int LIMIT = 24;

    private Plans() {}

    static boolean automatic(ItemStack stack) {
        return !stack.hasTagCompound() || !stack.getTagCompound()
            .getBoolean(ASK);
    }

    static void automatic(ItemStack stack, boolean value) {
        if (!stack.hasTagCompound()) stack.setTagCompound(new NBTTagCompound());
        if (value) stack.getTagCompound()
            .removeTag(ASK);
        else stack.getTagCompound()
            .setBoolean(ASK, true);
        if (stack.getTagCompound()
            .hasNoTags()) stack.setTagCompound(null);
    }

    static int id(TileEntity tile) {
        if (tile == null) return -1;
        try {
            Class<?> gt = Class.forName("gregtech.api.interfaces.tileentity.IGregTechTileEntity");
            if (!gt.isInstance(tile)) return -1;
            return ((Number) gt.getMethod("getMetaTileID")
                .invoke(tile)).intValue();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError other) {
            return -1;
        }
    }

    static NBTTagCompound entry(ItemStack hand, int slot) {
        if (hand == null || slot < 0
            || slot >= LIMIT
            || !hand.hasTagCompound()
            || !hand.getTagCompound()
                .hasKey(BOOK, 10))
            return null;
        NBTTagCompound data = hand.getTagCompound()
            .getCompoundTag(BOOK);
        if (!data.hasKey("p" + slot, 10)) return null;
        return data.getCompoundTag("p" + slot);
    }

    static int index(ItemStack hand, TileEntity tile, Object owner) {
        if (owner == null || hand == null
            || !hand.hasTagCompound()
            || !hand.getTagCompound()
                .hasKey(BOOK, 10))
            return -1;
        int id = id(tile);
        if (id <= 0) return -1;
        for (int i = 0; i < LIMIT; i++) {
            NBTTagCompound plan = entry(hand, i);
            if (plan != null && id == plan.getInteger("id")
                && owner.getClass()
                    .getName()
                    .equals(plan.getString("owner")))
                return i;
        }
        return -1;
    }

    static void store(ItemStack hand, ItemStack config, TileEntity tile, Object owner) {
        if (!Settings.ultimate(hand) || owner == null || Settings.read(config, Option.MODE) > 1) return;
        int id = id(tile);
        if (id <= 0 || id > 32767) return;
        int slot = index(hand, tile, owner);
        if (!hand.hasTagCompound()) hand.setTagCompound(new NBTTagCompound());
        NBTTagCompound root = hand.getTagCompound();
        NBTTagCompound book = root.getCompoundTag(BOOK);
        if (slot < 0) {
            for (int i = 0; i < LIMIT; i++) if (!book.hasKey("p" + i, 10)) {
                slot = i;
                break;
            }
            if (slot < 0) {
                slot = Math.floorMod(book.getInteger("replace"), LIMIT);
                book.setInteger("replace", (slot + 1) % LIMIT);
            }
        }
        int[] values = new int[Option.ALL.length];
        for (Option o : Option.ALL)
            if (o.numeric() || o == Option.HATCH) values[o.ordinal()] = Settings.read(config, o);
        NBTTagCompound plan = new NBTTagCompound();
        plan.setIntArray("values", values);
        plan.setInteger("id", id);
        plan.setInteger("flip", Settings.mirror(config));
        if (Settings.preferred(config) > 0) plan.setInteger("port", Settings.preferred(config));
        plan.setString(
            "owner",
            owner.getClass()
                .getName());
        book.setTag("p" + slot, plan);
        root.setTag(BOOK, book);
    }

    static boolean load(ItemStack hand, int slot) {
        NBTTagCompound data = entry(hand, slot);
        if (data == null) return false;
        int[] values = data.getIntArray("values");
        if (values.length != 16 && values.length != Option.ALL.length) return false;
        for (Option o : Option.ALL) if (o.numeric() || o == Option.HATCH)
            Settings.set(hand, o, o.ordinal() < values.length ? values[o.ordinal()] : o.min);
        Settings.setMirror(hand, data.getInteger("flip"));
        Settings.prefer(hand, data.getInteger("port"));
        return true;
    }

    static void forget(ItemStack hand, int slot) {
        if (entry(hand, slot) == null) return;
        hand.getTagCompound()
            .getCompoundTag(BOOK)
            .removeTag("p" + slot);
    }

    static ItemStack working(ItemStack hand, TileEntity tile, Object machine) {
        ItemStack copy = hand.copy();
        if (Settings.read(hand, Option.MODE) < 2 && load(copy, index(hand, tile, machine))) {
            // The live switch takes precedence on an automatic recall. Explicitly loading
            // a saved plan still restores its switch, as do the manual A/B/C presets.
            Settings.set(copy, Option.HATCH, Settings.read(hand, Option.HATCH));
        }
        return copy;
    }
}
