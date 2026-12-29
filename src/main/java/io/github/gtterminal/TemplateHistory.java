package io.github.gtterminal;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;

/** Local template preferences. Keep entries for temporarily absent addons. */
final class TemplateHistory {

    private static final int LIMIT = 64;
    private final Path path;
    private LinkedHashSet<String> stars = new LinkedHashSet<>();
    private ArrayList<String> recent = new ArrayList<>();
    private boolean readable = true;

    static String key(int id, String className) {
        return id + ":" + className;
    }

    private static boolean valid(String k) {
        return k != null && !k.isEmpty() && k.indexOf('\n') < 0 && k.indexOf('\r') < 0;
    }

    TemplateHistory(File file) {
        path = file.toPath()
            .toAbsolutePath();
        try (BufferedReader in = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.length() < 3) continue;
                String k = line.substring(2);
                if (line.startsWith("F ")) stars.add(k);
                if (line.startsWith("R ") && recent.size() < LIMIT && !recent.contains(k)) recent.add(k);
            }
        } catch (NoSuchFileException firstRun) {
            // Create the file on the first change.
        } catch (IOException | SecurityException failure) {
            // Never overwrite an unreadable file with a partial list.
            stars.clear();
            recent.clear();
            readable = false;
        }
    }

    boolean favorite(String k) {
        return stars.contains(k);
    }

    int rank(String k) {
        return recent.indexOf(k);
    }

    boolean toggle(String k) {
        if (!valid(k)) return false;
        LinkedHashSet<String> next = new LinkedHashSet<>(stars);
        if (!next.remove(k)) next.add(k);
        if (!save(next, recent)) return false;
        stars = next;
        return true;
    }

    boolean use(String k) {
        if (!valid(k)) return false;
        ArrayList<String> next = new ArrayList<>(recent);
        next.remove(k);
        next.add(0, k);
        if (next.size() > LIMIT) next.remove(LIMIT);
        if (!save(stars, next)) return false;
        recent = next;
        return true;
    }

    private boolean save(Iterable<String> favorites, Iterable<String> history) {
        if (!readable) return false;
        Path temp = null;
        try {
            temp = Files.createTempFile(path.getParent(), ".gtterminal-history-", ".tmp");
            try (BufferedWriter out = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
                for (String k : favorites) {
                    out.write("F " + k);
                    out.newLine();
                }
                for (String k : history) {
                    out.write("R " + k);
                    out.newLine();
                }
            }
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            temp = null;
            return true;
        } catch (IOException | SecurityException failure) {
            return false;
        } finally {
            if (temp != null) try {
                Files.deleteIfExists(temp);
            } catch (IOException | SecurityException ignored) {}
        }
    }
}
