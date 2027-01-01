package io.github.gtterminal;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.BlockEvent;

import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import io.github.gtterminal.MaintenanceTiming.Phase;

/** Per-server scheduler. The client never supplies a position list or a refund. */
public final class UltimateWork {

    private static final String MULTI = "gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase";
    private static final String GOD = "tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods";
    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final Map<EntityPlayerMP, UltimateWork> JOBS = new LinkedHashMap<>();
    private static final Map<UUID, Resume> SAVED = new LinkedHashMap<>();
    private static volatile UltimateWork capture;
    private static UltimateWork running;

    /** Observer only. Never change the native visitor, predicate result, or block placement. */
    public static void observe(IStructureElement<?>[] elements, World w, ExtendedFacing facing, int x, int y, int z,
        int a, int b, int c, IStructureWalker<?> visitor) {
        UltimateWork job = capture;
        if (job == null || job.thread != Thread.currentThread()
            || job.world != w
            || job.tile.xCoord != x
            || job.tile.yCoord != y
            || job.tile.zCoord != z
            || visitor == null
            || !(MULTI + "$StructureCenterWalker").equals(
                visitor.getClass()
                    .getName()))
            return;
        job.parts.add(new TerminalWalk.Part(elements, facing, x, y, z, a, b, c));
    }

    static boolean occupied(TileEntity tile) {
        if (running != null && running.tile == tile) return true;
        for (UltimateWork other : JOBS.values()) if (other.tile == tile) return true;
        return false;
    }

    static boolean pending() {
        return !JOBS.isEmpty();
    }

    static boolean applying() {
        return JOBS.size() == 1 && JOBS.values()
            .iterator()
            .next().phase == Phase.APPLY;
    }

    static boolean pending(EntityPlayerMP p) {
        return JOBS.containsKey(p) || (running != null && running.p == p);
    }

    static void clear() {
        for (UltimateWork job : JOBS.values()) job.flush();
        JOBS.clear();
        SAVED.clear();
        LEFT.clear();
        ChipCheck.clear();
        running = null;
        capture = null;
    }

    static void cancel(EntityPlayerMP p) {
        if (running != null && running.p == p) running.aborted = true;
        UltimateWork old = JOBS.remove(p);
        if (old != null) old.pause();
    }

    static void start(EntityPlayerMP p, ItemStack hand, TileEntity tile, int side, IConstructable machine, int mode,
        ItemStack config) {
        if (pending(p) || occupied(tile) || p instanceof FakePlayer || p.worldObj.isRemote) return;
        try {
            UltimateWork job = new UltimateWork(p, hand, tile, side, machine, mode, config);
            job.guard();
            JOBS.put(p, job);
            tell(p, "scanning");
        } catch (Reject e) {
            p.addChatMessage(e.message);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            LOG.log(Level.WARNING, "Could not prepare terminal operation", e);
            tell(p, "failed");
        }
    }

    static void tick(long end) {
        int left = JOBS.size();
        while (left-- > 0 && !JOBS.isEmpty() && System.nanoTime() < end) {
            Iterator<UltimateWork> it = JOBS.values()
                .iterator();
            UltimateWork job = it.next();
            it.remove();
            running = job;
            boolean more = false;
            try {
                long now = System.nanoTime();
                long slice = now + Math.max(0, (end - now) / (left + 1));
                // Do not extend the shared allowance or run another player's job early.
                // All phases, including APPLY, still pass step()'s live checks individually.
                // Only commit a requeue after the entire slice returns normally.
                // A later phase can reject after an earlier one returned true.
                Phase before;
                boolean keep;
                do {
                    before = job.phase;
                    keep = job.step(slice);
                } while (keep && !job.aborted
                    && job.quick
                    && left == 0
                    && JOBS.isEmpty()
                    && MaintenanceTiming.continueNow(before, job.phase, job.reviewed, job.burst)
                    && slice - System.nanoTime() > 500000L);
                // A synchronous listener can cancel even on the final notification,
                // after the last per-cell live check but before the FINISH phase.
                if (job.aborted) job.pause();
                else more = keep;
            } catch (Reject denied) {
                job.p.addChatMessage(denied.message);
                job.pause();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                LOG.log(Level.WARNING, "Terminal operation stopped", failure);
                tell(job.p, "failed");
                job.pause();
            } finally {
                running = null;
                capture = null;
                if (!more || job.aborted) job.flush();
                job.route.sync();
            }
            if (more && !job.aborted) JOBS.put(job.p, job);
        }
    }

    static int[] review(EntityPlayerMP p, TileEntity tile) {
        UltimateWork job = JOBS.get(p);
        if (job == null && running != null && running.p == p) job = running;
        if (job == null || job.tile != tile || job.phase != Phase.REVIEW) return null;
        int[] data = new int[8 + 64 * 6 + 6];
        System.arraycopy(job.retained, 0, data, 8 + 64 * 6, 6);
        data[0] = job.changes.size() - job.index;
        data[1] = job.shared;
        data[2] = job.route.kind();
        data[3] = job.partial ? 5 : job.mode;
        data[5] = job.ports.size();
        data[6] = job.unsafe;
        for (int i = job.index; i < job.changes.size(); i++) record(data, job.changes.get(i));
        data[7] = data[4];
        for (Change hatch : job.ports) record(data, hatch);
        return data;
    }

    private static void record(int[] data, Change c) {
        int f = net.minecraft.item.Item.getIdFromItem(c.old.getItem()), meta = c.old.getItemDamage();
        int t = c.target == null ? 0 : net.minecraft.item.Item.getIdFromItem(c.target.getItem());
        for (int j = data[7]; j < 64; j++) {
            int k = 8 + 6 * j;
            if (data[k] != 0 && (data[k] != f || data[k + 1] != meta || data[k + 2] != t || data[k + 3] != c.to))
                continue;
            if (data[k] == 0) {
                data[k] = f;
                data[k + 1] = meta;
                data[k + 2] = t;
                data[k + 3] = c.to;
                data[4]++;
            }
            data[k + 4]++;
            break;
        }
    }

    static boolean confirm(EntityPlayerMP p, TerminalMenu menu, boolean ports) {
        UltimateWork job = JOBS.get(p);
        if (job == null || job.phase != Phase.REVIEW
            || job.tile != menu.controller
            || p.openContainer != menu
            || !menu.review
            || !menu.canInteractWith(p)
            || System.nanoTime() > job.until) return false;
        if (ports) {
            if (!job.dismantle || job.ports.isEmpty() || menu.ports != job.ports.size()) return false;
            for (Change c : job.ports) {
                job.changes.add(c);
                job.route.plan(null, c.old);
            }
            job.ports.clear();
        }
        if (job.index >= job.changes.size()) return false;
        job.phase = Phase.RECHECK;
        job.testIndex = 0;
        p.closeScreen();
        return true;
    }

    static void dismiss(EntityPlayerMP p, TerminalMenu menu) {
        UltimateWork job = JOBS.get(p);
        if (job != null && job.phase == Phase.REVIEW && job.tile == menu.controller) cancel(p);
    }

    private static void tell(EntityPlayerMP p, String key, Object... args) {
        p.addChatMessage(new ChatComponentTranslation("gtterminal.work." + key, args));
    }

    static final class Reject extends Exception {

        private static final long serialVersionUID = 1L;
        final transient ChatComponentTranslation message;
        final String reason;

        Reject(String reason, Object... args) {
            this.reason = reason;
            message = new ChatComponentTranslation("gtterminal.work." + reason, args);
        }
    }

    private final boolean quick;

    // No live players, worlds, networks or debits are retained after interruption.
    // A controller may no longer be formed after a successful removal. Keep only the identities
    // of the exact devices that were explicitly left behind. This path never rescans a new footprint,
    // no serialized tile payloads, no authorization carried across calls.
    private static final class Device {

        final WeakReference<TileEntity> ref;
        final int x, y, z, meta, portId;
        final Block b;

        Device(TileEntity t, Block b, int meta, int id) {
            ref = new WeakReference<>(t);
            x = t.xCoord;
            y = t.yCoord;
            z = t.zCoord;
            this.meta = meta;
            this.b = b;
            portId = id;
        }

        boolean same(World w) {
            TileEntity te = ref.get();
            return te != null && !te.isInvalid()
                && te.xCoord == x
                && te.yCoord == y
                && te.zCoord == z
                && te.getWorldObj() == w
                && w.blockExists(x, y, z)
                && w.getBlock(x, y, z) == b
                && w.getBlockMetadata(x, y, z) == meta
                && w.getTileEntity(x, y, z) == te;
        }
    }

    private static final class Leftovers {

        final UUID actor;
        final long until = System.nanoTime() + 900000000000L;
        final WeakReference<TileEntity> host;
        final WeakReference<IConstructable> machine;
        final ExtendedFacing facing;
        final int x, y, z, hx, hy, hz;
        final List<Device> devices = new ArrayList<>();

        Leftovers(UltimateWork job) {
            actor = job.p.getUniqueID();
            host = new WeakReference<>(job.tile);
            machine = new WeakReference<>(job.machine);
            facing = job.facing;
            hx = job.tile.xCoord;
            hy = job.tile.yCoord;
            hz = job.tile.zCoord;
            Change c = job.changes.get(0);
            x = c.x;
            y = c.y;
            z = c.z;
            for (Device d : job.deferred) if (d.same(job.world)) devices.add(d);
        }

        boolean matches(UltimateWork job) {
            return host.get() == job.tile && job.tile.xCoord == hx
                && job.tile.yCoord == hy
                && job.tile.zCoord == hz
                && (job.magic != null || machine.get() == job.machine)
                && actor.equals(job.p.getUniqueID())
                && job.facing == facing
                && job.world.blockExists(x, y, z)
                && job.world.getBlock(x, y, z) == Blocks.air
                && job.world.getTileEntity(x, y, z) == null;
        }
    }

    private static final List<Leftovers> LEFT = new ArrayList<>();
    private final List<Device> deferred = new ArrayList<>();

    private void deferDevice(TileEntity t, Block b, int meta, IStructureElement<Object> element) {
        if (deferred.size() >= 1024) return;
        int x = t.xCoord, y = t.yCoord, z = t.zCoord, id = 0;
        try {
            if (StructuralPart.isPort(t)) {
                if (!StructuralPart.supportedHatch(
                    t.getClass()
                        .getMethod("getMetaTileEntity")
                        .invoke(t)))
                    return;
                id = ((Number) t.getClass()
                    .getMethod("getMetaTileID")
                    .invoke(t)).intValue();
                if (id <= 0 || id > 32766) return;
            } else if (magic != null) {
                if (!MagicStructure.MATRIX.equals(magic.id) || x != tile.xCoord
                    || y != tile.yCoord - 2
                    || z != tile.zCoord
                    || meta != 1
                    || !"thaumcraft.common.tiles.TilePedestal".equals(
                        t.getClass()
                            .getName()))
                    return;
            } else {
                if (!(t instanceof net.minecraft.tileentity.TileEntityBeacon)
                    && !"thaumcraft.common.tiles.TileCrucible".equals(
                        t.getClass()
                            .getName()))
                    return;
                IStructureElement.BlocksToPlace opts = element
                    .getBlocksToPlace(machine, world, x, y, z, trigger.copy(), env);
                if (!(element instanceof BeaconAlias) && !StructuralPart.hasExactStack(opts, new ItemStack(b, 1, meta)))
                    return;
            }
            deferred.add(new Device(t, b, meta, id));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
    }

    private void rememberLeft() {
        if (!dismantle || index == 0 || index != changes.size()) return;
        expireSaved();
        LEFT.removeIf(e -> e.host.get() == tile);
        if (deferred.isEmpty()) return;
        Leftovers left = new Leftovers(this);
        if (left.devices.isEmpty()) return;
        if (LEFT.size() >= 128) LEFT.remove(0);
        LEFT.add(left);
        tell(p, "left", left.devices.size());
    }

    private boolean remaining() throws ReflectiveOperationException, Reject {
        if (!dismantle) return false;
        for (Leftovers left : LEFT) {
            if (!left.matches(this)) continue;
            guard();
            for (Device d : left.devices) {
                TileEntity t = d.ref.get();
                if (t == null || !d.same(world) || t == tile) continue;
                if (shared(d.x, d.y, d.z)) {
                    shared++;
                    continue;
                }
                if (d.b.getBlockHardness(world, d.x, d.y, d.z) < 0) continue;
                StructuralPart part = StructuralPart.beacon(t, d.b, d.meta);
                if (part == null) part = magic == null ? StructuralPart.hatch(t, d.b, p) : magic.device(t, d.b, d.meta);
                deferred.add(d);
                if (part == null || part.port != (d.portId > 0)
                    || (part.port && part.item.getItemDamage() != d.portId)) {
                    keep(2, d.b, d.meta, d.x, d.y, d.z);
                    continue;
                }
                Change c = new Change(d.x, d.y, d.z, d.b, d.meta, part.item, null, part);
                protect(c);
                if (part.port) ports.add(c);
                else {
                    changes.add(c);
                    route.plan(null, part.item);
                }
            }
            if (changes.isEmpty() && ports.isEmpty()) {
                if (shared > 0 || unsafe > 0) throw new Reject(shared > 0 ? "shared" : "unsafe");
                return false;
            }
            tell(p, "leftReview");
            return true;
        }
        return false;
    }

    private static final class Resume {

        final List<Device> devices;
        final long until = System.nanoTime() + 900000000000L;
        final WeakReference<TileEntity> tile;
        final WeakReference<IConstructable> target;
        final ExtendedFacing facing;
        final int mode, index, shared, unsafe;
        final boolean magic, partial;
        final List<Change> ports;
        final int[] selection;
        final List<Change> changes;

        Resume(UltimateWork job) {
            devices = new ArrayList<>(job.deferred);
            tile = new WeakReference<>(job.tile);
            target = new WeakReference<>(job.machine);
            facing = job.facing;
            mode = job.mode;
            index = job.index;
            shared = job.shared;
            selection = StructureMaterials.selection(job.config);
            // A retry is always a fresh confirmation. Previously selected hatches
            // belong in the opt-in list until they have actually been removed.
            magic = job.magic != null;
            partial = job.partial;
            unsafe = job.unsafe;
            int end = job.changes.size();
            while (end > index && job.changes.get(end - 1)
                .port()) end--;
            changes = new ArrayList<>(job.changes.subList(0, end));
            ports = new ArrayList<>(job.ports);
            ports.addAll(job.changes.subList(end, job.changes.size()));
        }

        boolean matches(UltimateWork job) {
            return tile.get() == job.tile && (magic ? job.magic != null : target.get() == job.machine)
                && job.mode == mode
                && job.facing == facing
                && (job.dismantle || java.util.Arrays.equals(selection, StructureMaterials.selection(job.config)));
        }
    }

    static void expireSaved() {
        long now = System.nanoTime();
        LEFT.removeIf(r -> r.until < now || r.host.get() == null);
        SAVED.values()
            .removeIf(r -> r.until < now || r.tile.get() == null || (!r.magic && r.target.get() == null));
    }

    private final WorkChunks chunks = new WorkChunks();

    private void flush() {
        chunks.close();
        if (updates != null) updates.flush();
        if (removal != null) removal.discard();
    }

    private void pause() {
        flush();
        if (index > 0) invalidateStructure(true);
        if (index <= 0) return;
        if (index >= changes.size()) {
            // All selected cells are settled. The optional, unchecked hatches
            // are not unfinished work, even if an ME return is still pending.
            SAVED.values()
                .removeIf(r -> r.tile.get() == tile);
            rememberLeft();
            return;
        }
        expireSaved();
        SAVED.put(p.getUniqueID(), new Resume(this));
        tell(p, "pause", index, changes.size());
    }

    private void invalidateStructure() {
        invalidateStructure(false);
    }

    private void invalidateStructure(boolean interrupted) {
        if (magic != null) {
            if (!tile.isInvalid()) tile.markDirty();
            return;
        }
        try {
            if (!tile.isInvalid() && world.blockExists(tile.xCoord, tile.yCoord, tile.zCoord)
                && world.getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) == tile
                && BuildManager.resolve(tile, side) == machine) {
                // GTNL 0.2.8 LapotronChip keeps all three tier latches across checks.
                // Restore only these derived values to the exact "unset" sentinel used by
                // its TieredCasing definitions. Never set a grade or a formed flag.
                if (chip) {
                    ChipCheck.touched(machine);
                    for (String key : new String[] { "tierGlass1", "tierGlass2", "tierLapisCaelestis" }) {
                        java.lang.reflect.Field slot = machine.getClass()
                            .getField(key);
                        if (slot.getType() != int.class || java.lang.reflect.Modifier.isStatic(slot.getModifiers()))
                            throw new NoSuchFieldException(key);
                        slot.setInt(machine, -1);
                    }
                }
                multi.getMethod("onStructureChange")
                    .invoke(machine);
                // GT's dirty flag alone does not start the controller's countdown.
                // Partial edits will not reach FINISH's forced structure check.
                // Ask this still-loaded controller for its normal deferred check.
                if (interrupted) multi.getMethod("onMachineBlockUpdate")
                    .invoke(machine);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            LOG.log(Level.WARNING, "Unable to signal a controller recheck", ex);
        }
    }

    private final Thread thread = Thread.currentThread();
    private final EntityPlayerMP p;
    private final ItemStack held, trigger, config;
    private final int side, slot;
    private final boolean dismantle, creative;
    private final World world;
    private final TileEntity tile;
    private final IConstructable machine;
    private final ExtendedFacing facing;
    private final Class<?> base, multi, casings;
    private final Method check, activeCoil, glassTier;
    private final Block coil, glass, glass2;
    private final AutoPlaceEnvironment env;
    private final Set<TerminalWalk.Part> parts = new LinkedHashSet<>();
    private List<Change> changes = new ArrayList<>();
    private final ProtectedAreas protectedAreas = new ProtectedAreas();
    private int shared, unsafe;
    private final int[] retained = new int[6];

    private void keep(int reason, Block b, int meta, int x, int y, int z) {
        unsafe++;
        if (retained[0] != 0) return;
        retained[0] = reason;
        retained[1] = Block.getIdFromBlock(b);
        retained[2] = meta;
        retained[3] = x - tile.xCoord;
        retained[4] = y - tile.yCoord;
        retained[5] = z - tile.zCoord;
    }

    private final List<Change> ports = new ArrayList<>();

    private final MaterialRoute route;
    private final MachineUpdates updates;
    private final boolean god, chip, star;
    private final MagicStructure magic;
    private final String kind;
    private final int mode;
    private final Positions seen = new Positions();

    static final class Positions {

        private long[] keys = new long[512], masks = new long[512];
        private int size;

        // The same 4 x 4 x 4 layout as the preview, without retaining any cells.
        // Keep the original 26/26/12 coordinate ranges. The low two bits per
        // axis select a voxel and the extra high bit reserves zero for empty slots.
        boolean add(int x, int y, int z) {
            long key = (1L << 58) | (((x >> 2) & 0xffffffL) << 34)
                | (((z >> 2) & 0xffffffL) << 10)
                | ((y >> 2) & 0x3ff);
            long bit = 1L << ((x & 3) | ((z & 3) << 2) | ((y & 3) << 4));
            int slot = find(key);
            if ((masks[slot] & bit) != 0) return false;
            masks[slot] |= bit;
            if (keys[slot] == 0) {
                keys[slot] = key;
                if (++size * 2 > keys.length) resize(keys.length * 2);
            }
            return true;
        }

        private void resize(int capacity) {
            long[] old = keys, bits = masks;
            keys = new long[capacity];
            masks = new long[capacity];
            if (size == 0) return;
            for (int i = 0; i < old.length; i++) if (old[i] != 0) {
                int at = find(old[i]);
                keys[at] = old[i];
                masks[at] = bits[i];
            }
        }

        private int find(long k) {
            long mixed = (k ^ (k >>> 29)) * 0x9e3779b97f4a7c15L;
            int mask = keys.length - 1;
            int slot = (int) (mixed ^ (mixed >>> 32)) & mask;
            while (keys[slot] != 0 && keys[slot] != k) slot = (slot + 1) & mask;
            return slot;
        }

        void clear() {
            keys = masks = null;
        }
    }

    private final Set<TerminalWalk.Part> auxiliary = new HashSet<>();
    private Iterator<TerminalWalk.Part> iterator;
    private TerminalWalk.Cursor cursor;
    private Phase phase = Phase.CAPTURE;
    private int index, testIndex, rounds;
    private long until;
    private boolean aborted, reviewed, resuming, partial;
    private StructureFootprint footprint;
    private final boolean initialEnabled;
    private final java.lang.reflect.Field formedField;
    private final Method allowed, active, owner;
    private final java.lang.reflect.Field maxProgress, progress;
    private final Object data;
    private final Method rendering, battery;

    private UltimateWork(EntityPlayerMP p, ItemStack hand, TileEntity tile, int side, IConstructable machine, int mode,
        ItemStack config) throws ReflectiveOperationException, Reject {
        this.p = p;
        this.tile = tile;
        this.side = side;
        this.machine = machine;
        this.mode = mode;
        this.dismantle = mode == 4;
        world = p.worldObj;
        slot = p.inventory.currentItem;
        held = hand.copy();
        creative = p.capabilities.isCreativeMode;
        this.config = config.copy();
        kind = machine.getClass()
            .getName();
        magic = machine instanceof MagicStructure ? (MagicStructure) machine : null;
        if (magic != null && !dismantle) throw new Reject("unsupported");
        chip = PreparedStructure.CHIP.equals(kind);
        star = StructureMaterials.STAR.equals(kind);
        updates = MachineUpdates.forTarget(world, machine);
        if (!Settings.ultimate(hand)) throw new Reject("denied");
        if (!dismantle && !StructureMaterials.hasSelectedGrade(config, mode)
            && !(mode == 3 && chip
                && (Settings.read(config, Option.LENGTH) > 0 || Settings.read(config, Option.HEIGHT) > 0)))
            throw new Reject("select");
        trigger = Settings.trigger(config, p);
        Settings.forController(trigger, machine);
        env = AutoPlaceEnvironment.fromLegacy((predicate, simulate, count) -> Collections.emptyMap(), p, msg -> {});
        multi = Class.forName(MULTI);
        base = Class.forName("gregtech.api.interfaces.tileentity.IGregTechTileEntity");
        if (magic == null && (!multi.isInstance(machine) || !base.isInstance(tile)
            || !(machine instanceof IAlignment)
            || multi.getMethod("getBaseMetaTileEntity")
                .invoke(machine) != tile))
            throw new Reject("unsupported");
        facing = magic != null ? ExtendedFacing.DEFAULT : ((IAlignment) machine).getExtendedFacing();
        allowed = base.getMethod("isAllowedToWork");
        active = base.getMethod("isActive");
        owner = base.getMethod("getOwnerUuid");
        formedField = multi.getField("mMachine");
        initialEnabled = magic == null && (Boolean) allowed.invoke(tile);
        maxProgress = multi.getField("mMaxProgresstime");
        progress = multi.getField("mProgresstime");
        god = GOD.equals(
            machine.getClass()
                .getName());
        data = god ? machine.getClass()
            .getMethod("getData")
            .invoke(machine) : null;
        rendering = god ? data.getClass()
            .getMethod("isRenderActive") : null;
        battery = god ? data.getClass()
            .getMethod("getInternalBattery") : null;
        route = new MaterialRoute(p, held);
        quick = (chip || god || star) && route.kind() == 1
            && !Boolean.getBoolean("gtterminal.classicMaintenance")
            && AdvancedTerminal.BUILDS.preloadingAllowed();
        check = multi.getMethod("checkStructure", boolean.class, base);
        casings = Class.forName("gregtech.common.blocks.BlockCasingsAbstract");
        coil = (Block) Class.forName("gregtech.api.GregTechAPI")
            .getField("sBlockCasings5")
            .get(null);
        activeCoil = Class.forName("gregtech.common.data.GTCoilTracker")
            .getMethod("isCoilActive", World.class, int.class, int.class, int.class);
        Class<?> boro = Class.forName("bartworks.API.BorosilicateGlass");
        glass = (Block) boro.getMethod("getGlassBlock")
            .invoke(null);
        glass2 = (Block) boro.getMethod("getGlassBlock2")
            .invoke(null);
        glassTier = boro.getMethod("getTier", Block.class, int.class);
    }

    private void edit(int x, int y, int z) throws Reject {
        if (!world.blockExists(x, y, z)) throw new Reject("unloaded");
        if (!world.canMineBlock(p, x, y, z) || !p.canPlayerEdit(x, y, z, side, p.getHeldItem()))
            throw new Reject("denied");
    }

    private boolean workEnabled() throws ReflectiveOperationException {
        if (!(Boolean) allowed.invoke(tile)) return false;
        // A newly placed, idle controller defaults to enabled. Permit that state only
        // while it cannot form a machine. An enabled formed machine still requires a stop.
        return !(initialEnabled && dismantle && !formedField.getBoolean(machine));
    }

    private void guard() throws ReflectiveOperationException, Reject {
        int x = tile.xCoord, y = tile.yCoord, z = tile.zCoord;
        if (aborted || !p.isEntityAlive()
            || p.worldObj != world
            || !p.capabilities.allowEdit
            || p.capabilities.isCreativeMode != creative
            || p.inventory.currentItem != slot
            || p.openContainer != p.inventoryContainer
            || p.inventory.getItemStack() != null
            || !ItemStack.areItemStacksEqual(held, p.getHeldItem())
            || p.getDistanceSq(x + .5, y + .5, z + .5) > 64
            || !world.blockExists(x, y, z)
            || tile.isInvalid()
            || world.getTileEntity(x, y, z) != tile
            || (tile instanceof IInventory && !((IInventory) tile).isUseableByPlayer(p))
            || (magic == null && (!(tile instanceof IInventory) || BuildManager.resolve(tile, side) != machine
                || ((IAlignment) machine).getExtendedFacing() != facing
                || !p.getUniqueID()
                    .equals(owner.invoke(tile)))))
            throw new Reject("denied");
        edit(x, y, z);
        if (magic != null) {
            if (magic.busy()) throw new Reject("magicBusy");
            return;
        }
        if (workEnabled() || (Boolean) active.invoke(tile)
            || maxProgress.getInt(machine) != 0
            || progress.getInt(machine) > 0
            || (god && ((Boolean) rendering.invoke(data) || ((Number) battery.invoke(data)).longValue() != 0)))
            throw new Reject("stop");
    }

    private boolean capturePieces() throws ReflectiveOperationException, Reject {
        if (magic != null) {
            if (!magic.capture(parts)) return false;
            guard();
            iterator = parts.iterator();
            return true;
        }
        if (chip) invalidateStructure();
        else if (!formedField.getBoolean(machine)) return false;
        capture = this;
        try {
            if (!(Boolean) check.invoke(machine, true, tile) || parts.isEmpty()) return false;
        } finally {
            capture = null;
        }
        guard();
        if (god && dismantle) {
            // Rings may be built before their upgrades are unlocked. Respect the trigger's
            // selected ring count, and only accept the exact casing for each auxiliary cell.
            IStructureDefinition<?> def = (IStructureDefinition<?>) multi.getMethod("getStructureDefinition")
                .invoke(machine);
            if (trigger.stackSize > 1) addRing(def, "second_ring", 55, 11, -67);
            if (trigger.stackSize > 2) addRing(def, "third_ring", 47, 13, -76);
        }
        iterator = parts.iterator();
        return true;
    }

    private boolean fragments() throws ReflectiveOperationException, Reject {
        if (!dismantle) return false;
        // A failed native check may have walked only a prefix. Discard it completely.
        parts.clear();
        auxiliary.clear();
        iterator = null;
        cursor = null;
        footprint = new StructureFootprint(p, machine, tile, trigger, facing);
        if (footprint.parts.isEmpty()) return false;
        guard();
        parts.addAll(footprint.parts);
        iterator = parts.iterator();
        partial = true;
        return true;
    }

    private void addRing(IStructureDefinition<?> def, String name, int a, int b, int c) {
        TerminalWalk.Part piece = new TerminalWalk.Part(
            def.getStructureFor(name),
            facing,
            tile.xCoord,
            tile.yCoord,
            tile.zCoord,
            a,
            b,
            c);
        if (parts.add(piece)) auxiliary.add(piece);
    }

    // GT gives half the longest side rounded down. Use its enclosing cube conservatively.
    private void findNeighbours() throws ReflectiveOperationException {
        protectedAreas.clear();
        Method meta = base.getMethod("getMetaTileEntity");
        Method center = multi.getMethod("getCenter"), radius = multi.getMethod("getApproximateRadius");
        for (Object obj : world.loadedTileEntityList.toArray()) {
            if (obj == tile || !(obj instanceof TileEntity) || ((TileEntity) obj).isInvalid()) continue;
            if (MagicStructure.accepts((TileEntity) obj)) {
                TileEntity other = (TileEntity) obj;
                if (MagicStructure.BLOOD.equals(
                    other.getClass()
                        .getName())) {
                    protectedAreas.add(new double[] { other.xCoord, other.yCoord, other.zCoord, 11 });
                } else protectedAreas.add(new double[] { other.xCoord, other.yCoord - 1, other.zCoord, 1 });
                continue;
            }
            if (!base.isInstance(obj)) continue;
            Object m = meta.invoke(obj);
            if (!multi.isInstance(m) || !formedField.getBoolean(m)) continue;
            Object v = center.invoke(m);
            if (v == null) continue;
            Class<?> type = v.getClass();
            protectedAreas.add(
                new double[] { type.getField("x")
                    .getFloat(v),
                    type.getField("y")
                        .getFloat(v),
                    type.getField("z")
                        .getFloat(v),
                    ((Number) radius.invoke(m)).intValue() + .5 });
        }
    }

    // The loaded machine list can span many bases. Cache only candidates for a chunk in
    // the current scan. A cache collision costs a rescan, never a missed protection.
    static final class ProtectedAreas {

        private final List<double[]> all = new ArrayList<>();
        private static final double[][] EMPTY = new double[0][];
        private final double[][][] chunks = new double[256][][];
        private final long[] keys = new long[chunks.length];
        private boolean indexed;

        void clear() {
            all.clear();
            Arrays.fill(chunks, null);
            indexed = false;
        }

        void add(double[] area) {
            if (indexed) {
                Arrays.fill(chunks, null);
                indexed = false;
            }
            all.add(area);
        }

        private double[][] candidates(int x, int z) {
            int left = x & ~15, front = z & ~15;
            int slot = (left & 240) | ((front >> 4) & 15);
            long key = (long) left << 32 | (front & 0xffffffffL);
            if (chunks[slot] != null && keys[slot] == key) return chunks[slot];
            List<double[]> hits = null;
            for (int i = 0; i < all.size(); i++) {
                double[] a = all.get(i);
                if (a[0] + a[3] < left || a[0] - a[3] > left + 15 || a[2] + a[3] < front || a[2] - a[3] > front + 15)
                    continue;
                if (hits == null) hits = new ArrayList<>(4);
                hits.add(a);
            }
            indexed = true;
            keys[slot] = key;
            return chunks[slot] = hits == null ? EMPTY : hits.toArray(EMPTY);
        }

        boolean contains(int x, int y, int z) {
            if (all.isEmpty()) return false;
            for (double[] a : candidates(x, z)) {
                if (Math.abs(x - a[0]) <= a[3] && Math.abs(y - a[1]) <= a[3] && Math.abs(z - a[2]) <= a[3]) return true;
            }
            return false;
        }
    }

    private boolean shared(int x, int y, int z) {
        return protectedAreas.contains(x, y, z);
    }

    @SuppressWarnings("unchecked")
    private void reserveScan() {
        if (!quick || !dismantle || !changes.isEmpty() || seen.size != 0) return;
        int upper = 0;
        for (TerminalWalk.Part part : parts) upper += Math.min(MaintenanceTiming.MAX - upper, part.elements.length);
        if (upper < 8192) return;
        int capacity = MaintenanceTiming.positionCapacity(upper / 8);
        if (capacity > seen.keys.length) seen.resize(capacity);
        changes = new ArrayList<>(upper);
    }

    // Reuse read-only material descriptors, never a live stack, position, material
    // permission or StructureLib result. AE2 receives copies. Never pool a device.
    private final java.util.IdentityHashMap<Block, ItemStack[]> descriptors = new java.util.IdentityHashMap<>();

    private ItemStack descriptor(Block b, int meta) {
        if (!quick || !dismantle || meta < 0 || meta > 15) return new ItemStack(b, 1, meta);
        ItemStack[] values = descriptors.get(b);
        if (values == null) {
            if (descriptors.size() >= 64) return new ItemStack(b, 1, meta);
            values = new ItemStack[16];
            descriptors.put(b, values);
        }
        ItemStack item = values[meta];
        if (item != null && item.stackSize == 1
            && !item.hasTagCompound()
            && item.getItemDamage() == meta
            && item.getItem() == net.minecraft.item.Item.getItemFromBlock(b)) return item;
        item = new ItemStack(b, 1, meta);
        if (item.getItem() instanceof ItemBlock && !item.hasTagCompound() && item.getItemDamage() == meta)
            values[meta] = item;
        return item;
    }

    private boolean collect(long deadline) throws ReflectiveOperationException, Reject {
        // The time check remains per element. Only the secondary iteration limit changes.
        int left = quick ? MaintenanceTiming.MAX : 16384;
        boolean spatial = updates != null
            && !((god || chip || star) && route.kind() != 0 && AdvancedTerminal.BUILDS.preloadingAllowed());
        while (left-- > 0 && System.nanoTime() < deadline) {
            if (cursor == null || cursor.index == cursor.part.elements.length) {
                if (!iterator.hasNext()) {
                    if (changes.isEmpty() && ports.isEmpty())
                        throw new Reject(shared > 0 ? "shared" : unsafe > 0 ? "unsafe" : "empty");
                    seen.clear();
                    cursor = null;
                    iterator = null;
                    return true;
                }
                cursor = new TerminalWalk.Cursor(iterator.next());
                continue;
            }
            if (spatial) {
                if (!cursor.prepare(deadline, dismantle)) return false;
                if (cursor.index == cursor.part.elements.length) continue;
            }
            IStructureElement<Object> element = (IStructureElement<Object>) cursor.part.elements[cursor.index];
            if (cursor.navigate(element)) continue;
            int[] xyz = cursor.position();
            int x = xyz[0], y = xyz[1], z = xyz[2];
            cursor.advance();
            if (!world.blockExists(x, y, z)) throw new Reject("unloaded");
            Block b = world.getBlock(x, y, z);
            if (b == Blocks.air || element == StructureUtility.notAir()
                || element == StructureUtility.isAir()
                || b.getMaterial()
                    .isLiquid()
                || (x == tile.xCoord && y == tile.yCoord && z == tile.zCoord)) continue;
            int meta = world.getBlockMetadata(x, y, z);
            TileEntity te = world.getTileEntity(x, y, z);
            if (footprint != null && !footprint.matches(element, x, y, z, b, meta, te)) {
                keep(3, b, meta, x, y, z);
                continue;
            }
            boolean tower = StructureMaterials.TOWER.equals(kind);
            if (b.getBlockHardness(world, x, y, z) < 0 && !(tower && dismantle
                && te != null
                && meta == 2
                && b.getClass()
                    .getName()
                    .equals("thaumcraft.common.blocks.BlockCosmeticOpaque"))) {
                if (dismantle) keep(1, b, meta, x, y, z);
                continue;
            }
            if (te != null) {
                if (!dismantle || te == tile || auxiliary.contains(cursor.part) || !seen.add(x, y, z)) continue;
                if (shared(x, y, z)) {
                    shared++;
                    continue;
                }
                StructuralPart part = StructuralPart.beacon(te, b, meta);
                if (part != null) {
                    IStructureElement.BlocksToPlace choices = element
                        .getBlocksToPlace(magic == null ? machine : tile, world, x, y, z, trigger.copy(), env);
                    if (!(element instanceof BeaconAlias) && !StructuralPart.hasExactStack(choices, part.item)
                        && !StructuralPart.hasExactStack(choices, new ItemStack(Blocks.beacon))) {
                        keep(3, b, meta, x, y, z);
                        continue;
                    }
                } else part = magic == null ? StructuralPart.hatch(te, b, p) : magic.device(te, b, meta);
                if (part == null) {
                    deferDevice(te, b, meta, element);
                    keep(2, b, meta, x, y, z);
                    continue;
                }
                if (!part.port && magic == null && !(te instanceof net.minecraft.tileentity.TileEntityBeacon)) {
                    IStructureElement.BlocksToPlace options = element
                        .getBlocksToPlace(machine, world, x, y, z, trigger.copy(), env);
                    if (!StructuralPart.hasExactStack(options, new ItemStack(b, 1, meta))) {
                        keep(3, b, meta, x, y, z);
                        continue;
                    }
                }
                edit(x, y, z);
                Change c = new Change(x, y, z, b, meta, part.item, null, part);
                if (part.port) {
                    deferDevice(te, b, meta, element);
                    ports.add(c);
                } else {
                    changes.add(c);
                    route.plan(null, part.item);
                }
                continue;
            }
            if (magic != null && dismantle) {
                ItemStack original = magic.pillarTop(b, meta, y);
                if (original != null) {
                    if (!seen.add(x, y, z)) continue;
                    if (shared(x, y, z)) {
                        shared++;
                        continue;
                    }
                    edit(x, y, z);
                    changes.add(new Change(x, y, z, b, meta, original, null, null));
                    route.plan(null, original);
                    continue;
                }
            }
            if (b.hasTileEntity() && !StructureMaterials.simpleFrame(b, meta)
                && !(dismantle && StructureMaterials.extraFor(machine, b, meta))) {
                if (dismantle) keep(2, b, meta, x, y, z);
                continue;
            }
            boolean isGlass = (b == glass || b == glass2) && ((Number) glassTier.invoke(null, b, meta)).intValue() >= 3;
            boolean isCoil = b == coil && meta >= 0 && meta < 14;
            boolean extra = auxiliary.contains(cursor.part);
            boolean godGlass = god && "tectech.thing.block.BlockGodforgeGlass".equals(
                b.getClass()
                    .getName());
            Option specialized = dismantle ? null : StructureMaterials.mappedTier(kind, element, b, meta);
            boolean standard = magic == null ? (isGlass || isCoil || ((casings.isInstance(b) && b != coil) || godGlass))
                : magic.knownMaterial(b, meta);
            if (!dismantle && !isGlass && !isCoil && specialized == null) continue;
            ItemStack old = descriptor(b, meta);
            if (!(old.getItem() instanceof ItemBlock) || Block.getBlockFromItem(old.getItem()) != b) {
                if (dismantle) keep(4, b, meta, x, y, z);
                continue;
            }
            ItemStack target = null;
            if (extra || (dismantle && !standard)) {
                if (extra && !godGlass
                    && !b.getClass()
                        .getName()
                        .equals("tectech.thing.casing.BlockGodforgeCasings"))
                    continue;
                IStructureElement.BlocksToPlace choices = element
                    .getBlocksToPlace(magic == null ? machine : tile, world, x, y, z, trigger.copy(), env);
                if (extra || StructureMaterials.extra(b, meta) || StructureMaterials.extraFor(machine, b, meta)) {
                    // A selected alternative can differ from the default list for this channel.
                    if (!StructureMaterials.exact(choices, old)
                        && (!chip || StructureMaterials.mappedTier(kind, element, b, meta) == null)) {
                        keep(3, b, meta, x, y, z);
                        continue;
                    }
                } else if (!StructuralPart.ordinary(b, old, choices)) {
                    keep(4, b, meta, x, y, z);
                    continue;
                }
            }
            if (dismantle && meta == 8
                && b.getClass()
                    .getName()
                    .equals("thaumcraft.common.blocks.BlockCosmeticStoneSlab")
                && b.damageDropped(meta) == 0) old = new ItemStack(b, 1, 0);
            if (!dismantle) {
                if (!isCoil && mode == 2) continue;
                Option option = isCoil ? Option.COIL : isGlass ? Option.GLASS : specialized;
                int level = Settings.read(config, option);
                if (level == 0) continue;
                if (chip && level > 16) throw new Reject("unsupported");
                ItemStack query = trigger.copy();
                query.stackSize = level;
                if (specialized == Option.ESSENTIA || specialized == Option.CASING)
                    Settings.set(query, specialized, level);
                IStructureElement.BlocksToPlace choices = element
                    .getBlocksToPlace(magic == null ? machine : tile, world, x, y, z, query, env);
                if (choices == null || choices.getStacks() == null) continue;
                for (ItemStack candidate : choices.getStacks()) {
                    if (candidate == null || !(candidate.getItem() instanceof ItemBlock) || candidate.hasTagCompound())
                        continue;
                    Block next = Block.getBlockFromItem(candidate.getItem());
                    int damage = candidate.getItemDamage();
                    boolean mapped = chip || star;
                    ItemStack expected = mapped ? StructureMaterials.example(option, level, kind) : null;
                    if (specialized != null
                        ? (mapped
                            ? expected != null && expected.isItemEqual(candidate)
                                && StructureMaterials.mappedTier(kind, element, next, damage) == specialized
                            : next == b && damage == level - 1 && StructureMaterials.tier(next, damage) == specialized)
                        : isCoil ? (next == coil && damage >= 0 && damage < 14)
                            : ((next == glass || next == glass2)
                                && ((Number) glassTier.invoke(null, next, damage)).intValue() >= 3)) {
                        target = candidate.copy();
                        target.stackSize = 1;
                        break;
                    }
                }
                if (target == null || target.isItemEqual(old)) continue;
            }
            if (!seen.add(x, y, z)) continue;
            if (shared(x, y, z) || (isCoil && (Boolean) activeCoil.invoke(null, world, x, y, z))) {
                if (!dismantle) throw new Reject("shared");
                shared++;
                continue;
            }
            edit(x, y, z);
            changes.add(new Change(x, y, z, b, meta, old, target, null));
            route.plan(target, old);
        }
        return false;
    }

    private static final class Change {

        final int x, y, z;
        final ItemStack old, target;
        final Block before, after;
        final int from, to;
        final StructuralPart state;

        Change(int x, int y, int z, Block source, int meta, ItemStack old, ItemStack target, StructuralPart state) {
            this.state = state;
            this.x = x;
            this.y = y;
            this.z = z;
            this.old = old;
            this.target = target;
            before = source;
            from = meta;
            after = target == null ? Blocks.air : Block.getBlockFromItem(target.getItem());
            to = target == null ? 0 : target.getItemDamage();
        }

        boolean matches(World world, boolean changed) {
            return world.blockExists(x, y, z) && world.getBlock(x, y, z) == (changed ? after : before)
                && world.getBlockMetadata(x, y, z) == (changed ? to : from)
                && (changed || state == null ? world.getTileEntity(x, y, z) == null
                    : state.valid(world.getTileEntity(x, y, z)));
        }

        boolean current(World w, SectionUpdates scope) {
            return scope != null && state == null ? scope.ordinary(x, y, z, before, from) : matches(w, false);
        }

        boolean absent(World w, SectionUpdates scope) {
            return scope != null && state == null ? scope.ordinary(x, y, z, Blocks.air, 0) : matches(w, true);
        }

        boolean port() {
            return state != null && state.port;
        }

        void removed(World w) {
            if (state != null) state.finish(w, before, x, y, z, from);
        }

        String signature() {
            return x + "," + y + "," + z + "," + Block.getIdFromBlock(before) + "," + from;
        }
    }

    private void protect(Change c) throws Reject, ReflectiveOperationException {
        protect(c, null);
    }

    private void protect(Change c, SectionUpdates scope) throws Reject, ReflectiveOperationException {
        if (scope == null || c.state != null) edit(c.x, c.y, c.z);
        else if (!world.canMineBlock(p, c.x, c.y, c.z) || !p.canPlayerEdit(c.x, c.y, c.z, side, p.getHeldItem()))
            throw new Reject("denied");
        if (!c.current(world, scope)) throw new Reject("changed");
        if (shared(c.x, c.y, c.z) || (c.before == coil && (Boolean) activeCoil.invoke(null, world, c.x, c.y, c.z)))
            throw new Reject("shared");
    }

    private boolean burst;
    private LightPreload removal;
    private boolean lightReady;
    private SectionNotice.Area area;
    private int[] removalCuts;
    private int removalFrame;
    private long removalCost;
    private int validated;
    private boolean prechecked;

    private static int sectionOrder(Change c, int lowX, int lowZ, int width) {
        int row = (c.z >> 4) - lowZ, column = (c.x >> 4) - lowX;
        if ((row & 1) != 0) column = width - 1 - column;
        return (row * width + column) * 16 + (c.y >> 4);
    }

    private boolean groupable(Change c) {
        // On GT machines the only checked non-port tile handled here is a beacon.
        return c.state == null
            || chip && !c.port() && c.old.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.beacon);
    }

    // Stable counting pass over a bounded set of sections, before confirmation.
    // Never reorder previous receipts, paired magic blocks or optional hatches.
    private void groupOrdinary(int end) {
        int loX = Integer.MAX_VALUE, loZ = Integer.MAX_VALUE, hiX = Integer.MIN_VALUE, hiZ = Integer.MIN_VALUE;
        int free = 0;
        for (int k = index; k < end; k++) {
            Change c = changes.get(k);
            if (!groupable(c)) continue;
            if (c.y < 0 || c.y > 255) return;
            loX = Math.min(loX, c.x >> 4);
            loZ = Math.min(loZ, c.z >> 4);
            hiX = Math.max(hiX, c.x >> 4);
            hiZ = Math.max(hiZ, c.z >> 4);
            free++;
        }
        if (free < 8192 || hiX - loX >= 64 || hiZ - loZ >= 64) return;
        int wide = hiX - loX + 1;
        int[] starts = new int[wide * (hiZ - loZ + 1) * 16];
        for (int k = index; k < end; k++) {
            Change c = changes.get(k);
            if (groupable(c)) starts[sectionOrder(c, loX, loZ, wide)]++;
        }
        int cursor = 0;
        for (int k = 0; k < starts.length; k++) {
            int cnt = starts[k];
            starts[k] = cursor;
            cursor += cnt;
        }
        Change[] grouped = new Change[free];
        for (int k = index; k < end; k++) {
            Change c = changes.get(k);
            if (groupable(c)) grouped[starts[sectionOrder(c, loX, loZ, wide)]++] = c;
        }
        cursor = 0;
        for (int k = index; k < end; k++) if (groupable(changes.get(k))) changes.set(k, grouped[cursor++]);
    }

    private void prepareRemoval() throws Reject {
        if (magic != null && MagicStructure.MATRIX.equals(magic.id)) {
            // An activated TC pillar breaks its other half when either half receives
            // a neighbour update. Never schedule one half without its exact mate.
            List<Change> ordered = new ArrayList<>(changes.subList(0, index));
            Block stone = tile.getBlockType();
            for (int i = index; i < changes.size(); i++) {
                Change top = changes.get(i);
                if (top.before == stone && top.from == 3) continue;
                ordered.add(top);
                if (top.before != stone || top.from != 4) continue;
                Change foot = null;
                for (int j = index; j < changes.size(); j++) {
                    Change other = changes.get(j);
                    if (other.before == stone && other.from == 3
                        && other.x == top.x
                        && other.y == top.y - 1
                        && other.z == top.z) {
                        foot = other;
                        break;
                    }
                }
                if (foot == null || foot.state == null || top.state != null) throw new Reject("shared");
                ordered.add(foot);
            }
            if (ordered.size() != changes.size()) throw new Reject("shared");
            changes = ordered;
            burst = true;
            return;
        }
        burst = route.kind() != 0 && AdvancedTerminal.BUILDS.preloadingAllowed()
            && ((dismantle && (god || chip
                || star
                || magic != null
                || StructureMaterials.TOWER.equals(kind)
                || changes.size() - index <= 16384))
                || (!dismantle && (chip || star || changes.size() - index <= 16384)))
            && changes.size() - index <= 262144;
        if (!burst || !dismantle || changes.size() - index < 8192) return;
        int n = changes.size() - index;
        while (n > 0 && changes.get(index + n - 1)
            .port()) n--;
        if (n < 8192) return;
        if ((god || chip || star) && !resuming) groupOrdinary(index + n);
        area = new SectionNotice.Area();
        int[] xs = new int[n], ys = new int[n], zs = new int[n];
        for (int i = 0; i < n; i++) {
            Change c = changes.get(i + index);
            xs[i] = c.x;
            ys[i] = c.y;
            zs[i] = c.z;
            area.add(c.x, c.y, c.z);
        }
        removal = LightPreload.remove(world, xs, ys, zs);
        if (god || chip || star) {
            int[] order = new int[n];
            for (int j = 0; j < n; j++) order[j] = j;
            removalBase = index;
            removalCuts = MaintenanceTiming.removalEnds(n);
            if (removal != null) removal.partition(order, removalCuts);
        }
    }

    private boolean relightReady(long deadline) {
        if (removal != null && !lightReady) lightReady = removal.prepare(deadline);
        return removal == null || lightReady;
    }

    private void liveCheck() throws ReflectiveOperationException, Reject {
        // A synchronous protection callback can cancel the operation or start the controller.
        if (aborted || tile.isInvalid()
            || p.worldObj != world
            || !p.isEntityAlive()
            || !p.capabilities.allowEdit
            || p.capabilities.isCreativeMode != creative
            || p.inventory.currentItem != slot
            || p.openContainer != p.inventoryContainer
            || (magic == null && ((IAlignment) machine).getExtendedFacing() != facing)) throw new Reject("changed");
        if (magic != null) {
            if (magic.busy()) throw new Reject("magicBusy");
            return;
        }
        if (workEnabled() || (Boolean) active.invoke(tile)
            || maxProgress.getInt(machine) != 0
            || progress.getInt(machine) > 0
            || god && ((Boolean) rendering.invoke(data) || ((Number) battery.invoke(data)).longValue() != 0))
            throw new Reject("stop");
    }

    // No inventory mutation before the break is authorised and the old cell is verified absent.
    // A receipt can only be earned once per removed cell, even when the next event is cancelled.
    private void recheckCompleted() throws Reject {
        for (int i = 0; i < index; i++) if (!changes.get(i)
            .matches(world, true)) throw new Reject("changed");
    }

    private boolean resumedChecked;
    private int removalBase;

    private void removeWindow(long deadline) throws ReflectiveOperationException, Reject {
        int first = index;
        findNeighbours();
        guard();
        route.validate();
        boolean paced = removalCuts != null;
        SectionUpdates packets = god || chip || star ? SectionUpdates.create(world, changes.size() - index) : null;
        // Finish a full read-only pass after confirmation, then check every cell again
        // immediately before its Forge event. Never rescan the tail on every slice.
        if (!prechecked) {
            while (validated < changes.size()) {
                if ((validated & 255) == 0 && System.nanoTime() >= deadline) return;
                Change c = changes.get(validated);
                if (validated < first) {
                    if (!c.matches(world, true)) throw new Reject("changed");
                } else protect(c, packets);
                validated++;
            }
            prechecked = true;
            if (paced && deadline - System.nanoTime() < 5000000L) return;
        }
        if (paced) chunks.beginDisplay(world, area);
        boolean body = paced && removalFrame < removalCuts.length;
        int stop = body ? removalBase + removalCuts[removalFrame] : changes.size();
        LightPreload light = removal == null || paced && !body ? null : removal.frame(removalFrame);
        boolean bag = route.kind() == 0;
        BulkPayment returns = creative ? null : bag ? new BulkPayment(p, null) : route.returns();
        try (BulkPayment bill = returns) {
            boolean lit = light != null && (body || first == 0) && light.begin();
            try {
                while (index < stop) {
                    if (!body && index != first && System.nanoTime() >= deadline) break;
                    if (((index - first) & 127) == 0) {
                        if (index - first == 1024 && (god || chip || star))
                            MachineUpdates.reserve(world, changes.size() - first);
                        guard();
                        route.validate();
                    }
                    Change c = changes.get(index);
                    protect(c, packets);
                    if (lit && c.port()) {
                        light.end(true);
                        lit = false;
                    }
                    BulkPayment.Line credit = creative ? null : bill.line(c.old);
                    if (MinecraftForge.EVENT_BUS
                        .post(new BlockEvent.BreakEvent(c.x, c.y, c.z, world, c.before, c.from, p)))
                        throw new Reject("protected");
                    liveCheck();
                    if (!c.current(world, packets)) throw new Reject("changed");
                    if (magic != null && MagicStructure.MATRIX.equals(magic.id)
                        && c.before == tile.getBlockType()
                        && c.from == 4) {
                        Change foot = changes.get(index + 1);
                        protect(foot);
                        if (MinecraftForge.EVENT_BUS
                            .post(new BlockEvent.BreakEvent(foot.x, foot.y, foot.z, world, foot.before, foot.from, p)))
                            throw new Reject("protected");
                        guard();
                        protect(c);
                        protect(foot);
                        BulkPayment.Line other = creative ? null : bill.line(foot.old);
                        if (!world.setBlock(c.x, c.y, c.z, Blocks.air, 0, 0) || !c.absent(world, packets))
                            throw new Reject("changed");
                        boolean committed = false;
                        try {
                            if (!foot.matches(world, false)) throw new Reject("changed");
                            if (!world.setBlock(foot.x, foot.y, foot.z, Blocks.air, 0, 0) || !foot.matches(world, true))
                                throw new Reject("changed");
                            if (credit != null) {
                                credit.credit++;
                                other.credit++;
                                if (bag) {
                                    credit.fromBag++;
                                    other.fromBag++;
                                }
                            }
                            index += 2;
                            committed = true;
                        } finally {
                            if (!committed && c.matches(world, true)) {
                                if (!world.setBlock(c.x, c.y, c.z, c.before, c.from, 2) && c.matches(world, true)) {
                                    if (credit != null) {
                                        credit.credit++;
                                        if (bag) credit.fromBag++;
                                    }
                                    index++;
                                }
                            }
                        }
                        if (index == first + 2) invalidateStructure();
                        world.markBlockForUpdate(c.x, c.y, c.z);
                        world.markBlockForUpdate(foot.x, foot.y, foot.z);
                        world.notifyBlockChange(c.x, c.y, c.z, c.before);
                        world.notifyBlockChange(foot.x, foot.y, foot.z, foot.before);
                        continue;
                    }
                    int flags = packets == null || c.state != null ? 0 : packets.flags(c.x, c.y, c.z);
                    if (!MachineUpdates
                        .write(body && c.state == null ? updates : null, world, c.x, c.y, c.z, Blocks.air, 0, flags)
                        || !c.absent(world, packets)) throw new Reject("changed");
                    if (credit != null) {
                        credit.credit++;
                        if (bag) credit.fromBag++;
                    }
                    index++;
                    c.removed(world);
                    if (index == 1) invalidateStructure();
                    if (packets == null || c.state != null) world.markBlockForUpdate(c.x, c.y, c.z);
                    else packets.mark(c.x, c.y, c.z);
                    world.notifyBlockChange(c.x, c.y, c.z, c.before);
                }
            } finally {
                if (lit) light.end(index == stop);
                if (packets != null) packets.publish();
            }
        }
        if (returns != null && returns.unresolved()) throw new Reject("returnCheck");
        if (body && index == stop) removalFrame++;
    }

    private void replaceWindow(long deadline) throws ReflectiveOperationException, Reject {
        int first = index;
        int end = Math.min(changes.size(), first + 512);
        findNeighbours();
        guard();
        route.validate();
        if (resuming && !resumedChecked) recheckCompleted();
        resumedChecked = true;
        BulkPayment returns = creative ? null : route.returns();
        BulkPayment payment = creative ? null : route.returns();
        try (BulkPayment receipts = returns; BulkPayment bill = payment) {
            for (int i = index; i < end; i++) {
                Change c = changes.get(i);
                protect(c);
                if (c.target == null || c.after == Blocks.air || c.after.hasTileEntity() || c.target.hasTagCompound())
                    throw new Reject("unsupported");
                if (bill != null) bill.line(c.target).required++;
            }
            if (bill != null) bill.reserve();
            while (index < end) {
                if (index != first && System.nanoTime() >= deadline) break;
                if (((index - first) & 127) == 0) {
                    guard();
                    route.validate();
                }
                Change c = changes.get(index);
                protect(c);
                if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(c.x, c.y, c.z, world, c.before, c.from, p)))
                    throw new Reject("protected");
                liveCheck();
                if (!c.matches(world, false)) throw new Reject("changed");
                BulkPayment.Line credit = creative ? null : bill.line(c.target),
                    returnLine = creative ? null : receipts.line(c.old);
                BlockSnapshot old = BlockSnapshot.getBlockSnapshot(world, c.x, c.y, c.z);
                boolean committed = false;
                try {
                    if (!MachineUpdates.write(updates, world, c.x, c.y, c.z, c.after, c.to, 0)
                        || !c.matches(world, true)) throw new Reject("changed");
                    if (ForgeEventFactory.onPlayerBlockPlace(p, old, ForgeDirection.getOrientation(side))
                        .isCanceled()) throw new Reject("protected");
                    liveCheck();
                    if (!c.matches(world, true)) throw new Reject("changed");
                    if (credit != null) {
                        credit.spend();
                        returnLine.credit++;
                    }
                    committed = true;
                    index++;
                    if (index == 1) invalidateStructure();
                } finally {
                    if (!committed && c.matches(world, true)) {
                        world.setBlock(c.x, c.y, c.z, c.before, c.from, 2);
                        if (c.matches(world, true)) {
                            if (credit != null) {
                                credit.spend();
                                returnLine.credit++;
                            }
                            index++;
                        }
                    }
                }
                world.markBlockForUpdate(c.x, c.y, c.z);
                world.notifyBlockChange(c.x, c.y, c.z, c.before);
            }
        }
        if (returns != null && (returns.unresolved() || payment.unresolved())) throw new Reject("returnCheck");
    }

    private boolean step(long deadline) throws Reject, ReflectiveOperationException {
        if (phase == Phase.REVIEW) {
            if (!(p.openContainer instanceof TerminalMenu) || !((TerminalMenu) p.openContainer).review
                || ((TerminalMenu) p.openContainer).controller != tile) return false;
            relightReady(deadline);
            if (System.nanoTime() > until) {
                p.closeScreen();
                tell(p, "expired");
                return false;
            }
            return true;
        }
        guard();
        route.validate();
        switch (phase) {
            case CAPTURE:
                if (!chunks.prepare(p, tile, machine, trigger, facing, deadline)) return true;
                expireSaved();
                Resume saved = SAVED.get(p.getUniqueID());
                if (saved != null && saved.matches(this)
                    && saved.index > 0
                    && saved.index < saved.changes.size()
                    && saved.changes.get(0)
                        .matches(world, true)) {
                    changes = new ArrayList<>(saved.changes);
                    index = saved.index;
                    shared = saved.shared;
                    resuming = true;
                    partial = saved.partial;
                    unsafe = saved.unsafe;
                    deferred.addAll(saved.devices);
                    for (Change port : saved.ports) {
                        if (port.matches(world, false)) ports.add(port);
                        else unsafe++;
                    }
                    if (index >= changes.size() && ports.isEmpty()) throw new Reject("unsafe");
                    findNeighbours();
                    phase = Phase.RECHECK;
                    return true;
                }
                boolean formedNow = capturePieces();
                findNeighbours();
                if (formedNow) {
                    reserveScan();
                    phase = Phase.SCAN;
                }
                // An empty first cell is not evidence that the rest of a prior
                // teardown is still empty. Rebuilds can be missing exactly this cell.
                else if (fragments()) {
                    reserveScan();
                    phase = Phase.SCAN;
                } else if (remaining()) {
                    partial = true;
                    phase = Phase.PLAN;
                } else throw new Reject(dismantle ? "noAnchor" : "unsupported");
                return true;
            case SCAN:
                if (collect(deadline)) {
                    if (partial && changes.isEmpty() && ports.isEmpty() && shared == 0) remaining();
                    phase = Phase.PLAN;
                }
                return true;
            case RECHECK:
                if (reviewed && burst) {
                    phase = Phase.PLAN;
                    return true;
                }
                if (testIndex == 0) findNeighbours();
                while (testIndex < changes.size() && System.nanoTime() < deadline) {
                    Change c = changes.get(testIndex);
                    if (testIndex < index) {
                        if (!c.matches(world, true)) {
                            if (resuming && !reviewed
                                && (magic != null ? magic.formed() > 0 : formedField.getBoolean(machine))) {
                                SAVED.remove(p.getUniqueID());
                                index = 0;
                            }
                            throw new Reject("changed");
                        }
                    } else {
                        // A newly loaded beacon has a different TileEntity instance. Make
                        // a fresh receipt only before a new review, never after confirmation.
                        if (resuming && !reviewed
                            && dismantle
                            && chip
                            && c.state != null
                            && !c.port()
                            && !c.matches(world, false)
                            && world.blockExists(c.x, c.y, c.z)
                            && world.getBlock(c.x, c.y, c.z) == c.before
                            && world.getBlockMetadata(c.x, c.y, c.z) == c.from) {
                            StructuralPart live = StructuralPart
                                .beacon(world.getTileEntity(c.x, c.y, c.z), c.before, c.from);
                            if (live == null || !ItemStack.areItemStacksEqual(live.item, c.old))
                                throw new Reject("changed");
                            c = new Change(c.x, c.y, c.z, c.before, c.from, live.item, null, live);
                            changes.set(testIndex, c);
                        }
                        protect(c);
                        if (resuming && !reviewed) route.plan(c.target, c.old);
                    }
                    testIndex++;
                }
                if (testIndex == changes.size()) phase = Phase.PLAN;
                return true;
            case PLAN:
                route.preflight();
                if (!reviewed) {
                    reviewed = true;
                    prepareRemoval();
                    phase = Phase.REVIEW;
                    until = System.nanoTime() + 60000000000L;
                    cpw.mods.fml.common.network.internal.FMLNetworkHandler.openGui(
                        p,
                        AdvancedTerminal.instance,
                        TerminalMenu.REVIEW + side,
                        world,
                        tile.xCoord,
                        tile.yCoord,
                        tile.zCoord);
                    return true;
                }
                // Both burst paths refresh the snapshot immediately before mutating the world.
                if (burst) {
                    if (!relightReady(deadline)) return true;
                } else findNeighbours();
                tell(p, "start", changes.size() - index);
                phase = Phase.APPLY;
                return true;
            case APPLY:
                if (burst) {
                    if (dismantle) {
                        if (removalCuts == null) removeWindow(System.nanoTime() + MaintenanceTiming.COMMIT_NANOS);
                        else do {
                            long began = System.nanoTime();
                            int old = index;
                            removeWindow(deadline);
                            if (index == old) break;
                            long cost = System.nanoTime() - began;
                            removalCost = removalCost == 0 ? cost : (removalCost * 2 + cost) / 3;
                            if (System.nanoTime() + Math.max(cost, removalCost) + 1500000L >= deadline) break;
                        } while (index < changes.size() && System.nanoTime() < deadline);
                    } else do {
                        replaceWindow(deadline);
                    } while (index < changes.size() && System.nanoTime() < deadline);
                    if (index == changes.size()) {
                        if (removalCuts != null && updates != null) updates.afterLastBreak();
                        phase = Phase.FINISH;
                    }
                    return true;
                }
                if (++rounds % 20 == 0) findNeighbours();
                int count = 0;
                while (index < changes.size() && count++ < 4096 && System.nanoTime() < deadline)
                    apply(changes.get(index));
                if (index == changes.size()) phase = Phase.FINISH;
                else if (rounds % 100 == 0) tell(p, "progress", index, changes.size());
                return true;
            case FINISH:
                SAVED.values()
                    .removeIf(r -> r.tile.get() == tile);
                rememberLeft();
                if (chip) invalidateStructure();
                if (magic != null && index > 0) magic.afterEdit();
                boolean formed = magic == null && (Boolean) check.invoke(machine, true, tile);
                if (!dismantle && formed && Settings.ultimate(p.getHeldItem())) {
                    // Persist the new tiers only after the controller accepts the finished layout.
                    ItemStack plan = Plans.working(p.getHeldItem(), tile, machine);
                    Settings.set(plan, Option.MODE, 0);
                    for (Option o : Option.ALL) if (o.numeric() && o != Option.MASTER
                        && Settings.read(config, o) > 0
                        && (mode != 2 || o == Option.COIL)) Settings.set(plan, o, Settings.read(config, o));
                    Plans.store(p.getHeldItem(), plan, tile, machine);
                    p.inventory.markDirty();
                    p.inventoryContainer.detectAndSendChanges();
                }
                if (!dismantle && !formed) tell(p, "recheck", index);
                else tell(p, dismantle ? "removed" : "replaced", index, shared);
                if (dismantle && unsafe > 0) tell(p, "retained", unsafe);
                if (dismantle && shared == 0 && unsafe == 0)
                    AdvancedTerminal.BUILDS.idlePlan.offer(p, p.getHeldItem(), tile, side, true);
                return false;
            default:
                throw new Reject("failed");
        }
    }

    private void apply(Change c) throws ReflectiveOperationException, Reject {
        protect(c);
        if (MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(c.x, c.y, c.z, world, c.before, c.from, p)))
            throw new Reject("protected");
        // A handler may have changed the player, the machine or this position synchronously.
        guard();
        if (!c.matches(world, false)) throw new Reject("changed");
        BlockSnapshot snapshot = dismantle ? null : BlockSnapshot.getBlockSnapshot(world, c.x, c.y, c.z);
        boolean committed = false;
        String warning;
        try {
            if (updates != null) updates.begin(c.x, c.y, c.z, dismantle);
            try {
                if (!world.setBlock(c.x, c.y, c.z, c.after, c.to, 0) || !c.matches(world, true))
                    throw new Reject("changed");
            } finally {
                if (updates != null) updates.end();
            }
            if (!dismantle) {
                if (ForgeEventFactory.onPlayerBlockPlace(p, snapshot, ForgeDirection.getOrientation(side))
                    .isCanceled()) throw new Reject("protected");
                guard();
                edit(c.x, c.y, c.z);
                if (!c.matches(world, true)) throw new Reject("changed");
            }
            if (dismantle && c.state != null) {
                // Re-placing a machine with world metadata would make a different machine.
                // Confirm the removed item once, even when a storage grid lost its disk.
                c.removed(world);
                warning = route.finishPart(c.old);
            } else warning = route.settle(c.target, c.old);
            committed = true;
            index++;
            if (index == 1) invalidateStructure();
        } finally {
            if (!committed) {
                if (c.matches(world, true)) world.setBlock(c.x, c.y, c.z, c.before, c.from, 2);
                if (!c.matches(world, false)) LOG.severe("Terminal rollback conflict at " + c.signature());
            }
        }
        world.markBlockForUpdate(c.x, c.y, c.z);
        world.notifyBlockChange(c.x, c.y, c.z, c.before);
        if (warning != null) {
            LOG.warning(
                "Terminal settlement stopped: " + warning + " player=" + p.getUniqueID() + " at " + c.signature());
            throw new Reject(warning);
        }
    }
}
