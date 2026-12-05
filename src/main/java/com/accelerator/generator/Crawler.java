package com.accelerator.generator;

import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.core.Waits;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Several pages in one run: {@code --crawl} follows links, {@code --urls} and {@code --sitemap} take a list, and
 * {@code --explore} clicks navigation that isn't a link (buttons, menu items, tabs, router links). Pages that differ
 * only by an id ("/orders/17", "/orders/18") count once. Nothing that signs out, deletes, submits or downloads is
 * followed or clicked.
 */
final class Crawler {

    static final Pattern ID = Pattern.compile("\\d+|[0-9a-fA-F-]{16,}|[A-Z]{2,}-\\d[\\d-]*");
    static final Pattern SKIP = Pattern.compile(
            "(?i)(log-?out|sign-?out|logoff|delete|remove|destroy|unsubscribe|\\.(pdf|zip|csv|xlsx?|docx?|png|jpe?g|gif|svg)$)");
    private static final String LINKS = """
            const root = arguments[0] ? document.querySelector(arguments[0]) : document;
            return root ? [...root.querySelectorAll('a[href]')].map(a => a.href) : null;
            """;

    /** Words that mark a click as one that could change data or end the session: never clicked by --explore. */
    static final String DESTRUCTIVE = "delete|remove|destroy|erase|discard|submit|save|send|pay|purchase|buy|checkout"
            + "|place order|confirm|approve|reject|decline|sign ?out|log ?out|logout|signout|unsubscribe|reset|clear all"
            + "|archive|deactivate|disable|close account|withdraw|cancel (request|order|booking|trip)|upload|import|export|download|print";

    /**
     * Visible elements that may navigate or reveal content, other than links with an href (those are followed as
     * links). Returns [{path, label, skip}] or null if the --follow container is missing.
     */
    private static final String CANDIDATES = """
            const [rootSel, extraSkip, destructive] = arguments;
            const root = rootSel ? document.querySelector(rootSel) : document;
            if (!root) return null;
            const deny = new RegExp('\\\\b(' + destructive + (extraSkip ? '|' + extraSkip : '') + ')\\\\b', 'i');
            const sel = 'button, [role=button], [role=link], [role=menuitem], [role=tab], [routerlink], '
              + '[ng-reflect-router-link], [data-href], [data-route], a:not([href]), summary, [onclick]';
            const visible = e => { const r = e.getBoundingClientRect();
              return r.width > 0 && r.height > 0 && getComputedStyle(e).visibility !== 'hidden'; };
            function path(e) {
              const parts = [];
              while (e && e.nodeType === 1 && e !== document.documentElement) {
                if (e.id && !/\\d{3,}|[0-9a-f]{8,}/i.test(e.id)) { parts.unshift('#' + CSS.escape(e.id)); break; }
                const p = e.parentElement;
                const same = p ? [...p.children].filter(c => c.tagName === e.tagName) : [];
                parts.unshift(e.tagName.toLowerCase() + (same.length > 1 ? ':nth-of-type(' + (same.indexOf(e) + 1) + ')' : ''));
                e = p;
              }
              return parts.join(' > ');
            }
            const all = [...root.querySelectorAll(sel)].filter(visible);
            const out = [], seen = new Set();
            for (const e of all) {
              if (e.disabled || e.getAttribute('aria-disabled') === 'true') continue;
              if (e.closest('a[href]')) continue;                                 // followed as a link
              if (all.some(o => o !== e && o.contains(e))) continue;             // keep the outer clickable
              const type = (e.getAttribute('type') || '').toLowerCase();
              if (e.tagName === 'BUTTON' && e.form && (type === '' || type === 'submit')) continue;   // submits a form
              if (e.tagName === 'INPUT') continue;
              const label = (e.getAttribute('aria-label') || e.innerText || e.title || '').trim().replace(/\\s+/g, ' ').slice(0, 60);
              const hay = label + ' ' + (e.id || '') + ' ' + (e.getAttribute('class') || '') + ' ' + (e.getAttribute('data-route') || '');
              const p = path(e);
              if (seen.has(p)) continue;
              seen.add(p);
              out.push({ path: p, label: label || p, skip: deny.test(hay) });
            }
            return out;
            """;

    /** Something that tells whether the page changed: visible fields and controls, and the amount of text. */
    private static final String SIGNATURE = """
            const v = e => { const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; };
            const n = [...document.querySelectorAll('input, select, textarea, button, a, [role=tab], [role=button]')].filter(v).length;
            return n + ':' + Math.round(document.body.innerText.length / 20);
            """;

    /** Marks the open dialog so the scanner can be scoped to it; returns true if one is open. */
    static final String MARK_DIALOG = """
            document.querySelectorAll('[data-acc-explore]').forEach(e => e.removeAttribute('data-acc-explore'));
            const open = [...document.querySelectorAll(arguments[0])].filter(e => {
              const r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; });
            if (!open.length) return false;
            open[open.length - 1].setAttribute('data-acc-explore', '1');
            return true;
            """;

    private Crawler() {
    }

    static void crawl(WebDriver driver, PageGenerator.Options o) throws IOException {
        crawl(driver, o, Map.of(), true);
    }

    /**
     * Scans the pages in {@code seeds} (from --urls or --sitemap) in order, after the current page if
     * {@code includeCurrent}; follows links from each page with --crawl and clicks through it with --explore.
     */
    static void crawl(WebDriver driver, PageGenerator.Options o, Map<String, String> seeds, boolean includeCurrent) throws IOException {
        String origin = origin(driver.getCurrentUrl());
        CrawlReport report = new CrawlReport();
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        if (includeCurrent) {
            String start = clean(driver.getCurrentUrl());
            queue.add(start);
            seen.add(key(start));
            report.found(start, seeds.getOrDefault(start, "start"));
        }
        int otherSites = 0;
        int unsafe = 0;
        // page key -> another record of the same page (/orders/18 next to /orders/17), compared at the end for data
        Map<String, String> otherRecords = new java.util.LinkedHashMap<>();
        Map<String, Path> fileByKey = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, String> s : seeds.entrySet()) {
            String c = clean(s.getKey());
            if (!c.startsWith(origin)) {
                otherSites++;
                report.leftOut(c, s.getValue(), "another site");
            } else if (SKIP.matcher(c).find()) {
                unsafe++;
                report.leftOut(c, s.getValue(), "sign-out, delete or download");
            } else if (seen.add(key(c))) {
                queue.add(c);
                report.found(c, s.getValue());
            } else {
                report.leftOut(c, s.getValue(), "same page as one already listed (another id or query)");
                otherRecords.putIfAbsent(key(c), c);
            }
        }
        List<String> seedList = new ArrayList<>(seeds.keySet());
        if (!seedList.isEmpty()) {
            System.out.printf("%d page(s) to scan%s%s%n", queue.size(),
                    otherSites == 0 ? "" : "; " + otherSites + " url(s) on other sites left out",
                    unsafe == 0 ? "" : "; " + unsafe + " sign-out, delete or download url(s) left out");
        }
        Explorer explorer = o.explore ? new Explorer(driver, o, origin, queue, seen, report) : null;
        List<String> written = new ArrayList<>();
        int pages = 0;
        while (!queue.isEmpty() && pages < o.maxPages) {
            String url = queue.poll();
            if (!url.equals(clean(driver.getCurrentUrl()))) {
                System.out.println();
                System.out.println("Opening " + url);
                open(driver, url);
            }
            pages++;
            String name = pages == 1 && o.name != null ? o.name : pageName(url);
            System.out.printf("%n[%d/%d] %s -> %s%n", pages, o.maxPages, url, name);
            Path file = o.outDir.resolve(ObjectRepository.fileName(name) + ".yaml");
            boolean pageWritten = false;
            if (Files.exists(file) && !o.merge && !o.force && !o.print) {
                System.out.println("Skipped '" + name + "': " + file + " exists (use --merge or --force)");
                report.page(url, name, file, "skipped: the file exists (--merge or --force)");
            } else {
                try {
                    boolean existed = Files.exists(file);
                    List<PageGenerator.Element> elements = PageGenerator.writePage(driver, o, name, file);
                    report.dataFrom(file, elements);
                    fileByKey.putIfAbsent(key(url), file);
                    otherRecords.remove(key(url), url);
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
                    String why = PageGenerator.brief(e);
                    System.out.println("Failed '" + name + "': the scan did not run (" + why + "); its links are still followed");
                    report.page(url, name, file, "failed: " + why);
                }
            }
            if (o.crawl) {
                followLinks(driver, o, origin, queue, seen, report, url, otherRecords);
            }
            if (explorer != null) {
                explorer.explore(url, name, file, pageWritten || (o.merge && Files.exists(file)));
            }
        }
        System.out.println();
        System.out.printf("Crawled %d page(s), wrote %d page file(s): %s%n", pages, written.size(), written);
        if (explorer != null) {
            System.out.printf("Explored: %d click(s), %d new page(s) found by clicking, %d element(s) added from tabs and dialogs, "
                    + "%d element(s) not clicked as possibly changing data%n", explorer.clicks, explorer.pagesFound,
                    explorer.elementsAdded, explorer.skipped);
        }
        if (!queue.isEmpty()) {
            System.out.printf("%d more page(s) not visited (--max-pages %d)%n", queue.size(), o.maxPages);
        }
        if (!o.print) {
            compareRecords(driver, otherRecords, fileByKey, report);
        }
        Path reportFile = report.write(o, new ArrayList<>(queue));
        System.out.println("Crawl report: " + reportFile.toAbsolutePath()
                + (o.saveUrls == null ? "" : "; pages saved to " + o.saveUrls.toAbsolutePath()));
    }

    private static void followLinks(WebDriver driver, PageGenerator.Options o, String origin, Deque<String> queue,
                                    Set<String> seen, CrawlReport report, String fromUrl, Map<String, String> otherRecords) {
        @SuppressWarnings("unchecked")
        // Links come from --follow (default: the whole page, so menus outside --scope are followed too)
        List<String> links = (List<String>) ((JavascriptExecutor) driver).executeScript(LINKS, o.follow);
        if (links == null) {
            System.out.println("  No element matches --follow \"" + o.follow + "\" on this page: no links followed from it");
            return;
        }
        String how = "link on " + fromUrl;
        for (String link : links) {
            String c = clean(link);
            if (!c.startsWith("http")) {
                continue;   // mailto:, tel:, javascript:
            }
            if (!c.startsWith(origin)) {
                report.leftOut(c, how, "another site");
            } else if (SKIP.matcher(c).find()) {
                report.leftOut(c, how, "sign-out, delete or download");
            } else if (seen.add(key(c))) {
                queue.add(c);
                report.found(c, how);
            } else {
                otherRecords.putIfAbsent(key(c), c);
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
                PageGenerator.waitUntilStable(driver);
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

    // ------------------------------------------------------------------ --explore

    /** Clicks through a page to find pages and states that links don't lead to. */
    private static final class Explorer {
        final WebDriver driver;
        final PageGenerator.Options o;
        final String origin;
        final Deque<String> queue;
        final Set<String> seen;
        /** Clicks that navigated on an earlier page (a shared menu): not clicked again on every page. */
        final Set<String> knownNavigation = new HashSet<>();
        final Set<String> reportedSkips = new HashSet<>();
        int clicks;
        int pagesFound;
        int elementsAdded;
        int skipped;

        final CrawlReport report;

        Explorer(WebDriver driver, PageGenerator.Options o, String origin, Deque<String> queue, Set<String> seen,
                 CrawlReport report) {
            this.report = report;
            this.driver = driver;
            this.o = o;
            this.origin = origin;
            this.queue = queue;
            this.seen = seen;
        }

        @SuppressWarnings("unchecked")
        void explore(String pageUrl, String name, Path file, boolean mayMerge) throws IOException {
            JavascriptExecutor js = (JavascriptExecutor) driver;
            List<Map<String, Object>> candidates = (List<Map<String, Object>>) js.executeScript(CANDIDATES, o.follow,
                    o.exploreSkip, DESTRUCTIVE);
            if (candidates == null) {
                System.out.println("  explore: no element matches --follow \"" + o.follow + "\" on this page");
                return;
            }
            String baseline = String.valueOf(js.executeScript(SIGNATURE));
            int done = 0;
            for (Map<String, Object> c : candidates) {
                String path = String.valueOf(c.get("path"));
                String label = String.valueOf(c.get("label"));
                if (Boolean.TRUE.equals(c.get("skip"))) {
                    if (reportedSkips.add(label)) {   // a shared "Sign out" is reported once, not on every page
                        skipped++;
                        System.out.println("  explore: not clicking '" + label + "' (could change data or sign out)");
                        report.notClicked(pageUrl, label);
                    }
                    continue;
                }
                if (knownNavigation.contains(path + "|" + label)) {
                    continue;
                }
                if (done >= o.exploreClicks) {
                    System.out.printf("  explore: stopped after %d click(s) on this page (--explore-clicks)%n", done);
                    break;
                }
                done++;
                try {
                    exploreOne(pageUrl, name, file, mayMerge, path, label, baseline);
                } catch (WebDriverException e) {
                    System.out.println("  explore: '" + label + "' could not be tried: " + PageGenerator.brief(e));
                    reset(pageUrl);
                }
            }
        }

        private void exploreOne(String pageUrl, String name, Path file, boolean mayMerge, String path, String label,
                                String baseline) throws IOException {
            JavascriptExecutor js = (JavascriptExecutor) driver;
            if (!clean(driver.getCurrentUrl()).equals(pageUrl)) {
                reset(pageUrl);
            }
            List<WebElement> found = driver.findElements(org.openqa.selenium.By.cssSelector(path));
            if (found.isEmpty() || !found.get(0).isDisplayed()) {
                return;   // only there in another state of the page
            }
            clicks++;
            try {
                found.get(0).click();
            } catch (ElementClickInterceptedException e) {
                js.executeScript("arguments[0].click();", found.get(0));
            }
            Waits.pageReady();
            String after = clean(driver.getCurrentUrl());
            if (!after.equals(pageUrl) && !key(after).equals(key(pageUrl))) {
                knownNavigation.add(path + "|" + label);
                if (after.startsWith(origin) && !SKIP.matcher(after).find() && seen.add(key(after))) {
                    queue.add(after);
                    pagesFound++;
                    report.found(after, "click on '" + label + "' on " + pageUrl);
                    System.out.println("  explore: '" + label + "' -> new page " + after);
                } else if (!after.startsWith(origin)) {
                    report.leftOut(after, "click on '" + label + "' on " + pageUrl, "another site");
                }
                back(pageUrl);
                return;
            }
            // Same page: a dialog, a tab, an expanded section? Add what is new to this page's file.
            boolean dialog = markDialog(driver);
            boolean changed = dialog || !String.valueOf(js.executeScript(SIGNATURE)).equals(baseline);
            if (changed && mayMerge && !o.print) {
                PageGenerator.waitUntilStable(driver);
                int added = mergeState(driver, o, name, file, dialog ? "[data-acc-explore]" : o.scope);
                elementsAdded += added;
                String what = (dialog ? "a dialog" : "new content on the page")
                        + (added == 0 ? ", nothing new" : ", " + added + " element(s) added to " + file.getFileName());
                System.out.println("  explore: '" + label + "' -> " + what);
                report.state(pageUrl, label, what);
            }
            if (changed) {
                reset(pageUrl);
            }
        }

        private void back(String pageUrl) {
            try {
                driver.navigate().back();
                Waits.pageReady();
            } catch (WebDriverException ignored) {
                // fall through to reset
            }
            if (!clean(driver.getCurrentUrl()).equals(pageUrl)) {
                reset(pageUrl);
            }
        }

        private void reset(String pageUrl) {
            open(driver, pageUrl);
        }
    }

    /** Marks the open dialog (if any) with data-acc-explore, for scanning only inside it. */
    static boolean markDialog(WebDriver driver) {
        return Boolean.TRUE.equals(((JavascriptExecutor) driver).executeScript(MARK_DIALOG,
                com.accelerator.components.Modal.DIALOGS.toString().replaceFirst("^By\\.cssSelector: ", "")));
    }

    /** Adds the elements inside {@code scope} (null: the whole page) that aren't in the page file yet. */
    static int mergeState(WebDriver driver, PageGenerator.Options o, String name, Path file, String scope) throws IOException {
        String oldScope = o.scope;
        boolean oldMerge = o.merge;
        boolean oldQuiet = o.quiet;
        try {
            o.scope = scope;
            o.merge = true;
            o.quiet = true;
            return PageGenerator.writePage(driver, o, name, file).size();
        } catch (IllegalArgumentException e) {
            return 0;   // the scope isn't there in this state
        } finally {
            o.scope = oldScope;
            o.merge = oldMerge;
            o.quiet = oldQuiet;
        }
    }

    // ------------------------------------------------------------------ urls

    private static void open(WebDriver driver, String url) {
        driver.get(url);
        Waits.pageReady();
        PageGenerator.waitUntilStable(driver);
    }

    /** Without the #fragment, unless it is a client-side route ("#/orders", "#!/orders"). */
    static String clean(String url) {
        int hash = url.indexOf('#');
        if (hash < 0) {
            return url;
        }
        String fragment = url.substring(hash + 1);
        return fragment.startsWith("/") || fragment.startsWith("!/") ? url : url.substring(0, hash);
    }

    /** The path a page is known by: the hash route if the app uses one, else the url path. */
    private static String routePath(String url) {
        String c = clean(url);
        int hash = c.indexOf('#');
        if (hash >= 0) {
            return c.substring(hash + 1).replaceFirst("^!", "").replaceAll("\\?.*$", "");
        }
        return URI.create(c).getPath();
    }

    /** "/trips/new" -> "Trips New", "/orders/17" -> "Orders Details", "/" -> "Home", "/#/settings" -> "Settings". */
    static String pageName(String url) {
        List<String> parts = Arrays.stream(routePath(url).split("/")).filter(s -> !s.isBlank())
                .map(s -> s.replaceAll("\\.(html?|aspx?|php|jsp)$", ""))
                .map(s -> ID.matcher(s).matches() ? "details" : s)
                .filter(s -> !s.equalsIgnoreCase("index"))
                .toList();
        if (parts.isEmpty()) {
            return "Home";
        }
        return parts.stream().flatMap(p -> Arrays.stream(p.split("[-_\\s]+")))
                .filter(w -> !w.isEmpty())
                .map(w -> Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(Locale.ROOT))
                .collect(Collectors.joining(" "));
    }

    /** Pages that differ only by ids or the query string are the same page; hash routes count. */
    static String key(String url) {
        String c = clean(url);
        int hash = c.indexOf('#');
        String path = URI.create(hash < 0 ? c : c.substring(0, hash)).getPath();
        String route = hash < 0 ? "" : "#" + routePath(c);
        return Arrays.stream((path + route).split("/")).map(s -> ID.matcher(s).matches() ? "{id}" : s)
                .collect(Collectors.joining("/"));
    }

    static String origin(String url) {
        URI u = URI.create(url);
        return u.getScheme() + "://" + u.getRawAuthority();
    }
}
