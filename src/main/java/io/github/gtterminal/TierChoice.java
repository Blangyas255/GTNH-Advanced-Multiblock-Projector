package io.github.gtterminal;

/**
 * Small, ordered messages in the already-open vanilla menu. No client NBT or coordinates.
 * Only a complete in-range selection changes a value, once.
 */
final class TierChoice {

    static final int PICK = 153, PAGE = 171, APPLY = 180, BASE = 256 - APPLY;
    private int selected = -1, high = -1;
    Option option;
    int value;

    void clear() {
        selected = -1;
        high = -1;
        option = null;
    }

    boolean accept(int key, boolean ultimate) {
        option = null;
        if (key >= PICK && key < PAGE) {
            clear();
            int idx = key - PICK;
            if (idx >= Option.ALL.length || !Option.ALL[idx].numeric()) return false;
            selected = idx;
            return true;
        }
        if (selected >= 0 && key >= PAGE && key < APPLY && high < 0) {
            high = (key - PAGE) * BASE;
            if (Option.ALL[selected].clamp(Math.max(1, high), ultimate) >= high) return true;
        } else if (selected >= 0 && high >= 0 && key >= APPLY && key < 256) {
            Option op = Option.ALL[selected];
            int n = high + key - APPLY;
            clear();
            if (n == op.clamp(n, ultimate)) {
                option = op;
                value = n;
                return true;
            }
        }
        clear();
        return false;
    }
}
