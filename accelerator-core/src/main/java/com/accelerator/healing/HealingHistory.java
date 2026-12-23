package com.accelerator.healing;

import com.accelerator.config.ConfigManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the project's heals taught: {@code <healing.store>/healing-history.json}, next to the fingerprints (commit it
 * with them). It is updated by {@code heal} when it applies a healing report, so only heals a person ran through the
 * page files count, not every heal of every test run.
 * <ul>
 *   <li><b>attributes</b>: for each part of a fingerprint (id, text, label, classes ...), how often it was compared
 *       in a heal and how often it still matched. Healing weighs the parts by it ({@link #weights()}): in an app
 *       whose ids change with every release, ids count for less; where texts are stable, texts count for more.</li>
 *   <li><b>locators</b>: how often each kind of locator (id, css, xpath, text ...) stopped working.</li>
 *   <li><b>elements</b>: how often each element broke, and when last. The {@code stability} command reads these.</li>
 * </ul>
 * {@code healing.learn=false} heals with the built-in weights only.
 */
public final class HealingHistory {

    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT)
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    static final String FILE = "healing-history.json";

    /** One fingerprint part: compared in a heal ({@code seen}), and still matching ({@code kept}). */
    public static final class Count {
        public int seen;
        public int kept;
    }

    /** One element's breaks. */
    public static final class Element {
        public int broke;
        public String last;
    }

    public Map<String, Count> attributes = new TreeMap<>();
    public Map<String, Integer> locators = new TreeMap<>();
    public Map<String, Element> elements = new TreeMap<>();

    private static volatile HealingHistory cached;
    private static volatile Path cachedFrom;

    /** The history in {@code healing.store}, read once per run (empty if there is none). */
    public static HealingHistory current() {
        Path f = file();
        HealingHistory h = cached;
        if (h == null || !f.equals(cachedFrom)) {
            h = read(f);
            cachedFrom = f;
            cached = h;
        }
        return h;
    }

    public static Path file() {
        return Fingerprints.dir().resolve(FILE);
    }

    public static HealingHistory read(Path file) {
        if (Files.isRegularFile(file)) {
            try {
                return JSON.readValue(file.toFile(), HealingHistory.class);
            } catch (IOException e) {
                // unreadable: start again rather than fail a run
            }
        }
        return new HealingHistory();
    }

    public void write(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path tmp = Files.createTempFile(file.toAbsolutePath().getParent(), "healing-history", ".tmp");
        JSON.writeValue(tmp.toFile(), this);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        cached = null;
    }

    /** Learns from a heal that was applied to the page files. */
    public void learn(HealingReport.Event e) {
        if (e.compared() != null) {
            for (String part : e.compared()) {
                Count c = attributes.computeIfAbsent(part, k -> new Count());
                c.seen++;
                if (e.matched() != null && e.matched().contains(part)) {
                    c.kept++;
                }
            }
        }
        for (String failed : e.failed()) {
            locators.merge(kind(failed), 1, Integer::sum);
        }
        Element el = elements.computeIfAbsent(key(e.page(), e.element()), k -> new Element());
        el.broke++;
        el.last = LocalDate.now().toString();
    }

    /**
     * How much each fingerprint part counts in a heal, from what this project's heals showed: 1 when nothing is
     * known, up to 2 for a part that always still matched, down to 0.25 for one that never did (Laplace-smoothed, so
     * one heal moves it a little and many heals a lot). Empty with {@code healing.learn=false}.
     */
    public Map<String, Double> weights() {
        Map<String, Double> out = new LinkedHashMap<>();
        if (!ConfigManager.getBoolean("healing.learn", true)) {
            return out;
        }
        attributes.forEach((part, c) -> {
            double rate = (c.kept + 1.0) / (c.seen + 2.0);   // 0.5 with no data
            out.put(part, Math.max(0.25, Math.min(2.0, rate * 2)));
        });
        return out;
    }

    /** How often an element broke (0 if never). */
    public int breaks(String page, String element) {
        Element el = elements.get(key(page, element));
        return el == null ? 0 : el.broke;
    }

    /** How often locators of this kind stopped working in the project. */
    public int kindBreaks(String kind) {
        return locators.getOrDefault(kind, 0);
    }

    static String key(String page, String element) {
        return (page == null ? "(code)" : page) + " > " + element;
    }

    /** The kind of a page-file locator: test-id, id, name, css, xpath, text, link, class, tag, role, shadow. */
    public static String kind(String locator) {
        String l = locator.trim();
        int eq = l.indexOf('=');
        String prefix = eq > 0 ? l.substring(0, eq).toLowerCase(Locale.ROOT) : "";
        String rest = eq > 0 ? l.substring(eq + 1) : l;
        if (l.startsWith("/") || l.startsWith("(")) {
            return "xpath";
        }
        switch (prefix) {
            case "id", "name", "xpath", "class", "tag", "role", "shadow" -> {
                return prefix;
            }
            case "text", "contains" -> {
                return "text";
            }
            case "link", "partiallink" -> {
                return "link";
            }
            case "css" -> {
                return testId(rest) ? "test-id" : "css";
            }
            default -> {
                return testId(l) ? "test-id" : "css";
            }
        }
    }

    private static boolean testId(String css) {
        return List.of("data-testid", "data-test", "data-test-id", "data-qa", "data-cy").stream().anyMatch(css::contains);
    }
}
