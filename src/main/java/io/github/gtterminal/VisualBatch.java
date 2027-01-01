package io.github.gtterminal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

// Only rendering is delayed. Do not delay packets, chunk state, inputs or tile ticks.
final class VisualBatch {

    private final Map<Long, Integer> columns = new HashMap<>();
    private final Map<Integer, Boolean> open = new HashMap<>();
    private final ArrayList<Object> held = new ArrayList<>();
    private long start, closed, last, bytes;
    private int idleFrames;
    private final java.util.IdentityHashMap<Object, Integer> waiting = new java.util.IdentityHashMap<>();
    private boolean requested;
    private boolean queued;

    void queued(boolean value) {
        queued = value;
    }

    boolean needsRequest() {
        return closed != 0 && !requested;
    }

    Map<Long, Integer> targets() {
        return columns;
    }

    void requested() {
        requested = true;
    }

    void expect(Object section, int previous) {
        waiting.put(section, previous);
    }

    void complete(Object section, int version) {
        Integer previous = waiting.get(section);
        if (previous != null && version - previous > 0) waiting.remove(section);
    }

    int remaining() {
        return waiting.size();
    }

    private static long key(int x, int z) {
        return (long) x << 32 | (z & 0xffffffffL);
    }

    boolean active() {
        return !columns.isEmpty();
    }

    void accept(SectionNotice note, long now) {
        int id = note.transaction;
        if (id < 0) {
            if (open.remove(-id) != null && open.isEmpty()) closed = now;
            return;
        }
        if (id == 0 || open.size() >= 4 || columns.size() + note.size > 4096) return;
        if (!active()) start = now;
        closed = 0;
        requested = false;
        open.put(id, true);
        for (int i = 0; i < note.size; i++) {
            long k = key(note.x[i], note.z[i]);
            columns.put(k, columns.getOrDefault(k, 0) | note.bits[i]);
        }
    }

    boolean matches(int x, int y, int z) {
        return y >= 0 && y < 16 && (columns.getOrDefault(key(x, z), 0) & (1 << y)) != 0;
    }

    void keep(Object job, long weight, long now) {
        held.add(job);
        bytes += weight;
        last = now;
        idleFrames = 0;
    }

    boolean afterFrame(long now) {
        if (closed != 0 && now != last) idleFrames++;
        return due(now);
    }

    boolean due(long now) {
        return bytes >= 160L * 1024 * 1024 || held.size() >= 6144
            || now - start >= 6000000000L
            || closed != 0 && (now - closed >= 3500000000L
                || requested && !queued && waiting.isEmpty() && idleFrames >= 2 && now - last >= 40000000L);
    }

    void release(ArrayList<Object> list) {
        if (!held.isEmpty()) list.addAll(0, held);
        idleFrames = 0;
        held.clear();
        waiting.clear();
        queued = false;
        requested = false;
        columns.clear();
        open.clear();
        start = closed = last = bytes = 0;
    }
}
