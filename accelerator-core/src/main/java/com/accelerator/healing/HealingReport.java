package com.accelerator.healing;

import com.accelerator.config.ConfigManager;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every element that healed during the run: which locators stopped working and what worked instead. Written to
 * {@code target/healing-report.json} and {@code .md} at the end of the run; {@code generate-page --heal} applies it
 * to the page files.
 */
public final class HealingReport {

    private static final Logger LOG = LoggerFactory.getLogger(HealingReport.class);
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final List<Event> EVENTS = Collections.synchronizedList(new ArrayList<>());
    /** The heals of the test running on this thread, for {@code healing.fail}. */
    private static final ThreadLocal<java.util.Map<String, Event>> THIS_TEST =
            ThreadLocal.withInitial(java.util.LinkedHashMap::new);

    /**
     * @param page      page file name (e.g. "login", "common"), null for elements not from a page file
     * @param locators  the element's locators in the page file, as written there
     * @param failed    those that no longer find the element
     * @param working   the locator to use instead (a fallback that worked, or one built by fingerprint healing)
     * @param method    "fallback" or "fingerprint"
     * @param score     fingerprint match score 0..1 (1 for a fallback)
     * @param matched   fingerprint heals: the parts of the fingerprint that still matched
     * @param compared  fingerprint heals: every part compared ({@link HealingHistory} learns from both)
     */
    public record Event(String page, String element, List<String> locators, List<String> failed, String working,
                        String method, double score, String test, List<String> matched, List<String> compared) {

        public Event(String page, String element, List<String> locators, List<String> failed, String working,
                     String method, double score, String test) {
            this(page, element, locators, failed, working, method, score, test, List.of(), List.of());
        }
    }

    private HealingReport() {
    }

    public static void record(String page, String element, List<String> locators, List<String> failed,
                              String working, String method, double score) {
        record(page, element, locators, failed, working, method, score, List.of(), List.of());
    }

    public static void record(String page, String element, List<String> locators, List<String> failed,
                              String working, String method, double score, List<String> matched, List<String> compared) {
        Event event = new Event(page, element, List.copyOf(locators), List.copyOf(failed), working, method, score,
                MDC.get("test"), List.copyOf(matched), List.copyOf(compared));
        EVENTS.add(event);
        THIS_TEST.get().put(page + "|" + element, event);
    }

    /** A test starts on this thread: its heals are counted from now ({@code healing.fail}). */
    public static void startTest() {
        THIS_TEST.get().clear();
    }

    /**
     * Why the test that just ran on this thread fails because it needed healing, or null: with {@code healing.fail}
     * (default true when the CI environment variable is set) a test that needed a fallback or a fingerprint fails, so
     * a green run means the page files are right. Clears the test's heals.
     */
    public static String failureForTest() {
        java.util.Map<String, Event> heals = THIS_TEST.get();
        if (heals.isEmpty()) {
            return null;
        }
        List<Event> list = List.copyOf(heals.values());
        heals.clear();
        if (!healingFails()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(list.size() + " element(s) needed healing (healing.fail=true); update the page"
                + " files, e.g. generate-page --heal:");
        for (Event e : list) {
            sb.append("\n  ").append(e.page() == null ? "" : e.page() + " > ").append(e.element()).append(": ")
                    .append(e.failed()).append(" failed, ").append(e.working()).append(" worked (").append(e.method()).append(')');
        }
        return sb.toString();
    }

    /** healing.fail, by default true when the CI environment variable is set. */
    public static boolean healingFails() {
        String ci = System.getenv("CI");
        return com.accelerator.config.ConfigManager.getBoolean("healing.fail", ci != null && !ci.isBlank() && !"false".equalsIgnoreCase(ci));
    }

    /** One event per element (the latest), in the order they first healed. */
    public static List<Event> events() {
        Map<String, Event> byElement = new LinkedHashMap<>();
        synchronized (EVENTS) {
            for (Event e : EVENTS) {
                byElement.put(e.page() + "|" + e.element(), e);
            }
        }
        return List.copyOf(byElement.values());
    }

    public static void write() {
        List<Event> events = events();
        Path dir = Path.of(ConfigManager.get("summary.dir", "target"));
        try {
            Files.createDirectories(dir);
            JSON.writeValue(dir.resolve("healing-report.json").toFile(), events);
            Files.writeString(dir.resolve("healing-report.md"), markdown(events), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOG.warn("Could not write the healing report: {}", e.getMessage());
        }
        if (!events.isEmpty()) {
            LOG.warn("{} element(s) self-healed: see target/healing-report.md, then run generate-page --heal "
                    + "to update the page files", events.size());
        }
    }

    public static List<Event> read(Path file) throws IOException {
        return JSON.readValue(file.toFile(), new TypeReference<List<Event>>() {
        });
    }

    static String markdown(List<Event> events) {
        StringBuilder sb = new StringBuilder("# Self-healed elements\n\n");
        if (events.isEmpty()) {
            return sb.append("None: every element was found with its primary locator.\n").toString();
        }
        sb.append("Apply with `generate-page --heal` (or `--heal --print` to preview), then review the diff.\n\n");
        sb.append("| Page | Element | No longer works | Use instead | How |\n|---|---|---|---|---|\n");
        for (Event e : events) {
            sb.append("| ").append(e.page() == null ? "(code)" : e.page()).append(" | ").append(e.element())
                    .append(" | `").append(String.join("`, `", e.failed())).append("` | `").append(e.working())
                    .append("` | ").append(e.method().equals("fingerprint") ? "fingerprint, score " + e.score() : "fallback")
                    .append(" |\n");
        }
        return sb.toString();
    }

    /** For tests of the framework itself. */
    static void clear() {
        EVENTS.clear();
    }
}
