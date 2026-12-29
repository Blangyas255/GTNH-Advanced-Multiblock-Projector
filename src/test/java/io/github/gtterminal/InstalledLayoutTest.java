package io.github.gtterminal;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Optional integration check. Put the matching GT and GTNL jars on the developer
 * test class path. Test one versioned archive view per fresh process. It reads
 * class resources only and does not boot Forge or link any GTNL class.
 */
public final class InstalledLayoutTest {

    private static Object key(String name) throws Exception {
        Field field = RecentLayout.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    public static void main(String[] args) throws Exception {
        Method fingerprint = RecentLayout.class
            .getDeclaredMethod("fingerprint", Class.class, String.class, String[].class);
        fingerprint.setAccessible(true);
        for (String id : new String[] { "GT", "GTNL", "CHIP" }) {
            String binary = "CHIP".equals(id) ? PreparedStructure.CHIP : (String) key(id + "_BASE");
            String[] expected = "CHIP".equals(id) ? new String[] { (String) key("VERSION") }
                : (String[]) key(id + "_HASH");
            if (!(Boolean) fingerprint.invoke(null, InstalledLayoutTest.class, binary, expected))
                throw new AssertionError("Unrecognized " + id + " archive variant");
            if ((Boolean) fingerprint.invoke(null, InstalledLayoutTest.class, binary, new String[] { "invalid" }))
                throw new AssertionError("Fingerprint mismatch accepted");
        }
        System.out.println(
            "Verified installed layout and timer fingerprints, archive selector "
                + System.getProperty("jdk.util.jar.version", "runtime"));
    }
}
