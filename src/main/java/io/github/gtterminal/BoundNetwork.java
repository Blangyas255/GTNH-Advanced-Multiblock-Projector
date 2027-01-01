package io.github.gtterminal;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.registry.GameRegistry;

/** A coordinate is a lookup hint only. Never persist a grid, player identity or access decision. */
final class BoundNetwork implements AeSupply.Direct {

    private static final String KEY = "gtterminal.bound";
    private static final Logger LOG = Logger.getLogger("gtterminal");
    private final EntityPlayerMP player;
    private final TileEntity tile;
    private final int dimension;
    private final ForgeDirection face;
    private final Object source;
    private boolean disabled, failedDebit;
    // Keep only recent matching types for this operation, never stock counts.
    private final ItemStack[] recent = new ItemStack[12];
    private int used;
    private Object recentGrid;

    private static boolean ultimate(ItemStack hand) {
        return hand != null && hand.getItem() != null
            && hand.getItem() == GameRegistry.findItem("gtterminal", "ultimate_terminal");
    }

    private static boolean tell(EntityPlayerMP player, String key, Object... args) {
        player.addChatMessage(new ChatComponentTranslation("gtterminal.bind." + key, args));
        return true;
    }

    static boolean bind(EntityPlayerMP p, ItemStack hand, TileEntity tile, int side) {
        if (tile == null || !ultimate(hand) || Api.INSTANCE == null || !Api.INSTANCE.host.isInstance(tile))
            return false;
        int x = tile.xCoord, y = tile.yCoord, z = tile.zCoord;
        if (p instanceof FakePlayer || p.worldObj.isRemote
            || !p.isEntityAlive()
            || hand != p.getHeldItem()
            || side < 0
            || side > 5
            || p.getDistanceSq(x + .5, y + .5, z + .5) > 64
            || tile.isInvalid()
            || !p.worldObj.blockExists(x, y, z)
            || p.worldObj.getTileEntity(x, y, z) != tile
            || !p.worldObj.canMineBlock(p, x, y, z)
            || !p.canPlayerEdit(x, y, z, side, hand)) return tell(p, "denied");
        NBTTagCompound tag = hand.hasTagCompound() ? hand.getTagCompound() : new NBTTagCompound();
        NBTTagCompound old = tag.getCompoundTag(KEY);
        boolean clear = tag.hasKey(KEY, 10) && old.getInteger("dim") == p.dimension
            && old.getInteger("x") == x
            && old.getInteger("y") == y
            && old.getInteger("z") == z;
        if (clear) {
            tag.removeTag(KEY);
            if (tag.hasNoTags()) hand.setTagCompound(null);
        } else {
            try {
                Api api = Api.INSTANCE;
                ForgeDirection face = ForgeDirection.getOrientation(side);
                Object node = api.node.invoke(tile, face);
                if (node == null) {
                    face = ForgeDirection.UNKNOWN;
                    node = api.node.invoke(tile, face);
                }
                // GT implements IGridHost on every machine tile, including unrelated machines.
                if (node == null && !tile.getClass()
                    .getName()
                    .startsWith("appeng.")) return false;
                Object grid = api.activeGrid(node);
                if (grid == null) return tell(p, "offline");
                if (!api.allowed(grid, p)) return tell(p, "denied");
                NBTTagCompound link = new NBTTagCompound();
                link.setInteger("dim", p.dimension);
                link.setInteger("x", x);
                link.setInteger("y", y);
                link.setInteger("z", z);
                link.setInteger("side", face.ordinal());
                tag.setTag(KEY, link);
                hand.setTagCompound(tag);
                Settings.set(hand, Option.SOURCE, 1);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return tell(p, "offline");
            }
        }
        p.inventory.markDirty();
        p.inventoryContainer.detectAndSendChanges();
        return clear ? tell(p, "cleared") : tell(p, "linked", p.dimension, x, y, z);
    }

    static boolean linked(ItemStack hand) {
        return hand != null && hand.hasTagCompound()
            && hand.getTagCompound()
                .hasKey(KEY, 10);
    }

    static BoundNetwork open(EntityPlayerMP p, ItemStack hand) {
        if (!hand.hasTagCompound() || !hand.getTagCompound()
            .hasKey(KEY, 10)
            || !ultimate(hand)
            || p instanceof FakePlayer
            || p.worldObj.isRemote
            || Api.INSTANCE == null) return null;
        NBTTagCompound link = hand.getTagCompound()
            .getCompoundTag(KEY);
        int x = link.getInteger("x"), y = link.getInteger("y"), z = link.getInteger("z");
        int side = link.getInteger("side");
        if (link.getInteger("dim") != p.dimension || side < 0 || side > 6 || !p.worldObj.blockExists(x, y, z))
            return null;
        TileEntity tile = p.worldObj.getTileEntity(x, y, z);
        if (!Api.INSTANCE.host.isInstance(tile) || tile.isInvalid()
            || !p.worldObj.canMineBlock(p, x, y, z)
            || !p.canPlayerEdit(x, y, z, side, hand)) return null;
        try {
            return new BoundNetwork(p, tile, ForgeDirection.getOrientation(side));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private BoundNetwork(EntityPlayerMP player, TileEntity tile, ForgeDirection face)
        throws ReflectiveOperationException {
        this.player = player;
        this.tile = tile;
        dimension = player.dimension;
        this.face = face;
        this.source = Api.INSTANCE.playerSource.newInstance(player, null);
    }

    boolean drawReady() {
        try {
            return player.worldObj == tile.getWorldObj()
                && player.worldObj.canMineBlock(player, tile.xCoord, tile.yCoord, tile.zCoord)
                && player.canPlayerEdit(tile.xCoord, tile.yCoord, tile.zCoord, face.ordinal(), player.getHeldItem())
                && route(false) != null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError inaccessible) {
            disabled = true;
            return false;
        }
    }

    private Object authorizedGrid() throws ReflectiveOperationException {
        if (disabled || tile.isInvalid()
            || !player.worldObj.blockExists(tile.xCoord, tile.yCoord, tile.zCoord)
            || player.worldObj.getTileEntity(tile.xCoord, tile.yCoord, tile.zCoord) != tile) return null;
        Api api = Api.INSTANCE;
        Object grid = api.activeGrid(api.node.invoke(tile, face));
        return grid != null && api.allowed(grid, player) ? grid : null;
    }

    private Object pinnedGrid;

    // AE grids can split or be replaced at the same coordinates. Only a live
    // object identity proves this is still the source of a pending return.
    private static final java.util.Map<String, java.lang.ref.WeakReference<Object>> destinations = new java.util.HashMap<>();

    static synchronized String identity(Object grid) {
        if (grid == null) return "";
        destinations.values()
            .removeIf(ref -> ref.get() == null);
        for (java.util.Map.Entry<String, java.lang.ref.WeakReference<Object>> entry : destinations.entrySet())
            if (entry.getValue()
                .get() == grid) return entry.getKey();
        String token = java.util.UUID.randomUUID()
            .toString();
        destinations.put(token, new java.lang.ref.WeakReference<>(grid));
        return token;
    }

    void stamp(NBTTagCompound record) {
        record.setInteger("dim", dimension);
        record.setInteger("x", tile.xCoord);
        record.setInteger("y", tile.yCoord);
        record.setInteger("z", tile.zCoord);
        record.setInteger("side", face.ordinal());
        record.setString("grid", identity(pinnedGrid));
    }

    boolean destination(NBTTagCompound record) {
        return record.hasKey("grid", 8) && tile.getWorldObj() != null
            && record.getInteger("dim") == tile.getWorldObj().provider.dimensionId
            && record.getInteger("x") == tile.xCoord
            && record.getInteger("y") == tile.yCoord
            && record.getInteger("z") == tile.zCoord
            && record.getInteger("side") == face.ordinal()
            && ready()
            && pinnedGrid != null
            && record.getString("grid")
                .equals(identity(pinnedGrid));
    }

    /** A maintenance operation never silently changes its return destination. */
    private Object route(boolean deposit) throws ReflectiveOperationException {
        Object grid = authorizedGrid();
        if (grid == null || (pinnedGrid != null && grid != pinnedGrid)) return null;
        Api api = Api.INSTANCE;
        if (deposit
            && !(boolean) api.allowed.invoke(api.cache.invoke(grid, api.security), player, api.injectPermission))
            return null;
        pinnedGrid = grid;
        return grid;
    }

    boolean ready() {
        try {
            return drawReady() && route(true) != null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disabled = true;
            return false;
        }
    }

    /**
     * A simulation returns the quantity that storage can accept or supply, ignoring recharge time.
     * Maintenance requests are for a single block. A preflighted reservation can transfer a counted stack. The powered
     * AE helper returns a REMAINDER
     * on deposit and a WITHDRAWAL on extraction. No simulated stack is ever reused for payment.
     */
    boolean craftable(ItemStack sample) {
        if (sample == null || sample.hasTagCompound() || disabled || failedDebit) return false;
        try {
            Api api = Api.INSTANCE;
            Object grid = route(false);
            if (grid == null) return false;
            Object craftPermission = api.permissions.getField("CRAFT")
                .get(null);
            if (!(Boolean) api.allowed.invoke(api.cache.invoke(grid, api.security), player, craftPermission))
                return false;
            Object query = api.create.invoke(api.helper, sample.copy());
            if (query == null) return false;
            CraftApi craft = CraftApi.instance;
            if (craft != null) {
                Object cache = api.cache.invoke(grid, craft.crafting);
                if (cache != null) return ((java.util.Map<?, ?>) craft.patterns.invoke(cache)).containsKey(query);
            }
            Object storage = api.inventory.invoke(api.cache.invoke(grid, api.storage));
            if (storage == null) return false;
            Object exact = api.list.getReturnType()
                .getMethod("findPrecise", api.stack)
                .invoke(api.list.invoke(storage), query);
            return exact != null && (Boolean) api.stack.getMethod("isCraftable")
                .invoke(exact);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // Older grids can still report quantities even without pattern lookup.
            return false;
        }
    }

    int transfer(ItemStack sample, int count, boolean deposit, boolean simulate) {
        if (!simulate && count != 1) return 0;
        return move(sample, count, deposit, simulate);
    }

    int move(ItemStack sample, int count, boolean deposit, boolean simulate) {
        if (count <= 0 || count > 1000000
            || sample == null
            || sample.stackSize != 1
            || sample.hasTagCompound()
            || failedDebit
            || disabled) return 0;
        boolean committing = false;
        try {
            Api api = Api.INSTANCE;
            Object grid = route(deposit);
            if (grid == null) return 0;
            Object power = api.cache.invoke(grid, api.energy);
            if ((double) api.power.invoke(power, 1d, api.simulate, api.multiplier) < 1d) return 0;
            Object items = api.inventory.invoke(api.cache.invoke(grid, api.storage));
            Object request = api.create.invoke(api.helper, sample.copy());
            if (items == null || request == null) return 0;
            api.setSize.invoke(request, (long) count);
            Object result;
            if (simulate) result = (deposit ? api.inject : api.extract).invoke(items, request, api.simulate, source);
            else {
                committing = true;
                result = (deposit ? api.insert : api.withdraw).invoke(api.helper, power, items, request, source);
            }
            long n = 0;
            if (result != null) {
                n = (long) api.size.invoke(result);
                ItemStack returned = (ItemStack) api.item.invoke(result);
                if (n < 0 || n > count
                    || returned == null
                    || !returned.isItemEqual(sample)
                    || !ItemStack.areItemStackTagsEqual(sample, returned))
                    throw new IllegalStateException("Unexpected AE storage response");
            }
            return deposit ? count - (int) n : (int) n;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disabled = true;
            failedDebit = committing;
            if (committing) BulkPayment.uncertain(player, this, sample, count, deposit);
            LOG.log(
                Level.WARNING,
                "ME " + (deposit ? "deposit" : "withdrawal") + " interrupted; commit=" + committing,
                e);
            return 0;
        }
    }

    // Read ahead only for plain, immutable casing variants on a verified structure.
    // The counts are advisory for this single native pass. Every debit is still one
    // powered extraction after Forge's placement callbacks, against the live grid.
    private final java.util.IdentityHashMap<net.minecraft.item.Item, int[]> probes = new java.util.IdentityHashMap<>();
    private boolean readAhead;

    void nextPass(boolean enabled) {
        readAhead = enabled;
        probes.clear();
    }

    private boolean probe(ItemStack stack) {
        int m = stack.getItemDamage();
        if (!readAhead || disabled
            || m < 0
            || m > 15
            || stack.hasTagCompound()
            || !(stack.getItem() instanceof net.minecraft.item.ItemBlock)) return false;
        int[] amounts = probes.get(stack.getItem());
        if (amounts == null) {
            net.minecraft.block.Block block = net.minecraft.block.Block.getBlockFromItem(stack.getItem());
            if (block == null || block.hasTileEntity()) return false;
            amounts = new int[16];
            probes.put(stack.getItem(), amounts);
        }
        if (amounts[m] == 0) amounts[m] = transfer(stack, 64, false, true);
        if (amounts[m] <= 0) return false;
        amounts[m]--;
        return true;
    }

    @Override
    public boolean failedDebit() {
        return failedDebit;
    }

    @Override
    public Boolean takeOne(ItemStack stack, boolean simulate) {
        if (failedDebit) return Boolean.FALSE;
        if (simulate && probe(stack)) return Boolean.TRUE;
        Api api = Api.INSTANCE;
        boolean committing = false;
        try {
            Object grid = route(false);
            if (grid == null) return null;
            Object power = api.cache.invoke(grid, api.energy);
            Object items = api.inventory.invoke(api.cache.invoke(grid, api.storage));
            Object request = api.create.invoke(api.helper, stack);
            if (request == null || items == null || (long) api.size.invoke(request) != 1L) return null;
            Object result;
            if (simulate) {
                if ((double) api.power.invoke(power, 1d, api.simulate, api.multiplier) < 1d) return null;
                result = api.extract.invoke(items, request, api.simulate, source);
            } else {
                // AE's poweredExtraction checks energy, debits the actual quantity and records player stats.
                committing = true;
                result = api.withdraw.invoke(api.helper, power, items, request, source);
            }
            if (result == null) return null;
            ItemStack actual = (ItemStack) api.item.invoke(result);
            boolean ok = (long) api.size.invoke(result) == 1L && actual != null
                && stack.isItemEqual(actual)
                && ItemStack.areItemStackTagsEqual(stack, actual);
            if (!ok && committing) {
                failedDebit = true;
                BulkPayment.uncertain(player, this, stack, 1, false);
            }
            return ok;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disabled = true;
            failedDebit = committing;
            if (committing) BulkPayment.uncertain(player, this, stack, 1, false);
            LOG.log(Level.WARNING, "Bound ME source became unavailable", e);
            return committing ? Boolean.FALSE : null;
        }
    }

    @Override
    public ItemStack takeOne(Predicate<ItemStack> filter, boolean simulate) {
        if (failedDebit || disabled) return null;
        Api api = Api.INSTANCE;
        try {
            Object grid = route(false);
            if (grid == null) return null;
            Object power = api.cache.invoke(grid, api.energy);
            if ((double) api.power.invoke(power, 1d, api.simulate, api.multiplier) < 1d) return null;
            if (grid != recentGrid) {
                recentGrid = grid;
                used = 0;
            }
            // Filters are often rebuilt per position. Test each remembered type against the current
            // filter, then recheck its exact stock and permissions using the same path as a casing.
            for (int i = 0; i < used; i++) {
                ItemStack sample = recent[i];
                if (!filter.test(sample.copy())) continue;
                Boolean result = takeOne(sample, simulate);
                if (result != null) return result ? remember(sample, i) : null;
                if (disabled) return null;
                recent[i--] = recent[--used];
            }
            Object items = api.inventory.invoke(api.cache.invoke(grid, api.storage));
            if (items == null) return null;
            for (Object entry : (Iterable<?>) api.list.invoke(items)) {
                if (entry == null || (long) api.size.invoke(entry) <= 0L) continue;
                ItemStack sample = (ItemStack) api.item.invoke(entry);
                if (sample == null || sample.getItem() == null) continue;
                sample.stackSize = 1;
                if (!filter.test(sample)) continue;
                Boolean result = takeOne(sample, simulate);
                if (result != null) return result ? remember(sample, Math.min(used, recent.length - 1)) : null;
                if (disabled) return null;
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            disabled = true;
            LOG.log(Level.WARNING, "Could not enumerate a bound ME source", e);
        }
        return null;
    }

    private ItemStack remember(ItemStack sample, int index) {
        if (index == used) used++;
        if (index > 0) System.arraycopy(recent, 0, recent, 1, index);
        recent[0] = sample;
        return sample.copy();
    }

    // The optional crafting API is isolated: incompatible versions never disable ME storage.
    private static final class CraftApi {

        static final CraftApi instance = init();

        private static CraftApi init() {
            try {
                return new CraftApi();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                LOG.log(Level.FINE, "No compatible ME crafting API", e);
                return null;
            }
        }

        final Api a = Api.INSTANCE;
        final Class<?> crafting = Api.type("networking.crafting.ICraftingGrid");
        final Class<?> cpu = Api.type("networking.crafting.ICraftingCPU");
        final Class<?> job = Api.type("networking.crafting.ICraftingJob");
        final Object permission = a.permissions.getField("CRAFT")
            .get(null);
        final Method patterns = crafting.getMethod("getCraftingMultiPatterns");
        final Method cpus = crafting.getMethod("getCpus");
        final Method busy = cpu.getMethod("isBusy");
        final Method standalone = cpu.getMethod("isCraftingLinkStandalone");
        final Method finalStack = cpu.getMethod("getFinalMultiOutput");
        final Method simulate = job.getMethod("isSimulation");
        final Method output = job.getMethod("getOutput");
        final Method begin = crafting.getMethod(
            "beginCraftingJob",
            net.minecraft.world.World.class,
            a.grid.getReturnType(),
            a.baseSource,
            a.stack,
            Api.type("networking.crafting.ICraftingCallback"));
        final Method submit = crafting.getMethod(
            "submitJob",
            job,
            Api.type("networking.crafting.ICraftingRequester"),
            cpu,
            boolean.class,
            a.baseSource);

        CraftApi() throws ReflectiveOperationException {}

        boolean same(Object value, ItemStack sample) throws ReflectiveOperationException {
            if (!a.create.getReturnType()
                .isInstance(value)) return false;
            ItemStack actual = (ItemStack) a.item.invoke(value);
            return actual != null && actual.isItemEqual(sample) && ItemStack.areItemStackTagsEqual(sample, actual);
        }
    }

    private Object authorizedCraft() throws ReflectiveOperationException {
        CraftApi c = CraftApi.instance;
        Api a = Api.INSTANCE;
        if (c == null || failedDebit || !drawReady()) return null;
        Object grid = route(false);
        if (grid == null || !(Boolean) a.allowed.invoke(a.cache.invoke(grid, a.security), player, c.permission))
            return null;
        return a.cache.invoke(grid, c.crafting);
    }

    boolean canOrder() throws ReflectiveOperationException {
        return authorizedCraft() != null;
    }

    // Only standalone jobs deliver to network storage. Outputs promised to an interface
    // or another requesting machine do not count toward this player's available supply.
    int inProgress(ItemStack sample) throws ReflectiveOperationException {
        Object cache = authorizedCraft();
        if (cache == null) return -1;
        CraftApi c = CraftApi.instance;
        long count = 0;
        for (Object cpu : (Iterable<?>) c.cpus.invoke(cache)) {
            if (!(Boolean) c.busy.invoke(cpu) || !(Boolean) c.standalone.invoke(cpu)) continue;
            Object output = c.finalStack.invoke(cpu);
            if (c.same(output, sample)) count += Math.max(0, Math.min(StockView.CAP, (Long) c.a.size.invoke(output)));
        }
        return (int) Math.min(StockView.CAP, count);
    }

    java.util.concurrent.Future<?> calculate(ItemStack sample, int count) throws ReflectiveOperationException {
        Object cache = authorizedCraft();
        if (cache == null || !Ingredient.plain(sample) || count <= 0 || count > 262144) return null;
        CraftApi c = CraftApi.instance;
        Object request = c.a.create.invoke(c.a.helper, sample.copy());
        c.a.setSize.invoke(request, (long) count);
        return (java.util.concurrent.Future<?>) c.begin
            .invoke(cache, player.worldObj, pinnedGrid, source, request, null);
    }

    /**
     * Optional read-only detail view of a failed AE simulation. It uses the
     * original job inventory, never a second live item withdrawal.
     */
    void missingInputs(Object job, MissingInputs report) {
        try {
            CraftApi c = CraftApi.instance;
            if (c == null || job == null || !(Boolean) c.simulate.invoke(job) || authorizedCraft() == null) {
                report.omitted++;
                return;
            }
            Api a = c.a;
            Object storage = c.job.getMethod("getStorageAtBeginning")
                .invoke(job);
            if (!a.inventoryType.isInstance(storage)) {
                report.omitted++;
                return;
            }
            Object plan = a.storageHelper.getReturnType()
                .getMethod("createAEStackList")
                .invoke(a.helper);
            c.job.getMethod("populatePlan", Api.type("storage.data.IItemList"))
                .invoke(job, plan);
            Method copy = a.stack.getMethod("copy");
            int inspected = 0, found = 0;
            for (Object entry : (Iterable<?>) plan) {
                if (++inspected > 2048) {
                    report.omitted++;
                    break;
                }
                if (entry == null) continue;
                long need = (Long) a.size.invoke(entry);
                if (need <= 0) continue;
                Object request = copy.invoke(entry);
                // Query all available items in the job's own snapshot. A limit
                // of 'need' would undercount shared stock across failed jobs.
                a.setSize.invoke(request, (long) Integer.MAX_VALUE);
                Object got = a.extract.invoke(storage, request, a.simulate, source);
                long have = got == null ? 0 : (Long) a.size.invoke(got);
                if (!a.create.getReturnType()
                    .isInstance(entry)) {
                    if (need > have) report.omitted++;
                    continue;
                }
                ItemStack sample = (ItemStack) a.item.invoke(entry);
                if (sample == null || sample.hasTagCompound()) {
                    if (need > have) report.omitted++;
                    continue;
                }
                sample = sample.copy();
                sample.stackSize = 1;
                report.add(sample, need, have);
                if (need > have) found++;
                if (report.entries.size() >= MaterialBook.TYPES) {
                    report.omitted++;
                    break;
                }
            }
            if (found == 0) report.omitted++;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            report.omitted++;
        }
    }

    int submit(Object job, ItemStack sample, int count) throws ReflectiveOperationException {
        Object cache = authorizedCraft();
        if (cache == null) return CraftOrders.DENIED;
        CraftApi c = CraftApi.instance;
        if (job == null || !c.job.isInstance(job)) return CraftOrders.FAILED;
        if ((Boolean) c.simulate.invoke(job)) return CraftOrders.INPUT;
        Object out = c.output.invoke(job);
        if (!c.same(out, sample) || (Long) c.a.size.invoke(out) != count) return CraftOrders.CHANGED;
        // Use AE's own player request. Do not extract recipe ingredients here or store
        // an ICraftingLink on an item. The CPU owns a submitted job even after logout.
        Object link = c.submit.invoke(cache, job, null, null, false, source);
        return link == null ? CraftOrders.CPU : CraftOrders.ACCEPTED;
    }

    /** Resolve the optional AE2 API lazily once. No dependency on AE implementation classes. */
    private static final class Api {

        static final Api INSTANCE = load();

        private static Api load() {
            try {
                return new Api();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                LOG.log(Level.FINE, "No compatible AE2 API", e);
                return null;
            }
        }

        private static Class<?> type(String name) throws ClassNotFoundException {
            return Class.forName("appeng.api." + name);
        }

        final Class<?> host = type("networking.IGridHost");
        final Class<?> energy = type("networking.energy.IEnergyGrid");
        final Class<?> security = type("networking.security.ISecurityGrid");
        final Class<?> storage = type("networking.storage.IStorageGrid");
        final Class<?> permissions = type("config.SecurityPermissions");
        final Class<?> action = type("config.Actionable");
        final Class<?> inventoryType = type("storage.IMEInventory");
        final Class<?> baseSource = type("networking.security.BaseActionSource");
        final Class<?> stack = type("storage.data.IAEStack");
        final Class<?> powerType = type("networking.energy.IEnergySource");
        final Class<?> multiplierType = type("config.PowerMultiplier");
        final Object permission = permissions.getField("EXTRACT")
            .get(null);
        final Object injectPermission = permissions.getField("INJECT")
            .get(null);
        final Object simulate = action.getField("SIMULATE")
            .get(null);
        final Object multiplier = multiplierType.getField("CONFIG")
            .get(null);
        final Method node = host.getMethod("getGridNode", ForgeDirection.class);
        final Method active = node.getReturnType()
            .getMethod("isActive");
        final Method grid = node.getReturnType()
            .getMethod("getGrid");
        final Method cache = grid.getReturnType()
            .getMethod("getCache", Class.class);
        final Method allowed = security.getMethod("hasPermission", EntityPlayer.class, permissions);
        final Method powered = energy.getMethod("isNetworkPowered");
        final Method power = powerType.getMethod("extractAEPower", double.class, action, multiplierType);
        final Method inventory = storage.getMethod("getItemInventory");
        final Method list = inventory.getReturnType()
            .getMethod("getStorageList");
        final Method extract = inventoryType.getMethod("extractItems", stack, action, baseSource);
        final Method size = stack.getMethod("getStackSize");
        final Method setSize = stack.getMethod("setStackSize", long.class);
        final Method inject = inventoryType.getMethod("injectItems", stack, action, baseSource);
        final Constructor<?> playerSource = type("networking.security.PlayerSource")
            .getConstructor(EntityPlayer.class, type("networking.security.IActionHost"));
        final Method storageHelper = type("IAppEngApi").getMethod("storage");
        final Object helper = storageHelper.invoke(
            type("AEApi").getMethod("instance")
                .invoke(null));
        final Method create = storageHelper.getReturnType()
            .getMethod("createItemStack", ItemStack.class);
        final Method item = create.getReturnType()
            .getMethod("getItemStack");
        final Method withdraw = storageHelper.getReturnType()
            .getMethod("poweredExtraction", powerType, inventoryType, create.getReturnType(), baseSource);

        final Method insert = storageHelper.getReturnType()
            .getMethod("poweredInsert", powerType, inventoryType, create.getReturnType(), baseSource);

        Api() throws ReflectiveOperationException {}

        Object activeGrid(Object n) throws ReflectiveOperationException {
            if (n == null || !(boolean) active.invoke(n)) return null;
            Object g = grid.invoke(n);
            return g != null && (boolean) powered.invoke(cache.invoke(g, energy)) ? g : null;
        }

        boolean allowed(Object g, EntityPlayerMP p) throws ReflectiveOperationException {
            return (boolean) allowed.invoke(cache.invoke(g, security), p, permission);
        }
    }
}
