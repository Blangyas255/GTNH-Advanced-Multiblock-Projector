package io.github.gtterminal;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Map;

import net.minecraft.client.Minecraft;

import cpw.mods.fml.common.FMLLog;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

// Angelica owns all results. Give them back to its normal deduplication,
// stale-section filtering, upload and disposal path in the same collection.
@SideOnly(Side.CLIENT)
public final class SectionSwap {

    private static final String PREFIX = "org.embeddedt.embeddium.impl.render.chunk.";
    private final VisualBatch batch = new VisualBatch();
    private Object world;
    private boolean disabled, released;
    private Method dirty, join;

    // Angelica normally publishes its visibility graph a frame later. Finish
    // only this swap's graph before the first draw using the uploaded terrain.
    public void beforeDraw(Object owner) {
        if (!released) return;
        released = false;
        try {
            join.invoke(owner);
            if (Boolean.getBoolean("gtterminal.traceDisplay")) FMLLog.info("Terrain visibility synchronized");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            disabled = true;
            FMLLog.warning("Terrain visibility sync unavailable: %s", unsupported.toString());
        }
    }

    private Method output, x, y, z, vertex, index, length, renderer, manager;
    private Field section, meshes, buildTime, queue;
    private Method find, schedule, submitted, disposed, request;
    private Object priority;
    private final java.util.ArrayDeque<Object> todo = new java.util.ArrayDeque<>();
    private Class<?> build;

    private void resolve() throws ReflectiveOperationException {
        Class<?> r = Class.forName("com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer");
        renderer = r.getMethod("getInstanceOrNull");
        manager = r.getMethod("getRenderSectionManager");
        Class<?> part = Class.forName(PREFIX + "data.BuiltSectionMeshParts");
        vertex = part.getMethod("vertexBuffer");
        index = part.getMethod("indexBuffer");
        length = vertex.getReturnType()
            .getMethod("getLength");
        Class<?> s = Class.forName(PREFIX + "RenderSection");
        Class<?> mgr = Class.forName(PREFIX + "RenderSectionManager");
        dirty = mgr.getMethod("markGraphDirty");
        join = mgr.getMethod("finishAllGraphUpdates");
        find = mgr.getDeclaredMethod("getRenderSection", int.class, int.class, int.class);
        find.setAccessible(true);
        queue = mgr.getDeclaredField("sectionsRequestingUpdate");
        queue.setAccessible(true);
        schedule = mgr.getMethod("scheduleRebuild", int.class, int.class, int.class, boolean.class);
        Class<?> kind = Class.forName(PREFIX + "ChunkUpdateType");
        priority = kind.getField("IMPORTANT_REBUILD")
            .get(null);
        request = s.getMethod("requestUpdate", kind);
        disposed = s.getMethod("isDisposed");
        submitted = s.getMethod("getLastSubmittedId");
        buildTime = Class.forName(PREFIX + "compile.ChunkTaskOutput")
            .getField("buildTime");
        x = s.getMethod("getChunkX");
        y = s.getMethod("getChunkY");
        z = s.getMethod("getChunkZ");
        output = Class.forName(PREFIX + "compile.executor.ChunkJobResult$Success")
            .getMethod("output");
        section = Class.forName(PREFIX + "compile.ChunkTaskOutput")
            .getField("render");
        build = Class.forName(PREFIX + "compile.ChunkBuildOutput");
        meshes = build.getField("meshes");
    }

    private long weight(Object value) throws ReflectiveOperationException {
        long bytes = 0;
        if (build.isInstance(value)) {
            Map<?, ?> map = (Map<?, ?>) meshes.get(value);
            if (map != null) for (Object part : map.values()) {
                Object v = vertex.invoke(part), i = index.invoke(part);
                if (v != null) bytes += (Integer) length.invoke(v);
                if (i != null) bytes += (Integer) length.invoke(i);
            }
        }
        return bytes;
    }

    private void release(ArrayList<Object> list) {
        todo.clear();
        batch.release(list);
    }

    // A quiet queue does not imply that distant sections have been rebuilt.
    // After the final server packet, require a newer build for each loaded target.
    @SuppressWarnings("unchecked")
    private void refresh(Object owner) throws ReflectiveOperationException {
        if (batch.needsRequest()) {
            todo.clear();
            for (Map.Entry<Long, Integer> entry : batch.targets()
                .entrySet()) {
                long key = entry.getKey();
                for (int bits = entry.getValue(); bits != 0; bits &= bits - 1) {
                    Object s = find.invoke(owner, (int) (key >> 32), Integer.numberOfTrailingZeros(bits), (int) key);
                    if (s != null) todo.add(s);
                }
            }
            batch.requested();
            if (Boolean.getBoolean("gtterminal.traceDisplay"))
                FMLLog.info("Rebuilding %d terrain sections", todo.size());
        }
        if (todo.isEmpty()) return;
        java.util.Set<Object> updates = (java.util.Set<Object>) queue.get(owner);
        for (int i = 0; i < 96 && !todo.isEmpty(); i++) {
            Object s = todo.removeFirst();
            if ((Boolean) disposed.invoke(s)) continue;
            batch.expect(s, (Integer) submitted.invoke(s));
            schedule.invoke(owner, x.invoke(s), y.invoke(s), z.invoke(s), true);
            request.invoke(s, priority);
            updates.add(s);
        }
    }

    public void collect(Object owner, ArrayList<Object> list, boolean destroying) {
        if (destroying) {
            release(list);
            world = null;
            return;
        }
        if (disabled || !batch.active() && SectionNotice.boundaries.isEmpty()) return;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            if (world != mc.theWorld) {
                release(list);
                world = mc.theWorld;
            }
            if (world == null) return;
            if (output == null) resolve();
            Object active = renderer.invoke(null);
            if (active == null || manager.invoke(active) != owner) {
                release(list);
                return;
            }
            long now = System.nanoTime();
            SectionNotice next;
            while ((next = SectionNotice.boundaries.poll()) != null) {
                if (next.connection == mc.getNetHandler() && next.dimension == mc.theWorld.provider.dimensionId) {
                    batch.accept(next, now);
                    if (Boolean.getBoolean("gtterminal.traceDisplay"))
                        FMLLog.info("Display transaction %d columns %d", next.transaction, next.size);
                }
            }
            if (!batch.active()) return;
            refresh(owner);
            batch.queued(!todo.isEmpty());
            for (Iterator<Object> it = list.iterator(); it.hasNext();) {
                Object job = it.next(), value = output.invoke(job), s = section.get(value);
                if (!batch.matches((Integer) x.invoke(s), (Integer) y.invoke(s), (Integer) z.invoke(s))) continue;
                long size = weight(value);
                if (build.isInstance(value)) batch.complete(s, buildTime.getInt(value));
                batch.keep(job, size, now);
                it.remove();
                if (batch.due(now)) break;
            }
            if (batch.afterFrame(now)) {
                if (Boolean.getBoolean("gtterminal.traceDisplay"))
                    FMLLog.info("Terrain fence remaining %d queued %d", batch.remaining(), todo.size());
                int before = list.size();
                release(list);
                if (list.size() > before) {
                    dirty.invoke(owner);
                    released = true;
                }
                if (Boolean.getBoolean("gtterminal.traceDisplay"))
                    FMLLog.info("Published %d delayed terrain results together", list.size() - before);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            release(list);
            disabled = true;
            FMLLog.warning("Falling back to ordinary terrain uploads: %s", unsupported.toString());
        }
    }
}
