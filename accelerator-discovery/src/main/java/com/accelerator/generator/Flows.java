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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code flows}: navigation tests from the crawl graph ({@code target/crawl-graph.json}): for every page reached
 * from the start page, the shortest way there, clicking what the crawl clicked (or what you clicked during --watch)
 * and checking each page on the way. A feature by default:
 * <pre>
 *   Scenario: Reach Trips New from Home
 *     Given I am on the "Home" page
 *     When I click "Trips link"
 *     Then I should be on the "Trips" page
 *     When I click "New trip link"
 *     Then I should be on the "Trips New" page
 * </pre>
 * With {@code --test}, a TestNG class that does the same with the page objects {@code codegen} wrote
 * ({@link #testClass}).
 * <p>
 * The clicked element is taken from the page's file, or from common.yaml: by the locators --watch recorded, else by
 * the link text (by name, or by a text or link locator). Otherwise the step uses an inline locator ({@code link=Trips},
 * {@code text=Open}, or the recorded one). Pages without a page file, the sign-in page, and visits (a typed address,
 * the back button: nothing clicked) are not ways.
 */
public final class Flows {

    private static final Pattern CLICK_METHOD = Pattern.compile("public \\S+ (click\\w+)\\(([^)]*)\\)");

    private Flows() {
    }

    /** {@code flows [--graph file] [--pages dir] [--out file] [--force] [--test ...]}. */
    public static int run(String[] args, PrintStream out) throws IOException {
        Path graphFile = Path.of("target", "crawl-graph.json");
        Path pagesDir = Path.of("src", "test", "resources", "pages");
        Path target = null;
        Path javaOut = Path.of("src", "test", "java");
        String pkg = null;
        String testPkg = null;
        String cls = "NavigationTest";
        boolean force = false;
        boolean test = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--graph" -> graphFile = Path.of(value(args, ++i));
                case "--pages" -> pagesDir = Path.of(value(args, ++i));
                case "--out" -> target = Path.of(value(args, ++i));
                case "--force" -> force = true;
                case "--test" -> test = true;
                case "--java-out" -> javaOut = Path.of(value(args, ++i));
                case "--package" -> pkg = value(args, ++i);
                case "--test-package" -> testPkg = value(args, ++i);
                case "--class" -> cls = value(args, ++i);
                case "--help" -> {
                    out.println("""
                            accelerator flows [--graph target/crawl-graph.json] [--pages <dir>] [--out <file>] [--force]
                              A scenario for every page reached from the crawl's start page: the shortest way there.
                              Default --out src/test/resources/features/navigation.feature, kept without --force.
                            accelerator flows --test [--java-out src/test/java] [--package <pages>] [--test-package <tests>]
                                                     [--class NavigationTest] [--force]
                              The same as a TestNG class, with the page objects codegen wrote (run codegen first).
                              A test per page; SignedInTest when the project has a sign-in page. Written once, kept
                              without --force. After a --watch it follows the clicks you made.""");
                    return 0;
                }
                default -> throw new IllegalArgumentException("Unknown option " + args[i] + " for flows; see 'flows --help'");
            }
        }
        NavGraph graph = NavGraph.read(graphFile);
        if (test) {
            return writeTest(graph, graphFile, pagesDir, javaOut, pkg, testPkg, cls, force, out);
        }
        if (target == null) {
            target = Path.of("src", "test", "resources", "features", "navigation.feature");
        }
        if (Files.exists(target) && !force) {
            out.println(target + " exists, kept (--force to write it again)");
            return 0;
        }
        String feature = feature(graph, pagesDir, graphFile);
        if (feature == null) {
            out.println("No page is reached from the start page by a link or a click in " + graphFile
                    + " (or the pages have no page files): nothing written");
            return 1;
        }
        write(target, feature);
        long scenarios = feature.lines().filter(l -> l.trim().startsWith("Scenario:")).count();
        out.printf("%s: %d scenario(s)%n", target.toAbsolutePath(), scenarios);
        return 0;
    }

    // ------------------------------------------------------------------ ways

    /** The page files the graph's pages have, by page name (read once). */
    private record GraphPages(Map<String, PageModel> byName, PageModel common, String signInFile) {
    }

    private static GraphPages pageFiles(NavGraph graph, Path pagesDir) throws IOException {
        Map<String, PageModel> files = new LinkedHashMap<>();
        for (NavGraph.Node n : graph.pages()) {
            Path f = n.file().isEmpty() ? null : pagesDir.resolve(n.file());
            if (f != null && Files.isRegularFile(f) && !files.containsKey(n.name()) && !n.file().equals("common.yaml")) {
                files.put(n.name(), PageFileReader.read(n.name(), Files.readString(f, StandardCharsets.UTF_8), f.toString()));
            }
        }
        Path c = pagesDir.resolve("common.yaml");
        PageModel common = Files.isRegularFile(c)
                ? PageFileReader.read("Common", Files.readString(c, StandardCharsets.UTF_8), c.toString()) : null;
        CodeGenerator.SignIn signIn = CodeGenerator.SignIn.of(codePages(pagesDir).values());
        return new GraphPages(files, common, signIn.page() == null ? null : signIn.page().fileName() + ".yaml");
    }

    /** The start page: the graph's first page with a page file, not the sign-in page (a watch may start there). */
    private static NavGraph.Node start(NavGraph graph, GraphPages files) {
        return graph.pages().stream()
                .filter(n -> files.byName().containsKey(n.name()) && !n.file().equals(files.signInFile()))
                .findFirst().orElse(null);
    }

    /** The shortest ways from {@code start} to each page, over links and clicks between pages that have files. */
    private static Map<String, List<NavGraph.Link>> ways(NavGraph graph, GraphPages files, NavGraph.Node start) {
        Map<String, List<NavGraph.Link>> way = new LinkedHashMap<>();
        way.put(start.name(), List.of());
        Deque<String> queue = new ArrayDeque<>(List.of(start.name()));
        Map<String, List<NavGraph.Link>> out = graph.out();
        while (!queue.isEmpty()) {
            String page = queue.poll();
            for (NavGraph.Link l : out.getOrDefault(page, List.of())) {
                if (l.label() == null || "visit".equals(l.how()) || !files.byName().containsKey(l.to())
                        || way.containsKey(l.to()) || graph.page(l.to()).map(n -> n.file().equals(files.signInFile())).orElse(false)) {
                    continue;
                }
                List<NavGraph.Link> longer = new ArrayList<>(way.get(page));
                longer.add(l);
                way.put(l.to(), longer);
                queue.add(l.to());
            }
        }
        way.remove(start.name());
        return way;
    }

    // ------------------------------------------------------------------ feature

    /** The feature text, or null if no page is reached. */
    static String feature(NavGraph graph, Path pagesDir, Path graphFile) throws IOException {
        GraphPages files = pageFiles(graph, pagesDir);
        NavGraph.Node start = start(graph, files);
        if (start == null) {
            return null;
        }
        Map<String, List<NavGraph.Link>> way = ways(graph, files, start);
        if (way.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Feature: Navigation from ").append(start.name()).append('\n');
        sb.append("  # Made by 'accelerator flows' on ").append(LocalDate.now()).append(" from ")
                .append(graphFile.toString().replace('\\', '/')).append(": the shortest way to each page the crawl\n")
                .append("  # reached. Review the clicks, then keep the scenarios that matter. Written again only with --force.\n");
        PageModel startFile = files.byName().get(start.name());
        for (Map.Entry<String, List<NavGraph.Link>> e : way.entrySet()) {
            sb.append("\n  Scenario: Reach ").append(e.getKey()).append(" from ").append(start.name()).append('\n');
            if (startFile.url() != null && !UrlPattern.isPattern(startFile.url())) {
                sb.append("    Given I am on the \"").append(start.name()).append("\" page\n");
            } else {
                sb.append("    Given I open the url \"").append(q(Urls.relative(start.url()))).append("\"\n");
                sb.append("    And I am working on the \"").append(start.name()).append("\" page\n");
            }
            for (NavGraph.Link l : e.getValue()) {
                Target t = target(files.byName().get(l.from()), files.common(), l);
                Map<String, String> row = values(t, files.byName().get(l.from()), files.common(), l);
                String and = "When";
                for (Map.Entry<String, String> v : row.entrySet()) {
                    sb.append("    ").append(and).append(" I set the variable \"").append(q(v.getKey())).append("\" to \"")
                            .append(q(v.getValue())).append("\"\n");
                    and = "And";
                }
                sb.append("    ").append(and).append(" I click \"").append(q(t.element() != null ? t.element() : t.inline().get(0))).append("\"\n");
                sb.append("    Then I should be on the \"").append(l.to()).append("\" page\n");
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ what a step clicks

    /**
     * What a step clicks: an element of the page's file ({@code common} false) or of common.yaml ({@code common}
     * true), or, when neither has it, {@code inline} locators.
     */
    record Target(String element, boolean common, List<String> inline) {
    }

    /** The element of the page that the link's label names, else an inline locator for it. */
    static String element(PageModel page, NavGraph.Link link) {
        Target t = target(page, null, link);
        return t.element() != null ? t.element() : t.inline().get(0);
    }

    /**
     * The element a link clicks: by the locators --watch recorded (the page's file, then common.yaml), else by its
     * label (name, a link or text locator, or "label link|button|tab|menu item"), else inline locators: the recorded
     * ones, or {@code link=}/{@code text=} the label.
     */
    static Target target(PageModel page, PageModel common, NavGraph.Link link) {
        List<String> recorded = link.locators() == null ? List.of() : link.locators();
        if (!recorded.isEmpty()) {
            Set<String> wanted = new HashSet<>();
            recorded.forEach(l -> wanted.add(l.trim()));
            for (PageModel p : new PageModel[]{page, common}) {
                if (p == null) {
                    continue;
                }
                for (ElementModel e : p.elements().values()) {
                    if (e.locators().stream().map(String::trim).anyMatch(wanted::contains)) {
                        return new Target(e.name(), p == common, null);
                    }
                }
            }
        }
        String label = link.label() == null ? "" : link.label().trim();
        for (PageModel p : new PageModel[]{page, common}) {
            String name = byLabel(p, label);
            if (name != null) {
                return new Target(name, p == common, null);
            }
        }
        return new Target(null, false, !recorded.isEmpty() ? recorded
                : List.of(("link".equals(link.how()) ? "link=" : "text=") + label));
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");

    /**
     * The values of a click in a row for the ${...} placeholders of what the step clicks, in the order its locators
     * have them: by name, or by place when the file's placeholder was renamed. Empty for a click outside a row.
     */
    static Map<String, String> values(Target t, PageModel page, PageModel common, NavGraph.Link link) {
        Map<String, String> out = new LinkedHashMap<>();
        if (link.values() == null) {
            return out;
        }
        List<String> locators = t.inline();
        if (t.element() != null) {
            locators = (t.common() ? common : page).element(t.element()).map(ElementModel::locators).orElse(List.of());
        }
        List<String> given = new ArrayList<>(link.values().values());
        for (String l : locators) {
            Matcher m = PLACEHOLDER.matcher(l);
            while (m.find()) {
                String name = m.group(1);
                String byPlace = out.size() < given.size() ? given.get(out.size()) : null;
                String value = link.values().getOrDefault(name, byPlace);
                if (value != null) {
                    out.putIfAbsent(name, value);
                }
            }
        }
        return out;
    }

    private static String byLabel(PageModel page, String label) {
        if (page == null || label.isEmpty()) {
            return null;
        }
        String l = label.toLowerCase(Locale.ROOT);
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
        return null;
    }

    // ------------------------------------------------------------------ TestNG

    private static int writeTest(NavGraph graph, Path graphFile, Path pagesDir, Path javaOut, String pkg, String testPkg,
                                 String cls, boolean force, PrintStream out) throws IOException {
        Map<String, CodeGenerator.Page> code = codePages(pagesDir);
        if (pkg == null) {
            pkg = pagePackage(javaOut, code.values()).orElse("pages");
        }
        if (testPkg == null) {
            testPkg = pkg.endsWith(".pages") ? pkg.substring(0, pkg.length() - ".pages".length()) + ".tests" : pkg + ".tests";
        }
        Path target = javaOut.resolve(testPkg.replace('.', '/')).resolve(cls + ".java");
        if (Files.exists(target) && !force) {
            out.println(target + " exists, kept (--force to write it again, or --class <Name> for another class)");
            return 0;
        }
        Path pkgDir = javaOut.resolve(pkg.replace('.', '/'));
        Set<String> classes = new HashSet<>();
        for (CodeGenerator.Page p : code.values()) {
            String c = CodeGenerator.className(p);
            if (Files.exists(pkgDir.resolve(c + ".java")) || Files.exists(pkgDir.resolve(c + "Base.java"))) {
                classes.add(c);
            }
        }
        String text = testClass(graph, pagesDir, graphFile, pkg, testPkg, cls, classes::contains);
        if (text == null) {
            out.println("No page is reached from the start page by a link or a click in " + graphFile
                    + ", or the start page has no page object in " + pkgDir + " (run codegen first): nothing written");
            return 1;
        }
        write(target, text);
        long tests = text.lines().filter(l -> l.trim().startsWith("@Test")).count();
        out.printf("%s: %d test(s)%n", target.toAbsolutePath(), tests);
        return 0;
    }

    /**
     * A TestNG class with a test per page reached from the start page: it opens the start page, clicks the way there
     * with the page objects' {@code click...()} methods, and checks each page with {@code whenLoaded()}. Extends
     * SignedInTest when the project has a sign-in page, else BaseTest. {@code hasClass}: whether a page object class
     * exists (codegen wrote it); pages without one are left out. Null when no page is reached.
     */
    static String testClass(NavGraph graph, Path pagesDir, Path graphFile, String pkg, String testPkg, String cls,
                            java.util.function.Predicate<String> hasClass) throws IOException {
        GraphPages files = pageFiles(graph, pagesDir);
        Map<String, CodeGenerator.Page> code = codePages(pagesDir);
        NavGraph.Node start = start(graph, files);
        CodeGenerator.Page startPage = start == null ? null : code.get(stem(start.file()));
        if (startPage == null || !hasClass.test(CodeGenerator.className(startPage))) {
            return null;
        }
        Map<String, List<NavGraph.Link>> way = ways(graph, files, start);
        CodeGenerator.Page commonPage = code.get("common");
        boolean signIn = CodeGenerator.SignIn.of(code.values()).page() != null;

        Set<String> imports = new TreeSet<>();
        imports.add("org.testng.annotations.Test");
        imports.add(signIn ? "com.accelerator.base.SignedInTest" : "com.accelerator.base.BaseTest");
        Map<String, Set<String>> methods = new LinkedHashMap<>();
        StringBuilder tests = new StringBuilder();
        List<String> noClass = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Map.Entry<String, List<NavGraph.Link>> e : way.entrySet()) {
            StringBuilder body = new StringBuilder();
            String startCls = CodeGenerator.className(startPage);
            String var = variable(startCls);
            imports.add(pkg + "." + startCls);
            if (startPage.url() != null && !UrlPattern.isPattern(startPage.url())) {
                body.append("        ").append(startCls).append(' ').append(var).append(" = new ").append(startCls).append("().open();\n");
            } else {
                imports.add("com.accelerator.config.ConfigManager");
                body.append("        driver().get(ConfigManager.baseUrl() + \"").append(q(Urls.relative(start.url()))).append("\");\n");
                body.append("        ").append(startCls).append(' ').append(var).append(" = new ").append(startCls).append("().whenLoaded();\n");
            }
            String missing = null;
            for (NavGraph.Link l : e.getValue()) {
                CodeGenerator.Page from = code.get(stem(graph.page(l.from()).map(NavGraph.Node::file).orElse("")));
                CodeGenerator.Page to = code.get(stem(graph.page(l.to()).map(NavGraph.Node::file).orElse("")));
                if (to == null || !hasClass.test(CodeGenerator.className(to))) {
                    missing = l.to();
                    break;
                }
                Target t = target(files.byName().get(l.from()), files.common(), l);
                Map<String, String> row = values(t, files.byName().get(l.from()), files.common(), l);
                body.append(click(t, row, from, var, commonPage, pkg, hasClass, methods, imports));
                String toCls = CodeGenerator.className(to);
                var = variable(toCls);
                imports.add(pkg + "." + toCls);
                body.append("        ").append(toCls).append(' ').append(var).append(" = new ").append(toCls).append("().whenLoaded();\n");
            }
            if (missing != null) {
                noClass.add(missing);
                continue;
            }
            String method = unique("reach" + CodeGenerator.identifier(e.getKey(), true), names);
            tests.append("\n    @Test(groups = \"navigation\", description = \"Reach ").append(q(e.getKey())).append(" from ")
                    .append(q(start.name())).append("\")\n")
                    .append("    public void ").append(method).append("() {\n").append(body).append("    }\n");
        }
        if (tests.isEmpty()) {
            return null;
        }
        List<String> notReached = new ArrayList<>();
        for (NavGraph.Node n : graph.pages()) {
            if (files.byName().containsKey(n.name()) && !n.name().equals(start.name()) && !way.containsKey(n.name())
                    && !n.file().equals(files.signInFile()) && !notReached.contains(n.name())) {
                notReached.add(n.name());
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("package ").append(testPkg).append(";\n\n");
        for (String i : imports) {
            sb.append("import ").append(i).append(";\n");
        }
        sb.append("\n/**\n")
                .append(" * Navigation from ").append(start.name()).append(": the shortest way to each page, clicking what was clicked during\n")
                .append(" * the run that wrote ").append(graphFile.toString().replace('\\', '/')).append(" (a --watch follows your clicks).\n")
                .append(" * Made by 'accelerator flows --test' on ").append(LocalDate.now())
                .append(". Written once: review the ways and keep the tests that matter.\n");
        if (signIn) {
            sb.append(" * Each test signs in as the test user first (SignedInTest: auth.default.user).\n");
        }
        sb.append(" */\n");
        sb.append("public class ").append(cls).append(" extends ").append(signIn ? "SignedInTest" : "BaseTest").append(" {\n");
        sb.append(tests);
        if (!notReached.isEmpty()) {
            sb.append("\n    // Not reached by a click during the run (a typed address, the back button or a redirect): ")
                    .append(String.join(", ", notReached)).append('\n');
        }
        if (!noClass.isEmpty()) {
            sb.append("\n    // No page object for: ").append(String.join(", ", noClass))
                    .append(" (run codegen for its page file, then flows --test --force)\n");
        }
        sb.append("}\n");
        return sb.toString();
    }

    /** The line that clicks {@code t} on the page held in {@code var}. */
    private static String click(Target t, Map<String, String> row, CodeGenerator.Page from, String var, CodeGenerator.Page commonPage, String pkg,
                                java.util.function.Predicate<String> hasClass, Map<String, Set<String>> methods,
                                Set<String> imports) {
        String args = String.join(", ", row.values().stream().map(v -> "\"" + q(v) + "\"").toList());
        if (t.element() != null) {
            CodeGenerator.Page owner = t.common() ? commonPage : from;
            String method = "click" + CodeGenerator.identifier(CodeGenerator.kind(t.element())[0], true);
            if (owner != null && hasClass.test(CodeGenerator.className(owner)) && clickMethods(owner, pkg, methods).contains(row.isEmpty() ? method : method + "/" + row.size())) {
                if (t.common()) {
                    String commonCls = CodeGenerator.className(owner);
                    imports.add(pkg + "." + commonCls);
                    return "        new " + commonCls + "()." + method + "(" + args + ");   // in pages/common.yaml\n";
                }
                return "        " + var + "." + method + "(" + args + ");\n";
            }
            imports.add("com.accelerator.repository.ObjectRepository");
            imports.add("java.util.Map");
            String pageName = owner == null ? "Common" : owner.pageName();
            return "        ObjectRepository.element(\"" + q(pageName) + "\", \"" + q(t.element()) + "\", Map.of(" + String.join(", ", row.entrySet().stream()
                            .map(e -> "\"" + q(e.getKey()) + "\", \"" + q(e.getValue()) + "\"").toList()) + ")).click();"
                    + "   // its page object has no " + method + "()\n";
        }
        imports.add("com.accelerator.repository.ObjectRepository");
        imports.add("java.util.List");
        StringBuilder locs = new StringBuilder();
        List<String> inline = t.inline().stream().map(l -> {
            String filled = l;
            for (Map.Entry<String, String> v : row.entrySet()) {
                filled = filled.replace("${" + v.getKey() + "}", v.getValue());
            }
            return filled;
        }).toList();
        for (String l : inline) {
            locs.append(locs.isEmpty() ? "" : ", ").append('"').append(q(l)).append('"');
        }
        String where = from == null ? "its page file" : "pages/" + from.fileName() + ".yaml";
        return "        // not in " + where + ": add it (Capture during --watch), then use the page object's method\n"
                + "        ObjectRepository.toElement(\"" + q(inline.get(0)) + "\", List.of(" + locs + ")).click();\n";
    }

    /** The click methods codegen writes for a page: {@code clickSave}, or {@code clickEditRow/1} for one with a value. */
    private static Set<String> clickMethods(CodeGenerator.Page page, String pkg, Map<String, Set<String>> cache) {
        return cache.computeIfAbsent(page.fileName(), f -> {
            Set<String> found = new HashSet<>();
            try {
                String cls = CodeGenerator.className(page);
                Matcher m = CLICK_METHOD.matcher(CodeGenerator.javaClass(page, pkg, cls + "Base", cls));
                while (m.find()) {
                    // clickEditRow(String name) is kept as clickEditRow/1
                    found.add(m.group(2).isBlank() ? m.group(1) : m.group(1) + "/" + m.group(2).split(",").length);
                }
            } catch (RuntimeException e) {
                // an unusual page file: its elements are clicked through the repository instead
            }
            return found;
        });
    }

    /** Every page file of the folder as codegen reads it, by file name without .yaml. */
    static Map<String, CodeGenerator.Page> codePages(Path pagesDir) throws IOException {
        Map<String, CodeGenerator.Page> pages = new LinkedHashMap<>();
        if (!Files.isDirectory(pagesDir)) {
            return pages;
        }
        List<Path> all;
        try (Stream<Path> s = Files.list(pagesDir)) {
            all = s.filter(p -> p.toString().endsWith(".yaml")).sorted().toList();
        }
        for (Path f : all) {
            CodeGenerator.Page p = CodeGenerator.read(f);
            pages.put(p.fileName(), p);
        }
        return pages;
    }

    /** The package of the page objects codegen wrote: the one holding a {@code <Page>Base.java} of these pages. */
    private static java.util.Optional<String> pagePackage(Path javaOut, java.util.Collection<CodeGenerator.Page> pages)
            throws IOException {
        if (!Files.isDirectory(javaOut)) {
            return java.util.Optional.empty();
        }
        Set<String> bases = new HashSet<>();
        pages.forEach(p -> bases.add(CodeGenerator.className(p) + "Base.java"));
        try (Stream<Path> s = Files.walk(javaOut)) {
            return s.filter(p -> bases.contains(p.getFileName().toString())).findFirst()
                    .map(p -> javaOut.relativize(p.getParent()).toString().replace('\\', '/').replace('/', '.'));
        }
    }

    private static String stem(String file) {
        return file.replaceAll("\\.ya?ml$", "");
    }

    private static String variable(String cls) {
        String base = cls.endsWith("Page") && cls.length() > 4 ? cls.substring(0, cls.length() - 4) : cls;
        return CodeGenerator.identifier(base, false);
    }

    private static String unique(String name, Set<String> taken) {
        String n = name;
        for (int i = 2; !taken.add(n); i++) {
            n = name + i;
        }
        return n;
    }

    private static void write(Path target, String text) throws IOException {
        if (target.toAbsolutePath().getParent() != null) {
            Files.createDirectories(target.toAbsolutePath().getParent());
        }
        Files.writeString(target, text, StandardCharsets.UTF_8);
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
