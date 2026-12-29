package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import java.util.ArrayList;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * A single explicit bookmark request may span several ME stock query windows.
 * Never mistake an unopened page or an offline network for zero inventory.
 */
@SideOnly(Side.CLIENT)
final class PreviewBookmarks {

    final PreviewData snapshot;
    final boolean linked;
    private final TerminalWindow screen;
    private final ArrayList<ItemStack> lines = new ArrayList<>();
    private final NeiBookmarks marks = new NeiBookmarks();
    private int start, waiting, serial;
    private long deadline;

    PreviewBookmarks(TerminalWindow screen, PreviewData data, int only, boolean remote) {
        this.screen = screen;
        snapshot = data;
        linked = remote;
        for (int i = 1; i < data.groups.size(); i++) {
            if (only >= 0 && i != only) continue;
            PreviewData.Group g = data.groups.get(i);
            if (g.needed <= 0) continue;
            if (g.stack == null || g.stack.getItem() == null
                || g.stack.getItemDamage() < 0
                || g.stack.getItemDamage() >= 32767
                || remote && g.stack.hasTagCompound()) {
                marks.unknown++;
                continue;
            }
            ItemStack stack = g.stack.copy();
            stack.stackSize = g.needed;
            boolean found = false;
            for (ItemStack prior : lines)
                if (prior.isItemEqual(stack) && ItemStack.areItemStackTagsEqual(prior, stack)) {
                    prior.stackSize += g.needed;
                    found = true;
                    break;
                }
            if (!found) lines.add(stack);
        }
        if (data.truncated) marks.unknown++;
        if (remote && !lines.isEmpty()) screen.flash(tr("mark.pending"));
    }

    private void accept(ItemStack wanted, int remote) {
        if (remote < 0) {
            marks.unknown++;
            return;
        }
        int deficit = wanted.stackSize - remote;
        ItemStack[] bag = Minecraft.getMinecraft().thePlayer.inventory.mainInventory;
        for (int i = 0; i < Math.min(36, bag.length) && deficit > 0; i++) {
            ItemStack s = bag[i];
            if (s != null && s.stackSize > 0 && s.isItemEqual(wanted) && ItemStack.areItemStackTagsEqual(s, wanted))
                deficit -= s.stackSize;
        }
        marks.add(wanted, deficit);
    }

    boolean done() {
        if (!linked) {
            for (ItemStack s : lines) accept(s, 0);
            marks.save(screen);
            return true;
        }
        if (waiting > 0) {
            int[] counts = StockView.response(screen.menu.windowId, serial);
            if (counts == null && System.nanoTime() < deadline) return false;
            if (counts == null || counts.length != waiting) {
                screen.flash(tr("mark.unknown"));
                return true;
            }
            for (int i = 0; i < waiting; i++)
                accept(lines.get(start + i), counts[i] < 0 ? -1 : counts[i] & ~StockView.CRAFT);
            start += waiting;
            waiting = 0;
        }
        if (start >= lines.size()) {
            marks.save(screen);
            return true;
        }
        waiting = Math.min(StockView.MAX, lines.size() - start);
        int[] ids = new int[waiting];
        for (int i = 0; i < waiting; i++) ids[i] = Ingredient.key(lines.get(start + i));
        serial = StockView.ask(screen.menu.windowId, ids);
        deadline = System.nanoTime() + 6000000000L;
        return false;
    }
}
