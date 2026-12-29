package io.github.gtterminal;

import static io.github.gtterminal.Panel.tr;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;

import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** A single client marker, independent of the projected structure and its meshes. */
@SideOnly(Side.CLIENT)
final class ConflictGuide {

    private static World world;
    private static int x, y, z, id, meta;
    private static long until;
    private static boolean pinned;

    static void clear() {
        world = null;
        pinned = false;
    }

    static void show(int[] view, int row, boolean keep) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || row < 0 || row >= view[2]) return;
        int i = 3 + row * 6;
        world = mc.theWorld;
        x = view[i];
        y = view[i + 1];
        z = view[i + 2];
        id = view[i + 3];
        meta = view[i + 4];
        pinned = keep;
        until = System.nanoTime() + 60000000000L;
    }

    static void endPreview() {
        if (!pinned) clear();
    }

    static void look() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld != world) return;
        Entity p = mc.thePlayer;
        double dx = x + .5 - p.posX, dz = z + .5 - p.posZ, dy = p.posY + mc.thePlayer.getEyeHeight() - y - .5;
        p.prevRotationYaw = p.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        p.prevRotationPitch = p.rotationPitch = (float) Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
    }

    private static boolean valid() {
        if (world == null) return false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != world || mc.thePlayer == null
            || !mc.thePlayer.isEntityAlive()
            || System.nanoTime() > until
            || world.blockExists(x, y, z)
                && (Block.getIdFromBlock(world.getBlock(x, y, z)) != id || world.getBlockMetadata(x, y, z) != meta)) {
            clear();
            return false;
        }
        return true;
    }

    static String caption() {
        if (!valid()) return null;
        int blocks = (int) Math
            .round(Math.sqrt(Minecraft.getMinecraft().thePlayer.getDistanceSq(x + .5, y + .5, z + .5)));
        return tr("conflict.marker", x, y, z, blocks);
    }

    private static void line(double a, double b, double c, double d, double e, double f) {
        GL11.glVertex3d(a, b, c);
        GL11.glVertex3d(d, e, f);
    }

    private static void box(float width, float r, float g, float b, float alpha, double extent) {
        GL11.glLineWidth(width);
        GL11.glColor4f(r, g, b, alpha);
        GL11.glBegin(GL11.GL_LINES);
        for (int i = -1; i <= 1; i += 2) for (int j = -1; j <= 1; j += 2) {
            double u = i * extent, v = j * extent;
            line(-extent, u, v, extent, u, v);
            line(u, -extent, v, u, extent, v);
            line(u, v, -extent, u, v, extent);
        }
        GL11.glEnd();
    }

    static void draw(float t) {
        Entity eye = Minecraft.getMinecraft().renderViewEntity;
        if (eye == null || !valid()) return;
        double dx = x + .5 - (eye.lastTickPosX + (eye.posX - eye.lastTickPosX) * t);
        double dy = y + .5 - (eye.lastTickPosY + (eye.posY - eye.lastTickPosY) * t);
        double dz = z + .5 - (eye.lastTickPosZ + (eye.posZ - eye.lastTickPosZ) * t);
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        float pulse = (float) (.5 + .5 * Math.sin((System.nanoTime() % 2000000000L) * Math.PI * 2e-9));
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_LINE_BIT);
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(dx, dy, dz);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_LINE_SMOOTH);
            box(7, 1, .10f, .03f, .29f + .19f * pulse, .523);
            box(4, 1, .30f, .06f, .98f, .513);
            box(2, 1, .97f, .66f, 1, .509);
            double size = Math.max(1, Math.min(9, distance / 17));
            GL11.glLineWidth(3);
            GL11.glColor4f(1, .26f, .04f, .95f);
            GL11.glBegin(GL11.GL_LINES);
            double h = .72 + .08 * pulse;
            line(0, h, 0, 0, h + size, 0);
            for (int sign = -1; sign <= 1; sign += 2) {
                line(0, h, 0, .19 * size * sign, h + .26 * size, 0);
                line(0, h, 0, 0, h + .26 * size, .19 * size * sign);
            }
            GL11.glEnd();
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }
}
