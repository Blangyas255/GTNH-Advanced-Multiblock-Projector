package io.github.gtterminal;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;

/** Execution scope exists only during a terminal operation. Never retain a server walker across ticks. */
public final class TerminalWalk {

    private static final ThreadLocal<TerminalWalk> ACTIVE = new ThreadLocal<>();
    final World world;
    final Map<Part, Cursor> parts = new HashMap<>();
    Map<IStructureElement<?>[], NativePlan.Path> templates;
    final boolean preview;
    com.gtnewhorizon.structurelib.alignment.enumerable.Flip flip;
    AeSupply supply;
    long deadline;
    int visited, steps, section, shadows;

    boolean heavy() {
        return updates != null;
    }

    boolean yielded, unloaded, nested, large, stopped, debitError;

    TerminalWalk(World world, boolean preview) {
        this.world = world;
        this.preview = preview;
    }

    // The active builder never shares a cursor or visitor across jobs. GTNL's
    // post-build check can separately reuse one verified static layout for its owner.
    private Object fixedOwner;
    private MachineUpdates updates;
    boolean deferredCheck, instant;

    public static boolean deferCheck(Object owner) {
        TerminalWalk op = ACTIVE.get();
        if (op == null || op.updates == null || op.fixedOwner != owner || op.nested || op.supply == null) return false;
        op.deferredCheck = true;
        return true;
    }

    boolean placeCasing(int x, int y, int z, net.minecraft.block.Block block, int meta, int flags) {
        return MachineUpdates.write(updates, world, x, y, z, block, meta, flags);
    }

    void finishCasings(net.minecraft.tileentity.TileEntity tile) {
        if (updates != null) updates.finishCasings(tile);
    }

    void finish() {
        if (updates != null) updates.flush();
    }

    private IStructureDefinition<?> definition;

    void useDefinition(Object owner, IStructureDefinition<?> data) {
        if (fixedOwner == owner && !preview) definition = data;
    }

    void allowFixedShape(Object owner) {
        if (preview || owner == null) return;
        switch (owner.getClass()
            .getName()) {
            case "com.science.gtnl.common.machine.multiblock.RealArtificialStar":
            case "com.science.gtnl.common.machine.multiblock.LapotronChip":
            case "com.science.gtnl.common.machine.multiblock.GenerationEarthEngine":
            case "com.science.gtnl.common.machine.multiblock.LibraryOfRuina":
            case "com.science.gtnl.common.machine.multiblock.WhiteNightGenerator":
            case "com.science.gtnl.common.machine.multiblock.wireless.KerrNewmanHomogenizer":
                fixedOwner = owner;
                updates = MachineUpdates.forTarget(world, owner);
        }
    }

    public static IStructureDefinition<?> lookup(Object owner) {
        TerminalWalk op = ACTIVE.get();
        if (op == null) return ChipCheck.lookup(owner);
        return owner != null && owner == op.fixedOwner ? op.definition : null;
    }

    public static void remember(Object owner, IStructureDefinition<?> snapshot) {
        TerminalWalk op = ACTIVE.get();
        if (op == null) {
            ChipCheck.remember(owner, snapshot);
            return;
        }
        if (owner != null && owner == op.fixedOwner && op.definition == null) op.definition = snapshot;
    }

    // A third-party definition can change identity on each call. Do not keep unbounded
    // stale arrays or resume through a shape change. Track by ordinal for this check
    // only. The actual walk still uses the exact native structure and its cursor.
    private final Map<Integer, Part> previous = new HashMap<>();
    private boolean restarted;
    private int stalled;

    boolean changedRepeatedly(int consumed) {
        if (!restarted || consumed > 0 || !yielded) stalled = 0;
        else stalled++;
        return stalled >= 4;
    }

    void enter(long stop) {
        if (ACTIVE.get() != null) throw new IllegalStateException("Nested terminal action");
        deadline = stop;
        visited = steps = section = shadows = 0;
        yielded = unloaded = nested = stopped = restarted = false;
        ACTIVE.set(this);
    }

    void leave() {
        supply = null;
        ACTIVE.remove();
    }

    public static boolean deferSync(Object inventory) {
        TerminalWalk w = ACTIVE.get();
        return w != null && w.supply != null && w.supply.deferPlayerSync(inventory);
    }

    public static <T> Boolean route(IStructureElement<T>[] elements, World world, ExtendedFacing facing, int x, int y,
        int z, int a, int b, int c, IStructureWalker<T> visitor, String kind) {
        TerminalWalk op = ACTIVE.get();
        if (op == null || op.world != world || op.nested) return null;
        if (op.preview != "spawnHint".equals(kind)) return null;
        if (op.unloaded || op.yielded || op.debitError) return false;
        if (op.preview && op.flip != null) facing = facing.with(op.flip);
        Part key = new Part(elements, facing, x, y, z, a, b, c);
        if (op.preview) {
            TerminalPreview.enqueue(key, visitor);
            return true;
        }
        op.section++;
        if (elements.length > 384 || op.section > 1) op.large = true;
        Part old = op.previous.put(op.section, key);
        if (old != null && old.elements != key.elements && old.sameOrigin(key) && !op.parts.containsKey(key)) {
            op.parts.remove(old);
            op.restarted = true;
        }
        Cursor cursor = op.parts.get(key);
        if (cursor == null) {
            cursor = new Cursor(key);
            NativePlan.Path path = op.templates == null ? null : op.templates.get(elements);
            if (path != null && path.matches(elements)) {
                cursor.path = path;
                cursor.nextCompiled();
            }
            op.parts.put(key, cursor);
        }
        op.nested = true;
        try {
            if (cursor.index >= elements.length) return true;
            if (!op.instant && op.updates != null && !cursor.prepare(op.deadline, false)) {
                op.yielded = true;
                return false;
            }
            // Leave all placement, inventory and controller checks in the native visitor.
            // Budget exhaustion and rejection both return false. Revisit that position next time.
            while (cursor.index < elements.length) {
                // A single placement or the previous piece's native validation can be costly.
                // Check before every next step, but always let a resumed cursor make progress.
                if (op.steps > 0 && (op.steps >= (op.instant ? 1048576 : 16384) || op.shadows >= 12000
                    || System.nanoTime() >= op.deadline)) {
                    op.yielded = true;
                    return false;
                }
                op.steps++;
                IStructureElement<T> element = elements[cursor.index];
                if (cursor.navigate(element)) continue;
                int[] pos = cursor.position();
                if (!world.blockExists(pos[0], pos[1], pos[2])) {
                    op.unloaded = true;
                    return false;
                }
                op.visited++;
                // Count the change in sky column height, not just the number of writes.
                // New shadows have a cost on the next world tick even when the write is cheap.
                int height = !op.instant && op.updates != null && !world.provider.hasNoSky
                    ? world.getHeightValue(pos[0], pos[2])
                    : 256;
                op.supply.beginElement();
                boolean more;
                if (op.updates != null) op.updates.begin(pos[0], pos[1], pos[2], false);
                try {
                    more = cursor.call(element, visitor, world);
                } finally {
                    if (op.updates != null) op.updates.end();
                    op.supply.endElement();
                }
                if (pos[1] >= height) op.shadows += Math.max(0, world.getHeightValue(pos[0], pos[2]) - height);
                // Native helpers may return ACCEPT after undoing a failed withdrawal.
                if (op.supply.failedDebit()) {
                    op.debitError = true;
                    return false;
                }
                if (!more) {
                    op.stopped = true;
                    return false;
                }
                cursor.advance();
            }
            return true;
        } finally {
            op.nested = false;
        }
    }

    static final class Part {

        final IStructureElement<?>[] elements;
        final ExtendedFacing facing;
        final int x, y, z, a, b, c;

        Part(IStructureElement<?>[] elements, ExtendedFacing facing, int x, int y, int z, int a, int b, int c) {
            this.elements = elements;
            this.facing = facing;
            this.x = x;
            this.y = y;
            this.z = z;
            this.a = a;
            this.b = b;
            this.c = c;
        }

        public boolean equals(Object obj) {
            if (!(obj instanceof Part)) return false;
            Part o = (Part) obj;
            return elements == o.elements && sameOrigin(o);
        }

        boolean sameOrigin(Part o) {
            return facing == o.facing && a == o.a && b == o.b && c == o.c && x == o.x && y == o.y && z == o.z;
        }

        public int hashCode() {
            return 31 * System.identityHashCode(elements) + 31 * (31 * a + b) + c + 31 * (31 * x + y) + z;
        }
    }

    // Only used by verified fixed layouts after their static cells were paid for and
    // committed. Keep unresolved native cells in their original order including the exact
    // A/B/C offsets, so stop-on-hatch resumes at the same slot as the regular visitor.
    static final class Remainder {

        private final Part part;
        private int[] entries = new int[128];
        private int used;

        Remainder(Part piece) {
            part = piece;
        }

        void keep(int index, int a, int b, int c) {
            if (entries == null) return;
            if (used >= 32768) {
                entries = null;
                return;
            }
            if (used == entries.length) entries = java.util.Arrays.copyOf(entries, used * 2);
            entries[used++] = index;
            entries[used++] = a;
            entries[used++] = b;
            entries[used++] = c;
        }

        void install(TerminalWalk walk) {
            if (entries == null || !walk.instant || walk.parts.containsKey(part)) return;
            Cursor cursor = new Cursor(part);
            cursor.rest = this;
            cursor.jump();
            walk.parts.put(part, cursor);
        }
    }

    static final class Cursor {

        final Part part;
        final int[] abc, xyz = new int[3];
        int index;
        private ColumnOrder order;
        private Remainder rest;
        private NativePlan.Path path;

        private void nextCompiled() {
            if (offset >= path.used) {
                index = part.elements.length;
                return;
            }
            index = path.route[offset++];
            abc[0] = path.route[offset++] - part.a;
            abc[1] = path.route[offset++] - part.b;
            abc[2] = path.route[offset++] - part.c;
        }

        private int offset;

        private void jump() {
            if (offset >= rest.used) {
                index = part.elements.length;
                return;
            }
            index = rest.entries[offset++];
            abc[0] = rest.entries[offset++];
            abc[1] = rest.entries[offset++];
            abc[2] = rest.entries[offset++];
        }

        boolean prepare(long until, boolean remove) {
            if (path != null || part.elements.length < 32768
                || part.elements.length > 1048576
                || Boolean.getBoolean("gtterminal.disableSpatialOrder")) return true;
            if (order == null) order = new ColumnOrder(part, remove);
            return order.ready || order.plan(this, until);
        }

        Cursor(Part part) {
            this.part = part;
            abc = new int[] { -part.a, -part.b, -part.c };
        }

        boolean navigate(IStructureElement<?> element) {
            if (!element.isNavigating()) return false;
            abc[0] = (element.resetA() ? -part.a : abc[0]) + element.getStepA();
            abc[1] = (element.resetB() ? -part.b : abc[1]) + element.getStepB();
            abc[2] = (element.resetC() ? -part.c : abc[2]) + element.getStepC();
            index++;
            return true;
        }

        int[] position() {
            part.facing.getWorldOffset(abc, xyz);
            xyz[0] += part.x;
            xyz[1] += part.y;
            xyz[2] += part.z;
            return xyz;
        }

        <T> boolean call(IStructureElement<T> e, IStructureWalker<T> visitor, World w) {
            return visitor.visit(e, w, xyz[0], xyz[1], xyz[2], abc[0], abc[1], abc[2]);
        }

        void advance() {
            if (path != null) nextCompiled();
            else if (rest != null) jump();
            else if (order != null && order.ready && !order.ordinary) order.advance(this);
            else {
                index++;
                abc[0]++;
            }
        }
    }
}
