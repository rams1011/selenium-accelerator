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
              --explore            Also click what isn't a link (buttons, menu items, tabs, router links) on
                                   every page: a click that changes the address finds a new page; one that
                                   opens a dialog, tab or section adds its new elements to the page's file.
                                   The page is reloaded after each click. Never clicked: anything whose text,
                                   id or class says delete, remove, submit, save, send, pay, confirm, approve,
                                   reject, sign out, reset, archive, upload, download ... and form submit
                                   buttons. Use against a test environment. Combine with --crawl.
              --explore-clicks <n> Most clicks per page (default 25).
              --explore-skip <re>  More words never to click, as a regular expression, e.g. "publish|book".
              --urls <file>        Scan the pages listed in a file, one url or path per line (# for comments):
                                   e.g. the output of OWASP ZAP's AJAX Spider, Katana or Crawlee, which find
                                   pages that have no links to them. --url is optional (where to sign in first;
                                   it is scanned too); otherwise the first listed page is opened first.
              --save-urls <file>   Also write the list of pages scanned to this file (e.g.
                                   src/test/resources/pages/urls.txt), to commit and rescan later with
                                   --urls <file> --merge. Every multi-page run writes target/crawl-report.md
                                   (each page: how it was found, what happened; leftovers; urls left out; what
                                   --explore didn't click) and target/crawl-urls.txt.
              --sitemap [url]      Scan the pages in the site's sitemap (default <base.url>/sitemap.xml; sitemap
                                   indexes and .xml.gz are read too).
                                   A list is scanned in full unless --max-pages; add --crawl to also follow
                                   links from the listed pages. Urls on other sites, sign-out and download urls,
                                   and second urls for the same page (another id) are left out.

            You navigate, the generator writes:
              --watch              Open a visible browser at --url and write a page file for every page you open
                                   (sign in, use menus, fill in forms as a user would). A page is scanned when it
                                   has finished loading, the first time you open it; pages that differ only by an
                                   id count once; existing files are merged (your edits kept) unless --force.
                                   A form, dialog or tab that opens on the same page (e.g. "Add expense") is
                                   added by itself once its new fields have settled; --no-auto-capture turns that
                                   off. Anything else (a message, a panel without fields): click Capture (bottom
                                   right of the page), press Alt+Shift+C, or type c and Enter here: what is on
                                   screen is merged into the page's file (only the open dialog, if there is one). Finish with q and Enter, or
                                   close the browser; target/crawl-report.md and crawl-urls.txt are written as for
                                   --crawl. --name names the first page; --scope, --include, --select, --click,
                                   --max-pages, --save-urls and --out work as usual. Other sites (e.g. the sign-in
                                   provider) and sign-out or download pages are not scanned.

            Code from page files (no browser):
              --code <file|dir>    Write a Java page object (and with --feature a feature skeleton) for a page
                                   file, or every page file in a folder: <Page>Base.java with the elements and
                                   methods (enter/select/set/click, values, isLoaded, open(id) for record urls),
                                   rewritten on every run, and <Page>.java for your own methods, written once.
                                   --package <name>   package of the page objects (default "pages")
                                   --java-out <dir>   default src/test/java
                                   --feature          also write src/test/resources/features/<page>.feature
                                   --single-file      one class per page instead (kept unless --force)
                                   --test             also a TestNG class per page (<Page>Test, written once):
                                                      opens the page and checks it loaded
                                   --test-package <n> its package (default: the page package, .pages -> .tests)
                                   Links return the page they open (from the fingerprints' href), pages/common.yaml
                                   becomes CommonPage (common() on every page), ${...} elements get their action,
                                   date inputs take a LocalDate, file inputs upload a Path, tables give a WebTable.
                                   --force            overwrite your own classes and features too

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

            Record numbers, e-mail addresses and known values in a list become ${record}, ${email} or ${name};
            amounts, dates and ages are kept out of names and locators. Known values (people, customers ...):
            -Dgenerator.data.values="Priya Nair; Ravi Kumar" or src/test/resources/generator/data-values.txt.
            --watch and --crawl also learn them by comparing two records of the same page.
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
        } catch (org.openqa.selenium.WebDriverException e) {
            // Selenium's message repeats the whole script and the browser's capabilities: one line says what failed
            System.err.println("ERROR: " + brief(e));
            if (Boolean.getBoolean("generator.debug")) {
                e.printStackTrace();
            } else {
                System.err.println("(-Dgenerator.debug=true shows the full error)");
            }
            exit = 1;
        } catch (Exception e) {
            System.err.println("ERROR: " + e);
            e.printStackTrace();
            exit = 1;
        }
        System.exit(exit);
    }

    /**
     * The first line of what went wrong, e.g. "invalid element state: Failed to execute 'matches' on 'Element' ...",
     * without the script, build info and capabilities Selenium adds to its messages.
     */
    static String brief(Throwable e) {
        String m = e instanceof org.openqa.selenium.WebDriverException w && w.getRawMessage() != null
                ? w.getRawMessage() : e.getMessage();
        String first = m == null ? "" : m.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
        return first.isEmpty() ? e.getClass().getSimpleName() : first;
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
            System.setProperty("headless", String.valueOf(!(o.interactive || o.watch)));
        }

        // Pages from a url list (any crawler's output) or the sitemap, before the browser starts
        // url -> where it came from, for the crawl report
        Map<String, String> sources = new LinkedHashMap<>();
        if (o.urlsFile != null) {
            List<String> fromFile = UrlSources.fromFile(o.urlsFile, ConfigManager.baseUrl());
            fromFile.forEach(u -> sources.putIfAbsent(u, "list " + o.urlsFile.getFileName()));
            System.out.printf("%d url(s) in %s%n", fromFile.size(), o.urlsFile);
        }
        if (o.sitemap != null) {
            String sitemap = absolute(o.sitemap.isEmpty() ? "/sitemap.xml" : o.sitemap);
            List<String> fromSitemap = UrlSources.fromSitemap(sitemap);
            System.out.printf("%d url(s) in %s%n", fromSitemap.size(), sitemap);
            fromSitemap.forEach(u -> sources.putIfAbsent(u, "sitemap"));
        }
        List<String> listed = new ArrayList<>(sources.keySet());
        boolean multiPage = o.crawl || o.explore || o.urlsFile != null || o.sitemap != null;
        if ((o.urlsFile != null || o.sitemap != null) && listed.isEmpty() && o.url == null) {
            throw new IllegalArgumentException("No urls to scan in " + (o.urlsFile != null ? o.urlsFile : "the sitemap"));
        }
        if (multiPage && !o.maxPagesSet && !o.crawl && !o.explore) {
            o.maxPages = Integer.MAX_VALUE;   // a list is scanned in full unless --max-pages says otherwise
        }

        Path file = o.name == null ? null : o.outDir.resolve(ObjectRepository.fileName(o.name) + ".yaml");
        if (file != null && !multiPage && !o.watch && Files.exists(file) && !placeholder(file) && !o.merge && !o.force && !o.print) {
            throw new IllegalArgumentException(file + " already exists. Use --merge to add new elements or --force to overwrite.");
        }

        try {
            DriverManager.start();
            WebDriver driver = DriverManager.getDriver();
            // With a list and no --url, the first listed page is where sign-in actions run
            String target = absolute(o.url != null ? o.url : listed.get(0));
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

            if (o.watch) {
                return Watcher.run(driver, o);   // you navigate; every page you open gets a page file
            }
            if (multiPage) {
                // --url (or the first listed page, already open) is scanned first, then the list
                Crawler.crawl(driver, o, sources, true);
                return 0;
            }
            writePage(driver, o, o.name, file);
            return 0;
        } finally {
            DriverManager.quit();
        }
    }

    /** Marks a sample page file (the project template's home.yaml) that the first scan of its page replaces. */
    static final String PLACEHOLDER = "# placeholder:";

    /** A sample file the first scan replaces instead of merging into: it has a {@value #PLACEHOLDER} line. */
    static boolean placeholder(Path file) {
        try {
            return Files.isRegularFile(file)
                    && Files.readAllLines(file, StandardCharsets.UTF_8).stream().anyMatch(l -> l.startsWith(PLACEHOLDER));
        } catch (IOException e) {
            return false;
        }
    }

    /** Scans the current page and writes (or merges, or prints) its page file. Returns the elements written. */
    static List<Element> writePage(WebDriver driver, Options o, String pageName, Path file) throws IOException {
        ScanResult scan = scan(driver, o);
        List<Element> elements = verify(driver, scan.elements);
        String pageUrl = relative(driver.getCurrentUrl());

        String yaml;
        if (o.merge && Files.exists(file) && !placeholder(file)) {
            yaml = merge(file, elements);
            if (yaml == null) {
                if (!o.quiet) {
                    System.out.println("Nothing new: every scanned element is already in " + file);
                }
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
            fingerprints(driver, ObjectRepository.fileName(pageName), elements, o.quiet);
        }
        if (!o.quiet) {
            summary(file, elements, o, pageName);
        }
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
        /** ${...} in the locators -> the value seen on this page (one row of a list, e.g. record = TR-2026-00123). */
        final Map<String, String> params;

        Element(String name, String kind, List<String> locators, String quality) {
            this(name, kind, locators, quality, Map.of());
        }

        Element(String name, String kind, List<String> locators, String quality, Map<String, String> params) {
            this.name = name;
            this.kind = kind;
            this.locators = locators;
            this.quality = quality;
            this.params = params;
        }

        /** The locator with this page's values in place of ${...}, to find the element now. */
        String resolved(String locator) {
            String out = locator;
            for (Map.Entry<String, String> p : params.entrySet()) {
                out = out.replace("${" + p.getKey() + "}", p.getValue());
            }
            return out;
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
        options.put("dataValues", new ArrayList<>(DataValues.all()));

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
            Map<String, String> params = new LinkedHashMap<>();
            if (e.get("params") instanceof Map<?, ?> p) {
                p.forEach((k, v) -> params.put(String.valueOf(k), String.valueOf(v)));
            }
            elements.add(new Element((String) e.get("name"), (String) e.get("kind"),
                    new ArrayList<>((List<String>) e.get("locators")), (String) e.get("quality"), params));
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
                int count = driver.findElements(LocatorParser.parse(e.resolved(loc))).size();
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
    private static void fingerprints(WebDriver driver, String pageFile, List<Element> elements, boolean quiet) {
        int saved = 0;
        for (Element e : elements) {
            if (!e.params.isEmpty()) {
                continue;   // one element per row: no single element to remember
            }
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
        if (quiet) {
            return;
        }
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
            if (!e.params.isEmpty()) {
                review += "   # " + String.join(", ", e.params.entrySet().stream()
                        .map(p -> "${" + p.getKey() + "}: e.g. " + p.getValue()).toList());
            }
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
    /**
     * An element is already in the file if its best locator is there, or if a fallback is there under the same name.
     * A fallback alone isn't enough: generic ones (button[type='submit'], input[type='checkbox']) are shared by
     * different elements, e.g. an "Add expense" and a "Save expense" button in the same form.
     */
    static boolean known(Element e, Set<String> knownLocators, Set<String> knownNames) {
        if (e.locators.isEmpty()) {
            return false;
        }
        if (knownLocators.contains(e.locators.get(0).trim())) {
            return true;
        }
        return knownNames.contains(e.name.toLowerCase())
                && e.locators.stream().anyMatch(l -> knownLocators.contains(l.trim()));
    }

    static String merge(Path file, List<Element> scanned) throws IOException {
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
            if (!known(e, knownLocators, knownNames)) {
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

    static String absolute(String url) {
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
        /** --watch: a page file for every page you open in a visible browser (see {@link Watcher}). */
        boolean watch;
        /** --no-auto-capture: with --watch, only Capture adds forms and dialogs opened on the same page. */
        boolean noAutoCapture;
        /** --explore: click navigation that isn't a link, and merge tabs and dialogs into the page files. */
        boolean explore;
        int exploreClicks = 25;
        /** --explore-skip: more words (a regular expression) whose elements are never clicked. */
        String exploreSkip;
        /** No element table or messages from writePage (explore's merges). */
        boolean quiet;
        int maxPages = 10;
        boolean maxPagesSet;
        /** --urls: a file of urls to scan. */
        Path urlsFile;
        /** --save-urls: also write the pages scanned to this file (input for --urls next time). */
        Path saveUrls;
        /** --sitemap: the sitemap url or path; "" = /sitemap.xml; null = not used. */
        String sitemap;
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
                    case "--watch" -> o.watch = true;
                    case "--no-auto-capture" -> o.noAutoCapture = true;
                    case "--max-pages" -> {
                        o.maxPages = Integer.parseInt(value(args, ++i, a));
                        o.maxPagesSet = true;
                    }
                    case "--explore" -> o.explore = true;
                    case "--explore-clicks" -> o.exploreClicks = Integer.parseInt(value(args, ++i, a));
                    case "--explore-skip" -> o.exploreSkip = value(args, ++i, a);
                    case "--urls" -> o.urlsFile = Path.of(value(args, ++i, a));
                    case "--save-urls" -> o.saveUrls = Path.of(value(args, ++i, a));
                    case "--sitemap" -> o.sitemap = i + 1 < args.length && !args[i + 1].startsWith("-") ? args[++i] : "";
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
                boolean list = o.urlsFile != null || o.sitemap != null;
                if (o.url == null && !list) {
                    throw new IllegalArgumentException("--url is required (or --urls <file> / --sitemap)");
                }
                if (o.urlsFile != null && !java.nio.file.Files.isRegularFile(o.urlsFile)) {
                    throw new IllegalArgumentException("--urls: no file " + o.urlsFile.toAbsolutePath());
                }
                if (o.watch && (o.crawl || o.explore || list || o.interactive)) {
                    throw new IllegalArgumentException("--watch is used on its own: you do the navigating"
                            + " (not with --crawl, --explore, --urls, --sitemap or --interactive)");
                }
                if (o.name == null && !o.crawl && !o.explore && !o.watch && !list) {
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
