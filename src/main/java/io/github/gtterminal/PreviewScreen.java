package io.github.gtterminal;

import java.util.Arrays;

import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Interactive scene and two-stage review. No client-generated cell list is trusted. */
@SideOnly(Side.CLIENT)
final class PreviewScreen extends TerminalWindow {

    private PreviewData data;
    private int layer = -1, filter = -1, grid, page, px, py, panel, rows, cols, perPage, right, bottom, dragX, dragY;
    private float yaw = 135, pitch = 25, zoom = 1;
    private boolean confirm, drag, submitted, collapsed, missing, tips;
    private final TierSelector tiers = new TierSelector(this);
    private final java.util.BitSet focus = new java.util.BitSet();
    private boolean light, map, sorting, panning, moved, jumping;
    private int sort = 0, anchorX, anchorY, sortX, sortY;
    private float offsetX, offsetY;
    private ChoicePanel options;
    private OrderPanel orders;
    private PreviewBookmarks saving;

    private void bookmark(int only) {
        if (saving != null || !ready()) return;
        resetStock();
        saving = new PreviewBookmarks(this, data, only, linkedStock());
        if (saving.done()) saving = null;
    }

    private boolean showVariants, noVariants;

    private boolean adjacent() {
        return confirm && options != null && width >= TerminalLayout.DIALOG;
    }

    boolean stockPending() {
        return confirm && linkedStock() && data != null && data.groups.size() > 1 && (first < 0 || awaiting);
    }

    // In the blueprint editor the first selectable material opens immediately.
    // Ask only a few groups per frame, never enumerate the whole hatch registry for a fixed block.
    private int suggestAt = 1;

    private void suggest() {
        if (!showVariants || !confirm || !ready() || options != null || orders != null || tiers.open) return;
        long stop = System.nanoTime() + 1400000L;
        while (suggestAt < data.groups.size()) {
            PreviewData.Group g = data.groups.get(suggestAt++);
            PreviewMesh.Cell c = data.mesh.cell(g.x, g.y, g.z);
            if (c != null && c.group == g.id && c.element != null) {
                ChoicePanel panel = new ChoicePanel(this, data, c, trigger(), true);
                if (panel.editable()) {
                    showVariants = false;
                    options = panel;
                    data.mesh.inspect(c);
                    return;
                }
            }
            if (System.nanoTime() >= stop) return;
        }
        showVariants = false;
        noVariants = true;
    }

    int dialogTop() {
        return dialogY;
    }

    void tierList() {
        tiers.close();
        tiers.open = true;
    }

    private void options(PreviewMesh.Cell c) {
        if (c == null || data == null || c.group < 0 || c.group >= data.groups.size()) return;
        sorting = false;
        data.mesh.inspect(c);
        options = new ChoicePanel(this, data, c, trigger(), confirm);
    }

    private void recenter() {
        yaw = 135;
        pitch = 25;
        zoom = 1;
        offsetX = offsetY = 0;
        layer = filter = -1;
        grid = 0;
        focus.clear();
        map = false;
    }

    private int stage() {
        return (collapsed ? guiLeft + xSize - 5 : px - 3) - guiLeft - 5;
    }

    private void pan(float dx, float dy) {
        float xLimit = stage() * .5f * Math.max(1, zoom);
        float yLimit = (bottom - py) * .5f * Math.max(1, zoom);
        offsetX = Math.min(xLimit, Math.max(-xLimit, offsetX + dx));
        offsetY = Math.min(yLimit, Math.max(-yLimit, offsetY + dy));
    }

    private void moveKeys() {
        if (confirm || options != null || tiers.open || !ready() || !at(guiLeft + 5, py, stage(), bottom - py)) return;
        float k = isCtrlKeyDown() ? 12 : 4;
        if (Keyboard.isKeyDown(Keyboard.KEY_A)) pan(k, 0);
        if (Keyboard.isKeyDown(Keyboard.KEY_D)) pan(-k, 0);
        if (Keyboard.isKeyDown(Keyboard.KEY_W)) pan(0, k);
        if (Keyboard.isKeyDown(Keyboard.KEY_S)) pan(0, -k);
        if (Keyboard.isKeyDown(Keyboard.KEY_SPACE)) pan(0, k);
        if (Keyboard.isKeyDown(Keyboard.KEY_LSHIFT)) pan(0, -k);
    }

    private void jump(int mx, int my) {
        offsetX = offsetY = 0;
        pan(
            (.5f - (mx - guiLeft - 10) / 82f) * zoom * stage(),
            (.5f - (my - bottom + 69) / 60f) * zoom * (bottom - py));
    }

    private void thumbnail() {
        int x = guiLeft + 10, y = bottom - 69;
        inset(x - 2, y - 2, 86, 64);
        data.mesh.thumbnail(x, y, 82, 60, yaw, pitch, layer);
        int h = Math.max(2, (int) (30 / zoom)), b = Math.max(2, (int) (41 / zoom));
        int cx = (int) (x + 41 - 82 * offsetX / (zoom * stage())),
            cy = (int) (y + 30 - 60 * offsetY / (zoom * (bottom - py)));
        outline(
            Math.max(x, Math.min(x + 82 - 2 * b, cx - b)),
            Math.max(y, Math.min(y + 60 - 2 * h, cy - h)),
            2 * b,
            2 * h,
            0xffc83c);
    }

    private boolean active(int group) {
        return focus.get(group);
    }

    private void single(int id) {
        boolean clear = focus.cardinality() == 1 && focus.get(id);
        focus.clear();
        if (!clear) focus.set(id);
    }

    private void material(PreviewData.Group group, int button) {
        if (button == 2) {
            focus.flip(group.id);
            return;
        }
        if (isShiftKeyDown()) {
            if (button == 0) single(group.id);
            else edit(group);
            return;
        }
        if (!NeiPanels.recipe(group.stack, button == 1)) edit(group);
    }

    private void sorting() {
        sortX = Math.max(0, dialogX - 164);
        sortY = Math.max(3, Math.min(height - 79, dialogY + 5));
        int x = sortX, y = sortY;
        card(x, y, 166, 77);
        left(ui("sort"), x + 6, y + 5, 154, 15, INK);
        funnel(x + 147, y + 6);
        for (int i = 0; i < 3; i++) {
            int r = y + 24 + i * 16;
            key(x + 7, r, 152, 14, null, sort == i ? 1 : 0);
            outline(x + 11, r + 3, 7, 7, 0x444444);
            fill(x + 12, r + 4, 5, 5, sort == i ? 0xffffff : 0x929292);
            left(ui("sort" + i), x + 21, r, 136, 14, sort == i ? 0xffffff : INK);
        }
    }

    private void funnel(int x, int y) {
        ProjectorSkin.icon(ProjectorSkin.FILTER, x, y, 14, INK);
    }

    private int[] snapshot;
    private int delay, flip;
    private int dialogX, dialogY, dialogH;
    private int query, first, until;
    private int[] counts;
    private boolean awaiting;
    private int[] shown = new int[0];
    private int shownCount;

    private static String tr(String name, Object... args) {
        return StatCollector.translateToLocalFormatted("gtterminal.preview." + name, args);
    }

    private static String ui(String name, Object... args) {
        return Panel.tr("ui." + name, args);
    }

    PreviewScreen(TerminalMenu menu) {
        super(menu);
        confirm = showVariants = menu.layout;
    }

    private boolean linkedStock() {
        return menu.linked && value(Option.SOURCE) == 1;
    }

    private String orderHelp() {
        if (mc.thePlayer.capabilities.isCreativeMode) return "creative";
        if (!menu.linked) return "bind";
        if (value(Option.SOURCE) != 1) return "source";
        if (value(Option.MODE) != 0) return "mode";
        if (menu.status() == 1 || delay > 0) return "waitPrep";
        if (menu.status() == 3) return "blocked";
        return "hint";
    }

    private void resetStock() {
        first = -1;
        counts = null;
        awaiting = false;
    }

    private void updateStock() {
        if (!ready() || !confirm || !linkedStock()) {
            resetStock();
            return;
        }
        // Read only bounded windows, never the ME item list. Refresh counts while the dialog is open.
        int start = 1 + page * rows / StockView.MAX * StockView.MAX;
        int length = Math.min(StockView.MAX, data.groups.size() - start);
        if (length <= 0) return;
        if (first != start || (!awaiting && mc.thePlayer.ticksExisted >= until)) {
            if (first != start) counts = null;
            int[] ids = new int[length];
            for (int i = 0; i < length; i++) {
                ItemStack s = data.groups.get(start + i).stack;
                if (s != null && s.getItemDamage() >= 0 && s.getItemDamage() < 32767 && !s.hasTagCompound())
                    ids[i] = net.minecraft.item.Item.getIdFromItem(s.getItem()) << 16 | s.getItemDamage();
            }
            first = start;
            query = StockView.ask(menu.windowId, ids);
            awaiting = true;
            until = mc.thePlayer.ticksExisted + 52;
        }
        if (awaiting) {
            int[] response = StockView.response(menu.windowId, query);
            if (response != null || mc.thePlayer.ticksExisted >= until) {
                counts = response == null ? new int[0] : response;
                awaiting = false;
                until = mc.thePlayer.ticksExisted + 40;
            }
        }
    }

    @Override
    public void initGui() {
        xSize = Math.max(14, width - 16);
        ySize = Math.max(14, height - 16);
        super.initGui();
        panel = Math.min(178, Math.max(152, xSize - 120));
        right = guiLeft + xSize - 7;
        bottom = guiTop + ySize - 8;
        px = right - panel;
        py = guiTop + 23;
        cols = (panel - 14) / 18;
        perPage = cols * Math.max(1, (bottom - py - 170) / 18);
        rows = Math.max(1, Math.min(8, (height - 109) / 24));
        dialogH = rows * 24 + 89;
        dialogX = TerminalLayout.dialogX(width, adjacent());
        dialogY = (height - dialogH) / 2;
        drag = jumping = panning = moved = false;
        tiers.resized();
        tiers.place(
            width >= 388 ? px - 184 : (width - 182) / 2,
            (height - Math.min(height - 8, 218)) / 2,
            Math.min(height - 8, 218));
        grid = page = 0;
        if (data == null) scan();
    }

    private ItemStack trigger() {
        ItemStack copy = mc.thePlayer.getHeldItem()
            .copy();
        for (Option opt : Option.ALL) Settings.set(copy, opt, value(opt));
        Settings.setMirror(copy, menu.mirror);
        return Settings.trigger(copy, mc.thePlayer);
    }

    private void scan() {
        if (!menu.clientHostReady() || !menu.canInteractWith(mc.thePlayer)) return;
        if (data != null) TerminalPreview.release(data);
        options = null;
        focus.clear();
        suggestAt = 1;
        noVariants = false;
        data = new PreviewData(mc.theWorld, menu.x, menu.y, menu.z);
        snapshot = menu.values.clone();
        flip = menu.mirror;
        TerminalPreview.prepare(data, menu, trigger());
        filter = layer = -1;
        page = grid = 0;
        resetStock();
    }

    @Override
    public void updateScreen() {
        super.updateScreen();
        if (data == null || menu.layout && (menu.controller == null || menu.controller.isInvalid()
            || mc.theWorld.getTileEntity(menu.x, menu.y, menu.z) != menu.controller)) {
            if (data != null) {
                TerminalPreview.release(data);
                data = null;
                options = null;
            }
            scan();
            if (data == null) return;
        }
        if (!Arrays.equals(snapshot, menu.values) || menu.mirror != flip) {
            for (Option o : Option.ALL)
                if ((o.channel || o == Option.MASTER) && (snapshot == null || snapshot[o.ordinal()] != value(o)))
                    delay = 3;
            if (menu.mirror != flip) delay = 3;
            snapshot = menu.values.clone();
            flip = menu.mirror;
        }
        if (delay > 0 && --delay == 0) scan();
        if (saving != null) {
            if (!confirm || data != saving.snapshot
                || linkedStock() != saving.linked
                || !ready()
                || orders != null
                || options != null) {
                saving = null;
                flash(Panel.tr("mark.cancel"));
            } else if (saving.done()) saving = null;
            else return;
        }
        if (orders != null) {
            orders.update();
            return;
        }
        updateStock();
        suggest();
        moveKeys();
    }

    @Override
    public void onGuiClosed() {
        if (ready() && !data.truncated) TemplateLibrary.remember(data);
        if (data != null) TerminalPreview.release(data);
        data = null;
        super.onGuiClosed();
    }

    private boolean ready() {
        return data != null && data.count > 1 && !TerminalPreview.busy(data) && delay == 0;
    }

    private int gridPages() {
        return Math.max(1, (data.groups.size() + perPage - 1) / perPage);
    }

    private int buttonX(int i) {
        return guiLeft + xSize - 19 - 16 * i;
    }

    private void toolbar() {
        for (int i = 0; i < 6; i++) {
            int x = buttonX(i), y = guiTop + 5;
            String title;
            switch (i) {
                case 0:
                    title = Panel.tr("done");
                    key(x, y, 14, 14, "×");
                    break;
                case 1:
                    title = ui("panel");
                    key(x, y, 14, 14, null);
                    gear(x, y);
                    if (!collapsed) outline(x - 1, y - 1, 16, 16, 0xd18b16);
                    break;
                case 2:
                    title = ui("socket");
                    key(x, y, 14, 14, null, light ? 1 : 0);
                    lamp(x, y, light);
                    break;
                case 3:
                    title = ui("map");
                    key(x, y, 14, 14, null, map ? 1 : 0);
                    ProjectorSkin.buttonIcon(ProjectorSkin.MOVE, x, y, 14, 14, 10, map ? 0xfafafa : INK);
                    break;
                case 4:
                    title = ui("fit");
                    key(x, y, 14, 14, null);
                    fitModel(x, y);
                    break;
                default:
                    title = ui("help");
                    ProjectorSkin.help(x, y);
            }
            if (at(x, y, 14, 14)) {
                note(title);
                if (i == 3 && zoom <= 1) note(ui("mapHint"));
            }
        }
    }

    @Override
    protected void drawGuiContainerBackgroundLayer(float partial, int mx, int my) {
        begin(mx, my);
        card(guiLeft, guiTop, xSize, ySize);
        boolean done = ready();
        PreviewData.Group controller = data == null || data.groups.isEmpty() ? null : data.groups.get(0);
        if (controller != null) icon(controller.stack, guiLeft + 4, guiTop + 4);
        left(
            tr("title") + Panel.tr("ui.join") + (controller == null ? "" : controller.name),
            guiLeft + 24,
            guiTop + 5,
            xSize - 128,
            14,
            INK);
        int left = guiLeft + 5, stage = (collapsed ? guiLeft + xSize - 5 : px - 3) - left;
        if (done) {
            if (options == null) data.mesh.inspect(null);
            data.mesh.focus(focus, light);
            data.mesh.panX = offsetX;
            data.mesh.panY = offsetY;
            boolean compact = data.count < 125;
            data.mesh.drawStage(left, py, stage, bottom - py, yaw, pitch, compact ? zoom * .9f : zoom, layer, -1);
            if (map && zoom > 1) thumbnail();
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            if (data.truncated) label(tr("limit"), left, bottom - 16, stage, 15, RED);
            else if (!focus.isEmpty() && !map) label(
                data.groups.get(focus.nextSetBit(0)).name
                    + (focus.cardinality() > 1 ? " +" + (focus.cardinality() - 1) : ""),
                left,
                bottom - 16,
                stage,
                15,
                Panel.BLUE);
        } else center(
            tr(data == null || TerminalPreview.busy(data) || delay > 0 ? "scanning" : "empty"),
            left,
            (py + bottom) / 2,
            stage,
            GREY);
        if (tips) label(tr("drag"), left, py, stage, 15, GREY);
        toolbar();
        if (!collapsed) sidePanel(done);
        if (confirm && done) {
            tip.clear();
            drawRect(0, 0, width, height, 0x99000000);
            drawConfiguration();
        }
        if (options != null && done) {
            if (!adjacent() || options.inside(mx, my)) tip.clear();
            if (confirm && !adjacent()) drawRect(0, 0, width, height, 0x79000000);
            options.draw();
        }
        if (sorting && confirm) {
            tip.clear();
            sorting();
        }
        if (tiers.open) {
            if (width < 368 || confirm) {
                tip.clear();
                drawRect(0, 0, width, height, 0x79000000);
            }
            tiers.draw();
        }
        if (orders != null) {
            tip.clear();
            drawRect(0, 0, width, height, 0x98000000);
            orders.draw();
        }
        end();
    }

    private boolean setting(int i) {
        switch (i) {
            case 0:
                return menu.mirror == 1;
            case 1:
                return value(Option.MODE) == 2 || value(Option.MODE) == 3;
            case 2:
                return value(Option.MODE) == 4;
            default:
                return value(Option.SOURCE) == 1;
        }
    }

    private void sidePanel(boolean done) {
        card(px, py, panel, bottom - py);
        left(ui("panel"), px + 5, py + 5, panel - 27, 14, INK);
        key(right - 19, py + 5, 14, 14, "×");
        if (done) {
            String size = ui("model", data.sx, data.sy, data.sz, data.count);
            if (measure(size) > panel - 14) size = ui("smallSize", data.sx, data.sy, data.sz, data.count);
            if (measure(size) > panel - 14) size = data.sx + "x" + data.sy + "x" + data.sz + "   " + data.count;
            label(size, px + 3, py + 19, panel - 6, 16, data.obstructed > 0 ? RED : INK);
            if (data.clearance > 0 && at(px + 3, py + 20, panel - 6, 14)) note(clearanceText());
        }
        inset(px + 5, py + 36, panel - 10, 20);
        fieldText(tr("layer"), px + 5, py + 36, panel - 101, 20, INK);
        arrow(right - 96, py + 39, -1);
        arrow(right - 22, py + 39, 1);
        key(right - 80, py + 39, 56, 14, layer < 0 ? tr("all") : tr("floor", layer + 1), 2);
        int y = bottom - 93;
        inset(px + 5, py + 60, panel - 10, y - py - 64);
        fieldText(ui("allParts"), px + 5, py + 60, done && gridPages() > 1 ? panel - 71 : panel - 10, 15, INK);
        if (done) {
            if (gridPages() > 1) {
                arrow(right - 66, py + 60, -1);
                center((grid + 1) + "/" + gridPages(), right - 51, py + 63, 28, INK);
                arrow(right - 22, py + 60, 1);
            }
            for (int i = 0; i < perPage; i++) {
                int idx = grid * perPage + i;
                if (idx >= data.groups.size()) break;
                PreviewData.Group g = data.groups.get(idx);
                int sx = px + 7 + i % cols * 18, sy = py + 75 + i / cols * 18;
                slot(g.display(), sx, sy, g.total, active(g.id));
                if (at(sx, sy, 18, 18)) {
                    describe(g);
                    note(ui("materialHelp"));
                }
            }
        }
        inset(px + 5, y, panel - 10, 68);
        String[] names = { "flip", "swap", "remove", "useME" };
        for (int i = 0; i < 4; i++) {
            int r = y + 5 + 16 * i;
            if (at(px + 6, r - 3, panel - 12, 16)) {
                fill(px + 6, r - 3, panel - 12, 16, 0xd3d3d3);
                note(
                    i == 0 ? Panel.tr("mirror." + menu.mirror)
                        : i == 1 ? Panel.tr("hint.exchange")
                            : i == 2 ? ui("quickTip") : ui(menu.linked ? "network" : "noNetwork"));
                if (i == 3) note(Panel.tr("hint.source"));
            }
            fieldText(ui(names[i]), px + 5, r - 3, panel - 38, 16, INK);
            toggle(right - 32, r, setting(i));
        }
        grip(right - 1, bottom - 1);
        int half = (panel - 12) / 2;
        key(px + 5, bottom - 20, half, 14, tr("project"));
        if (key(px + 7 + half, bottom - 20, half, 14, tr("configure"), done ? 1 : 2))
            note(done ? ui(menu.planned ? "planReady" : "storeTip") : ui("notReady"));
    }

    private void describe(PreviewData.Group g) {
        note(g.dedicated ? tr("dedicated", g.title()) : g.title());
        note(ui("materialCount", g.total, g.needed));
        if (g.flexible > 0) note(tr("flexible", g.flexible));
        if (g.installed > 0) note(tr("fitted", g.installed));
    }

    private int flag(int i) {
        return counts != null && first >= 0 && i >= first && i - first < counts.length ? counts[i - first] : -1;
    }

    private int remote(int i) {
        int v = flag(i);
        return v < 0 ? -1 : v & ~StockView.CRAFT;
    }

    private boolean craftable(int i) {
        return flag(i) >= 0 && (flag(i) & StockView.CRAFT) != 0;
    }

    private int available(int i) {
        int n = data.groups.get(i).owned;
        int r = remote(i);
        return !linkedStock() ? n : n < 0 || r < 0 ? -1 : n + r;
    }

    private int pages() {
        return Math.max(1, (shownCount + rows - 1) / rows);
    }

    private void updateList() {
        if (shown.length < data.groups.size()) shown = new int[data.groups.size()];
        shownCount = 0;
        // Stable partition, no allocations in the render loop. Never sort across unknown pages.
        boolean ordered = sort != 2 && data.groups.size() <= StockView.MAX + 1;
        for (int pass = 0; pass < (ordered ? 2 : 1); pass++) for (int i = 1; i < data.groups.size(); i++) {
            PreviewData.Group g = data.groups.get(i);
            if (missing && (g.needed <= 0 || available(i) >= g.needed)) continue;
            if (ordered && ((sort == 0 ? available(i) > 0 : craftable(i)) != (pass == 0))) continue;
            shown[shownCount++] = i;
        }
        page = Math.min(page, pages() - 1);
    }

    private void drawConfiguration() {
        updateList();
        dialogX = TerminalLayout.dialogX(width, adjacent());
        int x = dialogX, y = dialogY, end = y + dialogH;
        card(x, y, 178, dialogH);
        PreviewData.Group machine = data.groups.get(0);
        icon(machine.stack, x + 5, y + 4);
        String reason = orderHelp();
        fitted(ui(menu.layout ? "optionalTitle" : "buildTitle"), x + 22, y + 8, 75, INK);
        if (at(x + 5, y + 4, 93, 16)) note(machine.name);
        if (key(x + 100, y + 5, 57, 14, Panel.tr("order.open"), "hint".equals(reason) ? 0 : 2))
            note(Panel.tr("order." + reason));
        key(x + 159, y + 5, 14, 14, "×");
        inset(x + 5, y + 23, 168, dialogH - 72);
        fieldText(ui("parts"), x + 5, y + 23, 48, 15, INK);
        if (menu.status() > 0) {
            int state = menu.status();
            label(ui("prep" + state), x + 53, y + 23, 59, 15, state == 2 ? GREEN : state == 3 ? RED : GREY);
            if (at(x + 53, y + 24, 58, 13)) note(ui("prepHint"));
        }
        if (pages() > 1) {
            arrow(x + 113, y + 23, -1);
            arrow(x + 156, y + 23, 1);
            center((page + 1) + "/" + pages(), x + 127, y + 26, 29, INK);
        }
        if (key(x - 23, y + 6, 23, 23, null, missing ? 1 : 0)) {
            note(ui("sort"));
            note(ui("missingTip"));
        }
        ProjectorSkin.buttonIcon(ProjectorSkin.FILTER, x - 23, y + 6, 23, 23, 14, INK);
        if (key(x - 23, y + 31, 23, 23, saving != null ? "…" : "☆", saving != null ? 2 : 0)) {
            note(Panel.tr("mark.all"));
            note(Panel.tr("mark.allTip"));
        }
        if (shownCount == 0) center(ui("sufficient"), x + 6, y + 53, 166, GREEN);
        for (int i = 0; i < rows && i + page * rows < shownCount; i++) {
            int idx = shown[i + page * rows], r = y + 38 + 24 * i;
            PreviewData.Group g = data.groups.get(idx);
            boolean hot = at(x + 6, r, 166, 24);
            fill(x + 6, r, 166, 23, hot ? 0xd3d3d3 : 0xc4c4c4);
            int total = available(idx), remote = remote(idx);
            boolean present = g.needed == 0 || total >= g.needed;
            slot(g.display(), x + 9, r + 2, 1, active(g.id));
            left(g.dedicated ? tr("dedicated", g.title()) : g.title(), x + 30, r + 1, 74, 11, INK);
            String count = g.needed == 0 ? "✓" : "×" + g.needed;
            fitted(count, x + 104, r + 2, 37, INK);
            String inventory = g.needed == 0 ? ui("installed")
                : g.owned < 0 ? "?"
                    : !linkedStock() ? ui("backpack", g.owned)
                        : counts == null ? tr("checking")
                            : counts.length == 0 ? tr("unreachable")
                                : ui(
                                    "mestock",
                                    g.owned,
                                    remote < 0 ? "?" : remote >= StockView.CAP ? "1M+" : String.valueOf(remote));
            boolean flexible = !present && g.vacant > 0 && total >= Math.max(0, g.needed - g.vacant);
            if (craftable(idx)) inventory += " +";
            left(inventory, x + 30, r + 11, 106, 11, present ? GREEN : flexible ? Panel.GOLD : total >= 0 ? RED : GREY);
            arrow(x + 156, r + 4, 1);
            if (!present && key(x + 140, r + 4, 14, 14, "☆")) note(Panel.tr("mark.one"));
            else if (hot) {
                describe(g);
                note(inventory);
                if (craftable(idx)) note(ui("craftable"));
                if (g.vacant > 0) note(ui("slotCount", g.vacant));
                note(ui("positionHint"));
            }
        }
        if (data.clearance > 0) {
            int visible = Math.max(0, Math.min(rows, shownCount - page * rows));
            if (visible < rows) fitted(clearanceText(), x + 8, end - 64, 162, data.obstructed > 0 ? RED : GREY);
            if (at(x + 5, y + 23, 106, 14)) note(clearanceText());
        }
        inset(x + 5, end - 46, 168, 20);
        fieldText(ui("ports"), x + 5, end - 46, 58, 20, INK);
        toggle(x + 63, end - 41, value(Option.HATCH) > 0);
        if (at(x + 5, end - 46, 83, 20)) note(Panel.tr("hint.gt_hatch"));
        if (key(
            x + 90,
            end - 43,
            80,
            14,
            ui(noVariants ? "noVariants" : "variants"),
            options != null ? 1 : noVariants ? 2 : 0)) note(ui("openVariants"));
        grip(x + 176, end - 2);
        int m = value(Option.MODE);
        key(x + 5, end - 20, 48, 14, tr("back"));
        if (key(x + 125, end - 20, 48, 14, m == 0 ? tr("build") : Panel.tr("action." + m), m >= 2 ? 3 : 1))
            note(m >= 2 ? ui("safe") : ui("storeTip"));
        if (key(x + 56, end - 20, 66, 14, ui("pick"))) note(ui("configHint"));
    }

    private String clearanceText() {
        return data.obstructed > 0 ? ui("checkSpace", data.clearance, data.obstructed)
            : ui("keepClear", data.clearance);
    }

    private void edit(PreviewData.Group g) {
        PreviewMesh.Cell c = data.mesh.cell(g.x, g.y, g.z);
        if (c != null && c.group == g.id) options(c);
        else tierList();
    }

    private void floor(int dir) {
        int n = data.sy + 1;
        layer = (layer + 1 + dir + n) % n - 1;
    }

    @Override
    protected void mouseClicked(int mx, int my, int button) {
        mouseX = mx;
        mouseY = my;
        if (submitted || data == null) return;
        if (orders != null) {
            if (!orders.click(mx, my, button)) {
                orders = null;
                resetStock();
            }
            return;
        }
        if (sorting) {
            if (at(sortX + 7, sortY + 24, 152, 48)) {
                sort = (my - sortY - 24) / 16;
                page = 0;
            }
            sorting = false;
            return;
        }
        showVariants = false;
        if (options != null) {
            if (!adjacent() || options.inside(mx, my) || !at(dialogX - 23, dialogY, 201, dialogH)) {
                if (!options.click(mx, my, button)) {
                    options = null;
                    until = 0;
                    awaiting = false;
                }
                return;
            }
            // Act on the row/button as drawn. Do not consume an extra click just
            // to dismiss its adjacent variant panel.
            if (at(dialogX + 90, dialogY + dialogH - 43, 80, 14)) {
                options = null;
                return;
            }
            options = null;
        }
        if (tiers.click(mx, my, button)) return;
        if (tiers.open) {
            tiers.close();
            return;
        }
        if (confirm) {
            if (!ready()) return;
            int x = dialogX, y = dialogY, end = y + dialogH;
            if (at(x + 100, y + 5, 57, 14)) {
                if ("hint".equals(orderHelp())) orders = new OrderPanel(this);
                return;
            }
            if (at(x + 159, y + 5, 14, 14) || at(x + 5, end - 20, 48, 14)) {
                confirm = false;
                return;
            }
            if (at(x + 5, end - 46, 83, 20)) {
                send(Option.HATCH.ordinal() * 5 + 2);
                return;
            }
            if (at(x + 90, end - 43, 80, 14)) {
                if (noVariants) return;
                suggestAt = 1;
                showVariants = true;
                return;
            }
            if (at(x + 125, end - 20, 48, 14)) {
                submitted = true;
                send(TerminalMenu.BUILD);
                return;
            }
            if (at(x + 56, end - 20, 66, 14)) {
                if (button == 1) send(TerminalMenu.DEFAULTS);
                else if (isShiftKeyDown()) send(Option.HATCH.ordinal() * 5 + 2);
                else tierList();
                return;
            }
            if (at(x - 23, y + 31, 23, 23)) {
                if (button == 0) bookmark(-1);
                return;
            }
            if (at(x - 23, y + 6, 23, 23)) {
                if (button == 1) {
                    missing = !missing;
                    page = 0;
                } else sorting = true;
                return;
            }
            if (pages() > 1 && at(x + 113, y + 23, 14, 14)) {
                page = (page + pages() - 1) % pages();
                return;
            }
            if (pages() > 1 && at(x + 156, y + 23, 14, 14)) {
                page = (page + 1) % pages();
                return;
            }
            if (at(x + 6, y + 38, 166, rows * 24)) {
                int i = page * rows + (my - y - 38) / 24;
                if (i < shownCount) {
                    int id = shown[i];
                    if (button == 0 && mx >= x + 140
                        && mx < x + 154
                        && (my - y - 38) % 24 >= 4
                        && (my - y - 38) % 24 < 18
                        && data.groups.get(id).needed > 0
                        && available(id) < data.groups.get(id).needed) {
                        bookmark(id);
                        return;
                    }
                    if (button == 2) {
                        focus.flip(id);
                        confirm = false;
                    } else if (button == 1) NeiPanels.recipe(data.groups.get(id).stack, true);
                    else edit(data.groups.get(id));
                }
            }
            return;
        }
        for (int i = 0; i < 6; i++) if (at(buttonX(i), guiTop + 5, 14, 14)) {
            switch (i) {
                case 0:
                    mc.thePlayer.closeScreen();
                    break;
                case 1:
                    collapsed = !collapsed;
                    tiers.open = false;
                    break;
                case 2:
                    light = !light;
                    break;
                case 3:
                    if (zoom > 1) map = !map;
                    break;
                case 4:
                    recenter();
                    break;
                default:
                    tips = !tips;
                    break;
            }
            return;
        }
        if (collapsed || mx < px) {
            if (map && zoom > 1 && at(guiLeft + 10, bottom - 69, 82, 60)) {
                jumping = true;
                jump(mx, my);
                return;
            }
            if (at(guiLeft + 4, py, xSize - 8, bottom - py)) {
                if (button == 2 && ready()) {
                    PreviewMesh.Cell c = data.mesh.pick(mx + .5, my + .5);
                    if (c != null) focus.flip(c.group);
                    else focus.clear();
                    return;
                }
                drag = true;
                panning = button == 1;
                moved = false;
                anchorX = dragX = mx;
                anchorY = dragY = my;
            }
            return;
        }
        if (at(right - 19, py + 5, 14, 14)) {
            collapsed = true;
            return;
        }
        int y = bottom - 93;
        for (int i = 0; i < 4; i++) if (at(px + 6, y + 2 + 16 * i, panel - 12, 16)) {
            if (i == 0) send(isShiftKeyDown() ? TerminalMenu.KEEP_FACING : TerminalMenu.MIRROR);
            if (i == 1) {
                if (setting(1)) send(TerminalMenu.MODE);
                else mode(3);
            }
            if (i == 2) mode(4);
            if (i == 3) send(Option.SOURCE.ordinal() * 5 + 2);
            return;
        }
        if (!ready()) return;
        int half = (panel - 12) / 2;
        if (at(px + 5, bottom - 20, half, 14)) {
            ItemStack item = trigger();
            Settings.forController(item, BuildManager.resolve(menu.controller, menu.side));
            mc.thePlayer.closeScreen();
            TerminalPreview.show(item, mc.thePlayer, mc.theWorld, menu.x, menu.y, menu.z, menu.side);
            return;
        }
        if (at(px + 7 + half, bottom - 20, half, 14)) {
            confirm = true;
            missing = false;
            page = 0;
            tiers.open = false;
            return;
        }
        if (at(right - 96, py + 39, 14, 14)) floor(-1);
        else if (at(right - 22, py + 39, 14, 14)) floor(1);
        else if (at(right - 80, py + 39, 56, 14)) layer = -1;
        else if (at(right - 66, py + 60, 14, 14)) grid = (grid + gridPages() - 1) % gridPages();
        else if (at(right - 22, py + 60, 14, 14)) grid = (grid + 1) % gridPages();
        else if (at(px + 7, py + 75, cols * 18, perPage / cols * 18)) {
            int id = grid * perPage + (my - py - 75) / 18 * cols + (mx - px - 7) / 18;
            if (id < data.groups.size()) {
                material(data.groups.get(id), button);
            }
        }
    }

    @Override
    protected void keyTyped(char c, int key) {
        if (orders != null) {
            if (key == Keyboard.KEY_ESCAPE) {
                orders = null;
                resetStock();
            }
            return;
        }
        if (options != null && options.type(c, key)) return;
        if (tiers.type(c, key)) return;
        if (key == Keyboard.KEY_ESCAPE) {
            if (sorting) {
                sorting = false;
                return;
            }
            if (options != null) {
                options = null;
                return;
            }
            if (tiers.back()) return;
            if (confirm) {
                confirm = false;
                return;
            }
        }
        super.keyTyped(c, key);
    }

    @Override
    protected void mouseClickMove(int mx, int my, int button, long held) {
        if (tiers.drag(mx, my)) return;
        if (jumping) {
            jump(mx, my);
            return;
        }
        if (!drag) return;
        if (!moved && Math.abs(mx - anchorX) + Math.abs(my - anchorY) < 3) return;
        moved = true;
        if (panning) pan(mx - dragX, my - dragY);
        else {
            yaw += (mx - dragX) * 1.2f;
            pitch = Math.max(-89, Math.min(89, pitch + (my - dragY) * 1.2f));
        }
        dragX = mx;
        dragY = my;
    }

    @Override
    protected void mouseMovedOrUp(int x, int y, int button) {
        if (tiers.release(x, y, button)) {
            drag = jumping = false;
            return;
        }
        if (drag && !moved && Math.abs(anchorX - x) + Math.abs(anchorY - y) < 3 && ready() && !confirm && !tiers.open) {
            PreviewMesh.Cell cell = data.mesh.pick(x + .5, y + .5);
            if (cell != null) options(cell);
            else focus.clear();
        }
        drag = jumping = false;
    }

    @Override
    public void handleMouseInput() {
        super.handleMouseInput();
        int d = Integer.signum(Mouse.getEventDWheel());
        if (d == 0) return;
        mouseX = Mouse.getEventX() * width / mc.displayWidth;
        mouseY = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        if (orders != null) {
            orders.scroll(-d);
            return;
        }
        if (options != null && (!adjacent() || options.inside(mouseX, mouseY))) {
            options.turn(-d);
            return;
        }
        if (tiers.scroll(mouseX, mouseY, d) || tiers.open || !ready()) return;
        if (confirm) page = Math.max(0, Math.min(pages() - 1, page - d));
        else if (!collapsed && mouseX >= px) {
            if (at(px + 5, py + 36, panel - 10, 20)) floor(-d);
            else grid = Math.max(0, Math.min(gridPages() - 1, grid - d));
        } else if (isShiftKeyDown()) floor(-d);
        else {
            float old = zoom;
            zoom = Math.max(.2f, Math.min(20f, zoom * (d > 0 ? 1.18f : 1 / 1.18f)));
            pan(
                (1 - zoom / old) * (mouseX - guiLeft - 5 - stage() * .5f - offsetX),
                (1 - zoom / old) * (mouseY - (py + bottom) * .5f - offsetY));
            if (zoom <= 1) map = false;
        }
    }
}
