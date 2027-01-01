package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;
import static io.github.gtterminal.TerminalWindow.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** All transforms are relative to the first controller. The server resolves every id again. */
@SideOnly(Side.CLIENT)
final class TemplateView {

    private final TerminalScreen w;
    private final List<TemplateLibrary.Entry> all, shown = new ArrayList<>();
    private TemplateLibrary.Entry selected;
    private final LayoutScene scene;
    private int index, notice, portValue;
    private boolean adding, refresh, launching, dragged, timedOut, filters, sliding, editing, countMode;
    private int pending;
    private final TemplateHistory history;
    private String number = "";
    private TemplatePicker choice;
    private long launchedAt;
    private int x, y, width, height, left, right, top, rows, row, filter, dragX, dragY;
    private boolean library = true, controls = true, typing, live, mirror, dragging, scrolling;
    private TerminalLayout bounds;
    private net.minecraft.client.gui.GuiTextField search;
    private int fieldX, fieldY;

    boolean searchFocused() {
        return library && typing && search.isFocused();
    }

    void blurSearch() {
        typing = false;
        search.setFocused(false);
    }

    private float yaw = 135, pitch = 25, zoom = 1;

    TemplateView(TerminalScreen screen) {
        w = screen;
        search = w.newSearch(0, 0);
        all = TemplateLibrary.list(tool());
        Minecraft mc = Minecraft.getMinecraft();
        java.io.File folder = new java.io.File(mc.mcDataDir, "config");
        history = new TemplateHistory(
            new java.io.File(folder, "gtterminal-templates-" + mc.thePlayer.getUniqueID() + ".txt"));
        filter();
        scene = new LayoutScene(all);
        portValue = w.value(Option.HATCH);
        if (scene.restore(tool())) {
            current(0);
            library = false;
        }
    }

    private ItemStack tool() {
        return Minecraft.getMinecraft().thePlayer.getHeldItem();
    }

    void resized() {
        sliding = dragging = scrolling = dragged = false;
        bounds = null;
        layout();
    }

    private void layout() {
        bounds = new TerminalLayout(w.width, w.height, library, controls, choice != null && ready());
        x = bounds.x;
        y = bounds.y;
        width = bounds.w;
        height = bounds.h;
        left = bounds.left;
        right = bounds.right;
        top = bounds.top;
        rows = bounds.rows;
        row = Math.min(row, bounds.maxRow(shown.size()));
    }

    private void filter() {
        shown.clear();
        row = 0;
        String find = TemplateSearch.normalize(search.getText());
        for (TemplateLibrary.Entry e : all) {
            if (filter == 1 && history.rank(e.historyKey) < 0 || filter == 2 && !history.favorite(e.historyKey))
                continue;
            if (!find.isEmpty() && !e.search.contains(find)) continue;
            shown.add(e);
        }
        if (filter == 1) shown.sort(java.util.Comparator.comparingInt(e -> history.rank(e.historyKey)));
    }

    private void recenter() {
        yaw = 135;
        pitch = 25;
        zoom = 1;
    }

    private void current(int slot) {
        closeChoice();
        editing = sliding = countMode = false;
        if (scene.nodes.isEmpty()) {
            selected = null;
            index = 0;
            mirror = false;
            return;
        }
        index = Math.floorMod(slot, scene.nodes.size());
        selected = scene.entry(index);
        mirror = node().facing.getFlip() == Flip.HORIZONTAL;
    }

    private Blueprint.Node node() {
        return scene.nodes.get(index);
    }

    private void closeChoice() {
        choice = null;
        if (scene.mesh != null) scene.mesh.inspect(null);
    }

    private void parameters() {
        closeChoice();
        if (live) refresh = true;
        scene.settingsChanged(node());
        notice = 0;
    }

    private void changed() {
        closeChoice();
        if (live) refresh = true;
        scene.rebuild();
        notice = 0;
    }

    private void select(TemplateLibrary.Entry e) {
        if (e == null) {
            if (!scene.nodes.isEmpty()) scene.nodes.remove(index);
            current(Math.max(0, index - 1));
            if (selected == null) {
                if (live) Hologram.clear();
                live = false;
                library = true;
                adding = false;
                Blueprint.send(w.menu.windowId, new int[0], false, false);
            }
        } else {
            NBTTagCompound p = e.plan < 0 ? null : Plans.entry(tool(), e.plan);
            boolean flip = p == null ? w.menu.mirror == 1 : p.getInteger("flip") == 1;
            Blueprint.Node next = new Blueprint.Node(e.spec, LayoutScene.initial(e.spec, flip));
            if (!adding && selected == e && !scene.nodes.isEmpty()) {
                library = filters = false;
                controls = true;
                return;
            }
            if (adding || scene.nodes.isEmpty()) {
                if (scene.nodes.size() >= Blueprint.MAX) {
                    notice = 60;
                    return;
                }
                if (!scene.nodes.isEmpty())
                    next.x = Math.min(Blueprint.LIMIT, node().x + Math.max(4, scene.mesh.width() + 2));
                scene.nodes.add(next);
                current(scene.nodes.size() - 1);
            } else {
                next.x = node().x;
                next.y = node().y;
                next.z = node().z;
                scene.nodes.set(index, next);
                current(index);
            }
            if (!history.use(e.historyKey)) w.flash(tr("ui.historyError"));
            if (filter == 1) filter();
            filters = adding = library = false;
            blurSearch();
            controls = true;
            recenter();
        }
        changed();
    }

    void close() {
        blurSearch();
        scene.close();
    }

    boolean find() {
        if (!library || choice != null || launching || editing) return false;
        filters = false;
        typing = true;
        search.setFocused(true);
        search.setCursorPositionEnd();
        search.setSelectionPos(0);
        return true;
    }

    void index() {
        if (!launching) {
            library = true;
            typing = true;
            search.setFocused(true);
            adding = false;
            layout();
        }
    }

    private boolean ready() {
        return scene.done && scene.mesh != null && scene.mesh.size() > 0;
    }

    private void floor(int cx, int cy, int width, int height) {
        double hr = width * .49, vr = height * .48;
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glLineWidth(1);
        GL11.glBegin(GL11.GL_LINES);
        for (int k = -12; k <= 12; k++) {
            double t = k / 12d;
            for (int d : new int[] { -1, 1 }) {
                if (k == 0 && d == 1) GL11.glColor3f(.69f, .56f, .54f);
                else GL11.glColor3f(.66f, .71f, .74f);
                GL11.glVertex2d(cx + (t - 1) * hr / 2, cy + d * (t + 1) * vr / 2);
                GL11.glVertex2d(cx + (t + 1) * hr / 2, cy + d * (t - 1) * vr / 2);
            }
        }
        GL11.glEnd();
        GL11.glPopAttrib();
    }

    private void toolButton(int n, boolean on, String hint) {
        int a = x + width - 25 - n * 16, b = y + 27;
        if (w.key(a, b, 14, 14, null)) w.note(tr(hint));
        if (n == 0) gear(a, b);
        else if (n == 1) cabinet(a, b);
        else fitModel(a, b);
        if (on) outline(a - 1, b - 1, 16, 16, 0xe6ac2a);
    }

    void draw() {
        layout();
        if (notice > 0) notice--;
        if (launching && System.nanoTime() - launchedAt > 3500000000L) {
            launching = false;
            Hologram.clear();
            live = false;
            notice = 90;
            timedOut = true;
        }
        if (portValue != w.value(Option.HATCH)) {
            portValue = w.value(Option.HATCH);
            closeChoice();
            scene.settingsChanged();
            refresh = true;
        }
        scene.advance();
        if (refresh && live && ready()) {
            refresh = false;
            scene.project(false);
        }
        card(x, y, width, height);
        ProjectorSkin.tab(TerminalLayout.tabX(x, 1), y - TerminalLayout.tabHeight(true), true);
        w.tablet(TerminalLayout.tabX(x, 1), y - TerminalLayout.tabHeight(true), true);
        w.arrow(x + 7, y + 5, -1);
        w.left(tr("ui.plans"), x + 25, y + 5, width - 50, 14, INK);
        if (!library)
            w.left(selected == null ? tr("ui.selectMulti") : selected.title, x + 10, y + 27, width - 71, 14, INK);
        else if (selected != null && width >= 300) w.left(selected.title, left + 182, y + 27, width - 254, 14, INK);

        toolButton(2, false, "ui.fitModel");
        toolButton(1, library, "ui.selectMulti");
        toolButton(0, bounds.controls, "ui.compose");
        int room = bounds.modelW, stageX = bounds.modelX, stageY = bounds.modelY;
        PreviewMesh visible = scene.display();
        if (visible == null || visible.size() == 0) {
            floor(x + width / 2, y + 39 + (height - 44) / 2, width - 10, height - 44);
        } else if (bounds.showModel()) {
            floor(stageX + room / 2, stageY + bounds.modelH / 2 + 13, room, bounds.modelH - 28);
            visible.drawStage(stageX, stageY, room, bounds.modelH, yaw, pitch, zoom, -1, -1);
        }
        if (selected != null) {
            String label = notice > 0 ? tr(timedOut ? "blue.retry" : "blue.rotation")
                : scene.conflict ? tr("blue.conflict")
                    : !ready() ? tr("ui.loadingModel")
                        : scene.partial && scene.mesh.size() == 1 ? tr("ui.onlyController")
                            : scene.partial ? tr("ui.partialModel") : tr("blue.drag");
            if (bounds.showModel() && (notice > 0 || scene.conflict || !ready() || scene.partial))
                w.fitted(label, stageX + 3, y + height - 15, room - 6, notice > 0 || scene.conflict ? RED : GREY);
            else if (bounds.showModel() && w.at(stageX, stageY, room, bounds.modelH)) w.note(label);
        }
        if (library) drawLibrary();
        if (bounds.controls) drawControls();
        if (choice != null && !library && ready()) choice.draw(scene.mesh, bounds);
    }

    private final TerminalLayout.Drag bar = new TerminalLayout.Drag();

    private int track() {
        return bounds.gridHeight - 2;
    }

    private int thumb() {
        return TerminalLayout.thumbLength(track(), rows, rows + maxRow());
    }

    private int maxRow() {
        return Math.max(0, (shown.size() + 3) / 4 - rows);
    }

    private void drawLibrary() {
        int a = left, b = bounds.libraryTop, h = 78 + bounds.gridHeight;
        card(a, b, 176, h);
        w.left(tr("ui.selectMulti"), a + 8, b + 8, 144, 14, INK);
        w.key(a + 154, b + 8, 14, 14, "×");
        fill(a + 8, b + 24, 160, 14, 0x484848);
        outline(a + 8, b + 24, 160, 14, typing ? 0xe5ae43 : 0x171717);
        if (fieldX != a + 12 || fieldY != b + 27) {
            net.minecraft.client.gui.GuiTextField old = search;
            old.setFocused(false);
            fieldX = a + 12;
            fieldY = b + 27;
            search = w.newSearch(fieldX, fieldY);
            search.setText(old.getText());
            search.setCursorPosition(old.getCursorPosition());
            search.setSelectionPos(old.getSelectionEnd());
            search.setFocused(typing);
        }
        if (search.getText()
            .isEmpty() && !typing) w.fieldText(tr("ui.searchMulti"), a + 8, b + 24, 160, 14, 0x999999);
        else search.drawTextBox();
        w.key(a + 8, b + 40, 160, 14, tr("ui.filter." + filter));
        row = Math.min(row, maxRow());
        int y0 = b + 56;
        if (filters) {
            for (int j = 0; j < 3; j++) {
                int yy = y0 + j * 14;
                w.key(a + 8, yy, 160, 14, tr("ui.filter." + j));
                if (j == filter) outline(a + 8, yy, 160, 14, 0xe6ac2a);
            }
            outline(a + 7, b + 39, 162, 16, 0xe6ac2a);
            w.key(a + 8, b + h - 22, 160, 14, tr("ui.clearChoice"), selected == null ? 2 : 0);
            return;
        }
        for (int i = 0; i < rows * 4 && row * 4 + i < shown.size(); i++) {
            TemplateLibrary.Entry e = shown.get(row * 4 + i);
            int u = a + 8 + i % 4 * 38, v = y0 + bounds.rowY(i / 4);
            int cardH = bounds.cardHeight(i / 4);
            int iconH = Math.min(20, cardH - 17), lineH = Math.min(9, (cardH - iconH - 1) / 2);
            int labelY = v + iconH - 1;
            w.key(u, v, 36, cardH, null);
            if (e == selected) outline(u, v, 36, cardH, 0xeab334);
            w.iconIn(e.item, u, v, 36, iconH, Math.min(16, iconH - 2));
            if (e.plan >= 0) fill(u + 3, v + 3, 3, 3, 0x357d25);
            boolean marked = history.favorite(e.historyKey), hot = w.at(u + 24, v + 1, 11, 11);
            ProjectorSkin.icon(ProjectorSkin.STAR, u + 25, v + 2, 9, hot ? 0xffffff : marked ? 0xffd645 : 0x505053);
            String head = w.head(e.title, 30);
            if (head.length() == e.title.length()) w.tight(head, u + 1, labelY, 34, lineH * 2, INK);
            else {
                w.tight(head, u + 1, labelY, 34, lineH, INK);
                w.tight(e.title.substring(head.length()), u + 1, labelY + lineH, 34, lineH, INK);
            }
            if (w.at(u, v, 36, cardH)) {
                w.note(e.title);
                if (hot) {
                    w.note(tr(marked ? "ui.unfavorite" : "ui.favorite"));
                    continue;
                }
                w.note(tr(e.plan >= 0 ? "ui.savedTemplate" : "ui.selectHint"));
                if (!e.spec.survival) w.note(tr("blue.creative"));
                if (net.minecraft.client.gui.GuiScreen.isShiftKeyDown()) w.note(e.spec.name);
            }
        }
        if (shown.isEmpty()) w.label(
            tr(
                !search.getText()
                    .isEmpty() || filter == 0 ? "ui.noMatches" : filter == 1 ? "ui.noHistory" : "ui.noFavorites"),
            a + 8,
            y0,
            150,
            40,
            GREY);
        int thumb = thumb();
        w.scrollBar(a + 160, y0, track(), thumb, TerminalLayout.offset(row, track() - thumb, 0, maxRow()));
        w.key(a + 8, b + h - 22, 160, 14, tr("ui.clearChoice"), selected == null ? 2 : 0);
        grip(a + 174, b + h - 1);
    }

    private int count() {
        int n = node().values[Option.MASTER.ordinal()];
        if (n != 0) return n - 1;
        if (selected.plan >= 0) {
            NBTTagCompound p = Plans.entry(tool(), selected.plan);
            int[] v = p == null ? null : p.getIntArray("values");
            if (v != null && v.length != 0) return Option.MASTER.clamp(v[0], true);
        }
        return w.value(Option.MASTER);
    }

    private boolean hasPorts() {
        int v = node().values[Option.HATCH.ordinal()];
        return v == 0 ? w.value(Option.HATCH) == 1 : v == 2;
    }

    private int maximum() {
        return PreparedStructure.GOD.equals(node().spec.name) ? 3
            : Option.MASTER.clamp(Integer.MAX_VALUE, w.menu.ultimate);
    }

    private void countSlide(int mx) {
        pending = bar.move(mx - right - 46, 58, 1, maximum());
    }

    private void changeCount(int n) {
        editing = sliding = false;
        if (n >= 0 && Math.max(1, Math.min(n, maximum())) == count()) return;
        node().set(Option.MASTER, n < 0 ? -1 : Math.max(1, Math.min(n, maximum())));
        parameters();
    }

    private void drawCount(int a, int b) {
        int n = sliding ? pending : count();
        w.left(tr("ui.size"), a + 8, b, 36, 14, INK);
        w.sliderBar(a + 46, b, 58, TerminalLayout.offset(n, 58, 1, maximum()), sliding);
        w.key(a + 115, b, 12, 14, "-");
        w.key(a + 128, b, 29, 14, editing ? number + "_" : Integer.toString(n), 2);
        w.key(a + 158, b, 11, 14, "+");
        if (w.at(a + 8, b, 161, 14)) w.note(tr("blue.countHint"));
    }

    private void drawControls() {
        int a = right, b = top;
        card(a, b, 178, selected == null ? 86 : 132);
        w.left(tr("ui.compose"), a + 8, b + 8, 146, 14, INK);
        w.key(a + 156, b + 8, 14, 14, "×");
        if (selected == null) {
            inset(a + 8, b + 24, 162, 20);
            w.fieldText(tr("ui.realtime"), a + 8, b + 24, 134, 20, INK);
            w.toggle(a + 142, b + 29, live);
            if (w.at(a + 8, b + 24, 162, 20)) w.note(tr("ui.selectHint"));
            grip(a + 176, b + 85);
            return;
        }
        Blueprint.Node n = node();
        inset(a + 8, b + 24, 162, 15);
        String info = ready()
            ? tr("ui.templateSize", scene.mesh.width(), scene.mesh.height(), scene.mesh.depth(), scene.mesh.size())
            : tr("ui.loadingModel");
        if (ready() && w.measure(info) > 150) {
            String full = info;
            info = scene.mesh
                .width() + "×" + scene.mesh.height() + "×" + scene.mesh.depth() + " · " + scene.mesh.size();
            if (w.at(a + 8, b + 24, 162, 15)) w.note(full);
        }
        w.label(info, a + 8, b + 24, 162, 15, GREY);
        boolean many = scene.nodes.size() > 1;
        inset(a + 8, b + 43, 162, 31);
        w.fieldText(tr("ui.flip"), a + 8, b + 43, 134, 16, INK);
        w.toggle(a + 142, b + 46, mirror);
        if (w.at(a + 9, b + 43, 159, 15)) w.note(tr("hint.flip"));
        w.fieldText(tr("ui.realtime"), a + 8, b + 58, 52, 16, INK);
        w.toggle(a + 60, b + 61, live);
        if (w.at(a + 8, b + 59, 78, 15)) w.note(tr("ui.projectHint"));
        w.fieldText(tr("ui.ports"), a + 87, b + 58, 55, 16, INK);
        w.toggle(a + 142, b + 61, hasPorts());
        if (w.at(a + 87, b + 59, 82, 15)) w.note(tr("hint.gt_hatch"));
        if (many && !countMode) {
            for (int i = 0; i < 3; i++) {
                int num = i == 0 ? n.x : i == 1 ? n.y : n.z;
                if (w.key(a + 8 + i * 54, b + 75, 53, 14, "XYZ".charAt(i) + " " + num)) w.note(tr("blue.offset"));
            }
        } else drawCount(a, b + 75);
        if (many) {
            w.arrow(a + 8, b + 91, -1);
            if (w.key(a + 23, b + 91, 37, 14, (index + 1) + "/" + scene.nodes.size())) w.note(tr("blue.switchEdit"));
            w.arrow(a + 61, b + 91, 1);
            if (w.key(a + 78, b + 91, 43, 14, tr("blue.add"), scene.nodes.size() >= Blueprint.MAX ? 2 : 0))
                w.note(tr("blue.addHint"));
            w.key(a + 122, b + 91, 47, 14, tr("blue.remove"));
        } else {
            for (int i = 0; i < 3; i++) {
                int axis = a + 8 + i * 31, yy = b + 91, color = n.spec.id < 0 ? 0xffffff : INK;
                boolean hovered = w.key(axis, yy, 30, 14, null, n.spec.id < 0 ? 2 : 0);
                w.tight("XYZ".substring(i, i + 1), axis + 3, yy, 12, 12, color);
                ProjectorSkin.rotate(axis + 15, yy + 1, color);
                if (hovered) {
                    w.note(tr("blue.turn"));
                    w.note(
                        tr(
                            "blue.facing",
                            tr(
                                "blue.side" + node().facing.getDirection()
                                    .ordinal()),
                            tr(
                                "blue.side" + node().facing.getRelativeUpInWorld()
                                    .ordinal())));
                }
            }
            if (w.key(a + 102, b + 91, 67, 14, tr("blue.add"))) w.note(tr("blue.addHint"));
        }
        boolean valid = scene.canBuild();
        if (w.key(a + 8, b + 108, 78, 17, tr("blue.optional"), valid ? 1 : 2))
            w.note(tr(valid ? "blue.chooseHint" : "blue.unavailable"));
        if (w.key(a + 88, b + 108, 81, 17, tr("blue.place"), valid ? 0 : 2))
            w.note(tr(valid ? "blue.placeHint" : "blue.unavailable"));
        grip(a + 176, b + 131);
    }

    private void orient(ExtendedFacing f) {
        if (f == null || !node().spec.allowed(f)) {
            notice = 90;
            return;
        }
        if (f == node().facing) return;
        node().facing = f;
        mirror = f.getFlip() == Flip.HORIZONTAL;
        changed();
    }

    private void shift(int axis, int direction) {
        Blueprint.Node n = node();
        int d = net.minecraft.client.gui.GuiScreen.isShiftKeyDown() ? 8 : 1;
        if (net.minecraft.client.gui.GuiScreen.isCtrlKeyDown()) d = 32;
        int v = axis == 0 ? n.x : axis == 1 ? n.y : n.z;
        v = direction == 0 ? 0 : Math.max(-Blueprint.LIMIT, Math.min(Blueprint.LIMIT, v + direction * d));
        if (v == (axis == 0 ? n.x : axis == 1 ? n.y : n.z)) return;
        if (axis == 0) n.x = v;
        else if (axis == 1) n.y = v;
        else n.z = v;
        changed();
    }

    private void slide(int my) {
        row = bar.move(my - bounds.libraryTop - 56, track() - thumb(), 0, maxRow());
    }

    // Return false to go back to the settings tab.
    boolean click(int mx, int my, int button) {
        layout();
        blurSearch();
        if (launching) return true;
        timedOut = false;
        if (choice != null) {
            if (choice.inside()) {
                if (!choice.click(button)) {
                    if (choice.edited) parameters();
                    else closeChoice();
                }
                return true;
            }
            closeChoice();
        }
        if (editing) {
            if (!number.isEmpty()) changeCount(Integer.parseInt(number));
            else editing = false;
        }
        if (filters && !w.at(left, bounds.libraryTop, 176, 78 + bounds.gridHeight)) filters = false;
        if (w.at(x + 6, y + 4, 17, 17) || w.at(
            TerminalLayout.tabX(x, 0),
            y - TerminalLayout.tabHeight(false),
            TerminalLayout.TAB_WIDTH,
            TerminalLayout.tabHeight(false))) return false;
        for (int i = 0; i < 3; i++) if (w.at(x + width - 25 - i * 16, y + 27, 14, 14)) {
            if (i == 0) {
                controls = !bounds.controls;
                if (controls && w.width < TerminalLayout.BOTH) library = false;
            }
            if (i == 1) {
                library = !library;
                filters = adding = false;
            }
            if (i == 2) recenter();
            return true;
        }
        int a = left, b = bounds.libraryTop;
        if (library && w.at(a, b, 176, 78 + bounds.gridHeight)) {
            if (filters) {
                if (w.at(a + 8, b + 56, 160, 42)) {
                    filter = (my - b - 56) / 14;
                    filter();
                }
                filters = false;
                return true;
            }
            if (w.at(a + 154, b + 8, 14, 14)) {
                library = false;
                adding = false;
            } else if (w.at(a + 8, b + 24, 160, 14)) {
                typing = true;
                search.setFocused(true);
                if (button == 0) search.mouseClicked(Math.max(a + 12, Math.min(a + 163, mx)), b + 28, 0);
                if (button == 1) {
                    search.setText("");
                    filter();
                }
            } else if (w.at(a + 8, b + 40, 160, 14)) filters = true;
            else if (w.at(a + 8, b + 56 + bounds.gridHeight, 160, 14)) select(null);
            else if (w.at(a + 160, b + 56, 8, track())) {
                if (button == 0 && maxRow() > 0) {
                    scrolling = true;
                    row = bar.begin(my - b - 56, thumb(), track() - thumb(), row, 0, maxRow());
                }
            } else if (w.at(a + 8, b + 56, 152, bounds.gridHeight)) {
                int slotRow = bounds.rowAt(my - b - 56);
                int j = (mx - a - 8) / 38 + 4 * (slotRow + row);
                if (j < shown.size()) {
                    TemplateLibrary.Entry e = shown.get(j);
                    int u = a + 8 + (mx - a - 8) / 38 * 38, v = b + 56 + bounds.rowY(slotRow);
                    if (!w.at(u, v, 36, bounds.cardHeight(slotRow))) return true;
                    if (button == 0 && w.at(u + 24, v + 1, 11, 11)) {
                        if (!history.toggle(e.historyKey)) w.flash(tr("ui.historyError"));
                        else if (filter == 2) {
                            shown.remove(j);
                            row = Math.min(row, maxRow());
                        }
                    } else if (button == 1 && net.minecraft.client.gui.GuiScreen.isShiftKeyDown() && e.plan >= 0) {
                        w.send(TerminalMenu.FORGET + e.plan);
                        e.plan = -1;
                        filter();
                    } else if (button == 0) select(e);
                    else if (button == 1) NeiPanels.recipe(e.item, false);
                }
            }
            return true;
        }
        a = right;
        b = top;
        if (bounds.controls && w.at(a, b, 178, selected != null ? 132 : 86)) {
            if (w.at(a + 156, b + 8, 14, 14)) {
                controls = false;
                return true;
            }
            if (selected == null) return true;
            boolean many = scene.nodes.size() > 1;
            if (w.at(a + 8, b + 43, 161, 15)) orient(node().facing.with(mirror ? Flip.NONE : Flip.HORIZONTAL));
            else if (w.at(a + 8, b + 59, 78, 15) && ready()) {
                live = !live;
                if (live) scene.project(false);
                else Hologram.clear();
            } else if (w.at(a + 87, b + 59, 82, 15)) {
                node().set(Option.HATCH, button == 1 ? -1 : hasPorts() ? 0 : 1);
                parameters();
            } else if (w.at(a + 8, b + 75, 161, 14)) {
                if (many && !countMode) shift((mx - a - 8) / 54, button == 0 ? 1 : button == 1 ? -1 : 0);
                else if (button == 1) changeCount(-1);
                else if (mx < a + 46 || mx >= a + 128 && mx < a + 158) {
                    editing = true;
                    number = "";
                } else if (mx < a + 114) {
                    sliding = true;
                    pending = bar.begin(mx - a - 46, 10, 58, count(), 1, maximum());
                } else changeCount(count() + (mx < a + 128 ? -1 : 1));
            } else if (w.at(a + 8, b + 91, 161, 14)) {
                if (!many) {
                    if (mx >= a + 102) {
                        adding = library = true;
                        filters = false;
                    } else if (node().spec.id > 0 && mx < a + 101)
                        orient(LayoutScene.rotate(node(), (mx - a - 8) / 31, button == 1 ? 3 : 1));
                } else if (mx < a + 23) current(index - 1);
                else if (mx < a + 61) countMode = !countMode;
                else if (mx < a + 76) current(index + 1);
                else if (mx < a + 122) {
                    if (scene.nodes.size() < Blueprint.MAX) {
                        adding = library = true;
                        filters = false;
                    }
                } else select(null);
            } else if (w.at(a + 8, b + 108, 161, 17) && scene.canBuild() && !launching) {
                boolean options = mx < a + 87;
                launching = true;
                launchedAt = System.nanoTime();
                scene.project(true);
                Blueprint.send(w.menu.windowId, scene.data(), true, options);
            }
            return true;
        }
        if (ready() && bounds.showModel() && w.at(bounds.modelX, bounds.modelY, bounds.modelW, bounds.modelH)) {
            if (button == 0) {
                dragging = true;
                dragged = false;
                dragX = mx;
                dragY = my;
            } else recenter();
        }
        return true;
    }

    void move(int mx, int my) {
        if (sliding) {
            countSlide(mx);
            return;
        }
        if (scrolling) slide(my);
        if (dragging) {
            if (mx != dragX || my != dragY) dragged = true;
            yaw += mx - dragX;
            pitch = Math.max(-88, Math.min(88, pitch + my - dragY));
            dragX = mx;
            dragY = my;
        }
    }

    void release(int mx, int my, int button) {
        if (button != 0) return;
        if (scrolling) slide(my);
        if (sliding) {
            countSlide(mx);
            changeCount(pending);
            return;
        }
        if (dragging && !dragged && ready()) {
            PreviewMesh.Cell pick = scene.mesh.pick(dragX + .5, dragY + .5);
            if (pick != null && pick.group >= 0) {
                current(pick.group);
                if (!library) choice = new TemplatePicker(w, node(), scene.mesh, pick);
            }
        }
        dragging = scrolling = false;
    }

    void scroll(int d) {
        if (sliding || scrolling || filters) return;
        layout();
        if (choice != null && choice.inside()) {
            choice.scroll(d);
            return;
        }
        if (library && w.at(left, bounds.libraryTop, 176, 78 + bounds.gridHeight))
            row = Math.max(0, Math.min(maxRow(), row - d));
        else if (bounds.controls && selected != null && w.at(right + 8, top + 75, 161, 14)) {
            if (scene.nodes.size() > 1 && !countMode) shift((w.mouseX - right - 8) / 54, d);
            else changeCount(count() + d);
        } else if (ready() && bounds.showModel() && w.at(bounds.modelX, bounds.modelY, bounds.modelW, bounds.modelH))
            zoom = Math.min(8f, Math.max(.24f, zoom * (d > 0 ? 1.13f : .885f)));
    }

    boolean type(char c, int key) {
        if (filters && key == Keyboard.KEY_ESCAPE) {
            filters = scrolling = false;
            return true;
        }
        if (choice != null && key == Keyboard.KEY_ESCAPE) {
            closeChoice();
            return true;
        }
        if (editing) {
            if (key == Keyboard.KEY_ESCAPE) editing = false;
            else if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
                if (!number.isEmpty()) changeCount(Integer.parseInt(number));
                else editing = false;
            } else if (key == Keyboard.KEY_BACK && !number.isEmpty()) number = number.substring(0, number.length() - 1);
            else if (c >= '0' && c <= '9' && number.length() < 3) number += c;
            return true;
        }
        if (!typing) {
            if (key == Keyboard.KEY_R && selected != null && !launching) {
                orient(LayoutScene.rotate(node(), 1, net.minecraft.client.gui.GuiScreen.isShiftKeyDown() ? -1 : 1));
                return true;
            }
            return false;
        }
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            blurSearch();
            return true;
        }
        String before = search.getText();
        if (net.minecraft.client.gui.GuiScreen.isCtrlKeyDown() && key == Keyboard.KEY_V) c = 22;
        search.textboxKeyTyped(c, key);
        if (!before.equals(search.getText())) filter();
        return true;
    }
}
