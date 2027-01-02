package com.accelerator.discovery.scan;

import com.accelerator.config.ConfigManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Text that is test data, not part of the page: people, customers, products ... The page scanner never names an
 * element after it or puts it in a locator; an element in a list whose text holds one becomes {@code ${name}}.
 * <ul>
 *   <li>{@code generator.data.values}: in the project's config, separated by ; or ,</li>
 *   <li>{@code generator.data.file} (default {@code src/test/resources/generator/data-values.txt}): one per line,
 *       # for comments, e.g. the people in your seed data</li>
 *   <li>values learned in this run: text that differs between two records of the same page</li>
 * </ul>
 */
public final class DataValues {

    public static final String DEFAULT_FILE = "src/test/resources/generator/data-values.txt";
    private static final Set<String> LEARNED = Collections.synchronizedSet(new LinkedHashSet<>());

    private DataValues() {
    }

    /** The configured values and those learned so far; values shorter than 3 characters are ignored. */
    static Set<String> all() {
        Set<String> out = new LinkedHashSet<>();
        String inline = ConfigManager.get("generator.data.values", "");
        for (String v : inline.split("[;,]")) {
            add(out, v);
        }
        Path file = file();
        if (Files.isRegularFile(file)) {
            try {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    if (!line.trim().startsWith("#")) {
                        add(out, line);
                    }
                }
            } catch (IOException e) {
                System.out.println("  note: " + file + " could not be read: " + e.getMessage());
            }
        }
        synchronized (LEARNED) {
            out.addAll(LEARNED);
        }
        return out;
    }

    /** The file with one value per line ({@code generator.data.file}). */
    public static Path file() {
        return Path.of(ConfigManager.get("generator.data.file", DEFAULT_FILE));
    }

    /** Learns the value and adds it to the file for later runs. False when it was known already. */
    public static boolean remember(String value) throws IOException {
        String v = value.replaceAll("\\s+", " ").trim();
        if (v.length() < 3 || all().contains(v)) {
            return false;
        }
        learn(v);
        Path file = file().toAbsolutePath();
        String old = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        Files.createDirectories(file.getParent());
        Files.writeString(file, old + (old.isEmpty() || old.endsWith("\n") ? "" : "\n") + v + "\n", StandardCharsets.UTF_8);
        return true;
    }

    /** Text seen to change between two records of a page: data from now on in this run. */
    public static void learn(String value) {
        if (value != null && value.trim().length() >= 3) {
            LEARNED.add(value.replaceAll("\\s+", " ").trim());
        }
    }

    public static Set<String> learned() {
        synchronized (LEARNED) {
            return new LinkedHashSet<>(LEARNED);
        }
    }

    private static void add(Set<String> out, String v) {
        String t = v == null ? "" : v.replaceAll("\\s+", " ").trim();
        if (t.length() >= 3) {
            out.add(t);
        }
    }
}
