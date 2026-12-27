package com.accelerator.generator;

import com.accelerator.repository.ObjectRepository;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.Waits;
import com.accelerator.driver.DriverManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chromium.HasCdp;
import org.openqa.selenium.remote.Augmenter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Records what you do in a browser as a feature file, and adds the elements you used to the page files.
 * <pre>
 *   .\generate-page.ps1 --record --url /login --name "Raise a request"
 * </pre>
 * A browser opens on the url. Click, type and select as a user would; then press Enter in the console. You get
 * {@code src/test/resources/features/raise-a-request.feature}, and the page files gain the elements that were new.
 * Elements already in a page file (same locator) keep their names; a page is matched to a page file by its
 * {@code url:}. Passwords are never written: the step uses {@code ${secret:recorded.password}}.
 * <p>Options: {@code --out <pages dir>}, {@code --features-out <dir>}, {@code -Dkey=value}.
 */
public final class Recorder {

    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** One user action, as the recorder script saw it. */
    /** @param time when it happened, by the browser's clock */
    public record Event(String action, String name, String kind, List<String> locators, String quality,
                        String value, String path, String url, Long time) {
    }

    private final WebDriver driver;
    private final List<Event> events = new ArrayList<>();
    private final String script;
    /** Events come over a WebDriver BiDi channel as they happen (else they are drained by {@link #poll()}). */
    private boolean channel;
    private volatile java.util.function.Consumer<Event> onEvent;

    private Recorder(WebDriver driver) throws IOException {
        this.driver = driver;
        this.script = script();
    }

    /** Starts recording on the current page and every page loaded after it. */
    public static Recorder start(WebDriver driver) throws IOException {
        Recorder r = new Recorder(driver);
        if (com.accelerator.driver.Bidi.preload(driver, r.script, r::received)) {
            r.channel = true;   // in every page from now on, and in this one
            return r;
        }
        try {
            WebDriver d = driver instanceof HasCdp ? driver : new Augmenter().augment(driver);
            if (d instanceof HasCdp cdp) {
                cdp.executeCdpCommand("Page.addScriptToEvaluateOnNewDocument", Map.of("source", r.script));
            }
        } catch (RuntimeException e) {
            // not Chrome/Edge: the script is added to each page when polling
        }
        ((JavascriptExecutor) driver).executeScript(r.script);
        return r;
    }

    /** An event from the BiDi channel. */
    private void received(Object message) {
        Event e;
        try {
            e = JSON.readValue(String.valueOf(message), Event.class);
        } catch (IOException ex) {
            return;
        }
        synchronized (this) {
            events.add(e);
        }
        java.util.function.Consumer<Event> c = onEvent;
        if (c != null) {
            c.accept(e);
        }
    }

    /** True when events come over a WebDriver BiDi channel as they happen, without polling. */
    public boolean live() {
        return channel;
    }

    /**
     * Collects the events recorded so far (call it regularly without BiDi, and before finishing). With BiDi it
     * also takes events from pages the channel didn't reach, and gives events still on their way a moment.
     */
    @SuppressWarnings("unchecked")
    public List<Event> poll() {
        if (channel) {
            settle();
        }
        return drain();
    }

    /** Waits until no event has come for a moment (at most 2 s): the last click's event may still be on its way. */
    private void settle() {
        long end = System.currentTimeMillis() + 2000;
        int seen = -1;
        while (System.currentTimeMillis() < end) {
            int n;
            synchronized (this) {
                n = events.size();
            }
            if (n == seen) {
                return;
            }
            seen = n;
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @SuppressWarnings("unchecked")
    private synchronized List<Event> drain() {
        Object raw;
        try {
            JavascriptExecutor js = (JavascriptExecutor) driver;
            raw = js.executeScript("if (!window.__accRec) { return null; } return window.__accRecDrain();");
            if (raw == null) {
                js.executeScript(script);   // a page loaded without the script (browsers without DevTools)
                raw = js.executeScript("return window.__accRecDrain();");
            }
        } catch (org.openqa.selenium.WebDriverException e) {
            return List.copyOf(events);   // page navigating, alert open: the events wait for the next poll
        }
        for (Object o : (List<Object>) raw) {
            events.add(JSON.convertValue(o, Event.class));
        }
        if (channel && !((List<Object>) raw).isEmpty()) {
            // events from a page the channel didn't reach: put everything in the order it happened
            events.sort(java.util.Comparator.comparing(e -> e.time() == null ? 0L : e.time()));
        }
        return List.copyOf(events);
    }

    /** What was written. */
    /**
     * @param data the values that were typed, selected and ticked, as a CSV with the row "recorded"; null if none
     */
    public record Result(Path feature, List<String> pages, List<String> newElements, String text, Path data) {
    }

    /**
     * Writes the feature and updates the page files.
     *
     * @param scenario the scenario (and feature file) name, e.g. "Raise a request"
     */
    public Result finish(String scenario, Path pagesDir, Path featuresDir) throws IOException {
        Path parent = pagesDir.toAbsolutePath().getParent();
        return finish(scenario, pagesDir, featuresDir, parent == null ? Path.of("testdata") : parent.resolve("testdata"));
    }

    /**
     * As {@link #finish(String, Path, Path)}, writing the values entered to {@code testdataDir/<scenario>.csv}
     * (one row, "recorded", a column per element), ready for "I fill in the form with the test data".
     */
    public Result finish(String scenario, Path pagesDir, Path featuresDir, Path testdataDir) throws IOException {
        poll();
        Map<String, String> values = new java.util.LinkedHashMap<>();
        Map<String, PageFile> byPath = pageFiles(pagesDir);
        List<String> steps = new ArrayList<>();
        List<String> pagesUsed = new ArrayList<>();
        List<String> added = new ArrayList<>();
        String currentPage = null;
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            if (e.action().equals("type") && i + 1 < events.size() && sameElement(e, events.get(i + 1))
                    && events.get(i + 1).action().equals("type")) {
                continue;   // only the final text of a field counts
            }
            PageFile page = byPath.computeIfAbsent(Urls.key(e.url()), k -> newPage(pagesDir, e));
            if (!page.name.equals(currentPage)) {
                if (currentPage == null && com.accelerator.model.UrlPattern.isPattern(page.url)) {
                    // /orders/{id}: open the record that was recorded, then use the page
                    steps.add("Given I open the url \"" + q(Urls.relative(Urls.clean(e.url()))) + "\"");
                    steps.add("And I am working on the \"" + page.name + "\" page");
                } else {
                    steps.add(currentPage == null
                            ? (page.url != null ? "Given I am on the \"" + page.name + "\" page" : "Given I am working on the \"" + page.name + "\" page")
                            : "Then I should be on the \"" + page.name + "\" page");
                }
                currentPage = page.name;
                if (!pagesUsed.contains(page.name)) {
                    pagesUsed.add(page.name);
                }
            }
            String element = page.nameFor(e, added);
            switch (e.action()) {
                case "type", "select" -> values.put(element, e.value() == null ? "" : e.value());
                case "check" -> values.put(element, "true");
                case "uncheck" -> values.put(element, "false");
                default -> {
                    // clicks, secrets (never written) and uploads carry no value to keep
                }
            }
            steps.add(switch (e.action()) {
                case "type" -> "When I enter \"" + q(e.value()) + "\" into \"" + element + "\"";
                case "secret" -> "When I enter the secret \"${secret:recorded.password}\" into \"" + element + "\"";
                case "select" -> "When I select \"" + q(e.value()) + "\" from \"" + element + "\"";
                case "check" -> "When I check \"" + element + "\"";
                case "uncheck" -> "When I uncheck \"" + element + "\"";
                case "upload" -> "When I upload the file \"src/test/resources/files/" + q(e.value()) + "\" to \"" + element + "\"";
                default -> "When I click \"" + element + "\"";
            });
        }
        for (PageFile p : byPath.values()) {
            p.save();
        }
        StringBuilder f = new StringBuilder();
        f.append("Feature: ").append(scenario).append("\n");
        f.append("  # Recorded on ").append(LocalDate.now()).append(". Review the values, then add the checks that matter (Then ...).\n");
        if (steps.stream().anyMatch(s -> s.contains("${secret:recorded.password}"))) {
            f.append("  # The password is not recorded: set the secret recorded.password (e.g. UI_RECORDED_PASSWORD), or change the step.\n");
        }
        Path data = null;
        if (!values.isEmpty()) {
            data = testdataDir.resolve(ObjectRepository.fileName(scenario) + ".csv");
            List<String> header = new ArrayList<>(List.of("key"));
            header.addAll(values.keySet());
            List<String> row = new ArrayList<>(List.of("recorded"));
            row.addAll(values.values());
            Files.createDirectories(testdataDir);
            Files.writeString(data, "# Recorded on " + LocalDate.now() + " with the feature " + ObjectRepository.fileName(scenario)
                    + ".feature. Add rows for other cases.\n" + csv(header) + csv(row), StandardCharsets.UTF_8);
            f.append("  # The values entered are also in testdata/").append(data.getFileName())
                    .append(" (row \"recorded\"), for 'I fill in the form with the test data'.\n");
        }
        f.append("\n  Scenario: ").append(scenario).append("\n");
        String previous = "";
        for (String s : steps) {
            String keyword = s.substring(0, s.indexOf(' '));
            String text = keyword.equals(previous) ? "And" + s.substring(keyword.length()) : s;
            f.append("    ").append(text).append("\n");
            previous = keyword;
        }
        f.append("    # Then \"<element>\" should contain the text \"<expected>\"\n");
        Path feature = featuresDir.resolve(ObjectRepository.fileName(scenario) + ".feature");
        Files.createDirectories(featuresDir);
        Files.writeString(feature, f.toString(), StandardCharsets.UTF_8);
        return new Result(feature, pagesUsed, added, f.toString(), data);
    }

    // ------------------------------------------------------------------ page files

    /** A page file being updated: existing elements by locator, and the new ones to append. */
    private static final class PageFile {
        final String name;
        final String url;
        final Path file;
        final Map<String, String> byLocator = new HashMap<>();
        final Set<String> names = new HashSet<>();
        final List<ScannedElement> fresh = new ArrayList<>();
        final boolean exists;

        PageFile(String name, String url, Path file, Map<String, List<String>> elements) {
            this.name = name;
            this.url = url;
            this.file = file;
            this.exists = Files.exists(file);
            elements.forEach((n, locs) -> {
                names.add(n.toLowerCase());
                locs.forEach(l -> byLocator.putIfAbsent(l.trim(), n));
            });
        }

        String nameFor(Event e, List<String> added) {
            for (String l : e.locators()) {
                String known = byLocator.get(l.trim());
                if (known != null) {
                    return known;
                }
            }
            String n = e.name();
            for (int i = 2; !names.add(n.toLowerCase()); i++) {
                n = e.name() + " " + i;
            }
            fresh.add(new ScannedElement(n, e.kind(), new ArrayList<>(e.locators()), e.quality()));
            for (String l : e.locators()) {
                byLocator.put(l.trim(), n);
            }
            added.add(name + " > " + n);
            return n;
        }

        void save() throws IOException {
            if (fresh.isEmpty()) {
                return;
            }
            String text = exists
                    ? PageFiles.append(Files.readString(file, StandardCharsets.UTF_8), "Added by the recorder on " + LocalDate.now(), fresh)
                    : PageFiles.render(url == null ? "/" : url, url, fresh, PageFiles.schemaReference(file.getParent()));
            PageFiles.write(file, text);
        }
    }

    private static Map<String, PageFile> pageFiles(Path dir) throws IOException {
        Map<String, PageFile> out = new LinkedHashMap<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> s = Files.list(dir)) {
            for (Path f : s.filter(p -> p.toString().endsWith(".yaml")).sorted().toList()) {
                PageFiles.Contents page = PageFiles.read(Files.readString(f, StandardCharsets.UTF_8));
                Object url = page.url();
                if (url == null) {
                    continue;
                }
                String path = String.valueOf(url).replaceAll("^https?://[^/]+", "");
                Map<String, List<String>> elements = page.elements();
                String name = titleCase(f.getFileName().toString().replaceAll("\\.yaml$", "").replace('-', ' '));
                out.putIfAbsent(Urls.key("http://x" + (path.startsWith("/") ? path : "/" + path)),
                        new PageFile(name, String.valueOf(url), f, elements));
            }
        }
        return out;
    }

    private static PageFile newPage(Path dir, Event e) {
        String name = Urls.pageName(e.url());
        String path = Urls.parameters(e.url().replaceAll("^https?://[^/]+", "").replaceAll("#.*$", ""));
        return new PageFile(name, path, dir.resolve(ObjectRepository.fileName(name) + ".yaml"), Map.of());
    }

    // ------------------------------------------------------------------ command line

    static int run(String[] args) throws IOException {
        String url = null;
        String name = null;
        Path pages = Path.of("src", "test", "resources", "pages");
        Path features = Path.of("src", "test", "resources", "features");
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--record" -> { }
                case "--url" -> url = args[++i];
                case "--name" -> name = args[++i];
                case "--out" -> pages = Path.of(args[++i]);
                case "--features-out" -> features = Path.of(args[++i]);
                default -> {
                    if (args[i].startsWith("-D") && args[i].contains("=")) {
                        int eq = args[i].indexOf('=');
                        System.setProperty(args[i].substring(2, eq), args[i].substring(eq + 1));
                    } else {
                        throw new IllegalArgumentException("Unknown option with --record: " + args[i]);
                    }
                }
            }
        }
        if (url == null || name == null) {
            throw new IllegalArgumentException("--record needs --url <start page> and --name <scenario name>");
        }
        System.setProperty("headless", "false");
        Watcher.leaveDialogsToThePerson();   // polled every half second: a dialog would otherwise be cancelled
        try {
            DriverManager.start();
            WebDriver driver = DriverManager.getDriver();
            driver.get(url.startsWith("http") ? url : ConfigManager.baseUrl() + url);
            Waits.pageReady();
            Recorder recorder = start(driver);
            System.out.println();
            System.out.println(">>> Recording. Use the application in the browser as a user would.");
            System.out.println(">>> Press Enter here when you are done.");
            if (recorder.live()) {
                recorder.onEvent = e -> System.out.println("  " + e.action() + " " + e.name()
                        + (e.value() == null || e.action().equals("secret") ? "" : " = " + e.value()));
            }
            Thread poller = new Thread(() -> {
                while (!recorder.live() && !Thread.currentThread().isInterrupted()) {
                    int before = recorder.events.size();
                    List<Event> all = recorder.poll();
                    for (Event e : all.subList(before, all.size())) {
                        System.out.println("  " + e.action() + " " + e.name() + (e.value() == null || e.action().equals("secret") ? "" : " = " + e.value()));
                    }
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException ex) {
                        return;
                    }
                }
            }, "recorder-poll");
            poller.setDaemon(true);
            poller.start();
            new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
            poller.interrupt();
            Result r = recorder.finish(name, pages, features);
            System.out.println();
            System.out.println(r.text());
            System.out.println("Written: " + r.feature().toAbsolutePath());
            if (r.data() != null) {
                System.out.println("Values:  " + r.data().toAbsolutePath());
            }
            System.out.println("New elements: " + (r.newElements().isEmpty() ? "none" : String.join(", ", r.newElements())));
            return 0;
        } finally {
            DriverManager.quit();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static boolean sameElement(Event a, Event b) {
        return a.locators().equals(b.locators()) && a.path().equals(b.path());
    }

    private static String csv(List<String> cells) {
        return String.join(",", cells.stream().map(c -> c.contains(",") || c.contains("\"") || c.contains("\n")
                || c.startsWith("#") ? "\"" + c.replace("\"", "\"\"") + "\"" : c).toList()) + "\n";
    }

    private static String q(String s) {
        return s == null ? "" : s.replace("\"", "\\\"");
    }

    private static String titleCase(String s) {
        return Stream.of(s.trim().split("\\s+")).filter(w -> !w.isEmpty())
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1)).reduce((a, b) -> a + " " + b).orElse(s);
    }

    /** recorder.js with the page scanner's naming and locator helpers inside. */
    private static String script() throws IOException {
        return withScanHelpers(resource("generator/recorder.js"));
    }

    /**
     * A browser script with the page scanner's naming and locator helpers put in place of its SCAN placeholder
     * comment (recorder.js, watch.js): the same names and locators as the page files get.
     */
    static String withScanHelpers(String script) throws IOException {
        String scan = Scanner.script();
        int start = scan.indexOf("const opts = arguments[0]");
        int end = scan.indexOf("// ------------------------------------------------------------------ scan");
        if (start < 0 || end < 0) {
            throw new IllegalStateException("generator/scan.js has changed: the recorder can't find its helpers");
        }
        String helpers = scan.substring(start, end)
                .replace("const opts = arguments[0] || {};", "const opts = { rows: "
                        + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(RowSettings.options())
                        + ", generic: " + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(Scanner.genericClasses()) + " };");
        return script.replace("/*SCAN*/", helpers);
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = Recorder.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException(name + " missing from the accelerator jar");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
