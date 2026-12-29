package io.github.gtterminal;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.item.ItemStack;

/**
 * Accumulate failed simulations only. If two recipes both need a shared
 * ingredient, compare their joint need with the single starting stock once.
 */
final class MissingInputs {

    static final class Entry {

        final int key;
        int required, available;

        Entry(int key) {
            this.key = key;
        }

        int deficit() {
            return Math.max(0, required - available);
        }
    }

    final Map<Integer, Entry> entries = new LinkedHashMap<>();
    int omitted;

    void clear() {
        entries.clear();
        omitted = 0;
    }

    void add(ItemStack stack, long required, long available) {
        if (required <= 0) return;
        if (!Ingredient.plain(stack) || required > Integer.MAX_VALUE || available < 0) {
            omitted++;
            return;
        }
        add(Ingredient.key(stack), required, available);
    }

    void add(int key, long required, long available) {
        Entry row = entries.get(key);
        if (required <= 0 || available < 0
            || key <= 0
            || required > Integer.MAX_VALUE
            || row == null && entries.size() >= MaterialBook.TYPES
            || row != null && required > Integer.MAX_VALUE - row.required) {
            omitted++;
            return;
        }
        if (row == null) {
            row = new Entry(key);
            entries.put(key, row);
        }
        row.required += (int) required;
        // Requests are clamped to the required amount, so this is the largest
        // confirmed stock, never a sum of multiple views of the same inventory.
        row.available = Math.max(row.available, (int) Math.min(Integer.MAX_VALUE, available));
    }

    int count() {
        int n = 0;
        for (Entry e : entries.values()) if (e.deficit() > 0) n++;
        return n;
    }

    int emit(int[] dst, int i) {
        for (Entry e : entries.values()) if (e.deficit() > 0) {
            dst[i++] = e.key;
            dst[i++] = e.required;
            dst[i++] = 0;
            dst[i++] = e.available;
            dst[i++] = 0;
            dst[i++] = e.deficit();
            dst[i++] = CraftOrders.RAW;
        }
        return i;
    }
}
