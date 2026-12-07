package com.accelerator.generator;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import com.accelerator.repository.ObjectRepository;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code coverage}: which page files and elements the tests use, and which pages the last crawl found that have no
 * page file ({@code target/coverage.md}).
 * <ul>
 *   <li>A feature uses a page when a step names it ({@code I am on the "Login" page}, {@code should be on},
 *       {@code working on}); a page object uses it by {@code pageFile()} or {@code ObjectRepository.element/page}.</li>
 *   <li>An element counts as used when a feature or a Java source has its name as a quoted string
 *       ({@code "Login button"}, {@code element("Login button")}).</li>
 * </ul>
 * It reads the sources as text, so it can't tell which page a quoted name meant: an element name used on any page
 * counts for every page that has it.
 */
public final class Coverage {

    private static final Pattern FEATURE_PAGE = Pattern.compile("(?:on|to|working on) the \"([^\"]+)\" page");
    private static final Pattern QUOTED = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern JAVA_PAGE = Pattern.compile(
            "pageFile\\(\\)\\s*\\{\\s*return\\s*\"([^\"]+)\"|ObjectRepository\\.(?:element|page)\\(\\s*\"([^\"]+)\"");

    private Coverage() {
    }

    /** What one page file's coverage is. */
    record PageUse(String page, String file, List<String> features, List<String> javaFiles, List<String> elements,
                   List<String> unused) {

        boolean used() {
            return !features.isEmpty() || !javaFiles.isEmpty();
        }
    }

    record Result(List<PageUse> pages, List<String> notInFiles) {

        long usedPages() {
            return pages.stream().filter(PageUse::used).count();
        }

        int elements() {
            return pages.stream().mapToInt(p -> p.elements().size()).sum();
        }

        int unusedElements() {
            return pages.stream().mapToInt(p -> p.unused().size()).sum();
        }
    }

    /** {@code coverage [--pages dir] [--features dir] [--java dir] [--graph file] [--out file]}. */
    public static int run(String[] args, PrintStream out) throws IOException {
        Path pages = Path.of("src", "test", "resources", "pages");
        Path features = Path.of("src", "test", "resources", "features");
        Path java = Path.of("src", "test", "java");
        Path graph = Path.of("target", "crawl-graph.json");
        Path report = Path.of("target", "coverage.md");
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--pages" -> pages = Path.of(value(args, ++i));
                case "--features" -> features = Path.of(value(args, ++i));
                case "--java" -> java = Path.of(value(args, ++i));
                case "--graph" -> graph = Path.of(value(args, ++i));
                case "--out" -> report = Path.of(value(args, ++i));
                case "--help" -> {
                    out.println("""
                            accelerator coverage [--pages <dir>] [--features <dir>] [--java <dir>] [--graph <file>] [--out <file>]
                              Which page files and elements no feature or page object uses, and which pages the last
                              crawl (target/crawl-graph.json) found without a page file. Writes target/coverage.md.""");
                    return 0;
                }
                default -> throw new IllegalArgumentException("Unknown option " + args[i] + " for coverage; see 'coverage --help'");
            }
        }
        if (!Files.isDirectory(pages)) {
            throw new IOException("No pages folder " + pages.toAbsolutePath());
        }
        Result r = check(pages, features, java, Files.isRegularFile(graph) ? NavGraph.read(graph) : null);
        String md = markdown(r);
        if (report.toAbsolutePath().getParent() != null) {
            Files.createDirectories(report.toAbsolutePath().getParent());
        }
        Files.writeString(report, md, StandardCharsets.UTF_8);
        out.printf("%d page file(s): %d used by features or page objects, %d not used%n", r.pages().size(),
                r.usedPages(), r.pages().size() - r.usedPages());
        out.printf("%d element(s): %d used, %d not used%n", r.elements(), r.elements() - r.unusedElements(), r.unusedElements());
        if (!r.notInFiles().isEmpty()) {
            out.printf("%d page(s) found by the last crawl have no page file%n", r.notInFiles().size());
        }
        out.println("Report: " + report.toAbsolutePath());
        return 0;
    }

    static Result check(Path pagesDir, Path featuresDir, Path javaDir, NavGraph graph) throws IOException {
        // which features and page objects use each page file (by file name), and every quoted string
        Map<String, Set<String>> featuresByFile = new LinkedHashMap<>();
        Map<String, Set<String>> javaByFile = new LinkedHashMap<>();
        Set<String> quoted = new HashSet<>();
        for (Path f : files(featuresDir, ".feature")) {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            String name = featuresDir.relativize(f).toString().replace('\\', '/');
            Matcher m = FEATURE_PAGE.matcher(text);
            while (m.find()) {
                featuresByFile.computeIfAbsent(ObjectRepository.fileName(m.group(1)), k -> new LinkedHashSet<>()).add(name);
            }
            collectQuoted(text, quoted);
        }
        for (Path f : files(javaDir, ".java")) {
            String text = Files.readString(f, StandardCharsets.UTF_8);
            String name = f.getFileName().toString();
            Matcher m = JAVA_PAGE.matcher(text);
            while (m.find()) {
                String page = m.group(1) != null ? m.group(1) : m.group(2);
                javaByFile.computeIfAbsent(ObjectRepository.fileName(page), k -> new LinkedHashSet<>()).add(name);
            }
            collectQuoted(text, quoted);
        }
        List<PageUse> uses = new ArrayList<>();
        Set<String> fileNames = new HashSet<>();
        for (Path f : files(pagesDir, ".yaml")) {
            String base = f.getFileName().toString().replaceFirst("\\.yaml$", "");
            fileNames.add(f.getFileName().toString());
            PageModel page;
            try {
                page = PageFileReader.read(base, Files.readString(f, StandardCharsets.UTF_8), f.toString());
            } catch (RuntimeException e) {
                continue;   // a broken file: validate reports it
            }
            List<String> elements = new ArrayList<>(page.elements().keySet());
            List<String> unused = elements.stream()
                    .filter(e -> !quoted.contains(e) && !quoted.contains(base + " > " + e)).toList();
            boolean common = base.equals(ObjectRepository.COMMON);
            uses.add(new PageUse(base, f.getFileName().toString(),
                    List.copyOf(featuresByFile.getOrDefault(base, common ? Set.of("(every page)") : Set.of())),
                    List.copyOf(javaByFile.getOrDefault(base, Set.of())), elements, unused));
        }
        List<String> notInFiles = new ArrayList<>();
        if (graph != null) {
            for (NavGraph.Node n : graph.pages()) {
                if (n.file().isEmpty() || !fileNames.contains(n.file())) {
                    notInFiles.add(n.name() + " (" + Urls.relativeTo(n.url(), Urls.origin(n.url())) + ")");
                }
            }
        }
        return new Result(uses, notInFiles);
    }

    static String markdown(Result r) {
        StringBuilder sb = new StringBuilder("# Test coverage of the page files\n\n");
        sb.append("- **Made:** ").append(LocalDate.now()).append(" by `accelerator coverage`\n");
        sb.append("- **Pages:** ").append(r.pages().size()).append(" page file(s), ").append(r.usedPages())
                .append(" used by a feature or a page object\n");
        sb.append("- **Elements:** ").append(r.elements()).append(", ").append(r.elements() - r.unusedElements())
                .append(" named in a feature or Java source\n\n");
        sb.append("| Page file | Features | Page objects | Elements used |\n|---|---|---|---|\n");
        for (PageUse p : r.pages()) {
            sb.append("| `").append(p.file()).append("` | ").append(p.features().isEmpty() ? "**none**" : String.join(", ", p.features()))
                    .append(" | ").append(p.javaFiles().isEmpty() ? "" : String.join(", ", p.javaFiles())).append(" | ")
                    .append(p.elements().size() - p.unused().size()).append(" of ").append(p.elements().size()).append(" |\n");
        }
        List<PageUse> withUnused = r.pages().stream().filter(p -> !p.unused().isEmpty()).toList();
        if (!withUnused.isEmpty()) {
            sb.append("\n## Elements no test names\n\n");
            withUnused.forEach(p -> sb.append("- `").append(p.file()).append("`: ").append(String.join(", ", new TreeSet<>(p.unused())))
                    .append('\n'));
        }
        if (!r.notInFiles().isEmpty()) {
            sb.append("\n## Pages the last crawl found without a page file\n\n");
            r.notInFiles().forEach(n -> sb.append("- ").append(n).append('\n'));
        }
        return sb.toString();
    }

    private static void collectQuoted(String text, Set<String> into) {
        Matcher m = QUOTED.matcher(text);
        while (m.find()) {
            into.add(m.group(1).replace("\\\"", "\""));
        }
    }

    private static List<Path> files(Path dir, String ext) throws IOException {
        if (dir == null || !Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(ext)).sorted().toList();
        }
    }

    private static String value(String[] args, int i) {
        if (i >= args.length) {
            throw new IllegalArgumentException(args[i - 1] + " needs a value");
        }
        return args[i];
    }
}
