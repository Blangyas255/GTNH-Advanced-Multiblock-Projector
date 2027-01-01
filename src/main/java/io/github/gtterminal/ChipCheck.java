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
        if (!hasContext()) return;
        long now = System.nanoTime();
        Edit previousEdit = layout == null ? find(owner, now) : null;
        if (previousEdit != null) layout = previousEdit.layout;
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

    private static Edit find(Object owner, long now) {
        long thread = Thread.currentThread()
            .getId();
        for (Edit e : EDITED) if (e.thread == thread && now <= e.expiry && e.owner.get() == owner) return e;
        return null;
    }

    // Only the terminal's next survey of the same machine can use this path.
    // Do not extend the entry's lifetime or share any live world/material checks.
    static synchronized RecentLayout forSurvey(Object owner) {
        if (!active || unavailable || owner == null || Boolean.getBoolean("gtterminal.disableChipAirCheck"))
            return null;
        Edit e = find(owner, System.nanoTime());
        return e == null ? null : e.layout;
    }

    // The GTNL thread-local is set only around that controller's checkMachine.
    // Do not return a layout to a renderer, another mod's builder or a second machine.
    private static Edit match(Object exact) {
        try {
            Object owner = current.invoke(null);
            if (owner == null || exact != null && owner != exact) return null;
            return find(owner, System.nanoTime());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            unavailable = true;
            clear();
        }
        return null;
    }

    static synchronized boolean owns(Object target, RecentLayout layout) {
        if (!active || unavailable || layout == null) return false;
        Edit e = find(target, System.nanoTime());
        return e != null && e.layout == layout;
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

    private static boolean hasContext() {
        if (unavailable) return false;
        if (current != null) return true;
        try {
            current = Class.forName("com.science.gtnl.common.me.InterfaceNameControllerContext")
                .getMethod("current");
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError absent) {
            unavailable = true;
            return false;
        }
    }

    // Empty sites are checked before the player first uses the projector.
    // Never change the tier helper's contract outside this controller's check.
    public static synchronized boolean checkingChip() {
        if (!hasContext()) return false;
        try {
            Object owner = current.invoke(null);
            return owner != null && PreparedStructure.CHIP.equals(
                owner.getClass()
                    .getName());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailableContext) {
            unavailable = true;
            clear();
            return false;
        }
    }
}
