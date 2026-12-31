package com.accelerator.discovery.heal;

import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.healing.HealingReport;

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
 *   .\generate-page.ps1 --heal --pr                    on a new branch, committed, pushed, with a pull request
 *                                                      (--branch name, --base branch; see {@link HealPullRequest})
 *   .\generate-page.ps1 --heal path\to\report.json --out src\test\resources\pages
 * </pre>
 * Elements whose locators contain placeholders ({@code ${requestNo}}) are listed for a manual fix.
 */
public final class HealApplier {


    private HealApplier() {
    }

    /** Result per element: "updated", or why it was skipped. */
    public record Change(String page, String element, String outcome) {
    }

    public static int run(String[] args) throws IOException {
        Path report = Path.of("target", "healing-report.json");
        Path pages = Path.of("src", "test", "resources", "pages");
        boolean print = false;
        boolean pr = false;
        String branch = null;
        String base = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--heal" -> {
                    if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                        report = Path.of(args[++i]);
                    }
                }
                case "--out" -> pages = Path.of(args[++i]);
                case "--print" -> print = true;
                case "--pr" -> pr = true;
                case "--branch" -> branch = args[++i];
                case "--base" -> base = args[++i];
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
        HealPullRequest request = null;
        String from = null;
        if (pr) {
            if (print) {
                throw new IllegalArgumentException("--pr writes the heals on a branch: not with --print");
            }
            request = new HealPullRequest(pages, List.of(pages, com.accelerator.healing.HealingHistory.file()));
            from = request.check();
        }
        List<HealingReport.Event> events = HealingReport.read(report);
        List<Change> changes = apply(events, pages, print);
        if (!print) {
            learn(events, changes);
        }
        if (changes.isEmpty()) {
            System.out.println("Nothing to heal: " + report + " has no entries.");
        }
        for (Change c : changes) {
            System.out.printf("  %-14s %-40s %s%n", c.page() == null ? "(code)" : c.page(), c.element(), c.outcome());
        }
        long updated = changes.stream().filter(c -> c.outcome().startsWith("updated")).count();
        System.out.printf("%n%d element(s) %s.%s%n", updated, print ? "would be updated" : "updated",
                print || request != null ? "" : " Review the diff (git diff) before committing.");
        if (request != null) {
            request.open(from, branch, base == null ? from : base, changes).forEach(System.out::println);
        }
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
            Map<String, List<String>> current = new java.util.HashMap<>(PageFiles.read(String.join("\n", lines)).elements());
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
                    PageFiles.write(file, text);
                }
            }
        }
        return changes;
    }

    /**
     * The heals applied are ones a person put into the page files: {@code healing-history.json} learns from them
     * (healing weights, and the breaks the {@code stability} command shows).
     */
    private static void learn(List<HealingReport.Event> events, List<Change> changes) throws IOException {
        java.util.Set<String> updated = new java.util.HashSet<>();
        changes.stream().filter(c -> c.outcome().startsWith("updated")).forEach(c -> updated.add(c.page() + "|" + c.element()));
        if (updated.isEmpty()) {
            return;
        }
        com.accelerator.healing.HealingHistory history = com.accelerator.healing.HealingHistory.current();
        events.stream().filter(e -> updated.contains(e.page() + "|" + e.element())).forEach(history::learn);
        history.write(com.accelerator.healing.HealingHistory.file());
        System.out.println("Learned from " + updated.size() + " heal(s): " + com.accelerator.healing.HealingHistory.file());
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
        List<String> updated = new ArrayList<>();
        updated.add(e.working());
        for (String l : locators) {
            if (!e.failed().contains(l) && !l.equals(e.working())) {
                updated.add(l);
            }
        }
        String note = "Healed " + LocalDate.now() + " (" + (e.method().equals("fingerprint") ? "fingerprint, score " + e.score() : "fallback")
                + "): " + String.join(", ", e.failed()) + " stopped matching";
        if (!PageFiles.replaceElement(lines, e.element(), note, updated)) {
            return "skipped: can't find '" + e.element() + "' in the file";
        }
        current.put(e.element(), updated);
        return "updated: primary is now " + e.working();
    }
}
