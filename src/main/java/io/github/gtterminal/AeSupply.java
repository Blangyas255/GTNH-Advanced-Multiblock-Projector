package io.github.gtterminal;

import java.util.Collections;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Predicate;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;

import com.gtnewhorizon.structurelib.structure.IItemSource;
import com.gtnewhorizon.structurelib.util.InventoryUtility;
import com.gtnewhorizon.structurelib.util.ItemStackPredicate;
import com.gtnewhorizon.structurelib.util.ItemStackPredicate.NBTMode;

/** One server-side survival construction pass. Never share between ticks or players. */
final class AeSupply implements IItemSource, AutoCloseable {

    interface Direct {

        // null means unavailable. An ambiguous debit must stop, never charge another source.
        Boolean takeOne(ItemStack stack, boolean simulate);

        ItemStack takeOne(Predicate<ItemStack> filter, boolean simulate);

        boolean failedDebit();
    }

    private final EntityPlayer player;
    private final IItemSource extended;
    private final Direct direct;
    private boolean dirty, syncDeferred;
    private int consumed;
    private Object[] machines;
    private ItemStack preferred;
    private Class<?> port;
    private net.minecraft.item.Item gt;

    void configure(ItemStack trigger) {
        if (!TerminalItem.skipPorts(trigger)) {
            preferred = Settings.port(Settings.preferred(trigger));
            return;
        }
        try {
            Class<?> api = Class.forName("gregtech.api.GregTechAPI");
            machines = (Object[]) api.getField("METATILEENTITIES")
                .get(null);
            port = Class.forName("gregtech.api.metatileentity.implementations.MTEHatch");
            gt = net.minecraft.item.Item.getItemFromBlock(
                (net.minecraft.block.Block) api.getField("sBlockMachines")
                    .get(null));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            gt = null;
        }
    }

    private boolean disallowed(ItemStack stack) {
        if (gt == null || stack == null || stack.getItem() != gt) return false;
        int i = stack.getItemDamage();
        return i > 0 && i < machines.length && port.isInstance(machines[i]);
    }

    private Predicate<ItemStack> sourceFilter, wrapped;

    private Predicate<ItemStack> filter(Predicate<ItemStack> original) {
        if (gt == null) return original;
        if (sourceFilter != original) {
            sourceFilter = original;
            wrapped = stack -> !disallowed(stack) && original.test(stack);
        }
        return wrapped;
    }

    private boolean visiting, failedDebit;
    private ItemStack probe;
    private int probeMeta;
    private Object probeItem;
    private Predicate<ItemStack> previousFilter;
    private ItemStack candidate;

    private AeSupply(EntityPlayerMP player, boolean extended, Direct direct) {
        this.player = player;
        this.extended = extended ? IItemSource.fromPlayer(player) : null;
        this.direct = extended ? direct : null;
    }

    static AeSupply create(EntityPlayerMP player, boolean extended) {
        return new AeSupply(player, extended, null);
    }

    static AeSupply create(EntityPlayerMP player, boolean extended, Direct direct) {
        return new AeSupply(player, extended, direct);
    }

    /** Items actually removed in this pass, independent of the controller's return code. */
    int consumed() {
        return consumed;
    }

    void beginElement() {
        visiting = true;
        probe = null;
    }

    void endElement() {
        visiting = false;
        probe = null;
    }

    boolean failedDebit() {
        return failedDebit;
    }

    boolean deferPlayerSync(Object inventory) {
        if (!visiting || extended == null || inventory != player.inventory) return false;
        syncDeferred = true;
        return true;
    }

    @Override
    public boolean takeOne(ItemStack stack, boolean simulate) {
        if (stack == null || stack.getItem() == null || stack.stackSize != 1) throw new IllegalArgumentException();
        if (disallowed(stack)) return false;
        // Preserve the native indexed lookup. Passing a generic predicate here would make
        // StructureCompat enumerate the ME network for every casing and every coil.
        // ofBlock asks twice about precisely the same unchanged stack before attempting placement.
        // Reuse only this adjacent probe, never a withdrawal, and never across world positions.
        if (simulate && stack == probe
            && stack.getItem() == probeItem
            && !stack.hasTagCompound()
            && stack.getItemDamage() == probeMeta) {
            probe = null;
            return true;
        }
        probe = null;
        boolean found;
        if (extended != null) {
            Boolean remote = direct == null ? null : direct.takeOne(stack, simulate);
            found = remote == null ? extended.takeOne(stack, simulate) : remote.booleanValue();
            if (!simulate && found) consumed++;
            if (visiting && found && simulate && !stack.hasTagCompound()) {
                probe = stack;
                probeMeta = stack.getItemDamage();
                probeItem = stack.getItem();
            }
        } else found = findLocal(ItemStackPredicate.from(stack, NBTMode.EXACT), simulate, false) != null;
        if (!simulate && !found) failedDebit = true;
        return found;
    }

    @Override
    public ItemStack takeOne(Predicate<ItemStack> predicate, boolean simulate) {
        probe = null;
        if (predicate == null) throw new IllegalArgumentException();
        // An offered hatch is a preference, not permission. The live machine's own
        // predicate must accept it and the original item source must actually pay.
        if (preferred != null && predicate.test(preferred.copy()) && takeOne(preferred.copy(), true)) {
            if (simulate || takeOne(preferred.copy(), false)) return preferred.copy();
            return null;
        }
        predicate = filter(predicate);
        if (extended == null) return findLocal(predicate, simulate, true);
        if (direct != null) {
            ItemStack remote = direct.takeOne(predicate, simulate);
            if (direct.failedDebit()) {
                failedDebit = true;
                return null;
            }
            if (remote != null) {
                if (!simulate) consumed++;
                return remote;
            }
        }

        // A repeated filter (e.g. simulate then commit) may reuse the item type, never
        // the result. Run the filter again and let the original providers check stock,
        // access, range and power on every actual withdrawal.
        if (candidate != null && previousFilter == predicate
            && predicate.test(candidate)
            && extended.takeOne(candidate, simulate)) {
            if (!simulate) consumed++;
            return candidate.copy();
        }
        ItemStack result = extended.takeOne(predicate, simulate);
        if (!simulate && result != null) consumed++;
        previousFilter = predicate;
        candidate = result == null ? null : result.copy();
        return result;
    }

    private ItemStack findLocal(Predicate<ItemStack> predicate, boolean simulate, boolean returnCopy) {
        InventoryPlayer inventory = player.inventory;
        ItemStack[] slots = inventory.mainInventory;
        // Backhand adds its offhand at index 36. The normal hotbar and backpack end at 35.
        for (int i = 0, end = Math.min(36, slots.length); i < end; i++) {
            ItemStack stack = slots[i];
            if (stack == null || stack.stackSize <= 0 || stack.getItem() == null || !predicate.test(stack)) continue;
            ItemStack result = stack;
            if (returnCopy) {
                result = stack.copy();
                result.stackSize = 1;
            }
            if (!simulate) {
                if (stack.stackSize == 1) inventory.setInventorySlotContents(i, null);
                else stack.stackSize--;
                dirty = true;
                consumed++;
            }
            return result;
        }
        return null;
    }

    @Override
    public Map<ItemStack, Integer> take(Predicate<ItemStack> predicate, boolean simulate, int count) {
        probe = null;
        if (count <= 0) return Collections.emptyMap();
        predicate = filter(predicate);
        // fromInventory() would include armor and still recurse into storage items.
        Map<ItemStack, Integer> taken = extended != null ? extended.take(predicate, simulate, count)
            : InventoryUtility
                .takeFromInventory(() -> new MainSlots(player.inventory), predicate, simulate, count, false);
        if (!simulate && !taken.isEmpty()) {
            if (extended == null) dirty = true;
            consumed += total(taken);
        }
        return taken;
    }

    @Override
    public boolean takeAll(ItemStack stack, boolean simulate) {
        probe = null;
        if (stack == null || stack.getItem() == null || stack.stackSize <= 0) throw new IllegalArgumentException();
        if (disallowed(stack)) return false;
        if (stack.stackSize == 1) return takeOne(stack, simulate);
        if (extended == null) return IItemSource.super.takeAll(stack, simulate);
        // Native exact extraction may take a partial amount. Check availability first.
        boolean available = extended.takeAll(stack, true);
        if (!available || simulate) return available;
        int wanted = stack.stackSize;
        int taken = InventoryUtility.takeFromInventory((EntityPlayerMP) player, stack, false);
        consumed += taken;
        return taken == wanted;
    }

    @Override
    public boolean takeAll(Predicate<ItemStack> predicate, boolean simulate, int count) {
        if (count <= 0) return count == 0;
        if (count == 1) return takeOne(predicate, simulate) != null;
        // StructureLib's default predicate overload repeats a whole search even for a simulation.
        if (total(take(predicate, true, count)) != count) return false;
        return simulate || total(take(predicate, false, count)) == count;
    }

    private static int total(Map<ItemStack, Integer> stacks) {
        int sum = 0;
        for (int n : stacks.values()) sum += n;
        return sum;
    }

    @Override
    public void close() {
        // Debit immediately, but sync once, including when a controller throws mid-build.
        // Only coalesce updates of the player's own inventory container. Drive,
        // power, storage cell and other provider updates still run immediately.
        if (dirty) {
            player.inventory.markDirty();
        }
        if (dirty || syncDeferred) {
            dirty = syncDeferred = false;
            player.inventoryContainer.detectAndSendChanges();
        }
    }

    /** InventoryUtility removes exhausted stacks through Iterator.remove(). */
    private static final class MainSlots implements Iterator<ItemStack> {

        private final InventoryPlayer inventory;
        private int next;
        private int last = -1;

        MainSlots(InventoryPlayer inventory) {
            this.inventory = inventory;
        }

        @Override
        public boolean hasNext() {
            // Backhand extends mainInventory with an offhand slot in GTNH 2.9.3.
            return next < Math.min(36, inventory.mainInventory.length);
        }

        @Override
        public ItemStack next() {
            if (!hasNext()) throw new NoSuchElementException();
            last = next++;
            return inventory.mainInventory[last];
        }

        @Override
        public void remove() {
            if (last < 0) throw new IllegalStateException();
            inventory.setInventorySlotContents(last, null);
            last = -1;
        }
    }
}
