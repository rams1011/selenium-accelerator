package com.accelerator.discovery.crawl;

import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.Capture;
import com.accelerator.discovery.pagefile.CommonElements;
import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.discovery.pagefile.RecordCompare;
import com.accelerator.discovery.pagefile.SinglePage;
import com.accelerator.discovery.pagefile.UiDiff;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.ScannedElement;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.element.Waits;
import com.accelerator.repository.ObjectRepository;
import com.accelerator.support.Text;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Several pages in one run: {@code --crawl} follows links, {@code --urls} and {@code --sitemap} take a list, and
 * {@code --explore} clicks navigation that isn't a link (buttons, menu items, tabs, router links). Pages that differ
 * only by an id ("/orders/17", "/orders/18") count once. Nothing that signs out, deletes, submits or downloads is
 * followed or clicked.
 */
public final class Crawler {

    private static final String LINKS = """
            const root = arguments[0] ? document.querySelector(arguments[0]) : document;
            return root ? [...root.querySelectorAll('a[href]')].map(a => [a.href,
                (a.innerText || a.getAttribute('aria-label') || a.title || '').trim()]) : null;
            """;

    private Crawler() {
    }

    public static int crawl(WebDriver driver, Options o) throws IOException {
        return crawl(driver, o, Map.of(), true);
    }

    /**
     * Scans the pages in {@code seeds} (from --urls or --sitemap) in order, after the current page if
     * {@code includeCurrent}; follows links from each page with --crawl and clicks through it with --explore.
     * Returns the exit code: 1 when --diff found elements missing, else 0.
     */
    public static int crawl(WebDriver driver, Options o, Map<String, String> seeds, boolean includeCurrent) throws IOException {
        String origin = Urls.origin(driver.getCurrentUrl());
        CrawlReport report = new CrawlReport();
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        // links or clicks away from a start page, by url key: start pages and listed pages are 0
        Map<String, Integer> depths = new java.util.HashMap<>();
        if (includeCurrent) {
            String start = Urls.clean(driver.getCurrentUrl());
            queue.add(start);
            seen.add(Urls.key(start));
            depths.put(Urls.key(start), 0);
            report.found(start, seeds.getOrDefault(start, "start"));
        }
        int otherSites = 0;
        int unsafe = 0;
        // page key -> another record of the same page (/orders/18 next to /orders/17), compared at the end for data
        Map<String, String> otherRecords = new java.util.LinkedHashMap<>();
        Map<String, Path> fileByKey = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> s : seeds.entrySet()) {
            String c = Urls.clean(s.getKey());
            if (!c.startsWith(origin)) {
                otherSites++;
                report.leftOut(c, s.getValue(), "another site");
            } else if (o.leftOut(c) != null) {
                unsafe++;
                report.leftOut(c, s.getValue(), o.leftOut(c));
            } else if (seen.add(Urls.key(c))) {
                queue.add(c);
                depths.put(Urls.key(c), 0);
                report.found(c, s.getValue());
            } else {
                report.leftOut(c, s.getValue(), "same page as one already listed (another id or query)");
                otherRecords.putIfAbsent(Urls.key(c), c);
            }
        }
        List<String> seedList = new ArrayList<>(seeds.keySet());
        if (!seedList.isEmpty()) {
            System.out.printf("%d page(s) to scan%s%s%n", queue.size(),
                    otherSites == 0 ? "" : "; " + otherSites + " url(s) on other sites left out",
                    unsafe == 0 ? "" : "; " + unsafe + " sign-out, delete, download or blocked url(s) left out");
        }
        Explorer explorer = o.explore ? new Explorer(driver, o, origin, queue, seen, report) : null;
        if (explorer != null) {
            explorer.depths.putAll(depths);
            depths = explorer.depths;   // one map: pages found by clicking have a depth too
        }
        Run run = new Run(o, origin, queue, seen, depths, otherRecords, fileByKey, report, explorer);
        if (o.workers > 1) {
            run.parallel(driver);
        } else {
            run.work(driver, false, 1);
        }
        int pages = run.pages;
        boolean outOfTime = run.outOfTime;
        List<String> written = run.written;
        System.out.println();
        System.out.printf("Crawled %d page(s)%s, wrote %d page file(s): %s%n", pages,
                o.workers > 1 ? " with " + o.workers + " browsers" : "", written.size(), written);
        if (explorer != null) {
            System.out.printf("Explored: %d click(s), %d new page(s) found by clicking, %d other state(s) of a page written, "
                    + "%d element(s) added from tabs and dialogs, %d element(s) not clicked as possibly changing data%n",
                    explorer.clicks, explorer.pagesFound, explorer.statesFound, explorer.elementsAdded, explorer.skipped);
        }
        if (outOfTime) {
            System.out.printf("Stopped after %d minute(s) (--max-minutes): %d page(s) not visited%n", o.maxMinutes, queue.size());
        } else if (!queue.isEmpty()) {
            System.out.printf("%d more page(s) not visited (--max-pages %d)%n", queue.size(), o.maxPages);
        }
        if (!o.print && !o.diff) {   // fixing data in the files is writing: not with --diff
            compareRecords(driver, otherRecords, fileByKey, report);
            String shared = written.size() >= 3 ? CommonElements.hint(o.outDir) : null;
            if (shared != null) {
                System.out.println(shared);
            }
        }
        Path reportFile = report.write(o, new ArrayList<>(queue));
        System.out.println("Crawl report: " + reportFile.toAbsolutePath()
                + (o.saveUrls == null ? "" : "; pages saved to " + o.saveUrls.toAbsolutePath()));
        System.out.println("Pages and links: " + reportFile.resolveSibling("crawl-report.html").toAbsolutePath());
        if (o.diff) {
            System.out.println("UI changes: " + reportFile.resolveSibling("ui-diff.md").toAbsolutePath()
                    + (report.missing() == 0 ? "" : " (" + report.missing() + " element(s) missing)"));
            return report.missing() > 0 ? 1 : 0;
        }
        return 0;
    }

    /** --diff: compares the page with its page file (found by url, else by name); writes nothing. */
    private static void diff(WebDriver driver, Options o, String url, String name, Path byName, CrawlReport report)
            throws IOException {
        Path file = UiDiff.fileFor(o.outDir, url, byName);
        if (file == null) {
            System.out.println("  no page file for this page: it is new");
            report.page(url, name, null, "diff: new page, no page file");
            return;
        }
        String pageName = name;
        try {
            UiDiff.Result r = UiDiff.compare(driver, file, ScanRequest.of(o));
            System.out.println("  " + file.getFileName() + ": " + r.summary());
            r.missing().forEach(m -> System.out.println("    missing: " + m));
            r.healed().forEach(m -> System.out.println("    found by a fallback: " + m));
            r.added().forEach(m -> System.out.println("    new: " + m));
            if (r.rowHint() != null) {
                System.out.println("    " + r.rowHint());
                report.rows(r.rowHint());
            }
            report.page(url, pageName, file, "diff: " + r.summary());
            report.diff(pageName, file, r);
        } catch (IllegalArgumentException | WebDriverException e) {
            String why = e instanceof WebDriverException w ? Text.brief(w) : e.getMessage();
            System.out.println("  diff failed: " + why);
            report.page(url, pageName, file, "diff failed: " + why);
        }
    }

    /** The links on the page now open (--follow, default the whole page), as [url, text]; null if --follow matches nothing. */
    @SuppressWarnings("unchecked")
    private static List<List<String>> links(WebDriver driver, Options o) {
        // Links come from --follow (default: the whole page, so menus outside --scope are followed too)
        List<List<String>> links = (List<List<String>>) ((JavascriptExecutor) driver).executeScript(LINKS, o.follow);
        if (links == null) {
            System.out.println("  No element matches --follow \"" + o.follow + "\" on this page: no links followed from it");
        }
        return links;
    }

    private static void followLinks(List<List<String>> links, Options o, String origin, Deque<String> queue,
                                    Set<String> seen, CrawlReport report, String fromUrl, Map<String, String> otherRecords,
                                    Map<String, Integer> depths) {
        int depth = depths.getOrDefault(Urls.key(fromUrl), 0) + 1;
        String how = "link on " + fromUrl;
        for (List<String> pair : links) {
            String c = Urls.clean(pair.get(0));
            if (!c.startsWith("http")) {
                continue;   // mailto:, tel:, javascript:
            }
            if (c.startsWith(origin) && o.leftOut(c) == null) {
                report.edge(fromUrl, c, pair.get(1).isEmpty() ? null : pair.get(1), "link");
            }
            if (!c.startsWith(origin)) {
                report.leftOut(c, how, "another site");
            } else if (o.leftOut(c) != null) {
                report.leftOut(c, how, o.leftOut(c));
            } else if (depth > o.maxDepth) {
                if (!seen.contains(Urls.key(c))) {
                    report.leftOut(c, how, "deeper than --max-depth " + o.maxDepth);
                }
            } else if (seen.add(Urls.key(c))) {
                queue.add(c);
                depths.put(Urls.key(c), depth);
                report.found(c, how);
            } else {
                otherRecords.putIfAbsent(Urls.key(c), c);
            }
        }
    }

    /**
     * Opens one other record of each page written (/orders/18 after /orders/17) and fixes elements named after text
     * that changed between the two (see {@link RecordCompare}).
     */
    private static void compareRecords(WebDriver driver, Map<String, String> otherRecords, Map<String, Path> fileByKey,
                                       CrawlReport report) {
        for (Map.Entry<String, String> other : otherRecords.entrySet()) {
            Path file = fileByKey.get(other.getKey());
            if (file == null || other.getValue().equals(driver.getCurrentUrl())) {
                continue;
            }
            try {
                System.out.println();
                System.out.println("Comparing with another record: " + other.getValue());
                open(driver, other.getValue());
                Scanner.waitUntilStable(driver);
                List<RecordCompare.Change> changes = RecordCompare.check(driver, file);
                for (RecordCompare.Change c : changes) {
                    report.changesPerRecord(file, c);
                }
                System.out.println("  " + (changes.isEmpty() ? "no data in the element names of " : changes.size()
                        + " element(s) named after data fixed in ") + file.getFileName());
            } catch (IOException | RuntimeException e) {
                System.out.println("  could not compare: " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------------------ the pages, by one or more browsers

    /**
     * The pages of one crawl and who visits them. With {@code --workers n} each of n browsers takes the next page
     * from the queue; the first browser is the one the crawl started in, the others get its cookies and storage
     * (so they are signed in too). The queue, the pages seen and the report are shared under this object's lock;
     * a page file is written by one browser at a time.
     */
    private static final class Run {
        final Options o;
        final String origin;
        final Deque<String> queue;
        final Set<String> seen;
        final Map<String, Integer> depths;
        final Map<String, String> otherRecords;
        final Map<String, Path> fileByKey;
        final CrawlReport report;
        final Explorer explorer;
        final List<String> written = new ArrayList<>();
        final Map<Path, Object> fileLocks = new java.util.concurrent.ConcurrentHashMap<>();
        final long deadline;
        int pages;
        int inFlight;
        boolean outOfTime;
        boolean stopped;
        Exception failure;

        Run(Options o, String origin, Deque<String> queue, Set<String> seen, Map<String, Integer> depths,
            Map<String, String> otherRecords, Map<String, Path> fileByKey, CrawlReport report, Explorer explorer) {
            this.o = o;
            this.origin = origin;
            this.queue = queue;
            this.seen = seen;
            this.depths = depths;
            this.otherRecords = otherRecords;
            this.fileByKey = fileByKey;
            this.report = report;
            this.explorer = explorer;
            this.deadline = o.maxMinutes == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + o.maxMinutes * 60_000L;
        }

        /** The next page to visit and its number, or null when the crawl is over. Waits while others may add pages. */
        private synchronized Object[] next() throws InterruptedException {
            while (true) {
                if (stopped || pages >= o.maxPages) {
                    return null;
                }
                if (System.currentTimeMillis() > deadline) {
                    outOfTime = true;
                    stopped = true;
                    notifyAll();
                    return null;
                }
                String url = queue.poll();
                if (url != null) {
                    inFlight++;
                    return new Object[]{url, ++pages};
                }
                if (inFlight == 0) {
                    stopped = true;   // nothing queued and nobody can add more
                    notifyAll();
                    return null;
                }
                wait(500);
            }
        }

        private synchronized void finished() {
            inFlight--;
            notifyAll();
        }

        /** Visits pages with this browser until the crawl is over. {@code buffered}: its output comes a page at a time. */
        void work(WebDriver driver, boolean buffered, int browser) throws IOException {
            while (true) {
                Object[] next;
                try {
                    next = next();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (next == null) {
                    return;
                }
                try {
                    visit(driver, (String) next[0], (Integer) next[1], browser);
                } catch (IOException | RuntimeException e) {
                    synchronized (this) {
                        if (failure == null) {
                            failure = e;
                        }
                        stopped = true;
                    }
                    if (e instanceof IOException io) {
                        throw io;
                    }
                    throw (RuntimeException) e;
                } finally {
                    if (buffered) {
                        PageOutput.release();
                    }
                    finished();
                }
            }
        }

        /** --workers n: this browser and n-1 more, each in its own thread. */
        void parallel(WebDriver main) throws IOException {
            Session session = Session.of(main);
            PageOutput.install();
            List<Thread> threads = new ArrayList<>();
            try {
                for (int w = 2; w <= o.workers; w++) {
                    int worker = w;
                    Thread t = new Thread(() -> {
                        PageOutput.buffer();
                        try {
                            com.accelerator.driver.DriverManager.start();
                            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
                            session.copyTo(d);
                            work(d, true, worker);
                        } catch (Exception e) {
                            PageOutput.release();
                            System.out.println("Browser " + worker + " stopped: " + Text.brief(e));
                            synchronized (this) {
                                if (failure == null && !(e instanceof WebDriverException)) {
                                    failure = e;
                                }
                            }
                        } finally {
                            PageOutput.release();
                            com.accelerator.driver.DriverManager.quit();
                        }
                    }, "crawl-browser-" + w);
                    t.start();
                    threads.add(t);
                }
                PageOutput.buffer();
                try {
                    work(main, true, 1);
                } catch (IOException | RuntimeException e) {
                    // recorded in failure; the others stop at their next page
                }
                for (Thread t : threads) {
                    try {
                        t.join();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            } finally {
                PageOutput.release();
                PageOutput.uninstall();
            }
            if (failure instanceof IOException io) {
                throw io;
            }
            if (failure instanceof RuntimeException re) {
                throw re;
            }
        }

        /** One page: open it, write (or diff) its page file, follow its links, explore it. */
        private void visit(WebDriver driver, String url, int pageNo, int browser) throws IOException {
            if (!url.equals(Urls.clean(driver.getCurrentUrl()))) {
                pause(o.delayMs);
                System.out.println();
                System.out.println("Opening " + url);
                open(driver, url);
            }
            String name = pageNo == 1 && o.name != null ? o.name : PageFiles.nameFor(o.outDir, url);
            System.out.printf("%n[%d/%d%s] %s -> %s%n", pageNo, o.maxPages, o.workers > 1 ? ", browser " + browser : "", url, name);
            Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
            boolean pageWritten = false;
            if (!o.noShots) {
                report.shot(driver, url, name);
            }
            // two pages with the same name (and so the same file) are written one after the other, as in one browser
            synchronized (fileLocks.computeIfAbsent(file.toAbsolutePath().normalize(), k -> new Object())) {
                if (o.diff) {
                    diff(driver, o, url, name, file, report);
                } else if (Files.exists(file) && !o.merge && !o.force && !o.print) {
                    System.out.println("Skipped '" + name + "': " + file + " exists (use --merge or --force)");
                    report.page(url, name, file, "skipped: the file exists (--merge or --force)");
                } else {
                    try {
                        boolean existed = Files.exists(file);
                        Capture.Result result = SinglePage.write(driver, o, name, file);
                        List<ScannedElement> elements = result.elements();
                        report.rows(result.rowHint());
                        report.dataFrom(file, elements);
                        synchronized (this) {
                            fileByKey.putIfAbsent(Urls.key(url), file);
                            otherRecords.remove(Urls.key(url), url);
                            written.add(name);
                        }
                        int count = elements.size();
                        pageWritten = true;
                        report.page(url, name, file, o.print ? "printed, " + count + " element(s)"
                                : existed && o.merge ? (count == 0 ? "merged: nothing new" : "merged: " + count + " new element(s)")
                                : "written: " + count + " element(s)");
                    } catch (IllegalArgumentException e) {
                        if (!String.valueOf(e.getMessage()).startsWith("Scope element not found")) {
                            throw e;
                        }
                        // One page without the --scope container shouldn't end the whole crawl.
                        System.out.println("Skipped '" + name + "': it has no " + o.scope
                                + " (--scope); its links are still followed");
                        report.page(url, name, file, "skipped: no " + o.scope + " (--scope) on the page");
                    } catch (WebDriverException e) {
                        // A page the scanner can't read (a script on it broke the scan) shouldn't end the whole crawl
                        String why = Text.brief(e);
                        System.out.println("Failed '" + name + "': the scan did not run (" + why + "); its links are still followed");
                        report.page(url, name, file, "failed: " + why);
                    }
                }
            }
            if (o.crawl) {
                List<List<String>> links = links(driver, o);
                if (links != null) {
                    synchronized (this) {
                        followLinks(links, o, origin, queue, seen, report, url, otherRecords, depths);
                        notifyAll();   // browsers waiting for pages
                    }
                }
            }
            if (explorer != null) {
                explorer.explore(url, name, file, pageWritten || (o.merge && Files.exists(file)));
            }
        }
    }

    /** The first browser's sign-in, for the others: its cookies, localStorage and sessionStorage on the site. */
    private record Session(String url, java.util.Set<org.openqa.selenium.Cookie> cookies, Object local, Object session) {

        private static final String STORAGE = "return Object.fromEntries(Object.keys(%1$s).map(k => [k, %1$s.getItem(k)]));";

        static Session of(WebDriver driver) {
            JavascriptExecutor js = (JavascriptExecutor) driver;
            Object local = null;
            Object session = null;
            try {
                local = js.executeScript(STORAGE.formatted("localStorage"));
                session = js.executeScript(STORAGE.formatted("sessionStorage"));
            } catch (WebDriverException e) {
                // no storage on this page: cookies only
            }
            return new Session(driver.getCurrentUrl(), driver.manage().getCookies(), local, session);
        }

        void copyTo(WebDriver driver) {
            driver.get(url);
            for (org.openqa.selenium.Cookie c : cookies) {
                try {
                    driver.manage().addCookie(c);
                } catch (WebDriverException e) {
                    // a cookie for another path or domain: the browser refuses it
                }
            }
            String set = "const [l, s] = arguments;"
                    + " if (l) Object.entries(l).forEach(([k, v]) => localStorage.setItem(k, v));"
                    + " if (s) Object.entries(s).forEach(([k, v]) => sessionStorage.setItem(k, v));";
            try {
                ((JavascriptExecutor) driver).executeScript(set, local, session);
            } catch (WebDriverException e) {
                // no storage here: cookies only
            }
        }
    }

    /**
     * With several browsers, what each prints while visiting a page is kept until the page is done, so the console
     * shows one page at a time instead of lines from several pages mixed.
     */
    static final class PageOutput extends java.io.OutputStream {
        private static final ThreadLocal<java.io.ByteArrayOutputStream> BUFFER = new ThreadLocal<>();
        private static java.io.PrintStream original;

        static synchronized void install() {
            if (original == null) {
                original = System.out;
                System.setOut(new java.io.PrintStream(new PageOutput(), true, java.nio.charset.StandardCharsets.UTF_8));
            }
        }

        static synchronized void uninstall() {
            if (original != null) {
                System.setOut(original);
                original = null;
            }
        }

        /** This thread's output is kept until {@link #release()}. */
        static void buffer() {
            BUFFER.set(new java.io.ByteArrayOutputStream());
        }

        /** Prints what this thread kept, in one piece. */
        static void release() {
            java.io.ByteArrayOutputStream b = BUFFER.get();
            java.io.PrintStream out = original;
            if (b != null && b.size() > 0 && out != null) {
                synchronized (PageOutput.class) {
                    out.print(b.toString(java.nio.charset.StandardCharsets.UTF_8));
                    out.flush();
                }
                b.reset();
            }
        }

        @Override
        public void write(int c) {
            java.io.ByteArrayOutputStream b = BUFFER.get();
            if (b != null) {
                b.write(c);
            } else {
                synchronized (PageOutput.class) {
                    original.write(c);
                }
            }
        }

        @Override
        public void write(byte[] bytes, int off, int len) {
            java.io.ByteArrayOutputStream b = BUFFER.get();
            if (b != null) {
                b.write(bytes, off, len);
            } else {
                synchronized (PageOutput.class) {
                    original.write(bytes, off, len);
                }
            }
        }
    }

    // ------------------------------------------------------------------ urls

    /** --delay: waits before the next page, so a crawl doesn't load a shared environment. */
    private static void pause(int ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Opens {@code url} and waits until the page has settled. */
    static void open(WebDriver driver, String url) {
        driver.get(url);
        Waits.pageReady();
        Scanner.waitUntilStable(driver);
    }
}
