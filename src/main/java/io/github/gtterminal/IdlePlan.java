package io.github.gtterminal;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.FakePlayer;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;

/**
 * Read-only look-ahead for whatever controller the server resolves. Storage is
 * bounded server-wide. All entries share the menu's time budget. No tickets,
 * inventory reservations, simulation clicks or structure checks on a hover.
 */
final class IdlePlan {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final boolean ENABLED = !Boolean.getBoolean("gtterminal.disableLookAhead");
    private static final long LIFE = 25000000000L;
    private static final int LIMIT = 4;
    private final LinkedHashMap<EntityPlayerMP, Slot> slots = new LinkedHashMap<>();
    private final Map<EntityPlayerMP, Long> cooldown = new java.util.WeakHashMap<>();

    private static final class Slot {

        final BuildManager.Job job;
        final long expires = System.nanoTime() + LIFE;
        int wait;

        Slot(BuildManager.Job j, boolean removed) {
            job = j;
            wait = removed ? 3 : 0;
        }

        void release() {
            if (job.prepared != null) job.prepared.discard();
        }
    }

    boolean candidate(EntityPlayerMP p, ItemStack held) {
        if (!ENABLED || p instanceof FakePlayer
            || p.worldObj.isRemote
            || !p.capabilities.allowEdit
            || p.openContainer != p.inventoryContainer
            || held != p.getHeldItem()
            || !Settings.ultimate(held)
            || Settings.read(held, Option.MODE) != 0
            || !AdvancedTerminal.BUILDS.lookAheadAllowed()) return false;
        Long until = cooldown.get(p);
        return until == null || System.nanoTime() >= until;
    }

    void offer(EntityPlayerMP p, ItemStack hand, TileEntity tile, int side, boolean afterRemoval) {
        if (!candidate(p, hand) || tile == null
            || tile.isInvalid()
            || side < 0
            || side > 5
            || tile.getWorldObj() != p.worldObj) return;
        try {
            Slot old = slots.get(p);
            if (old != null && !afterRemoval && old.job.tile == tile && old.job.valid(p)) return;
            IConstructable machine = BuildManager.resolve(tile, side);
            if (!PreparedStructure.supported(machine)) return;
            BuildManager.Job j = new BuildManager.Job(p, hand, tile, side, machine, Plans.working(hand, tile, machine));
            if (!j.valid(p) || j.busy()) return;
            // Avoid retaining several copies of large per-cell snapshots at once.
            if (old != null) drop(p);
            while (slots.size() >= LIMIT) drop(
                slots.keySet()
                    .iterator()
                    .next());
            slots.put(p, new Slot(j, afterRemoval));
        } catch (RuntimeException | LinkageError e) {
            failed(p, e);
        }
    }

    BuildManager.Job peek(EntityPlayerMP p) {
        Slot s = slots.get(p);
        return s == null ? null : s.job;
    }

    void drop(EntityPlayerMP owner) {
        if (owner == null) {
            clear();
            return;
        }
        cooldown.remove(owner);
        Slot old = slots.remove(owner);
        if (old != null) old.release();
    }

    void clear() {
        for (Slot s : slots.values()) s.release();
        slots.clear();
        cooldown.clear();
    }

    private void failed(EntityPlayerMP p, Throwable problem) {
        drop(p);
        cooldown.put(p, System.nanoTime() + 5000000000L);
        LOG.log(Level.FINE, "Skipped controller look-ahead", problem);
    }

    // Rotate through players, not machine types, and compile at most one slice.
    void idle(BuildManager manager) {
        if (slots.isEmpty() || !manager.lookAheadAllowed()) return;
        int left = slots.size();
        while (left-- > 0 && !slots.isEmpty()) {
            Iterator<Slot> it = slots.values()
                .iterator();
            Slot s = it.next();
            it.remove();
            BuildManager.Job j = s.job;
            EntityPlayerMP p = j.actor;
            try {
                if (System.nanoTime() > s.expires || !j.valid(p) || j.busy()) {
                    s.release();
                    continue;
                }
                slots.put(p, s);
                if (s.wait > 0) {
                    s.wait--;
                    continue;
                }
                if (j.prepared == null) {
                    if (j.simpleBulk) {
                        boolean another = false;
                        for (Slot slot : slots.values())
                            if (slot != s && slot.job.simpleBulk && slot.job.prepared != null) {
                                another = true;
                                break;
                            }
                        if (another) continue;
                    }
                    j.prepared = new PreparedStructure(p, j.tile, j.target, j.trigger);
                }
                if (j.prepared.done()) continue;
                manager.prepareMenu(j.prepared);
                if (j.prepared.done() && (!j.prepared.usable() || j.prepared.plannedCells() == 0)) {
                    drop(p);
                    cooldown.put(p, System.nanoTime() + 3000000000L);
                }
                return;
            } catch (RuntimeException | LinkageError e) {
                if (!slots.containsKey(p)) s.release();
                failed(p, e);
            }
        }
    }

    PreparedStructure take(EntityPlayerMP p, TileEntity base, Object owner, ItemStack trigger) {
        Slot s = slots.get(p);
        if (s == null) return null;
        BuildManager.Job j = s.job;
        try {
            PreparedStructure plan = j.prepared;
            if (plan != null && System.nanoTime() <= s.expires
                && j.slot == p.inventory.currentItem
                && (!plan.done() || plan.usable())
                && plan.matches(p, base, owner, trigger)) {
                j.prepared = null;
                LOG.fine("Reusing terminal look-ahead");
                return plan;
            }
            return null;
        } finally {
            drop(p);
        }
    }
}
