package io.github.gtterminal;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;

import com.gtnewhorizon.structurelib.StructureLib;
import com.gtnewhorizon.structurelib.item.ItemConstructableTrigger;

import cpw.mods.fml.common.network.internal.FMLNetworkHandler;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public final class TerminalItem extends ItemConstructableTrigger {

    public static boolean skipPorts(ItemStack stack) {
        return stack != null && stack.getItem() instanceof TerminalItem && Settings.read(stack, Option.HATCH) == 0;
    }

    TerminalItem() {
        setUnlocalizedName("gtterminal.ultimate_terminal");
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
    public void onUpdate(ItemStack hand, World world, net.minecraft.entity.Entity entity, int slot, boolean current) {
        if (world.isRemote || !current || !(entity instanceof EntityPlayerMP)) return;
        EntityPlayerMP p = (EntityPlayerMP) entity;
        if (entity.ticksExisted % 10 != 0) return;
        if (entity.ticksExisted % 20 == 0 && !MaterialRoute.reclaim(p)) return;
        BuildManager builds = AdvancedTerminal.BUILDS;
        if (!builds.mayPrepare() || !builds.idlePlan.candidate(p, hand)) return;
        try {
            net.minecraft.util.MovingObjectPosition hit = getMovingObjectPositionFromPlayer(world, p, false);
            if (hit != null && hit.typeOfHit == net.minecraft.util.MovingObjectPosition.MovingObjectType.BLOCK
                && world.blockExists(hit.blockX, hit.blockY, hit.blockZ))
                builds.idlePlan
                    .offer(p, hand, world.getTileEntity(hit.blockX, hit.blockY, hit.blockZ), hit.sideHit, false);
        } catch (RuntimeException | LinkageError unsupported) {}
    }

    @Override
    public ItemStack onItemRightClick(ItemStack hand, World world, EntityPlayer player) {
        if (player instanceof FakePlayer || !TerminalMenu.validHand(player, player.inventory.currentItem)
            || getMovingObjectPositionFromPlayer(world, player, true) != null) return hand;
        // In 1.7.10 returning a new stack marks an air click as handled on the client.
        // Keep Backhand from activating the other hand while the server opens the GUI.
        if (world.isRemote) {
            if (!player.isSneaking()) TemplateLibrary.airClick();
            return hand.copy();
        }
        if (player instanceof EntityPlayerMP) {
            if (Blueprint.air((EntityPlayerMP) player)) return hand;
            AdvancedTerminal.BUILDS.cancel((EntityPlayerMP) player);
            FMLNetworkHandler.openGui(
                player,
                player.isSneaking() ? StructureLib.instance() : AdvancedTerminal.instance,
                0,
                world,
                player.inventory.currentItem,
                0,
                0);
        }
        return hand;
    }

    @Override
    public boolean onItemUse(ItemStack hand, EntityPlayer player, World world, int x, int y, int z, int side,
        float hitX, float hitY, float hitZ) {
        // Forge sends the click after onItemUseFirst and before this callback.
        // Only acknowledge actual controllers, leaving normal block interaction alone.
        return world.isRemote && TerminalMenu.validHand(player, player.inventory.currentItem)
            && (Blueprint.latest != null && Blueprint.latest.index >= 0
                || BuildManager.resolve(world.getTileEntity(x, y, z), side) != null);
    }

    @Override
    public boolean onItemUseFirst(ItemStack hand, EntityPlayer player, World world, int x, int y, int z, int side,
        float hitX, float hitY, float hitZ) {
        if (player instanceof FakePlayer || !TerminalMenu.validHand(player, player.inventory.currentItem)) return false;
        if (world.isRemote) {
            // False allows Forge to send the interaction to the server. Never place blocks client-side.
            if (!TemplateLibrary.armed() && BuildManager.resolve(world.getTileEntity(x, y, z), side) != null)
                TerminalPreview.clear();
            return false;
        }
        if (!(player instanceof EntityPlayerMP)) return false;
        if (Blueprint.click((EntityPlayerMP) player, hand, world, x, y, z, side, hitX, hitY, hitZ)) return true;
        if (player.isSneaking() && world.blockExists(x, y, z)
            && BuildManager.resolve(world.getTileEntity(x, y, z), side) == null
            && BoundNetwork.bind((EntityPlayerMP) player, hand, world.getTileEntity(x, y, z), side)) {
            AdvancedTerminal.BUILDS.cancel((EntityPlayerMP) player);
            return true;
        }
        return AdvancedTerminal.BUILDS.use((EntityPlayerMP) player, hand, world, x, y, z, side);
    }

    @Override
    @SideOnly(Side.CLIENT)
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void addInformation(ItemStack hand, EntityPlayer player, List lines, boolean advanced) {
        for (int i = 0; i < 3; i++) lines.add(StatCollector.translateToLocal("gtterminal.tip." + i));
        int mode = Settings.read(hand, Option.MODE);
        lines.add(
            StatCollector.translateToLocalFormatted(
                "gtterminal.tip.status",
                StatCollector.translateToLocal("gtterminal.mode." + mode),
                StatCollector.translateToLocal("gtterminal.source." + Settings.read(hand, Option.SOURCE))));
        int coil = Settings.read(hand, Option.COIL);
        lines.add(
            StatCollector.translateToLocalFormatted(
                "gtterminal.tip.values",
                Settings.read(hand, Option.MASTER),
                coil == 0 ? StatCollector.translateToLocal("gtterminal.auto") : coil,
                Settings.read(hand, Option.LENGTH),
                Settings.read(hand, Option.HEIGHT)));
        {
            lines.add(StatCollector.translateToLocal("gtterminal.ultimate.tip"));
            lines.add(StatCollector.translateToLocal("gtterminal.mirror." + Settings.mirror(hand)));
            if (hand.hasTagCompound() && hand.getTagCompound()
                .hasKey("gtterminal.bound", 10)) {
                net.minecraft.nbt.NBTTagCompound link = hand.getTagCompound()
                    .getCompoundTag("gtterminal.bound");
                lines.add(
                    StatCollector.translateToLocalFormatted(
                        "gtterminal.bind.linked",
                        link.getInteger("dim"),
                        link.getInteger("x"),
                        link.getInteger("y"),
                        link.getInteger("z")));
            }
        }
        if (mode == 2) lines.add(StatCollector.translateToLocal("gtterminal.exchange.warning"));
    }
}
