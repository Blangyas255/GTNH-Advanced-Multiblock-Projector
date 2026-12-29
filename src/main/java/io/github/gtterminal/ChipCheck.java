package io.github.gtterminal;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import com.gtnewhorizon.structurelib.structure.IStructureDefinition;

/**
 * GTNL's own controller scope brackets checkMachine in try/finally. Use its exact identity
 * to confine the air predicate fix to post-operation checks of this terminal's controller.
 * An older version with no such scope receives the original behavior.
 */
public final class ChipCheck {

    private static final class Edit {

        final WeakReference<Object> owner;
        final long expiry = System.nanoTime() + 15000000000L;
        final long thread = Thread.currentThread()
            .getId();
        RecentLayout layout;

        Edit(Object o, RecentLayout layout) {
            owner = new WeakReference<>(o);
            this.layout = layout;
        }
    }

    private static final List<Edit> EDITED = new ArrayList<>();
    private static volatile boolean active;
    private static Method current;
    private static boolean unavailable;
    private static int reused;

    private ChipCheck() {}

    static synchronized void clear() {
        EDITED.clear();
        active = false;
        reused = 0;
    }

    static void touched(Object owner) {
        touched(owner, null);
    }

    static synchronized void touched(Object owner, RecentLayout layout) {
        if (unavailable || owner == null
            || !PreparedStructure.CHIP.equals(
                owner.getClass()
                    .getName())
            || Boolean.getBoolean("gtterminal.disableChipAirCheck")) return;
        if (current == null) try {
            current = Class.forName("com.science.gtnl.common.me.InterfaceNameControllerContext")
                .getMethod("current");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            unavailable = true;
            return;
        }
        long now = System.nanoTime();
        if (layout == null) for (Edit e : EDITED) if (e.expiry >= now && e.owner.get() == owner
            && e.thread == Thread.currentThread()
                .getId())
            layout = e.layout;
        EDITED.removeIf(e -> e.expiry < now || e.owner.get() == null || e.owner.get() == owner);
        if (EDITED.size() >= 32) EDITED.remove(0);
        if (layout == null) layout = RecentLayout.start(owner);
        // Hold at most three large definitions. Other touched controllers retain
        // only their weak identity and continue to use the native layout provider.
        if (layout != null) {
            int count = 0;
            for (int i = EDITED.size() - 1; i >= 0; i--) {
                Edit previous = EDITED.get(i);
                if (previous.layout != null && ++count >= 3) previous.layout = null;
            }
        }
        EDITED.add(new Edit(owner, layout));
        active = true;
    }

    static void expire() {
        if (!active) return;
        synchronized (ChipCheck.class) {
            long now = System.nanoTime();
            EDITED.removeIf(e -> e.expiry < now || e.owner.get() == null);
            active = !EDITED.isEmpty();
        }
    }

    // The GTNL thread-local is set only around that controller's checkMachine.
    // Do not return a layout to a renderer, another mod's builder or a second machine.
    private static Edit match(Object exact) {
        try {
            Object owner = current.invoke(null);
            if (owner == null || exact != null && owner != exact) return null;
            long thread = Thread.currentThread()
                .getId(), now = System.nanoTime();
            for (Edit e : EDITED) if (e.thread == thread && e.expiry >= now && e.owner.get() == owner) return e;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            unavailable = true;
            clear();
        }
        return null;
    }

    static synchronized boolean owns(Object target, RecentLayout layout) {
        if (!active || unavailable || layout == null) return false;
        long thread = Thread.currentThread()
            .getId(), now = System.nanoTime();
        for (Edit e : EDITED)
            if (e.thread == thread && now <= e.expiry && e.owner.get() == target && layout == e.layout) return true;
        return false;
    }

    static IStructureDefinition<?> lookup(Object owner) {
        if (!active || owner == null
            || !PreparedStructure.CHIP.equals(
                owner.getClass()
                    .getName()))
            return null;
        synchronized (ChipCheck.class) {
            Edit e = match(owner);
            if (e == null || e.layout == null) return null;
            IStructureDefinition<?> layout = e.layout.valid();
            if (layout != null) reused++;
            return layout;
        }
    }

    static void remember(Object owner, IStructureDefinition<?> def) {
        if (!active || owner == null
            || !PreparedStructure.CHIP.equals(
                owner.getClass()
                    .getName()))
            return;
        synchronized (ChipCheck.class) {
            Edit e = match(owner);
            if (e != null && e.layout != null) e.layout.install(def);
        }
    }

    public static boolean edited() {
        if (!active) return false;
        synchronized (ChipCheck.class) {
            return match(null) != null;
        }
    }
}
