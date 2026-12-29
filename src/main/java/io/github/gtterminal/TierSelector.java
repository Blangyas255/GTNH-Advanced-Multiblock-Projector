package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import net.minecraft.item.ItemStack;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** A compact list and a nine-column variant picker, both using the live pack's item renderers. */
@SideOnly(Side.CLIENT)
final class TierSelector {

    private static final Option[] NORMAL = { Option.COIL, Option.GLASS, Option.MOTOR, Option.COMPONENT, Option.DILATION,
        Option.COMPRESSION, Option.STABILISATION, Option.CASING, Option.SOLENOID, Option.FIELD, Option.ESSENTIA,
        Option.MASTER, Option.LENGTH, Option.HEIGHT };
    // The home page already has a repeat slider. Review windows need it in the list.
    private static final Option[] HOME = java.util.Arrays.stream(NORMAL)
        .filter(o -> o != Option.MASTER)
        .toArray(Option[]::new);
    private static final Option[] TOWER = { Option.ESSENTIA };
    private static final Option[] CHIP = { Option.CASING, Option.HEIGHT, Option.LENGTH, Option.MASTER };
    private static final Option[] STAR = { Option.DILATION, Option.COMPRESSION, Option.STABILISATION, Option.MASTER };
    private final Option[] options;
    private final ItemStack[][] examples = new ItemStack[Option.ALL.length][];
    private final int[] remembered = new int[Option.ALL.length];
    private final TerminalWindow w;
    private final String owner;
    private int x, y, h, rows, start, gx, gy, gh, page, pageSize;
    private Option choice;
    private boolean sliding, typing, direct, scrolling;
    private final TerminalLayout.Drag grab = new TerminalLayout.Drag();

    private int track() {
        return rows * 20 - 7;
    }

    private int thumb() {
        return TerminalLayout.thumbLength(track(), rows, options.length);
    }

    private int sent = -1;
    private int pending;
    private String digits = "";
    boolean open;

    TierSelector(TerminalWindow w) {
        this.w = w;
        Object o = w.menu.controller == null ? null : BuildManager.resolve(w.menu.controller, w.menu.side);
        owner = o == null ? ""
            : o.getClass()
                .getName();
        options = PreparedStructure.CHIP.equals(owner) ? CHIP
            : StructureMaterials.STAR.equals(owner) ? STAR
                : StructureMaterials.TOWER.equals(owner) ? TOWER : w instanceof TerminalScreen ? HOME : NORMAL;
        for (Option option : Option.ALL) remembered[option.ordinal()] = option == Option.MASTER ? 2 : 1;
    }

    boolean picking() {
        return open && choice != null;
    }

    void close() {
        open = false;
        choice = null;
        scrolling = sliding = typing = direct = false;
        sent = -1;
    }

    void resized() {
        sliding = scrolling = false;
    }

    private int limit(Option o) {
        if (o == Option.CASING) return StructureMaterials.casingLevels(owner);
        if (StructureMaterials.spaceField(o)) return options == STAR ? 10 : 9;
        if (options == CHIP && (o == Option.HEIGHT || o == Option.LENGTH)) return 16;
        return o.clamp(Integer.MAX_VALUE, w.menu.ultimate);
    }

    private String label(Option o) {
        if (options == CHIP && o == Option.CASING) return tr("ui.chipScreen");
        if (options == CHIP && o == Option.HEIGHT) return tr("ui.glassA");
        if (options == CHIP && o == Option.LENGTH) return tr("ui.glassB");
        return tr(o == Option.MASTER ? "ui.size" : "label." + o.key);
    }

    private ItemStack item(Option o, int n) {
        int k = o.ordinal();
        if (examples[k] == null) examples[k] = new ItemStack[limit(o) + 1];
        n = Math.max(1, Math.min(limit(o), n));
        if (examples[k][n] == null) examples[k][n] = StructureMaterials.example(o, n, owner);
        return examples[k][n];
    }

    private boolean number(Option o) {
        return o == Option.MASTER || options != CHIP && (o == Option.HEIGHT || o == Option.LENGTH);
    }

    private String display(ItemStack icon, Option o, int n) {
        if (icon == null || number(o)) return label(o) + " " + n;
        try {
            return net.minecraft.util.EnumChatFormatting.getTextWithoutFormattingCodes(icon.getDisplayName());
        } catch (RuntimeException | LinkageError broken) {
            return label(o) + " " + n;
        }
    }

    void place(int x, int y, int height) {
        this.x = x;
        rows = Math.max(1, Math.min(Math.min(9, options.length), (height - 30) / 20));
        h = rows * 20 + 30;
        this.y = w instanceof TerminalScreen ? TerminalLayout.paletteY(w.height, h)
            : Math.max(4, Math.min(y, w.height - h - 4));
        start = Math.min(start, options.length - rows);
        layout();
    }

    private void layout() {
        if (choice == null || w.height < 2) return;
        int maxRows = Math.max(1, Math.min(8, (w.height - 72) / 18));
        pageSize = maxRows * 9;
        int levels = limit(choice);
        page = Math.min(Math.max(page, 0), (levels - 1) / pageSize);
        gh = number(choice) ? 106 : 45 + 18 * Math.min(maxRows, (levels + 8) / 9) + (levels > pageSize ? 18 : 0);
        gx = x + 5;
        gy = Math.max(2, (w.height - gh) / 2);
    }

    void show(Option opt) {
        show(opt, false);
    }

    void repeat() {
        show(Option.MASTER, true);
    }

    private void show(Option opt, boolean direct) {
        open = true;
        this.direct = direct;
        sent = -1;
        choice = opt;
        sliding = typing = false;
        digits = "";
        pending = w.value(opt);
        if (!direct) for (int i = 0; i < options.length; i++) if (options[i] == opt) {
            if (i < start || i >= start + rows) start = Math.max(0, Math.min(i - 1, options.length - rows));
            break;
        }
        layout();
        if (pageSize > 0) page = Math.max(0, w.value(opt) - 1) / pageSize;
        layout();
    }

    void draw() {
        if (!open) return;
        if (choice != null) {
            palette();
            return;
        }
        TerminalWindow.card(x, y, 182, h);
        w.left(tr("ui.pick"), x + 5, y + 5, 154, 14, TerminalWindow.INK);
        w.key(x + 163, y + 5, 14, 14, "×");
        int yy = y + 22;
        for (int i = 0; i < rows; i++) {
            int idx = start + i, r = yy + 20 * i;
            Option o = options[idx];
            int v = w.value(o), n = o.ordinal();
            // A saved Lapotron colour can exceed the GT list. Do not silently
            // present it as UHV, or rewrite the original channel on opening.
            boolean foreign = o == Option.CASING && v > limit(o);
            if (v > o.min && !foreign) remembered[n] = v;
            ItemStack stack = item(o, remembered[n]);
            if (w.at(x + 3, r, 164, 20)) TerminalWindow.fill(x + 3, r, 164, 20, 0xd4d4d4);
            w.toggle(x + 5, r + 5, v != o.min);
            if (!foreign) w.icon(stack, x + 32, r + 2);
            String title = foreign ? tr("ui.otherCasing", v) : display(stack, o, remembered[n]);
            w.left(title, x + 52, r, 97, 20, TerminalWindow.INK);
            w.key(x + 153, r + 3, 14, 14, null);
            ProjectorSkin.tierArrow(x + 153, r + 3);
            if (w.at(x + 3, r, 164, 20)) {
                w.note(title);
                w.note(label(o) + "  " + TerminalScreen.value(o, v));
                w.note(tr(options == CHIP && o == Option.CASING ? "ui.chipScreenHint" : "hint." + o.key));
                if (w.at(x + 3, r, 27, 20)) w.note(tr("ui.pickTip"));
            }
        }
        if (rows < options.length) {
            int thumb = thumb();
            w.scrollBar(
                x + 169,
                yy + 1,
                track(),
                thumb,
                TerminalLayout.offset(start, track() - thumb, 0, options.length - rows));
        }
        w.grip(x + 181, y + h - 1);
    }

    private void palette() {
        layout();
        TerminalWindow.card(gx, gy, 172, gh);
        w.left(number(choice) ? label(choice) : tr("ui.pick"), gx + 5, gy + 5, 144, 14, TerminalWindow.INK);
        w.key(gx + 153, gy + 5, 14, 14, "×");
        w.key(gx + 5, gy + 23, 14, 14, "‹");
        w.left(number(choice) ? tr("ui.keepSlider") : label(choice), gx + 24, gy + 23, 143, 14, TerminalWindow.INK);
        if (number(choice)) {
            int y = gy + 42;
            int min = choice.min, max = limit(choice);
            w.sliderBar(gx + 6, y, 150, TerminalLayout.offset(pending, 150, min, max), sliding);
            w.key(gx + 6, y + 18, 22, 15, "-8");
            w.key(gx + 30, y + 18, 17, 15, "-");
            w.key(gx + 49, y + 18, 74, 15, typing ? digits + "_" : Integer.toString(pending), 2);
            w.key(gx + 125, y + 18, 17, 15, "+");
            w.key(gx + 144, y + 18, 22, 15, "+8");
            w.key(gx + 6, y + 39, 77, 17, tr("reset"));
            w.key(gx + 86, y + 39, 80, 17, tr("ui.accept"), 1);
            if (w.at(gx + 6, y + 18, 160, 15)) w.note(tr("ui.typeNumber"));
            if (w.at(gx + 6, y, 160, 14)) w.note(Integer.toString(min) + " – " + max);
            return;
        }
        for (int i = 0; i < pageSize && i + page * pageSize < limit(choice); i++) {
            int n = i + page * pageSize + 1, a = gx + 5 + i % 9 * 18, b = gy + 39 + i / 9 * 18;
            ItemStack s = item(choice, n);
            w.key(a, b, 18, 18, null, 0);
            w.iconIn(s, a, b, 18, ProjectorSkin.faceHeight(18, 0), 14);
            if (w.value(choice) == n || w.at(a, b, 18, 18)) TerminalWindow.outline(a, b, 18, 18, 0xffbe30);
            if (w.at(a, b, 18, 18)) {
                w.note(display(s, choice, n));
                w.note(tr("ui.tierLevel", n));
            }
        }
        if (limit(choice) > pageSize) {
            w.arrow(gx + 5, gy + gh - 19, -1);
            w.arrow(gx + 153, gy + gh - 19, 1);
            w.center(
                (page + 1) + " / " + ((limit(choice) + pageSize - 1) / pageSize),
                gx + 20,
                gy + gh - 16,
                132,
                TerminalWindow.INK);
        }
        w.grip(gx + 171, gy + gh - 1);
    }

    boolean back() {
        if (!open) return false;
        sliding = typing = false;
        if (choice == null || direct) close();
        else choice = null;
        return true;
    }

    boolean click(int mx, int my, int button) {
        if (!open) return false;
        if (choice != null) {
            layout();
            if (!w.at(gx, gy, 172, gh)) return false;
            if (w.at(gx + 151, gy + 3, 18, 18)) {
                close();
                return true;
            }
            if (w.at(gx + 5, gy + 23, 14, 14) || button == 1) return back();
            if (number(choice)) {
                if (button == 0 && w.at(gx + 6, gy + 42, 160, 14)) {
                    sliding = true;
                    typing = false;
                    pending = grab.begin(mx - gx - 6, 10, 150, pending, choice.min, limit(choice));
                    return true;
                }
                if (w.at(gx + 49, gy + 60, 74, 15)) {
                    typing = true;
                    digits = "";
                    return true;
                }
                if (w.at(gx + 6, gy + 81, 77, 17)) {
                    pending = choice.min;
                    commit();
                    return true;
                }
                if (w.at(gx + 86, gy + 81, 80, 17)) {
                    commit();
                    return true;
                }
                if (w.at(gx + 5, gy + 60, 162, 15)) {
                    int d = mx - gx;
                    adjust(d < 29 ? -8 : d < 49 ? -1 : d < 143 ? 1 : 8);
                }
                return true;
            }
            if (limit(choice) > pageSize && my >= gy + gh - 21) {
                if (w.at(gx + 5, gy + gh - 19, 14, 14)) page--;
                if (w.at(gx + 153, gy + gh - 19, 14, 14)) page++;
                layout();
                return true;
            }
            if (w.at(gx + 5, gy + 39, 162, gh - 44)) {
                int n = 1 + pageSize * page + (mx - gx - 5) / 18 + 9 * ((my - gy - 39) / 18);
                if (n <= limit(choice)) {
                    remembered[choice.ordinal()] = n;
                    w.choose(choice, n);
                    choice = null;
                }
            }
            return true;
        }
        if (!w.at(x, y, 182, h)) return false;
        if (w.at(x + 161, y + 3, 18, 18)) {
            close();
            return true;
        }
        int i = (my - y - 22) / 20;
        if (my < y + 22 || i >= rows) return true;
        int dx = mx - x;
        if (dx >= 168) {
            if (button == 0 && options.length > rows && w.at(x + 169, y + 23, 8, track())) {
                scrolling = true;
                start = grab.begin(my - y - 23, thumb(), track() - thumb(), start, 0, options.length - rows);
            }
            return true;
        }
        Option opt = options[i + start];
        if (dx <= 30 || button == 1) w.choose(opt, w.value(opt) > opt.min ? opt.min : remembered[opt.ordinal()]);
        else show(opt);
        return true;
    }

    void scrollbar(int my) {
        start = grab.move(my - y - 23, track() - thumb(), 0, options.length - rows);
    }

    private void adjust(int delta) {
        typing = false;
        pending = Math.max(choice.min, Math.min(limit(choice), pending + delta));
    }

    private void slide(int mx) {
        pending = grab.move(mx - gx - 6, 150, choice.min, limit(choice));
    }

    private void apply() {
        if (choice == null) return;
        // An acknowledgement may still be in flight after a rapid second drag.
        if (pending != (sent < 0 ? w.value(choice) : sent)) {
            w.choose(choice, pending);
            sent = pending;
        }
        remembered[choice.ordinal()] = Math.max(choice.min + 1, pending);
        sliding = typing = false;
    }

    private void commit() {
        apply();
        back();
    }

    boolean type(char c, int code) {
        if (!open || choice == null || !number(choice)) return false;
        if (code == org.lwjgl.input.Keyboard.KEY_ESCAPE) return false;
        if (code == org.lwjgl.input.Keyboard.KEY_RETURN || code == org.lwjgl.input.Keyboard.KEY_NUMPADENTER) {
            commit();
            return true;
        }
        if (code == org.lwjgl.input.Keyboard.KEY_LEFT) {
            adjust(-1);
            return true;
        }
        if (code == org.lwjgl.input.Keyboard.KEY_RIGHT) {
            adjust(1);
            return true;
        }
        if (c >= '0' && c <= '9') {
            if (!typing) {
                typing = true;
                digits = "";
            }
            if (digits.length() < 4) digits += c;
        } else if (code == org.lwjgl.input.Keyboard.KEY_BACK && typing) {
            if (!digits.isEmpty()) digits = digits.substring(0, digits.length() - 1);
        } else return typing;
        pending = Math
            .max(choice.min, Math.min(limit(choice), digits.isEmpty() ? choice.min : Integer.parseInt(digits)));
        return true;
    }

    boolean release(int mx, int my, int button) {
        if (button == 0 && scrolling) {
            scrolling = false;
            scrollbar(my);
            return true;
        }
        if (button != 0 || !sliding) return false;
        sliding = false;
        if (open && choice != null) {
            slide(mx);
            apply();
        }
        return true;
    }

    boolean drag(int mx, int my) {
        if (open && choice != null && sliding) {
            slide(mx);
            return true;
        }
        if (!open || choice != null || !scrolling) return false;
        scrollbar(my);
        return true;
    }

    boolean scroll(int mx, int my, int dir) {
        if (!open) return false;
        if (sliding || scrolling) return true;
        if (choice != null) {
            if (!w.at(gx, gy, 172, gh)) return false;
            if (number(choice)) {
                adjust(dir);
                return true;
            }
            page -= dir;
            layout();
            return true;
        }
        if (!w.at(x, y, 182, h)) return false;
        start = Math.max(0, Math.min(options.length - rows, start - dir));
        return true;
    }
}
