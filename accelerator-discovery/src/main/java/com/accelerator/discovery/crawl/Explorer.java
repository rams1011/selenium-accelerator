package com.accelerator.discovery.crawl;

import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.Capture;
import com.accelerator.discovery.pagefile.WritePolicy;
import com.accelerator.discovery.scan.PageState;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.element.Waits;
import com.accelerator.repository.ObjectRepository;
import com.accelerator.support.Text;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Clicks through a page to find pages and states that links don't lead to. */
final class Explorer {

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

    final WebDriver driver;
    final Options o;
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
    /** Other states of a page found by clicking (a wizard's steps), each written to a page file of its own. */
    int statesFound;
    /** How many links or clicks away from a start page each page is (by url key); set by the crawler. */
    final Map<String, Integer> depths = new java.util.HashMap<>();
    /** Url key + structure hash of the states already written. */
    final Set<String> states = new HashSet<>();

    final CrawlReport report;

    public Explorer(WebDriver driver, Options o, String origin, Deque<String> queue, Set<String> seen,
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
                o.extraRisky(), DESTRUCTIVE);
        if (candidates == null) {
            System.out.println("  explore: no element matches --follow \"" + o.follow + "\" on this page");
            return;
        }
        String baseline = String.valueOf(js.executeScript(SIGNATURE));
        PageState before = PageState.of(driver);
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
                exploreOne(pageUrl, name, file, mayMerge, path, label, baseline, before);
            } catch (WebDriverException e) {
                System.out.println("  explore: '" + label + "' could not be tried: " + Text.brief(e));
                reset(pageUrl);
            }
        }
    }

    private void exploreOne(String pageUrl, String name, Path file, boolean mayMerge, String path, String label,
                            String baseline, PageState before) throws IOException {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        if (!Urls.clean(driver.getCurrentUrl()).equals(pageUrl)) {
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
        String after = Urls.clean(driver.getCurrentUrl());
        if (!after.equals(pageUrl) && !Urls.key(after).equals(Urls.key(pageUrl))) {
            knownNavigation.add(path + "|" + label);
            if (after.startsWith(origin) && o.leftOut(after) == null) {
                report.edge(pageUrl, after, label, "click");
            }
            int depth = depths.getOrDefault(Urls.key(pageUrl), 0) + 1;
            String why = after.startsWith(origin) ? o.leftOut(after) : null;
            if (why != null) {
                report.leftOut(after, "click on '" + label + "' on " + pageUrl, why);
            } else if (after.startsWith(origin) && depth > o.maxDepth) {
                report.leftOut(after, "click on '" + label + "' on " + pageUrl, "deeper than --max-depth " + o.maxDepth);
            } else if (after.startsWith(origin) && seen.add(Urls.key(after))) {
                depths.put(Urls.key(after), depth);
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
        boolean dialog = Scanner.markDialog(driver);
        boolean changed = dialog || !String.valueOf(js.executeScript(SIGNATURE)).equals(baseline);
        if (changed && !dialog) {
            Scanner.waitUntilStable(driver);
            PageState now = PageState.of(driver);
            if (before.replacedBy(now)) {
                // the same url shows another page: a wizard step, another view of a single-page app
                newState(pageUrl, name, label, now);
                reset(pageUrl);
                return;
            }
        }
        if (changed && mayMerge && !o.print) {
            Scanner.waitUntilStable(driver);
            Capture.Result result = Capture.addNew(driver, name, file, ScanRequest.of(o).within(dialog ? Scanner.DIALOG_SCOPE : o.scope), WritePolicy.of(o));
            int added = result == null ? 0 : result.elements().size();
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

    /** Writes another state of the page at {@code pageUrl} to a page file of its own, once per state. */
    private void newState(String pageUrl, String name, String label, PageState state) throws IOException {
        if (!states.add(Urls.key(pageUrl) + "|" + state.hash())) {
            return;
        }
        String stateName = stateName(name, state.heading());
        Path stateFile = o.outDir.resolve(ObjectRepository.fileName(stateName) + ".yaml");
        report.stateEdge(pageUrl, stateName, stateFile, label);
        String what;
        if (java.nio.file.Files.exists(stateFile) && !o.merge && !o.force && !o.print) {
            what = "another state of the page (\"" + state.heading() + "\"): " + stateFile.getFileName()
                    + " exists (use --merge or --force)";
        } else {
            Capture.Result r = Capture.capture(driver, stateName, stateFile, ScanRequest.of(o), WritePolicy.of(o));
            statesFound++;
            what = "another state of the page (\"" + state.heading() + "\"): " + (r.printed() ? "printed"
                    : r.nothingNew() ? "nothing new in " + stateFile.getFileName()
                    : r.elements().size() + " element(s) written to " + stateFile.getFileName() + " as '" + stateName + "'");
        }
        System.out.println("  explore: '" + label + "' -> " + what);
        report.state(pageUrl, label, what);
    }

    /** "Checkout" + "Payment details" -> "Checkout Payment details"; the page name alone if the heading repeats it. */
    static String stateName(String page, String heading) {
        String h = heading.replaceAll("[^\\p{L}\\p{N} ]+", " ").replaceAll("\\s+", " ").trim();
        if (h.length() > 40) {
            h = h.substring(0, 40).replaceAll("\\s\\S*$", "");
        }
        if (h.toLowerCase(java.util.Locale.ROOT).startsWith(page.toLowerCase(java.util.Locale.ROOT))) {
            return h.isEmpty() ? page + " 2" : Character.toUpperCase(h.charAt(0)) + h.substring(1);
        }
        return h.isEmpty() ? page + " 2" : page + " " + h;
    }

    private void back(String pageUrl) {
        try {
            driver.navigate().back();
            Waits.pageReady();
        } catch (WebDriverException ignored) {
            // fall through to reset
        }
        if (!Urls.clean(driver.getCurrentUrl()).equals(pageUrl)) {
            reset(pageUrl);
        }
    }

    private void reset(String pageUrl) {
        Crawler.open(driver, pageUrl);
    }
}
