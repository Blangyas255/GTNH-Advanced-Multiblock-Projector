package io.github.gtterminal;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

/**
 * Exact, unambiguous vacant cells from one local server plan. The wire never supplies an
 * item, quantity, world or coordinate for crafting. Air checks are repeated before an order.
 */
final class MaterialBook {

    static final int TYPES = 128;
    final Map<Integer, Line> lines = new LinkedHashMap<>();
    private final Line[] last = new Line[128];
    int unknown;

    static final class Line {

        final ItemStack item;
        int size;
        private long[] coords = new long[32];

        Line(ItemStack stack) {
            item = stack.copy();
        }

        void add(int x, int y, int z) {
            if (size == coords.length) coords = Arrays.copyOf(coords, size * 2);
            coords[size++] = ((long) x << 38) | ((z & 0x3ffffffL) << 12) | (y & 4095);
        }

        int vacancies(World w) {
            int n = 0;
            for (int i = 0; i < size; i++) {
                long p = coords[i];
                int x = (int) (p >> 38), z = (int) (p << 26 >> 38), y = (int) (p & 4095);
                if (!w.blockExists(x, y, z)) return -1;
                if (w.getBlock(x, y, z) == Blocks.air) n++;
            }
            return n;
        }
    }

    void add(ItemStack s, int x, int y, int z) {
        add(-1, s, x, y, z);
    }

    void add(int id, ItemStack s, int x, int y, int z) {
        Line l = id < 0 ? null : last[id];
        if (l == null) {
            if (!Ingredient.plain(s)) {
                unknown++;
                return;
            }
            int k = Ingredient.key(s);
            l = lines.get(k);
            if (l == null) {
                if (lines.size() >= TYPES) {
                    unknown++;
                    return;
                }
                l = new Line(s);
                lines.put(k, l);
            }
            if (id >= 0) last[id] = l;
        }
        l.add(x, y, z);
    }
}
