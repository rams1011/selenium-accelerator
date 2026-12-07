package com.accelerator.generator;

import com.accelerator.repository.ObjectRepository;
import com.accelerator.core.Waits;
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
final class Crawler {

    private static final String LINKS = """
            const root = arguments[0] ? document.querySelector(arguments[0]) : document;
            return root ? [...root.querySelectorAll('a[href]')].map(a => [a.href,
                (a.innerText || a.getAttribute('aria-label') || a.title || '').trim()]) : null;
            """;

    private Crawler() {
    }

    static int crawl(WebDriver driver, Options o) throws IOException {
        return crawl(driver, o, Map.of(), true);
    }

    /**
     * Scans the pages in {@code seeds} (from --urls or --sitemap) in order, after the current page if
     * {@code includeCurrent}; follows links from each page with --crawl and clicks through it with --explore.
     * Returns the exit code: 1 when --diff found elements missing, else 0.
     */
    static int crawl(WebDriver driver, Options o, Map<String, String> seeds, boolean includeCurrent) throws IOException {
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
        List<String> written = new ArrayList<>();
        int pages = 0;
        long deadline = o.maxMinutes == 0 ? Long.MAX_VALUE : System.currentTimeMillis() + o.maxMinutes * 60_000L;
        boolean outOfTime = false;
        while (!queue.isEmpty() && pages < o.maxPages) {
            if (System.currentTimeMillis() > deadline) {
                outOfTime = true;
                break;
            }
            String url = queue.poll();
            if (!url.equals(Urls.clean(driver.getCurrentUrl()))) {
                pause(o.delayMs);
                System.out.println();
                System.out.println("Opening " + url);
                open(driver, url);
            }
            pages++;
            String name = pages == 1 && o.name != null ? o.name : Urls.pageName(url);
            System.out.printf("%n[%d/%d] %s -> %s%n", pages, o.maxPages, url, name);
            Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
            boolean pageWritten = false;
            if (!o.noShots) {
                report.shot(driver, url, name);
            }
            if (o.diff) {
                diff(driver, o, url, name, file, report);
            } else if (Files.exists(file) && !o.merge && !o.force && !o.print) {
                System.out.println("Skipped '" + name + "': " + file + " exists (use --merge or --force)");
                report.page(url, name, file, "skipped: the file exists (--merge or --force)");
            } else {
                try {
                    boolean existed = Files.exists(file);
                    List<ScannedElement> elements = SinglePage.write(driver, o, name, file);
                    report.dataFrom(file, elements);
                    fileByKey.putIfAbsent(Urls.key(url), file);
                    otherRecords.remove(Urls.key(url), url);
                    int count = elements.size();
                    written.add(name);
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
                    String why = Cli.brief(e);
                    System.out.println("Failed '" + name + "': the scan did not run (" + why + "); its links are still followed");
                    report.page(url, name, file, "failed: " + why);
                }
            }
            if (o.crawl) {
                followLinks(driver, o, origin, queue, seen, report, url, otherRecords, depths);
            }
            if (explorer != null) {
                explorer.explore(url, name, file, pageWritten || (o.merge && Files.exists(file)));
            }
        }
        System.out.println();
        System.out.printf("Crawled %d page(s), wrote %d page file(s): %s%n", pages, written.size(), written);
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
            report.page(url, pageName, file, "diff: " + r.summary());
            report.diff(pageName, file, r);
        } catch (IllegalArgumentException | WebDriverException e) {
            String why = e instanceof WebDriverException w ? Cli.brief(w) : e.getMessage();
            System.out.println("  diff failed: " + why);
            report.page(url, pageName, file, "diff failed: " + why);
        }
    }

    private static void followLinks(WebDriver driver, Options o, String origin, Deque<String> queue,
                                    Set<String> seen, CrawlReport report, String fromUrl, Map<String, String> otherRecords,
                                    Map<String, Integer> depths) {
        int depth = depths.getOrDefault(Urls.key(fromUrl), 0) + 1;
        @SuppressWarnings("unchecked")
        // Links come from --follow (default: the whole page, so menus outside --scope are followed too)
        List<List<String>> links = (List<List<String>>) ((JavascriptExecutor) driver).executeScript(LINKS, o.follow);
        if (links == null) {
            System.out.println("  No element matches --follow \"" + o.follow + "\" on this page: no links followed from it");
            return;
        }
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
                    report.data(file, "'" + c.element() + "'" + (c.renamed().equals(c.element()) ? "" : " renamed to '" + c.renamed() + "'")
                            + ": its text changes from record to record (" + c.oldText() + " / " + c.newText() + "), so it is no longer found by it");
                }
                System.out.println("  " + (changes.isEmpty() ? "no data in the element names of " : changes.size()
                        + " element(s) named after data fixed in ") + file.getFileName());
            } catch (IOException | RuntimeException e) {
                System.out.println("  could not compare: " + e.getMessage());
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
