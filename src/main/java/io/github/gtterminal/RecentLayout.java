package io.github.gtterminal;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;

import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;

/**
 * One exact, compiled definition for one GTNL controller. This stores a layout only.
 * Each call into the native checker still visits the world, re-reads tile state and
 * checks hatches, grade, orientation, maintenance and the casing count as usual.
 */
final class RecentLayout {

    private static final String VERSION = "c711c691fe6bfc1cc01f65f030e0ad7e9393288e593cee8e92011689fa00ca3c";
    private static final ClassValue<Field> SOURCE = new ClassValue<Field>() {

        @Override
        protected Field computeValue(Class<?> controller) {
            if (!PreparedStructure.CHIP.equals(controller.getName())) return null;
            if (!fingerprint(
                controller,
                controller.getName(),
                VERSION,
                "c9527a59af2ebf6951261407b0a4bf5797ce9967e4fd0989d0d6c090f9838749")) return null;
            try {
                Field shape = controller.getDeclaredField("shape");
                if (shape.getType() != String[][].class || !Modifier.isStatic(shape.getModifiers())
                    || !Modifier.isFinal(shape.getModifiers())) return null;
                shape.setAccessible(true);
                return shape;
            } catch (Exception | LinkageError other) {
                return null;
            }
        }
    };

    private static boolean fingerprint(Class<?> type, String name, String... expected) {
        try (InputStream in = type.getResourceAsStream("/" + name.replace('.', '/') + ".class")) {
            if (in == null) return false;
            java.security.MessageDigest hash = java.security.MessageDigest.getInstance("SHA-256");
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) > 0) hash.update(chunk, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte b : hash.digest()) hex.append(
                Integer.toHexString(256 + (b & 255))
                    .substring(1));
            return Arrays.asList(expected)
                .contains(hex.toString());
        } catch (Exception | LinkageError other) {
            return false;
        }
    }

    private static final String GTNL_BASE = "com.science.gtnl.common.machine.multiMachineBase.MultiMachineBase";
    private static final String GT_BASE = "gregtech.api.metatileentity.implementations.MTEMultiBlockBase";
    // Multi-release archives. All entries here have matching timer / control-flow
    // instructions. The 2.9.3 server running on Java 25 picks GTNL 21 and GT 25.
    private static final String[] GTNL_HASH = { "44bdb3bf684e7df6e67e8778df9fb5a6139dc7fb99adcb3b87ee74e65911b843",
        "b5f0c78de34cf81b7d72bc430fd68d48333faf5e1706f443ed097239015da6d6",
        "ecb9c8ad6ddb6f39e423009bad1f625b60b99847c6e9d191c3198e20d66da521",
        "bce226bf2b7809b4a0a0de9ffece8f16231b93e42658d807496e0d67940cc35d" };
    private static final String[] GT_HASH = { "2d11054c64d9080962a6a5ce98c4df8e62222967ac9040a1a23dace545d3368b",
        "6725e64eaab187eba9e789639ab8cd6b5abcde57850e82a733309d9164a10e08",
        "551a1ab0475526c15ce4ce1a7b29bbf20dd58102464d50fa9c4a0e70c4e17209",
        "a93e0654caea98aa57d09348343067d2c33e34a927fafd2b5a0c20e29c0252e5" };
    private static final ClassValue<Boolean> CLOCK = new ClassValue<Boolean>() {

        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                if (!PreparedStructure.CHIP.equals(type.getName()) || !type.getSuperclass()
                    .getName()
                    .equals(GTNL_BASE)
                    || !fingerprint(type, GTNL_BASE, GTNL_HASH)
                    || !fingerprint(type, GT_BASE, GT_HASH)) return false;
                return type.getMethod("setStructureUpdateTime", int.class)
                    .getDeclaringClass()
                    .getName()
                    .equals(GT_BASE)
                    && type.getMethod("getStructureUpdateTime")
                        .getDeclaringClass()
                        .getName()
                        .equals(GT_BASE)
                    && type.getMethod("shouldCheckStructureNow")
                        .getDeclaringClass()
                        .getName()
                        .equals(GTNL_BASE)
                    && type.getMethod("refreshRuntimeUpdateState")
                        .getDeclaringClass()
                        .getName()
                        .equals(GTNL_BASE);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError other) {
                return false;
            }
        }
    };
    // Use GTNL's own countdown to combine the terminal's final scan with the normal
    // casing notification. No formed state or controller callbacks are synthesized.
    // A stopped, already-initialized controller that wasn't formed cannot start a
    // recipe against stale hatches. Leave an earlier pending check intact.
    private static int scheduled;

    static int sooner(int due) {
        return due == 1 ? 1 : 2;
    }

    boolean schedule(Object controller, Object tile, Class<?> tileApi) {
        if (controller == null || tile == null
            || valid() == null
            || Boolean.getBoolean("gtterminal.immediateFinalCheck")
            || !CLOCK.get(controller.getClass())
            || !ChipCheck.owns(controller, this)) return false;
        try {
            Class<?> type = controller.getClass();
            if (type.getField("mMachine")
                .getBoolean(controller)
                || type.getField("mProgresstime")
                    .getInt(controller) > 0
                || type.getField("mMaxProgresstime")
                    .getInt(controller) != 0
                || ((Number) type.getMethod("getmStartUpCheck")
                    .invoke(controller)).intValue() > 0
                || (Boolean) tileApi.getMethod("isAllowedToWork")
                    .invoke(tile)
                || (Boolean) tileApi.getMethod("isActive")
                    .invoke(tile))
                return false;
            java.lang.reflect.Method read = type.getMethod("getStructureUpdateTime");
            java.lang.reflect.Method write = type.getMethod("setStructureUpdateTime", int.class);
            type.getMethod("onMachineBlockUpdate")
                .invoke(controller);
            int due = ((Number) read.invoke(controller)).intValue();
            int next = sooner(due);
            if (due != next) write.invoke(controller, next);
            if (((Number) read.invoke(controller)).intValue() != next) return false;
            scheduled++;
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unsupported) {
            return false;
        }
    }

    private final String[][] live, copy;
    private IStructureDefinition<?> layout;

    RecentLayout(String[][] input) {
        live = input;
        copy = input.clone();
        for (int i = 0; i < input.length; i++) copy[i] = input[i].clone();
    }

    static RecentLayout start(Object owner) {
        if (Boolean.getBoolean("gtterminal.nativePostCheck")) return null;
        try {
            Field field = SOURCE.get(owner.getClass());
            if (field == null) return null;
            String[][] rows = (String[][]) field.get(null);
            if (rows == null || rows.length < 1 || rows.length > 512) return null;
            for (String[] row : rows) if (row == null || row.length > 512) return null;
            CLOCK.get(owner.getClass()); // Prime the version check before any world mutation.
            return new RecentLayout(rows);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError changed) {
            return null;
        }
    }

    boolean same() {
        return Arrays.deepEquals(live, copy);
    }

    void install(IStructureDefinition<?> def) {
        if (layout == null && def != null && def.getClass() == StructureDefinition.class && same()) layout = def;
    }

    IStructureDefinition<?> valid() {
        if (layout == null || !same() || Boolean.getBoolean("gtterminal.nativePostCheck")) return null;
        return layout;
    }
}
