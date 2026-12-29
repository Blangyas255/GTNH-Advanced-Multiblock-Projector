package io.github.gtterminal;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

import cpw.mods.fml.common.network.IGuiHandler;

public final class TerminalGuiHandler implements IGuiHandler {

    @Override
    public Object getServerGuiElement(int id, EntityPlayer p, World world, int slot, int y, int z) {
        if (PlacementPrompt.handles(id)) return PlacementPrompt.create(p, id);
        if (id >= TerminalMenu.LAYOUT && id < TerminalMenu.LAYOUT + 6
            && TerminalMenu.validHand(p, p.inventory.currentItem))
            return new TerminalMenu(p, p.inventory.currentItem, slot, y, z, id - TerminalMenu.LAYOUT, false, true);
        if (id >= TerminalMenu.REVIEW && id < TerminalMenu.REVIEW + 6
            && TerminalMenu.validHand(p, p.inventory.currentItem))
            return new TerminalMenu(p, p.inventory.currentItem, slot, y, z, id - TerminalMenu.REVIEW, true);
        if (id >= TerminalMenu.PREVIEW && id < TerminalMenu.PREVIEW + 6
            && TerminalMenu.validHand(p, p.inventory.currentItem))
            return new TerminalMenu(p, p.inventory.currentItem, slot, y, z, id - TerminalMenu.PREVIEW);
        return id == 0 && TerminalMenu.validHand(p, slot) ? new TerminalMenu(p, slot) : null;
    }

    @Override
    public Object getClientGuiElement(int id, EntityPlayer p, World world, int slot, int y, int z) {
        if (PlacementPrompt.handles(id)) {
            TerminalMenu menu = PlacementPrompt.create(p, id);
            return menu == null ? null : new PlacementScreen(menu);
        }
        if (id >= TerminalMenu.LAYOUT && id < TerminalMenu.LAYOUT + 6
            && TerminalMenu.validHand(p, p.inventory.currentItem))
            return new PreviewScreen(
                new TerminalMenu(p, p.inventory.currentItem, slot, y, z, id - TerminalMenu.LAYOUT, false, true));
        if (id >= TerminalMenu.REVIEW && id < TerminalMenu.REVIEW + 6
            && TerminalMenu.validHand(p, p.inventory.currentItem))
            return new ReviewScreen(
                new TerminalMenu(p, p.inventory.currentItem, slot, y, z, id - TerminalMenu.REVIEW, true));
        if (id >= TerminalMenu.PREVIEW && id < TerminalMenu.PREVIEW + 6
            && TerminalMenu.validHand(p, p.inventory.currentItem))
            return new PreviewScreen(
                new TerminalMenu(p, p.inventory.currentItem, slot, y, z, id - TerminalMenu.PREVIEW));
        return id == 0 && TerminalMenu.validHand(p, slot) ? new TerminalScreen(new TerminalMenu(p, slot)) : null;
    }
}
