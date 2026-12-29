package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;
import static io.github.gtterminal.TerminalWindow.*;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Keyboard;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Compact access to NEI's live results. There is no global layout change and
 * no second item index. Only an explicit edit updates NEI's search expression.
 */
@SideOnly(Side.CLIENT)
final class TerminalShelf {

    private final TerminalScreen w;
    private Object panel, search;
    private Method hidden, get, set;
    private Field results;
    private GuiTextField entry;
    private boolean collapsed, active;
    private int x, y, start, cols, rows, page, pages;
    private List<?> items = Collections.emptyList();

    TerminalShelf(TerminalScreen screen) {
        w = screen;
    }

    private void disable() {
        entry = null;
        active = false;
        panel = null;
        search = null;
        items = Collections.emptyList();
    }

    void resized(FontRenderer font) {
        if (!NeiPanels.registered()) return;
        try {
            Class<?> api = Class.forName("codechicken.nei.LayoutManager");
            panel = Class.forName("codechicken.nei.ItemPanels")
                .getField("itemPanel")
                .get(null);
            search = api.getField("searchField")
                .get(null);
            if (panel == null || search == null) {
                disable();
                return;
            }
            hidden = Class.forName("codechicken.nei.NEIClientConfig")
                .getMethod("isHidden");
            results = Class.forName("codechicken.nei.ItemPanel")
                .getField("realItems");
            Class<?> field = Class.forName("codechicken.nei.TextField");
            get = field.getMethod("text");
            set = field.getMethod("setText", String.class);
            x = (w.width - 162) / 2;
            y = w.height - 22;
            layout();
            boolean focus = focused();
            entry = new GuiTextField(font, x + 5, y + 6, 152, 9);
            entry.setEnableBackgroundDrawing(false);
            entry.setMaxStringLength(192);
            entry.setText((String) get.invoke(search));
            entry.setFocused(focus);
            tick();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable();
        }
    }

    private int dy;

    boolean available() {
        return entry != null && active;
    }

    private boolean focused() {
        return entry != null && entry.isFocused();
    }

    private void layout() {
        int first = page * cols * rows;
        cols = TerminalLayout.shelfColumns(w.width, w.showingTiers());
        rows = Math.min(14, Math.max(1, (w.height - 72) / 18));
        start = w.width - cols * 18 - 2;
        int size = Math.max(1, cols * rows);
        pages = Math.max(1, (items.size() + size - 1) / size);
        page = Math.min(first / size, pages - 1);
    }

    private boolean shown() {
        return available() && cols > 0 && !collapsed && (!w.inPlans() || focused());
    }

    void tick() {
        if (entry == null) return;
        try {
            active = !Boolean.TRUE.equals(hidden.invoke(null));
            if (!active) {
                entry.setFocused(false);
                return;
            }
            entry.updateCursorCounter();
            if (!focused()) {
                String s = (String) get.invoke(search);
                if (!s.equals(entry.getText())) entry.setText(s);
            }
            Object value = results.get(panel);
            if (value instanceof List && items != value) {
                items = (List<?>) value;
                page = 0;
            }
            layout();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable();
        }
    }

    private void edit() {
        try {
            set.invoke(search, entry.getText());
            page = 0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable();
        }
    }

    private ItemStack at(int i) {
        if (i < 0 || i >= cols * rows) return null;
        int j = page * cols * rows + i;
        Object stack = j >= 0 && j < items.size() ? items.get(j) : null;
        return stack instanceof ItemStack ? (ItemStack) stack : null;
    }

    private ItemStack hovered() {
        if (!shown() || !w.at(start, dy + 20, cols * 18, rows * 18)) return null;
        return at((w.mouseY - dy - 20) / 18 * cols + (w.mouseX - start) / 18);
    }

    private boolean over() {
        return shown() && w.at(start, dy, cols * 18, rows * 18 + 22);
    }

    void draw() {
        if (!available()) return;
        layout();
        if (w.key(2, y, 20, 20, null)) w.note(tr("ui.shelf"));
        w.tight("NEI", 2, y, 20, 18, collapsed ? 0xbdbdbd : 0xffffff);
        if (w.key(24, y, 20, 20, null)) w.note(tr("ui.openIndex"));
        ProjectorSkin.buttonIcon(ProjectorSkin.FOLDER, 24, y, 20, 20, 14, 0xffffff);
        fill(x, y, 162, 20, 0);
        outline(x, y, 162, 20, focused() ? 0xf0c36d : 0xa0a0a0);
        if (focused()) {
            entry.drawTextBox();
        } else {
            boolean empty = entry.getText()
                .isEmpty();
            w.left(empty ? tr("ui.neiSearch") : entry.getText(), x + 5, y, 152, 20, empty ? 0x898989 : 0xe8e8e8);
        }
        if (!shown()) return;
        if (w.inPlans()) fill(start - 2, 0, cols * 18 + 4, rows * 18 + 23, 0x282a2d);
        if (over()) w.tip.clear();
        if (cols > 1) w.arrow(start, dy + 2, -1);
        if (w.arrow(w.width - 17, dy + 2, 1) && cols < 4) w.note((page + 1) + "/" + pages);
        if (cols >= 4) w.center((page + 1) + "/" + pages, start + 15, dy + 5, 18 * cols - 30, 0xffffff);
        for (int i = 0; i < cols * rows; i++) {
            ItemStack s = at(i);
            if (s == null || s.getItem() == null) continue;
            int left = start + i % cols * 18, top = dy + 20 + i / cols * 18;
            if (w.at(left, top, 18, 18)) fill(left, top, 18, 18, 0x7b7b7b);
            try {
                w.icon(s, left + 1, top + 1);
                if (w.at(left, top, 18, 18)) {
                    w.note(s.getDisplayName());
                    w.note(tr("ui.shelfHint"));
                }
            } catch (RuntimeException | LinkageError unsupported) {
                w.center("?", left, top + 4, 18, 0xffffff);
            }
        }
        for (int j = 0; j < cols * 18 - 2; j += 6) fill(start + j, dy + 21 + rows * 18, 4, 1, 0xdedede);
    }

    boolean click(int mx, int my, int button) {
        if (!available()) return false;
        if (w.at(x, y, 162, 20)) {
            collapsed = false;
            entry.setFocused(true);
            if (button == 1) {
                entry.setText("");
                edit();
            } else entry.mouseClicked(Math.max(x + 5, Math.min(mx, x + 155)), y + 7, 0);
            return true;
        }
        if (over()) {
            if (cols > 1 && w.at(start, dy + 2, 14, 14)) page = Math.floorMod(page - 1, pages);
            else if (w.at(w.width - 17, dy + 2, 14, 14)) page = Math.floorMod(page + (button == 1 ? -1 : 1), pages);
            else if (hovered() != null) NeiPanels.recipe(hovered(), button == 1);
            return true;
        }
        boolean close = focused() && w.inPlans();
        entry.setFocused(false);
        if (w.at(2, y, 20, 20)) {
            collapsed = !collapsed;
            return true;
        }
        if (w.at(24, y, 20, 20)) {
            w.openIndex();
            return true;
        }
        return close;
    }

    boolean type(char c, int key) {
        if (!available()) return false;
        if (key == Keyboard.KEY_F && GuiScreen.isCtrlKeyDown()) {
            entry.setFocused(true);
            collapsed = false;
            entry.setCursorPositionEnd();
            entry.setSelectionPos(0);
            return true;
        }
        if (!focused()) {
            if ((key == Keyboard.KEY_R || key == Keyboard.KEY_U) && hovered() != null)
                return NeiPanels.recipe(hovered(), key == Keyboard.KEY_U);
            return false;
        }
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            entry.setFocused(false);
            return true;
        }
        String before = entry.getText();
        entry.textboxKeyTyped(c, key);
        if (!entry.getText()
            .equals(before)) edit();
        return true;
    }

    boolean scroll(int d) {
        if (!over()) return false;
        page = Math.floorMod(page - d, pages);
        return true;
    }
}
