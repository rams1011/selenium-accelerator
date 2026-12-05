package com.accelerator.generator;

import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.core.Waits;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchWindowException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@code --watch}: you use the application in a visible browser and every page you open gets a page file.
 * <pre>
 *   .\generate-page.ps1 --url / --watch --scope main
 * </pre>
 * <ul>
 *   <li>A page is scanned once it has finished loading, the first time you open it. Pages that differ only by an id
 *       ({@code /trips/17}, {@code /trips/18}) are one page, as in --crawl. Existing page files are merged (your
 *       edits are kept) unless {@code --force}.</li>
 *   <li>A dialog, tab or panel that doesn't change the address: click <b>Capture</b> (bottom right of the page), press
 *       Alt+Shift+C, or type {@code c} and Enter in the console. What is on screen is merged into the page's file
 *       (only the dialog, if one is open).</li>
 *   <li>Finish with {@code q} and Enter, or by closing the browser. The crawl report and url list are written as for
 *       --crawl (target/crawl-report.md, target/crawl-urls.txt, --save-urls).</li>
 * </ul>
 * Pages on other sites (e.g. the identity provider while you sign in) and sign-out or download urls are not scanned.
 */
public final class Watcher {

    /** The browser was closed: the watch is over. */
    static final class BrowserClosed extends RuntimeException {
        BrowserClosed(Throwable cause) {
            super("The browser was closed", cause);
        }
    }

    /** {@code url}: the first record of the page seen; another one is compared with it once. */
    private record Page(String name, Path file, String url) {
    }

    /**
     * What a person would call "a new form": the visible fields (by tag, id, name and type, numbers ignored so rows of
     * a list don't count), the buttons and headings inside visible forms and dialogs, and message areas once they show
     * text (an alert, status or toast after a save: by role and class, not by what they say).
     */
    private static final String FIELDS = """
            const vis = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            const norm = s => (s || '').trim().replace(/\\s+/g, ' ').replace(/\\d+/g, '#').slice(0, 60);
            const out = new Set();
            for (const e of document.querySelectorAll('input:not([type=hidden]), select, textarea')) {
              if (vis(e)) out.add('f:' + e.tagName + '|' + norm(e.id) + '|' + norm(e.name) + '|' + (e.type || ''));
            }
            for (const c of document.querySelectorAll('form, dialog, [role=dialog], [role=alertdialog], [aria-modal=true]')) {
              if (!vis(c)) continue;
              for (const b of c.querySelectorAll('button, h1, h2, h3, h4, legend')) {
                if (vis(b)) out.add('t:' + b.tagName + '|' + norm(b.innerText));
              }
            }
            const msgs = '[role=status], [role=alert], [aria-live], .alert, .toast, .notification, .flash, .error, .success';
            for (const m of document.querySelectorAll(msgs)) {
              if (vis(m) && norm(m.innerText) && !m.parentElement.closest(msgs)) {
                out.add('m:' + m.tagName + '|' + (m.getAttribute('role') || '') + '|'
                  + [...m.classList].filter(c => !/\\d/.test(c)).sort().join('.'));
              }
            }
            return [...out];
            """;

    private final WebDriver driver;
    private final PageGenerator.Options o;
    private final String origin;
    private final String script;
    private final CrawlReport report = new CrawlReport();
    /** Page key ({@link Crawler#key}) -> its page file. */
    private final Map<String, Page> pages = new LinkedHashMap<>();
    private final Set<String> noted = new HashSet<>();
    private final Set<String> windows = new LinkedHashSet<>();
    /** Page key -> the fields seen on it so far ({@link #FIELDS}); new ones are captured automatically. */
    private final Map<String, Set<String>> seenFields = new LinkedHashMap<>();
    /** Pages compared with a second record already. */
    private final Set<String> compared = new HashSet<>();
    /** New fields seen at the last step; captured when the next step still sees them (the form has settled). */
    private Set<String> pendingFields = Set.of();
    private final AtomicBoolean finished = new AtomicBoolean();
    private volatile boolean captureAsked;
    /** The sign-in form has been written to login.yaml in this run. */
    private boolean signInWritten;
    /** This step showed a busy message, which blocks the page's input until the step ends. */
    private boolean busyShown;
    private int captures;
    private int elementsAdded;
    /**
     * Scans that failed in a row, by page key (or "sign-in", "compare:" + key). A failure usually means the page changed
     * under the scan and the next step tries again; one that keeps failing (a script on the page breaks the scanner)
     * is given up after {@link #TRIES} tries, so the watch goes on with the other pages.
     */
    private final Map<String, Integer> failures = new HashMap<>();
    /** Pages given up on: not scanned again in this run. */
    private final Set<String> failed = new HashSet<>();
    private static final int TRIES = 3;

    private Watcher(WebDriver driver, PageGenerator.Options o, String origin) throws IOException {
        this.driver = driver;
        this.o = o;
        this.origin = origin;
        this.script = resource("generator/watch.js");
        if (!o.maxPagesSet) {
            o.maxPages = Integer.MAX_VALUE;
        }
        windows.addAll(driver.getWindowHandles());
    }

    /**
     * Starts watching the browser (already open on the start page) with the generator's options, e.g.
     * {@code Watcher.start(driver, "--url", "/", "--scope", "main")}. Call {@link #step()} regularly and
     * {@link #finish()} at the end; {@code --watch} itself does this in {@link #run}.
     */
    public static Watcher start(WebDriver driver, String... args) throws IOException {
        List<String> all = new ArrayList<>(List.of(args));
        if (!all.contains("--watch")) {
            all.add("--watch");
        }
        PageGenerator.Options o = PageGenerator.Options.parse(all.toArray(String[]::new));
        return new Watcher(driver, o, Crawler.origin(PageGenerator.absolute(o.url)));
    }

    static Watcher start(WebDriver driver, PageGenerator.Options o) throws IOException {
        return new Watcher(driver, o, Crawler.origin(PageGenerator.absolute(o.url)));
    }

    /** Asks for the next {@link #step()} to capture what is on screen (as the Capture button does). */
    public void capture() {
        captureAsked = true;
    }

    /**
     * One look at the browser: scans the page if it is new, and captures it if asked to (button, shortcut or
     * {@link #capture()}). Returns what was done, or null.
     */
    public synchronized String step() throws IOException {
        busyShown = false;
        try {
            return doStep();
        } finally {
            if (busyShown) {
                idle();   // the page was blocked while this step scanned it: let the person go on
            }
        }
    }

    private String doStep() throws IOException {
        String url = currentUrl();
        boolean capture = takeCaptureRequests() | captureAsked;
        busyShown |= capture;   // the Capture button showed "capture requested…" and blocked the page
        captureAsked = false;
        String done = null;
        if (onSite(url)) {
            if (signInShown()) {
                // the app shows its sign-in form in place of the page (same address): it goes to login.yaml once,
                // and the page itself is scanned when the form has gone
                return signInPage();
            }
            String key = Crawler.key(url);
            if (!pages.containsKey(key) && !failed.contains(key)) {
                if (pages.size() < o.maxPages) {
                    done = scan(url);
                } else {
                    if (noted.add("max")) {
                        System.out.printf("  --max-pages %d reached: new pages are no longer scanned (q to finish)%n", o.maxPages);
                    }
                    if (noted.add("max:" + key)) {
                        status("Page generator: not saved, --max-pages " + o.maxPages + " reached", "warn");
                    }
                }
            }
            if (capture) {
                done = capture(Crawler.clean(driver.getCurrentUrl()), "Capture");
            } else if (pages.containsKey(key) && done == null) {
                Page page = pages.get(key);
                if (!o.print && !url.equals(page.url()) && compared.add(key)) {
                    done = compareRecords(url, page);
                } else {
                    done = captureNewFields(key);
                }
            }
        } else if (capture) {
            System.out.println("  capture: this page isn't on " + origin + " (or is a sign-out or download page)");
        }
        return done;
    }

    /** Writes the crawl report (once) and returns its path. */
    public synchronized Path finish() throws IOException {
        if (!finished.compareAndSet(false, true)) {
            return null;
        }
        Path file = report.write(o, List.of());
        System.out.println();
        System.out.printf("Watched %d page(s); %d capture(s) added %d element(s)%n", pages.size(), captures, elementsAdded);
        System.out.println("Crawl report: " + file.toAbsolutePath()
                + (o.saveUrls == null ? "" : "; pages saved to " + o.saveUrls.toAbsolutePath()));
        return file;
    }

    // ------------------------------------------------------------------ steps

    private boolean onSite(String url) {
        if (url.startsWith(origin) && !Crawler.SKIP.matcher(url).find()) {
            return true;
        }
        if (url.startsWith("http") && noted.add(url)) {
            System.out.println("  not scanned: " + url + (url.startsWith(origin) ? " (sign-out or download)" : " (another site)"));
        }
        return false;
    }

    private String scan(String url) throws IOException {
        status("Page generator: scanning this page…", "busy");
        Waits.pageReady();
        PageGenerator.waitUntilStable(driver);
        String now = Crawler.clean(driver.getCurrentUrl());
        if (!Crawler.key(now).equals(Crawler.key(url))) {
            return null;   // moved on while the page was loading: the next step looks again
        }
        String name = pages.isEmpty() && o.name != null ? o.name : Crawler.pageName(now);
        Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
        boolean existed = Files.exists(file) && !PageGenerator.placeholder(file);
        report.found(now, pages.isEmpty() ? "start" : "you opened it");
        String outcome;
        String onPage;
        String kind = "done";
        String fileName = file.getFileName().toString();
        boolean oldMerge = o.merge;
        boolean oldQuiet = o.quiet;
        try {
            o.merge = !o.force;   // a page you visit again later only adds what is new
            o.quiet = true;
            List<PageGenerator.Element> written = PageGenerator.writePage(driver, o, name, file);
            report.dataFrom(file, written);
            int count = written.size();
            boolean merged = existed && !o.force;
            outcome = o.print ? "printed, " + count + " element(s)"
                    : merged ? (count == 0 ? "merged: nothing new" : "merged: " + count + " new element(s)")
                    : "written: " + count + " element(s)";
            onPage = o.print ? "Printed " + count + " element(s) in the console"
                    : merged && count == 0 ? "Already in " + fileName + ": nothing new on this page"
                    : merged ? "Added " + count + " new element(s) to " + fileName
                    : "Saved " + count + " element(s) in " + fileName;
            if (merged && count == 0) {
                kind = "info";
            }
        } catch (IllegalArgumentException e) {
            if (!String.valueOf(e.getMessage()).startsWith("Scope element not found")) {
                throw e;
            }
            outcome = "skipped: no " + o.scope + " (--scope) on the page";
            onPage = "Not saved: this page has no " + o.scope + " (--scope)";
            kind = "warn";
        } catch (WebDriverException e) {
            if (!gaveUp(Crawler.key(now))) {
                // The page changed under the scan (you clicked on): the next step tries again
                System.out.println("  " + relative(now) + " changed while it was scanned; trying again");
                status("Page generator: the page changed while it was scanned, trying again…", "busy");
                return null;
            }
            failed.add(Crawler.key(now));
            String why = PageGenerator.brief(e);
            report.page(now, name, file, "failed: " + why);
            String line = "  " + relative(now) + ": not saved, the scan failed " + TRIES + " times (" + why + ")";
            System.out.println(line);
            status("Page generator: this page could not be scanned, see the console", "warn");
            return line;
        } finally {
            o.merge = oldMerge;
            o.quiet = oldQuiet;
        }
        failures.remove(Crawler.key(now));
        pages.put(Crawler.key(now), new Page(name, file, now));
        seenFields.put(Crawler.key(now), new HashSet<>(fields()));
        pendingFields = Set.of();
        report.page(now, name, file, outcome);
        String line = String.format("[%d] %s -> %s: %s", pages.size(), relative(now), name, outcome);
        System.out.println(line);
        status("Page generator: " + onPage, kind);
        return line;
    }

    /** Counts one more failure of {@code what}; true once it has failed {@link #TRIES} times in a row. */
    private boolean gaveUp(String what) {
        return failures.merge(what, 1, Integer::sum) >= TRIES;
    }

    /** One visible password field and at most two other fields: a sign-in form, not a sign-up or settings page. */
    private static final String SIGN_IN = """
            const vis = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            const pw = [...document.querySelectorAll('input[type=password]')].filter(vis);
            if (pw.length !== 1) return false;
            const box = pw[0].form || document;
            const fields = [...box.querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio])'
              + ':not([type=submit]):not([type=button]), select, textarea')].filter(vis);
            return fields.length <= 3;
            """;

    private boolean signInShown() {
        try {
            return Boolean.TRUE.equals(js(SIGN_IN));
        } catch (WebDriverException e) {
            return false;
        }
    }

    /** Writes the sign-in form to login.yaml the first time it shows; null after that and while it is still shown. */
    private String signInPage() throws IOException {
        if (signInWritten) {
            return null;
        }
        status("Page generator: sign-in form, saving it in login.yaml…", "busy");
        Waits.pageReady();
        PageGenerator.waitUntilStable(driver);
        if (!signInShown()) {
            return null;   // signed in meanwhile: the next step scans the page
        }
        String now = Crawler.clean(driver.getCurrentUrl());
        Path file = o.outDir.resolve("login.yaml");
        boolean merged = Files.exists(file) && !PageGenerator.placeholder(file) && !o.force;
        String oldScope = o.scope;
        boolean oldMerge = o.merge;
        boolean oldQuiet = o.quiet;
        List<PageGenerator.Element> written;
        try {
            o.scope = null;          // the form is rarely inside the scope chosen for the pages
            o.merge = !o.force;
            o.quiet = true;
            written = PageGenerator.writePage(driver, o, "Login", file);
        } catch (WebDriverException e) {
            if (!gaveUp("sign-in")) {
                return null;         // the page changed under the scan: the next step tries again
            }
            signInWritten = true;    // not tried again: the pages behind it are still scanned
            String line = "  sign-in form at " + relative(now) + ": not saved, the scan failed " + TRIES + " times ("
                    + PageGenerator.brief(e) + ")";
            System.out.println(line);
            status("Page generator: the sign-in form could not be scanned, see the console", "warn");
            return line;
        } finally {
            o.scope = oldScope;
            o.merge = oldMerge;
            o.quiet = oldQuiet;
        }
        signInWritten = true;
        int count = written.size();
        String outcome = o.print ? "printed, " + count + " element(s)"
                : merged ? (count == 0 ? "merged: nothing new" : "merged: " + count + " new element(s)")
                : "written: " + count + " element(s)";
        report.found(now, "sign-in form");
        report.page(now, "Login", file, outcome);
        String line = "  sign-in form at " + relative(now) + " -> " + file.getFileName() + ": " + outcome
                + "; the page behind it is scanned once you have signed in";
        System.out.println(line);
        System.out.println("    tests sign in with Auth.signInAs(\"<user>\"): set auth.page=Login and auth.username,"
                + " auth.password, auth.submit to the names in login.yaml");
        status("Page generator: sign-in form saved in " + file.getFileName() + "; sign in to go on", "done");
        return line;
    }

    /**
     * Another record of a page already scanned (/people/502 after /people/501): text that changed between the two is
     * data, so the elements named after it are renamed and lose their text locators (see {@link RecordCompare}).
     */
    private String compareRecords(String url, Page page) throws IOException {
        status("Page generator: comparing with " + relative(page.url()) + " to find data…", "busy");
        PageGenerator.waitUntilStable(driver);
        List<RecordCompare.Change> changes;
        try {
            changes = RecordCompare.check(driver, page.file());
        } catch (WebDriverException e) {
            if (!gaveUp("compare:" + Crawler.key(url))) {
                compared.remove(Crawler.key(url));   // the page changed under the check: the next step tries again
                return null;
            }
            String line = "  compare " + relative(url) + " with " + relative(page.url()) + ": failed " + TRIES
                    + " times (" + PageGenerator.brief(e) + ")";
            System.out.println(line);
            return line;
        }
        String fileName = page.file().getFileName().toString();
        for (RecordCompare.Change c : changes) {
            report.data(page.file(), "'" + c.element() + "'" + (c.renamed().equals(c.element()) ? "" : " renamed to '" + c.renamed() + "'")
                    + ": its text changes from record to record (" + c.oldText() + " / " + c.newText() + "), so it is no longer found by it");
        }
        String line = "  compared " + relative(url) + " with " + relative(page.url()) + ": "
                + (changes.isEmpty() ? "no data in the element names" : changes.size() + " element(s) named after data fixed in " + fileName);
        System.out.println(line);
        status(changes.isEmpty() ? "Page generator: compared with another record, nothing to fix"
                : "Page generator: " + changes.size() + " element(s) named after data fixed in " + fileName,
                changes.isEmpty() ? "info" : "done");
        return line;
    }

    /**
     * A form, dialog or panel opened on the same page (no new address): when fields appear that weren't on the page
     * before and are still there at the next step, they are captured without the person pressing Capture.
     */
    private String captureNewFields(String key) throws IOException {
        if (o.noAutoCapture) {
            return null;
        }
        List<String> now = fields();
        Set<String> seen = seenFields.computeIfAbsent(key, k -> new HashSet<>());
        Set<String> fresh = new LinkedHashSet<>(now);
        fresh.removeAll(seen);
        if (fresh.isEmpty()) {
            pendingFields = Set.of();
            return null;
        }
        if (!fresh.equals(pendingFields)) {
            pendingFields = fresh;   // still appearing: look again at the next step
            status("Page generator: new fields found, adding them…", "busy");
            return null;
        }
        pendingFields = Set.of();
        boolean onlyMessages = fresh.stream().allMatch(f -> f.startsWith("m:"));
        return capture(Crawler.clean(driver.getCurrentUrl()), onlyMessages ? "Message" : "New fields");
    }

    private List<String> fields() {
        try {
            @SuppressWarnings("unchecked")
            List<String> f = (List<String>) js(FIELDS);
            return f == null ? List.of() : f;
        } catch (WebDriverException e) {
            return List.of();
        }
    }

    private String capture(String url, String why) throws IOException {
        Page page = pages.get(Crawler.key(url));
        if (page == null && failed.contains(Crawler.key(url))) {
            System.out.println("  capture: " + relative(url) + " could not be scanned, so nothing is added to it");
            status("Page generator: this page could not be scanned, see the console", "warn");
            return null;
        }
        if (page == null) {
            System.out.println("  capture: " + relative(url) + " isn't scanned yet; try again when it has loaded");
            status("Page generator: this page isn't scanned yet; capture again when it has loaded", "warn");
            return null;
        }
        status("Page generator: adding what is on screen…", "busy");
        seenFields.computeIfAbsent(Crawler.key(url), k -> new HashSet<>()).addAll(fields());
        PageGenerator.waitUntilStable(driver);
        boolean dialog = Crawler.markDialog(driver);
        int added;
        try {
            try {
                added = o.print ? 0 : Crawler.mergeState(driver, o, page.name(), page.file(), dialog ? "[data-acc-explore]" : o.scope);
            } finally {
                js("document.querySelectorAll('[data-acc-explore]').forEach(e => e.removeAttribute('data-acc-explore'));");
            }
        } catch (WebDriverException e) {
            // The fields seen now are kept as seen (above), so a capture that fails is not repeated by itself
            String reason = PageGenerator.brief(e);
            report.state(url, why, "failed: " + reason);
            String line = "  " + (why.equals("Capture") ? "capture" : why.toLowerCase(Locale.ROOT)) + " on " + relative(url)
                    + ": not added (" + reason + ")";
            System.out.println(line);
            status("Page generator: could not add what is on screen, see the console", "warn");
            return line;
        }
        captures++;
        elementsAdded += added;
        String what = (dialog ? "a dialog" : "the page as it is now")
                + (added == 0 ? ", nothing new" : ", " + added + " element(s) added to " + page.file().getFileName());
        report.state(url, why, what);
        String line = "  " + (why.equals("Capture") ? "capture" : why.toLowerCase(Locale.ROOT)) + " on " + relative(url) + ": " + what;
        System.out.println(line);
        String source = dialog ? "the dialog" : why.equals("Capture") ? "the screen"
                : why.equals("Message") ? "the message" : "the new fields";
        status(o.print ? "Page generator: printed in the console"
                : added == 0 ? "Page generator: nothing new in " + source + ", " + page.file().getFileName() + " has it all"
                : "Page generator: added " + added + " element(s) from " + source + " to " + page.file().getFileName(),
                added == 0 ? "info" : "done");
        return line;
    }

    /** The url of the window in front; follows new tabs, and the remaining one when a tab is closed. */
    private String currentUrl() {
        try {
            Set<String> now = driver.getWindowHandles();
            if (now.isEmpty()) {
                throw new BrowserClosed(null);
            }
            List<String> opened = new ArrayList<>(now);
            opened.removeAll(windows);
            windows.retainAll(now);
            windows.addAll(now);
            if (!opened.isEmpty()) {
                driver.switchTo().window(opened.get(opened.size() - 1));
            }
            try {
                return Crawler.clean(driver.getCurrentUrl());
            } catch (NoSuchWindowException e) {
                driver.switchTo().window(new ArrayList<>(now).get(now.size() - 1));
                return Crawler.clean(driver.getCurrentUrl());
            }
        } catch (BrowserClosed e) {
            throw e;
        } catch (NoSuchWindowException e) {
            throw new BrowserClosed(e);
        } catch (WebDriverException e) {
            String m = String.valueOf(e.getMessage()).toLowerCase();
            if (m.contains("session") || m.contains("not reachable") || m.contains("disconnected")
                    || m.contains("connection refused") || m.contains("target window already closed")) {
                throw new BrowserClosed(e);
            }
            return "";   // an alert is open, or a page is loading: look again next time
        }
    }

    /** Adds the Capture button where missing and collects its requests. */
    private boolean takeCaptureRequests() {
        try {
            Object n = js("if (!window.__accWatch) { return -1; } return window.__accWatchTake();");
            if (n instanceof Number num && num.intValue() < 0) {
                js(script);
                return false;
            }
            return n instanceof Number num && num.intValue() > 0;
        } catch (WebDriverException e) {
            return false;   // loading, or an alert is open
        }
    }

    private Object js(String code, Object... args) {
        return ((JavascriptExecutor) driver).executeScript(code, args);
    }

    /** Shows what the generator is doing next to the Capture button (busy, done, info or warn). */
    private void idle() {
        try {
            js("if (window.__accWatchIdle) window.__accWatchIdle();");
        } catch (WebDriverException ignored) {
            // the page is loading or an alert is open: a new page starts unblocked
        }
    }

    /** Shows a message next to the Capture button; while one is "busy", the page takes no clicks or typing. */
    private void status(String text, String kind) {
        busyShown |= "busy".equals(kind);
        try {
            js("if (!window.__accWatchStatus) { " + script + " } window.__accWatchStatus(arguments[0], arguments[1]);", text, kind);
        } catch (WebDriverException ignored) {
            // the page is loading or an alert is open: the console has the message
        }
    }

    /** The last message shown on the page next to the Capture button. */
    public String lastStatus() {
        Object t = js("return window.__accWatchLast || null;");
        return t == null ? null : String.valueOf(t);
    }

    private String relative(String url) {
        if (url.startsWith(origin)) {
            String rest = url.substring(origin.length());
            return rest.isEmpty() ? "/" : rest;
        }
        return url;
    }

    // ------------------------------------------------------------------ command line

    /** --watch: steps every half second until q, the browser is closed, or Ctrl+C. */
    static int run(WebDriver driver, PageGenerator.Options o) throws IOException {
        Watcher w = start(driver, o);
        AtomicBoolean quit = new AtomicBoolean();
        System.out.println();
        System.out.println(">>> Watching. Use the application in the browser: each page you open is added to " + o.outDir);
        System.out.println(">>> A dialog, tab or panel: click Capture (bottom right), press Alt+Shift+C, or type c and Enter here.");
        System.out.println(">>> Finish: type q and Enter here, or close the browser.");
        Thread input = new Thread(() -> {
            try {
                BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
                for (String line; (line = in.readLine()) != null; ) {
                    String c = line.trim().toLowerCase();
                    if (c.equals("q") || c.equals("quit") || c.equals("exit")) {
                        quit.set(true);
                        return;
                    }
                    if (c.equals("c") || c.equals("capture")) {
                        w.capture();
                    } else {
                        System.out.println("  c + Enter: capture what is on screen; q + Enter: finish");
                    }
                }
            } catch (IOException ignored) {
                // no console: finish by closing the browser
            }
        }, "watch-input");
        input.setDaemon(true);
        input.start();
        // Ctrl+C: still write the report and close the browser
        Thread hook = new Thread(() -> {
            try {
                w.finish();
            } catch (IOException | RuntimeException ignored) {
                // best effort while the JVM stops
            }
            try {
                driver.quit();
            } catch (RuntimeException ignored) {
                // already gone
            }
        }, "watch-shutdown");
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            while (!quit.get()) {
                try {
                    w.step();
                } catch (BrowserClosed e) {
                    System.out.println("The browser was closed.");
                    break;
                } catch (RuntimeException e) {
                    // Anything else that goes wrong in one step ends neither the watch nor the report: say it once
                    String why = PageGenerator.brief(e);
                    if (w.noted.add("error:" + why)) {
                        System.out.println("  this step failed (" + why + "); still watching");
                    }
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            w.finish();
            return 0;
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // the JVM is already stopping
            }
        }
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = Watcher.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException(name + " missing from the accelerator jar");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
