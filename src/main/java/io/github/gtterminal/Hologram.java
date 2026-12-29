package io.github.gtterminal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.event.world.WorldEvent;

import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.structurelib.ConfigurationHandler;
import com.gtnewhorizon.structurelib.IStructureCompat;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** One large preview at a time. All mutations, including GL resource disposal, run on the client thread. */
@SideOnly(Side.CLIENT)
public final class Hologram {

    private static final int MAX_SECTIONS = 8192, MAX_HINTS = 262144;
    private static final int LISTS = 128, MAX_DETAIL = 96, MAX_OUTLINES = 640;
    private static final int MAX_QUADS = 24576, MAX_COMPILES = 3;
    private static final long COMPILE_NANOS = 1500000L;
    private static final int[] DX = { 0, 0, 0, 0, -1, 1 };
    private static final int[] DY = { -1, 1, 0, 0, 0, 0 };
    private static final int[] DZ = { 0, 0, -1, 1, 0, 0 };
    // Corners are encoded as x + 2*y + 4*z. Outward winding permits back-face culling.
    private static final int[][] CORNERS = { { 4, 0, 1, 5 }, { 2, 6, 7, 3 }, { 0, 2, 3, 1 }, { 5, 7, 6, 4 },
        { 4, 6, 2, 0 }, { 1, 3, 7, 5 } };
    private static final Comparator<Section> NEAREST = Comparator.comparingDouble(s -> s.distance);
    private static Scene active;

    public static void reset(World world) {
        clear();
        if (world != null && world.isRemote) active = new Scene(world);
    }

    static void move(int x, int y, int z, BlueprintGeometry matrix) {
        if (active == null) return;
        if (active.matrix != matrix) {
            active.matrix = matrix;
            matrix.put(active.transform);
        }
        active.tx = x;
        active.ty = y;
        active.tz = z;
        active.expires = active.world.getTotalWorldTime() + 600;
    }

    public static void add(World world, int x, int y, int z, IIcon[] icons, short[] rgba) {
        add(world, x, y, z, icons, rgba, false);
    }

    static void add(World world, int x, int y, int z, IIcon[] icons, short[] rgba, boolean plate) {
        Scene scene = active;
        if (scene == null || scene.world != world || scene.finished || icons == null || icons.length == 0) return;
        scene.add(x, y, z, icons, rgba, plate);
    }

    public static void finish() {
        if (active == null || active.finished) return;
        active.finished = true;
        active.expires = active.world.getTotalWorldTime() + ConfigurationHandler.INSTANCE.getHintLifespan();
    }

    public static void clear() {
        TemplateLibrary.stopProjection();
        Scene scene = active;
        active = null;
        if (scene != null && scene.base > 0) GL11.glDeleteLists(scene.base, LISTS);
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload event) {
        if (event.world.isRemote) {
            ConflictGuide.clear();
            Blueprint.latest = null;
            TemplateLibrary.clear();
            if (active != null && event.world == active.world) clear();
        }
    }

    @SubscribeEvent
    public void restitch(TextureStitchEvent.Pre event) {
        // The vertex buffers contain UVs into the old atlas.
        if (event.map.getTextureType() == 0) {
            TemplateLibrary.clear();
            clear();
        }
    }

    @SubscribeEvent
    public void scroll(net.minecraftforge.client.event.MouseEvent event) {
        if (event.dwheel != 0 && net.minecraft.client.gui.GuiScreen.isShiftKeyDown()
            && TemplateLibrary.rotate(event.dwheel > 0 ? 1 : -1)) event.setCanceled(true);
    }

    @SubscribeEvent
    public void hud(net.minecraftforge.client.event.RenderGameOverlayEvent.Text event) {
        String obstruction = ConflictGuide.caption();
        if (obstruction != null && Minecraft.getMinecraft().currentScreen == null) event.left.add(obstruction);
        String status = TemplateLibrary.caption();
        if (status != null && Minecraft.getMinecraft().currentScreen == null) {
            event.left.add(status);
            String hint = TemplateLibrary.help();
            if (hint != null) event.left.add(hint);
        }
    }

    @SubscribeEvent(priority = cpw.mods.fml.common.eventhandler.EventPriority.LOWEST)
    public void outline(RenderWorldLastEvent event) {
        ConflictGuide.draw(event.partialTicks);
    }

    @SubscribeEvent
    public void render(RenderWorldLastEvent event) {
        Scene scene = active;
        if (scene == null) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld != scene.world || scene.world.getTotalWorldTime() >= scene.expires) {
            clear();
            return;
        }
        if (mc.currentScreen instanceof PreviewScreen && TemplateLibrary.armed()) return;
        TemplateLibrary.followPointer(mc);
        if (active != scene) return;
        Entity eye = mc.renderViewEntity;
        if (eye == null || scene.count == 0) return;
        double x = eye.lastTickPosX + (eye.posX - eye.lastTickPosX) * event.partialTicks;
        double y = eye.lastTickPosY + (eye.posY - eye.lastTickPosY) * event.partialTicks;
        double z = eye.lastTickPosZ + (eye.posZ - eye.lastTickPosZ) * event.partialTicks;
        x -= scene.tx;
        y -= scene.ty;
        z -= scene.tz;
        if (!scene.select(x, y, z)) return;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_POLYGON_BIT
                | GL11.GL_LINE_BIT);
        GL11.glPushMatrix();
        try {
            // Keep both vertex and matrix magnitudes small at distant world coordinates.
            if (scene.matrix == BlueprintGeometry.ID) GL11.glTranslated(scene.ox - x, scene.oy - y, scene.oz - z);
            else {
                BlueprintGeometry m = scene.matrix;
                GL11.glTranslated(
                    m.x(scene.ox, scene.oy, scene.oz) - x,
                    m.y(scene.ox, scene.oy, scene.oz) - y,
                    m.z(scene.ox, scene.oy, scene.oz) - z);
                GL11.glMultMatrix(scene.transform);
            }
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(scene.matrix.det < 0 ? GL11.GL_FRONT : GL11.GL_BACK);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            mc.getTextureManager()
                .bindTexture(TextureMap.locationBlocksTexture);
            scene.draw();
        } catch (RuntimeException ex) {
            clear();
            Logger.getLogger("gtterminal")
                .log(Level.WARNING, "Discarding an invalid hologram", ex);
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    private static final class Scene {

        final World world;
        final Map<Long, Section> sections = new HashMap<>();
        final ArrayList<Section> visible = new ArrayList<>();
        final Section[] cache = new Section[LISTS];
        final IdentityHashMap<IIcon, Boolean> textures = new IdentityHashMap<>();
        final IStructureCompat compat;
        final Box bounds = new Box();
        final int alpha;
        BlueprintGeometry matrix = BlueprintGeometry.ID;
        final java.nio.FloatBuffer transform = org.lwjgl.BufferUtils.createFloatBuffer(16);
        int tx, ty, tz;
        int ox, oy, oz, count, cursor, frame, base = -1;
        boolean finished;
        long expires;

        Scene(World world) {
            this.world = world;
            expires = world.getTotalWorldTime() + 600;
            // StructureLib uses ONE_MINUS_SRC_ALPHA for the source and SRC_ALPHA for the destination.
            // Reverse the configured transparency for conventional blending with atlas textures.
            alpha = 255 - ConfigurationHandler.INSTANCE.getHintTransparency();
            ModContainer mod = Loader.instance()
                .getIndexedModList()
                .get("structurecompat");
            Object instance = mod == null ? null : mod.getMod();
            compat = instance instanceof IStructureCompat ? (IStructureCompat) instance : null;
        }

        // One key per 8x8x8 tile; handles negative coordinates and the full vanilla world border.
        static long key(int x, int y, int z) {
            return ((x >> 3 & 0xFFFFFFL) << 40) | ((z >> 3 & 0xFFFFFFL) << 16) | (y >> 3 & 0xFFFFL);
        }

        void add(int x, int y, int z, IIcon[] icons, short[] rgba, boolean plate) {
            if (count == 0) {
                ox = x;
                oy = y;
                oz = z;
            }
            bounds.include(x, y, z);
            if (count >= MAX_HINTS) return;
            long key = key(x, y, z);
            Section section = sections.get(key);
            if (section == null) {
                if (sections.size() >= MAX_SECTIONS) return;
                section = new Section(x & ~7, y & ~7, z & ~7);
                sections.put(key, section);
                for (int side = 0; side < 6; side++) {
                    Section other = sections.get(key(x + 8 * DX[side], y + 8 * DY[side], z + 8 * DZ[side]));
                    if (other == null) continue;
                    section.next[side] = other;
                    other.next[side ^ 1] = section;
                }
            }
            int i = index(x, y, z);
            if (section.icons[i] == null) count++;
            if ((count & 511) == 0) expires = world.getTotalWorldTime() + 600;
            section.include(x, y, z);
            section.icons[i] = icons;
            if (plate && section.plates == null) section.plates = new java.util.BitSet();
            if (section.plates != null) section.plates.set(i, plate);
            section.rgb[i] = rgba == null || rgba.length < 3 ? 0xffffff
                : (rgba[0] & 255) << 16 | (rgba[1] & 255) << 8 | (rgba[2] & 255);
            section.dirty = true;
            for (int side = 0; side < 6; side++) {
                Section other = section.next[side];
                if (other != null && outside((x & 7) + DX[side], (y & 7) + DY[side], (z & 7) + DZ[side]))
                    other.dirty = true;
            }
            if (compat != null && textures.size() < 256)
                for (IIcon icon : icons) if (icon != null) textures.put(icon, Boolean.TRUE);
        }

        boolean select(double x, double y, double z) {
            Frustrum view = new Frustrum();
            view.setPosition(x, y, z);
            if (!bounds.visible(view, matrix)) return false;
            visible.clear();
            for (Section s : sections.values()) {
                int a = s.x + 4, b = s.y + 4, c = s.z + 4;
                double dx = matrix.x(a, b, c) + matrix.dx - x, dy = matrix.y(a, b, c) + matrix.dy - y,
                    dz = matrix.z(a, b, c) + matrix.dz - z;
                s.distance = dx * dx + dy * dy + dz * dz;
                if (s.distance <= 288 * 288 && s.visible(view, matrix)) visible.add(s);
            }
            visible.sort(NEAREST);
            return true;
        }

        // Evict only unselected tiles. Reusing a GL name replaces the list and bounds GPU usage.
        void compile(Section s) {
            if (s.slot < 0) {
                while (cache[cursor] != null && cache[cursor].selected == frame) cursor = (cursor + 1) % LISTS;
                if (cache[cursor] != null) cache[cursor].slot = -1;
                cache[cursor] = s;
                s.slot = cursor;
                cursor = (cursor + 1) % LISTS;
            }
            GL11.glNewList(base + s.slot, GL11.GL_COMPILE);
            try {
                s.quads = s.mesh(this);
                s.dirty = false;
            } finally {
                GL11.glEndList();
            }
        }

        void draw() {
            if (base < 0) base = GL11.glGenLists(LISTS);
            if (compat != null) for (IIcon texture : textures.keySet()) compat.markTextureUsed(texture);
            frame++;
            int detail = Math.min(visible.size(), base > 0 ? MAX_DETAIL : 6);
            while (detail > 0 && visible.get(detail - 1).distance > 80 * 80) detail--;
            int quads = 0, compiled = 0;
            long deadline = System.nanoTime() + COMPILE_NANOS;
            for (int i = 0; i < detail; i++) {
                Section s = visible.get(i);
                if (quads >= MAX_QUADS) {
                    detail = i;
                    break;
                }
                s.selected = frame;
                if (base > 0 && (s.slot < 0 || s.dirty)
                    && compiled < MAX_COMPILES
                    && (compiled == 0 || System.nanoTime() < deadline)) {
                    compile(s);
                    compiled++;
                }
                if (s.slot >= 0) quads += s.quads;
            }
            // Painter's order by section only. No per-hint sorting or particle creation.
            for (int i = detail - 1; i >= 0; i--) {
                Section s = visible.get(i);
                if (base <= 0) s.mesh(this);
                else if (s.slot >= 0 && s.quads != 0) GL11.glCallList(base + s.slot);
            }
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glLineWidth(1f);
            Tessellator t = Tessellator.instance;
            t.startDrawing(GL11.GL_LINES);
            try {
                // Sample the entire depth range if necessary: even the last ring of the
                // Forge of Gods should have a silhouette when viewed from the controller.
                int candidates = visible.size() - detail;
                for (int i = 0; i < detail; i++) if (base > 0 && visible.get(i).slot < 0) candidates++;
                int samples = Math.min(candidates, MAX_OUTLINES);
                int error = 0;
                for (int i = 0; i < visible.size(); i++) {
                    Section s = visible.get(i);
                    if (i < detail && (base <= 0 || s.slot >= 0)) continue;
                    error += samples;
                    if (error < candidates) continue;
                    error -= candidates;
                    t.setColorRGBA(88, 215, 248, s.distance > 80 * 80 ? 134 : 78);
                    s.lines(t, ox, oy, oz);
                }
                t.setColorRGBA(106, 240, 255, 190);
                bounds.lines(t, ox, oy, oz);
            } finally {
                t.draw();
            }
        }
    }

    private static int index(int x, int y, int z) {
        return (x & 7) | (y & 7) << 3 | (z & 7) << 6;
    }

    private static boolean outside(int x, int y, int z) {
        return ((x | y | z) & ~7) != 0;
    }

    private static final class Section extends Box {

        final int x, y, z;
        final IIcon[][] icons = new IIcon[512][];
        final int[] rgb = new int[512];
        java.util.BitSet plates;
        final Section[] next = new Section[6];
        double distance;
        int slot = -1, selected, quads;
        boolean dirty;

        Section(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        int mesh(Scene scene) {
            Tessellator t = Tessellator.instance;
            int faces = 0;
            t.startDrawingQuads();
            try {
                t.setBrightness(0xf000f0);
                for (int i = 0; i < 512; i++) {
                    IIcon[] cell = icons[i];
                    if (cell == null) continue;
                    int a = i & 7, b = (i >> 3) & 7, c = i >> 6;
                    boolean thin = plates != null && plates.get(i);
                    t.setColorRGBA_I(rgb[i], scene.alpha);
                    for (int side = 0; side < 6 && side < cell.length; side++) {
                        IIcon icon = cell[side];
                        if (icon == null) continue;
                        int j = a + DX[side], k = b + DY[side], l = c + DZ[side];
                        Section other = outside(j, k, l) ? next[side] : this;
                        if (other != null && other.icons[index(j, k, l)] != null) continue;
                        double u = icon.getMinU(), v = icon.getMinV(), u1 = icon.getMaxU(), v1 = icon.getMaxV();
                        t.setNormal(DX[side], DY[side], DZ[side]);
                        for (int n = 0; n < 4; n++) {
                            int corner = CORNERS[side][n];
                            t.addVertexWithUV(
                                x + a - scene.ox + ((corner & 1) == 0 ? .035 : .965),
                                y + b - scene.oy + ((corner & 2) == 0 ? .035 : thin ? .1875 : .965),
                                z + c - scene.oz + ((corner & 4) == 0 ? .035 : .965),
                                (n < 2) != (side >= 2) ? u : u1,
                                (n == 0 || n == 3) != (side == 1) ? v1 : v);
                        }
                        faces++;
                    }
                }
            } finally {
                t.draw();
            }
            return faces;
        }
    }

    private static class Box {

        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;

        void include(int x, int y, int z) {
            x0 = Math.min(x, x0);
            y0 = Math.min(y, y0);
            z0 = Math.min(z, z0);
            x1 = Math.max(x + 1, x1);
            y1 = Math.max(y + 1, y1);
            z1 = Math.max(z + 1, z1);
        }

        boolean visible(Frustrum view, BlueprintGeometry m) {
            if (m == BlueprintGeometry.ID) return view.isBoxInFrustum(x0, y0, z0, x1, y1, z1);
            int a = m.x(x0, y0, z0) + m.dx, b = m.y(x0, y0, z0) + m.dy, c = m.z(x0, y0, z0) + m.dz;
            int d = m.x(x1, y1, z1) + m.dx, e = m.y(x1, y1, z1) + m.dy, f = m.z(x1, y1, z1) + m.dz;
            return view.isBoxInFrustum(
                Math.min(a, d),
                Math.min(b, e),
                Math.min(c, f),
                Math.max(a, d),
                Math.max(b, e),
                Math.max(c, f));
        }

        void lines(Tessellator t, int ox, int oy, int oz) {
            for (int corner = 0; corner < 8; corner++) {
                int x = ((corner & 1) == 0 ? x0 : x1) - ox;
                int y = ((corner & 2) == 0 ? y0 : y1) - oy;
                int z = ((corner & 4) == 0 ? z0 : z1) - oz;
                if ((corner & 1) == 0) {
                    t.addVertex(x, y, z);
                    t.addVertex(x1 - ox, y, z);
                }
                if ((corner & 2) == 0) {
                    t.addVertex(x, y, z);
                    t.addVertex(x, y1 - oy, z);
                }
                if ((corner & 4) == 0) {
                    t.addVertex(x, y, z);
                    t.addVertex(x, y, z1 - oz);
                }
            }
        }
    }
}
