package io.github.gtterminal;

/** Positive channel values use StructureLib's normal representation. Zero means unset. */
enum Option {

    MASTER("master", 1, 64, false),
    COIL("coil", 0, 14, true),
    LENGTH("length", 0, 99, true),
    HEIGHT("height", 0, 99, true),
    GLASS("glass", 0, 16, true),
    HATCH("gt_hatch", 0, 1, true),
    SOURCE("source", 0, 1, false),
    MODE("mode", 0, 4, false),
    MOTOR("motor", 0, 5, true),
    COMPONENT("component_casing", 0, 14, true),
    DILATION("time_dilation", 0, 10, true),
    COMPRESSION("spacetime_compression", 0, 10, true),
    STABILISATION("stabilisation", 0, 10, true),
    CASING("machine_casing", 0, 16, true),
    SOLENOID("solenoid", 0, 11, true),
    FIELD("sfg", 0, 9, true),
    ESSENTIA("essentia_cell", 0, 4, true);

    static final Option[] ALL = values();
    static final int RESET = 80, CHANNELS = 81, CLOSE = 82;
    final String key;
    final int min, max;
    final boolean channel;

    Option(String key, int min, int max, boolean channel) {
        this.key = key;
        this.min = min;
        this.max = max;
        this.channel = channel;
    }

    boolean numeric() {
        return ordinal() < HATCH.ordinal() || ordinal() > MODE.ordinal();
    }

    int clamp(int value) {
        return Math.max(min, Math.min(max, value));
    }

    int clamp(int value, boolean ultimate) {
        return this == MASTER && ultimate ? Math.max(min, Math.min(648, value)) : clamp(value);
    }

    int change(int current, int operation, boolean ultimate) {
        if (this != MASTER || !ultimate) return change(current, operation);
        if (operation == 2) return min;
        int step = operation == 0 ? -8 : operation == 1 ? -1 : operation == 3 ? 1 : operation == 4 ? 8 : 0;
        return clamp(current + step, true);
    }

    int change(int current, int operation) {
        if (operation == 2) return numeric() ? min : (clamp(current) + 1) % (this == MODE ? 3 : max + 1);
        if (!numeric()) return current;
        switch (operation) {
            case 0:
                return clamp(current - 8);
            case 1:
                return clamp(current - 1);
            case 3:
                return clamp(current + 1);
            case 4:
                return clamp(current + 8);
            default:
                return current;
        }
    }
}
