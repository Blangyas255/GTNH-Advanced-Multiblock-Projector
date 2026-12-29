package io.github.gtterminal;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.logging.Logger;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Hide NEI only on our full-screen canvas or while the settings drawer is open.
 * Use its optional client API without requiring the server or other packs to supply NEI.
 */
@SideOnly(Side.CLIENT)
final class NeiPanels {

    private NeiPanels() {}

    private static boolean connected;

    static boolean registered() {
        return connected;
    }

    static boolean recipe(net.minecraft.item.ItemStack stack, boolean usages) {
        if (stack == null) return false;
        try {
            Class<?> gui = Class.forName("codechicken.nei.recipe." + (usages ? "GuiUsageRecipe" : "GuiCraftingRecipe"));
            return Boolean.TRUE.equals(
                gui.getMethod("openRecipeGui", String.class, Object[].class)
                    .invoke(null, "item", new Object[] { stack.copy() }));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return false;
        }
    }

    static void register() {
        try {
            Class<?> api = Class.forName("codechicken.nei.api.API");
            Class<?> hook = Class.forName("codechicken.nei.api.INEIGuiHandler");
            Field visible = Class.forName("codechicken.nei.VisiblityData")
                .getField("showNEI");
            Object handler = Proxy
                .newProxyInstance(hook.getClassLoader(), new Class<?>[] { hook }, (instance, method, args) -> {
                    switch (method.getName()) {
                        case "modifyVisiblity":
                            if (args[0] instanceof TerminalWindow && ((TerminalWindow) args[0]).coversPanels())
                                visible.setBoolean(args[1], false);
                            return args[1];
                        case "getItemSpawnSlots":
                            return Collections.emptyList();
                        case "equals":
                            return instance == args[0];
                        case "hashCode":
                            return System.identityHashCode(instance);
                        case "toString":
                            return "GT Terminal GUI handler";
                        default:
                            return method.getReturnType() == boolean.class ? Boolean.FALSE : null;
                    }
                });
            api.getMethod("registerNEIGuiHandler", hook)
                .invoke(null, handler);
            connected = true;
        } catch (ClassNotFoundException absent) {
            // Packs without NEI do not require layout compatibility.
        } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
            Logger.getLogger("gtterminal")
                .fine("Optional NEI panel API is unavailable");
        }
    }
}
