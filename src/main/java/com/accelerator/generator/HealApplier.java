package com.accelerator.generator;

import com.accelerator.healing.HealingReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies a healing report ({@code target/healing-report.json}) to the page files: for each healed element, the
 * locator that worked becomes the primary, locators that stopped matching are removed, and a dated comment records
 * what changed. The rest of the file (names, comments, order) is left as it is. Review the diff before committing.
 * <pre>
 *   .\generate-page.ps1 --heal                         apply target/healing-report.json
 *   .\generate-page.ps1 --heal --print                 show the changes without writing
 *   .\generate-page.ps1 --heal path\to\report.json --out src\test\resources\pages
 * </pre>
 * Elements whose locators contain placeholders ({@code ${requestNo}}) are listed for a manual fix.
 */
public final class HealApplier {

    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private HealApplier() {
    }

    /** Result per element: "updated", or why it was skipped. */
    public record Change(String page, String element, String outcome) {
    }

    static int run(String[] args) throws IOException {
        Path report = Path.of("target", "healing-report.json");
        Path pages = Path.of("src", "test", "resources", "pages");
        boolean print = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--heal" -> {
                    if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                        report = Path.of(args[++i]);
                    }
                }
                case "--out" -> pages = Path.of(args[++i]);
                case "--print" -> print = true;
                default -> {
                    if (!args[i].startsWith("-D")) {
                        throw new IllegalArgumentException("Unknown option with --heal: " + args[i]);
                    }
                }
            }
        }
        if (!Files.exists(report)) {
            throw new IllegalArgumentException(report + " not found. Run the tests first: the report is written at the end of a run.");
        }
        List<Change> changes = apply(HealingReport.read(report), pages, print);
        if (changes.isEmpty()) {
            System.out.println("Nothing to heal: " + report + " has no entries.");
        }
        for (Change c : changes) {
            System.out.printf("  %-14s %-40s %s%n", c.page() == null ? "(code)" : c.page(), c.element(), c.outcome());
        }
        long updated = changes.stream().filter(c -> c.outcome().startsWith("updated")).count();
        System.out.printf("%n%d element(s) %s.%s%n", updated, print ? "would be updated" : "updated",
                print ? "" : " Review the diff (git diff) before committing.");
        return 0;
    }

    public static List<Change> apply(List<HealingReport.Event> events, Path pagesDir, boolean print) throws IOException {
        Map<String, List<HealingReport.Event>> byPage = new LinkedHashMap<>();
        List<Change> changes = new ArrayList<>();
        for (HealingReport.Event e : events) {
            if (e.page() == null) {
                changes.add(new Change(null, e.element(), "skipped: defined in code, update " + e.working() + " there"));
            } else {
                byPage.computeIfAbsent(e.page(), p -> new ArrayList<>()).add(e);
            }
        }
        for (Map.Entry<String, List<HealingReport.Event>> page : byPage.entrySet()) {
            Path file = pagesDir.resolve(page.getKey() + ".yaml");
            if (!Files.exists(file)) {
                page.getValue().forEach(e -> changes.add(new Change(page.getKey(), e.element(), "skipped: " + file + " not found")));
                continue;
            }
            List<String> lines = new ArrayList<>(Files.readAllLines(file, StandardCharsets.UTF_8));
            Map<String, List<String>> current = locators(String.join("\n", lines));
            boolean changed = false;
            for (HealingReport.Event e : page.getValue()) {
                String outcome = heal(lines, current, e);
                changes.add(new Change(page.getKey(), e.element(), outcome));
                changed |= outcome.startsWith("updated");
            }
            if (changed) {
                String text = String.join("\n", lines) + "\n";
                if (print) {
                    System.out.println("----- " + file);
                    System.out.println(text);
                } else {
                    Files.writeString(file, text, StandardCharsets.UTF_8);
                }
            }
        }
        return changes;
    }

    private static String heal(List<String> lines, Map<String, List<String>> current, HealingReport.Event e) {
        List<String> locators = current.get(e.element());
        if (locators == null) {
            return "skipped: no element '" + e.element() + "' in the file (renamed?)";
        }
        if (locators.stream().anyMatch(l -> l.contains("${"))) {
            return "skipped: locators use placeholders; fix by hand, e.g. " + e.working();
        }
        if (!locators.equals(e.locators())) {
            return "skipped: the file changed since the run; current " + locators;
        }
        int start = keyLine(lines, e.element());
        if (start < 0) {
            return "skipped: can't find '" + e.element() + "' in the file";
        }
        int end = start + 1;
        while (end < lines.size() && lines.get(end).startsWith("    ")) {
            end++;
        }
        List<String> updated = new ArrayList<>();
        updated.add(e.working());
        for (String l : locators) {
            if (!e.failed().contains(l) && !l.equals(e.working())) {
                updated.add(l);
            }
        }
        List<String> block = new ArrayList<>();
        block.add("  # Healed " + LocalDate.now() + " (" + (e.method().equals("fingerprint") ? "fingerprint, score " + e.score() : "fallback")
                + "): " + String.join(", ", e.failed()) + " stopped matching");
        if (updated.size() == 1) {
            block.add("  " + PageGenerator.scalar(e.element()) + ": " + PageGenerator.scalar(updated.get(0)));
        } else {
            block.add("  " + PageGenerator.scalar(e.element()) + ":");
            updated.forEach(l -> block.add("    - " + PageGenerator.scalar(l)));
        }
        for (int i = end - 1; i >= start; i--) {
            lines.remove(i);
        }
        lines.addAll(start, block);
        current.put(e.element(), updated);
        return "updated: primary is now " + e.working();
    }

    /** The line "  Name:" of an element, written plain or quoted. */
    static int keyLine(List<String> lines, String name) {
        String plain = "  " + name + ":";
        String quoted = "  " + PageGenerator.scalar(name) + ":";
        String single = "  '" + name.replace("'", "''") + "':";
        String dq = "  \"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\":";
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.startsWith("   ")) {
                continue;
            }
            if (l.startsWith(plain) || l.startsWith(quoted) || l.startsWith(single) || l.startsWith(dq)) {
                return i;
            }
        }
        return -1;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> locators(String yaml) throws IOException {
        Map<String, Object> root = YAML.readValue(yaml, Map.class);
        Map<String, List<String>> out = new LinkedHashMap<>();
        Object elements = root == null ? null : root.get("elements");
        if (elements instanceof Map<?, ?> map) {
            for (Map.Entry<String, Object> e : ((Map<String, Object>) map).entrySet()) {
                out.put(e.getKey(), e.getValue() instanceof List<?> l ? l.stream().map(String::valueOf).toList()
                        : List.of(String.valueOf(e.getValue())));
            }
        }
        return out;
    }
}
