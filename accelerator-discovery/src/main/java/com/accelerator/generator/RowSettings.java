package com.accelerator.generator;

import com.accelerator.config.ConfigManager;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How the scanner treats rows, cards and list items ({@code generator/rows.js}): one element per control of a row,
 * found by the row's text.
 * <ul>
 *   <li>{@code generator.rows}: on (default) or off;</li>
 *   <li>{@code generator.rows.min}, {@code generator.rows.max}: at least this many rows alike (2), at most this many
 *       compared (25);</li>
 *   <li>{@code generator.rows.hover}: put the mouse over the first rows before a scan, for buttons shown only then;</li>
 *   <li>{@code generator.icons}: the project's own icon words, looked at before the built-in {@code generator/icons.txt}.</li>
 * </ul>
 */
final class RowSettings {

    static final String DEFAULT_ICONS = "src/test/resources/generator/icons.txt";

    private RowSettings() {
    }

    static boolean on() {
        return ConfigManager.getBoolean("generator.rows", true);
    }

    static boolean hover() {
        return on() && ConfigManager.getBoolean("generator.rows.hover", false);
    }

    /** The settings as rows.js reads them ({@code opts.rows}). */
    static Map<String, Object> options() throws IOException {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("on", on());
        out.put("min", Math.max(2, ConfigManager.getInt("generator.rows.min", 2)));
        out.put("max", Math.max(2, ConfigManager.getInt("generator.rows.max", 25)));
        out.put("hover", hover());
        List<List<String>> icons = new ArrayList<>();
        Path own = Path.of(ConfigManager.get("generator.icons", DEFAULT_ICONS));
        if (Files.isRegularFile(own)) {
            icons.addAll(icons(Files.readString(own, StandardCharsets.UTF_8)));
        }
        icons.addAll(icons(builtIn()));
        out.put("icons", icons);
        return out;
    }

    /** {@code Name = word, word} lines as [word, name] pairs, in the file's order; # starts a comment line. */
    static List<List<String>> icons(String text) {
        List<List<String>> out = new ArrayList<>();
        text.lines().map(String::trim).filter(l -> !l.startsWith("#") && l.contains("=")).forEach(l -> {
            String name = l.substring(0, l.indexOf('=')).trim();
            for (String word : l.substring(l.indexOf('=') + 1).split(",")) {
                if (!name.isEmpty() && !word.isBlank()) {
                    out.add(List.of(word.trim().toLowerCase(Locale.ROOT), name));
                }
            }
        });
        return out;
    }

    private static String builtIn() throws IOException {
        try (InputStream in = RowSettings.class.getClassLoader().getResourceAsStream("generator/icons.txt")) {
            if (in == null) {
                throw new IllegalStateException("generator/icons.txt missing from the accelerator jar");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
