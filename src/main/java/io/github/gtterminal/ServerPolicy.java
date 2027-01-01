package io.github.gtterminal;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Properties;
import java.util.logging.Logger;

import cpw.mods.fml.common.Loader;

/** Read once per server session. No generation, rewriting or client-side negotiation. */
final class ServerPolicy {

    private static final Logger LOG = Logger.getLogger("gtterminal");
    static final ServerPolicy NATIVE = new ServerPolicy(false, 7, false);
    final boolean accelerate, instant;
    final long budgetNanos;

    private ServerPolicy(boolean accelerate, int milliseconds, boolean instant) {
        this.instant = instant;
        this.accelerate = accelerate;
        budgetNanos = milliseconds * 1000000L;
    }

    static ServerPolicy load() {
        try {
            File file = new File(
                Loader.instance()
                    .getConfigDir(),
                "gtterminal-server.properties");
            if (!file.isFile()) return NATIVE;
            Properties settings = new Properties();
            try (BufferedReader input = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                input.mark(1);
                if (input.read() != 0xfeff) input.reset();
                settings.load(input);
            }
            if (!"true".equalsIgnoreCase(
                settings.getProperty("accelerate", "")
                    .trim()))
                return NATIVE;
            int ms = 10;
            try {
                ms = Math.max(
                    1,
                    Math.min(
                        15,
                        Integer.parseInt(
                            settings.getProperty("tickBudgetMs", "10")
                                .trim())));
            } catch (NumberFormatException e) {
                LOG.warning("Invalid gtterminal tickBudgetMs, using 10 ms.");
            }
            LOG.info("Adaptive terminal construction enabled with a shared budget of " + ms + " ms.");
            boolean instant = "true".equalsIgnoreCase(
                settings.getProperty("instantBuild", "false")
                    .trim());
            if (instant) LOG.info("Time-budgeted fast placement enabled for supported controllers.");
            return new ServerPolicy(true, ms, instant);
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            LOG.warning("Ignoring unreadable gtterminal-server.properties: " + e);
            return NATIVE;
        }
    }
}
