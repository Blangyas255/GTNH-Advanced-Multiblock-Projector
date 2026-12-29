package io.github.gtterminal;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;

import com.gtnewhorizon.structurelib.structure.IStructureElement;

import cpw.mods.fml.common.registry.GameRegistry;

/**
 * Optional machines stay behind exact class or registry checks. Never instantiate an add-on,
 * enumerate its metadata space, inspect adjacent inventories or infer tiers from translated names.
 */
final class StructureMaterials {

    private StructureMaterials() {}

    private static Block field(String owner, String name) {
        try {
            return (Block) Class.forName(owner)
                .getField(name)
                .get(null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException absent) {
            return null;
        }
    }

    private static final String GG = "goodgenerator.loader.Loaders", TT = "tectech.thing.casing.TTCasingsContainer";
    // Both controllers use the same channel key. GT registers only the first ten
    // BlockCasings1 variants as indicators. Higher metadata is unrelated decoration.
    static final int MACHINE_LEVELS = 10;
    private static final Block MACHINE = field("gregtech.api.GregTechAPI", "sBlockCasings1");

    static int casingLevels(String owner) {
        return PreparedStructure.CHIP.equals(owner) ? Option.CASING.max : MACHINE_LEVELS;
    }

    private static final Block MOTOR = field("gregtech.api.GregTechAPI", "sBlockCasingsSEMotor");
    private static final Block COMPONENT = field(GG, "componentAssemblylineCasing");
    private static final Block TIME = field(TT, "TimeAccelerationFieldGenerator");
    private static final Block SPACE = field(TT, "SpacetimeCompressionFieldGenerators");
    private static final Block STABLE = field(TT, "StabilisationFieldGenerators");
    private static final Block NEON = GameRegistry.findBlock("chisel", "neonite");

    private static final Block SOLENOID = field("gregtech.api.GregTechAPI", "sSolenoidCoilCasings");
    static final String TOWER = "com.Nxer.TwistSpaceTechnology.common.machine.TST_IndustrialAlchemyTower";
    private static final Block ESSENTIA = field(GG, "essentiaCell");
    static final String STAR = "com.science.gtnl.common.machine.multiblock.RealArtificialStar";

    static boolean spaceField(Option o) {
        return o == Option.DILATION || o == Option.COMPRESSION || o == Option.STABILISATION;
    }

    private static Block boro() {
        try {
            return (Block) Class.forName("bartworks.API.BorosilicateGlass")
                .getMethod("getGlassBlock")
                .invoke(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            return null;
        }
    }

    static ItemStack example(Option o, int n) {
        return example(o, n, "");
    }

    static ItemStack example(Option o, int n, String owner) {
        if (PreparedStructure.CHIP.equals(owner) && (o == Option.HEIGHT || o == Option.LENGTH))
            return new ItemStack(net.minecraft.init.Blocks.stained_glass, 1, Math.max(0, Math.min(n - 1, 15)));
        if (STAR.equals(owner) && spaceField(o)) {
            if (n <= 1) {
                Block first = o == Option.COMPRESSION ? field("gregtech.api.GregTechAPI", "sBlockCasings1")
                    : field(TT, "sBlockCasingsTT");
                return first == null ? null : new ItemStack(first, 1, o == Option.STABILISATION ? 9 : 14);
            }
            n--;
        }
        int meta = Math.max(0, n - 1);
        Block b = null;
        switch (o) {
            case MASTER:
                b = net.minecraft.init.Blocks.crafting_table;
                meta = 0;
                break;
            case LENGTH:
                b = net.minecraft.init.Blocks.rail;
                meta = 0;
                break;
            case HEIGHT:
                b = net.minecraft.init.Blocks.ladder;
                meta = 0;
                break;
            case COIL:
                b = field("gregtech.api.GregTechAPI", "sBlockCasings5");
                int[] order = { 0, 1, 2, 3, 4, 9, 5, 6, 10, 7, 8, 11, 12, 13 };
                meta = order[Math.min(meta, order.length - 1)];
                break;
            case GLASS:
                b = meta < 11 ? boro() : null;
                if (b == null) {
                    b = net.minecraft.init.Blocks.glass;
                    meta = 0;
                }
                break;
            case MOTOR:
                b = MOTOR;
                break;
            case COMPONENT:
                b = COMPONENT;
                break;
            case DILATION:
                b = TIME;
                break;
            case COMPRESSION:
                b = SPACE;
                break;
            case STABILISATION:
            case FIELD:
                b = STABLE;
                break;
            case SOLENOID:
                b = SOLENOID;
                break;
            case ESSENTIA:
                b = ESSENTIA;
                break;
            case CASING:
                if (n < 1 || n > casingLevels(owner)) return null;
                if (PreparedStructure.CHIP.equals(owner)) {
                    b = GameRegistry.findBlock("ExtraUtilities", "greenscreen");
                    if (b == null) b = net.minecraft.init.Blocks.stained_glass;
                } else b = MACHINE;
                break;
            default:
                break;
        }
        if (b == null || net.minecraft.item.Item.getItemFromBlock(b) == null) return null;
        return new ItemStack(b, 1, meta);
    }

    static Option tier(Block block, int meta) {
        if (block == null || meta < 0) return null;
        if (block == MACHINE && meta < MACHINE_LEVELS) return Option.CASING;
        if (block != null && block == ESSENTIA && meta < 4) return Option.ESSENTIA;
        if (block == SOLENOID && meta < 11) return Option.SOLENOID;
        if (block == MOTOR && meta < 5) return Option.MOTOR;
        if (block == COMPONENT && meta < 14) return Option.COMPONENT;
        if (block == TIME && meta < 9) return Option.DILATION;
        if (block == SPACE && meta < 9) return Option.COMPRESSION;
        if (block == STABLE && meta < 9) return Option.STABILISATION;
        return null;
    }

    // Some add-ons create a fresh StructureDefinition on every lookup. Match the element's
    // published channel rather than comparing wrapper identities across those definitions.
    static Option mappedTier(String owner, IStructureElement<?> element, Block b, int meta) {
        if (b == null || meta < 0 || meta > 15) return null;
        if (PreparedStructure.CHIP.equals(owner)) {
            if (b == net.minecraft.init.Blocks.stained_glass) {
                if (element.getChannels()
                    .contains(Option.HEIGHT.key)) return Option.HEIGHT;
                if (element.getChannels()
                    .contains(Option.LENGTH.key)) return Option.LENGTH;
            }
            if (element.getChannels()
                .contains(Option.CASING.key)
                && "com.rwtema.extrautils.block.BlockGreenScreen".equals(
                    b.getClass()
                        .getName()))
                return Option.CASING;
            return null;
        }
        if (STAR.equals(owner)) {
            for (Option o : SPACE_OPTIONS) if (element.getChannels()
                .contains(o.key)) {
                    ItemStack sample = example(o, 1, owner);
                    if (sample != null && Block.getBlockFromItem(sample.getItem()) == b
                        && meta == sample.getItemDamage()) return o;
                    return tier(b, meta) == o ? o : null;
                }
            return null;
        }
        Option mapped = tier(b, meta);
        // The same block is also used by single-tier decorations. Only offer upgrades where
        // the element itself declares the corresponding StructureLib channel.
        if ((mapped == Option.ESSENTIA || mapped == Option.CASING) && !element.getChannels()
            .contains(mapped.key)) return null;
        return mapped;
    }

    private static final Option[] SPACE_OPTIONS = { Option.DILATION, Option.COMPRESSION, Option.STABILISATION };

    static boolean simpleFrame(Block b, int meta) {
        return meta > 0 && meta < 4096
            && b.getClass()
                .getName()
                .equals("gregtech.common.blocks.BlockFrameBox");
    }

    // These are plain structural blocks that do not inherit GT's BlockCasingsAbstract.
    // In addition the native structure must explicitly offer this exact item and meta.
    static boolean extra(Block block, int meta) {
        if (simpleFrame(block, meta)) return true;
        if (meta < 0 || meta >= 32767) return false;
        if (block == NEON) return true;
        String type = block.getClass()
            .getName();
        switch (type) {
            case "tectech.thing.block.BlockQuantumGlass":
            case "gtnhintergalactic.block.BlockCasingDysonSwarm":
            case "gtnhintergalactic.block.BlockCasingSpaceElevator":
            case "gregtech.common.blocks.BlockCyclotronCoils":
            case "gtnhlanth.common.block.BlockCasing":
            case "gtnhlanth.common.block.BlockShieldedAccGlass":
            case "gtnhlanth.common.block.BlockAntennaCasing":
            case "goodgenerator.blocks.regularBlock.BlockCasing":
            case "goodgenerator.blocks.regularBlock.BlockComplexTextureCasing":
            case "bartworks.common.blocks.BWBlocksGlass":
            case "bartworks.common.blocks.BWBlocksGlass2":
            case "com.gtnh.processingplus.blocks.BlockGTNHPPCasings":
            case "com.science.gtnl.common.block.casings.casing.MetaCasing":
            case "com.science.gtnl.common.block.casings.glass.MetaBlockGlass":
            case "com.science.gtnl.common.block.casings.glow.MetaBlockGlow":
            case "com.science.gtnl.common.block.casings.column.MetaBlockColumn":
            case "com.science.gtnl.common.block.casings.base.MetaBlockBase":
            case "com.Nxer.TwistSpaceTechnology.common.block.meta.casing.TstMetaBlockCasing":
            case "com.Nxer.TwistSpaceTechnology.common.block.meta.casing.TstMetaBlockGlassCasing":
            case "com.Nxer.TwistSpaceTechnology.common.block.meta.casing.TstMetaBlockGlowCasing":
            case "com.Nxer.TwistSpaceTechnology.common.block.meta.casing.TstMetaBlockStructureCasing":
            case "com.Nxer.TwistSpaceTechnology.common.block.meta.casing.PhotonControllerUpgradeCasing":
            case "com.newmaa.othtech.common.blocks.solar.BlockSolarWindow":
            case "com.newmaa.othtech.common.blocks.solar.BlockSolarCasing":
            case "com.newmaa.othtech.common.blocks.deepseiko.BlockDeepSeikoCasing":
            case "com.newmaa.othtech.common.blocks.nailong.BlockNailongCasing":
                return true;
            default:
                return false;
        }
    }

    static boolean extraFor(Object controller, Block block, int meta) {
        if (TOWER.equals(
            controller.getClass()
                .getName())) {
            switch (block.getClass()
                .getName()) {
                case "thaumcraft.common.blocks.BlockCosmeticSolid":
                    return meta == 6 || meta == 7 || meta == 0;
                case "thaumcraft.common.blocks.BlockMetalDevice":
                    return meta == 3 || meta == 9;
                case "tuhljin.automagy.blocks.BlockTranslucent":
                    return meta == 0;
                default:
                    return false;
            }
        }
        if (!"com.science.gtnl.common.machine.multiblock.LapotronChip".equals(
            controller.getClass()
                .getName()))
            return false;
        if (block == net.minecraft.init.Blocks.iron_block) return meta == 0;
        return meta >= 0 && meta < 16
            && (block == net.minecraft.init.Blocks.stained_glass
                || "com.rwtema.extrautils.block.BlockGreenScreen".equals(
                    block.getClass()
                        .getName()));
    }

    static boolean exact(IStructureElement.BlocksToPlace choices, ItemStack old) {
        if (choices == null) return false;
        if (choices.getStacks() != null) {
            for (ItemStack s : choices.getStacks())
                if (s != null && s.stackSize == 1 && !s.hasTagCompound() && old.isItemEqual(s)) return true;
        }
        return choices.getPredicate() != null && choices.getPredicate()
            .test(old.copy());
    }

    static boolean hasSelectedGrade(ItemStack hand, int mode) {
        if (Settings.read(hand, Option.COIL) > 0) return true;
        if (mode == 2) return false;
        if (Settings.read(hand, Option.GLASS) > 0) return true;
        for (Option o : Option.ALL)
            if (o.ordinal() >= Option.MOTOR.ordinal() && Settings.read(hand, o) > 0) return true;
        return false;
    }

    static int[] selection(ItemStack hand) {
        int[] result = new int[Option.ALL.length];
        for (Option o : Option.ALL) if (o.numeric()) result[o.ordinal()] = Settings.read(hand, o);
        result[Option.MASTER.ordinal()] = 0;
        return result;
    }
}
