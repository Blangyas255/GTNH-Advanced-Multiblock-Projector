package io.github.gtterminal;

import java.util.List;

import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Read-only compatibility ID for 0.4 worlds. Never craftable, searchable or usable. */
final class LegacyItem extends Item {

    LegacyItem() {
        setUnlocalizedName("gtterminal.migration");
        setTextureName("gregtech:gt.Item_Drone_Remote_Interface");
        setMaxStackSize(1);
    }

    @cpw.mods.fml.relauncher.SideOnly(cpw.mods.fml.relauncher.Side.CLIENT)
    @Override
    public void registerIcons(net.minecraft.client.renderer.texture.IIconRegister register) {
        itemIcon = register.registerIcon(
            InstalledArtwork.available() ? "gtterminal_local:projector" : "gregtech:gt.Item_Drone_Remote_Interface");
    }

    @cpw.mods.fml.relauncher.SideOnly(cpw.mods.fml.relauncher.Side.CLIENT)
    @Override
    public int getColorFromItemStack(ItemStack stack, int pass) {
        return InstalledArtwork.available() ? 0xffffff : 0xc1f1ff;
    }

    @Override
    @SideOnly(Side.CLIENT)
    @SuppressWarnings("rawtypes")
    public void getSubItems(Item item, CreativeTabs tab, List out) {}

    @SideOnly(Side.CLIENT)
    void hide() {
        try {
            Class.forName("codechicken.nei.api.API")
                .getMethod("hideItem", ItemStack.class)
                .invoke(null, new ItemStack(this, 1, 32767));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            // NEI is optional. There are no sub-items or recipes for this ID.
        }
    }

    @Override
    public void onUpdate(ItemStack old, World world, Entity entity, int slot, boolean current) {
        if (world.isRemote || !(entity instanceof EntityPlayerMP) || old.stackSize != 1) return;
        EntityPlayerMP player = (EntityPlayerMP) entity;
        if (slot < 0 || slot >= player.inventory.mainInventory.length || player.inventory.mainInventory[slot] != old)
            return;
        ItemStack upgraded = new ItemStack(AdvancedTerminal.ultimate);
        upgraded.setTagCompound(
            old.copy()
                .getTagCompound());
        if (Settings.read(upgraded, Option.MODE) >= 2) Settings.set(upgraded, Option.MODE, 0);
        player.inventory.setInventorySlotContents(slot, upgraded);
        player.inventory.markDirty();
    }
}
