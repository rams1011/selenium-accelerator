package com.accelerator.generator;

import com.accelerator.model.ElementModel;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.model.UrlPattern;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code flows}: a navigation feature from the crawl graph ({@code target/crawl-graph.json}): for every page reached
 * from the start page, one scenario that takes the shortest way there, clicking what the crawl clicked and checking
 * each page on the way.
 * <pre>
 *   Scenario: Reach Trips New from Home
 *     Given I am on the "Home" page
 *     When I click "Trips link"
 *     Then I should be on the "Trips" page
 *     When I click "New trip link"
 *     Then I should be on the "Trips New" page
 * </pre>
 * The clicked element is taken from the page's file when one matches the link text (by name, or by a text or link
 * locator); otherwise the step uses an inline locator ({@code link=Trips}, {@code text=Open}). Pages without a page
 * file, and visits recorded by --watch (nothing clicked), are not used.
 */
public final class Flows {

    private Flows() {
    }

    /** {@code flows [--graph file] [--pages dir] [--out file] [--force]}. */
    public static int run(String[] args, PrintStream out) throws IOException {
        Path graphFile = Path.of("target", "crawl-graph.json");
        Path pagesDir = Path.of("src", "test", "resources", "pages");
        Path target = Path.of("src", "test", "resources", "features", "navigation.feature");
        boolean force = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--graph" -> graphFile = Path.of(value(args, ++i));
                case "--pages" -> pagesDir = Path.of(value(args, ++i));
                case "--out" -> target = Path.of(value(args, ++i));
                case "--force" -> force = true;
                case "--help" -> {
                    out.println("""
                            accelerator flows [--graph target/crawl-graph.json] [--pages <dir>] [--out <file>] [--force]
                              A scenario for every page reached from the crawl's start page: the shortest way there.
                              Default --out src/test/resources/features/navigation.feature, kept without --force.""");
                    return 0;
                }
                default -> throw new IllegalArgumentException("Unknown option " + args[i] + " for flows; see 'flows --help'");
            }
        }
        if (Files.exists(target) && !force) {
            out.println(target + " exists, kept (--force to write it again)");
            return 0;
        }
        NavGraph graph = NavGraph.read(graphFile);
        String feature = feature(graph, pagesDir, graphFile);
        if (feature == null) {
            out.println("No page is reached from the start page by a link or a click in " + graphFile
                    + " (or the pages have no page files): nothing written");
            return 1;
        }
        if (target.toAbsolutePath().getParent() != null) {
            Files.createDirectories(target.toAbsolutePath().getParent());
        }
        Files.writeString(target, feature, StandardCharsets.UTF_8);
        long scenarios = feature.lines().filter(l -> l.trim().startsWith("Scenario:")).count();
        out.printf("%s: %d scenario(s)%n", target.toAbsolutePath(), scenarios);
        return 0;
    }

    /** The feature text, or null if no page is reached. */
    static String feature(NavGraph graph, Path pagesDir, Path graphFile) throws IOException {
        Map<String, PageModel> files = new LinkedHashMap<>();
        for (NavGraph.Node n : graph.pages()) {
            Path f = n.file().isEmpty() ? null : pagesDir.resolve(n.file());
            if (f != null && Files.isRegularFile(f) && !files.containsKey(n.name())) {
                files.put(n.name(), PageFileReader.read(n.name(), Files.readString(f, StandardCharsets.UTF_8), f.toString()));
            }
        }
        if (graph.pages().isEmpty() || !files.containsKey(graph.pages().get(0).name())) {
            return null;
        }
        NavGraph.Node start = graph.pages().get(0);
        // shortest ways from the start page, over links and clicks between pages that have files
        Map<String, List<NavGraph.Link>> way = new LinkedHashMap<>();
        way.put(start.name(), List.of());
        Deque<String> queue = new ArrayDeque<>(List.of(start.name()));
        Map<String, List<NavGraph.Link>> out = graph.out();
        while (!queue.isEmpty()) {
            String page = queue.poll();
            for (NavGraph.Link l : out.getOrDefault(page, List.of())) {
                if (l.label() == null || !files.containsKey(l.to()) || way.containsKey(l.to())) {
                    continue;
                }
                List<NavGraph.Link> longer = new ArrayList<>(way.get(page));
                longer.add(l);
                way.put(l.to(), longer);
                queue.add(l.to());
            }
        }
        way.remove(start.name());
        if (way.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Feature: Navigation from ").append(start.name()).append('\n');
        sb.append("  # Made by 'accelerator flows' on ").append(LocalDate.now()).append(" from ")
                .append(graphFile.toString().replace('\\', '/')).append(": the shortest way to each page the crawl\n")
                .append("  # reached. Review the clicks, then keep the scenarios that matter. Written again only with --force.\n");
        PageModel startFile = files.get(start.name());
        for (Map.Entry<String, List<NavGraph.Link>> e : way.entrySet()) {
            sb.append("\n  Scenario: Reach ").append(e.getKey()).append(" from ").append(start.name()).append('\n');
            if (startFile.url() != null && !UrlPattern.isPattern(startFile.url())) {
                sb.append("    Given I am on the \"").append(start.name()).append("\" page\n");
            } else {
                sb.append("    Given I open the url \"").append(q(Urls.relative(start.url()))).append("\"\n");
                sb.append("    And I am working on the \"").append(start.name()).append("\" page\n");
            }
            for (NavGraph.Link l : e.getValue()) {
                sb.append("    When I click \"").append(q(element(files.get(l.from()), l))).append("\"\n");
                sb.append("    Then I should be on the \"").append(l.to()).append("\" page\n");
            }
        }
        return sb.toString();
    }

    /** The element of the page that the link's label names, else an inline locator for it. */
    static String element(PageModel page, NavGraph.Link link) {
        String label = link.label().trim();
        String l = label.toLowerCase(Locale.ROOT);
        if (page != null) {
            for (ElementModel e : page.elements().values()) {
                if (e.name().equalsIgnoreCase(label)) {
                    return e.name();
                }
            }
            for (ElementModel e : page.elements().values()) {
                for (String loc : e.locators()) {
                    String x = loc.trim().toLowerCase(Locale.ROOT);
                    if (x.equals("link=" + l) || x.equals("text=" + l) || x.equals("partiallink=" + l)) {
                        return e.name();
                    }
                }
            }
            for (ElementModel e : page.elements().values()) {
                String n = e.name().toLowerCase(Locale.ROOT);
                if (n.startsWith(l + " ") && n.substring(l.length() + 1).matches("link|button|tab|menu item|menu")) {
                    return e.name();
                }
            }
        }
        return ("link".equals(link.how()) ? "link=" : "text=") + label;
    }

    private static String q(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String value(String[] args, int i) {
        if (i >= args.length) {
            throw new IllegalArgumentException(args[i - 1] + " needs a value");
        }
        return args[i];
    }
}
