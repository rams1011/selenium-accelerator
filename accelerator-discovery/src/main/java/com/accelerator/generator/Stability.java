package com.accelerator.generator;

import com.accelerator.healing.HealingHistory;
import com.accelerator.model.ElementModel;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code stability}: how likely each element's primary locator is to break, 0 (fragile) to 100 (stable), weakest
 * first in {@code target/locator-stability.md}. Read from the page files and the project's healing history; no
 * browser.
 * <ul>
 *   <li>By kind: a test id (100), an id (90), a name (80), a role (75), link text (65), text and CSS (60), shadow
 *       paths (55), a class or an XPath (45), a bare tag (35).</li>
 *   <li>Less when it looks generated (an id or class with long numbers or hashes: {@code css-1x2y3z},
 *       {@code ember123}), depends on position ({@code :nth-child}, {@code [3]}, an absolute XPath), or is a long
 *       path; less without a fallback locator.</li>
 *   <li>Less for each time the element broke ({@code healing-history.json}, written by {@code heal}) and for the
 *       kind of locator breaking often in this project.</li>
 * </ul>
 * {@code --min 60} makes the exit code 1 when any element scores below 60, for a pipeline.
 */
public final class Stability {

    private static final Pattern GENERATED = Pattern.compile(
            "\\d{4,}|[0-9a-f]{8,}|\\b(css|sc|jss|emotion|ember|mui|ng|react|svelte)-?[a-z0-9]*\\d[a-z0-9]*", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSITION = Pattern.compile(":nth-(child|of-type)|:first-child|:last-child|\\[\\d+]");

    private Stability() {
    }

    /** One element's score and why. */
    public record Score(String page, String element, String locator, int score, List<String> why) {

        String band() {
            return score >= 80 ? "stable" : score >= 50 ? "fair" : "fragile";
        }
    }

    /** {@code stability [--pages dir] [--history file] [--out file] [--min n]}. */
    public static int run(String[] args, PrintStream out) throws IOException {
        Path pages = Path.of("src", "test", "resources", "pages");
        Path history = null;
        Path report = Path.of("target", "locator-stability.md");
        int min = -1;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--pages" -> pages = Path.of(value(args, ++i));
                case "--history" -> history = Path.of(value(args, ++i));
                case "--out" -> report = Path.of(value(args, ++i));
                case "--min" -> min = Integer.parseInt(value(args, ++i));
                case "--help" -> {
                    out.println("""
                            accelerator stability [--pages <dir>] [--history <file>] [--out <file>] [--min <0-100>]
                              How likely each element's primary locator is to break, 0 to 100, weakest first:
                              by its kind (test id, id, name ... XPath), whether it looks generated or depends on
                              position, whether it has a fallback, and how often it broke (healing-history.json,
                              written by 'heal'). Writes target/locator-stability.md. With --min, the exit code is 1
                              when an element scores below it.""");
                    return 0;
                }
                default -> throw new IllegalArgumentException("Unknown option " + args[i] + " for stability; see 'stability --help'");
            }
        }
        if (!Files.isDirectory(pages)) {
            throw new IOException("No pages folder " + pages.toAbsolutePath());
        }
        HealingHistory h = history == null ? HealingHistory.current() : HealingHistory.read(history);
        List<Score> scores = check(pages, h);
        String md = markdown(scores, min);
        if (report.toAbsolutePath().getParent() != null) {
            Files.createDirectories(report.toAbsolutePath().getParent());
        }
        Files.writeString(report, md, StandardCharsets.UTF_8);
        long fragile = scores.stream().filter(s -> s.score() < 50).count();
        out.printf("%d element(s): average %d, %d stable, %d fair, %d fragile%n", scores.size(), average(scores),
                scores.stream().filter(s -> s.score() >= 80).count(),
                scores.stream().filter(s -> s.score() >= 50 && s.score() < 80).count(), fragile);
        scores.stream().limit(5).filter(s -> s.score() < 80).forEach(s -> out.printf("  %3d  %s > %s  %s (%s)%n",
                s.score(), s.page(), s.element(), s.locator(), String.join(", ", s.why())));
        out.println("Report: " + report.toAbsolutePath());
        if (min >= 0) {
            int threshold = min;
            long below = scores.stream().filter(s -> s.score() < threshold).count();
            if (below > 0) {
                out.printf("%d element(s) below --min %d%n", below, min);
                return 1;
            }
        }
        return 0;
    }

    /** Every element of every page file, weakest first. */
    static List<Score> check(Path pagesDir, HealingHistory history) throws IOException {
        List<Score> out = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> s = Files.walk(pagesDir)) {
            files = s.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
        for (Path f : files) {
            String base = f.getFileName().toString().replaceFirst("\\.yaml$", "");
            PageModel page;
            try {
                page = PageFileReader.read(base, Files.readString(f, StandardCharsets.UTF_8), f.toString());
            } catch (RuntimeException e) {
                continue;   // a broken file: validate reports it
            }
            for (Map.Entry<String, ElementModel> e : page.elements().entrySet()) {
                List<String> locators = e.getValue().locators();
                if (locators == null || locators.isEmpty()) {
                    continue;
                }
                out.add(score(base, e.getKey(), locators, history));
            }
        }
        out.sort(Comparator.comparingInt(Score::score).thenComparing(Score::page).thenComparing(Score::element));
        return out;
    }

    /** The score of an element's primary locator. */
    static Score score(String page, String element, List<String> locators, HealingHistory history) {
        String locator = locators.get(0);
        String kind = HealingHistory.kind(locator);
        List<String> why = new ArrayList<>();
        int score = switch (kind) {
            case "test-id" -> 100;
            case "id" -> 90;
            case "name" -> 80;
            case "role" -> 75;
            case "link" -> 65;
            case "text", "css" -> 60;
            case "shadow" -> 55;
            case "class", "xpath" -> 45;
            default -> 35;   // tag
        };
        why.add(kind);
        String value = locator.contains("=") && !locator.startsWith("/") && !locator.startsWith("(")
                && Character.isLetter(locator.charAt(0)) ? locator.substring(locator.indexOf('=') + 1) : locator;
        if (!kind.equals("text") && !kind.equals("link") && !value.contains("${") && GENERATED.matcher(value).find()) {
            score -= 40;
            why.add("looks generated");
        }
        if (POSITION.matcher(value).find() || kind.equals("xpath") && (value.startsWith("/html") || value.matches("^/[a-z].*"))) {
            score -= 25;
            why.add("depends on position");
        }
        long steps = Stream.of(value.split(">|\\s+|/+")).filter(x -> !x.isBlank()).count();
        if ((kind.equals("css") || kind.equals("xpath")) && steps >= 4) {
            score -= 10;
            why.add("long path");
        }
        if (locators.size() == 1) {
            score -= 10;
            why.add("no fallback");
        }
        int broke = history.breaks(page, element);
        if (broke > 0) {
            score -= Math.min(45, 15 * broke);
            why.add("broke " + broke + " time(s)");
        }
        int kindBroke = history.kindBreaks(kind);
        if (kindBroke > 0) {
            score -= Math.min(15, 3 * kindBroke);
            why.add(kind + " locators broke " + kindBroke + " time(s) here");
        }
        return new Score(page, element, locator, Math.max(0, Math.min(100, score)), List.copyOf(why));
    }

    static String markdown(List<Score> scores, int min) {
        StringBuilder sb = new StringBuilder("# Locator stability\n\n");
        sb.append("- **Made:** ").append(LocalDate.now()).append(" by `accelerator stability`\n");
        sb.append("- **Elements:** ").append(scores.size()).append(", average ").append(average(scores)).append(" of 100: ")
                .append(scores.stream().filter(s -> s.score() >= 80).count()).append(" stable (80+), ")
                .append(scores.stream().filter(s -> s.score() >= 50 && s.score() < 80).count()).append(" fair, ")
                .append(scores.stream().filter(s -> s.score() < 50).count()).append(" fragile (under 50)\n");
        if (min >= 0) {
            sb.append("- **Minimum:** ").append(min).append(" (--min): ")
                    .append(scores.stream().filter(s -> s.score() < min).count()).append(" below\n");
        }
        sb.append("\nWeakest first. Make a fragile one stable with a test id in the app (`data-testid`), or a ")
                .append("fallback locator in the page file.\n\n");
        sb.append("| Score | Page file | Element | Primary locator | Why |\n|---|---|---|---|---|\n");
        for (Score s : scores) {
            sb.append("| ").append(s.score()).append(" ").append(s.band()).append(" | `").append(s.page()).append(".yaml` | ")
                    .append(s.element().replace("|", "\\|")).append(" | `").append(s.locator().replace("|", "\\|"))
                    .append("` | ").append(String.join(", ", s.why())).append(" |\n");
        }
        return sb.toString();
    }

    private static int average(List<Score> scores) {
        return (int) Math.round(scores.stream().mapToInt(Score::score).average().orElse(0));
    }

    private static String value(String[] args, int i) {
        if (i >= args.length) {
            throw new IllegalArgumentException(args[i - 1] + " needs a value");
        }
        return args[i];
    }
}
