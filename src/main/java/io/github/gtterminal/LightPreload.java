package io.github.gtterminal;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import cpw.mods.fml.common.Loader;

/**
 * Predict the optical delta, not terrain or live game state. Capturing and checking loaded
 * sections, writing the blocks, and installing light arrays all run on the server thread.
 * The worker never receives a world reference. No engine hooks, global flags or mixins.
 */
final class LightPreload {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
        0,
        1,
        8L,
        TimeUnit.SECONDS,
        new ArrayBlockingQueue<Runnable>(1),
        r -> {
            Thread t = new Thread(r, "GT Terminal light calculation");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        });
    // At most two retained fields across simultaneous players. A discarded menu is collectable.
    private static final java.util.List<java.lang.ref.WeakReference<LightPreload>> LIVE = new java.util.ArrayList<>();
    private final World world;
    private final int x0, z0, y0, top;
    private final Chunk[] chunks;
    private final Section[] sections;
    private final LightCalculation data;
    private int step, fill;
    private Future<LightCalculation> result;
    private LightSequence sequence;
    private boolean local;

    void partition(int[] order, int[] ends) {
        if (result != null) throw new IllegalStateException("Already submitted");
        sequence = new LightSequence(data, order, ends);
    }

    LightPreload frame(int index) {
        if (sequence == null) return this;
        if (skip || !completed) return null;
        LightCalculation f = sequence.frames[index];
        return f == null || f.unexpected > 0 ? null : new LightPreload(this, f);
    }

    private LightPreload(LightPreload parent, LightCalculation f) {
        world = parent.world;
        data = f;
        x0 = parent.x0 + f.offsetX;
        z0 = parent.z0 + f.offsetZ;
        y0 = parent.y0;
        top = parent.top;
        xs = ys = zs = null;
        ids = null;
        count = f.changes.length;
        local = completed = true;
        chunks = new Chunk[f.nx * f.nz];
        sections = new Section[f.beforeSun.length];
        for (int i = 0; i < chunks.length; i++) {
            int from = (i / f.nx + (f.offsetZ >> 4)) * parent.data.nx + (f.offsetX >> 4) + i % f.nx;
            chunks[i] = parent.chunks[from];
            System.arraycopy(parent.sections, from * f.ny, sections, i * f.ny, f.ny);
        }
    }

    private boolean installed, skip, discarded, completed;

    void discard() {
        discarded = true;
    }

    private long cpu;
    private final int[] opacity = new int[128], emission = new int[128];

    private final int[] xs, ys, zs;
    private final byte[] ids;
    private final int count;

    static LightPreload create(PreparedStructure s) {
        return create(s, s.world, s.xs, s.ys, s.zs, s.count);
    }

    static LightPreload remove(World world, int[] xs, int[] ys, int[] zs) {
        return create(null, world, xs, ys, zs, xs.length);
    }

    private static LightPreload create(PreparedStructure s, World world, int[] xs, int[] ys, int[] zs, int count) {
        if (count < 4096 || world.provider.hasNoSky
            || Boolean.getBoolean("gtterminal.nativeLighting")
            || !Loader.isModLoaded("archaicfix")) return null;
        LIVE.removeIf(ref -> {
            LightPreload previous = ref.get();
            return previous == null || previous.discarded;
        });
        if (LIVE.size() >= 2) return null;
        try {
            LightPreload next = new LightPreload(s, world, xs, ys, zs, count);
            LIVE.add(new java.lang.ref.WeakReference<>(next));
            return next;
        } catch (IllegalArgumentException unavailable) {
            LOG.fine("Precomputed lighting unavailable for this area");
            return null;
        } catch (RuntimeException | LinkageError changed) {
            LOG.log(Level.WARNING, "Falling back to normal lighting", changed);
            return null;
        }
    }

    private static void require(boolean ok) {
        if (!ok) throw new IllegalArgumentException("Unsupported lighting volume");
    }

    private LightPreload(PreparedStructure s, World source, int[] xArr, int[] yArr, int[] zArr, int size) {
        world = source;
        xs = xArr;
        ys = yArr;
        zs = zArr;
        count = size;
        ids = s == null ? null : s.ids;
        int lx = xs[0], ly = ys[0], lz = zs[0], hx = lx, hy = ly, hz = lz;
        for (int i = 0; i < count; i++) {
            lx = Math.min(lx, xs[i]);
            hx = Math.max(hx, xs[i]);
            ly = Math.min(ly, ys[i]);
            hy = Math.max(hy, ys[i]);
            lz = Math.min(lz, zs[i]);
            hz = Math.max(hz, zs[i]);
        }
        require(ly >= 16 && hy <= 239);
        x0 = (lx & ~15) - 16;
        z0 = (lz & ~15) - 16;
        int w = (hx | 15) + 17 - x0, d = (hz | 15) + 17 - z0;
        require(w <= 320 && d <= 320);
        chunks = new Chunk[(w >> 4) * (d >> 4)];
        int low = ly, index = 0;
        for (int z = 0; z < d; z += 16) for (int x = 0; x < w; x += 16) {
            require(world.blockExists(x0 + x, 64, z0 + z));
            Chunk c = world.getChunkFromBlockCoords(x0 + x, z0 + z);
            require(c != null && c.isChunkLoaded && c.getBlockStorageArray().length == 16);
            chunks[index++] = c;
            for (int y : c.heightMap) low = Math.min(low, y);
        }
        int base = low & ~15;
        // A continuous, completely opaque plane fixes the lower boundary. Never assume the
        // world is flat. The pre-commit snapshot checks this plane again along with every cell.
        boolean opaque = base >= 16 && base <= ly - 16;
        for (int i = 0; opaque && i < chunks.length; i++) for (int j = 0; j < 256; j++) {
            if (chunks[i].func_150808_b(j & 15, base, j >> 4) < 15) {
                opaque = false;
                break;
            }
        }
        y0 = opaque ? base : Math.max(0, base - 16);
        top = Math.min(256, (hy | 15) + 17);
        require((long) w * d * (top - y0) <= 14500000L);
        data = new LightCalculation(w, d, top - y0, count);
        data.removal = s == null;
        sections = new Section[data.beforeSun.length];
        if (s != null) for (int id = 0; id < opacity.length; id++) {
            Block b = s.palette(id);
            if (b != null) {
                opacity[id] = Math.min(15, Math.max(0, b.getLightOpacity()));
                emission[id] = emitted(b, s.paletteMeta(id));
            }
        }
        for (int i = 0; i < chunks.length; i++) {
            Chunk c = chunks[i];
            int dx = (i % data.nx) * 16, dz = (i / data.nx) * 16;
            for (int a = 0; a < 256; a++) data.height[dx + (a & 15) + (dz + (a >> 4)) * w] = c.heightMap[a] - y0;
        }
    }

    private static final class Section {

        byte[] optics;
        byte[][] identity;
        // Non-static cells still need their live, context-sensitive optical values.
        // Keep exact positions only. A modded lamp no longer forces all 4096 lookups.
        java.util.BitSet dynamic;
    }

    // EndlessIDs deliberately does not support the legacy vanilla raw block array API.
    // Read its own seven planes, on the server thread. Equal byte arrays prove unchanged
    // block ids and metadata; no checksum, version counter or stale section assumption.
    private static final class Planes {

        private static final java.lang.reflect.Method[] getters = init();

        private static java.lang.reflect.Method[] init() {
            if (Boolean.getBoolean("gtterminal.disableSectionProof")) return null;
            try {
                Class<?> hook = Class.forName("com.falsepattern.endlessids.mixin.helpers.SubChunkBlockHook");
                String[] fields = { "B1", "B2Low", "B2High", "B3", "M1Low", "M1High", "M2" };
                java.lang.reflect.Method[] out = new java.lang.reflect.Method[fields.length];
                for (int i = 0; i < fields.length; i++) out[i] = hook.getMethod("eid$get" + fields[i]);
                return out;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
                return null;
            }
        }

        static boolean fixed(Block b) {
            if (b == Blocks.air || b == Blocks.stone
                || b == Blocks.grass
                || b == Blocks.dirt
                || b == Blocks.bedrock
                || b == Blocks.stonebrick
                || b == Blocks.iron_block
                || b == Blocks.glass
                || b == Blocks.stained_glass
                || b == Blocks.sand
                || b == Blocks.gravel) return true;
            String name = b.getClass()
                .getName();
            return name.startsWith("gregtech.common.blocks.BlockCasings")
                || name.equals("com.rwtema.extrautils.block.BlockGreenScreen")
                || name.equals("tectech.thing.block.BlockGodforgeGlass")
                || name.equals("tectech.thing.casing.BlockGodforgeCasings")
                || name.equals("tectech.thing.block.BlockQuantumGlass")
                || name.equals("gtnhlanth.common.block.BlockCasing")
                || name.equals("goodgenerator.blocks.regularBlock.BlockCasing")
                || name.equals("gtnhintergalactic.block.BlockCasingDysonSwarm");
        }

        private static byte[] read(ExtendedBlockStorage s, int i) throws ReflectiveOperationException {
            Object v = getters[i].invoke(s);
            return v instanceof net.minecraft.world.chunk.NibbleArray ? ((net.minecraft.world.chunk.NibbleArray) v).data
                : (byte[]) v;
        }

        static byte[][] copy(ExtendedBlockStorage s) {
            if (getters == null || !getters[0].getDeclaringClass()
                .isInstance(s)) return null;
            try {
                byte[][] data = new byte[getters.length][];
                for (int i = 0; i < data.length; i++) {
                    byte[] bytes = read(s, i);
                    if (bytes != null) data[i] = bytes.clone();
                }
                if (data[0] == null || data[0].length != 4096 || data[4] == null || data[4].length != 2048) return null;
                return data;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return null;
            }
        }

        static boolean same(byte[][] data, ExtendedBlockStorage s) {
            if (data == null || getters == null) return false;
            try {
                for (int i = 0; i < data.length; i++) if (!Arrays.equals(data[i], read(s, i))) return false;
                return true;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                return false;
            }
        }
    }

    // Extra Utilities computes each color's emission from its own palette. The Block
    // no-argument getter is zero for every color. Ask its public API on the main
    // thread, then use only the 16 integers while working on the copied field.
    private static final ClassValue<int[]> COLORS = new ClassValue<int[]>() {

        @Override
        protected int[] computeValue(Class<?> type) {
            int[] table = new int[16];
            try {
                java.lang.reflect.Method method = type.getMethod("getLightLevel", int.class);
                for (int i = 0; i < table.length; i++) table[i] = ((Number) method.invoke(null, i)).intValue();
                return table;
            } catch (ReflectiveOperationException e) {
                throw new IllegalArgumentException("Unknown light palette", e);
            }
        }
    };

    private static boolean colored(Block block) {
        return "com.rwtema.extrautils.block.BlockGreenScreen".equals(
            block.getClass()
                .getName());
    }

    private static int emitted(Block block, int meta) {
        return Math.min(15, Math.max(0, colored(block) ? COLORS.get(block.getClass())[meta] : block.getLightValue()));
    }

    private static int opacity(Chunk chunk, int x, int y, int z) {
        return Math.min(15, Math.max(0, chunk.func_150808_b(x, y, z)));
    }

    // Match the Forge accessor used by the live engine. A Thaumcraft node, for
    // example, can emit 8 at its actual position even though its Block emits 0.
    // -1 means a dynamic property could not be proven. Use native lighting then.
    private int properties(Block b, Chunk chunk, int x, int y, int z) {
        if (b == Blocks.air) return 0;
        int op = opacity(chunk, x, y, z);
        int emit = Planes.fixed(b) ? emitted(b, colored(b) ? chunk.getBlockMetadata(x, y, z) : 0)
            : LiveEmission.read(b, world, (chunk.xPosition << 4) + x, y, (chunk.zPosition << 4) + z);
        return emit < 0 || emit > 15 ? -1 : (op << 4) | emit;
    }

    private boolean different(int ci, int section, String reason) {
        Chunk c = chunks[ci];
        LOG.info(
            "Light snapshot changed at chunk " + c.xPosition + "," + c.zPosition + ", band " + section + ": " + reason);
        return false;
    }

    private void snapshot(int id) {
        int ci = id / data.ny, sy = id % data.ny;
        Chunk c = chunks[ci];
        int dx = (ci % data.nx) * 16, dz = (ci / data.nx) * 16;
        ExtendedBlockStorage storage = c.getBlockStorageArray()[(y0 >> 4) + sy];
        Section section = sections[id] = new Section();
        if (storage == null) return;
        data.beforeSun[id] = storage.getSkylightArray().data.clone();
        data.beforeLamp[id] = storage.getBlocklightArray().data.clone();
        require(data.beforeSun[id].length == 2048 && data.beforeLamp[id].length == 2048);
        if (storage.isEmpty()) return;
        section.optics = new byte[4096];
        boolean fixed = true;
        Block last = null;
        int constant = -1;
        int bottom = y0 + (sy << 4);
        for (int a = 0; a < 4096; a++) {
            int x = a & 15, z = (a >> 4) & 15, y = a >> 8;
            Block b = storage.getBlockByExtId(x, y, z);
            if (b == Blocks.air) continue;
            if (b != last) {
                fixed = Planes.fixed(b);
                // Only the known, metadata-independent emitters can share a value.
                // Opacity, coloured lamps and tile-driven light remain per-position.
                constant = fixed && !colored(b) ? emitted(b, 0) : -1;
                last = b;
            }
            if (!fixed) {
                if (section.dynamic == null) section.dynamic = new java.util.BitSet(4096);
                section.dynamic.set(a);
            }
            int value = constant >= 0 ? (opacity(c, x, bottom + y, z) << 4) | constant
                : properties(b, c, x, bottom + y, z);
            require(value >= 0);
            byte info = (byte) value;
            section.optics[a] = info;
            data.occupancy[data.cell(dx + x, (sy << 4) + y, dz + z)] = info;
        }
        section.identity = Planes.copy(storage);
    }

    boolean prepare(long deadline) {
        if (skip || completed) return true;
        long started = System.nanoTime();
        try {
            while (step < sections.length) {
                if (System.nanoTime() >= deadline) return false;
                snapshot(step++);
            }
            while (fill < count) {
                if ((fill & 127) == 0 && System.nanoTime() >= deadline) return false;
                int pos = data.cell(xs[fill] - x0, ys[fill] - y0, zs[fill] - z0);
                int id = ids == null ? 0 : ids[fill];
                require(ids == null || data.occupancy[pos] == 0);
                data.changes[fill++] = (pos << 8) | (opacity[id] << 4) | emission[id];
            }
            if (result == null) {
                result = sequence == null ? WORKER.submit(data) : WORKER.submit(sequence);
                return false;
            }
            if (!result.isDone()) return false;
            result.get();
            completed = true;
            if (data.unexpected > 0) {
                skip = true;
                int col = data.sample / data.h;
                LOG.info(
                    "Native light retained; sky discrepancies=" + data.unexpectedSky
                        + "; first at "
                        + (x0 + col % data.w)
                        + ","
                        + (y0 + data.sample % data.h)
                        + ","
                        + (z0 + col / data.w)
                        + ", calculated="
                        + data.expected
                        + ", observed="
                        + data.observed);
            }
            LOG.info(
                "Light preflight, main " + cpu / 1e6
                    + " ms, worker "
                    + data.elapsed / 1e6
                    + " ms, sections "
                    + data.changedSections
                    + ", deltas "
                    + data.edits
                    + ", inconsistent inputs "
                    + data.unexpected);
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            skip = true;
        } catch (Exception | LinkageError unexpected) {
            skip = true;
            LOG.log(Level.WARNING, "Light preparation unavailable, using normal game lighting", unexpected);
        } finally {
            cpu += System.nanoTime() - started;
        }
        return true;
    }

    private int exact;

    private boolean valid() {
        Chunk[] refreshed = null;
        for (int i = 0; i < chunks.length; i++) {
            int dx = (i % data.nx) * 16, dz = (i / data.nx) * 16;
            if (!world.blockExists(x0 + dx, 64, z0 + dz)) return different(i, -1, "unloaded");
            Chunk c = world.getChunkFromBlockCoords(x0 + dx, z0 + dz);
            if (c == null || !c.isChunkLoaded
                || c.worldObj != world
                || c.xPosition != ((x0 + dx) >> 4)
                || c.zPosition != ((z0 + dz) >> 4)
                || c.getBlockStorageArray().length != 16) return different(i, -1, "invalid chunk");
            // A disk read can replace the Chunk object after preflight. Validate the
            // entire replacement against the snapshot before publishing any references.
            boolean reloaded = c != chunks[i];
            if (reloaded) {
                if (refreshed == null) refreshed = chunks.clone();
                refreshed[i] = c;
            }
            for (int j = 0; j < 256; j++)
                if (data.height[dx + (j & 15) + (dz + (j >> 4)) * data.w] + y0 != c.heightMap[j])
                    return different(i, -1, "height " + j);
            ExtendedBlockStorage[] now = c.getBlockStorageArray();
            for (int k = 0; k < data.ny; k++) {
                int section = i * data.ny + k;
                int band = (y0 >> 4) + k;
                ExtendedBlockStorage current = now[band];
                Section old = sections[section];
                byte[] prior = data.priorEdits == null ? null : data.priorEdits[section];
                if (current == null) {
                    if (prior != null || data.beforeSun[section] != null) return different(i, band, "section removed");
                    continue;
                }
                if (!Arrays.equals(current.getSkylightArray().data, data.beforeSun[section]))
                    return different(i, band, "skylight");
                if (!Arrays.equals(current.getBlocklightArray().data, data.beforeLamp[section]))
                    return different(i, band, "block light");
                if (prior == null && current.isEmpty() && old.optics == null) continue;
                boolean identical = prior == null && !reloaded && Planes.same(old.identity, current);
                if (identical && old.dynamic == null) {
                    exact++;
                    continue;
                }
                java.util.BitSet live = identical ? old.dynamic : null;
                for (int n = live == null ? 0 : live.nextSetBit(0); n >= 0
                    && n < 4096; n = live == null ? n + 1 : live.nextSetBit(n + 1)) {
                    int x = n & 15, z = (n >> 4) & 15, y = n >> 8;
                    Block b = current.getBlockByExtId(x, y, z);
                    int info = properties(b, c, x, (band << 4) + y, z);
                    if (info != (prior != null ? prior[n] & 255 : old.optics == null ? 0 : old.optics[n] & 255))
                        return different(
                            i,
                            band,
                            "opacity/emission " + x
                                + ","
                                + y
                                + ","
                                + z
                                + " "
                                + b.getClass()
                                    .getSimpleName());
                }
            }
        }
        if (refreshed != null) {
            // A mod can trigger another load from a dynamic light getter.
            for (int i = 0; i < refreshed.length; i++) {
                Chunk c = refreshed[i];
                int x = c.xPosition << 4, z = c.zPosition << 4;
                if (!c.isChunkLoaded || !world.blockExists(x, 64, z) || world.getChunkFromBlockCoords(x, z) != c)
                    return different(i, -1, "changed during validation");
            }
            System.arraycopy(refreshed, 0, chunks, 0, chunks.length);
            LOG.info("Verified light snapshot across a chunk reload");
        }
        return true;
    }

    // Install only a verified prediction for the same still-loaded field. World.setBlock still
    // executes all ordinary block methods and enqueues the game's own checks at every edit.
    boolean begin() {
        discarded = true;
        if (skip || !completed || !local && (sequence != null || result == null || !result.isDone())) return false;
        long start = System.nanoTime();
        if (!valid()) {
            LOG.info("Lighting inputs changed; native relight retained");
            return false;
        }
        if (!local) LOG.info(
            "Verified precomputed light in " + (System.nanoTime() - start) / 1e6
                + " ms. Intact fixed sections="
                + exact);
        installed = true;
        for (int i = 0; i < chunks.length; i++) {
            Chunk c = chunks[i];
            int dx = (i % data.nx) * 16, dz = (i / data.nx) * 16;
            for (int j = 0; j < 256; j++) {
                int at = dx + (j & 15) + (dz + (j >> 4)) * data.w;
                if (data.height[at] != data.newHeight[at]) {
                    c.heightMap[j] = y0 + data.newHeight[at];
                    c.heightMapMinimum = Math.min(c.heightMapMinimum, c.heightMap[j]);
                }
            }
        }
        return true;
    }

    private boolean earlyLight;

    private boolean stillExpected() {
        // Lighting queries during a Forge event can flush the pending queue. A change to
        // actual heights, chunks or geometry always invalidates the prediction.
        for (int i = 0; i < chunks.length; i++) {
            Chunk c = chunks[i];
            int dx = i % data.nx * 16, dz = i / data.nx * 16;
            if (!c.isChunkLoaded || !world.blockExists(x0 + dx, 64, z0 + dz)
                || world.getChunkFromBlockCoords(x0 + dx, z0 + dz) != c) return different(i, -1, "live chunk");
            for (int j = 0; j < 256; j++)
                if (c.heightMap[j] != data.newHeight[dx + (j & 15) + (dz + (j >> 4)) * data.w] + y0)
                    return different(i, -1, "live height " + j);
            for (int k = 0; k < data.ny; k++) {
                int id = i * data.ny + k, band = (y0 >> 4) + k;
                if (data.afterSun[id] == null || data.beforeSun[id] == null) continue;
                ExtendedBlockStorage now = c.getBlockStorageArray()[band];
                if (now == null) return different(i, band, "missing live section");
                if (!Arrays.equals(now.getSkylightArray().data, data.beforeSun[id])
                    || !Arrays.equals(now.getBlocklightArray().data, data.beforeLamp[id])) {
                    if (Boolean.getBoolean("gtterminal.nativeLightRecovery")) return different(i, band, "live relight");
                    earlyLight = true;
                }
            }
        }
        return !earlyLight || confirmGeometry();
    }

    private static final class LiveEmission {

        static final java.lang.reflect.Method getter = find();

        static java.lang.reflect.Method find() {
            try {
                return Block.class.getMethod(
                    "getLightValue",
                    net.minecraft.world.IBlockAccess.class,
                    int.class,
                    int.class,
                    int.class);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
                return null;
            }
        }

        static int read(Block b, World w, int x, int y, int z) {
            if (getter == null) return -1;
            try {
                return ((Number) getter.invoke(b, w, x, y, z)).intValue();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError incompatible) {
                return -1;
            }
        }
    }

    private boolean confirmGeometry() {
        // A read may have relit a prefix of this operation. It is only safe to finish
        // the prediction when the *entire* optical problem matches, including its
        // six faces. Do not infer this from a count or from just the edited positions.
        long started = System.nanoTime();
        if (data.unexpected != 0) return false;
        for (int i = 0; i < chunks.length; i++) {
            Chunk c = chunks[i];
            int dx = i % data.nx * 16, dz = i / data.nx * 16;
            ExtendedBlockStorage[] live = c.getBlockStorageArray();
            for (int k = 0; k < data.ny; k++) {
                int band = (y0 >> 4) + k;
                ExtendedBlockStorage now = live[band];
                byte[] sun = now == null ? null : now.getSkylightArray().data;
                byte[] lamp = now == null ? null : now.getBlocklightArray().data;
                if (now != null && (sun == null || sun.length != 2048 || lamp == null || lamp.length != 2048))
                    return different(i, band, "unknown light channels");
                boolean empty = now == null || now.isEmpty();
                for (int j = 0; j < 256; j++) {
                    int x = j & 15, z = j >> 4, rx = dx + x, rz = dz + z, col = rz * data.w + rx;
                    boolean edge = rx == 0 || rz == 0 || rx == data.w - 1 || rz == data.d - 1;
                    int pos = col * data.h + k * 16;
                    for (int ly = 0; ly < 16; ly++, pos++) {
                        int ry = k * 16 + ly;
                        int info = 0;
                        if (!empty) {
                            Block block = now.getBlockByExtId(x, ly, z);
                            if (block != Blocks.air) info = properties(block, c, x, y0 + ry, z);
                        }
                        if ((data.occupancy[pos] & 255) != info) return different(
                            i,
                            band,
                            "live opacity/emission " + (x0 + rx)
                                + ","
                                + (y0 + ry)
                                + ","
                                + (z0 + rz)
                                + " expected="
                                + (data.occupancy[pos] & 255)
                                + " observed="
                                + info);
                        if (!edge && ry > 0 && ry < data.h - 1) continue;
                        int voxel = (ly << 8) | j;
                        int sky = now == null ? (data.newHeight[col] <= ry ? 15 : 0) : LightCalculation.get(sun, voxel);
                        if (sky != data.observedSky(rx, ry, rz)
                            || LightCalculation.get(lamp, voxel) != data.observedBlock(rx, ry, rz))
                            return different(i, band, "live light boundary");
                    }
                }
            }
        }
        LOG.info("Revalidated light after an early read in " + (System.nanoTime() - started) / 1e6 + " ms");
        return true;
    }

    private void publish(byte[] old, byte[] predicted, byte[] target) {
        // Newly materialized sections need both complete channels, including their
        // previously implicit skylight. For an existing section never change an
        // unrelated nibble that another listener may have updated in the meantime.
        if (!earlyLight || old == null) System.arraycopy(predicted, 0, target, 0, 2048);
        else LightCalculation.merge(old, predicted, target);
    }

    void end(boolean complete) {
        if (!installed) return;
        installed = false;
        if (!complete) {
            repair();
            return;
        }
        boolean success = false;
        try {
            if (!stillExpected()) return;
            for (int i = 0; i < sections.length; i++) {
                byte[] sky = data.afterSun[i], lit = data.afterLamp[i];
                if (sky == null) continue;
                Chunk c = chunks[i / data.ny];
                int band = (y0 >> 4) + i % data.ny;
                ExtendedBlockStorage[] target = c.getBlockStorageArray();
                ExtendedBlockStorage current = target[band];
                if (current == null) target[band] = current = new ExtendedBlockStorage(band << 4, true);
                publish(data.beforeSun[i], sky, current.getSkylightArray().data);
                publish(data.beforeLamp[i], lit, current.getBlocklightArray().data);
                c.setChunkModified();
            }
            success = true;
        } finally {
            if (!success) repair();
        }
    }

    // A permission hook, collision or live network change can stop a commit part-way through.
    // Discard all predicted heights and let the native engine solve every affected column.
    private void repair() {
        LOG.info("Incomplete placement; restoring actual column heights and scheduling native relight");
        for (int i = 0; i < chunks.length; i++) {
            Chunk c = chunks[i];
            int dx = (i % data.nx) * 16, dz = (i / data.nx) * 16;
            for (int j = 0; j < 256; j++) {
                int x = j & 15, z = j >> 4, at = dx + x + (dz + z) * data.w;
                if (data.newHeight[at] == data.height[at]) continue;
                int old = data.height[at] + y0, predicted = data.newHeight[at] + y0;
                int y = Math.max(old, Math.max(c.heightMap[j], predicted));
                while (y > 0 && c.func_150808_b(x, y - 1, z) == 0) y--;
                c.heightMap[j] = y;
                c.heightMapMinimum = Math.min(c.heightMapMinimum, y);
                c.setChunkModified();
                for (int k = Math.max(0, Math.min(predicted, Math.min(y, old)) - 1); k
                    <= Math.min(255, Math.max(old, Math.max(predicted, y))); k++)
                    world.updateLightByType(EnumSkyBlock.Sky, x0 + dx + x, k, z0 + dz + z);
            }
        }
        for (int p : data.changes) {
            int cell = p >>> 8, col = cell / data.h, y = cell % data.h;
            world.updateLightByType(EnumSkyBlock.Block, x0 + col % data.w, y + y0, z0 + col / data.w);
            world.updateLightByType(EnumSkyBlock.Sky, x0 + col % data.w, y + y0, z0 + col / data.w);
        }
    }
}
