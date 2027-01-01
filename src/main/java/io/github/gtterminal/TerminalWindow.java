package io.github.gtterminal;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Small pixel controls shared by the settings, plan and preview. All state changes go to TerminalMenu. */
@SideOnly(Side.CLIENT)
abstract class TerminalWindow extends GuiContainer {

    static final int INK = 0x222222, GREY = 0x505050, LIGHT = 0xc6c6c6, GREEN = 0x287418, RED = 0xaa1914;
    final TerminalMenu menu;
    int mouseX, mouseY;
    private boolean pointerMoved;
    private String feedback;
    private long feedbackUntil;

    final void flash(String message) {
        feedback = message;
        feedbackUntil = System.nanoTime() + 3200000000L;
    }

    final List<String> tip = new ArrayList<>();

    TerminalWindow(TerminalMenu menu) {
        super(menu);
        this.menu = menu;
    }

    boolean coversPanels() {
        return true;
    }

    final int value(Option o) {
        return menu.values[o.ordinal()];
    }

    final void send(int id) {
        mc.playerController.sendEnchantPacket(menu.windowId, id);
    }

    final void choose(Option o, int level) {
        if (!o.numeric() || o.clamp(level, menu.ultimate) != level) return;
        send(TierChoice.PICK + o.ordinal());
        send(TierChoice.PAGE + level / TierChoice.BASE);
        send(TierChoice.APPLY + level % TierChoice.BASE);
    }

    final void step(Option o, int direction) {
        if (o == Option.MASTER && isCtrlKeyDown()) send(direction > 0 ? TerminalMenu.MORE : TerminalMenu.LESS);
        else if (o.ordinal() * 5 >= Option.RESET) choose(
            o,
            o.change(value(o), isShiftKeyDown() ? (direction > 0 ? 4 : 0) : (direction > 0 ? 3 : 1), menu.ultimate));
        else send(o.ordinal() * 5 + (isShiftKeyDown() ? (direction > 0 ? 4 : 0) : (direction > 0 ? 3 : 1)));
    }

    final void mode(int n) {
        send(TerminalMenu.MODE + (value(Option.MODE) == n ? 0 : n));
    }

    final void begin(int mx, int my) {
        // Minecraft centers the mouse while switching from a world projection.
        // Do not cover the variant palette with a tooltip until the pointer moves.
        if (Math.abs(mx - width / 2) > 1 || Math.abs(my - height / 2) > 1) pointerMoved = true;
        mouseX = mx;
        mouseY = my;
        tip.clear();
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glColor4f(1, 1, 1, 1);
    }

    final void end() {
        if (feedback != null && System.nanoTime() < feedbackUntil) {
            int span = Math.min(width - 12, Math.max(100, measure(feedback) + 16)), start = (width - span) / 2;
            fill(start, 1, span, 14, 0x171b1e);
            outline(start, 1, span, 14, 0xa4a7a9);
            label(feedback, start, 1, span, 14, 0xe6f8e1);
        }
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glColor4f(1, 1, 1, 1);
    }

    final void note(String text) {
        if (text == null || text.isEmpty()) return;
        for (Object line : fontRendererObj.listFormattedStringToWidth(text, Math.min(190, width - 26)))
            tip.add((String) line);
    }

    @Override
    protected void drawGuiContainerForegroundLayer(int mx, int my) {
        if (pointerMoved && !tip.isEmpty()) {
            GL11.glPushMatrix();
            try {
                GL11.glTranslatef(-guiLeft, -guiTop, 0);
                func_146283_a(tip, mx, my);
            } finally {
                GL11.glPopMatrix();
            }
        }
    }

    final boolean at(int x, int y, int w, int h) {
        return mouseX >= x && mouseY >= y && mouseX < x + w && mouseY < y + h;
    }

    // The game's renderer owns both measurement and drawing, including any
    // installed font mod and resource pack. Long labels elide instead of shrinking.
    final int measure(String s) {
        return fontRendererObj.getStringWidth(s);
    }

    final String head(String s, int width) {
        if (width < 1 || s.isEmpty()) return "";
        if (measure(s) <= width) return s;
        String r = fontRendererObj.trimStringToWidth(s, width);
        int n = r.length();
        if (n > 0 && (r.charAt(n - 1) == '§' || Character.isHighSurrogate(r.charAt(n - 1)))) n--;
        return r.substring(0, n);
    }

    final String clip(String s, int width) {
        if (width <= 0) return "";
        if (measure(s) <= width) return s;
        String suffix = measure("…") > 0 ? "…" : "..";
        if (measure(suffix) > width) return head(s, width);
        String prefix = head(s, width - measure(suffix));
        while (!prefix.isEmpty() && measure(prefix + suffix) > width) {
            int n = prefix.offsetByCodePoints(prefix.length(), -1);
            if (n > 0 && prefix.charAt(n - 1) == '§') n--;
            prefix = prefix.substring(0, n);
        }
        return prefix + suffix;
    }

    // Boxes have a defined text area independent of the mouse hit rectangle.
    // Translate in physical pixels, so a half GUI unit still lands on a sharp pixel at 2x.
    final void label(String s, int x, int y, int w, int h, int color) {
        caption(s, x, y, w, h, TerminalLayout.insetForLabel(w), color);
    }

    final void left(String s, int x, int y, int w, int h, int color) {
        caption(s, x, y, w, h, 0, color, true);
    }

    // Field coordinates include the bevel. Leave the same inset at both ends,
    // independent of the text length and of the surrounding mouse target.
    final void fieldText(String s, int x, int y, int w, int h, int color) {
        int inset = TerminalLayout.FIELD_PAD;
        left(s, x + inset, y, w - 2 * inset, h, color);
    }

    private void caption(String s, int x, int y, int w, int h, int pad, int color) {
        caption(s, x, y, w, h, pad, color, false);
    }

    private void caption(String s, int x, int y, int w, int h, int pad, int color, boolean leftAligned) {
        caption(s, x, y, w, h, pad, color, leftAligned, false);
    }

    private void caption(String s, int x, int y, int w, int h, int pad, int color, boolean leftAligned,
        boolean compact) {
        if (s == null || s.isEmpty() || w <= pad * 2 || h < 1) return;
        int fh = Math.max(1, fontRendererObj.FONT_HEIGHT);
        float scale = TerminalLayout.captionScale(h, fh, compact);
        String visible = clip(s, (int) ((w - pad * 2) / scale));
        if (visible.isEmpty()) {
            if (at(x, y, w, h)) note(s);
            return;
        }
        int pixels = Math.max(1, Math.round(mc.displayWidth / (float) Math.max(1, width)));
        boolean wide = false, wideLast = false;
        for (int i = 0; i < visible.length(); i++) {
            char c = visible.charAt(i);
            if (c == '\u00a7') {
                i++;
                continue;
            }
            wideLast = c >= 0x2e80;
            wide |= wideLast;
        }
        float px = leftAligned ? x : x + TerminalLayout.textX(w, measure(visible), scale, fh, pixels, wideLast);
        float py = y + TerminalLayout.textY(h, scale, fh, pixels, wide, fontRendererObj.getUnicodeFlag());
        if (scale == 1f && px == (int) px && py == (int) py)
            fontRendererObj.drawString(visible, (int) px, (int) py, color);
        else {
            GL11.glPushMatrix();
            try {
                GL11.glTranslatef(px, py, 0);
                GL11.glScalef(scale, scale, 1);
                fontRendererObj.drawString(visible, 0, 0, color);
            } finally {
                GL11.glPopMatrix();
            }
        }
        if (!s.equals(visible) && at(x, y, w, h)) note(s);
    }

    final void tight(String s, int x, int y, int w, int h, int color) {
        caption(s, x, y, w, h, 2, color, false, true);
    }

    final void fitted(String s, int x, int y, int width, int color) {
        caption(s, x, y, width, 9, 0, color, false, true);
    }

    final void center(String s, int x, int y, int w, int color) {
        caption(s, x, y, w, 9, Math.min(2, TerminalLayout.insetForLabel(w)), color);
    }

    static void fill(int x, int y, int w, int h, int rgb) {
        drawRect(x, y, x + w, y + h, 0xff000000 | rgb);
    }

    static void outline(int x, int y, int w, int h, int rgb) {
        boolean dark = (rgb & 0x808080) == 0;
        int scale = dark ? ProjectorSkin.guiScale() : 1;
        int edge = dark ? 2 : 1;
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(x, y, 0);
            GL11.glScalef(1f / scale, 1f / scale, 1);
            int width = w * scale, height = h * scale;
            fill(0, 0, width, edge, rgb);
            fill(0, height - edge, width, edge, rgb);
            fill(0, 0, edge, height, rgb);
            fill(width - edge, 0, edge, height, rgb);
        } finally {
            GL11.glPopMatrix();
        }
    }

    static void card(int x, int y, int w, int h) {
        ProjectorSkin.window(x, y, w, h);
    }

    static void grip(int x, int y) {
        ProjectorSkin.grip(x, y);
    }

    static void inset(int x, int y, int w, int h) {
        ProjectorSkin.field(x, y, w, h);
    }

    final boolean key(int x, int y, int w, int h, String label) {
        return key(x, y, w, h, label, 0);
    }

    final boolean key(int x, int y, int w, int h, String label, int style) {
        boolean hot = at(x, y, w, h);
        ProjectorSkin.button(x, y, w, h, style, hot);
        if (label != null) caption(
            label,
            x,
            y,
            w,
            ProjectorSkin.faceHeight(h, style),
            TerminalLayout.insetForLabel(w),
            style == 0 ? INK : 0xffffff,
            false,
            true);
        return hot;
    }

    final void scrollBar(int x, int y, int length, int thumb, int top) {
        ProjectorSkin.track(x, y, 8, length);
        if (thumb > 0 && thumb < length) key(x, y + top, 8, thumb, null);
    }

    final void sliderBar(int x, int y, int travel, int offset, boolean active) {
        ProjectorSkin.track(x, y + 3, travel + 10, 7);
        if (offset > 0) fill(x + 1, y + 4, offset + 3, 5, 0x59854b);
        key(x + offset, y, 10, 14, null, active ? 1 : 0);
    }

    final boolean arrow(int x, int y, int dir) {
        boolean hot = key(x, y, 14, 14, null);
        ProjectorSkin.arrow(x, y, dir);
        return hot;
    }

    final boolean toggle(int x, int y, boolean on) {
        boolean hot = at(x, y, 24, 10);
        ProjectorSkin.button(x, y, 24, 10, on ? 5 : 4, hot);
        caption(on ? "I" : "○", x + (on ? 0 : 12), y, 12, 10, 1, on ? 0xe3e3e5 : 0x96989a);
        return hot;
    }

    static void gear(int x, int y) {
        ProjectorSkin.gear(x, y);
    }

    static void fitModel(int x, int y) {
        ProjectorSkin.buttonIcon(ProjectorSkin.FIT, x, y, 14, 14, 10, INK);
    }

    static void cabinet(int x, int y) {
        ProjectorSkin.buttonIcon(ProjectorSkin.FOLDER, x, y, 14, 14, 10, INK);
    }

    static void lamp(int x, int y, boolean active) {
        ProjectorSkin
            .buttonIcon(active ? ProjectorSkin.SUN : ProjectorSkin.MOON, x, y, 14, 14, 10, active ? 0xfff1a0 : INK);
    }

    final void tablet(int x, int y, boolean active) {
        iconIn(new ItemStack(AdvancedTerminal.ultimate), x, y, TerminalLayout.TAB_WIDTH, active ? 22 : 20, 16);
    }

    final void iconIn(ItemStack stack, int x, int y, int w, int h, int side) {
        int pixels = Math.max(1, Math.round(mc.displayWidth / (float) Math.max(1, width)));
        float dx = TerminalLayout.snap((w - side) * .5f, pixels);
        float dy = TerminalLayout.snap((h - side) * .5f, pixels);
        if (side == 16 && dx == (int) dx && dy == (int) dy) {
            icon(stack, x + (int) dx, y + (int) dy);
            return;
        }
        GL11.glPushMatrix();
        try {
            GL11.glTranslatef(x + dx, y + dy, 0);
            GL11.glScalef(side / 16f, side / 16f, 1);
            icon(stack, 0, 0);
        } finally {
            GL11.glPopMatrix();
        }
    }

    final void icon(ItemStack stack, int x, int y) {
        if (stack == null) {
            center("?", x, y + 4, 16, GREY);
            return;
        }
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            GL11.glColor4f(1, 1, 1, 1);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            RenderHelper.enableGUIStandardItemLighting();
            itemRender.renderItemAndEffectIntoGUI(fontRendererObj, mc.getTextureManager(), stack, x, y);
        } finally {
            RenderHelper.disableStandardItemLighting();
            GL11.glPopAttrib();
        }
    }

    final void slot(ItemStack stack, int x, int y, int count, boolean selected) {
        ProjectorSkin.slot(x, y);
        icon(stack, x + 1, y + 1);
        if (count > 1) {
            String qty = count > 99999 ? (count / 1000) + "k" : Integer.toString(count);
            float scale = Math.min(1f, 14f / Math.max(1, fontRendererObj.getStringWidth(qty) + 1));
            scale = Math.min(scale, 8f / Math.max(1, fontRendererObj.FONT_HEIGHT));
            GL11.glPushMatrix();
            GL11.glTranslatef(x + 16, y + 16, 0);
            GL11.glScalef(scale, scale, 1);
            fontRendererObj.drawStringWithShadow(
                qty,
                -fontRendererObj.getStringWidth(qty),
                1 - fontRendererObj.FONT_HEIGHT,
                0xffffff);
            GL11.glPopMatrix();
        }
        if (selected || at(x, y, 18, 18)) outline(x, y, 18, 18, 0xffbe30);
    }
}
