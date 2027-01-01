package io.github.gtterminal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** One shared reading per Han character. Index localized titles, including add-on titles, once. */
final class TemplateSearch {

    private static final int FIRST = 0x3400;
    private static final String[] READINGS = load();

    private TemplateSearch() {}

    private static String[] load() {
        String[] table = new String[0xa000 - FIRST];
        InputStream in = TemplateSearch.class.getResourceAsStream("/assets/gtterminal/pinyin.txt");
        if (in == null) return table;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int start = line.indexOf(' ');
                if (start <= 0) continue;
                String syllable = line.substring(0, start);
                for (int i = start + 1; i < line.length(); i++) {
                    int at = line.charAt(i) - FIRST;
                    if (at >= 0 && at < table.length) table[at] = syllable;
                }
            }
        } catch (IOException ignored) {
            // Literal names and ids still work if the optional dictionary cannot be read.
        }
        return table;
    }

    static String normalize(String text) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '§' && i + 1 < text.length()) {
                i++;
                continue;
            }
            if (c >= 0xff01 && c <= 0xff5e) c -= 0xfee0;
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)) result.append(c);
        }
        return result.toString()
            .toLowerCase(Locale.ROOT)
            .replace('ü', 'v');
    }

    static String index(String title, int id, String name) {
        String literal = normalize(title);
        StringBuilder keys = new StringBuilder(literal).append(' ')
            .append(id)
            .append(' ')
            .append(normalize(name));
        if (literal.contains("诸神之锻炉")) literal += "神锻";
        StringBuilder full = new StringBuilder(), initials = new StringBuilder();
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            int at = c - FIRST;
            String syllable = at >= 0 && at < READINGS.length ? READINGS[at] : null;
            if (syllable != null) {
                full.append(syllable);
                initials.append(syllable.charAt(0));
            } else if (Character.isLetterOrDigit(c)) {
                full.append(c);
                initials.append(c);
            }
        }
        String spelling = full.toString();
        return keys.append(' ')
            .append(literal)
            .append(' ')
            .append(spelling)
            .append(' ')
            .append(spelling.replace('v', 'u'))
            .append(' ')
            .append(initials)
            .toString();
    }
}
