package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Mouse;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class PlacementScreen extends TerminalWindow {

    private final PlacementPrompt prompt;
    private OrderPanel orders;
    private int page = -1, selected, visible;
    private long requested;
    private boolean pinned;

    PlacementScreen(TerminalMenu menu) {
        super(menu);
        prompt = menu.prompt;
    }

    @Override
    public void initGui() {
        xSize = 258;
        visible = Math.max(1, Math.min(PlacementPrompt.MAX_ROWS, (height - 112) / 20));
        ySize = visible * 20 + 100;
        super.initGui();
        page = -1;
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        // 1.7 assigns windowId after displayGuiScreen() and initGui().
        if (prompt.order && orders == null && menu.windowId > 0) orders = new OrderPanel(this);
        if (orders != null) orders.update();
        if (!prompt.order && prompt.loaded) {
            if (page != prompt.page) {
                page = prompt.page;
                selected = 0;
                pinned = false;
            }
            if (prompt.view[2] > 0) ConflictGuide.show(prompt.view, selected, pinned);
        }
    }

    @Override
    public void onGuiClosed() {
        if (!prompt.order) ConflictGuide.endPreview();
        super.onGuiClosed();
    }

    private void turnPage(int d) {
        if (prompt.order || !prompt.loaded || prompt.pages < 2 || System.nanoTime() < requested) return;
        requested = System.nanoTime() + 115000000L;
        pinned = false;
        send(d < 0 ? PlacementPrompt.PREV : PlacementPrompt.NEXT);
    }

    private int pages() {
        return prompt.pages;
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float t, int mx, int my) {
        begin(mx, my);
        if (prompt.order) {
            if (orders != null) orders.draw();
            else center(tr("order.waitPrep"), 0, height / 2, width, GREY);
            end();
            return;
        }
        int x = guiLeft, y = guiTop, base = y + ySize;
        int[] v = prompt.view;
        boolean allowed = prompt.loaded && v[1] == 0 && v[0] > 0;
        card(x, y, xSize, ySize);
        ProjectorSkin.icon(ProjectorSkin.BLOCK, x + 6, y + 6, 14, RED);
        left(tr("conflict.title"), x + 22, y + 5, pages() > 1 ? 119 : 214, 15, RED);
        key(x + 238, y + 5, 14, 14, "×");
        if (pages() > 1) {
            arrow(x + 144, y + 5, -1);
            fitted((prompt.page + 1) + "/" + pages(), x + 159, y + 8, 60, INK);
            arrow(x + 221, y + 5, 1);
        }
        fitted(tr("conflict.count", v[0], v[1]), x + 8, y + 26, 242, INK);
        inset(x + 6, y + 40, 246, visible * 20 + 2);
        for (int i = 0; i < visible && i < v[2]; i++) {
            int k = 3 + 6 * i, r = y + 41 + i * 20;
            if (selected == i || at(x + 6, r, 246, 20)) {
                fill(x + 7, r, 244, 20, selected == i ? 0xe5d6b3 : 0xcecece);
                if (selected == i) outline(x + 7, r, 244, 20, 0x9b600b);
            }
            Block b = Block.getBlockById(v[k + 3]);
            ItemStack item = b == null ? null : new ItemStack(b, 1, v[k + 4]);
            String name = "?";
            if (item != null && item.getItem() != null) {
                icon(item, x + 9, r + 2);
                try {
                    name = item.getDisplayName();
                } catch (RuntimeException | LinkageError ignored) {}
            }
            String point = v[k] + ", " + v[k + 1] + ", " + v[k + 2];
            left(name, x + 30, r, 96, 20, v[k + 5] == 0 ? INK : RED);
            left(point, x + 132, r, 115, 20, GREY);
            if (at(x + 6, r, 246, 20)) {
                note(name);
                note(point);
                note(tr("conflict.reason" + v[k + 5]));
            }
        }
        String status = prompt.result > 0 ? "conflict.jump" + prompt.result
            : !allowed ? "conflict.locked" : prompt.armed ? "conflict.warn" : "conflict.safe";
        fitted(tr(status), x + 8, base - 49, 242, prompt.result > 1 || !allowed ? RED : INK);
        fitted(
            tr("conflict.preview", Math.min(v[0], prompt.page * PlacementPrompt.MAX_ROWS + selected + 1), v[0]),
            x + 8,
            base - 38,
            242,
            GREY);
        key(x + 7, base - 24, 38, 17, tr("conflict.cancel"));
        if (key(x + 47, base - 24, 48, 17, tr("conflict.locate"))) note(tr("conflict.locateTip"));
        if (key(x + 97, base - 24, 58, 17, tr("conflict.jump"))) note(tr("conflict.jumpTip"));
        if (key(x + 157, base - 24, 94, 17, tr(prompt.armed ? "conflict.confirm" : "conflict.force"), allowed ? 3 : 2))
            note(tr(allowed ? "conflict.help" : "conflict.locked"));
        end();
    }

    @Override
    protected void mouseClicked(int x, int y, int key) {
        mouseX = x;
        mouseY = y;
        if (orders != null) {
            if (!orders.click(x, y, key)) mc.thePlayer.closeScreen();
            return;
        }
        if (key != 0 || prompt.order) return;
        int a = guiLeft, b = guiTop, bottom = b + ySize - 24;
        if (at(a + 238, b + 5, 14, 14) || at(a + 7, bottom, 38, 17)) {
            mc.thePlayer.closeScreen();
            return;
        }
        if (!prompt.loaded || prompt.view[2] <= 0) return;
        if (at(a + 144, b + 5, 14, 14)) {
            turnPage(-1);
            return;
        }
        if (at(a + 221, b + 5, 14, 14)) {
            turnPage(1);
            return;
        }
        if (page != prompt.page) return;
        for (int row = 0; row < prompt.view[2]; row++) if (at(a + 6, b + 41 + row * 20, 246, 20)) {
            selected = row;
            prompt.result = 0;
            pinned = false;
            ConflictGuide.show(prompt.view, selected, false);
            return;
        }
        if (at(a + 47, bottom, 48, 17)) {
            pinned = true;
            ConflictGuide.show(prompt.view, selected, true);
            mc.thePlayer.closeScreen();
            ConflictGuide.look();
            return;
        }
        if (at(a + 97, bottom, 58, 17) && System.nanoTime() >= requested) {
            requested = System.nanoTime() + 400000000L;
            pinned = true;
            ConflictGuide.show(prompt.view, selected, true);
            send(prompt.jumpId(selected));
            return;
        }
        if (prompt.view[0] > 0 && prompt.view[1] == 0 && at(a + 157, bottom, 94, 17))
            send(prompt.armed ? PlacementPrompt.APPLY : PlacementPrompt.ARM);
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int d = Integer.signum(Mouse.getEventDWheel());
        if (d == 0) return;
        if (orders != null) orders.scroll(-d);
        else turnPage(-d);
    }
}
