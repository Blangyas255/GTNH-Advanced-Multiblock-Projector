package io.github.gtterminal;

import static io.github.gtterminal.CraftOrders.*;
import static io.github.gtterminal.Panel.tr;
import static io.github.gtterminal.TerminalWindow.*;

import java.util.BitSet;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
final class OrderPanel {

    private final TerminalWindow w;
    private int x, y, h, visible, page, seq, state;
    private boolean waiting, inputs;
    private int goods, raw;
    private long time;
    private Reply result;
    private final BitSet selected = new BitSet();

    OrderPanel(TerminalWindow parent) {
        w = parent;
        layout();
        request(false);
    }

    private void layout() {
        int old = visible;
        visible = Math.max(1, Math.min(8, (w.height - 92) / 23));
        if (visible != old) page = TerminalLayout.resizePage(page, old, visible, total());
        h = visible * 23 + 82;
        x = (w.width - 248) / 2;
        y = (w.height - h) / 2;
    }

    private void request(boolean submit) {
        seq = ask(w.menu.windowId, submit ? result.token : 0, submit ? selected : null);
        time = System.nanoTime();
        waiting = true;
        if (!submit) {
            state = 0;
            result = null;
            selected.clear();
            page = 0;
            goods = raw = 0;
            inputs = false;
        } else state = WORKING;
    }

    void update() {
        Reply r = response(w.menu.windowId, seq);
        if (r != null && r != result) {
            waiting = false;
            time = System.nanoTime();
            result = r;
            state = r.status;
            goods = r.data.length / WIDTH;
            raw = 0;
            while (goods > 0 && r.data[(goods - 1) * WIDTH + 6] == RAW) {
                raw++;
                goods--;
            }
            inputs = false;
            page = Math.min(page, pages() - 1);
            if (state == OFFER) {
                selected.clear();
                for (int i = 0; i < total(); i++) if (field(i, 6) == READY) selected.set(i);
            }
        }
        if ((waiting || state == WORKING) && System.nanoTime() - time > 105000000000L) {
            state = FAILED;
            waiting = false;
            selected.clear();
        }
    }

    private int field(int i, int j) {
        return result.data[(i + (inputs ? goods : 0)) * WIDTH + j];
    }

    private int total() {
        return inputs ? raw : goods;
    }

    private ItemStack stack(int i) {
        int key = field(i, 0);
        Item item = Item.getItemById(key >>> 16);
        return item == null ? null : new ItemStack(item, 1, key & 65535);
    }

    private boolean allow(int j) {
        int status = field(j, 6);
        return !busy() && (state == OFFER || state == DONE)
            && field(j, 5) > 0
            && (status == RAW || status == READY
                || status == NO_PATTERN
                || status == CPU
                || status == INPUT
                || status == SKIP
                || status == FAILED);
    }

    private void mark(int only) {
        NeiBookmarks marks = new NeiBookmarks();
        for (int j = 0; j < total(); j++) if ((only < 0 || only == j) && allow(j)) marks.add(stack(j), field(j, 5));
        if (only < 0 && result != null) marks.unknown += inputs ? result.omitted : result.unknown;
        marks.save(w);
    }

    private int pages() {
        return Math.max(1, (total() + visible - 1) / visible);
    }

    private boolean armed() {
        return !waiting && state == OFFER && result.token != 0;
    }

    private boolean busy() {
        return waiting || state == WORKING;
    }

    private int eligible() {
        int n = 0;
        for (int i = 0; i < total(); i++) if (field(i, 6) == READY) n++;
        return n;
    }

    private int count() {
        int sum = 0;
        for (int i = 0; i < total(); i++) if (selected.get(i)) sum += field(i, 5);
        return sum;
    }

    private int accepted() {
        int n = 0;
        for (int i = 0; i < total(); i++) if (field(i, 6) == ACCEPTED) n++;
        return n;
    }

    private String status() {
        if (inputs) return tr("mark.rawHint");
        if (state == OFFER)
            return total() == 0 ? tr("order.full") : tr("order.summary", selected.cardinality(), count());
        if (state == DONE) {
            int sent = 0, n = 0;
            for (int i = 0; i < total(); i++) if (field(i, 6) == ACCEPTED) {
                sent++;
                n += field(i, 5);
            }
            if (sent == 0) {
                for (int i = 0; i < total(); i++) {
                    int code = field(i, 6);
                    if (code == CPU || code == INPUT || code == CHANGED) return tr("order.reason" + code);
                }
                return tr("order.unsent");
            }
            return tr(sent < selected.cardinality() ? "order.partial" : "order.sent", sent, n);
        }
        return tr("order.s" + state);
    }

    void draw() {
        layout();
        int a = x, b = y, end = b + h;
        card(a, b, 248, h);
        w.left(tr(inputs ? "mark.rawTitle" : "order.title"), a + 6, b + 5, 53, 12, INK);
        if (w.key(a + 61, b + 5, 49, 14, tr("mark.all"), busy() || total() == 0 ? 2 : 0)) w.note(tr("mark.allTip"));
        w.key(a + 228, b + 5, 14, 14, "×");
        int n = eligible();
        if (raw > 0) {
            if (w.key(a + 112, b + 5, 48, 14, tr(inputs ? "mark.goods" : "mark.raw"), inputs ? 0 : 1))
                w.note(tr("mark.rawHint"));
        } else if (w.key(
            a + 112,
            b + 5,
            48,
            14,
            tr(armed() && selected.cardinality() == n && n > 0 ? "order.none" : "order.all"),
            armed() && n > 0 ? 0 : 2)) w.note(tr("order.hint"));
        w.arrow(a + 164, b + 5, -1);
        w.arrow(a + 210, b + 5, 1);
        w.center((page + 1) + "/" + pages(), a + 179, b + 8, 31, INK);
        inset(a + 6, b + 24, 236, visible * 23 + 2);
        if (total() == 0) w.fitted(status(), a + 11, b + 21 + visible * 23 / 2, 226, GREY);
        for (int i = 0; i < visible; i++) {
            int j = page * visible + i;
            if (j >= total()) break;
            int row = b + 25 + 23 * i, s = field(j, 6);
            ItemStack stack = stack(j);
            boolean hover = w.at(a + 7, row, 234, 22);
            fill(a + 7, row, 234, 22, hover ? 0xdfdfdf : 0xc9c9c9);
            boolean check = armed() && s == READY;
            if (check) {
                outline(a + 10, row + 6, 10, 10, 0x4c4c4c);
                fill(a + 11, row + 7, 8, 8, selected.get(j) ? 0x438e26 : 0xe7e7e7);
                if (selected.get(j)) w.center("✓", a + 10, row + 7, 10, 0xffffff);
            }
            w.icon(stack, a + 24, row + 3);
            String name = stack == null ? "?" : stack.getDisplayName();
            w.left(name, a + 44, row + 1, 107, 10, INK);
            String detail = inputs ? tr("mark.inputs", field(j, 1), field(j, 3))
                : tr("order.stock", field(j, 1), field(j, 2), field(j, 3), field(j, 4));
            w.left(detail, a + 44, row + 11, 176, 10, GREY);
            String badge = (field(j, 5) > 0 ? "×" + field(j, 5) + " " : "") + tr("order.s" + s);
            w.fitted(
                badge,
                a + 154,
                row + 2,
                68,
                s == ACCEPTED || s == READY ? GREEN : s == ACTIVE || s == QUEUED || s == SKIP ? GREY : RED);
            if (allow(j) && w.key(a + 224, row + 4, 14, 14, "☆")) w.note(tr("mark.one"));
            else if (hover) {
                w.note(name);
                w.note(detail);
                w.note(badge);
                if (s == CPU || s == INPUT || s == CHANGED) w.note(tr("order.reason" + s));
            }
        }
        int unknown = result == null ? 0 : result.unknown;
        String hint = result != null && result.omitted > 0 ? tr("mark.noDetail")
            : inputs ? tr("mark.skipped") : unknown > 0 ? tr("order.unknown", unknown) : tr("order.exact");
        w.left(hint, a + 6, end - 53, 236, 13, GREY);
        if (w.at(a + 7, end - 53, 231, 11)) w.note(tr("order.hint"));
        String info = total() > 0 ? status() : tr(state == OFFER ? "order.fullHint" : "order.pending");
        w.fitted(
            info,
            a + 8,
            end - 38,
            230,
            inputs ? GREY
                : state == DONE ? (accepted() == 0 ? RED : accepted() < selected.cardinality() ? Panel.GOLD : GREEN)
                    : INK);
        if (w.at(a + 7, end - 40, 231, 12)) w.note(info);
        w.key(a + 7, end - 23, 49, 16, tr("order.back"));
        w.key(a + 58, end - 23, 52, 16, tr("order.refresh"), busy() ? 2 : 0);
        boolean valid = armed() && !selected.isEmpty();
        if (w.key(
            a + 113,
            end - 23,
            128,
            16,
            state == DONE ? tr("order.completed") : tr("order.confirm", selected.cardinality()),
            valid ? 1 : 2)) w.note(tr("order.pending"));
        grip(a + 246, end - 1);
    }

    void scroll(int delta) {
        page = Math.max(0, Math.min(pages() - 1, page + delta));
    }

    boolean click(int mx, int my, int button) {
        layout();
        int a = mx - x, b = my - y;
        if ((a >= 228 && a < 242 && b >= 5 && b < 19) || (b >= h - 23 && b < h - 7 && a >= 7 && a < 56)) return false;
        if (b >= 5 && b < 19) {
            if (a >= 61 && a < 110 && button == 0 && !busy()) {
                mark(-1);
                return true;
            }
            if (a >= 112 && a < 160 && raw > 0) {
                inputs = !inputs;
                page = 0;
                return true;
            }
            if (a >= 112 && a < 160 && armed()) {
                if (selected.cardinality() == eligible()) selected.clear();
                else for (int i = 0; i < total(); i++) if (field(i, 6) == READY) selected.set(i);
            }
            if (a >= 164 && a < 178) scroll(-1);
            if (a >= 210 && a < 224) scroll(1);
        }
        if (a >= 7 && a < 241 && b >= 25 && b < 25 + visible * 23) {
            int j = page * visible + (b - 25) / 23;
            if (j >= total()) return true;
            if (a >= 224) {
                if (button == 0 && (b - 25) % 23 >= 4 && (b - 25) % 23 < 18 && allow(j)) mark(j);
            } else if (button == 1) NeiPanels.recipe(stack(j), false);
            else if (button == 0 && armed() && field(j, 6) == READY) selected.flip(j);
        }
        if (button == 0 && b >= h - 23 && b < h - 7) {
            if (a >= 58 && a < 110 && !busy()) request(false);
            if (a >= 113 && a < 241 && armed() && !selected.isEmpty()) request(true);
        }
        return true;
    }
}
