package io.github.gtterminal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IIcon;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Accumulated on the client while the terminal visits the machine's hint positions. */
@SideOnly(Side.CLIENT)
final class PreviewData {

    private static final int LIMIT = 262144;

    static final class Group {

        final int id;
        final boolean controller;
        final String name;
        final ItemStack stack;
        private ItemStack preview;
        private IIcon[] replacement;
        private short[] sampleTint;
        private boolean resolved;

        ItemStack display() {
            return stack == null ? preview : stack;
        }

        String title() {
            return preview != null && stack == null ? Panel.tr("ui.displayExample", label(preview, null, "unknown"))
                : name;
        }

        int total, needed, owned, flexible, installed, vacant;
        int x, y, z;
        boolean dedicated;

        Group(int id, boolean controller, String name, ItemStack stack) {
            this.id = id;
            this.controller = controller;
            this.name = name;
            this.stack = stack;
            owned = stack == null ? -1 : 0;
        }
    }

    PreviewMesh mesh = new PreviewMesh();
    final List<Group> groups = new ArrayList<>();
    int sx, sy, sz, count, clearance, obstructed;
    boolean truncated;

    private final World world;
    private Object context;
    private ItemStack trigger;
    private int preferredPort;
    private com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment environment;

    void context(Object target, TileEntity controller, ItemStack settings) {
        context = target instanceof MagicStructure ? controller : target;
        trigger = settings;
        preferredPort = Settings.read(settings, Option.HATCH) == 1 ? Settings.preferred(settings) : 0;
        if (target instanceof com.gtnewhorizon.structurelib.alignment.IAlignment) {
            mesh.basis = ((com.gtnewhorizon.structurelib.alignment.IAlignment) target).getExtendedFacing();
            if (Settings.flip(settings) != null && Settings.read(settings, Option.MODE) < 2)
                mesh.basis = mesh.basis.with(Settings.flip(settings));
        }
        mesh.signature = TemplateLibrary.signature(settings);
        environment = com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment.fromLegacy(
            (test, simulate, count) -> java.util.Collections.emptyMap(),
            net.minecraft.client.Minecraft.getMinecraft().thePlayer,
            msg -> {});
    }

    private ItemStack fromElement(int x, int y, int z, Block hint, int meta) {
        if (!(mesh.element instanceof com.gtnewhorizon.structurelib.structure.IStructureElement)) return null;
        return Ingredient.exact(
            context,
            (com.gtnewhorizon.structurelib.structure.IStructureElement<?>) mesh.element,
            world,
            x,
            y,
            z,
            trigger,
            environment,
            hint,
            meta);
    }

    private final IIcon[] fallback = new IIcon[] { Blocks.iron_block.getIcon(0, 0) };
    private final IdentityHashMap<Block, Group[]> blocks = new IdentityHashMap<>();
    private final Map<IconKey, Group> textures = new HashMap<>();
    private final IdentityHashMap<Object, Group[]> markers = new IdentityHashMap<>();
    private final Map<Integer, Group> fitted = new HashMap<>();
    private IconKey lookup = new IconKey();
    private long[] positions = new long[256];
    private int lowX, lowY, lowZ, highX, highY, highZ;
    private boolean finished;

    PreviewData(World w, int x, int y, int z) {
        world = w;
        mesh.ox = x;
        mesh.oy = y;
        mesh.oz = z;
        mesh.anchored = true;
        lowX = highX = x;
        lowY = highY = y;
        lowZ = highZ = z;
        Block b = null;
        TileEntity tile = null;
        int meta = -1;
        if (loaded(x, y, z)) {
            b = w.getBlock(x, y, z);
            meta = w.getBlockMetadata(x, y, z);
            tile = w.getTileEntity(x, y, z);
        }
        String name = null;
        if (tile instanceof IInventory) {
            try {
                String key = ((IInventory) tile).getInventoryName();
                if (key != null && !key.isEmpty()) name = StatCollector.translateToLocal(key);
            } catch (RuntimeException ignored) {}
        }
        // A GT machine's world metadata describes its base tile, not its item damage.
        ItemStack stack = tile == null ? material(b, meta) : controllerStack(b, tile);
        if (stack == null && MagicStructure.accepts(tile) && b != null && b != Blocks.air && meta >= 0 && meta <= 15) {
            Item item = Item.getItemFromBlock(b);
            if (item instanceof ItemBlock && Block.getBlockFromItem(item) == b) stack = new ItemStack(item, 1, meta);
        }
        if (name == null || name.isEmpty() || MagicStructure.accepts(tile)) name = label(stack, b, "controller");
        Group controller = new Group(0, true, name, stack);
        groups.add(controller);
        controller.total = 1;
        IIcon[] icons = new IIcon[6];
        for (int face = 0; face < 6; face++) {
            if (b != null && b != Blocks.air) {
                try {
                    icons[face] = b.getIcon(w, x, y, z, face);
                } catch (RuntimeException ignored) {}
            }
            if (icons[face] == null) icons[face] = Blocks.iron_block.getIcon(face, 0);
        }
        reserve(x, y, z);
        PreviewMesh.Cell origin = mesh.put(x, y, z, icons, null, controller.id);
        if (origin == null) {
            truncated = true;
            return;
        }
        if (tile != null && MagicStructure.PLATE.equals(
            tile.getClass()
                .getName()))
            origin.plate = true;
        count = 1;
        sx = sy = sz = 1;
    }

    private static ItemStack controllerStack(Block block, TileEntity tile) {
        try {
            Class<?> base = Class.forName("gregtech.api.interfaces.tileentity.IGregTechTileEntity");
            if (!base.isInstance(tile)) return null;
            int id = ((Number) base.getMethod("getMetaTileID")
                .invoke(tile)).intValue();
            Item item = Item.getItemFromBlock(block);
            if (id > 0 && id <= Short.MAX_VALUE && item instanceof ItemBlock && Block.getBlockFromItem(item) == block)
                return new ItemStack(item, 1, id);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        return null;
    }

    private static ItemStack material(Block b, int meta) {
        try {
            return Ingredient.worldCost(b, meta);
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    private static String label(ItemStack stack, Block b, String fallback) {
        try {
            if (stack != null) {
                String s = stack.getDisplayName();
                if (s != null && !s.isEmpty()) return s;
            }
        } catch (RuntimeException | LinkageError ignored) {}
        try {
            if (b != null && b != Blocks.air) {
                String s = b.getLocalizedName();
                if (s != null && !s.isEmpty()) return s;
            }
        } catch (RuntimeException | LinkageError ignored) {}
        return StatCollector.translateToLocal("gtterminal.preview." + fallback);
    }

    private static String marker(int meta) {
        if (meta >= 0 && meta < 12)
            return StatCollector.translateToLocalFormatted("gtterminal.preview.marker", meta + 1);
        return StatCollector.translateToLocal("tile.structurelib.blockhint." + meta + ".name");
    }

    private Group group(Block b, int meta, IIcon[] icons, short[] tint, int x, int y, int z, boolean separate) {
        if (Ingredient.slab(b, meta)) meta = 0;
        if (b != null && meta >= 0 && meta <= 15) {
            // A dot or machine block is not an item identity. Two elements can use the
            // same marker or base tile while offering different underlying items.
            boolean special = separate || b == StructureLibAPI.getBlockHint()
                || "gregtech.common.blocks.BlockMachines".equals(
                    b.getClass()
                        .getName());
            Group[] variants;
            if (special && mesh.element != null) {
                variants = markers.get(mesh.element);
                if (variants == null) markers.put(mesh.element, variants = new Group[16]);
            } else {
                variants = blocks.get(b);
                if (variants == null) blocks.put(b, variants = new Group[16]);
            }
            if (variants[meta] == null) {
                ItemStack stack = material(b, meta);
                boolean hint = b == StructureLibAPI.getBlockHint();
                if (stack == null && (!hint || meta < 12)) stack = fromElement(x, y, z, hint ? null : b, meta);
                String desc = stack == null ? Ingredient.description(context, mesh.element) : null;
                String name = desc != null ? StatCollector.translateToLocal(desc)
                    : hint && stack == null ? marker(meta) : label(stack, b, "unknown");
                groups.add(variants[meta] = new Group(groups.size(), false, name, stack));
            }
            return variants[meta];
        }
        lookup.set(icons, tint, mesh.element);
        Group result = textures.get(lookup);
        if (result != null) return result;
        String name = label(null, b, "unknown");
        for (IIcon icon : icons) {
            if (icons == fallback) break;
            if (icon == null) continue;
            try {
                String key = icon.getIconName();
                if (key != null && !key.isEmpty()) name = key;
            } catch (RuntimeException ignored) {}
            break;
        }
        ItemStack stack = fromElement(x, y, z, null, -1);
        if (stack != null) name = label(stack, null, "unknown");
        result = new Group(groups.size(), false, name, stack);
        groups.add(result);
        textures.put(lookup, result);
        lookup = new IconKey();
        return result;
    }

    private boolean loaded(int x, int y, int z) {
        return world != null && y >= 0 && y <= 255 && world.blockExists(x, y, z);
    }

    // Air is a structural constraint. Some controllers show an animated liquid inside
    // an opening but explicitly accept air, e.g. the operating lava of the brick furnace.
    // Only exempt an optional liquid with an explicit isAir element in its own chain.
    private boolean clearance(Block b, int meta, int x, int y, int z) {
        boolean air = b == Blocks.air
            || b == StructureLibAPI.getBlockHint() && meta == StructureLibAPI.HINT_BLOCK_META_AIR;
        boolean fluid = false;
        if (!air && (b == Blocks.lava || b == Blocks.flowing_lava || b == Blocks.water || b == Blocks.flowing_water)
            && mesh.element instanceof IStructureElementChain) try {
                for (IStructureElement<?> e : ((IStructureElementChain<?>) mesh.element).fallbacks())
                    if (e == StructureUtility.isAir()) {
                        fluid = true;
                        break;
                    }
            } catch (RuntimeException | LinkageError unknown) {
                return false;
            }
        if (!air && !fluid) return false;
        clearance++;
        if (loaded(x, y, z) && !world.isAirBlock(x, y, z)
            && (!fluid || world.getBlock(x, y, z)
                .getMaterial() != b.getMaterial()))
            obstructed++;
        return true;
    }

    void add(int x, int y, int z, IIcon[] icons, short[] tint, Block block, int meta, boolean flexible,
        boolean installed, boolean dedicated) {
        if (finished || truncated) return;
        if (!installed && !dedicated && !flexible && clearance(block, meta, x, y, z)) return;
        if (icons == null || icons.length == 0) icons = fallback;
        if (!reserve(x, y, z)) return;
        Group g = null;
        if (installed && loaded(x, y, z)) {
            Block at = world.getBlock(x, y, z);
            ItemStack stack = controllerStack(at, world.getTileEntity(x, y, z));
            if (stack != null) {
                int key = Item.getIdFromItem(stack.getItem()) << 16 | stack.getItemDamage();
                g = fitted.get(key);
                if (g == null) {
                    g = new Group(groups.size(), false, label(stack, at, "unknown"), stack);
                    groups.add(g);
                    fitted.put(key, g);
                }
                g.installed++;
            }
        }
        if (g == null) g = group(block, meta, icons, tint, x, y, z, flexible && preferredPort > 0);
        if (flexible && !installed) g.flexible++;
        if (dedicated && !installed) g.dedicated = true;
        boolean present = installed;
        if (!present && loaded(x, y, z)) {
            if (block == StructureLibAPI.getBlockHint() && meta == 13) {
                present = world.getBlock(x, y, z) == Blocks.air;
            } else if (block == Blocks.beacon
                && (world.getBlock(x, y, z) == Blocks.beacon || BeaconAlias.converted(world, x, y, z))) {
                    present = true;
                } else
                if (g.stack != null && world.getBlock(x, y, z) == block && world.getBlockMetadata(x, y, z) == meta) {
                    // Matching devices may have inventories. This is a material estimate only.
                    // Any replacement or removal requires separate server-side checks.
                    present = block != StructureLibAPI.getBlockHint()
                        && !(block instanceof net.minecraft.block.BlockAir);
                }
        }
        if (g.total == 0 || flexible && g.vacant == 0) {
            g.x = x;
            g.y = y;
            g.z = z;
        }
        if (!present) {
            g.needed++;
            if (flexible) g.vacant++;
        }
        g.total++;
        count++;
        lowX = Math.min(lowX, x);
        highX = Math.max(highX, x);
        lowY = Math.min(lowY, y);
        highY = Math.max(highY, y);
        lowZ = Math.min(lowZ, z);
        highZ = Math.max(highZ, z);
        sx = highX - lowX + 1;
        sy = highY - lowY + 1;
        sz = highZ - lowZ + 1;
        // Only replace the visual marker. Inventory counts and accepted
        // materials still use the verified stack and original structure rule.
        boolean hinted = block == StructureLibAPI.getBlockHint();
        if (hinted && meta >= 0 && meta <= 12 || installed || block == null || flexible && preferredPort > 0) {
            if (!g.resolved) {
                g.resolved = true;
                if (hinted || installed || icons == fallback || PreviewMaterial.hint(icons) || flexible) {
                    ItemStack view = g.stack;
                    if (!installed && (view == null || flexible && preferredPort > 0)) {
                        ItemStack option = PreviewMaterial
                            .sample(context, mesh.element, world, x, y, z, trigger, environment);
                        if (option != null && (view == null || option.getItemDamage() == preferredPort
                            && PreviewMaterial.machine(Block.getBlockFromItem(option.getItem())))) view = option;
                    }
                    if (view != null) {
                        g.replacement = PreviewMaterial.icons(view);
                        if (g.replacement != null) {
                            g.preview = view;
                            g.sampleTint = PreviewMaterial.tint(view);
                        }
                    }
                }
            }
            if (g.replacement != null) {
                icons = g.replacement;
                tint = g.sampleTint;
            }
        }
        PreviewMesh.Cell cell = mesh.put(x, y, z, icons, tint, g.id);
        if (cell == null) {
            truncated = true;
            return;
        }
        if (g.preview != null && (hinted || installed || block == null || flexible)) cell.sample = g.preview;
        if (flexible || dedicated || installed) cell.socket = true;
    }

    void finish() {
        if (finished) return;
        finished = true;
        EntityPlayer player = Minecraft.getMinecraft().thePlayer;
        if (player != null && player.worldObj == world) {
            ItemStack[] inv = player.inventory.mainInventory;
            for (Group g : groups) {
                if (g.stack == null) continue;
                for (int slot = 0; slot < Math.min(36, inv.length); slot++) {
                    ItemStack stack = inv[slot];
                    if (stack != null && stack.stackSize > 0 && !stack.hasTagCompound() && stack.isItemEqual(g.stack))
                        g.owned += stack.stackSize;
                }
            }
        } else {
            for (Group g : groups) g.owned = -1;
        }
        releaseIndex();
        mesh.finish();
    }

    void clear() {
        finished = true;
        releaseIndex();
        groups.clear();
        mesh.clear();
    }

    private void releaseIndex() {
        context = null;
        trigger = null;
        environment = null;
        blocks.clear();
        markers.clear();
        textures.clear();
        fitted.clear();
        positions = null;
        lookup = null;
    }

    // X and Z use Minecraft's 26-bit world coordinates. The high bit marks a nonempty slot.
    private boolean reserve(int x, int y, int z) {
        long key = Long.MIN_VALUE | ((long) x & 0x3ffffff) << 37 | ((long) z & 0x3ffffff) << 11 | (y & 2047);
        int slot = find(key);
        if (positions[slot] != 0) return false;
        if (count >= LIMIT) {
            truncated = true;
            return false;
        }
        positions[slot] = key;
        if ((count + 1) * 2 > positions.length) {
            long[] old = positions;
            positions = new long[old.length * 2];
            for (long p : old) if (p != 0) positions[find(p)] = p;
        }
        return true;
    }

    private int find(long key) {
        long mixed = (key ^ key >>> 29) * 0x9e3779b97f4a7c15L;
        int mask = positions.length - 1;
        int slot = (int) (mixed ^ mixed >>> 32) & mask;
        while (positions[slot] != 0 && positions[slot] != key) slot = (slot + 1) & mask;
        return slot;
    }

    /** Copy sprite identities and tint because providers may reuse and mutate their arrays. */
    private static final class IconKey {

        private final IIcon[] faces = new IIcon[6];
        private int rgba, hash;
        private Object element;

        void set(IIcon[] icons, short[] tint, Object owner) {
            element = owner;
            rgba = -1;
            if (tint != null) for (int i = 0; i < Math.min(4, tint.length); i++)
                rgba = (rgba & ~(255 << (8 * i))) | ((tint[i] & 255) << (8 * i));
            hash = rgba * 31 + System.identityHashCode(element);
            for (int i = 0; i < faces.length; i++) {
                faces[i] = icons.length == 1 ? icons[0] : i < icons.length ? icons[i] : null;
                hash = hash * 31 + System.identityHashCode(faces[i]);
            }
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof IconKey)) return false;
            IconKey key = (IconKey) other;
            if (rgba != key.rgba || element != key.element) return false;
            for (int i = 0; i < faces.length; i++) if (faces[i] != key.faces[i]) return false;
            return true;
        }
    }
}
