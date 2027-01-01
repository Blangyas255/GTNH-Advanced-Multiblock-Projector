package io.github.gtterminal;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import net.minecraft.client.Minecraft;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/** Promote pending work on the render thread. The renderer owns all meshes and uploads. */
@SideOnly(Side.CLIENT)
final class SectionRefresh {

    private static final Logger LOG = Logger.getLogger("gtterm_draw1");
    private static final String CHUNK = "org.embeddedt.embeddium.impl.render.chunk.";
    private static SectionRefresh bridge;
    private static boolean unsupported;
    private static SectionNotice work;
    private static World scene;
    private static int frames, promoted;
    private static long last;

    private final Method instance, manager, key, pending, running, disposed, request, visible;
    private final Field byPosition, interim, thread;
    private final Object rebuild, priority;

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private SectionRefresh() throws ReflectiveOperationException {
        Class<?> renderer = Class.forName("com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer");
        Class<?> sections = Class.forName(CHUNK + "RenderSectionManager");
        Class<?> section = Class.forName(CHUNK + "RenderSection");
        Class<?> kind = Class.forName(CHUNK + "ChunkUpdateType");
        instance = renderer.getMethod("getInstanceOrNull");
        manager = renderer.getMethod("getRenderSectionManager");
        key = Class.forName("org.embeddedt.embeddium.impl.util.PositionUtil")
            .getMethod("packSection", int.class, int.class, int.class);
        pending = section.getMethod("getPendingUpdate");
        disposed = section.getMethod("isDisposed");
        running = section.getMethod("getBuildCancellationToken");
        request = section.getMethod("requestUpdate", kind);
        rebuild = kind.getField("REBUILD")
            .get(null);
        priority = kind.getField("IMPORTANT_REBUILD")
            .get(null);
        visible = sections.getMethod("isSectionVisible", int.class, int.class, int.class);
        byPosition = field(sections, "sectionByPosition");
        interim = field(sections, "sectionsRequestingUpdate");
        thread = field(sections, "renderThread");
    }

    static void frame() {
        if (work == null && SectionNotice.incoming.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (unsupported || mc.theWorld == null) {
            work = null;
            scene = null;
            SectionNotice.incoming.clear();
            return;
        }
        if (work != null && (scene != mc.theWorld || work.connection != mc.getNetHandler())) {
            work = null;
            scene = null;
        }
        if (work == null) {
            SectionNotice notice = SectionNotice.incoming.poll();
            if (notice == null || notice.connection != mc.getNetHandler()
                || notice.dimension != mc.theWorld.provider.dimensionId) return;
            work = notice;
            scene = mc.theWorld;
            promoted = frames = 0;
            last = 0;
        }
        try {
            if (bridge == null) bridge = new SectionRefresh();
            long now = System.nanoTime();
            int limit = last == 0 ? 64 : now - last > 90000000L ? 16 : 64;
            last = now;
            int count = bridge.promote(work, limit);
            promoted += count;
            if (++frames >= 16 || (frames >= 3 && count == 0)) {
                LOG.fine("Projector refresh: columns=" + work.size + ", promoted=" + promoted + ", frames=" + frames);
                work = null;
                scene = null;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unsupportedRenderer) {
            unsupported = true;
            work = null;
            scene = null;
            LOG.fine("Using ordinary renderer updates: " + unsupportedRenderer);
        }
    }

    @SuppressWarnings("unchecked")
    private int promote(SectionNotice notice, int limit) throws ReflectiveOperationException {
        Object renderer = instance.invoke(null);
        if (renderer == null) return 0;
        Object mgr = manager.invoke(renderer);
        if (mgr == null || thread.get(mgr) != Thread.currentThread()) return 0;
        Map<?, ?> sections = (Map<?, ?>) byPosition.get(mgr);
        Set<Object> queue = (Set<Object>) interim.get(mgr);
        return promotePending(notice, limit, mgr, sections, queue);
    }

    private int promotePending(SectionNotice notice, int limit, Object mgr, Map<?, ?> sections, Set<Object> queue)
        throws ReflectiveOperationException {
        int done = 0;
        for (int i = 0; i < notice.size; i++) {
            int remaining = notice.bits[i];
            while (remaining != 0) {
                int y = Integer.numberOfTrailingZeros(remaining);
                remaining &= remaining - 1;
                Object section = sections.get(key.invoke(null, notice.x[i], y, notice.z[i]));
                if (section == null || (Boolean) disposed.invoke(section)
                    || pending.invoke(section) != rebuild
                    || running.invoke(section) != null
                    || !(Boolean) visible.invoke(mgr, notice.x[i], y, notice.z[i])) continue;
                // Enqueue first: if promotion is refused the renderer still sees
                // its original task. No re-dirtying completed or in-flight sections.
                queue.add(section);
                if ((Boolean) request.invoke(section, priority)) {
                    notice.bits[i] &= ~(1 << y);
                    if (++done >= limit) return done;
                }
            }
        }
        return done;
    }
}
