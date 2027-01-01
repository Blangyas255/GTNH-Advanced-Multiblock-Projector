package io.github.gtterminal;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

/**
 * Read-only, server-side shape selection. Never use the client's mesh, a world
 * bounding cuboid, a wildcard predicate or a partial failed checkMachine walk
 * to authorise a removal. Every part must have an unambiguous origin.
 */
public final class StructureFootprint {

    private static final ThreadLocal<StructureFootprint> CAPTURE = new ThreadLocal<>();
    private static final int MAX = 1048576;
    final Set<TerminalWalk.Part> parts = new LinkedHashSet<>();
    private final IConstructable machine;
    private final TileEntity tile;
    private final ExtendedFacing facing;
    private final ItemStack trigger;
    private final AutoPlaceEnvironment env;
    final Object context;
    private final String kind;
    private StructureDefinition<?> definition;
    private int cells;
    private boolean invalid;

    StructureFootprint(EntityPlayerMP player, IConstructable target, TileEntity host, ItemStack config,
        ExtendedFacing orientation) throws ReflectiveOperationException {
        machine = target;
        tile = host;
        trigger = config;
        facing = orientation;
        kind = target.getClass()
            .getName();
        context = target instanceof MagicStructure ? host : target;
        env = AutoPlaceEnvironment.fromLegacy((test, simulate, n) -> Collections.emptyMap(), player, msg -> {});
        if (target instanceof MagicStructure) {
            parts.addAll(((MagicStructure) target).layout(config));
            return;
        }
        if (facing == null) return;
        Object shape = target.getClass()
            .getMethod("getStructureDefinition")
            .invoke(target);
        if (!(shape instanceof StructureDefinition)) return;
        definition = (StructureDefinition<?>) shape;
        Map<String, ? extends IStructureElement<?>[]> shapes = definition.getStructures();
        if (PreparedStructure.GOD.equals(kind)) {
            add("beam_shaft", 63, 14, 1);
            add("first_ring", 63, 14, -59);
            if (trigger.stackSize > 1) add("second_ring", 55, 11, -67);
            if (trigger.stackSize > 2) add("third_ring", 47, 13, -76);
        } else if (PreparedStructure.CHIP.equals(kind)) add("main", 88, 97, 11);
        else if (ColdPreview.EARTH.equals(kind)) add("main", 321, 321, 17);
        else if (StructureMaterials.STAR.equals(kind)) add("main", 62, 88, 15);
        else if (NativePlan.LHC.equals(kind))
            parts.addAll(NativePlan.collider(definition, config, facing, tile.xCoord, tile.yCoord, tile.zCoord));
        else {
            // Capture offsets only, upstream of StructureLib's server-side hint rejection.
            // The injected method never runs a real builder, and scope cannot leak.
            if (CAPTURE.get() == null && enhanced(machine)) {
                CAPTURE.set(this);
                try {
                    target.construct(trigger.copy(), true);
                } finally {
                    CAPTURE.remove();
                }
            }
            if (parts.isEmpty() && !invalid) {
                String name = shapes.size() == 1 ? shapes.keySet()
                    .iterator()
                    .next()
                    : NativePlan.DOOR.equals(kind) && shapes.containsKey("mainMiracleDoor") ? "mainMiracleDoor" : null;
                if (name == null) return;
                IStructureElement<?>[] elements = shapes.get(name);
                if (elements == null || elements.length == 0 || elements.length > 350000) return;
                NativePlan.Path path = new NativePlan.Path(elements);
                path.locate(definition, name);
                while (path.scan.index < elements.length) path.step();
                int[] anchor = path.anchor();
                if (anchor != null) add(name, anchor[0], anchor[1], anchor[2]);
            }
        }
        if (invalid) parts.clear();
    }

    private static boolean enhanced(Object o) {
        for (Class<?> type = o.getClass(); type != null; type = type.getSuperclass()) if (type.getName()
            .equals("gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase")) return true;
        return false;
    }

    public static boolean capture(Object owner, String name, boolean hint, int a, int b, int c) {
        StructureFootprint frame = CAPTURE.get();
        if (frame == null || frame.machine != owner) return false;
        if (!hint) frame.invalid = true;
        else frame.add(name, a, b, c);
        return true;
    }

    private void add(String name, int a, int b, int c) {
        IStructureElement<?>[] elements = definition.getStructures()
            .get(name);
        if (invalid || elements == null
            || elements.length == 0
            || elements.length > (ColdPreview.EARTH.equals(kind) ? TemplatePieces.MAX : MAX) - cells
            || a < -32767
            || a > 32767
            || b < -32767
            || b > 32767
            || c < -32767
            || c > 32767
            || parts.size() >= 4096) {
            invalid = true;
            return;
        }
        if (parts.add(new TerminalWalk.Part(elements, facing, tile.xCoord, tile.yCoord, tile.zCoord, a, b, c)))
            cells += elements.length;
    }

    @SuppressWarnings("unchecked")
    private IStructureElement.BlocksToPlace choices(IStructureElement<?> e, int x, int y, int z, ItemStack config) {
        return ((IStructureElement<Object>) e)
            .getBlocksToPlace(context, tile.getWorldObj(), x, y, z, config.copy(), env);
    }

    IStructureElement<?> chipSocket() {
        return PreparedStructure.CHIP.equals(kind) && definition != null ? definition.getElements()
            .get('E') : null;
    }

    // Only accept the same plain fallback as the survival preflight. The GT
    // creative hatch element otherwise forces a complete controller scan per slot.
    Block chipCasing(IStructureElement<?> element, int x, int y, int z) {
        IStructureElement.BlocksToPlace options = choices(element, x, y, z, trigger);
        if (options != null && options.getStacks() != null) for (ItemStack stack : options.getStacks()) {
            if (stack == null || stack.hasTagCompound()
                || stack.getItemDamage() != 10
                || !(stack.getItem() instanceof net.minecraft.item.ItemBlock)) continue;
            Block b = Block.getBlockFromItem(stack.getItem());
            if (b != null && !b.hasTileEntity()
                && "gregtech.common.blocks.BlockCasings8".equals(
                    b.getClass()
                        .getName()))
                return b;
        }
        return null;
    }

    static boolean air(IStructureElement<?> e) {
        if (e == StructureUtility.isAir()) return true;
        if (e instanceof IStructureElementChain)
            for (IStructureElement<?> part : ((IStructureElementChain<?>) e).fallbacks())
                if (part == StructureUtility.isAir()) return true;
        return false;
    }

    private boolean explicitlyMatches(IStructureElement<?> e, int x, int y, int z, ItemStack item, int depth) {
        if (e == null || depth > 6 || e == StructureUtility.isAir() || e == StructureUtility.notAir()) return false;
        try {
            if (StructuralPart.hasExactStack(choices(e, x, y, z, trigger), item)) return true;
        } catch (RuntimeException | LinkageError unavailable) {}
        if (e instanceof IStructureElementChain) {
            for (IStructureElement<?> part : ((IStructureElementChain<?>) e).fallbacks())
                if (explicitlyMatches(part, x, y, z, item, depth + 1)) return true;
        }
        return false;
    }

    boolean matches(IStructureElement<?> e, int x, int y, int z, Block b, int meta, TileEntity te) {
        if (e == null || e == StructureUtility.isAir()
            || e == StructureUtility.notAir()
            || b == Blocks.air
            || te == tile) return false;
        try {
            if (machine instanceof MagicStructure) {
                MagicStructure magic = (MagicStructure) machine;
                if (magic.pillarTop(b, meta, y) != null) return true;
                if (te != null && magic.device(te, b, meta) != null) return true;
            }
            if (te != null && StructuralPart.isPort(te)) {
                int id = Plans.id(te);
                if (id < 1) return false;
                ItemStack port = new ItemStack(b, 1, id);
                if (explicitlyMatches(e, x, y, z, port, 0)) return true;
                // A plain fallback casing cannot validate a hatch. Require an
                // element explicitly delegated to the GT hatch adder.
                return acceptsPort(e, port, x, y, z, 0);
            }
            if (te != null && StructuralPart.beacon(te, b, meta) != null) {
                if (e instanceof BeaconAlias || explicitlyMatches(e, x, y, z, new ItemStack(Blocks.beacon), 0))
                    return true;
            }
            ItemStack old = new ItemStack(b, 1, meta);
            if (!(old.getItem() instanceof ItemBlock) || Block.getBlockFromItem(old.getItem()) != b) return false;
            if (explicitlyMatches(e, x, y, z, old, 0)) return true;
            if (te != null) return false;
            Option mapped = StructureMaterials.mappedTier(kind, e, b, meta);
            if (mapped != null && e.getChannels()
                .contains(mapped.key)) return true;
            if (b == Blocks.stained_glass && PreparedStructure.CHIP.equals(kind) && mapped != null) return true;
            // Existing coils/glass at a different grade are still structural, but
            // only if that specific grade is advertised for this exact position.
            String name = b.getClass()
                .getName();
            if (name.contains("BorosilicateGlass") || name.contains("BlockCasings5")
                || name.contains("Glass") && e.getChannels()
                    .contains(Option.GLASS.key)) {
                Option channel = name.contains("BlockCasings5") ? Option.COIL : Option.GLASS;
                for (int level = 1; level <= 16; level++) {
                    ItemStack probe = trigger.copy();
                    probe.stackSize = level;
                    Settings.set(probe, channel, level);
                    if (StructuralPart.hasExactStack(choices(e, x, y, z, probe), old)) return true;
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {}
        return false;
    }

    private boolean acceptsPort(IStructureElement<?> e, ItemStack port, int x, int y, int z, int level) {
        if (level > 6 || e == null) return false;
        if (e instanceof IStructureElementChain)
            for (IStructureElement<?> part : ((IStructureElementChain<?>) e).fallbacks())
                if (acceptsPort(part, port, x, y, z, level + 1)) return true;
        String type = e.getClass()
            .getName();
        if (!type.startsWith("gregtech.api.") || !type.contains("Hatch")) return false;
        IStructureElement.BlocksToPlace list = choices(e, x, y, z, trigger);
        return list != null && list.getPredicate() != null
            && list.getPredicate()
                .test(port.copy());
    }

    ItemStack candidate(IStructureElement<?> e, int x, int y, int z) {
        if (air(e) || e == StructureUtility.notAir()) return null;
        try {
            IStructureElement.BlocksToPlace fill = choices(e, x, y, z, trigger);
            if (fill == null || fill.getStacks() == null) return null;
            for (ItemStack s : fill.getStacks()) {
                if (!plain(s)) continue;
                Block b = Block.getBlockFromItem(s.getItem());
                if (!b.hasTileEntity() && !b.getMaterial()
                    .isLiquid()) return s.copy();
            }
        } catch (RuntimeException | LinkageError unsupported) {}
        return null;
    }

    static boolean plain(ItemStack s) {
        return s != null && s.stackSize == 1
            && s.getItem() instanceof ItemBlock
            && !s.hasTagCompound()
            && s.getItemDamage() >= 0
            && s.getItemDamage() < 16
            && Block.getBlockFromItem(s.getItem()) != Blocks.air;
    }
}
