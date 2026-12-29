package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import java.lang.reflect.Method;
import java.util.ArrayList;

import net.minecraft.item.ItemStack;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Pure client action. Use NEI's add-only operation on a copy. Never call
 * its toggle, removal, recipe mutation or pull-to-inventory paths.
 */
@SideOnly(Side.CLIENT)
final class NeiBookmarks {

    private final ArrayList<ItemStack> lines = new ArrayList<>();
    int unknown;

    void add(ItemStack source, int deficit) {
        if (deficit <= 0) return;
        if (source == null || source.getItem() == null
            || source.getItemDamage() < 0
            || source.getItemDamage() >= 32767) {
            unknown++;
            return;
        }
        for (ItemStack line : lines) if (line.isItemEqual(source) && ItemStack.areItemStackTagsEqual(line, source)) {
            if (deficit > Integer.MAX_VALUE - line.stackSize) {
                unknown++;
                return;
            }
            line.stackSize += deficit;
            return;
        }
        ItemStack request = source.copy();
        request.stackSize = deficit;
        lines.add(request);
    }

    void save(TerminalWindow w) {
        if (lines.isEmpty()) {
            w.flash(tr(unknown == 0 ? "mark.none" : "mark.unknown"));
            return;
        }
        int added = 0, kept = 0;
        boolean saveFailed = false;
        try {
            Object panel = Class.forName("codechicken.nei.ItemPanels")
                .getField("bookmarkPanel")
                .get(null);
            Class<?> api = Class.forName("codechicken.nei.BookmarkPanel");
            Method add = api.getMethod("addItem", ItemStack.class);
            if (panel == null || add.getReturnType() != boolean.class) {
                w.flash(tr("mark.unsupported"));
                return;
            }
            // NEI swaps its panel grid in update(). A fullscreen container
            // may hide the panel for the entire session. Bind the current
            // namespace before using its add-only API, then save the batch once.
            Method update = api.getMethod("update"), persist = api.getMethod("save");
            update.invoke(panel);
            try {
                for (ItemStack stack : lines) {
                    if (Boolean.TRUE.equals(add.invoke(panel, stack.copy()))) added++;
                    else kept++;
                }
            } finally {
                if (added > 0) {
                    try {
                        persist.invoke(panel);
                    } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
                        saveFailed = true;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            if (added + kept == 0) {
                w.flash(tr("mark.unsupported"));
                return;
            }
            unknown += lines.size() - added - kept;
        }
        w.flash(saveFailed ? tr("mark.session", added) : tr("mark.saved", added, kept, unknown));
    }
}
