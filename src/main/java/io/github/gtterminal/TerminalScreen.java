package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class TerminalScreen extends TerminalWindow {

    private static final String[] LABELS = { "auto", "flip", "noHatches", "swap", "remove", "useME" };
    private static final String[] HELP = { "ui.autoHint", "hint.flip", "ui.noHatchesTip", "hint.exchange",
        "ui.quickTip", "hint.source" };
    private int x, y, sx, sy, sideHeight;
    private boolean plans;
    private boolean draggingCount;
    private int pendingCount;
    private final TerminalLayout.Drag repeatDrag = new TerminalLayout.Drag();

    boolean showingTiers() {
        return tiers.open;
    }

    private int limit() {
        return Option.MASTER.clamp(Integer.MAX_VALUE, menu.ultimate);
    }

    private void slide(int mx) {
        pendingCount = repeatDrag.move(mx - x - 49, 77, 1, limit());
    }

    private void drawCount() {
        int n = draggingCount ? pendingCount : value(Option.MASTER);
        int pos = TerminalLayout.offset(n, 77, 1, limit());
        left(tr("ui.size"), x + 9, y + 23, 38, 14, INK);
        sliderBar(x + 49, y + 23, 77, pos, draggingCount);
        key(x + 140, y + 23, 29, 14, Integer.toString(n), 2);
        if (at(x + 7, y + 23, 162, 14)) note(tr("ui.repeatHint"));
    }

    private final TierSelector tiers = new TierSelector(this);
    private TemplateView view;
    private net.minecraft.client.gui.GuiTextField templateSearch;

    net.minecraft.client.gui.GuiTextField newSearch(int x, int y) {
        templateSearch = new net.minecraft.client.gui.GuiTextField(fontRendererObj, x, y, 152, 9);
        templateSearch.setEnableBackgroundDrawing(false);
        templateSearch.setMaxStringLength(96);
        templateSearch.setTextColor(0xffffff);
        return templateSearch;
    }

    final TerminalShelf shelf = new TerminalShelf(this);

    boolean inPlans() {
        return plans;
    }

    void openIndex() {
        tiers.close();
        plans = true;
        if (view == null) view = new TemplateView(this);
        view.index();
    }

    TerminalScreen(TerminalMenu menu) {
        super(menu);
        xSize = 176;
        ySize = 166;
    }

    static String value(Option o, int n) {
        if (n == 0)
            return tr(o == Option.COIL ? "auto" : o.ordinal() >= Option.MOTOR.ordinal() ? "ui.follow" : "inherit");
        return o == Option.COIL ? n + " " + tr("tier." + n) : Integer.toString(n);
    }

    private void layout() {
        x = TerminalLayout.homeX(width, tiers.open);
        y = Math.max(25, (height - 166) / 2 + 3);
        if (plans) {
            x = 6;
            y = 30;
            return;
        }
        sx = TerminalLayout.paletteX(width, tiers.open);
        sideHeight = Math.min(210, height - 29);
        sy = TerminalLayout.paletteY(height, sideHeight);
        tiers.place(sx, sy, sideHeight);
    }

    @Override
    public void initGui() {
        super.initGui();
        draggingCount = false;
        tiers.resized();
        if (view != null) view.resized();
        layout();
        shelf.resized(fontRendererObj);
    }

    @Override
    boolean coversPanels() {
        return plans || tiers.open || shelf.available();
    }

    private boolean state(int i) {
        switch (i) {
            case 0:
                return menu.automatic || value(Option.MODE) == 1;
            case 1:
                return menu.mirror == 1;
            case 2:
                return value(Option.HATCH) == 0;
            case 3:
                return value(Option.MODE) == 3 || value(Option.MODE) == 2;
            case 4:
                return value(Option.MODE) == 4;
            default:
                return value(Option.SOURCE) == 1;
        }
    }

    private void change(int i) {
        switch (i) {
            case 0:
                send(TerminalMenu.AUTO);
                break;
            case 1:
                send(TerminalMenu.MIRROR);
                break;
            case 2:
                send(Option.HATCH.ordinal() * 5 + 2);
                break;
            case 3:
                if (state(3)) send(TerminalMenu.MODE);
                else mode(3);
                break;
            case 4:
                mode(4);
                break;
            case 5:
                send(Option.SOURCE.ordinal() * 5 + 2);
                break;
        }
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        shelf.tick();
        if (plans && templateSearch != null) templateSearch.updateCursorCounter();
    }

    @Override
    public void onGuiClosed() {
        if (view != null) view.close();
        super.onGuiClosed();
    }

    private void tab(int i) {
        boolean active = plans == (i == 1);
        int dx = TerminalLayout.tabX(x, i), dy = y - TerminalLayout.tabHeight(active);
        ProjectorSkin.tab(dx, dy, active);
        tablet(dx, dy, active);
        if (at(dx, dy, TerminalLayout.TAB_WIDTH, y - dy)) note(tr(i == 1 ? "ui.plans" : "ui.defaults"));
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float t, int mx, int my) {
        begin(mx, my);
        layout();
        tab(plans ? 0 : 1);
        if (plans) {
            if (view == null) view = new TemplateView(this);
            view.draw();
        } else {
            card(x, y, 176, 166);
            tab(0);
            left(tr("ui.defaults"), x + 7, y + 4, 162, 18, INK);
            drawCount();
            inset(x + 7, y + 41, 162, 100);
            for (int i = 0; i < 6; i++) {
                int r = TerminalLayout.homeRow(y, i);
                if (at(x + 8, r - 2, 160, 15)) {
                    fill(x + 8, r - 2, 160, 15, 0xcecece);
                    note(tr(HELP[i]));
                    if (i == 1) note(tr("mirror." + menu.mirror));
                    if (i == 5) {
                        note(tr(menu.linked ? "ui.network" : "ui.noNetwork"));
                        note(tr("ui.linkTip"));
                    }
                }
                left(tr("ui." + LABELS[i]), x + 11, r - 1, 127, 14, INK);
                toggle(x + 142, r + 1, state(i));
            }
            key(x + 7, y + 145, 162, 14, tr("ui.pick"));
            if (tiers.open) {
                outline(x + 6, y + 144, 164, 16, 0xe6ac2a);
                if (width < TerminalLayout.SIDE) {
                    tip.clear();
                    drawRect(0, 0, width, height, 0x87000000);
                }
                tiers.draw();
            }
        }
        shelf.draw();
        end();
    }

    @Override
    protected void mouseClicked(int mx, int my, int button) {
        mouseX = mx;
        mouseY = my;
        layout();
        if (shelf.click(mx, my, button)) {
            if (view != null && shelf.focused()) view.blurSearch();
            return;
        }
        if (tiers.click(mx, my, button)) return;
        if (tiers.open && width < TerminalLayout.SIDE) {
            tiers.close();
            return;
        }
        if (plans) {
            if (view != null && !view.click(mx, my, button)) {
                view.close();
                view = null;
                plans = false;
            }
            return;
        }
        for (int i = 0; i < 2; i++) {
            int h = TerminalLayout.tabHeight(i == 0);
            if (at(TerminalLayout.tabX(x, i), y - h, TerminalLayout.TAB_WIDTH, h)) {
                plans = i == 1;
                tiers.close();
                return;
            }
        }
        if (at(x + 7, y + 23, 162, 14)) {
            if (button == 0 && at(x + 46, y + 23, 92, 14)) {
                draggingCount = true;
                pendingCount = repeatDrag.begin(mx - x - 49, 10, 77, value(Option.MASTER), 1, limit());
            } else tiers.repeat();
            return;
        }
        if (at(x + 7, y + 145, 162, 14)) {
            if (tiers.open) tiers.close();
            else tiers.open = true;
            return;
        }
        for (int i = 0; i < 6; i++) if (at(x + 8, y + 44 + i * 16, 160, 15)) {
            if (i == 0 && value(Option.MODE) == 1) mode(1);
            else if (i == 5 && menu.linked && isShiftKeyDown()) send(TerminalMenu.UNLINK);
            else change(i);
            return;
        }
    }

    @Override
    public void handleKeyboardInput() {
        // IME commits can arrive as character-only events without a physical key.
        if (plans && view != null
            && view.searchFocused()
            && Keyboard.getEventKey() == 0
            && Keyboard.getEventCharacter() >= 0x3000) {
            view.type(Keyboard.getEventCharacter(), 0);
            return;
        }
        super.handleKeyboardInput();
    }

    @Override
    protected void keyTyped(char c, int keyCode) {
        if (plans && view != null && !shelf.focused()) {
            if (keyCode == Keyboard.KEY_F && isCtrlKeyDown() && view.find()) return;
            if (view.searchFocused() && view.type(c, keyCode)) return;
        }
        if (shelf.type(c, keyCode)) return;
        if (plans && view != null && view.type(c, keyCode)) return;
        if (tiers.type(c, keyCode)) return;
        if (keyCode == Keyboard.KEY_ESCAPE && tiers.back()) return;
        if (keyCode == Keyboard.KEY_ESCAPE && plans) {
            if (view != null) {
                view.close();
                view = null;
            }
            tiers.open = plans = false;
            return;
        }
        super.keyTyped(c, keyCode);
    }

    @Override
    protected void mouseMovedOrUp(int mx, int my, int button) {
        if (button == 0 && draggingCount) {
            slide(mx);
            draggingCount = false;
            choose(Option.MASTER, pendingCount);
            return;
        }
        if (view != null) view.release(mx, my, button);
        tiers.release(mx, my, button);
    }

    @Override
    protected void mouseClickMove(int mx, int my, int button, long held) {
        if (draggingCount) {
            slide(mx);
            return;
        }
        if (plans && view != null) {
            view.move(mx, my);
            return;
        }
        if (button == 0) tiers.drag(mx, my);
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int d = Integer.signum(Mouse.getEventDWheel());
        if (d == 0) return;
        mouseX = Mouse.getEventX() * width / mc.displayWidth;
        mouseY = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        if (draggingCount || shelf.scroll(d)) return;
        if (plans && view != null) {
            view.scroll(d);
            return;
        }
        if (!tiers.open && at(x + 7, y + 23, 162, 14)) step(Option.MASTER, d);
        else tiers.scroll(mouseX, mouseY, d);
    }
}
