package io.github.gtterminal;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidTankInfo;
import net.minecraftforge.fluids.IFluidHandler;

import com.gtnewhorizon.structurelib.structure.IStructureElement;

/**
 * Optional, stateful components. The structural position and the returned item are
 * separate: an Et Futurum beacon drops a vanilla beacon, and a GT hatch's item damage
 * is the machine ID, never the world metadata. No calls to GT getDrops during preview.
 */
final class StructuralPart {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final String BASE = "gregtech.api.metatileentity.BaseMetaTileEntity";
    private static final String IMPL = "gregtech.api.metatileentity.implementations.";
    final boolean port;
    final ItemStack item;
    private final WeakReference<TileEntity> reference;
    private final UUID owner;

    private StructuralPart(TileEntity te, ItemStack item, boolean isPort, UUID player) {
        reference = new WeakReference<>(te);
        this.item = item;
        port = isPort;
        owner = player;
    }

    static boolean hasExactStack(IStructureElement.BlocksToPlace choices, ItemStack old) {
        if (choices == null || choices.getStacks() == null) return false;
        for (ItemStack s : choices.getStacks()) {
            if (s != null && s.stackSize == 1 && !s.hasTagCompound() && s.isItemEqual(old)) return true;
        }
        return false;
    }

    // A wildcard, ore predicate, or "not air" cannot by itself authorize taking a block.
    // For unknown add-ons accept only explicit structure ingredients with an ordinary
    // removal hook. Containers and custom drops on block removal require a specific adapter.
    private static final ClassValue<Boolean> PASSIVE = new ClassValue<Boolean>() {

        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                for (String id : new String[] { "breakBlock", "func_149749_a" }) try {
                    Method m = type.getMethod(id, World.class, int.class, int.class, int.class, Block.class, int.class);
                    return m.getDeclaringClass() == Block.class;
                } catch (NoSuchMethodException ignored) {}
            } catch (LinkageError | RuntimeException incompatible) {
                return false;
            }
            return false;
        }
    };

    static boolean ordinary(Block b, ItemStack s, IStructureElement.BlocksToPlace choices) {
        return !b.hasTileEntity() && !b.getMaterial()
            .isLiquid()
            && s.getItem() instanceof ItemBlock
            && Block.getBlockFromItem(s.getItem()) == b
            && PASSIVE.get(b.getClass())
            && hasExactStack(choices, s);
    }

    static StructuralPart beacon(TileEntity te, Block block, int meta) {
        if (meta != 0 || !safeBeacon(te)) return null;
        if (block != Blocks.beacon && !"ganymedes01.etfuturum.blocks.BlockNewBeacon".equals(
            block.getClass()
                .getName()))
            return null;
        Item actual = block.getItemDropped(meta, new Random(0), 0);
        if (actual == null
            || (actual != Item.getItemFromBlock(Blocks.beacon) && actual != Item.getItemFromBlock(block))) return null;
        return new StructuralPart(te, new ItemStack(actual, 1, 0), false, null);
    }

    private static boolean safeBeacon(TileEntity te) {
        if (te == null || te.isInvalid() || !(te instanceof TileEntityBeacon)) return false;
        if (te.getClass() != TileEntityBeacon.class && !"ganymedes01.etfuturum.tileentities.TileEntityNewBeacon".equals(
            te.getClass()
                .getName()))
            return false;
        TileEntityBeacon b = (TileEntityBeacon) te;
        return !b.hasCustomInventoryName() && b.getPrimaryEffect() == 0 && b.getSecondaryEffect() == 0 && empty(b);
    }

    private static boolean empty(IInventory v) {
        for (int i = 0; i < v.getSizeInventory(); i++) if (v.getStackInSlot(i) != null) return false;
        return true;
    }

    private static boolean safeDevice(TileEntity at, int meta) {
        if (at == null || at.isInvalid()) return false;
        String type = at.getClass()
            .getName();
        if (type.equals("thaumcraft.common.tiles.TilePedestal"))
            return meta == 1 && at instanceof IInventory && empty((IInventory) at);
        if (type.equals("thaumcraft.common.tiles.TileInfusionPillar")) return meta == 3;
        try {
            World w = at.getWorldObj();
            int x = at.xCoord, y = at.yCoord, z = at.zCoord;
            if (w == null || !w.blockExists(x, y, z) || w.getTileEntity(x, y, z) != at || at instanceof IInventory)
                return false;
            String b = at.getBlockType()
                .getClass()
                .getName();
            NBTTagCompound n = new NBTTagCompound();
            at.writeToNBT(n);
            for (String k : new String[] { "id", "x", "y", "z" }) n.removeTag(k);
            switch (type) {
                case "thaumcraft.common.tiles.TileNitor":
                    return meta == 1
                        && (b.equals("thaumcraft.common.blocks.BlockAiry")
                            || b.equals("makeo.gadomancy.common.blocks.BlockNode"))
                        && n.hasNoTags();
                case "emt.tile.TileElectricCloud":
                    return meta == 0 && b.equals("emt.block.BlockElectricCloud") && n.hasNoTags();
                case "thaumcraft.common.tiles.TileOwned":
                    // TC's warded glass is normally unbreakable. Only the exact owner may collect an
                    // otherwise unconfigured pane. The owner is rechecked by valid() after each event.
                    if (meta != 2 || !b.equals("thaumcraft.common.blocks.BlockCosmeticOpaque")
                        || n.getString("owner")
                            .isEmpty()
                        || !n.hasKey("access", 9)
                        || n.getTagList("access", 8)
                            .tagCount() != 0
                        || !((List<?>) at.getClass()
                            .getField("accessList")
                            .get(at)).isEmpty())
                        return false;
                    n.removeTag("owner");
                    n.removeTag("access");
                    return n.hasNoTags();
                case "thaumcraft.common.tiles.TileCrucible":
                    if (meta != 0 || !b.equals("thaumcraft.common.blocks.BlockMetalDevice")
                        || n.getInteger("Amount") != 0
                        || ((Number) at.getClass()
                            .getMethod("tagAmount")
                            .invoke(at)).intValue() != 0
                        || n.getTagList("Aspects", 10)
                            .tagCount() != 0
                        || n.getShort("Heat") != 0) return false;
                    if (!w.blockExists(x, y + 1, z)
                        || (w.getBlock(x, y + 1, z) == at.getBlockType() && w.getBlockMetadata(x, y + 1, z) == 10))
                        return false;
                    for (String k : new String[] { "Aspects", "Heat", "Amount", "FluidName", "Empty" }) n.removeTag(k);
                    return n.hasNoTags();
                case "thaumcraft.common.tiles.TileNodeConverter":
                    if (meta != 11 || !b.equals("thaumcraft.common.blocks.BlockStoneDevice")
                        || n.getInteger("status") != 0
                        || n.getInteger("count") != 0) return false;
                    n.removeTag("count");
                    n.removeTag("status");
                    return n.hasNoTags() && w.blockExists(x, y - 1, z) && w.getBlock(x, y - 1, z) == Blocks.air;
                case "thaumcraft.common.tiles.TileNodeStabilizer":
                    return meta == 10 && b.equals("thaumcraft.common.blocks.BlockStoneDevice")
                        && n.hasNoTags()
                        && w.blockExists(x, y + 1, z)
                        && w.getBlock(x, y + 1, z) == Blocks.air;
                default:
                    return false;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            return false;
        }
    }

    static StructuralPart thaum(TileEntity at, Block b, int meta) {
        if (!safeDevice(at, meta) || !"thaumcraft.common.blocks.BlockStoneDevice".equals(
            b.getClass()
                .getName()))
            return null;
        Item drop = b.getItemDropped(meta, new Random(0), 0);
        if (!(drop instanceof ItemBlock) || b.damageDropped(meta) != (meta == 3 ? 7 : 1)) return null;
        return new StructuralPart(at, new ItemStack(drop, 1, b.damageDropped(meta)), false, null);
    }

    static boolean isPort(TileEntity te) {
        if (te == null || !BASE.equals(
            te.getClass()
                .getName()))
            return false;
        try {
            Object m = te.getClass()
                .getMethod("getMetaTileEntity")
                .invoke(te);
            return Class.forName(IMPL + "MTEHatch")
                .isInstance(m);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            return false;
        }
    }

    static StructuralPart hatch(TileEntity te, Block block, EntityPlayerMP actor) {
        if (!isPort(te)) {
            if (te == null || te.isInvalid() || te.getBlockType() != block) return null;
            int meta = te.getBlockMetadata();
            if (!safeDevice(te, meta)) return null;
            try {
                ItemStack drop = new ItemStack(block, 1, meta);
                String type = te.getClass()
                    .getName();
                if (type.equals("thaumcraft.common.tiles.TileNitor")) {
                    Item item = (Item) Class.forName("thaumcraft.common.config.ConfigItems")
                        .getField("itemResource")
                        .get(null);
                    if (item == null || block != Class.forName("thaumcraft.common.config.ConfigBlocks")
                        .getField("blockAiry")
                        .get(null)) return null;
                    drop = new ItemStack(item, 1, 1);
                } else if (type.equals("thaumcraft.common.tiles.TileInfusionPillar")
                    || type.equals("thaumcraft.common.tiles.TilePedestal")
                    || !(drop.getItem() instanceof ItemBlock)
                    || Block.getBlockFromItem(drop.getItem()) != block
                    || block.damageDropped(meta) != meta) return null;
                StructuralPart part = new StructuralPart(te, drop, false, actor.getUniqueID());
                return part.valid(te) ? part : null;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
                return null;
            }
        }
        if (!"gregtech.common.blocks.BlockMachines".equals(
            block.getClass()
                .getName()))
            return null;
        try {
            int id = ((Number) te.getClass()
                .getMethod("getMetaTileID")
                .invoke(te)).intValue();
            if (id < 1 || id > 32766 || !safeHatch(te, id, actor.getUniqueID())) return null;
            ItemStack s = new ItemStack(block, 1, id);
            if (!(s.getItem() instanceof ItemBlock)) return null;
            return new StructuralPart(te, s, true, actor.getUniqueID());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
            return null;
        }
    }

    private static final String ADVANCED_BEAM = "gregtech.common.tileentities.machines.multi.beamcrafting.MTEHatchAdvancedOutputBeamline";

    private static boolean beam(String type) {
        return type.equals(ADVANCED_BEAM) || type.equals("gtnhlanth.common.hatch.MTEHatchInputBeamline")
            || type.equals("gtnhlanth.common.hatch.MTEHatchOutputBeamline");
    }

    // GT 5.09.54 reads particles into the live hatch, not the item produced by
    // dismantling. A newly formed LHC enables all particles. Any disabled entry
    // is a user setting and must keep that hatch in the world.
    private static boolean emptyBeam(Object m, TileEntity te) throws ReflectiveOperationException {
        Class<?> t = m.getClass();
        if (!beam(t.getName())) return true;
        if (t.getField("dataPacket")
            .get(m) != null
            || (Boolean) te.getClass()
                .getMethod("isActive")
                .invoke(te))
            return false;
        if (t.getName()
            .equals(ADVANCED_BEAM)) {
            Object accepted = t.getField("acceptedInputMap")
                .get(m);
            if (!(accepted instanceof java.util.Map)) return false;
            for (Object v : ((java.util.Map<?, ?>) accepted).values()) if (!Boolean.TRUE.equals(v)) return false;
        }
        return true;
    }

    static boolean supportedHatch(Object m) {
        if (m == null) return false;
        if (beam(
            m.getClass()
                .getName()))
            return true;
        if (!m.getClass()
            .getName()
            .startsWith(IMPL)) return false;
        switch (m.getClass()
            .getName()
            .substring(IMPL.length())) {
            case "MTEHatchInput":
            case "MTEHatchOutput":
            case "MTEHatchInputBus":
            case "MTEHatchOutputBus":
            case "MTEHatchEnergy":
            case "MTEHatchDynamo":
            case "MTEHatchMaintenance":
            case "MTEHatchMuffler":
            case "MTEHatchMultiInput":
            case "MTEHatchDataAccess":
            case "MTEHatchVoid":
            case "MTEHatchVoidBus":
                return true;
            default:
                return false;
        }
    }

    private static boolean safeHatch(TileEntity te, int id, UUID owner) {
        if (te == null || te.isInvalid()
            || !(te instanceof IInventory)
            || !BASE.equals(
                te.getClass()
                    .getName()))
            return false;
        try {
            Class<?> type = te.getClass();
            if (!owner.equals(
                type.getMethod("getOwnerUuid")
                    .invoke(te))
                || ((Number) type.getMethod("getMetaTileID")
                    .invoke(te)).intValue() != id)
                return false;
            Object m = type.getMethod("getMetaTileEntity")
                .invoke(te);
            if (!supportedHatch(m) || !emptyBeam(m, te)) return false;
            if (!empty((IInventory) te) || ((IInventory) te).hasCustomInventoryName()
                || ((Number) type.getMethod("getStoredEUuncapped")
                    .invoke(te)).longValue() != 0
                || ((Number) type.getMethod("getStoredSteam")
                    .invoke(te)).longValue() != 0
                || ((Number) type.getMethod("getUpgradeCount")
                    .invoke(te)).intValue() != 0
                || ((Number) type.getMethod("getColorization")
                    .invoke(te)).intValue() != -1)
                return false;
            Method covers = type.getMethod("hasCoverAtSide", ForgeDirection.class);
            for (ForgeDirection face : ForgeDirection.values()) {
                if (face != ForgeDirection.UNKNOWN && (Boolean) covers.invoke(te, face)) return false;
                if (te instanceof IFluidHandler) {
                    FluidTankInfo[] tanks = ((IFluidHandler) te).getTankInfo(face);
                    if (tanks != null) for (FluidTankInfo tank : tanks)
                        if (tank != null && tank.fluid != null && tank.fluid.amount > 0) return false;
                }
            }
            NBTTagCompound nbt = new NBTTagCompound();
            m.getClass()
                .getMethod("setItemNBT", NBTTagCompound.class)
                .invoke(m, nbt);
            return nbt.hasNoTags();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            return false;
        }
    }

    boolean valid(TileEntity te) {
        if (te == null || reference.get() != te || te.isInvalid()) return false;
        if (port) return safeHatch(te, item.getItemDamage(), owner);
        if (te instanceof TileEntityBeacon) return safeBeacon(te);
        if (!safeDevice(te, te.getBlockMetadata())) return false;
        if ("thaumcraft.common.tiles.TileOwned".equals(
            te.getClass()
                .getName())) {
            try {
                String name = (String) te.getClass()
                    .getField("owner")
                    .get(te);
                net.minecraft.entity.player.EntityPlayer online = te.getWorldObj()
                    .getPlayerEntityByName(name);
                return online != null && name.equals(online.getCommandSenderName())
                    && owner != null
                    && owner.equals(online.getUniqueID());
            } catch (ReflectiveOperationException | LinkageError | RuntimeException incompatible) {
                return false;
            }
        }
        return true;
    }

    // GT's BlockMachines.breakBlock leaves the removed tile in a ThreadLocal for getDrops.
    // Consume that slot on the same thread, just as the normal harvest path does.
    void finish(World w, Block b, int x, int y, int z, int meta) {
        if (!port) return;
        try {
            List<?> items = (List<?>) b.getClass()
                .getMethod("getDrops", World.class, int.class, int.class, int.class, int.class, int.class)
                .invoke(b, w, x, y, z, meta, 0);
            if (items == null || items.size() != 1 || !ItemStack.areItemStacksEqual(item, (ItemStack) items.get(0)))
                LOG.warning("Hatch harvest result differed from its empty preview at " + x + "," + y + "," + z);
        } catch (RuntimeException | ReflectiveOperationException | LinkageError incompatible) {
            LOG.warning("Unable to consume the GT removal record at " + x + "," + y + "," + z);
        }
    }
}
