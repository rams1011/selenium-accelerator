package com.accelerator.generator;

import com.accelerator.repository.ObjectRepository;
import com.accelerator.core.Waits;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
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
 *   <li>Only some elements: click <b>Pick</b>, press Alt+Shift+P, or type {@code p} and Enter; click each element
 *       (Shift+click a container for everything in it) and press Enter. Just those are merged into the page's file,
 *       even inside a table or plain text. {@code --watch-first-scan none}: pages aren't scanned when they open.</li>
 *   <li>Finish with {@code q} and Enter, or by closing the browser. The crawl report and url list are written as for
 *       --crawl (target/crawl-report.md, target/crawl-urls.txt, --save-urls).</li>
 * </ul>
 * Pages on other sites (e.g. the identity provider while you sign in) and sign-out or download urls are not scanned.
 */
public final class Watcher {

    /**
     * Leaves the browser's own dialogs (confirm, alert, prompt, "leave this page?") to the person. By default a
     * WebDriver command sent while one is open dismisses it ("dismiss and notify"), so the watch, which looks at the
     * browser every half second, would answer Cancel before the person had read it. With "ignore" the command fails
     * instead and the dialog stays. Call it before the browser is started: --watch and --record do.
     */
    public static void leaveDialogsToThePerson() {
        System.setProperty("cap.unhandledPromptBehavior", "ignore");
    }

    /** {@code url}: the first record of the page seen; another one is compared with it once. */
    private record Page(String name, Path file, String url) {
    }

    private final WebDriver driver;
    private final Options o;
    private final String origin;
    /** The browser side: windows, dialogs, fields, the Capture button and its status. */
    private final WatchPage browser;
    private final CrawlReport report = new CrawlReport();
    /** Page key ({@link Crawler#key}) -> its page file. */
    private final Map<String, Page> pages = new LinkedHashMap<>();
    /** The last page of the site the person was on, for the navigation graph's visits. */
    private String lastUrl;
    /** The last element clicked and not yet used: labels the link when the next page shows soon after it. */
    private WatchPage.Click pendingClick;
    private final Set<String> noted = new HashSet<>();
    /** Page key -> the fields seen on it so far ({@link #FIELDS}); new ones are captured automatically. */
    private final Map<String, Set<String>> seenFields = new LinkedHashMap<>();
    /** New fields seen at the last step; captured when the next step still sees them (the form has settled). */
    private Set<String> pendingFields = Set.of();
    private final AtomicBoolean finished = new AtomicBoolean();
    private volatile boolean captureAsked;
    private volatile boolean pickAsked;
    /** The text of the browser dialog the console last said it is waiting for; null when none is open. */
    private String dialogShown;
    private int captures;
    private int elementsAdded;
    /** Scans that failed in a row: a page that keeps failing is given up so the watch goes on. */
    private final WatchRetries retries = new WatchRetries();
    /** Pages given up on: not scanned again in this run. */
    private final Set<String> failed = new HashSet<>();
    /** Page files this watch wrote itself, not merged into. */
    private final Set<Path> ownFiles = new HashSet<>();
    /** The sign-in form shown in place of a page: written to login.yaml once. */
    private final WatchSignIn signIn;
    /** A second record of a page: text that differs is data. */
    private final WatchComparison comparison;

    private Watcher(WebDriver driver, Options o, String origin) throws IOException {
        this.driver = driver;
        this.o = o;
        this.origin = origin;
        this.browser = new WatchPage(driver);
        this.signIn = new WatchSignIn(driver, o, origin, browser, report, retries);
        this.comparison = new WatchComparison(driver, origin, browser, report, retries);
    }

    /**
     * Starts watching the browser (already open on the start page) with the generator's options, e.g.
     * {@code Watcher.start(driver, "--url", "/", "--scope", "main")}. Call {@link #step()} regularly and
     * {@link #finish()} at the end; {@code --watch} itself does this in {@link WatchConsole#run}. Call
     * {@link #leaveDialogsToThePerson()} before starting the browser, or a step cancels any confirm dialog that is open.
     */
    public static Watcher start(WebDriver driver, String... args) throws IOException {
        List<String> all = new ArrayList<>(List.of(args));
        if (!all.contains("--watch")) {
            all.add("--watch");
        }
        Options o = Options.parse(all.toArray(String[]::new));
        return new Watcher(driver, o, Urls.origin(Urls.absolute(o.url)));
    }

    static Watcher start(WebDriver driver, Options o) throws IOException {
        return new Watcher(driver, o, Urls.origin(Urls.absolute(o.url)));
    }

    /** Asks for the next {@link #step()} to capture what is on screen (as the Capture button does). */
    public void capture() {
        captureAsked = true;
        browser.wake();
    }

    /** Asks for the next {@link #step()} to start pick mode in the page (as the Pick button does). */
    public void pick() {
        pickAsked = true;
        browser.wake();
    }

    /** Waits up to {@code ms} before the next {@link #step()}; a capture request (button, shortcut, c) ends it early. */
    public void pause(long ms) throws InterruptedException {
        browser.pause(ms);
    }

    /**
     * One look at the browser: scans the page if it is new, and captures it if asked to (button, shortcut or
     * {@link #capture()}). Returns what was done, or null.
     */
    public synchronized String step() throws IOException {
        browser.startStep();
        try {
            return doStep();
        } finally {
            browser.endStep();   // the page was blocked while this step scanned it: let the person go on
        }
    }

    private String doStep() throws IOException {
        String dialog = browser.openDialog();
        if (dialog != null) {
            // The person is answering the browser's dialog ("Delete this record?"): nothing is sent to the page
            if (!dialog.equals(dialogShown)) {
                dialogShown = dialog;
                System.out.println("  waiting: the browser shows a dialog (\"" + dialog.lines().findFirst().orElse("").trim()
                        + "\"); the watch goes on once you answer it");
            }
            return null;
        }
        dialogShown = null;
        String url = browser.currentUrl();
        boolean capture = browser.takeCaptureRequests() | captureAsked;
        browser.blocked(capture);   // the Capture button showed "capture requested…" and blocked the page
        captureAsked = false;
        // only the last pick counts: sending one takes the marks of any earlier one off the page
        List<WatchPage.Pick> sent = browser.takePicks();
        WatchPage.Pick picked = sent.isEmpty() ? null : sent.get(sent.size() - 1);
        browser.blocked(picked != null);   // "adding n picked element(s)…" blocked the page
        if (pickAsked) {
            pickAsked = false;
            browser.startPicking();
        }
        String done = null;
        WatchPage.Click click = browser.takeClick();
        if (click != null) {
            pendingClick = click;
        }
        if (onSite(url)) {
            if (browser.signInShown()) {
                // the app shows its sign-in form in place of the page (same address): it goes to login.yaml once,
                // and the page itself is scanned when the form has gone. Its Sign in button is no way between pages.
                pendingClick = null;
                String form = signIn.capture();
                Page login = new Page("Login", signIn.file(), Urls.clean(url));
                if (picked != null) {
                    form = addPicks(picked, login);
                }
                if (capture) {
                    form = capture(login.url(), "Capture", login);
                }
                return form;
            }
            String key = Urls.key(url);
            if (!signIn.setup().beforePage(!pages.containsKey(key))) {
                return null;   // the sign-in form is back
            }
            if (lastUrl != null && !Urls.key(lastUrl).equals(key)) {
                WatchPage.Click way = clickThatLed(lastUrl);
                if (way != null) {
                    report.edge(lastUrl, Urls.clean(url), way.name(), "click", way.locators(), way.values());
                } else {
                    report.edge(lastUrl, Urls.clean(url), null, "visit");
                }
                pendingClick = null;   // used, or too old to be the way here
            }
            lastUrl = Urls.clean(url);
            if (!pages.containsKey(key) && !failed.contains(key)) {
                if (pages.size() < o.maxPages) {
                    done = scan(url);
                } else {
                    if (noted.add("max")) {
                        System.out.printf("  --max-pages %d reached: new pages are no longer scanned (q to finish)%n", o.maxPages);
                    }
                    if (noted.add("max:" + key)) {
                        browser.status("Page generator: not saved, --max-pages " + o.maxPages + " reached", "warn");
                    }
                }
            }
            if (picked == null && pages.containsKey(key)) {
                Page page = pages.get(key);
                signIn.setup().afterPage(page.name(), page.file(), ownFiles.contains(page.file()));
            }
            if (picked != null) {
                done = addPicks(picked, pages.get(key));
            }
            if (capture) {
                String now = Urls.clean(driver.getCurrentUrl());
                done = capture(now, "Capture", pages.get(Urls.key(now)));
            } else if (pages.containsKey(key) && done == null && picked == null) {
                Page page = pages.get(key);
                if (!o.print && !o.pick && !url.equals(page.url()) && comparison.firstFor(key)) {
                    done = comparison.compare(url, page.file(), page.url());
                } else {
                    done = captureNewFields(key);
                }
            }
        } else if (capture || picked != null) {
            System.out.println("  " + (capture ? "capture" : "pick") + ": this page isn't on " + origin + " (or is a sign-out or download page)");
            if (picked != null) {
                browser.clearPickMarks();
            }
        }
        return done;
    }

    /** Writes the crawl report (once) and returns its path. */
    public synchronized Path finish() throws IOException {
        if (!finished.compareAndSet(false, true)) {
            return null;
        }
        System.out.println();
        signIn.setup().finish();
        Path file = report.write(o, List.of());
        System.out.printf("Watched %d page(s); %d capture(s) and pick(s) added %d element(s)%n", pages.size(), captures, elementsAdded);
        System.out.println("Crawl report: " + file.toAbsolutePath()
                + (o.saveUrls == null ? "" : "; pages saved to " + o.saveUrls.toAbsolutePath()));
        long clicks = report.graph().links().stream().filter(l -> "click".equals(l.how())).count();
        if (clicks > 0) {
            System.out.printf("Next: generate-page flows --test  (a TestNG navigation test from the %d click(s) that"
                    + " opened another page; flows alone writes it as a feature)%n", clicks);
        }
        return file;
    }

    // ------------------------------------------------------------------ steps

    /**
     * The click that opened the page now shown, or null: the last click on the previous page ({@code from}), seen
     * within {@code generator.watch.click.window} seconds (default 10). Anything else (a typed address, the back
     * button, a redirect after a form was sent, a click long before) is a visit.
     */
    private WatchPage.Click clickThatLed(String from) {
        WatchPage.Click c = pendingClick;
        if (c == null || c.url().isEmpty() || !Urls.key(c.url()).equals(Urls.key(from))) {
            return null;
        }
        long window = 1000L * com.accelerator.config.ConfigManager.getInt("generator.watch.click.window", 10);
        return System.currentTimeMillis() - c.seen() <= window ? c : null;
    }

    private boolean onSite(String url) {
        if (url.startsWith(origin) && o.leftOut(url) == null) {
            return true;
        }
        if (url.startsWith("http") && noted.add(url)) {
            System.out.println("  not scanned: " + url + " (" + (url.startsWith(origin) ? o.leftOut(url) : "another site") + ")");
        }
        return false;
    }

    private String scan(String url) throws IOException {
        if (!"none".equals(o.watchFirstScan)) {
            browser.status("Page generator: scanning this page…", "busy");
        }
        Waits.pageReady();
        Scanner.waitUntilStable(driver);
        String now = Urls.clean(driver.getCurrentUrl());
        if (!Urls.key(now).equals(Urls.key(url))) {
            return null;   // moved on while the page was loading: the next step looks again
        }
        String name = pages.isEmpty() && o.name != null ? o.name : Urls.pageName(now);
        Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
        boolean existed = Files.exists(file) && !PageFiles.placeholder(file);
        report.found(now, pages.isEmpty() ? "start" : "you opened it");
        if (!o.noShots) {
            report.shot(driver, now, name);
        }
        String outcome;
        String onPage;
        String kind = "done";
        String fileName = file.getFileName().toString();
        if ("none".equals(o.watchFirstScan)) {
            // --watch-first-scan=none: the page is known, and only what you pick or capture goes into its file
            retries.succeeded(Urls.key(now));
            pages.put(Urls.key(now), new Page(name, file, now));
            seenFields.put(Urls.key(now), new HashSet<>(browser.fields()));
            pendingFields = Set.of();
            String state = existed ? "not scanned, " + fileName + " kept as it is" : o.notScanned();
            report.page(now, name, file, state);
            String line = String.format("[%d] %s -> %s: %s", pages.size(), Urls.relativeTo(now, origin), name, state);
            System.out.println(line);
            browser.status(o.howToAdd() + "page to " + fileName, "info");
            return line;
        }
        try {
            // a page you visit again later only adds what is new
            Capture.Result result = Capture.capture(driver, name, file, ScanRequest.of(o),
                    WritePolicy.of(o).merging(!o.force));
            List<ScannedElement> written = result.elements();
            if (result.rowHint() != null) {
                System.out.println("  " + result.rowHint());
                report.rows(result.rowHint());
            }
            report.dataFrom(file, written);
            if (!result.merged() && !o.print) {
                ownFiles.add(file);
            }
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
            if (!retries.gaveUp(Urls.key(now), e)) {
                // The page changed under the scan (you clicked on): the next step tries again
                System.out.println("  " + Urls.relativeTo(now, origin) + " changed while it was scanned; trying again");
                browser.status("Page generator: the page changed while it was scanned, trying again…", "busy");
                return null;
            }
            failed.add(Urls.key(now));
            String why = Cli.brief(e);
            report.page(now, name, file, "failed: " + why);
            String line = "  " + Urls.relativeTo(now, origin) + ": not saved, the scan failed " + WatchRetries.TRIES + " times (" + why + ")";
            System.out.println(line);
            browser.status("Page generator: this page could not be scanned, see the console", "warn");
            return line;
        }
        retries.succeeded(Urls.key(now));
        pages.put(Urls.key(now), new Page(name, file, now));
        seenFields.put(Urls.key(now), new HashSet<>(browser.fields()));
        pendingFields = Set.of();
        report.page(now, name, file, outcome);
        String line = String.format("[%d] %s -> %s: %s", pages.size(), Urls.relativeTo(now, origin), name, outcome);
        System.out.println(line);
        browser.status("Page generator: " + onPage, kind);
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
        List<String> now = browser.fields();
        Set<String> seen = seenFields.computeIfAbsent(key, k -> new HashSet<>());
        Set<String> fresh = new LinkedHashSet<>(now);
        fresh.removeAll(seen);
        if (fresh.isEmpty()) {
            pendingFields = Set.of();
            return null;
        }
        if (!fresh.equals(pendingFields)) {
            pendingFields = fresh;   // still appearing: look again at the next step
            browser.status("Page generator: new fields found, adding them…", "busy");
            return null;
        }
        pendingFields = Set.of();
        boolean onlyMessages = fresh.stream().allMatch(f -> f.startsWith("m:"));
        String url = Urls.clean(driver.getCurrentUrl());
        return capture(url, onlyMessages ? "Message" : "New fields", pages.get(Urls.key(url)));
    }

    /** Adds the elements the person picked on the page in front (marked by watch.js), then takes the marks off. */
    private String addPicks(WatchPage.Pick picked, Page page) throws IOException {
        String url = Urls.clean(driver.getCurrentUrl());
        try {
            if (!picked.url().isEmpty() && !Urls.key(picked.url()).equals(Urls.key(url))) {
                System.out.println("  pick: the page changed before the picks were added; pick again on " + Urls.relativeTo(url, origin));
                browser.status("Page generator: the page changed, pick again", "warn");
                return null;
            }
            if (page == null) {
                boolean gaveUp = failed.contains(Urls.key(url));
                System.out.println("  pick: " + Urls.relativeTo(url, origin) + (gaveUp ? " could not be scanned, so nothing is added to it"
                        : " isn't scanned yet; pick again when it has loaded"));
                browser.status(gaveUp ? "Page generator: this page could not be scanned, see the console"
                        : "Page generator: this page isn't scanned yet; pick again when it has loaded", "warn");
                return null;
            }
            browser.status("Page generator: adding " + picked.items().size() + " picked element(s)…", "busy");
            Capture.PickOutcome out;
            try {
                out = Capture.addPicked(driver, page.name(), page.file(), ScanRequest.of(o), picked.items(), WritePolicy.of(o));
            } catch (WebDriverException | IllegalArgumentException e) {
                String reason = Cli.brief(e);
                report.state(url, "Pick", "failed: " + reason);
                String line = "  pick on " + Urls.relativeTo(url, origin) + ": not added (" + reason + ")";
                System.out.println(line);
                browser.status("Page generator: could not add the picked elements, see the console", "warn");
                return line;
            }
            captures++;
            elementsAdded += out.added();
            String where = Urls.relativeTo(url, origin);
            out.notes().forEach(n -> System.out.println("  pick on " + where + ": " + n));
            String fileName = page.file().getFileName().toString();
            String what = o.print ? "printed in the console"
                    : out.added() + " added to " + fileName + (out.already() > 0 ? ", " + out.already() + " already there" : "");
            report.state(url, "Pick", what);
            browser.status("Page generator: " + what, out.added() > 0 ? "done" : "info");
            return "  pick on " + where + ": " + what;
        } finally {
            browser.clearPickMarks();
        }
    }

    private String capture(String url, String why, Page page) throws IOException {
        if (page == null && failed.contains(Urls.key(url))) {
            System.out.println("  capture: " + Urls.relativeTo(url, origin) + " could not be scanned, so nothing is added to it");
            browser.status("Page generator: this page could not be scanned, see the console", "warn");
            return null;
        }
        if (page == null) {
            System.out.println("  capture: " + Urls.relativeTo(url, origin) + " isn't scanned yet; try again when it has loaded");
            browser.status("Page generator: this page isn't scanned yet; capture again when it has loaded", "warn");
            return null;
        }
        browser.status("Page generator: adding what is on screen…", "busy");
        seenFields.computeIfAbsent(Urls.key(url), k -> new HashSet<>()).addAll(browser.fields());
        Scanner.waitUntilStable(driver);
        boolean dialog = Scanner.markDialog(driver);
        int added;
        try {
            try {
                added = o.print ? 0 : Capture.addNew(driver, page.name(), page.file(), ScanRequest.of(o).within(dialog ? Scanner.DIALOG_SCOPE : o.scope), WritePolicy.of(o));
            } finally {
                browser.js("document.querySelectorAll('[data-acc-explore]').forEach(e => e.removeAttribute('data-acc-explore'));");
            }
        } catch (WebDriverException e) {
            // The fields seen now are kept as seen (above), so a capture that fails is not repeated by itself
            String reason = Cli.brief(e);
            report.state(url, why, "failed: " + reason);
            String line = "  " + (why.equals("Capture") ? "capture" : why.toLowerCase(Locale.ROOT)) + " on " + Urls.relativeTo(url, origin)
                    + ": not added (" + reason + ")";
            System.out.println(line);
            browser.status("Page generator: could not add what is on screen, see the console", "warn");
            return line;
        }
        captures++;
        elementsAdded += added;
        String what = (dialog ? "a dialog" : "the page as it is now")
                + (added == 0 ? ", nothing new" : ", " + added + " element(s) added to " + page.file().getFileName());
        report.state(url, why, what);
        String line = "  " + (why.equals("Capture") ? "capture" : why.toLowerCase(Locale.ROOT)) + " on " + Urls.relativeTo(url, origin) + ": " + what;
        System.out.println(line);
        String source = dialog ? "the dialog" : why.equals("Capture") ? "the screen"
                : why.equals("Message") ? "the message" : "the new fields";
        browser.status(o.print ? "Page generator: printed in the console"
                : added == 0 ? "Page generator: nothing new in " + source + ", " + page.file().getFileName() + " has it all"
                : "Page generator: added " + added + " element(s) from " + source + " to " + page.file().getFileName(),
                added == 0 ? "info" : "done");
        return line;
    }

    /** The last message shown on the page next to the Capture button. */
    public String lastStatus() {
        return browser.lastStatus();
    }
}
