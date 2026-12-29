package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Mouse;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Read-only item comparison. The server is the sole owner of the operation and its target. */
@SideOnly(Side.CLIENT)
final class ReviewScreen extends TerminalWindow {

    private boolean submitted, includePorts;
    private int page;
    private static final int LINES = 4;

    ReviewScreen(TerminalMenu menu) {
        super(menu);
        xSize = 226;
        ySize = 206;
    }

    private ItemStack part(int k) {
        int[] data = menu.details;
        if (data[k] == 0) return null;
        Item type = Item.getItemById(data[k]);
        return type == null ? null : new ItemStack(type, 1, data[k + 1]);
    }

    private int visibleTypes() {
        return includePorts ? menu.types : menu.normalTypes;
    }

    private int total() {
        return menu.count + (includePorts ? menu.ports : 0);
    }

    private int pages() {
        return Math.max(1, (visibleTypes() + LINES - 1) / LINES);
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float t, int mx, int my) {
        begin(mx, my);
        int x = guiLeft, y = guiTop;
        boolean remove = menu.operation == 4 || menu.operation == 5;
        card(x, y, xSize, ySize);
        iconIn(new ItemStack(AdvancedTerminal.ultimate), x + 4, y + 3, 18, 18, 16);
        left(
            tr(menu.operation == 5 ? "review.partial" : remove ? "review.title" : "review.grade"),
            x + 22,
            y + 5,
            182,
            14,
            INK);
        key(x + 207, y + 5, 14, 14, "×");
        if (!menu.received) {
            end();
            return;
        }
        inset(x + 6, y + 23, 214, 31);
        left(tr(remove ? "review.amount" : "review.swapAmount", total(), menu.shared), x + 10, y + 24, 206, 15, INK);
        left(
            tr("review.destination." + menu.destination),
            x + 10,
            y + 39,
            206,
            14,
            menu.destination == 2 ? RED : Panel.BLUE);
        left(tr("review.at", menu.x, menu.y, menu.z), x + 10, y + 56, pages() > 1 ? 144 : 206, 16, GREY);
        if (pages() > 1) {
            arrow(x + 156, y + 57, -1);
            arrow(x + 205, y + 57, 1);
            center((page + 1) + "/" + pages(), x + 171, y + 60, 33, INK);
        }
        inset(x + 6, y + 74, 214, 86);
        for (int i = 0; i < LINES && page * LINES + i < visibleTypes(); i++) {
            int k = 6 * (i + page * LINES), r = y + 76 + i * 20;
            ItemStack old = part(k), next = part(k + 2);
            if (old == null) continue;
            if (at(x + 8, r, 210, 20)) {
                fill(x + 8, r, 210, 20, 0xd5d5d5);
                note(tr("review.return", old.getDisplayName(), menu.details[k + 4]));
                if (next != null) note(tr("review.take", next.getDisplayName(), menu.details[k + 4]));
            }
            slot(old, x + 9, r + 1, 1, false);
            left(old.getDisplayName(), x + 30, r, next == null ? 145 : 51, 20, INK);
            if (next != null) {
                label("→", x + 83, r, 12, 20, GREY);
                slot(next, x + 96, r + 1, 1, false);
                left(next.getDisplayName(), x + 118, r, 55, 20, Panel.BLUE);
            }
            fitted("×" + menu.details[k + 4], x + 175, r + 6, 41, INK);
        }
        if (remove && menu.ports > 0) {
            if (key(
                x + 6,
                y + 162,
                124,
                16,
                tr(includePorts ? "review.portsOn" : "review.portsOff", menu.ports),
                includePorts ? 3 : 0)) note(tr("review.portsTip"));
            label(
                tr(menu.unsafe > 0 ? "review.unsafe" : "review.keepMain", menu.unsafe),
                x + 132,
                y + 162,
                88,
                16,
                GREY);
        } else label(
            tr(remove && menu.unsafe > 0 ? "review.unsafeFull" : "review.keep", menu.unsafe),
            x + 6,
            y + 162,
            214,
            16,
            GREY);
        if (at(x + 6, y + 161, 214, 18) && menu.unsafe > 0) {
            note(tr("review.unsafeTip", menu.unsafe));
            int[] a = menu.retained;
            if (a[0] != 0) {
                String name = "#" + a[1] + "/" + a[2];
                try {
                    net.minecraft.block.Block b = net.minecraft.block.Block.getBlockById(a[1]);
                    if (b != null) name = b.getLocalizedName() + " " + name;
                } catch (RuntimeException | LinkageError ignored) {}
                note(tr("review.first", name, menu.x + a[3], menu.y + a[4], menu.z + a[5]));
                note(tr("review.why" + a[0]));
            }
        }
        key(x + 6, y + 182, 101, 17, tr("review.cancel"));
        if (key(
            x + 110,
            y + 182,
            110,
            17,
            tr(remove ? "review.confirm" : "review.change"),
            submitted || total() == 0 ? 2 : remove ? 3 : 1)) note(tr("review.note"));
        end();
    }

    @Override
    protected void mouseClicked(int mx, int my, int button) {
        if (submitted) return;
        mouseX = mx;
        mouseY = my;
        int x = guiLeft, y = guiTop;
        if (at(x + 206, y + 4, 16, 16) || at(x + 6, y + 182, 101, 17)) {
            mc.thePlayer.closeScreen();
            return;
        }
        if (at(x + 156, y + 57, 14, 14)) page = (page + pages() - 1) % pages();
        if (at(x + 205, y + 57, 14, 14)) page = (page + 1) % pages();
        if (button == 0 && menu.received && menu.ports > 0 && at(x + 6, y + 162, 124, 16)) {
            includePorts = !includePorts;
            page = includePorts ? menu.normalTypes / LINES : 0;
            page = Math.min(page, pages() - 1);
            return;
        }
        if (button == 0 && at(x + 110, y + 182, 110, 17) && menu.received && total() > 0) {
            submitted = true;
            send(includePorts ? TerminalMenu.CONFIRM_PORTS : TerminalMenu.CONFIRM);
        }
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        page = Math.min(pages() - 1, Math.max(0, page - Integer.signum(Mouse.getEventDWheel())));
    }
}
