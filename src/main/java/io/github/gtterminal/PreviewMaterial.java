package io.github.gtterminal;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Preview-only selection. A display example must never become the bill of
 * materials. No simulation, placement, inventory operation or controller check.
 */
@SideOnly(Side.CLIENT)
final class PreviewMaterial {

    static boolean real(ItemStack s) {
        if (s == null || !(s.getItem() instanceof ItemBlock) || s.getItemDamage() < 0 || s.getItemDamage() >= 32767)
            return false;
        Block b = Block.getBlockFromItem(s.getItem());
        if (b == null || b == Blocks.air || b == StructureLibAPI.getBlockHint()) return false;
        if (s.getItemDamage() <= 15 || machine(b)) return true;
        // A frame's item damage identifies its material. Other providers may
        // also use extended variants. Require a reversible item/block mapping.
        try {
            ItemStack v = Ingredient.worldCost(b, s.getItemDamage());
            return v != null && v.isItemEqual(s);
        } catch (RuntimeException | LinkageError bad) {
            return false;
        }
    }

    static short[] tint(ItemStack s) {
        if (s == null || !(s.getItem() instanceof ItemBlock)) return null;
        try {
            Block b = Block.getBlockFromItem(s.getItem());
            if (b == null || !"gregtech.common.blocks.BlockFrameBox".equals(
                b.getClass()
                    .getName()))
                return null;
            Object mat = b.getClass()
                .getMethod("getMaterial", int.class)
                .invoke(null, s.getItemDamage());
            if (mat != null) return ((short[]) mat.getClass()
                .getField("mRGBa")
                .get(mat)).clone();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError bad) {}
        return null;
    }

    static boolean machine(Block b) {
        return b != null && "gregtech.common.blocks.BlockMachines".equals(
            b.getClass()
                .getName());
    }

    static boolean hint(IIcon[] icons) {
        if (icons != null) for (IIcon face : icons) if (face != null) {
            String name;
            try {
                name = face.getIconName();
            } catch (RuntimeException | LinkageError unsupported) {
                continue;
            }
            if (name != null) {
                name = name.toLowerCase(java.util.Locale.ROOT);
                if (name.startsWith("structurelib:") && name.contains("hint")) return true;
            }
        }
        return false;
    }

    static IIcon[] icons(ItemStack s) {
        if (!real(s)) return null;
        try {
            Block b = Block.getBlockFromItem(s.getItem());
            boolean gt = machine(b);
            IIcon[] faces = new IIcon[6];
            for (int i = 0; i < 6; i++) faces[i] = b.getIcon(i, gt ? 0 : s.getItemDamage());
            if (gt) machineFaces(s, faces);
            for (IIcon f : faces) if (f == null) return null;
            if (!hint(faces)) return faces;
        } catch (RuntimeException | LinkageError bad) {}
        return null;
    }

    // Item damage identifies the machine, not the world metadata. Ask the
    // registered prototype for its casing layer just as the GT item renderer does.
    private static void machineFaces(ItemStack item, IIcon[] faces) {
        try {
            Object[] table = Machines.table();
            int id = item.getItemDamage();
            if (id < 1 || id >= table.length || table[id] == null) return;
            Object m = table[id];
            Class<?> tile = Class.forName("gregtech.api.interfaces.tileentity.IGregTechTileEntity");
            Class<?> api = Class.forName("gregtech.api.interfaces.metatileentity.IMetaTileEntity");
            Object base = api.getMethod("getBaseMetaTileEntity")
                .invoke(m);
            Object[][] inventory = (Object[][]) api.getMethod("getInventoryTextures")
                .invoke(m);
            Method texture = api.getMethod(
                "getTexture",
                tile,
                ForgeDirection.class,
                ForgeDirection.class,
                int.class,
                boolean.class,
                boolean.class);
            Class<?> icon = Class.forName("gregtech.common.render.IIconTexture");
            Method get = icon.getMethod("getIcon", int.class, Class.forName("gregtech.api.render.ISBRContext"));
            for (int i = 0; i < 6; i++) {
                Object[] layers = inventory != null && inventory.length > i ? inventory[i] : null;
                if (layers == null) layers = (Object[]) texture
                    .invoke(m, base, ForgeDirection.getOrientation(i), ForgeDirection.WEST, -1, true, false);
                if (layers == null) continue;
                for (Object layer : layers) if (icon.isInstance(layer)) {
                    IIcon face = (IIcon) get.invoke(layer, i, null);
                    if (face != null) {
                        faces[i] = face;
                        break;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {}
    }

    private static final class Machines {

        static Object[] table() throws ReflectiveOperationException {
            return (Object[]) Class.forName("gregtech.api.GregTechAPI")
                .getField("METATILEENTITIES")
                .get(null);
        }

        static int[] hatches() {
            List<Integer> ids = new ArrayList<>();
            try {
                Object[] all = table();
                Class<?> hatch = Class.forName("gregtech.api.metatileentity.implementations.MTEHatch");
                for (int i = 1; i < all.length && i < 32767; i++) if (hatch.isInstance(all[i])) ids.add(i);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {}
            return ids.stream()
                .mapToInt(Integer::intValue)
                .toArray();
        }

        static final int[] PORTS = hatches();
    }

    static ItemStack sample(Object owner, Object element, World world, int x, int y, int z, ItemStack trigger,
        AutoPlaceEnvironment env) {
        if (!(element instanceof IStructureElement) || owner == null || trigger == null || env == null) return null;
        try {
            PreviewMaterial p = new PreviewMaterial();
            p.preferred = Settings.read(trigger, Option.HATCH) == 1 ? Settings.preferred(trigger) : 0;
            p.visit(owner, (IStructureElement<?>) element, world, x, y, z, trigger, env, 0);
            ItemStack s = p.preferredMatch != null ? p.preferredMatch : p.casing != null ? p.casing : p.port;
            if (!real(s)) return null;
            ItemStack copy = s.copy();
            copy.stackSize = 1;
            return copy;
        } catch (RuntimeException | LinkageError unsupported) {
            return null;
        }
    }

    private static final class NamedMachines {

        static final java.util.Map<String, Integer> ids = new java.util.HashMap<>();
        static Block block;
        static {
            try {
                Object[] all = Machines.table();
                block = (Block) Class.forName("gregtech.api.GregTechAPI")
                    .getField("sBlockMachines")
                    .get(null);
                Method get = Class.forName("gregtech.api.interfaces.metatileentity.IMetaTileEntity")
                    .getMethod("getMetaName");
                for (int i = 1; i < all.length && i < 32767; i++) if (all[i] != null) try {
                    ids.put("gt.blockmachines." + get.invoke(all[i]) + ".name", i);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError skip) {}
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {}
        }

        static ItemStack find(String key) {
            Integer id = ids.get(key);
            return id == null || block == null ? null : new ItemStack(block, 1, id);
        }
    }

    private ItemStack casing, port, preferredMatch;
    private int preferred, visits;

    @SuppressWarnings("unchecked")
    private void visit(Object owner, IStructureElement<?> e, World w, int x, int y, int z, ItemStack trigger,
        AutoPlaceEnvironment env, int depth) {
        if (e == null || depth > 6 || ++visits > 48 || preferredMatch != null) return;
        IStructureElement<?> resolved = TemplateRules.unwrap(owner, e);
        if (resolved != null) {
            visit(owner, resolved, w, x, y, z, trigger, env, depth + 1);
            return;
        }
        if (e instanceof IStructureElementChain) {
            for (IStructureElement<?> child : ((IStructureElementChain<?>) e).fallbacks()) {
                if (visits >= 48 || preferredMatch != null) break;
                try {
                    visit(owner, child, w, x, y, z, trigger, env, depth + 1);
                } catch (RuntimeException | LinkageError bad) {}
            }
            if (casing != null || port != null || preferredMatch != null) return;
        }
        boolean hatch = e.getClass()
            .getName()
            .startsWith("gregtech.api.util.HatchElementBuilder$");
        ItemStack value = trigger.copy();
        if (hatch) Settings.set(value, Option.HATCH, 1);
        IStructureElement.BlocksToPlace choices = ((IStructureElement<Object>) e)
            .getBlocksToPlace(owner, w, x, y, z, value, env);
        if (choices == null) return;
        int n = 0;
        if (choices.getStacks() != null) for (ItemStack s : choices.getStacks()) {
            if (++n > 256) break;
            if (!real(s)) continue;
            if (hatch) {
                if (port == null) port = s;
                if (preferred > 0 && s.getItemDamage() == preferred && machine(Block.getBlockFromItem(s.getItem())))
                    preferredMatch = s;
            } else if (casing == null) casing = s;
        }
        if ((hatch || choices.getStacks() == null) && choices.getPredicate() != null) {
            ItemStack wanted = Settings.port(preferred);
            if (wanted != null && choices.getPredicate()
                .test(wanted)) {
                preferredMatch = wanted;
                return;
            }
            if (port == null && casing == null) for (int id : Machines.PORTS) {
                ItemStack candidate = Settings.port(id);
                if (candidate != null && choices.getPredicate()
                    .test(candidate)) {
                    port = candidate;
                    break;
                }
            }
            if (port == null && casing == null && hatch) {
                // hatchId also accepts non-hatch devices such as solar reflectors.
                // A translated description alone is never sufficient.
                List<String> names = ((IStructureElement<Object>) e).getDescription(owner);
                if (names != null) for (String name : names) {
                    ItemStack item = NamedMachines.find(name);
                    if (item != null && choices.getPredicate()
                        .test(item)) {
                        port = item;
                        break;
                    }
                }
            }
        }
    }
}
