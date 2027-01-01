package io.github.gtterminal;

/**
 * Coordinates in Minecraft's scaled GUI units. The same rectangles own drawing,
 * picking and drag capture, including after changing GUI scale with an open screen.
 */
final class TerminalLayout {

    static final int SIDE = 362, BOTH = 392, DIALOG = 390;
    final int x = 6, y = 30, w, h, left, right, top, libraryTop, gridHeight, rows, modelX, modelY, modelW, modelH;
    final boolean library, controls;
    static final int PICK_LEFT = 17, PICK_WIDTH = 136, PICK_END = PICK_LEFT + PICK_WIDTH;
    static final int PICK_MARGIN = 8, PICK_ROW = PICK_WIDTH - 2 * PICK_MARGIN, PICK_NAME = PICK_ROW - 4;
    static final int FIELD_PAD = 4;

    TerminalLayout(int width, int height, boolean library, boolean controls) {
        this(width, height, library, controls, false);
    }

    TerminalLayout(int width, int height, boolean library, boolean controls, boolean choosing) {
        w = width - 12;
        h = height - 55;
        left = x + 11;
        right = x + w - 189;
        top = y + 45;
        libraryTop = y + 20;
        gridHeight = Math.max(42, y + h - libraryTop - 78 - 3);
        rows = Math.max(1, gridHeight / 35);
        this.library = library;
        // On a narrow screen the inspector temporarily replaces the settings,
        // leaving the picked block and the rest of the model reachable.
        boolean inspect = choosing && !library;
        this.controls = controls && (!library || width >= BOTH) && (!inspect || right - 4 - (PICK_END + 12) >= 104);
        modelX = library ? left + 180 : inspect ? PICK_END + 12 : x + 6;
        modelY = y + 43;
        modelW = Math.max(0, (this.controls ? right - 4 : x + w - 6) - modelX);
        modelH = h - 62;
    }

    boolean showModel() {
        return modelW >= 84 && modelH >= 48;
    }

    int rowY(int row) {
        return row * gridHeight / rows;
    }

    int rowAt(int offset) {
        return ((offset + 1) * rows - 1) / gridHeight;
    }

    int cardHeight(int row) {
        return rowY(row + 1) - rowY(row) - 2;
    }

    int maxRow(int count) {
        return Math.max(0, (count + 3) / 4 - rows);
    }

    static int insetForLabel(int w) {
        return w <= 12 ? 1 : w < 18 ? 2 : w < 36 ? 3 : 4;
    }

    // FontRenderer's advance includes a trailing space between glyphs. Its
    // 9-unit line box also includes leading. Center the ink on the button
    // face, snapping only the final position to a physical display pixel.
    static float snap(float offset, int pixels) {
        return Math.round(offset * pixels) / (float) pixels;
    }

    static float textX(int w, int advance, float scale, int fontHeight, int pixels, boolean wideLast) {
        float trailing = fontHeight == 9 ? (wideLast ? 1.5f : 1f) : 0f;
        return snap(Math.max(0, (w - Math.max(0, advance - trailing) * scale) * .5f), pixels);
    }

    static float textY(int h, float scale, int fontHeight, int pixels, boolean wide, boolean unicode) {
        float mid = fontHeight == 9 ? (wide ? 4f : unicode ? 4.5f : 3.5f) : fontHeight * .5f;
        return snap(Math.max(0, h * .5f - mid * scale), pixels);
    }

    static int faceHeight(int h, int style) {
        return h < 5 || style >= 4 ? h : h - Math.min(2, h - 5);
    }

    static int middle(int origin, int span, int extent) {
        return origin + (span - extent + 1) / 2;
    }

    static int buttonRow(int y, int span, int h) {
        return middle(y, span, faceHeight(h, 0));
    }

    static int homeRow(int top, int i) {
        return top + 47 + 16 * i;
    }

    static int paletteY(int height, int h) {
        return Math.max(4, Math.min(height - h - 24, (height - 18 - h) / 2));
    }

    static int homeX(int width, boolean tiers) {
        if (!tiers || width < SIDE) return (width - 176) / 2;
        // GTO opens the second panel four logical pixels to the right of centre.
        // On narrow screens keep the complete right edge inside the window.
        return Math.min(width - SIDE, (width - SIDE) / 2 + 4);
    }

    static int paletteX(int width, boolean open) {
        return width >= SIDE ? homeX(width, open) + 180 : (width - 182) / 2;
    }

    static int dialogX(int width, boolean adjacent) {
        return adjacent && width >= DIALOG ? (width - 383) / 2 + 23 : (width - 178) / 2;
    }

    static int variantsX(int width) {
        return width >= DIALOG ? dialogX(width, true) + 182 : (width - 178) / 2;
    }

    static final int TAB_WIDTH = 24;

    static int tabX(int left, int index) {
        return left + 5 + 25 * index;
    }

    static int tabHeight(boolean active) {
        return active ? 24 : 22;
    }

    static float captionScale(int height, int fontHeight, boolean compact) {
        int room = Math.max(1, height - (height > 13 ? 4 : height > 10 ? 2 : 0));
        if (compact) room = Math.min(8, Math.min(room, Math.max(1, height - 1)));
        return Math.min(1f, room / (float) Math.max(1, fontHeight));
    }

    static int thumbLength(int span, int shown, int total) {
        if (total <= shown) return span;
        return Math.max(8, (int) Math.round(span * (double) shown / total));
    }

    static int offset(int value, int travel, int min, int max) {
        if (travel <= 0 || max <= min) return 0;
        int v = Math.max(min, Math.min(max, value));
        return (int) Math.round((v - min) * (double) travel / (max - min));
    }

    static int valueAt(int distance, int travel, int min, int max) {
        if (travel <= 0 || max <= min) return min;
        return min + (int) Math.round(Math.max(0, Math.min(distance, travel)) * (double) (max - min) / travel);
    }

    // Keep the pointer's grab point and the exact value under a quantised pixel.
    // This also makes a press-and-release on a 648-level slider a true no-op.
    static final class Drag {

        private int grip, original, pixel;

        int begin(int pointer, int size, int travel, int value, int min, int max) {
            pixel = offset(value, travel, min, max);
            original = Math.max(min, Math.min(max, value));
            int within = pointer - pixel;
            grip = within >= 0 && within < size ? within : size / 2;
            return move(pointer, travel, min, max);
        }

        int move(int pointer, int travel, int min, int max) {
            int d = pointer - grip;
            if (d < 0) return min;
            if (d > travel) return max;
            return d == pixel ? Math.max(min, Math.min(max, original)) : valueAt(d, travel, min, max);
        }
    }

    static int shelfColumns(int width, boolean tiers) {
        if (!tiers) return Math.min(12, Math.max(3, ((width - 176) / 2 - 8) / 18));
        if (width < SIDE) return 0;
        return Math.max(0, Math.min(12, (width - paletteX(width, true) - 182 - 6) / 18));
    }

    static int resizePage(int page, int before, int now, int total) {
        int first = Math.max(0, page) * Math.max(1, before);
        return Math.min(Math.max(0, total - 1), first) / Math.max(1, now);
    }
}
