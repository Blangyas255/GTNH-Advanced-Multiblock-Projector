package io.github.gtterminal;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.ConfigurationHandler;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructableProvider;
import com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Server thread only. A job never keeps chunks loaded or runs in the background after logout. */
public final class BuildManager {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final long MS = 1000000L;
    private static final long INITIAL_SLICE = 5500000L, MAX_SLICE = 13 * MS;
    private final Map<EntityPlayerMP, Job> jobs = new LinkedHashMap<>();
    private final Map<EntityPlayerMP, Long> lastUse = new WeakHashMap<>();
    private long tickStart, previousTick, lastSharedStep;
    private ServerPolicy serverPolicy;
    private Job active;
    private long preparedAt;
    final IdlePlan idlePlan = new IdlePlan();

    boolean mayPrepare() {
        return active == null && jobs.isEmpty() && !UltimateWork.pending();
    }

    boolean preloadingAllowed() {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) return false;
        if (!server.isDedicatedServer() && LocalServer.isPrivate(server)) return true;
        if (serverPolicy == null) serverPolicy = ServerPolicy.load();
        return serverPolicy.instant;
    }

    boolean lookAheadAllowed() {
        MinecraftServer s = MinecraftServer.getServer();
        // The server's instant placement setting remains independent of read-only work.
        return s != null && (previousTick < 48 * MS || s.getTickCounter() % 4 == 0);
    }

    void prepareMenu(PreparedStructure structure) {
        if (structure == null || structure.done() || active != null || !jobs.isEmpty() || UltimateWork.pending())
            return;
        long now = System.nanoTime();
        if (now - preparedAt < 25000000L || now - tickStart >= 30000000L) return;
        preparedAt = now;
        structure.prepare(now + 4300000L);
    }

    static IConstructable resolve(TileEntity tile, int side) {
        MagicStructure magic = MagicStructure.forTile(tile);
        if (magic != null) return magic;
        if (tile instanceof IConstructableProvider) return ((IConstructableProvider) tile).getConstructable();
        if (tile instanceof IConstructable) return (IConstructable) tile;
        if (tile != null && IMultiblockInfoContainer.contains(tile.getClass())) {
            ExtendedFacing facing = tile instanceof IAlignment ? ((IAlignment) tile).getExtendedFacing()
                : ExtendedFacing.of(ForgeDirection.getOrientation(side));
            return IMultiblockInfoContainer.<TileEntity>get(tile.getClass())
                .toConstructable(tile, facing);
        }
        return null;
    }

    private static void tell(EntityPlayerMP player, String key, Object... args) {
        player.addChatMessage(new ChatComponentTranslation("gtterminal.build." + key, args));
    }

    private boolean ready(EntityPlayerMP player) {
        Long start = lastUse.get(player);
        long delay = Math.max(50, ConfigurationHandler.INSTANCE.getAutoPlaceInterval()) * 1000000L;
        return start == null || System.nanoTime() - start >= delay;
    }

    boolean working(EntityPlayerMP p) {
        return jobs.containsKey(p) || active != null && active.actor == p;
    }

    boolean resume(Job job) {
        EntityPlayerMP p = job.actor;
        if (!job.suspended || !job.valid(p)
            || working(p)
            || job.busy()
            || UltimateWork.pending(p)
            || UltimateWork.occupied(job.tile)) return false;
        for (Job other : jobs.values()) if (other.tile == job.tile) return false;
        if (!job.check.approve()) return false;
        job.suspended = false;
        jobs.put(p, job);
        return true;
    }

    boolean occupied(EntityPlayerMP p) {
        return active != null || jobs.containsKey(p) || UltimateWork.pending(p) || !ready(p);
    }

    boolean use(EntityPlayerMP player, ItemStack hand, World world, int x, int y, int z, int side) {
        if (player.worldObj != world || !world.blockExists(x, y, z)) return false;
        TileEntity tile = world.getTileEntity(x, y, z);
        IConstructable machine = resolve(tile, side);
        if (machine == null) return false;
        boolean planNeeded = Settings.read(hand, Option.MODE) < 2 && !Plans.automatic(hand)
            && Plans.index(hand, tile, machine) < 0;
        if (!player.isSneaking() || planNeeded) {
            cancel(player);
            if (side >= 0 && side < 6 && player.getDistanceSq(x + .5, y + .5, z + .5) <= 64)
                cpw.mods.fml.common.network.internal.FMLNetworkHandler
                    .openGui(player, AdvancedTerminal.instance, TerminalMenu.PREVIEW + side, world, x, y, z);
            return true;
        }
        return execute(player, hand, tile, side, machine, Plans.working(hand, tile, machine));
    }

    // Building is allowed on a new controller with the work toggle on. Never mutate a live recipe.
    // Keep the optional GT class out of non-GT controllers and the client class loader.
    private static final class Running {

        static final Class<?> multi, base;
        static final java.lang.reflect.Field max;
        static final java.lang.reflect.Method active;
        static {
            try {
                multi = Class.forName("gregtech.api.metatileentity.implementations.MTEMultiBlockBase");
                base = Class.forName("gregtech.api.interfaces.tileentity.IGregTechTileEntity");
                max = multi.getField("mMaxProgresstime");
                active = base.getMethod("isActive");
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }

        static boolean test(TileEntity tile, IConstructable target) {
            if (target instanceof MagicStructure) return ((MagicStructure) target).busy();
            if (!multi.isInstance(target) || !base.isInstance(tile)) return false;
            try {
                if (max.getInt(target) > 0 || (Boolean) active.invoke(tile)) return true;
                if ("tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods".equals(
                    target.getClass()
                        .getName())) {
                    Object d = target.getClass()
                        .getMethod("getData")
                        .invoke(target);
                    return (Boolean) d.getClass()
                        .getMethod("isRenderActive")
                        .invoke(d)
                        || ((Number) d.getClass()
                            .getMethod("getInternalBattery")
                            .invoke(d)).longValue() != 0;
                }
                return false;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError conflict) {
                return true;
            }
        }
    }

    boolean execute(EntityPlayerMP player, ItemStack hand, TileEntity tile, int side, IConstructable machine,
        ItemStack config) {
        return execute(player, hand, tile, side, machine, config, null);
    }

    boolean execute(EntityPlayerMP player, ItemStack hand, TileEntity tile, int side, IConstructable machine,
        ItemStack config, PreparedStructure preload) {
        return execute(player, hand, tile, side, machine, config, preload, false);
    }

    boolean execute(EntityPlayerMP player, ItemStack hand, TileEntity tile, int side, IConstructable machine,
        ItemStack config, PreparedStructure preload, boolean projected) {
        try {
            if (active != null || jobs.containsKey(player) || UltimateWork.pending(player)) return true;
            if (UltimateWork.occupied(tile)) {
                tell(player, "busy");
                return true;
            }
            for (Job other : jobs.values()) if (other.tile == tile) {
                tell(player, "busy");
                return true;
            }
            if (!ready(player)) {
                tell(player, "cooldown");
                return true;
            }
            Job job = new Job(player, hand, tile, side, machine, config);
            if (!job.valid(player)) {
                tell(player, "denied");
                return true;
            }
            if (!player.capabilities.isCreativeMode && !BulkPayment.reclaim(player, hand)) return true;
            lastUse.put(player, System.nanoTime());
            int mode = Settings.read(config, Option.MODE);
            if (mode >= 2) {
                if (!Settings.ultimate(hand)) {
                    tell(player, "denied");
                    return true;
                }
                lastUse.put(player, System.nanoTime());
                Settings.set(hand, Option.MODE, 0);
                player.inventory.markDirty();
                player.inventoryContainer.detectAndSendChanges();
                UltimateWork.start(player, hand, tile, side, machine, mode, config);
                return true;
            }
            if (Running.test(tile, machine)) {
                tell(player, "running");
                return true;
            }
            if (mode < 2 && Settings.mirror(config) != 0) {
                try {
                    if (!(machine instanceof IAlignment)) {
                        tell(player, "mirror");
                        return true;
                    }
                    IAlignment align = (IAlignment) machine;
                    if (align.getFlip() != Settings.flip(config)) {
                        if (machine.getClass()
                            .getField("mMachine")
                            .getBoolean(machine) || !align.checkedSetFlip(Settings.flip(config))) {
                            tell(player, "mirror");
                            return true;
                        }
                        job = new Job(player, hand, tile, side, machine, config);
                        if (!job.valid(player)) {
                            tell(player, "denied");
                            return true;
                        }
                    }
                } catch (ReflectiveOperationException | RuntimeException e) {
                    tell(player, "mirror");
                    return true;
                }
            }
            job.projected = projected;
            if (job.creative || projected) job.check = new PlacementCheck(job);
            if (job.creative || machine instanceof ISurvivalConstructable) {
                if (preload != null && preload.matches(player, tile, machine, job.trigger)) {
                    job.prepared = preload;
                    preload = null;
                }
                if (job.prepared == null && job.state.continuous)
                    job.prepared = idlePlan.take(player, tile, machine, job.trigger);
                jobs.put(player, job);
            } else tell(player, "unsupported");
            return true;
        } finally {
            if (preload != null) preload.discard();
        }
    }

    private boolean step(EntityPlayerMP player, Job job, boolean single, ServerPolicy policy, long deadline) {
        try {
            boolean accelerate = single || policy.accelerate;
            int budget = Math.max(1, ConfigurationHandler.INSTANCE.getAutoPlaceBudget());
            TerminalWalk walk = job.walk;
            if (accelerate && walk.large) budget = job.budget;
            if (policy.accelerate) budget = Math.min(4096, budget);
            if (walk.instant) budget = 262144;
            long start = System.nanoTime();
            job.lastStep = start;
            job.lastTick = MinecraftServer.getServer()
                .getTickCounter();
            int built, consumed;
            if (Running.test(job.tile, job.target)) {
                tell(player, "running");
                return false;
            }
            if (job.extended && BoundNetwork.linked(job.original)) {
                if (job.network == null) job.network = BoundNetwork.open(player, job.original);
                if (job.network == null || !job.network.drawReady()) {
                    tell(player, "network", job.state.total);
                    return false;
                }
            }
            if (job.prepared != null && job.state.rounds == 0) {
                if (job.projected && job.prepared.usable()
                    && !job.prepared.started()
                    && job.network != null
                    && CraftOrders.missing(job.prepared.book, player, job.network)) {
                    PlacementPrompt.materials(job, job.prepared.book);
                    if (!job.suspended) tell(player, "changed");
                    return false;
                }
                if (job.prepared.done() && (walk.instant || !job.simpleBulk
                    || job.prepared.status() == 3 && job.extended && BoundNetwork.linked(job.original))) {
                    if (!job.prepared.apply(job, job.network, deadline)) return true;
                }
                job.prepared.discard();
                job.prepared = null;
                if (walk.instant && System.nanoTime() >= deadline) {
                    job.nativePending = true;
                    return true;
                }
            }
            if (job.network != null)
                job.network.nextPass(accelerate && job.state.continuous && (job.simpleBulk || job.walk.instant));
            AeSupply.Direct direct = job.network;
            try (AeSupply supply = AeSupply.create(player, job.extended, direct)) {
                supply.configure(job.trigger);
                ISurvivalBuildEnvironment env = ISurvivalBuildEnvironment.create(supply, player);
                if (job.state.continuous) {
                    walk.enter(deadline);
                    walk.supply = supply;
                }
                try {
                    built = ((ISurvivalConstructable) job.target).survivalConstruct(job.trigger.copy(), budget, env);
                } finally {
                    if (job.state.continuous) walk.leave();
                }
                consumed = supply.consumed();
                if (supply.failedDebit()) {
                    tell(player, "debit", job.state.total + consumed);
                    return false;
                }
            }
            if (walk.changedRepeatedly(consumed)) {
                tell(player, "changed");
                return false;
            }
            long elapsed = System.nanoTime() - start;
            if (accelerate && walk.large) {
                // Controllers can multiply the count or apply it separately to each piece.
                // The walker enforces the common deadline even as the count grows.
                long allowance = deadline - start;
                if (elapsed > allowance + 6 * MS) job.budget = Math.max(16, job.budget / 2);
                else if (consumed > 0 && elapsed <= allowance + 2 * MS)
                    job.budget = Math.min(4096, job.budget + job.budget / 2);
            }
            RunState.Result state = job.state
                .accept(built, consumed, walk.yielded, walk.section > 0, walk.stopped, walk.unloaded);
            if (walk.instant && state == RunState.Result.MORE) {
                if (walk.yielded) return true;
                // ACCEPT_STOP after placing a hatch ends this controller call, not this tick.
                // Resume from that same visited socket only if a debit was confirmed.
                if (walk.stopped && consumed > 0 && !walk.yielded && job.state.rounds < 16) return true;
                if (walk.yielded || walk.stopped || walk.section == 0) {
                    tell(player, "stoppedInstant", job.state.total);
                    return false;
                }
                job.validateFinal();
                job.complete = true;
                tell(player, "done", job.state.total);
                return false;
            }
            if (state == RunState.Result.MORE) {
                if (job.state.rounds == 1) {
                    if (job.state.total > 0) tell(player, "started", job.state.total);
                    else tell(player, "locating");
                } else if (job.state.rounds % 100 == 0) tell(player, "progress", job.state.total);
                return true;
            }
            if (state == RunState.Result.DONE) {
                job.validateFinal();
                job.complete = true;
            }
            tell(player, state.key, job.state.total);
        } catch (UltimateWork.Reject stop) {
            player.addChatMessage(stop.message);
        } catch (RuntimeException | LinkageError e) {
            LOG.log(Level.WARNING, "Stopped construction after a controller error", e);
            tell(player, "error");
        }
        return false;
    }

    // Measure the whole tick, including world and machine updates outside survivalConstruct.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void beginTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            tickStart = System.nanoTime();
            WorkChunks.drain(false);
            Blueprint.tick();
            if (MinecraftServer.getServer()
                .getTickCounter() % 20 == 0) ChipCheck.expire();
            if (MinecraftServer.getServer()
                .getTickCounter() % 200 == 0) UltimateWork.expireSaved();
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void finishTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            if (mayPrepare()) idlePlan.idle(this);
            previousTick = jobs.isEmpty() && !UltimateWork.pending() ? 0 : System.nanoTime() - tickStart;
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        SectionNotice.sendPending();
        if (jobs.isEmpty() && !UltimateWork.pending()) return;
        MinecraftServer server = MinecraftServer.getServer();
        // A running single-player world can be opened to LAN between two batches.
        boolean single = jobs.size() <= 1 && !server.isDedicatedServer() && LocalServer.isPrivate(server);
        boolean shared = server.isDedicatedServer() || LocalServer.isPublic(server);
        if (shared && serverPolicy == null) serverPolicy = ServerPolicy.load();
        ServerPolicy policy = shared ? serverPolicy : ServerPolicy.NATIVE;
        boolean adaptive = single || policy.accelerate;
        // A shared tick allowance with round-robin rotation avoids multiplying costs per player.
        long start = System.nanoTime();
        if (policy.accelerate && lastSharedStep != 0 && start - lastSharedStep < 32 * MS) return;
        long cap = single ? MAX_SLICE : policy.budgetNanos;
        long end = start + (policy.accelerate && previousTick >= 45 * MS ? MS : cap);
        if (UltimateWork.pending()) {
            long limit = jobs.isEmpty() ? end : start + (end - start) / 2;
            if (jobs.isEmpty() && (single || policy.instant) && UltimateWork.applying())
                limit = MaintenanceTiming.fastDeadline(tickStart, start, limit);
            long headroom = 34 * MS - (start - tickStart);
            if (headroom > MS || server.getTickCounter() % 4 == 0)
                UltimateWork.tick(Math.min(limit, start + Math.max(MS, headroom)));
        }
        int left = jobs.size();
        while (left-- > 0 && !jobs.isEmpty() && System.nanoTime() < end) {
            Iterator<Map.Entry<EntityPlayerMP, Job>> it = jobs.entrySet()
                .iterator();
            Map.Entry<EntityPlayerMP, Job> entry = it.next();
            EntityPlayerMP player = entry.getKey();
            Job job = entry.getValue();
            if (!job.valid(player)) {
                it.remove();
                job.finish();
                tell(player, "cancelled", job.state.total);
                continue;
            }
            // Do not send an unserved player to the back if validation exhausted the time.
            if (policy.accelerate && System.nanoTime() >= end) break;
            it.remove();
            if (job.lastTick != server.getTickCounter() && (job.state.rounds == 0 || adaptive || ready(player))) {
                long now = System.nanoTime();
                long slice = adaptive ? job.allowance(now, now - tickStart, previousTick, cap) : INITIAL_SLICE;
                if (policy.accelerate) slice = Math.min(slice, Math.max(MS, (end - now) / (left + 1)));
                if (slice > 0 && now < end) {
                    lastUse.put(player, now);
                    if (policy.accelerate) lastSharedStep = start;
                    // Only time exhaustion can continue an unfinished pass. Denials stop the job.
                    try {
                        if (!job.chunks.prepare(
                            player,
                            job.tile,
                            job.target,
                            job.trigger,
                            job.facing,
                            Math.min(end, now + slice))) {
                            jobs.put(player, job);
                            continue;
                        }
                    } catch (UltimateWork.Reject stop) {
                        player.addChatMessage(stop.message);
                        job.finish();
                        continue;
                    } catch (RuntimeException | LinkageError error) {
                        LOG.log(Level.WARNING, "Could not load projection area", error);
                        job.finish();
                        tell(player, "error");
                        continue;
                    }
                    if (job.check != null && (!job.check.passed || job.creative)) {
                        active = job;
                        try {
                            if (!job.check.scan(Math.min(end, now + slice))) {
                                if (!job.suspended) jobs.put(player, job);
                                continue;
                            }
                            if (job.creative) {
                                if (!job.check.creative(Math.min(end, now + slice))) {
                                    jobs.put(player, job);
                                    continue;
                                }
                                job.complete = true;
                                tell(player, "creative");
                                job.finish();
                                continue;
                            }
                        } catch (UltimateWork.Reject stop) {
                            player.addChatMessage(stop.message);
                            job.finish();
                            continue;
                        } catch (ReflectiveOperationException | RuntimeException | LinkageError problem) {
                            LOG.log(Level.WARNING, "Cannot validate this projection", problem);
                            tell(player, "error");
                            job.finish();
                            continue;
                        } finally {
                            active = null;
                        }
                    }
                    boolean instant = job.state.continuous && (single || policy.instant);
                    boolean direct = job.extended && BoundNetwork.linked(job.original);
                    job.walk.instant = instant && (job.simpleBulk || job.compiledInstant);
                    if (!job.nativePending && job.state.rounds == 0
                        && job.state.continuous
                        && PreparedStructure.supported(job.target)
                        && (instant || job.projected || job.prepared != null || !job.simpleBulk)) {
                        if (job.busy()) {
                            job.finish();
                            tell(player, "running");
                            continue;
                        }
                        if (job.prepared == null)
                            job.prepared = new PreparedStructure(player, job.tile, job.target, job.trigger);
                        if (!job.prepared.prepare(Math.min(end, now + slice))) {
                            if (!job.notified) {
                                tell(player, "preload");
                                job.notified = true;
                            }
                            jobs.put(player, job);
                            continue;
                        }
                        job.compiledInstant = job.prepared.fast() && (direct || !job.simpleBulk);
                        job.walk.instant = instant && job.compiledInstant;
                    }
                    long deadline = Math.min(end, now + slice);
                    if (job.walk.instant && job.simpleBulk && job.prepared != null && direct && !job.prepared.paced())
                        deadline = System.nanoTime() + MaintenanceTiming.COMMIT_NANOS;
                    else if (job.walk.instant && jobs.isEmpty() && !UltimateWork.pending())
                        deadline = MaintenanceTiming.fastDeadline(tickStart, now, deadline);
                    boolean again;
                    active = job;
                    try {
                        do {
                            again = step(player, job, single, policy, deadline);
                        } while (again && job.walk.instant
                            && job.prepared == null
                            && !job.walk.yielded
                            && job.valid(player)
                            && System.nanoTime() < deadline);
                    } finally {
                        active = null;
                    }
                    if (!again) {
                        job.finish();
                        continue;
                    }
                }
            }
            jobs.put(player, job);
        }
    }

    void cancel(EntityPlayerMP player) {
        if (active != null && active.actor == player) active.cancelled = true;
        UltimateWork.cancel(player);
        Job old = jobs.remove(player);
        if (old != null) {
            old.finish();
            tell(player, "cancelled", old.state.total);
        }
    }

    @SubscribeEvent
    public void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.player instanceof EntityPlayerMP) UltimateWork.cancel((EntityPlayerMP) event.player);
        if (event.player instanceof EntityPlayerMP) {
            Blueprint.reset((EntityPlayerMP) event.player);
            idlePlan.drop((EntityPlayerMP) event.player);
        }
        Job job = jobs.remove(event.player);
        if (job != null) job.finish();
        lastUse.remove(event.player);
    }

    void clear() {
        idlePlan.clear();
        UltimateWork.clear();
        for (Job job : jobs.values()) job.finish();
        jobs.clear();
        WorkChunks.drain(true);
        lastUse.clear();
        tickStart = previousTick = lastSharedStep = 0;
        serverPolicy = null;
    }

    // Keep the client-only IntegratedServer reference out of the dedicated server's class.
    private static final class LocalServer {

        static boolean isPublic(MinecraftServer server) {
            return server instanceof IntegratedServer && ((IntegratedServer) server).getPublic();
        }

        static boolean isPrivate(MinecraftServer server) {
            return server instanceof IntegratedServer && !((IntegratedServer) server).getPublic()
                && server.getCurrentPlayerCount() == 1;
        }
    }

    static final class Job {

        final EntityPlayerMP actor;
        PreparedStructure prepared;
        RecentLayout builtLayout;
        boolean notified, cancelled, compiledInstant, projected, complete, suspended, nativePending;
        PlacementCheck check;

        boolean busy() {
            return Running.test(tile, target);
        }

        final World world;
        final TileEntity tile;
        final int x, y, z, side, slot;
        final IConstructable target;
        final ItemStack original, trigger;
        final boolean extended, creative, simpleBulk;
        BoundNetwork network;
        final RunState state;
        final ExtendedFacing facing;
        final WorkChunks chunks = new WorkChunks();
        final TerminalWalk walk;
        int budget = 256, lastTick, healthy, deferred;
        long slice = INITIAL_SLICE, lastStep;

        Job(EntityPlayerMP player, ItemStack hand, TileEntity tile, int side, IConstructable target, ItemStack config) {
            this.actor = player;
            this.world = player.worldObj;
            this.tile = tile;
            this.x = tile.xCoord;
            this.y = tile.yCoord;
            this.z = tile.zCoord;
            this.side = side;
            this.slot = player.inventory.currentItem;
            this.target = target;
            String kind = target.getClass()
                .getName();
            simpleBulk = "tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods".equals(kind)
                || "com.science.gtnl.common.machine.multiblock.LapotronChip".equals(kind)
                || "com.science.gtnl.common.machine.multiblock.RealArtificialStar".equals(kind);
            this.original = hand.copy();
            this.trigger = Settings.trigger(config, player);
            Settings.forController(trigger, target);
            this.creative = player.capabilities.isCreativeMode;
            this.extended = Settings.read(config, Option.SOURCE) == 1;
            this.state = new RunState(Settings.read(config, Option.MODE) == 0);
            this.walk = new TerminalWalk(world, false);
            this.walk.allowFixedShape(target);
            this.facing = target instanceof IAlignment ? ((IAlignment) target).getExtendedFacing() : null;
        }

        private boolean sameController() {
            return !tile.isInvalid() && world.blockExists(x, y, z)
                && world.getTileEntity(x, y, z) == tile
                && BuildManager.resolve(tile, side) == target;
        }

        void validateFinal() {
            if (!walk.deferredCheck || !sameController()) return;
            if (builtLayout != null && !busy() && builtLayout.schedule(target, tile, Running.base)) {
                walk.deferredCheck = false;
                LOG.info("Controller queued its native post-build check within two ticks");
                return;
            }
            walk.enter(Long.MAX_VALUE);
            try {
                target.getClass()
                    .getMethod("checkStructure", boolean.class, Running.base)
                    .invoke(target, true, tile);
                walk.deferredCheck = false;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Final structure check failed", e);
            } finally {
                walk.leave();
            }
        }

        void finish() {
            if (suspended) return;
            chunks.close();
            if (complete && target instanceof MagicStructure) ((MagicStructure) target).afterEdit();
            if (projected) Blueprint.finished(actor, complete);
            if (prepared != null) prepared.discard();
            if (complete && builtLayout != null && sameController()) walk.finishCasings(tile);
            walk.finish();
            if (!walk.deferredCheck) return;
            try {
                if (sameController()) target.getClass()
                    .getMethod("onMachineBlockUpdate")
                    .invoke(target);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                LOG.log(Level.WARNING, "Unable to request a deferred check", e);
            }
        }

        long allowance(long now, long spent, long previous, long cap) {
            // Do not repeat a full build slice during every catch-up tick after a stall.
            if (now - lastStep < 32 * MS) return 0;
            if (previous >= 35 * MS || spent >= 30 * MS) {
                slice = Math.max(2 * MS, slice / 2);
                healthy = 0;
            } else if (previous > 0 && previous < 25 * MS && spent < 18 * MS) {
                if (++healthy == 3) {
                    slice = Math.min(cap, slice + 2 * MS);
                    healthy = 0;
                }
            } else healthy = 0;

            // Leave headroom for the controller's post-placement checks and later handlers.
            // A consistently overloaded world still gets a small slice every fourth attempt.
            long room = 34 * MS - spent;
            if (room < MS || previous >= 45 * MS) {
                if (++deferred < 4) return 0;
                room = MS;
            }
            deferred = 0;
            return Math.min(walk.heavy() ? cap : slice, room);
        }

        boolean valid(EntityPlayerMP p) {
            return valid(p, p.inventoryContainer);
        }

        boolean valid(EntityPlayerMP p, net.minecraft.inventory.Container open) {
            return !cancelled && p == actor
                && p.isEntityAlive()
                && p.capabilities.allowEdit
                && p.capabilities.isCreativeMode == creative
                && p.worldObj == world
                && p.inventory.currentItem == slot
                && p.openContainer == open
                && ItemStack.areItemStacksEqual(original, p.getHeldItem())
                && p.getDistanceSq(x + .5, y + .5, z + .5) <= 64
                && world.blockExists(x, y, z)
                && !tile.isInvalid()
                && world.getTileEntity(x, y, z) == tile
                && (!(tile instanceof IInventory) || ((IInventory) tile).isUseableByPlayer(p))
                && (!(tile instanceof IConstructableProvider)
                    || ((IConstructableProvider) tile).getConstructable() == target)
                && (facing == null || ((IAlignment) target).getExtendedFacing() == facing)
                && world.canMineBlock(p, x, y, z)
                && p.canPlayerEdit(x, y, z, side, p.getHeldItem());
        }
    }
}
