package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;
import static io.github.gtterminal.TerminalLayout.*;
import static io.github.gtterminal.TerminalWindow.*;

import java.util.List;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class TemplatePicker {

    final PreviewMesh.Cell hit;
    private final TerminalScreen w;
    private final Blueprint.Node node;
    private final List<ChoicePanel.Row> rows;
    private final int affected;
    private int x, y, page;
    boolean edited;

    TemplatePicker(TerminalScreen window, Blueprint.Node target, PreviewMesh mesh, PreviewMesh.Cell cell) {
        w = window;
        node = target;
        hit = cell;
        rows = ChoicePanel.template(node, hit);
        affected = mesh.affected(cell);
        mesh.inspect(cell);
    }

    private void layout() {
        x = TerminalLayout.PICK_LEFT;
        y = w.height - 107;
    }

    private int pages() {
        return Math.max(1, (rows.size() + 5) / 6);
    }

    boolean inside() {
        layout();
        return w.at(x, y, PICK_WIDTH, 72);
    }

    void scroll(int d) {
        page = Math.floorMod(page - d, pages());
    }

    private static String title(net.minecraft.item.ItemStack s) {
        try {
            return s == null ? tr("ui.noCandidates") : s.getDisplayName();
        } catch (RuntimeException | LinkageError ex) {
            return tr("ui.noCandidates");
        }
    }

    void draw(PreviewMesh mesh, TerminalLayout box) {
        layout();
        mesh.connector(
            hit,
            x + 135,
            y + 36,
            x + 154,
            box.modelX,
            box.modelY,
            box.modelX + box.modelW,
            box.modelY + box.modelH);
        if (inside()) w.tip.clear();
        card(x, y, PICK_WIDTH, 72);
        w.left(tr("ui.changeBlock"), x + 8, y + 8, 104, 14, INK);
        w.key(x + 114, y + 8, 14, 14, "×");
        int row = x + PICK_MARGIN, button = TerminalLayout.middle(row, PICK_ROW, PICK_NAME);
        inset(row, y + 24, PICK_ROW, 17);
        w.key(button, y + 26, PICK_NAME, 13, title(hit.sample));
        outline(button - 1, y + 25, PICK_NAME + 2, 15, 0xf4ba3f);
        if (w.at(row, y + 24, PICK_ROW, 17)) {
            w.note(title(hit.sample));
            w.note(tr("ui.groupChange", affected));
        }
        inset(row, y + 44, PICK_ROW, 20);
        if (rows.isEmpty()) w.label(tr("ui.noCandidates"), row, y + 44, PICK_ROW, 20, GREY);
        for (int i = 0; i < 6 && page * 6 + i < rows.size(); i++) {
            ChoicePanel.Row r = rows.get(page * 6 + i);
            int a = x + 9 + i * 18, b = y + 45;
            boolean on = r.hatch && node.port > 1 ? r.stack.getItemDamage() == node.port - 1
                : r.stack.isItemEqual(hit.sample);
            try {
                w.slot(r.stack, a, b, 1, on);
            } catch (RuntimeException | LinkageError broken) {
                w.center("?", a, b + 6, 18, RED);
            }
            if (w.at(a, b, 18, 18)) {
                w.note(title(r.stack));
                if (r.option != null) {
                    w.note(tr("ui.tierLevel", r.level));
                    w.note(tr("ui.groupChange", affected));
                } else w.note(tr(r.hatch ? "ui.portOption" : on ? "ui.fixedOption" : "ui.alternative"));
                if (pages() > 1) w.note((page + 1) + "/" + pages());
            }
        }
        if (pages() > 1) w.key(x + 118, y + 45, 9, 18, "›");
    }

    // A client can only set a channel, a level or a preferred registered hatch.
    boolean click(int button) {
        if (w.at(x + 114, y + 8, 14, 14)) return false;
        if (pages() > 1 && w.at(x + 118, y + 45, 9, 18)) {
            scroll(button == 1 ? 1 : -1);
            return true;
        }
        if (!w.at(x + 9, y + 45, 108, 18)) return true;
        int i = page * 6 + (w.mouseX - x - 9) / 18;
        if (i >= rows.size()) return true;
        ChoicePanel.Row r = rows.get(i);
        if (button != 0) {
            NeiPanels.recipe(r.stack, button == 1);
            return true;
        }
        if (r.option != null) node.set(r.option, r.level);
        else if (r.hatch && Settings.port(r.stack.getItemDamage()) != null) {
            node.set(Option.HATCH, 1);
            node.port = node.port == r.stack.getItemDamage() + 1 ? 1 : r.stack.getItemDamage() + 1;
        } else if (r.stack.isItemEqual(hit.sample) && node.port > 1) node.port = 1;
        else return true;
        edited = true;
        return false;
    }
}
