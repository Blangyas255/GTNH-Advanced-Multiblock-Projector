package io.github.gtterminal;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.IIcon;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.structurelib.IStructureCompat;

import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Client-thread, texture-atlas preview. Only a change of slice or material invalidates the mesh. */
@SideOnly(Side.CLIENT)
public final class PreviewMesh {

    private static final int CELLS_PER_LIST = 384;
    private static final int MAX_LISTS_PER_FRAME = 6;
    private static final long COMPILE_NANOS = 1600000L;
    private static final int[] DX = { 0, 0, 0, 0, -1, 1 };
    private static final int[] DY = { -1, 1, 0, 0, 0, 0 };
    private static final int[] DZ = { 0, 0, -1, 1, 0, 0 };
    private static final int[] SHADE = { 138, 255, 213, 213, 170, 170 };
    // The corner bits are X, Y and Z (least to most significant), in outward winding.
    private static final int[][] CORNERS = { { 4, 0, 1, 5 }, { 2, 6, 7, 3 }, { 0, 2, 3, 1 }, { 5, 7, 6, 4 },
        { 4, 6, 2, 0 }, { 1, 3, 7, 5 } };

    private final ArrayList<Cell> cells = new ArrayList<>();
    private final IdentityHashMap<IIcon, Boolean> sprites = new IdentityHashMap<>();
    private IntBuffer oldScissor;
    private IStructureCompat compat;
    private Page[] table = new Page[64];
    private int pages;
    private int lowX, lowY, lowZ, highX, highY, highZ;
    private int layer = -1, filter = -1;
    private int base = -1, capacity, built, cursor;
    private boolean ready, highlight;
    private final StillFrame still = new StillFrame();

    // Capture only the opaque model viewport before controls and tooltips are drawn.
    // Rotation, zoom, picking, or a new display list always uses a fresh 3-D draw.
    void drawStage(int left, int top, int width, int height, float yaw, float pitch, float zoom, int layer,
        int filter) {
        if (!ready || cells.size() < 8192
            || cursor != cells.size()
            || base <= 0
            || inspected != null
            || layer != this.layer
            || filter != this.filter
            || width <= 0
            || height <= 0
            || GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            still.valid = false;
            draw(left, top, width, height, yaw, pitch, zoom, layer, filter);
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        int factor = ProjectorSkin.guiScale();
        int x = left * factor, y = mc.displayHeight - (top + height) * factor, w = width * factor, h = height * factor;
        if (x < 0 || y < 0 || x + w > mc.displayWidth || y + h > mc.displayHeight || w > 4096 || h > 4096) {
            still.valid = false;
            draw(left, top, width, height, yaw, pitch, zoom, layer, filter);
            return;
        }
        boolean same = still.x == x && still.y == y
            && still.w == w
            && still.h == h
            && still.factor == factor
            && still.sw == mc.displayWidth
            && still.sh == mc.displayHeight
            && yaw == lastYaw
            && pitch == lastPitch
            && still.zoom == zoom
            && still.px == panX
            && still.py == panY
            && still.flip == mirrored;
        if (!same) {
            still.valid = false;
            still.x = x;
            still.y = y;
            still.w = w;
            still.h = h;
            still.factor = factor;
            still.sw = mc.displayWidth;
            still.sh = mc.displayHeight;
            still.zoom = zoom;
            still.px = panX;
            still.py = panY;
            still.flip = mirrored;
            draw(left, top, width, height, yaw, pitch, zoom, layer, filter);
            return;
        }
        boolean copy = !still.valid || System.nanoTime() - still.stamp > 125000000L;
        if (copy) draw(left, top, width, height, yaw, pitch, zoom, layer, filter);
        still.paint(copy, left, top, width, height);
    }

    private static final class StillFrame {

        int texture, x, y, w, h, sw, sh, factor, tw, th;
        boolean valid, flip;
        float zoom, px, py;
        long stamp;

        void release() {
            valid = false;
            if (texture != 0) GL11.glDeleteTextures(texture);
            texture = tw = th = 0;
        }

        void paint(boolean copy, int left, int top, int width, int height) {
            GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_TEXTURE_BIT);
            try {
                OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
                if (texture == 0) texture = GL11.glGenTextures();
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                if (copy) {
                    if (tw != w || th != h) {
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                        GL11.glCopyTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB, x, y, w, h, 0);
                        tw = w;
                        th = h;
                    } else GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, x, y, w, h);
                    stamp = System.nanoTime();
                    valid = true;
                    return;
                }
                GL11.glDisable(GL11.GL_LIGHTING);
                GL11.glDisable(GL11.GL_DEPTH_TEST);
                GL11.glDisable(GL11.GL_BLEND);
                GL11.glDisable(GL11.GL_CULL_FACE);
                GL11.glColor4f(1, 1, 1, 1);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glTexCoord2f(0, 1);
                GL11.glVertex2f(left, top);
                GL11.glTexCoord2f(0, 0);
                GL11.glVertex2f(left, top + height);
                GL11.glTexCoord2f(1, 0);
                GL11.glVertex2f(left + width, top + height);
                GL11.glTexCoord2f(1, 1);
                GL11.glVertex2f(left + width, top);
                GL11.glEnd();
            } finally {
                GL11.glPopAttrib();
            }
        }
    }

    private int glowLines;
    private float[] edges;
    private Cell inspected;
    boolean schematic;

    void inspect(Cell c) {
        if (inspected == c) return;
        inspected = c;
    }

    private final java.util.BitSet selected = new java.util.BitSet();
    private double centerX, centerY, scale;
    float panX, panY;
    boolean mirrored;

    int width() {
        return highX - lowX + 1;
    }

    int height() {
        return highY - lowY + 1;
    }

    int depth() {
        return highZ - lowZ + 1;
    }

    int size() {
        return cells.size();
    }

    int affected(Cell hit) {
        if (hit.element == null) return 1;
        int n = 0;
        for (Cell cell : cells) if (hit.element == cell.element && cell.group == hit.group) n++;
        return Math.max(1, n);
    }

    void freeLists() {
        still.release();
        if (base > 0) GL11.glDeleteLists(base, capacity);
        base = -1;
        cursor = built = 0;
    }

    private java.util.List<java.lang.ref.WeakReference<Object>> references;

    boolean reusable() {
        if (references != null)
            for (java.lang.ref.WeakReference<?> ref : references) if (ref.get() == null) return false;
        return true;
    }

    void detach() {
        freeLists();
        element = null;
        inspected = null;
        // Keep registered StructureLib elements available to the blueprint
        // inspector without retaining a controller or its world. Many thousand
        // cells normally share the same small set of elements.
        java.util.IdentityHashMap<Object, java.lang.ref.WeakReference<Object>> refs = new java.util.IdentityHashMap<>();
        for (Cell c : cells) {
            Object e = c.element;
            if (e == null) continue;
            java.lang.ref.WeakReference<Object> ref = refs.get(e);
            if (ref == null) {
                ref = new java.lang.ref.WeakReference<Object>(e);
                refs.put(e, ref);
            }
            c.element = ref;
        }
        references = new java.util.ArrayList<>(refs.values());
        selected.clear();
        layer = filter = -1;
        highlight = mirrored = false;
        panX = panY = 0;
    }

    int ox, oy, oz, signature;
    boolean anchored;
    com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing basis = com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing.DEFAULT;

    Cell at(int i) {
        return cells.get(i);
    }

    int project(net.minecraft.world.World world, int from) {
        int max = Math.min(from + 4096, cells.size());
        short[] rgba = { 255, 255, 255, 255 };
        for (int i = from; i < max; i++) {
            Cell c = cells.get(i);
            if (c.group < 0) continue;
            rgba[0] = (short) (c.rgb >>> 16 & 255);
            rgba[1] = (short) (c.rgb >>> 8 & 255);
            rgba[2] = (short) (c.rgb & 255);
            Hologram.add(world, c.x, c.y, c.z, c.icons, rgba, c.plate);
        }
        return max;
    }

    Cell cell(int x, int y, int z) {
        Page page = table[find(x >> 2, y >> 2, z >> 2)];
        return page == null ? null : page.get(x, y, z);
    }

    Object element;
    private double lastYaw, lastPitch;

    boolean selected(int id) {
        return selected.get(id);
    }

    void focus(java.util.BitSet ids, boolean light) {
        if (highlight == light && selected.equals(ids)) return;
        selected.clear();
        selected.or(ids);
        still.valid = false;
        highlight = light;
        cursor = built = 0;
    }

    Cell pick(double x, double y) {
        if (!ready || cells.isEmpty() || !(scale > 0)) return null;
        VoxelRay ray = new VoxelRay(
            highX - lowX + 1,
            highY - lowY + 1,
            highZ - lowZ + 1,
            lastYaw,
            lastPitch,
            (x - centerX) / scale,
            (y - centerY) / scale);
        for (; ray.valid(); ray.next()) {
            Cell c = cell(lowX + ray.x(), lowY + ray.y(), lowZ + ray.z());
            if (c != null && shown(c)) return c;
        }
        return null;
    }

    public PreviewMesh() {}

    /** Coordinates are absolute. Duplicated hints (in particular the controller) occupy one cell. */
    public void add(int x, int y, int z, IIcon[] icons, short[] rgba, int group) {
        put(x, y, z, icons, rgba, group);
    }

    Cell put(int x, int y, int z, IIcon[] icons, short[] rgba, int group) {
        if (ready || icons == null || icons.length == 0) return null;
        int slot = find(x >> 2, y >> 2, z >> 2);
        Page page = table[slot];
        if (page == null) {
            table[slot] = page = new Page(x >> 2, y >> 2, z >> 2);
            if (++pages * 2 >= table.length) {
                Page[] old = table;
                table = new Page[old.length * 2];
                for (Page p : old) if (p != null) table[find(p.x, p.y, p.z)] = p;
            }
        }
        Cell cell = page.get(x, y, z);
        if (cell == null) {
            if (cells.isEmpty()) {
                lowX = highX = x;
                lowY = highY = y;
                lowZ = highZ = z;
            } else {
                lowX = Math.min(lowX, x);
                lowY = Math.min(lowY, y);
                lowZ = Math.min(lowZ, z);
                highX = Math.max(highX, x);
                highY = Math.max(highY, y);
                highZ = Math.max(highZ, z);
            }
            cell = new Cell(x, y, z);
            page.insert(cell);
            cells.add(cell);
        }
        cell.group = group;
        cell.element = element;
        // Some hint providers reuse a mutable array for all six faces.
        if (!schematic || icons.length != 6) cell.icons = new IIcon[6];
        if (schematic && icons.length == 6) cell.icons = icons;
        else if (icons.length == 1) Arrays.fill(cell.icons, icons[0]);
        else {
            Arrays.fill(cell.icons, null);
            System.arraycopy(icons, 0, cell.icons, 0, Math.min(6, icons.length));
        }
        IIcon last = null;
        for (IIcon icon : cell.icons) if (icon != null && icon != last) {
            sprites.put(icon, Boolean.TRUE);
            last = icon;
        }
        cell.rgb = rgba == null || rgba.length < 3 ? 0xffffff
            : (rgba[0] & 255) << 16 | (rgba[1] & 255) << 8 | (rgba[2] & 255);
        return cell;
    }

    public void finish() {
        if (ready) return;
        ModContainer mod = Loader.instance()
            .getIndexedModList()
            .get("structurecompat");
        Object instance = mod == null ? null : mod.getMod();
        compat = instance instanceof IStructureCompat ? (IStructureCompat) instance : null;
        capacity = (cells.size() + CELLS_PER_LIST - 1) / CELLS_PER_LIST;
        ready = true;
    }

    public void clear() {
        still.release();
        if (base > 0) GL11.glDeleteLists(base, capacity);
        base = -1;
        capacity = built = cursor = 0;
        ready = false;
        element = inspected = null;
        references = null;
        selected.clear();
        scale = 0;
        cells.clear();
        table = new Page[64];
        pages = 0;
        sprites.clear();
        compat = null;
    }

    // Group 4 x 4 x 4 cells in one occupancy word. Only occupied slots have a
    // reference, ordered by bit index. Drawing and picking retain the original cells.
    private static final class Page {

        final int x, y, z;
        private long occupied;
        private Cell[] entries = new Cell[4];

        Page(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        private static long bit(int x, int y, int z) {
            return 1L << ((x & 3) | ((z & 3) << 2) | ((y & 3) << 4));
        }

        Cell get(int x, int y, int z) {
            long bit = bit(x, y, z);
            return (occupied & bit) == 0 ? null : entries[Long.bitCount(occupied & (bit - 1))];
        }

        void insert(Cell cell) {
            long bit = bit(cell.x, cell.y, cell.z);
            int size = Long.bitCount(occupied), at = Long.bitCount(occupied & (bit - 1));
            if (size == entries.length) entries = Arrays.copyOf(entries, size * 2);
            if (at < size) System.arraycopy(entries, at, entries, at + 1, size - at);
            entries[at] = cell;
            occupied |= bit;
        }
    }

    private int find(int x, int y, int z) {
        int hash = x * 73856093 ^ y * 19349663 ^ z * 83492791;
        int mask = table.length - 1;
        int slot = (hash ^ hash >>> 16) & mask;
        for (;;) {
            Page c = table[slot];
            if (c == null || c.x == x && c.y == y && c.z == z) return slot;
            slot = (slot + 1) & mask;
        }
    }

    /** In GUI coordinates. The slice and material filter use -1 to mean all. */
    public void draw(int left, int top, int width, int height, float yaw, float pitch, float zoom, int layer,
        int filter) {
        if (!ready || cells.isEmpty() || width <= 0 || height <= 0 || !(zoom > 0)) return;
        if (this.layer != layer || this.filter != filter) {
            this.layer = layer;
            this.filter = filter;
            cursor = built = 0;
        }
        Minecraft mc = Minecraft.getMinecraft();
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT
                | GL11.GL_TEXTURE_BIT
                | GL11.GL_POLYGON_BIT
                | GL11.GL_SCISSOR_BIT
                | GL11.GL_TRANSFORM_BIT);
        try {
            if (!clip(mc, left, top, width, height)) return;
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glPushMatrix();
            try {
                position(left, top, width, height, yaw, pitch, zoom);
                GL11.glDisable(GL11.GL_FOG);
                GL11.glDisable(GL11.GL_LIGHTING);
                GL11.glEnable(GL11.GL_ALPHA_TEST);
                GL11.glAlphaFunc(GL11.GL_GREATER, 0.05f);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glEnable(GL11.GL_CULL_FACE);
                GL11.glCullFace(GL11.GL_BACK);
                GL11.glFrontFace(mirrored ? GL11.GL_CW : GL11.GL_CCW);
                GL11.glEnable(GL11.GL_DEPTH_TEST);
                GL11.glDepthFunc(GL11.GL_LEQUAL);
                GL11.glDepthMask(true);
                GL11.glClearDepth(1);
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GL11.glColor4f(1, 1, 1, 1);
                mc.getTextureManager()
                    .bindTexture(TextureMap.locationBlocksTexture);
                if (compat != null) for (IIcon sprite : sprites.keySet()) compat.markTextureUsed(sprite);
                drawLists();
                if (inspected != null && shown(inspected)) drawSelection(inspected);
            } finally {
                // Do not let the front of the structure occlude subsequent GUI text or tooltips.
                GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
                GL11.glPopMatrix();
            }
            if (inspected != null && shown(inspected) && scale < 9 && width > 92 && height > 84) locator(inspected);
        } finally {
            GL11.glPopAttrib();
        }
    }

    void thumbnail(int left, int top, int width, int height, float yaw, float pitch, int layer) {
        float px = panX, py = panY;
        double cx = centerX, cy = centerY, s = scale;
        panX = panY = 0;
        try {
            draw(left, top, width, height, yaw, pitch, 1, layer, -1);
        } finally {
            panX = px;
            panY = py;
            centerX = cx;
            centerY = cy;
            scale = s;
        }
    }

    private boolean clip(Minecraft mc, int left, int top, int width, int height) {
        int factor = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        int x0 = Math.max(0, left * factor), x1 = Math.min(mc.displayWidth, (left + width) * factor);
        int y0 = Math.max(0, mc.displayHeight - (top + height) * factor);
        int y1 = Math.min(mc.displayHeight, mc.displayHeight - top * factor);
        if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            if (oldScissor == null) oldScissor = BufferUtils.createIntBuffer(16);
            oldScissor.clear();
            GL11.glGetInteger(GL11.GL_SCISSOR_BOX, oldScissor);
            x0 = Math.max(x0, oldScissor.get(0));
            y0 = Math.max(y0, oldScissor.get(1));
            x1 = Math.min(x1, oldScissor.get(0) + oldScissor.get(2));
            y1 = Math.min(y1, oldScissor.get(1) + oldScissor.get(3));
        }
        if (x1 <= x0 || y1 <= y0) return false;
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(x0, y0, x1 - x0, y1 - y0);
        return true;
    }

    private void position(int left, int top, int width, int height, float yaw, float pitch, float zoom) {
        double x = highX - lowX + 1, y = highY - lowY + 1, z = highZ - lowZ + 1;
        double a = Math.toRadians(yaw), b = Math.toRadians(pitch);
        double ca = Math.abs(Math.cos(a)), sa = Math.abs(Math.sin(a));
        double cb = Math.abs(Math.cos(b)), sb = Math.abs(Math.sin(b));
        double depth = x * sa + z * ca;
        lastYaw = yaw;
        lastPitch = pitch;
        scale = .86 * zoom * Math.min(width / (x * ca + z * sa), height / (y * cb + depth * sb));
        centerX = left + width * .5 + panX;
        centerY = top + height * .5 + panY;
        GL11.glTranslated(centerX, centerY, 0);
        // GuiScreen projects downward Y and has a finite Z interval. Compress only depth on deep zoom.
        GL11.glScaled(scale, -scale, Math.min(scale, 900 / (y * sb + depth * cb)));
        GL11.glRotatef(pitch, 1, 0, 0);
        GL11.glRotatef(yaw, 0, 1, 0);
        if (mirrored) GL11.glScalef(-1, 1, 1);
        GL11.glTranslated(-x * .5, -y * .5, -z * .5);
    }

    private void drawLists() {
        if (base < 0) base = GL11.glGenLists(capacity);
        if (base <= 0) {
            // Compatibility contexts without display lists can still show the complete shape.
            cursor = 0;
            while (cursor < cells.size()) batch();
            return;
        }
        if (cursor < cells.size()) {
            boolean large = cells.size() > 262144;
            long deadline = System.nanoTime() + (large ? 4200000L : COMPILE_NANOS);
            int budget = large ? 28 : MAX_LISTS_PER_FRAME;
            for (int n = 0; n < budget && cursor < cells.size(); n++) {
                GL11.glNewList(base + built, GL11.GL_COMPILE);
                try {
                    batch();
                } finally {
                    GL11.glEndList();
                }
                built++;
                if (System.nanoTime() >= deadline) break;
            }
        }
        for (int n = 0; n < built; n++) GL11.glCallList(base + n);
    }

    private boolean shown(Cell c) {
        return (layer < 0 || c.y - lowY == layer) && (filter < 0 || c.group == filter)
            && (selected.isEmpty() || c.group >= 0 && selected.get(c.group));
    }

    private boolean luminous(Cell c) {
        return highlight && c.socket || c.group >= 0 && !selected.isEmpty() && selected.get(c.group);
    }

    private boolean visibleFace(Cell c, int side) {
        Cell adjacent = cell(c.x + DX[side], c.y + DY[side], c.z + DZ[side]);
        return adjacent == null || !shown(adjacent) || adjacent.icons[side ^ 1] == null;
    }

    private int edges(int n, Cell c, int side, boolean single) {
        // Most cached blueprints never draw an outline. A picked cell needs just 24 lines.
        int capacity = (single ? 1 : CELLS_PER_LIST) * 24 * 6;
        if (edges == null || edges.length < capacity) edges = new float[capacity];
        int x = c.x - lowX, y = c.y - lowY, z = c.z - lowZ;
        for (int j = 0; j < 4; j++) {
            int a = CORNERS[side][j], b = CORNERS[side][(j + 1) & 3];
            if (!single) {
                int dx = (a & 1) + (b & 1) - 1 - DX[side];
                int dy = ((a >> 1) & 1) + ((b >> 1) & 1) - 1 - DY[side];
                int dz = (a >> 2) + (b >> 2) - 1 - DZ[side];
                Cell next = cell(c.x + dx, c.y + dy, c.z + dz);
                if (next != null && shown(next) && luminous(next) && visibleFace(next, side)) continue;
                if (glowLines >= 54000) continue;
                glowLines++;
            }
            edges[n++] = x + (a & 1);
            edges[n++] = y + c.y(a);
            edges[n++] = z + (a >> 2);
            edges[n++] = x + (b & 1);
            edges[n++] = y + c.y(b);
            edges[n++] = z + (b >> 2);
        }
        return n;
    }

    private void halo(int n, boolean single) {
        if (n == 0) return;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_LINE_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glDepthMask(false);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            for (int pass = 0; pass < 3; pass++) {
                GL11.glLineWidth((single ? 1.5f : 1f) * (pass == 0 ? 4.6f : pass == 1 ? 2.7f : 1.15f));
                if (single && schematic) GL11.glColor4f(.89f, .58f, 1f, pass == 0 ? .20f : pass == 1 ? .45f : .95f);
                else if (single) GL11.glColor4f(1f, .31f, .21f, pass == 0 ? .37f : pass == 1 ? .74f : 1f);
                else if (pass == 0) GL11.glColor4f(0, .54f, .41f, .28f);
                else if (pass == 1) GL11.glColor4f(.13f, 1, .65f, .71f);
                else GL11.glColor4f(.95f, 1, .81f, .98f);
                GL11.glBegin(GL11.GL_LINES);
                for (int i = 0; i < n; i += 3) GL11.glVertex3f(edges[i], edges[i + 1], edges[i + 2]);
                GL11.glEnd();
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    // At the scale of a 177-wide factory a block may be only one pixel wide.
    // Keep four high-contrast corners readable at every GUI scale. The middle stays open.
    void connector(Cell c, int start, int top, int end, int x0, int y0, int x1, int y1) {
        if (c == null || scale <= 0) return;
        double a = Math.toRadians(lastYaw), b = Math.toRadians(lastPitch);
        double dx = (c.x - lowX + .5 - width() * .5) * (mirrored ? -1 : 1);
        double dy = c.y - lowY + .5 - height() * .5, dz = c.z - lowZ + .5 - depth() * .5;
        double x = centerX + scale * (dx * Math.cos(a) + dz * Math.sin(a));
        double y = centerY - scale * (dy * Math.cos(b) - (-dx * Math.sin(a) + dz * Math.cos(a)) * Math.sin(b));
        if (x < x0 || y < y0 || x > x1 || y > y1) return;
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_LINE_BIT | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glLineWidth(1f);
            GL11.glColor3f(.82f, .5f, 1f);
            GL11.glBegin(GL11.GL_LINE_STRIP);
            GL11.glVertex2d(start, top);
            GL11.glVertex2d(Math.min(end, x), top);
            GL11.glVertex2d(x, y);
            GL11.glEnd();
        } finally {
            GL11.glPopAttrib();
        }
    }

    private void locator(Cell c) {
        double a = Math.toRadians(lastYaw), b = Math.toRadians(lastPitch);
        double dx = (c.x - lowX + .5 - width() * .5) * (mirrored ? -1 : 1);
        double dy = c.y - lowY + .5 - height() * .5, dz = c.z - lowZ + .5 - depth() * .5;
        double u = dx * Math.cos(a) + dz * Math.sin(a), v = -dx * Math.sin(a) + dz * Math.cos(a);
        double x = Math.floor(centerX + scale * u) + .5;
        double y = Math.floor(centerY - scale * (dy * Math.cos(b) - v * Math.sin(b))) + .5;
        double radius = Math.max(6, scale * .92 + 3);
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_LINE_BIT
                | GL11.GL_DEPTH_BUFFER_BIT
                | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            for (int pass = 0; pass < 4; pass++) {
                GL11.glLineWidth(pass == 0 ? 8f : pass == 1 ? 5f : pass == 2 ? 3f : 1.25f);
                if (pass == 0) GL11.glColor4f(0, 1, .71f, .23f);
                else if (pass == 1) GL11.glColor4f(.01f, .15f, .14f, .95f);
                else if (pass == 2) GL11.glColor4f(.1f, 1, .72f, 1);
                else GL11.glColor4f(1, 1, .91f, 1);
                GL11.glBegin(GL11.GL_LINES);
                for (int i = -1; i <= 1; i += 2) for (int j = -1; j <= 1; j += 2) {
                    double sx = x + i * radius, sy = y + j * radius;
                    GL11.glVertex2d(sx, sy);
                    GL11.glVertex2d(sx - i * 4, sy);
                    GL11.glVertex2d(sx, sy);
                    GL11.glVertex2d(sx, sy - j * 4);
                }
                GL11.glEnd();
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private void drawSelection(Cell hit) {
        int n = 0;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            if (schematic) GL11.glColor4f(.83f, .52f, 1f, .55f);
            else GL11.glColor4f(1f, .16f, .09f, .65f);
            GL11.glBegin(GL11.GL_QUADS);
            for (int f = 0; f < 6; f++) if (visibleFace(hit, f)) {
                for (int k : CORNERS[f])
                    GL11.glVertex3f(hit.x - lowX + (k & 1), hit.y - lowY + hit.y(k), hit.z - lowZ + (k >> 2));
            }
            GL11.glEnd();
        } finally {
            GL11.glPopAttrib();
        }
        for (int i = 0; i < 6; i++) if (visibleFace(hit, i)) n = edges(n, hit, i, true);
        halo(n, true);
    }

    private void illuminate(int from, int to) {
        if (!highlight && selected.isEmpty()) return;
        int n = 0;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_CURRENT_BIT);
        try {
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
            GL11.glColor4f(.36f, 1, .54f, .65f);
            GL11.glBegin(GL11.GL_QUADS);
            try {
                for (int i = from; i < to; i++) {
                    Cell c = cells.get(i);
                    if (!luminous(c) || !shown(c)) continue;
                    for (int f = 0; f < 6; f++) {
                        if (c.icons[f] == null || !visibleFace(c, f)) continue;
                        for (int corner : CORNERS[f]) GL11.glVertex3f(
                            c.x - lowX + (corner & 1),
                            c.y - lowY + c.y(corner),
                            c.z - lowZ + (corner >> 2));
                        if (glowLines < 54000) n = edges(n, c, f, false);
                    }
                }
            } finally {
                GL11.glEnd();
            }
        } finally {
            GL11.glPopAttrib();
        }
        halo(n, false);
    }

    private void batch() {
        if (cursor == 0) glowLines = 0;
        int from = cursor;
        Tessellator t = Tessellator.instance;
        int count = 0;
        t.startDrawingQuads();
        try {
            t.setBrightness(0xf000f0);
            while (cursor < cells.size() && count < CELLS_PER_LIST) {
                Cell cell = cells.get(cursor++);
                if (!shown(cell)) continue;
                count++;
                for (int side = 0; side < 6; side++) {
                    IIcon icon = cell.icons[side];
                    if (icon == null) continue;
                    Cell neighbour = cell(cell.x + DX[side], cell.y + DY[side], cell.z + DZ[side]);
                    if (neighbour != null && shown(neighbour) && neighbour.icons[side ^ 1] != null) continue;
                    boolean marked = luminous(cell);
                    int light = marked ? 255 : highlight ? SHADE[side] * 3 / 5 : SHADE[side];
                    int rgb = marked ? 0xcaffd7 : cell.rgb;
                    t.setColorOpaque(
                        (rgb >> 16 & 255) * light / 255,
                        (rgb >> 8 & 255) * light / 255,
                        (rgb & 255) * light / 255);
                    t.setNormal(DX[side], DY[side], DZ[side]);
                    double u = icon.getMinU(), v = icon.getMinV(), u1 = icon.getMaxU(), v1 = icon.getMaxV();
                    for (int n = 0; n < 4; n++) {
                        int corner = CORNERS[side][n];
                        t.addVertexWithUV(
                            cell.x - lowX + (corner & 1),
                            cell.y - lowY + cell.y(corner),
                            cell.z - lowZ + (corner >> 2),
                            (n < 2) != (side >= 2) ? u : u1,
                            (n == 0 || n == 3) != (side == 1) ? v1 : v);
                    }
                }
            }
        } finally {
            t.draw();
        }
        illuminate(from, cursor);
    }

    static final class Cell {

        final int x, y, z;
        IIcon[] icons;
        int rgb, group;
        Object element;
        net.minecraft.item.ItemStack sample;
        boolean socket, plate;

        float y(int corner) {
            return (corner & 2) == 0 ? 0f : plate ? .1875f : 1f;
        }

        Cell(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
}
