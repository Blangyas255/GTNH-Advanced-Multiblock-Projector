package io.github.gtterminal;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

// Client-thread ownership transfers on take. Never dispose a model being displayed.
final class ModelHistory<K, V> {

    private static final class Entry<K, V> {

        final K key;
        final V value;
        final int cost;

        Entry(K k, V v, int cost) {
            key = k;
            value = v;
            this.cost = cost;
        }
    }

    private final ArrayDeque<Entry<K, V>> entries = new ArrayDeque<>();
    private final BiPredicate<K, K> same;
    private final ToIntFunction<V> weight;
    private final Consumer<V> release;
    private final int capacity, budget;
    private int total;

    ModelHistory(int capacity, int budget, BiPredicate<K, K> same, ToIntFunction<V> weight, Consumer<V> release) {
        this.capacity = capacity;
        this.budget = budget;
        this.same = same;
        this.weight = weight;
        this.release = release;
    }

    V take(K key) {
        for (Iterator<Entry<K, V>> it = entries.iterator(); it.hasNext();) {
            Entry<K, V> e = it.next();
            if (same.test(key, e.key)) {
                it.remove();
                total -= e.cost;
                return e.value;
            }
        }
        return null;
    }

    void save(K key, V value) {
        V old = take(key);
        if (old != null && old != value) release.accept(old);
        int cost = weight.applyAsInt(value);
        // Allow a single oversized scene so reopening it is still cheap.
        while (!entries.isEmpty() && (entries.size() >= capacity || total + cost > budget)) evict();
        entries.addLast(new Entry<>(key, value, cost));
        total += cost;
    }

    private void evict() {
        Entry<K, V> e = entries.removeFirst();
        total -= e.cost;
        release.accept(e.value);
    }

    void clear() {
        while (!entries.isEmpty()) evict();
    }
}
