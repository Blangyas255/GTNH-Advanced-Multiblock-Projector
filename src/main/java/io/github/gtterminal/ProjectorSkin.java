package io.github.gtterminal;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.util.ResourceLocation;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * Tinted nine-slices from the active resource packs. Gui measurements are
 * logical units, so a change of GUI scale never moves an input region.
 */
@SideOnly(Side.CLIENT)
final class ProjectorSkin {

    private static ResourceLocation mui(String name) {
        return new ResourceLocation("modularui2", "textures/gui/" + name + ".png");
    }

    private static ResourceLocation gt(String name) {
        return new ResourceLocation("gregtech", "textures/gui/" + name + ".png");
    }

    private static final ResourceLocation MAIN = InstalledArtwork.gui("base/background", null),
        BASE = MAIN != null ? MAIN : mui("background/background"),
        SLOT = InstalledArtwork.gui("base/slot", mui("slot/item")), NEXT = InstalledArtwork.gui("widget/right", null),
        TURN = InstalledArtwork.gui("icon/rotation", null),
        REFRESH = cpw.mods.fml.common.Loader.isModLoaded("serverutilities")
            ? new ResourceLocation("serverutilities", "textures/icons/refresh.png")
            : null,
        KEY = InstalledArtwork.gui("widget/button", null), BUTTON = KEY != null ? KEY : mui("widgets/base_button"),
        INSET = mui("background/menu"), ICONS = mui("icons"), LEFT = mui("icons/arrow_left"),
        RIGHT = mui("icons/arrow_right"), HELP = gt("picture/information_round"),
        SETTINGS = InstalledArtwork.gui("icon/io_config/cover_settings", null),
        DISPLAY = mui("background/display_small"), GRIP = mui("icons/cursor_resize_diag");
    static final int GEAR = 0, FILTER = 8, FOLDER = 19, BLOCK = 31, STAR = 32, FIT = 40, MOVE = 41, CHIP = 54, SUN = 62,
        MOON = 63;
    private static final int[] FACE = { 0x9d9da0, 0x3c8527, 0x484848, 0xaa4338, 0x2c2c2c, 0x43912c };
    private static final int[] BEVEL = { 0xababac, 0x639d52, 0x686868, 0xd06b57, 0x59585a, 0x73b460 };
    private static final int[] SHADE = { 0x424244, 0x1d4d13, 0x262626, 0x63291f, 0x3c3c3c, 0x162911 };

    private static void begin(ResourceLocation name, int color) {
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        Minecraft.getMinecraft()
            .getTextureManager()
            .bindTexture(name);
        GL11.glColor4f(1f, 1f, 1f, 1f);
        Tessellator.instance.startDrawingQuads();
        Tessellator.instance.setColorOpaque_I(color);
    }

    private static void quad(double x, double y, double w, double h, double u, double v, double eu, double ev) {
        if (w <= 0 || h <= 0) return;
        Tessellator t = Tessellator.instance;
        t.addVertexWithUV(x, y + h, 0, u, ev);
        t.addVertexWithUV(x + w, y + h, 0, eu, ev);
        t.addVertexWithUV(x + w, y, 0, eu, v);
        t.addVertexWithUV(x, y, 0, u, v);
    }

    private static void end() {
        Tessellator.instance.draw();
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glColor4f(1, 1, 1, 1);
    }

    private static void patch(ResourceLocation source, int x, int y, int w, int h, int sw, int sh, int edge,
        int color) {
        if (w < 1 || h < 1) return;
        begin(source, color);
        double e = Math.min(2.0 * edge / guiScale(), Math.min(w, h) / 2.0);
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) {
            double a = c == 0 ? 0 : c == 1 ? e : w - e, b = r == 0 ? 0 : r == 1 ? e : h - e;
            double u = c == 0 ? 0 : c == 1 ? (double) edge / sw : 1d - (double) edge / sw;
            double v = r == 0 ? 0 : r == 1 ? (double) edge / sh : 1d - (double) edge / sh;
            double u1 = c == 0 ? (double) edge / sw : c == 1 ? 1d - (double) edge / sw : 1d;
            double v1 = r == 0 ? (double) edge / sh : r == 1 ? 1d - (double) edge / sh : 1d;
            quad(x + a, y + b, c == 1 ? w - 2 * e : e, r == 1 ? h - 2 * e : e, u, v, u1, v1);
        }
        end();
    }

    private static void image(ResourceLocation src, double x, double y, int size, int color) {
        begin(src, color);
        quad(x, y, size, size, 0, 0, 1, 1);
        end();
    }

    static void icon(int id, double x, double y, int size, int color) {
        double u = (id % 16) / 16d, v = (id / 16) / 16d;
        begin(ICONS, color);
        quad(x, y, size, size, u, v, u + .0625, v + .0625);
        end();
    }

    // Keep the source pack's shading even when the target tone is lighter.
    private static void grade(int rgb, int source) {
        int r = Math.min(255, ((rgb >> 16 & 255) * 255 + source) / (source * 2));
        int g = Math.min(255, ((rgb >> 8 & 255) * 255 + source) / (source * 2));
        int b = Math.min(255, ((rgb & 255) * 255 + source) / (source * 2));
        Tessellator.instance.setColorOpaque_I(r << 16 | g << 8 | b);
    }

    private static void beginTint(ResourceLocation texture) {
        GL11.glPushAttrib(GL11.GL_TEXTURE_BIT | GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_COLOR_BUFFER_BIT);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_COMBINE_RGB, GL11.GL_MODULATE);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE0_RGB, GL11.GL_TEXTURE);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_SOURCE1_RGB, GL13.GL_PRIMARY_COLOR);
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE, 2);
        begin(texture, 0xffffff);
    }

    private static void endTint() {
        end();
        GL11.glPopAttrib();
    }

    // Convert the two-pixel rule to GUI coordinates.
    static int guiScale() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen == null || mc.currentScreen.width < 1) return 1;
        return Math.max(1, Math.round((float) mc.displayWidth / mc.currentScreen.width));
    }

    /** Slice an atlas without stretching the upper or lower bevel. */
    private static void frame(ResourceLocation tex, double x, double y, double w, double h, int sw, int sh, int edge,
        int pad, int primary, int line, int shadow, int grey, int dark, int depth, boolean flat) {
        if (w < 3 || h < 3) return;
        double u = (double) pad / sw, v = (double) pad / sh, du = (double) (pad + edge) / sw,
            dv = (double) (pad + edge) / sh;
        double d = flat ? 0 : Math.min(depth, h - 3);
        beginTint(tex);
        grade(primary, grey);
        quad(x + 1, y + 1, w - 2, h - 2 - d, du, dv, 1 - du, 1 - dv);
        grade(line, 255);
        quad(x, y, w - 1, 1, u, v, 1 - du, dv);
        quad(x, y + 1, 1, h - d - 2, u, dv, du, 1 - dv);
        // Span both corners: the side strips stop one row above this bevel.
        // Insetting the left endpoint exposed a single black (or hover) pixel.
        quad(x, y + h - 1 - d, w, 1, du, v, 1 - du, dv);
        quad(x + w - 1, y, 1, h - 1 - d, u, dv, du, 1 - dv);
        if (d > 0) {
            grade(shadow, dark);
            quad(x, y + h - d, w, d, du, 1 - dv, 1 - du, 1 - v);
        }
        endTint();
    }

    static void window(int x, int y, int w, int h) {
        TerminalWindow.fill(x, y, w, h, 0x333537);
        double rim = 2.0 / guiScale();
        frame(
            BASE,
            x + rim,
            y + rim,
            w - 2 * rim,
            h - 2 * rim,
            MAIN == null ? 176 : 16,
            MAIN == null ? 166 : 16,
            MAIN == null ? 3 : 2,
            MAIN == null ? 0 : 2,
            0xc6c6c6,
            0xd4d4d4,
            0x696969,
            198,
            85,
            2,
            false);
    }

    static void tab(int x, int y, boolean active) {
        // GTO uses the same square panel bevel as the body. Only the
        // selected tab continues through the top rule of the window.
        int w = TerminalLayout.TAB_WIDTH, h = TerminalLayout.tabHeight(active);
        TerminalWindow.fill(x, y, w, h + (active ? 1 : 0), 0x333537);
        double rim = 2.0 / guiScale();
        frame(
            BASE,
            x + rim,
            y + rim,
            w - 2 * rim,
            active ? h + 2 - rim : h - 2 * rim,
            MAIN == null ? 176 : 16,
            MAIN == null ? 166 : 16,
            MAIN == null ? 3 : 2,
            MAIN == null ? 0 : 2,
            active ? 0xc6c6c6 : 0xa8a8a8,
            active ? 0xd4d4d4 : 0xbdbdbd,
            0x696969,
            198,
            85,
            2,
            active);
        if (active) TerminalWindow.fill(x + 2, y + h + 1, w - 4, 1, 0xc6c6c6);
    }

    static void track(int x, int y, int w, int h) {
        // Slice the current pack's recessed item slot along the long axis.
        patch(SLOT, x, y, w, h, 18, 18, 1, 0xffffff);
    }

    static void field(int x, int y, int w, int h) {
        TerminalWindow.fill(x, y, w, h, 0x8b8b8b);
        begin(INSET, 0xf4f4f4);
        quad(x + 1, y + 1, w - 2, h - 2, .25, .25, .75, .75);
        end();
    }

    static void slot(int x, int y) {
        image(SLOT, x, y, 18, 0xffffff);
    }

    static void grip(int x, int y) {
        image(GRIP, x - 9, y - 9, 8, 0xeeeef0);
    }

    static int faceHeight(int h, int style) {
        return TerminalLayout.faceHeight(h, style);
    }

    static void button(int x, int y, int w, int h, int style, boolean hot) {
        if (w < 5 || h < 5) {
            patch(BUTTON, x, y, w, h, KEY == null ? 18 : 32, KEY == null ? 18 : 32, 1, 0xffffff);
            return;
        }
        int id = Math.min(FACE.length - 1, Math.max(0, style));
        TerminalWindow.fill(x, y, w, h, hot ? 0xffbd37 : id == 4 ? 0x3c3c3c : id == 0 || id == 5 ? 0x232425 : 0x292a2b);
        double rim = hot ? 1 : 2.0 / guiScale();
        frame(
            BUTTON,
            x + rim,
            y + rim,
            w - 2 * rim,
            h - 2 * rim,
            KEY == null ? 18 : 32,
            KEY == null ? 18 : 32,
            1,
            KEY == null ? 0 : 1,
            FACE[id],
            BEVEL[id],
            SHADE[id],
            139,
            55,
            2,
            id >= 4);
    }

    static void buttonIcon(int id, int x, int y, int w, int h, int size, int color) {
        icon(id, x + (w - size) * .5, y + (faceHeight(h, 0) - size) * .5, size, color);
    }

    static void rotate(int x, int y, int color) {
        if (TURN != null) image(TURN, x, y, 10, color);
        else if (REFRESH != null) image(REFRESH, x, y, 10, 0xffffff);
        else arrow(x - 2, y - 1, 1);
    }

    static void tierArrow(int x, int y) {
        if (NEXT == null) {
            arrow(x, y, 1);
            return;
        }
        image(NEXT, x + 5, y + 4, 4, 0x4b4b4b);
    }

    static void arrow(int x, int y, int dir) {
        image(dir < 0 ? LEFT : RIGHT, x + 2, y + (faceHeight(14, 0) - 10) * .5, 10, 0x242629);
    }

    static void gear(int x, int y) {
        if (SETTINGS != null) image(SETTINGS, x + 2, y + 1, 10, 0x656565);
        else buttonIcon(GEAR, x, y, 14, 14, 10, 0x242629);
    }

    static void help(int x, int y) {
        image(HELP, x + 1, y, 12, 0x81d8ca);
    }
}
