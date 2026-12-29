package io.github.gtterminal;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;

import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementCheckOnly;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Read-only compatibility for structure predicates which do not expose an ItemStack.
 * None of these examples are eligible for placement/removal or inventory calculations.
 */
@SideOnly(Side.CLIENT)
final class TemplateRules {

    private static final String SL = "com.gtnewhorizon.structurelib.structure.";
    private static final String SPC = "com.gtnh.processingplus.machines.MTE_SPC";
    private static final String SOLAR = "gtPlusPlus.xmod.gregtech.common.tileentities.machines.multi.production.MTESolarTower";

    private static Object member(Object target, String name) throws ReflectiveOperationException {
        Field f = target.getClass()
            .getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    static boolean air(IStructureElement<?> e, Object machine) {
        if (e == null) return false;
        String type = e.getClass()
            .getName();
        if (type.equals("bartworks.common.tileentities.multis.mega.MegaMultiBlockBase$StructureElementAirNoHint"))
            return true;
        if (type.startsWith(SL + "StructureUtility$")) try {
            if (member(e, "val$block") == Blocks.air) return true;
        } catch (ReflectiveOperationException | RuntimeException noExplicitBlock) {}
        String owner = machine.getClass()
            .getName();
        // Space for the crafting animation and the hollow center of an intermediate
        // distillation layer. Do not treat arbitrary check-only elements as air.
        if (e instanceof IStructureElementCheckOnly && type.startsWith(owner + "$")
            && (owner.equals("gregtech.common.tileentities.machines.multi.MTELargeMolecularAssembler")
                || owner.equals("bartworks.common.tileentities.multis.mega.MTEMegaDistillTowerLegacy")))
            return true;
        if (owner.equals("kubatech.tileentity.gregtech.multiblock.MTEMegaIndustrialApiary")
            && type.equals(owner + "$1")) return true;
        return owner.equals(SPC) && type.equals(SPC + "$2"); // an empty adapter bay is legal
    }

    static IStructureElement<?> unwrap(Object owner, IStructureElement<?> e) {
        try {
            String name = e.getClass()
                .getName();
            Object result = null;
            if (name.equals(SL + "LazyStructureElement")) {
                Method get = e.getClass()
                    .getDeclaredMethod("get", Object.class);
                get.setAccessible(true);
                result = get.invoke(e, owner);
            } else if (name.equals(SOLAR + "$1$1")) result = member(e, "val$delegate");
            if (result != e && result instanceof IStructureElement) return (IStructureElement<?>) result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {}
        return null;
    }

    static ItemStack station(Object owner, IStructureElement<?> e) {
        if (!owner.getClass()
            .getName()
            .equals(SPC)
            || !e.getClass()
                .getName()
                .equals(SPC + "$1"))
            return null;
        try {
            Class<?> api = Class.forName("gregtech.api.GregTechAPI");
            Object[] table = (Object[]) api.getField("METATILEENTITIES")
                .get(null);
            Class<?> basic = Class.forName("gregtech.api.metatileentity.implementations.MTEBasicMachine");
            Class<?> meta = Class.forName("gregtech.api.interfaces.metatileentity.IMetaTileEntity");
            Method detect = Class.forName("com.gtnh.processingplus.machines.spc.MachineType")
                .getDeclaredMethod("detect", meta);
            detect.setAccessible(true);
            for (int i = 1; i < table.length && i < 32767; i++) {
                if (!basic.isInstance(table[i])) continue;
                Object type = detect.invoke(null, table[i]);
                if (type != null && !"UNKNOWN".equals(String.valueOf(type))) return new ItemStack(
                    (Block) api.getField("sBlockMachines")
                        .get(null),
                    1,
                    i);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {}
        return null;
    }
}
