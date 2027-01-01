package io.github.gtterminal;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChatComponentTranslation;

import io.github.gtterminal.UltimateWork.Reject;

/**
 * A reservation exists for one commit on the server thread only. Simulation never creates credit.
 * Draw exact, powered quantities per variant. Return every known unused unit, including partial
 * withdrawals. A receipt for a temporarily inaccessible destination belongs to the server-side
 * player, never the terminal, GUI or a stack which could be traded or copied.
 */
final class BulkPayment implements AutoCloseable {

    private static final String KEY = "gtterminal.reservationReturn";
    private static final Logger LOG = Logger.getLogger("gtterminal");
    private final EntityPlayerMP player;
    private final BoundNetwork me;
    private final List<Line> lines = new ArrayList<>();
    private boolean closed, unresolved, dirty;

    boolean unresolved() {
        return unresolved;
    }

    static final class Line {

        final ItemStack sample;
        int required, credit, heldBack, fromBag;

        Line(ItemStack original) {
            sample = original.copy();
            sample.stackSize = 1;
        }

        void spend() {
            if (credit <= 0) throw new IllegalStateException("Missing paid block");
            credit--;
        }
    }

    BulkPayment(EntityPlayerMP p, BoundNetwork network) {
        player = p;
        me = network;
    }

    private Line last;

    private static boolean same(Line l, ItemStack s) {
        return l.sample.isItemEqual(s) && ItemStack.areItemStackTagsEqual(l.sample, s);
    }

    Line line(ItemStack sample) {
        if (last != null && same(last, sample)) return last;
        for (int i = 0; i < lines.size(); i++) {
            Line found = lines.get(i);
            if (same(found, sample)) return last = found;
        }
        Line next = new Line(sample);
        lines.add(next);
        return last = next;
    }

    void reserve() throws Reject {
        reserve(false);
    }

    // The regular builder tries the bound grid before looking in the player's 36 main
    // slots. Hatches and beacons use the native visitor, so merely check their fixed
    // cost here. A simulation never earns credit and never touches the actual slots.
    void reserve(boolean allowBag) throws Reject {
        check(allowBag);
        withdraw();
    }

    void check(boolean allowBag) throws Reject {
        if (closed || me == null || !me.ready()) throw new Reject("network");
        ItemStack[] copy = allowBag ? player.inventory.mainInventory.clone() : null;
        for (Line line : lines) {
            if (line.sample.hasTagCompound()) throw new Reject("reserve");
            int total = line.required + line.heldBack;
            if (total == 0) continue;
            int n = me.move(line.sample, total, false, true);
            int local = allowBag && n < total ? MaterialRoute.move(copy, line.sample, total - n, false) : 0;
            if (n + local != total) throw new Reject("missing", line.sample.getDisplayName(), total - n - local);
            line.fromBag = Math.max(0, line.required - n);
        }
    }

    private void withdraw() throws Reject {
        for (Line line : lines) {
            if (line.required == 0) continue;
            int requested = line.required - line.fromBag;
            int local = line.fromBag;
            line.fromBag = 0;
            if (requested > 0) {
                line.credit = me.move(line.sample, requested, false, false);
                if (line.credit != requested) throw new Reject(me.failedDebit() ? "uncertain" : "reserve");
            }
            if (local > 0) {
                line.fromBag = MaterialRoute.move(player.inventory.mainInventory, line.sample, local, false);
                line.credit += line.fromBag;
                dirty |= line.fromBag > 0;
                if (line.fromBag != local) throw new Reject("reserve");
            }
        }
        if (!me.ready()) throw new Reject("network");
    }

    static NBTTagCompound receipt(ItemStack item, int count, BoundNetwork source) {
        NBTTagCompound record = new NBTTagCompound();
        record.setTag("item", item.writeToNBT(new NBTTagCompound()));
        record.setInteger("n", count);
        if (source != null) source.stamp(record);
        return record;
    }

    // Never replay an unacknowledged transfer. Keep it separate from retryable
    // returns, including the original quantity, for manual reconciliation.
    static void uncertain(EntityPlayerMP player, BoundNetwork source, ItemStack item, int count, boolean deposit) {
        NBTTagCompound record = receipt(item, count, source);
        record.setBoolean("deposit", deposit);
        record.setLong("time", System.currentTimeMillis());
        NBTTagCompound root = MaterialRoute.persisted(player);
        String key = "gtterminal.uncertainTransfers";
        NBTTagList records = root.getTagList(key, 10);
        records.appendTag(record);
        root.setTag(key, records);
        LOG.severe("Unconfirmed ME transfer for " + player.getUniqueID() + " " + record);
    }

    private static void message(EntityPlayerMP player, String name, int n) {
        player.addChatMessage(new ChatComponentTranslation("gtterminal.work." + name, n));
    }

    private static int refund(BoundNetwork me, ItemStack item, int count) {
        if (me == null || me.failedDebit() || !me.ready()) return count;
        int returned = me.move(item, count, true, false);
        if (me.failedDebit()) {
            // The provider might have accepted all of the transfer before raising an error.
            // A replay or issuing a second stack here would risk duplication.
            LOG.severe("Storage provider did not acknowledge refund of " + count + " x " + item);
            return -1;
        }
        return count - returned;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        NBTTagList records = new NBTTagList();
        int pending = 0;
        for (Line line : lines) if (line.credit > 0) {
            if (line.fromBag > 0) {
                int put = MaterialRoute
                    .move(player.inventory.mainInventory, line.sample, Math.min(line.credit, line.fromBag), true);
                line.credit -= put;
                dirty |= put > 0;
            }
            if (line.credit <= 0) continue;
            int n = refund(me, line.sample, line.credit);
            line.credit = 0;
            if (n < 0) {
                unresolved = true;
                message(player, "uncertain", 0);
                continue;
            }
            if (n > 0) {
                records.appendTag(receipt(line.sample, n, me));
                pending += n;
            }
        }
        if (dirty) {
            player.inventory.markDirty();
            player.inventoryContainer.detectAndSendChanges();
        }
        if (pending > 0) {
            unresolved = true;
            NBTTagCompound root = MaterialRoute.persisted(player);
            // No new reservation starts until the previous one is empty.
            NBTTagList earlier = root.getTagList(KEY, 10);
            for (int i = 0; i < earlier.tagCount(); i++) records.appendTag(earlier.getCompoundTagAt(i));
            root.setTag(KEY, records);
            message(player, "reservedReturn", pending);
        }
    }

    static boolean reclaim(EntityPlayerMP p, ItemStack held) {
        if (!MaterialRoute.tags(p)
            .hasKey("PlayerPersisted", 10)) return true;
        NBTTagCompound root = MaterialRoute.persisted(p);
        if (!root.hasKey(KEY, 9)) return true;
        NBTTagList records = root.getTagList(KEY, 10);
        BoundNetwork me = BoundNetwork.linked(held) ? BoundNetwork.open(p, held) : null;
        boolean changed = false;
        int claimed = 0;
        while (records.tagCount() > 0) {
            int index = records.tagCount() - 1;
            NBTTagCompound r = records.getCompoundTagAt(index);
            ItemStack item = ItemStack.loadItemStackFromNBT(r.getCompoundTag("item"));
            int n = r.getInteger("n");
            if (item == null || item.hasTagCompound() || item.stackSize != 1 || n <= 0 || n > 1000000) {
                message(p, "uncertain", 0);
                return false;
            }
            int left = me != null && me.destination(r) ? refund(me, item, n) : n;
            if (left < 0) {
                // BoundNetwork already journalled this exact request before returning.
                records.removeTag(index);
                message(p, "uncertain", 0);
                return false;
            }
            if (left > 0) {
                int local = MaterialRoute.move(p.inventory.mainInventory, item, left, true);
                changed |= local > 0;
                left -= local;
            }
            claimed += n - left;
            if (left == 0) records.removeTag(index);
            else {
                r.setInteger("n", left);
                message(p, "reservedReturn", left);
                break;
            }
        }
        if (changed) {
            p.inventory.markDirty();
            p.inventoryContainer.detectAndSendChanges();
        }
        if (claimed > 0) message(p, "recoveredBatch", claimed);
        if (records.tagCount() > 0) return false;
        root.removeTag(KEY);
        return claimed == 0;
    }
}
