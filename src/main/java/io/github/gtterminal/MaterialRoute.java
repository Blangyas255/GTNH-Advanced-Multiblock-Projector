package io.github.gtterminal;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import io.github.gtterminal.UltimateWork.Reject;

/** One return path for a verified maintenance job. All mutation is on the server thread. */
final class MaterialRoute {

    private static final String REFUND = "gtterminal.pendingReturn";
    private final EntityPlayerMP player;
    private final boolean creative, linked;
    private final BoundNetwork me;
    private final Map<Long, Count> need = new LinkedHashMap<>(), back = new LinkedHashMap<>();
    private boolean dirty;

    private static final class Count {

        final ItemStack sample;
        int n;

        Count(ItemStack item) {
            sample = item;
        }
    }

    MaterialRoute(EntityPlayerMP p, ItemStack held) throws Reject {
        player = p;
        creative = p.capabilities.isCreativeMode;
        linked = !creative && Settings.read(held, Option.SOURCE) == 1 && BoundNetwork.linked(held);
        me = linked ? BoundNetwork.open(p, held) : null;
        if (!creative && !reclaim(p)) throw new Reject("pending");
        validate();
    }

    int kind() {
        return creative ? 2 : linked ? 1 : 0;
    }

    BulkPayment returns() throws Reject {
        validate();
        if (!linked || me == null) throw new Reject("network");
        return new BulkPayment(player, me);
    }

    void validate() throws Reject {
        if (linked && (me == null || !me.ready())) throw new Reject("network");
    }

    private static void add(Map<Long, Count> map, ItemStack stack) {
        if (stack == null) return;
        long key = ((long) Item.getIdFromItem(stack.getItem()) << 32) | (stack.getItemDamage() & 0xffffffffL);
        Count count = map.get(key);
        if (count == null) map.put(key, count = new Count(stack));
        count.n++;
    }

    void plan(ItemStack next, ItemStack old) {
        if (creative) return;
        add(need, next);
        add(back, old);
    }

    // A preview is advisory. It never reserves or changes a real inventory.
    void preflight() throws Reject {
        if (creative) return;
        validate();
        ItemStack[] copy = linked ? null
            : Arrays.copyOf(player.inventory.mainInventory, Math.min(36, player.inventory.mainInventory.length));
        for (Count n : need.values()) {
            int available = linked ? me.transfer(n.sample, n.n, false, true) : move(copy, n.sample, n.n, false);
            if (available != n.n) throw new Reject("missing", n.sample.getDisplayName(), n.n - available);
        }
        for (Count n : back.values()) {
            int fits = linked ? me.transfer(n.sample, n.n, true, true) : move(copy, n.sample, n.n, true);
            if (fits != n.n) throw new Reject(linked ? "full" : "space");
        }
    }

    /** Main slots only. Copy on write so a failed simulation never modifies an original stack. */
    static int move(ItemStack[] slots, ItemStack sample, int count, boolean deposit) {
        int left = count, max = Math.min(64, sample.getMaxStackSize());
        for (int pass = 0; pass < (deposit ? 2 : 1) && left > 0; pass++) {
            for (int i = 0; i < Math.min(slots.length, 36) && left > 0; i++) {
                ItemStack here = slots[i];
                if (here == null ? pass == 0
                    : pass != 0 || here.stackSize <= 0 || here.hasTagCompound() || !here.isItemEqual(sample)) continue;
                int amount = here == null ? 0 : here.stackSize;
                int n = Math.min(left, deposit ? max - amount : amount);
                if (n <= 0) continue;
                int total = amount + (deposit ? n : -n);
                slots[i] = total == 0 ? null : sample.copy();
                if (total > 0) slots[i].stackSize = total;
                left -= n;
            }
        }
        return count - left;
    }

    // This method is added by Forge's Entity patch, outside the vanilla compile jar.
    private static final java.lang.reflect.Method DATA = entityData();

    private static java.lang.reflect.Method entityData() {
        try {
            return EntityPlayerMP.class.getMethod("getEntityData");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Forge player data missing", e);
        }
    }

    static NBTTagCompound tags(EntityPlayerMP p) {
        try {
            return (NBTTagCompound) DATA.invoke(p);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static NBTTagCompound persisted(EntityPlayerMP p) {
        NBTTagCompound root = tags(p);
        if (!root.hasKey("PlayerPersisted", 10)) root.setTag("PlayerPersisted", new NBTTagCompound());
        return root.getCompoundTag("PlayerPersisted");
    }

    /** At most one unreturned block, owned by the server-side player, never by the tradeable item. */
    static void hold(EntityPlayerMP p, ItemStack cost) {
        persisted(p).setTag(REFUND, cost.writeToNBT(new NBTTagCompound()));
        p.addChatMessage(new net.minecraft.util.ChatComponentTranslation("gtterminal.work.pending"));
    }

    static boolean reclaim(EntityPlayerMP p) {
        if (!tags(p).hasKey("PlayerPersisted", 10)) return true;
        NBTTagCompound data = persisted(p);
        if (!data.hasKey(REFUND, 10)) return true;
        ItemStack pending = ItemStack.loadItemStackFromNBT(data.getCompoundTag(REFUND));
        if (pending == null || pending.stackSize != 1 || move(p.inventory.mainInventory, pending, 1, true) != 1)
            return false;
        data.removeTag(REFUND);
        p.inventory.markDirty();
        return true;
    }

    /**
     * Called only after the world matches the tentative replacement and protection hooks passed.
     * An exception before acceptance lets the caller restore that cell. A non-null status means
     * this cell is final but the job must stop. Don't retry an ambiguous external transaction.
     */
    String settle(ItemStack next, ItemStack old) throws Reject {
        if (creative) return null;
        if (!linked) {
            ItemStack[] slots = Arrays
                .copyOf(player.inventory.mainInventory, Math.min(36, player.inventory.mainInventory.length));
            if (next != null && move(slots, next, 1, false) != 1) throw new Reject("missing", next.getDisplayName(), 1);
            if (move(slots, old, 1, true) != 1) throw new Reject("space");
            System.arraycopy(slots, 0, player.inventory.mainInventory, 0, slots.length);
            dirty = true;
            return null;
        }
        if (me.transfer(old, 1, true, true) != 1) throw new Reject("full");
        if (next != null && me.transfer(next, 1, false, false) != 1)
            throw new Reject(me.failedDebit() ? "uncertain" : "withdraw");
        if (me.transfer(old, 1, true, false) == 1) return null;
        // An exception may have happened inside an add-on AFTER it stored the item.
        // Fail closed, never automatically pay that same return a second time.
        if (me.failedDebit()) return "uncertain";
        if (next == null) throw new Reject("full");
        // The replacement was paid for. If the destination disappeared during that call,
        // retain the old block, never roll back the paid replacement or duplicate it.
        if (move(player.inventory.mainInventory, old, 1, true) == 1) {
            dirty = true;
            return "returned";
        }
        persisted(player).setTag(REFUND, old.writeToNBT(new NBTTagCompound()));
        return "pending";
    }

    /** Stateful block removal must never recreate a tile from its world metadata. */
    String finishPart(ItemStack old) {
        if (creative) return null;
        if (linked) {
            if (me.transfer(old, 1, true, false) == 1) return null;
            if (me.failedDebit()) return "uncertain";
        }
        if (move(player.inventory.mainInventory, old, 1, true) == 1) {
            dirty = true;
            return linked ? "returned" : null;
        }
        persisted(player).setTag(REFUND, old.writeToNBT(new NBTTagCompound()));
        return "pending";
    }

    void sync() {
        if (!dirty) return;
        dirty = false;
        player.inventory.markDirty();
        player.inventoryContainer.detectAndSendChanges();
    }
}
