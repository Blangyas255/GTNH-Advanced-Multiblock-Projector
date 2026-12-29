package io.github.gtterminal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class TemplateHistoryTest {

    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Template history");
    }

    private static String entry(int i) {
        return TemplateHistory.key(i, "example.Multiblock$Controller");
    }

    static void run() {
        try {
            Path dir = Files.createTempDirectory("gtterminal-history-test");
            Path file = dir.resolve("templates.txt"), backup = dir.resolve("original.txt");
            try {
                TemplateHistory h = new TemplateHistory(file.toFile());
                String old = entry(12), replacement = TemplateHistory.key(12, "other.Controller");
                check(!Files.exists(file) && !h.favorite(old) && h.rank(old) == -1);
                check(h.toggle(old) && h.use(old) && h.use(entry(-2)) && h.use(old));
                h = new TemplateHistory(file.toFile());
                check(h.favorite(old) && h.rank(old) == 0 && h.rank(entry(-2)) == 1);
                check(!h.favorite(replacement) && h.rank(replacement) == -1);
                // A different addon takes the same slot, then the old one returns.
                check(h.toggle(replacement) && h.use(replacement));
                h = new TemplateHistory(file.toFile());
                check(h.favorite(old) && h.favorite(replacement) && h.rank(old) == 1);
                check(h.toggle(replacement) && h.toggle(old));
                for (int i = 0; i < 68; i++) check(h.toggle(entry(i)) && h.use(entry(i)));
                check(h.use(entry(4)) && h.use(entry(4)));
                h = new TemplateHistory(file.toFile());
                for (int i = 0; i < 68; i++) {
                    check(h.favorite(entry(i)));
                    check(h.rank(entry(i)) == (i < 4 ? -1 : i == 4 ? 0 : 68 - i));
                }
                check(!h.favorite(replacement) && h.rank(replacement) == -1);
                check(!h.toggle("bad\nkey") && !h.use("") && !h.use(null));
                // A directory at the destination forces an atomic replacement failure.
                Files.move(file, backup);
                Files.createDirectory(file);
                check(!h.toggle(entry(4)) && !h.use(replacement));
                check(h.favorite(entry(4)) && h.rank(entry(4)) == 0 && h.rank(replacement) == -1);
                check(!new TemplateHistory(file.toFile()).toggle(entry(1)));
                Files.delete(file);
                Files.move(backup, file);
                check(new TemplateHistory(file.toFile()).rank(entry(4)) == 0);
            } finally {
                Files.deleteIfExists(file);
                Files.deleteIfExists(backup);
                Files.delete(dir);
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
