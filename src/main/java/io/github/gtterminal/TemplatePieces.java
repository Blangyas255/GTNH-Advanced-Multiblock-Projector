package io.github.gtterminal;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;

/**
 * Short lived, visual-only recording of the pieces requested by a detached controller.
 * Both mixins also run on servers. Keep this hook independent of all client classes.
 */
public final class TemplatePieces {

    private static final ThreadLocal<TemplatePieces> ACTIVE = new ThreadLocal<>();
    // Compiled arrays include navigation instructions between occupied runs.
    static final int MAX = 5242880;

    static final class Piece {

        final TerminalWalk.Part part;
        final ItemStack trigger;

        Piece(TerminalWalk.Part p, ItemStack t) {
            part = p;
            trigger = t;
        }
    }

    final List<Piece> parts = new ArrayList<>();
    private final IConstructable owner;
    private final IStructureDefinition<?> definition;
    private final World world;
    private final ItemStack trigger;
    private final ExtendedFacing basis;
    private final int y;
    private int cells;
    private boolean invalid;

    private TemplatePieces(IConstructable owner, IStructureDefinition<?> def, World world, ItemStack trigger,
        ExtendedFacing basis, int y) {
        this.owner = owner;
        this.definition = def;
        this.world = world;
        this.trigger = trigger;
        this.basis = basis;
        this.y = y;
    }

    static List<Piece> read(IConstructable owner, IStructureDefinition<?> def, World world, ItemStack trigger,
        ExtendedFacing basis, int y) {
        if (ACTIVE.get() != null || world == null || !world.isRemote || owner == null || basis == null) return null;
        TemplatePieces recording = new TemplatePieces(owner, def, world, trigger.copy(), basis, y);
        ACTIVE.set(recording);
        try {
            owner.construct(recording.trigger, true);
            return recording.invalid || recording.parts.isEmpty() ? null : recording.parts;
        } finally {
            ACTIVE.remove();
        }
    }

    // Most GT controllers enter here. Keep the actual trigger of each piece, including
    // per-piece channel overrides. Never run GT placement or an element visitor here.
    public static boolean capture(Object owner, String name, ItemStack stack, boolean hints, int a, int b, int c) {
        TemplatePieces t = ACTIVE.get();
        if (t == null || owner != t.owner) return false;
        if (!hints || stack == null || t.definition == null || name == null) {
            t.invalid = true;
            return true;
        }
        t.add(t.definition.getStructureFor(name), stack, t.basis, 0, 0, 0, a, b, c);
        return true;
    }

    // Direct StructureLib calls bypass buildPiece. Only intercept the private dummy world.
    public static boolean walk(World w, IStructureElement<?>[] elements, ExtendedFacing facing, int x, int y, int z,
        int a, int b, int c, String kind) {
        TemplatePieces t = ACTIVE.get();
        if (t == null || w != t.world) return false;
        if (!"spawnHint".equals(kind)) {
            t.invalid = true;
            return true;
        }
        t.add(elements, t.trigger, facing, x, y - t.y, z, a, b, c);
        return true;
    }

    private void add(IStructureElement<?>[] e, ItemStack config, ExtendedFacing f, int x, int y, int z, int a, int b,
        int c) {
        if (invalid || e == null
            || e.length == 0
            || e.length > MAX - cells
            || parts.size() >= 4096
            || f == null
            || !bounded(x)
            || !bounded(y)
            || !bounded(z)
            || !bounded(a)
            || !bounded(b)
            || !bounded(c)) {
            invalid = true;
            throw new IllegalArgumentException("Invalid preview piece");
        }
        cells += e.length;
        parts.add(new Piece(new TerminalWalk.Part(e, f, x, y, z, a, b, c), config.copy()));
    }

    private static boolean bounded(int v) {
        return v >= -32767 && v <= 32767;
    }
}
