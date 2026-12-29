package io.github.gtterminal;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ICrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;

import cpw.mods.fml.common.network.internal.FMLNetworkHandler;

/**
 * One authenticated pause in a projection. No positions, resources or prices
 * are ever supplied by a button. The server owns this object until window close.
 */
final class PlacementPrompt {

    private static final int OBSTRUCTION = 40, ORDER = 41;
    private static final ThreadLocal<PlacementPrompt> OPENING = new ThreadLocal<>();
    static final int ARM = 1, APPLY = 2, PREV = 3, NEXT = 4, JUMP = 8, MAX_ROWS = 6;
    int page, pages = 1, result;
    private long nextPage;

    int jumpId(int row) {
        return JUMP + (page % 30) * 8 + row;
    }

    final boolean order;
    final int[] view = new int[3 + MAX_ROWS * 6];
    boolean loaded, armed;
    private EntityPlayerMP owner;
    private BuildManager.Job job;
    private ItemStack hand;
    private World world;
    private int x, y, z, side;
    private MaterialBook book;
    private boolean resumed;
    private long until, confirmUntil, armedAt;

    private PlacementPrompt(boolean isOrder) {
        order = isOrder;
    }

    static boolean handles(int id) {
        return id == ORDER || id == OBSTRUCTION;
    }

    static TerminalMenu create(EntityPlayer player, int id) {
        if (!TerminalMenu.validHand(player, player.inventory.currentItem)) return null;
        PlacementPrompt prompt = player.worldObj.isRemote ? new PlacementPrompt(id == ORDER) : OPENING.get();
        if (prompt == null || prompt.order != (id == ORDER) || !player.worldObj.isRemote && prompt.owner != player)
            return null;
        TerminalMenu m = new TerminalMenu(player, player.inventory.currentItem);
        m.prompt = prompt;
        return m;
    }

    private void open(EntityPlayerMP p) {
        if (OPENING.get() != null || p.openContainer != p.inventoryContainer) return;
        owner = p;
        hand = p.getHeldItem()
            .copy();
        world = p.worldObj;
        until = System.nanoTime() + 180000000000L;
        OPENING.set(this);
        try {
            FMLNetworkHandler.openGui(
                p,
                AdvancedTerminal.instance,
                order ? ORDER : OBSTRUCTION,
                world,
                p.inventory.currentItem,
                0,
                0);
        } finally {
            OPENING.remove();
        }
        if (p.openContainer instanceof TerminalMenu && ((TerminalMenu) p.openContainer).prompt == this) {
            if (job != null) job.suspended = true;
            Blueprint.hold(p, (TerminalMenu) p.openContainer);
        }
    }

    static void controller(EntityPlayerMP p, ItemStack item, int x, int y, int z, int side) {
        PlacementPrompt d = new PlacementPrompt(true);
        d.book = new MaterialBook();
        d.book.add(item, x, y, z);
        d.x = x;
        d.y = y;
        d.z = z;
        d.side = side;
        if (!d.book.lines.isEmpty()) d.open(p);
    }

    static void materials(BuildManager.Job job, MaterialBook book) {
        if (book == null || book.lines.isEmpty()) return;
        PlacementPrompt d = new PlacementPrompt(true);
        d.job = job;
        d.book = book;
        d.open(job.actor);
    }

    static void conflict(BuildManager.Job job) {
        PlacementPrompt d = new PlacementPrompt(false);
        d.job = job;
        d.pages = job.check.describe(d.view, 0);
        d.open(job.actor);
    }

    void sync(TerminalMenu menu, ICrafting out) {
        if (order) return;
        for (int i = 0; i < view.length; i++) {
            out.sendProgressBarUpdate(menu, i * 2, view[i] & 65535);
            out.sendProgressBarUpdate(menu, i * 2 + 1, view[i] >>> 16);
        }
        out.sendProgressBarUpdate(menu, 122, page);
        out.sendProgressBarUpdate(menu, 123, pages);
        out.sendProgressBarUpdate(menu, 120, 1);
    }

    void receive(int index, int value) {
        if (index == 120) {
            loaded = value == 1;
            return;
        }
        if (index == 121) {
            armed = value == 1;
            return;
        }
        if (index == 122) {
            page = value;
            return;
        }
        if (index == 123) {
            pages = Math.max(1, value);
            return;
        }
        if (index == 124) {
            result = value;
            return;
        }
        if (index < 0 || index >= view.length * 2) return;
        int i = index >> 1;
        if ((index & 1) == 0) view[i] = (view[i] & 0xffff0000) | (value & 65535);
        else view[i] = (view[i] & 65535) | (value << 16);
    }

    boolean valid(EntityPlayerMP p, TerminalMenu menu) {
        if (owner != p || world != p.worldObj
            || !p.capabilities.allowEdit
            || !p.isEntityAlive()
            || System.nanoTime() > until
            || !ItemStack.areItemStacksEqual(hand, p.getHeldItem())) return false;
        if (job != null) return job.valid(p, menu) && !job.busy();
        return !p.capabilities.isCreativeMode && p.getDistanceSq(x + .5, y + .5, z + .5) <= 64
            && world.blockExists(x, y, z)
            && world.getBlock(x, y, z) == Blocks.air
            && world.getTileEntity(x, y, z) == null
            && world.canMineBlock(p, x, y, z)
            && p.canPlayerEdit(x, y, z, side, hand);
    }

    MaterialBook orderBook(TerminalMenu menu, EntityPlayerMP p) {
        return order && p.openContainer == menu
            && !p.capabilities.isCreativeMode
            && valid(p, menu)
            && Settings.read(hand, Option.SOURCE) == 1
            && BoundNetwork.linked(hand) ? book : null;
    }

    boolean press(EntityPlayerMP p, TerminalMenu menu, int id) {
        if (order || job == null || job.check == null || !valid(p, menu) || view[0] <= 0 || resumed) return false;
        if (id == PREV || id == NEXT) {
            if (pages <= 1 || System.nanoTime() < nextPage) {
                menu.progress(120, 1);
                return false;
            }
            nextPage = System.nanoTime() + 75000000L;
            page = Math.floorMod(page + (id == PREV ? -1 : 1), pages);
            pages = job.check.describe(view, page);
            armed = false;
            menu.progress(121, 0);
            menu.progress(124, 0);
            menu.progress(120, 0);
            for (int j = 0; j < view.length; j++) {
                menu.progress(j * 2, view[j] & 65535);
                menu.progress(j * 2 + 1, view[j] >>> 16);
            }
            menu.progress(122, page);
            menu.progress(123, pages);
            menu.progress(120, 1);
            return true;
        }
        if (id >= JUMP) {
            int row = id - jumpId(0);
            if (row < 0 || row >= view[2] || row >= MAX_ROWS) return false;
            armed = false;
            menu.progress(121, 0);
            int outcome = ClashTravel.visit(p, menu, view, 3 + row * 6);
            if (p.openContainer == menu) menu.progress(124, outcome);
            if (outcome == ClashTravel.OK) p.addChatMessage(new ChatComponentTranslation("gtterminal.conflict.jump1"));
            return outcome == ClashTravel.OK;
        }
        if (view[1] != 0) return false;
        if (id == ARM) {
            armed = true;
            armedAt = System.nanoTime();
            confirmUntil = armedAt + 15000000000L;
            menu.progress(121, 1);
            return true;
        }
        if (id != APPLY || !armed || System.nanoTime() - armedAt < 350000000L) return false;
        armed = false;
        if (System.nanoTime() > confirmUntil) {
            menu.progress(121, 0);
            return false;
        }
        resumed = true;
        p.closeScreen();
        if (!AdvancedTerminal.BUILDS.resume(job)) {
            job.suspended = false;
            job.finish();
            p.addChatMessage(new ChatComponentTranslation("gtterminal.work.changed"));
        }
        return true;
    }

    void close(EntityPlayerMP p, TerminalMenu menu) {
        if (owner != p) return;
        Blueprint.release(p, menu, resumed);
        if (job != null && !resumed) {
            job.suspended = false;
            job.finish();
        }
        owner = null;
        book = null;
    }
}
