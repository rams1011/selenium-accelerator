package com.accelerator.generator;

import com.accelerator.bdd.repository.LocatorParser;
import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.Waits;
import com.accelerator.driver.DriverManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scans a page in a real browser and writes an object-repository YAML file
 * (src/test/resources/pages/&lt;page&gt;.yaml) with readable element names and ranked,
 * verified locators (primary + fallbacks).
 *
 * <pre>
 *   .\generate-page.ps1 --url /login --name Login
 *   .\generate-page.ps1 --url /checkout --name Checkout --interactive      (log in / navigate by hand first)
 *   .\generate-page.ps1 --url /login --name Login --merge                  (add new elements, keep your edits)
 * </pre>
 * Run with --help for every option.
 */
public final class PageGenerator {

    private static final String HELP = """
            Page YAML generator - scans a page and writes src/test/resources/pages/<name>.yaml

            Required:
              --url <url>          Page to scan. Relative paths are appended to base.url.
              --name <page name>   Name used in steps, e.g. "Secure Area" -> secure-area.yaml

            Options:
              --interactive        Open a visible browser and wait for Enter before scanning,
                                   so you can log in or click through to the state you want.
              --scope <css>        Only scan inside this container, e.g. "#main" or "form#checkout".
              --include <list>     Comma list of: fields,buttons,links,tables,headings,messages
                                   (default: all). "messages" = flash/toast/error/result areas,
                                   captured even while still hidden or empty.
              --wait-for <css>     Wait until this element is visible before scanning (SPAs).
              --click <locator>    Click this before scanning; repeat for several clicks in order.
                                   Reaches wizard steps, tabs and dialogs, e.g. --click "text=Next".
                                   Combine with --merge to collect every step into one page file.
              --select <locator> <text>
                                   Pick the option containing <text> in a dropdown before scanning,
                                   e.g. a user switcher: --select id=dev-user "Priya Nair".
                                   --click and --select run in the order given.
              --max <n>            Maximum number of elements (default 150).
              --out <dir>          Output folder (default src/test/resources/pages).
              --merge              File exists: keep it as is and append only elements not yet in it.
              --force              File exists: overwrite it.
              --print              Print the YAML to the console instead of writing a file.
              -Dkey=value          Any config override, e.g. -Denv=qa -Dbrowser=edge -Dheadless=false

            Several pages in one run:
              --crawl              After the first page, follow its links on the same site and write a page
                                   file for each page, named from its path ("/trips/new" -> "Trips New").
                                   --name names the first page. Sign in first with --select or --interactive:
                                   the session is kept for every page. --scope still limits what is scanned on
                                   each page. Sign-out, delete and download links are not followed; pages that
                                   differ only by an id are visited once; existing files are skipped unless
                                   --merge or --force.
              --max-pages <n>      Stop after n pages (default 10).
              --follow <css>       Only follow links inside this container, e.g. "nav" or "#side-menu"
                                   (default: links anywhere on the page).

            Code from page files (no browser):
              --code <file|dir>    Write a Java page object (and with --feature a feature skeleton) for a page
                                   file, or every page file in a folder. Options:
                                   --package <name>   package of the page objects (default "pages")
                                   --java-out <dir>   default src/test/java
                                   --feature          also write src/test/resources/features/<page>.feature
                                   --force            overwrite existing files

            Check page files (no browser):
              --validate [dir]     YAML errors, duplicate names, misspelled locator prefixes (ccs=), invalid
                                   XPath, unclosed ${...}, two names for one locator. Exit code 1 on errors.

            Update page files from a test run's healing report (no browser):
              --heal [report]      Apply target/healing-report.json (or the given file): for every element that
                                   healed, the locator that worked becomes the primary and locators that
                                   stopped matching are removed. Add --print to preview, --out <dir> for
                                   another pages folder. Review the diff before committing.

            The generator also records each element's fingerprint in src/test/resources/fingerprints
            (healing.store), so tests can find elements whose locators break. Commit them with the page files.
            """;

    private PageGenerator() {
    }

    public static void main(String[] args) {
        int exit;
        try {
            exit = run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("ERROR: " + e.getMessage());
            System.err.println("Run with --help for usage.");
            exit = 2;
        } catch (Exception e) {
            System.err.println("ERROR: " + e);
            e.printStackTrace();
            exit = 1;
        }
        System.exit(exit);
    }

    static int run(String[] args) throws IOException {
        if (Arrays.asList(args).contains("--heal")) {
            return HealApplier.run(args);   // no browser: applies target/healing-report.json to the page files
        }
        if (Arrays.asList(args).contains("--validate")) {
            return validate(args);          // no browser: checks the page files
        }
        if (Arrays.asList(args).contains("--record")) {
            return Recorder.run(args);      // a visible browser: records what you do as a feature
        }
        if (Arrays.asList(args).contains("--code")) {
            return CodeGenerator.run(args); // no browser: page objects and features from page files
        }
        Options o = Options.parse(args);
        if (o.help) {
            System.out.println(HELP);
            return 0;
        }
        // Selenium's CDP version warnings are noise for a one-off scan.
        java.util.logging.Logger.getLogger("org.openqa.selenium").setLevel(java.util.logging.Level.SEVERE);
        // SmartElement reports actions as Allure steps; outside a test there is no test case to attach them to.
        if (org.slf4j.LoggerFactory.getLogger("io.qameta.allure") instanceof ch.qos.logback.classic.Logger allure) {
            allure.setLevel(ch.qos.logback.classic.Level.OFF);
        }
        // Must happen before ConfigManager is first touched.
        o.systemProperties.forEach(System::setProperty);
        if (System.getProperty("headless") == null) {
            System.setProperty("headless", String.valueOf(!o.interactive));
        }

        Path file = o.name == null ? null : o.outDir.resolve(ObjectRepository.fileName(o.name) + ".yaml");
        if (file != null && !o.crawl && Files.exists(file) && !o.merge && !o.force && !o.print) {
            throw new IllegalArgumentException(file + " already exists. Use --merge to add new elements or --force to overwrite.");
        }

        try {
            DriverManager.start();
            WebDriver driver = DriverManager.getDriver();
            String target = absolute(o.url);
            System.out.println("Opening " + target);
            driver.get(target);
            Waits.pageReady();

            if (o.interactive) {
                System.out.println();
                System.out.println(">>> Bring the page into the state you want to capture (log in, open menus, ...).");
                System.out.println(">>> Then press Enter here to scan.");
                new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
                Waits.pageReady();
            }
            if (o.waitFor != null) {
                Waits.visible(By.cssSelector(o.waitFor));
            }
            waitUntilStable(driver);
            for (String[] action : o.actions) {
                if (action[0].equals("click")) {
                    System.out.println("Clicking " + action[1]);
                    Waits.clickable(LocatorParser.parse(action[1])).click();
                } else {
                    System.out.println("Selecting '" + action[2] + "' in " + action[1]);
                    // Options often arrive from an API after the select itself is shown: wait for a match.
                    try {
                        com.accelerator.core.SmartElement.of(action[1], LocatorParser.parse(action[1]))
                                .selectContaining(action[2]);
                    } catch (AssertionError e) {
                        throw new IllegalArgumentException("No option containing '" + action[2] + "' in " + action[1]);
                    }
                }
                Waits.pageReady();
                waitUntilStable(driver);
            }

            if (o.crawl) {
                Crawler.crawl(driver, o);
                return 0;
            }
            writePage(driver, o, o.name, file);
            return 0;
        } finally {
            DriverManager.quit();
        }
    }

    /** Scans the current page and writes (or merges, or prints) its page file. Returns the elements written. */
    static List<Element> writePage(WebDriver driver, Options o, String pageName, Path file) throws IOException {
        ScanResult scan = scan(driver, o);
        List<Element> elements = verify(driver, scan.elements);
        String pageUrl = relative(driver.getCurrentUrl());

        String yaml;
        if (o.merge && Files.exists(file)) {
            yaml = merge(file, elements);
            if (yaml == null) {
                System.out.println("Nothing new: every scanned element is already in " + file);
                return List.of();
            }
        } else {
            yaml = render(pageUrl, driver.getCurrentUrl(), elements, schemaReference(o.outDir));
        }

        if (o.print) {
            System.out.println(yaml);
        } else {
            Files.createDirectories(file.getParent());
            Files.writeString(file, yaml, StandardCharsets.UTF_8);
            fingerprints(driver, ObjectRepository.fileName(pageName), elements);
        }
        summary(file, elements, o, pageName);
        return elements;
    }

    /**
     * Single-page apps keep rendering after document.readyState is "complete" (data arrives from an API).
     * Waits until the number of elements and the visible text stop changing for about a second (max 15 s).
     */
    static void waitUntilStable(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        String probe = "return document.getElementsByTagName('*').length + ':' + document.body.innerText.length";
        long deadline = System.currentTimeMillis() + 15_000;
        String last = "";
        int same = 0;
        while (System.currentTimeMillis() < deadline && same < 4) {
            String now = String.valueOf(js.executeScript(probe));
            same = now.equals(last) ? same + 1 : 0;
            last = now;
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    // ---------------------------------------------------------------- scanning

    private record ScanResult(String title, List<Element> elements) {
    }

    static final class Element {
        String name;
        final String kind;
        final List<String> locators;
        final String quality;

        Element(String name, String kind, List<String> locators, String quality) {
            this.name = name;
            this.kind = kind;
            this.locators = locators;
            this.quality = quality;
        }
    }

    @SuppressWarnings("unchecked")
    private static ScanResult scan(WebDriver driver, Options o) throws IOException {
        String script;
        try (InputStream in = PageGenerator.class.getClassLoader().getResourceAsStream("generator/scan.js")) {
            if (in == null) {
                throw new IllegalStateException("generator/scan.js missing from classpath");
            }
            script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("scope", o.scope);
        options.put("include", o.include);
        options.put("max", o.max);

        Object raw = ((JavascriptExecutor) driver).executeScript(script, options);
        if (!(raw instanceof Map)) {
            throw new IllegalStateException("Scanner returned no data");
        }
        Map<String, Object> result = (Map<String, Object>) raw;
        if (result.get("error") != null) {
            throw new IllegalArgumentException(String.valueOf(result.get("error")));
        }
        List<Element> elements = new ArrayList<>();
        for (Map<String, Object> e : (List<Map<String, Object>>) result.get("elements")) {
            elements.add(new Element((String) e.get("name"), (String) e.get("kind"),
                    new ArrayList<>((List<String>) e.get("locators")), (String) e.get("quality")));
        }
        return new ScanResult((String) result.get("title"), elements);
    }

    /**
     * Second opinion from the Java side: every locator must resolve to exactly one element through
     * the same LocatorParser the steps use. Locators that do not are dropped; names are made unique.
     */
    private static List<Element> verify(WebDriver driver, List<Element> scanned) {
        List<Element> kept = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (Element e : scanned) {
            e.locators.removeIf(loc -> {
                int count = driver.findElements(LocatorParser.parse(loc)).size();
                if (count != 1) {
                    System.out.printf("  dropped locator for '%s' (%d matches): %s%n", e.name, count, loc);
                    return true;
                }
                return false;
            });
            if (e.locators.isEmpty()) {
                System.out.printf("  skipped '%s': no unique locator%n", e.name);
                continue;
            }
            e.name = uniqueName(e.name, names);
            kept.add(e);
        }
        return kept;
    }

    private static String uniqueName(String name, Set<String> taken) {
        String candidate = name;
        int i = 2;
        while (!taken.add(candidate.toLowerCase())) {
            candidate = name + " " + i++;
        }
        return candidate;
    }

    /** --validate [dir]: checks every page file; exit code 1 if any has an error. */
    static int validate(String[] args) throws IOException {
        Path dir = Path.of("src", "test", "resources", "pages");
        for (int i = 0; i < args.length; i++) {
            if ((args[i].equals("--validate") || args[i].equals("--out")) && i + 1 < args.length && !args[i + 1].startsWith("--")) {
                dir = Path.of(args[++i]);
            }
        }
        var problems = com.accelerator.bdd.repository.PageFileValidator.validate(dir);
        problems.forEach(p -> System.out.println("  " + p));
        long errors = problems.stream()
                .filter(p -> p.severity() == com.accelerator.bdd.repository.PageFileValidator.Severity.ERROR).count();
        System.out.printf("%n%d error(s), %d warning(s) in %s%n", errors, problems.size() - errors, dir.toAbsolutePath());
        return errors > 0 ? 1 : 0;
    }

    /**
     * Path from the pages folder to the page file schema, copying the schema to schemas/page.schema.json in the
     * project the first time. Null if it can't be written (the line is then left out).
     */
    static String schemaReference(Path pagesDir) {
        Path schema = Path.of("schemas", "page.schema.json");
        try {
            if (!Files.exists(schema)) {
                try (InputStream in = PageGenerator.class.getClassLoader().getResourceAsStream("schemas/page.schema.json")) {
                    if (in == null) {
                        return null;
                    }
                    Files.createDirectories(schema.getParent());
                    Files.write(schema, in.readAllBytes());
                }
            }
            try {
                return pagesDir.toAbsolutePath().normalize().relativize(schema.toAbsolutePath().normalize())
                        .toString().replace('\\', '/');
            } catch (IllegalArgumentException otherDrive) {
                return schema.toAbsolutePath().normalize().toUri().toString();
            }
        } catch (IOException e) {
            return null;
        }
    }

    /** Records the fingerprint of every element written, so tests can heal them later. */
    private static void fingerprints(WebDriver driver, String pageFile, List<Element> elements) {
        int saved = 0;
        for (Element e : elements) {
            List<org.openqa.selenium.WebElement> found = driver.findElements(LocatorParser.parse(e.locators.get(0)));
            if (found.size() == 1) {
                Map<String, Object> fp = com.accelerator.healing.Healer.capture(driver, found.get(0));
                if (fp != null) {
                    com.accelerator.healing.Fingerprints.put(pageFile, e.name, fp);
                    saved++;
                }
            }
        }
        com.accelerator.healing.Fingerprints.save();
        System.out.printf("Fingerprints of %d element(s) saved to %s%n", saved,
                Path.of(ConfigManager.get("healing.store", "src/test/resources/fingerprints"), pageFile + ".json"));
    }

    // ---------------------------------------------------------------- YAML output

    static String render(String pageUrl, String fullUrl, List<Element> elements, String schema) {
        StringBuilder sb = new StringBuilder();
        if (schema != null) {
            // Autocomplete and checks in VS Code (YAML extension) and IntelliJ
            sb.append("# yaml-language-server: $schema=").append(schema).append('\n');
        }
        sb.append("# Generated by PageGenerator on ").append(now()).append(" from ").append(fullUrl).append('\n');
        sb.append("# Review the names: steps refer to elements by these names, so rename freely.\n");
        sb.append("# Elements marked REVIEW only have a position-based locator; ask for a test id if you can.\n");
        sb.append("url: ").append(scalar(pageUrl)).append('\n');
        sb.append("elements:\n");
        appendElements(sb, elements);
        return sb.toString();
    }

    static void appendElements(StringBuilder sb, List<Element> elements) {
        for (Element e : elements) {
            String review = "weak".equals(e.quality) ? "   # REVIEW: position-based" : "";
            if (e.locators.size() == 1) {
                sb.append("  ").append(scalar(e.name)).append(": ").append(scalar(e.locators.get(0))).append(review).append('\n');
            } else {
                sb.append("  ").append(scalar(e.name)).append(':').append(review).append('\n');
                for (String loc : e.locators) {
                    sb.append("    - ").append(scalar(loc)).append('\n');
                }
            }
        }
    }

    /** Appends only elements whose locators are not already in the file. Returns null if nothing is new. */
    @SuppressWarnings("unchecked")
    private static String merge(Path file, List<Element> scanned) throws IOException {
        String existing = Files.readString(file, StandardCharsets.UTF_8);
        Map<String, Object> root = new ObjectMapper(new YAMLFactory()).readValue(existing, Map.class);
        Map<String, Object> current = root == null ? Map.of()
                : (Map<String, Object>) root.getOrDefault("elements", Map.of());

        Set<String> knownLocators = new HashSet<>();
        Set<String> knownNames = new HashSet<>();
        for (Map.Entry<String, Object> e : current.entrySet()) {
            knownNames.add(e.getKey().toLowerCase());
            if (e.getValue() instanceof List<?> list) {
                list.forEach(l -> knownLocators.add(String.valueOf(l).trim()));
            } else {
                knownLocators.add(String.valueOf(e.getValue()).trim());
            }
        }

        List<Element> added = new ArrayList<>();
        for (Element e : scanned) {
            if (e.locators.stream().noneMatch(knownLocators::contains)) {
                e.name = uniqueName(e.name, knownNames);
                added.add(e);
            }
        }
        if (added.isEmpty()) {
            return null;
        }
        String lastTopLevelKey = existing.lines()
                .filter(l -> !l.isBlank() && !l.startsWith("#") && !Character.isWhitespace(l.charAt(0)))
                .reduce((a, b) -> b).orElse("");
        if (!lastTopLevelKey.startsWith("elements:") || lastTopLevelKey.contains("{")) {
            throw new IllegalArgumentException("--merge needs 'elements:' to be the last section of " + file
                    + " (block style). Move it to the end or use --force.");
        }
        StringBuilder sb = new StringBuilder(existing);
        if (!existing.endsWith("\n")) {
            sb.append('\n');
        }
        sb.append("  # Added by PageGenerator on ").append(now()).append('\n');
        appendElements(sb, added);
        scanned.clear();
        scanned.addAll(added);
        return sb.toString();
    }

    /** Quotes a YAML scalar only when needed, to keep the file readable. */
    static String scalar(String s) {
        boolean plain = !s.isEmpty()
                && s.equals(s.strip())
                && "-?:,[]{}#&*!|>'\"%@`".indexOf(s.charAt(0)) < 0
                && !s.contains(": ") && !s.contains(" #") && !s.endsWith(":")
                && !s.matches("(?i)true|false|yes|no|on|off|null|~|[-+]?[0-9.]+");
        if (plain) {
            return s;
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    // ---------------------------------------------------------------- console summary

    private static void summary(Path file, List<Element> elements, Options o, String pageName) {
        int nameWidth = Math.max(7, elements.stream().mapToInt(e -> e.name.length()).max().orElse(7));
        System.out.println();
        System.out.printf("%-" + nameWidth + "s  %-10s  %-7s  %s%n", "Element", "Kind", "Quality", "Primary locator (+fallbacks)");
        System.out.println("-".repeat(nameWidth + 60));
        for (Element e : elements) {
            String extra = e.locators.size() > 1 ? "  (+" + (e.locators.size() - 1) + ")" : "";
            System.out.printf("%-" + nameWidth + "s  %-10s  %-7s  %s%s%n", e.name, e.kind, e.quality, e.locators.get(0), extra);
        }
        long weak = elements.stream().filter(e -> "weak".equals(e.quality)).count();
        System.out.println();
        System.out.printf("%d element(s)%s, %d with fallback locators, %d position-based (REVIEW).%n",
                elements.size(), o.merge ? " added" : "", elements.stream().filter(e -> e.locators.size() > 1).count(), weak);
        if (!o.print) {
            System.out.println("Written: " + file.toAbsolutePath());
            System.out.println("Use it in a feature with:  Given I am on the \"" + pageName + "\" page");
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String absolute(String url) {
        return url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file:")
                ? url : ConfigManager.baseUrl() + url;
    }

    private static String relative(String url) {
        String base = ConfigManager.baseUrl();
        if (base != null && url.startsWith(base)) {
            String rest = url.substring(base.length());
            return rest.isEmpty() ? "/" : rest;
        }
        return url;
    }

    private static String now() {
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
    }

    static final class Options {
        String url;
        String name;
        boolean interactive;
        boolean merge;
        boolean force;
        boolean print;
        boolean help;
        boolean crawl;
        int maxPages = 10;
        /** --crawl: where links are collected (css); null = the whole page. */
        String follow;
        String scope;
        String waitFor;
        List<String> include = List.of("fields", "buttons", "links", "tables", "headings", "messages");
        int max = 150;
        Path outDir = Path.of("src", "test", "resources", "pages");
        final Map<String, String> systemProperties = new LinkedHashMap<>();
        /** {"click", locator} or {"select", locator, option text}; run in order before the scan. */
        final List<String[]> actions = new ArrayList<>();

        static Options parse(String[] args) {
            Options o = new Options();
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                if (a.startsWith("-D") && a.contains("=")) {
                    int eq = a.indexOf('=');
                    o.systemProperties.put(a.substring(2, eq), a.substring(eq + 1));
                    continue;
                }
                switch (a) {
                    case "--help", "-h" -> o.help = true;
                    case "--interactive" -> o.interactive = true;
                    case "--merge" -> o.merge = true;
                    case "--force" -> o.force = true;
                    case "--print" -> o.print = true;
                    case "--crawl" -> o.crawl = true;
                    case "--max-pages" -> o.maxPages = Integer.parseInt(value(args, ++i, a));
                    case "--follow" -> o.follow = value(args, ++i, a);
                    case "--url" -> o.url = value(args, ++i, a);
                    case "--name" -> o.name = value(args, ++i, a);
                    case "--scope" -> o.scope = value(args, ++i, a);
                    case "--wait-for" -> o.waitFor = value(args, ++i, a);
                    case "--click" -> o.actions.add(new String[]{"click", value(args, ++i, a)});
                    case "--select" -> {
                        String locator = value(args, ++i, a);
                        o.actions.add(new String[]{"select", locator, value(args, ++i, a)});
                    }
                    case "--out" -> o.outDir = Path.of(value(args, ++i, a));
                    case "--max" -> o.max = Integer.parseInt(value(args, ++i, a));
                    case "--include" -> o.include = Arrays.stream(value(args, ++i, a).split(","))
                            .map(String::trim).filter(s -> !s.isEmpty()).toList();
                    default -> throw new IllegalArgumentException("Unknown option: " + a);
                }
            }
            if (!o.help) {
                if (o.url == null) {
                    throw new IllegalArgumentException("--url is required");
                }
                if (o.name == null && !o.crawl) {
                    throw new IllegalArgumentException("--name is required (the page name used in steps)");
                }
                if (o.merge && o.force) {
                    throw new IllegalArgumentException("Use either --merge or --force, not both");
                }
            }
            return o;
        }

        private static String value(String[] args, int i, String option) {
            if (i >= args.length || args[i].startsWith("--")) {
                throw new IllegalArgumentException(option + " needs a value");
            }
            return args[i];
        }
    }
}
