package io.github.gtterminal;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

/**
 * Read-only preflight for StructureLib providers, including future add-ons. It compiles
 * the relative coordinates in declared order, independent of the number of repetitions.
 * Never invoke construct(false), survivalConstruct, check or a placement callback from
 * a preview. Only a real call to the controller can activate a compiled visitor path.
 */
final class NativePlan {

    private final PreparedStructure root;
    private final ArrayList<Path> paths = new ArrayList<>();
    private final IdentityHashMap<IStructureElement<?>[], Path> compiled = new IdentityHashMap<>();
    private Object context;
    private int current, total, compiledCells;
    private boolean scanned, incomplete;
    private Path selected;
    private java.util.Set<Long> distinct;
    static final String DOOR = "com.Nxer.TwistSpaceTechnology.common.machine.TST_MiracleDoor";
    static final String LHC = "gregtech.common.tileentities.machines.multi.beamcrafting.MTELargeHadronCollider";

    // Offsets mirror the controller's public construct/survivalConstruct contract in GTNH 2.9.3.
    // Fetch the parts from this runtime's definition. No geometry or placed state is hard-coded.
    static java.util.List<TerminalWalk.Part> collider(StructureDefinition<?> def, ItemStack trigger,
        ExtendedFacing basis, int x, int y, int z) {
        String[] names = { "main", "EM", "Weak", "Strong", "Grav" };
        int[][] origin = { { 54, 4, 1 }, { 7, -1, -113 }, { 7, -1, -9 }, { 57, -1, -59 }, { -47, -1, -59 } };
        int n = 1 + Math.max(1, Math.min(trigger.stackSize, 4));
        ArrayList<TerminalWalk.Part> pieces = new ArrayList<>(n);
        if (def.getStructures()
            .size() != names.length || basis == null) throw new IllegalArgumentException("Changed collider");
        for (int i = 0; i < n; i++) {
            IStructureElement<?>[] cells = def.getStructures()
                .get(names[i]);
            if (cells == null || cells.length == 0 || cells.length > 65536)
                throw new IllegalArgumentException("Missing collider piece");
            int[] o = origin[i];
            pieces.add(new TerminalWalk.Part(cells, basis, x, y, z, o[0], o[1], o[2]));
        }
        return pieces;
    }

    private int anchors;
    private int at;
    private final int[] xyz = new int[3], abc = new int[3];
    private int unloaded;

    NativePlan(PreparedStructure root) {
        this.root = root;
        context = root.owner;
    }

    static final class Path {

        final IStructureElement<?>[] elements;
        final IStructureElement<?>[] snapshot;
        final TerminalWalk.Cursor scan;
        final int[] route;
        private BitSet occupied;
        private int width, height;
        int used;
        TerminalWalk.Part origin;

        Path(IStructureElement<?>[] elements) {
            this.elements = elements;
            snapshot = elements.clone();
            scan = new TerminalWalk.Cursor(new TerminalWalk.Part(snapshot, ExtendedFacing.DEFAULT, 0, 0, 0, 0, 0, 0));
            route = new int[elements.length * 4];
        }

        // StructureLib compiles '~' as a skip but marks it occupied. Take only a
        // private copy of the bit set. If this optional representation changes, use
        // geometry only. Offsets are never used to write or authorise a replacement.
        private static Object read(Object target, String key) throws ReflectiveOperationException {
            Field f = target.getClass()
                .getDeclaredField(key);
            f.setAccessible(true);
            return f.get(target);
        }

        void locate(StructureDefinition<?> definition, String piece) {
            try {
                Object space = ((Map<?, ?>) read(definition, "occupiedSpaces")).get(piece);
                if (space == null) return;
                width = (Integer) read(space, "sizeA");
                height = (Integer) read(space, "sizeB");
                int d = (Integer) read(space, "sizeC");
                if (width < 1 || height < 1 || d < 1 || (long) width * height * d > 16777216L) return;
                Object bits = read(space, "occupied");
                if (bits instanceof BitSet) occupied = (BitSet) ((BitSet) bits).clone();
            } catch (ReflectiveOperationException | RuntimeException | LinkageError noMarker) {
                occupied = null;
            }
        }

        // This fallback is deliberately called only by the template viewer.
        // Sparse definitions store triples instead of an occupied bit set.
        void locateSparsePreview(StructureDefinition<?> definition, String piece) {
            if (occupied != null) return;
            try {
                Object space = ((Map<?, ?>) read(definition, "occupiedSpaces")).get(piece);
                if (space == null || width < 1 || height < 1) return;
                int d = (Integer) read(space, "sizeC");
                if (d < 1 || (long) width * height * d > 16777216L) return;
                Object set = read(space, "sparseOccupied");
                if (!(set instanceof java.util.Set) || ((java.util.Set<?>) set).size() > 1048576) return;
                BitSet bits = new BitSet();
                for (Object point : (java.util.Set<?>) set) {
                    com.gtnewhorizon.structurelib.util.Vec3Impl p = (com.gtnewhorizon.structurelib.util.Vec3Impl) point;
                    int a = p.get0(), b = p.get1(), c = p.get2();
                    if (a < 0 || a >= width || b < 0 || b >= height || c < 0 || c >= d) return;
                    bits.set((c * height + b) * width + a);
                }
                occupied = bits;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
                occupied = null;
            }
        }

        void step() {
            if (scan.navigate(snapshot[scan.index])) return;
            int a = scan.abc[0], b = scan.abc[1], c = scan.abc[2];
            if (a < 0 || b < 0 || c < 0 || a > 32767 || b > 32767 || c > 32767)
                throw new IllegalArgumentException("Invalid shape offset");
            if (occupied != null) {
                long position = ((long) c * height + b) * width + a;
                if (a >= width || b >= height || position > 16777216 || !occupied.get((int) position)) occupied = null;
                else occupied.clear((int) position);
            }
            route[used++] = scan.index;
            route[used++] = a;
            route[used++] = b;
            route[used++] = c;
            scan.advance();
        }

        int[] anchor() {
            if (occupied == null || occupied.cardinality() != 1) return null;
            int bit = occupied.nextSetBit(0);
            return new int[] { bit % width, bit / width % height, bit / width / height };
        }

        void finish(TileEntity tile, ExtendedFacing facing) {
            if (occupied != null && facing != null && occupied.cardinality() == 1) {
                int bit = occupied.nextSetBit(0);
                origin = new TerminalWalk.Part(
                    elements,
                    facing,
                    tile.xCoord,
                    tile.yCoord,
                    tile.zCoord,
                    bit % width,
                    bit / width % height,
                    bit / width / height);
            }
            occupied = null;
        }

        boolean matches(IStructureElement<?>[] current) {
            if (elements != current || snapshot.length != current.length) return false;
            for (int i = 0; i < current.length; i++) if (snapshot[i] != current[i]) return false;
            return true;
        }
    }

    private Path add(IStructureElement<?>[] elements) {
        if (elements == null || elements.length < 1 || compiled.containsKey(elements)) return null;
        if (elements.length > 524288 - total || paths.size() >= 256) {
            incomplete = true;
            return null;
        }
        total += elements.length;
        Path p = new Path(elements);
        compiled.put(elements, p);
        paths.add(p);
        return p;
    }

    private void init() throws ReflectiveOperationException {
        if (root.owner instanceof MagicStructure) {
            context = root.tile;
            for (TerminalWalk.Part part : ((MagicStructure) root.owner).layout(root.trigger)) {
                Path p = add(part.elements);
                if (p != null) p.origin = part;
            }
            return;
        }
        Object raw;
        try {
            raw = root.owner.getClass()
                .getMethod("getStructureDefinition")
                .invoke(root.owner);
        } catch (NoSuchMethodException missing) {
            return;
        }
        if (!(raw instanceof StructureDefinition)) {
            // Some adapters implement IStructureDefinition directly. Only inspect
            // arrays they expose. Never synthesize a controller offset or palette.
            incomplete = true;
            if (raw instanceof com.gtnewhorizon.structurelib.structure.IStructureDefinition) {
                try {
                    Object all = raw.getClass()
                        .getMethod("getStructures")
                        .invoke(raw);
                    if (all instanceof Map) for (Object v : ((Map<?, ?>) all).values()) {
                        if (v instanceof IStructureElement[]) add((IStructureElement<?>[]) v);
                        if (paths.size() >= 256) break;
                    }
                } catch (NoSuchMethodException noList) {}
                if (paths.isEmpty()) add(
                    ((com.gtnewhorizon.structurelib.structure.IStructureDefinition<?>) raw).getStructureFor("main"));
            }
            return;
        }
        StructureDefinition<?> def = (StructureDefinition<?>) raw;
        if (LHC.equals(
            root.owner.getClass()
                .getName())) {
            distinct = new java.util.HashSet<>(16384);
            for (TerminalWalk.Part part : collider(
                def,
                root.trigger,
                root.facing,
                root.tile.xCoord,
                root.tile.yCoord,
                root.tile.zCoord)) {
                Path path = add(part.elements);
                if (path != null) path.origin = part;
                else incomplete = true;
            }
            return;
        }
        for (Map.Entry<String, ? extends IStructureElement<?>[]> e : def.getStructures()
            .entrySet()) {
            Path p = add(e.getValue());
            if (p != null) p.locate(def, e.getKey());
            // TST declares a second diagnostic template with the same anchor.
            // Its actual survivalConstruct invokes only mainMiracleDoor.
            if (DOOR.equals(
                root.owner.getClass()
                    .getName())
                && "mainMiracleDoor".equals(e.getKey())) selected = p;
        }
    }

    boolean prepare(long end) throws ReflectiveOperationException {
        if (!scanned) {
            init();
            scanned = true;
        }
        int next = 0;
        while (current < paths.size()) {
            Path p = paths.get(current);
            while (p.scan.index < p.elements.length) {
                if ((next++ & 127) == 0 && System.nanoTime() >= end) return false;
                p.step();
            }
            p.finish(root.tile, root.facing);
            compiledCells += p.used / 4;
            if (p.origin != null) anchors++;
            current++;
        }
        boolean magic = context == root.tile && root.owner instanceof MagicStructure;
        if (!magic && (incomplete || anchors != paths.size())) return true;
        boolean variants = !magic && distinct == null && paths.size() > 1;
        while (at < paths.size()) {
            Path p = paths.get(at);
            TerminalWalk.Part origin = p.origin;
            if (origin != null) while (position < p.used) {
                if ((next++ & 31) == 0 && System.nanoTime() >= end) return false;
                int j = position;
                position += 4;
                abc[0] = p.route[j + 1] - origin.a;
                abc[1] = p.route[j + 2] - origin.b;
                abc[2] = p.route[j + 3] - origin.c;
                origin.facing.getWorldOffset(abc, xyz);
                int x = origin.x + xyz[0], y = origin.y + xyz[1], z = origin.z + xyz[2];
                if (x == origin.x && y == origin.y && z == origin.z) continue;
                if (!root.world.blockExists(x, y, z)) {
                    unloaded++;
                    continue;
                }
                // All anchored alternatives are checked for chunk availability. Never add the
                // bills of mutually exclusive structures, nor choose a variant by iteration order.
                if (variants && p != selected) continue;
                if (distinct != null && !distinct.add(((long) x << 38) | ((z & 0x3ffffffL) << 12) | (y & 4095)))
                    continue;
                if (root.world.getBlock(x, y, z) != Blocks.air) continue;
                IStructureElement<?> el = p.elements[p.route[j]];
                if (el == StructureUtility.isAir() || el == StructureUtility.notAir()) continue;
                // A list of alternative hatches or valves is not a mandatory material.
                if (el instanceof IStructureElementChain) {
                    root.book.unknown++;
                    continue;
                }
                ItemStack s = Ingredient.exact(context, el, root.world, x, y, z, root.trigger, root.env, null, 0);
                root.book.add(s, x, y, z);
            }
            position = 0;
            at++;
        }
        return true;
    }

    private int position;

    int cells() {
        return compiledCells;
    }

    boolean ready() {
        return compiledCells > 0;
    }

    boolean instant() {
        return ready() && !incomplete
            && unloaded == 0
            && compiledCells <= 16384
            && (anchors == paths.size() || root.owner instanceof MagicStructure);
    }

    void install(TerminalWalk walk) {
        if (ready()) walk.templates = compiled;
    }

    String details() {
        return "layouts=" + paths.size()
            + " anchors="
            + anchors
            + " cells="
            + compiledCells
            + (distinct == null ? "" : " unique=" + distinct.size())
            + " billableTypes="
            + root.book.lines.size()
            + " ambiguous="
            + root.book.unknown
            + " unloaded="
            + unloaded;
    }
}
