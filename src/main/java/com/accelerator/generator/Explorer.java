package com.accelerator.generator;

import com.accelerator.core.Waits;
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

    final CrawlReport report;

    Explorer(WebDriver driver, Options o, String origin, Deque<String> queue, Set<String> seen,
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
                System.out.println("  explore: '" + label + "' could not be tried: " + Cli.brief(e));
                reset(pageUrl);
            }
        }
    }

    private void exploreOne(String pageUrl, String name, Path file, boolean mayMerge, String path, String label,
                            String baseline) throws IOException {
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
            if (after.startsWith(origin) && !Urls.SKIP.matcher(after).find() && seen.add(Urls.key(after))) {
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
        if (changed && mayMerge && !o.print) {
            Scanner.waitUntilStable(driver);
            int added = Capture.addNew(driver, name, file, ScanRequest.of(o).within(dialog ? Scanner.DIALOG_SCOPE : o.scope), WritePolicy.of(o));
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
        if (!Urls.clean(driver.getCurrentUrl()).equals(pageUrl)) {
            reset(pageUrl);
        }
    }

    private void reset(String pageUrl) {
        Crawler.open(driver, pageUrl);
    }
}
