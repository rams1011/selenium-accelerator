package com.accelerator.discovery.watch;

import com.accelerator.discovery.crawl.CrawlReport;
import com.accelerator.discovery.pagefile.RecordCompare;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Another record of a page already scanned (/people/502 after /people/501), compared once per page: text that changed
 * between the two is data, so the elements named after it are renamed and lose their text locators (see
 * {@link RecordCompare}).
 */
final class WatchComparison {

    private final WebDriver driver;
    private final String origin;
    private final WatchPage browser;
    private final CrawlReport report;
    private final WatchRetries retries;
    /** Pages compared with a second record already. */
    private final Set<String> compared = new HashSet<>();

    WatchComparison(WebDriver driver, String origin, WatchPage browser, CrawlReport report, WatchRetries retries) {
        this.driver = driver;
        this.origin = origin;
        this.browser = browser;
        this.report = report;
        this.retries = retries;
    }

    /** True the first time it is asked for a page key: that page's other record is compared now. */
    boolean firstFor(String key) {
        return compared.add(key);
    }

    /**
     * Compares the record open at {@code url} with the page file {@code file}, written from {@code firstUrl}, and fixes
     * the file. Returns what was done, or null when the page changed under the check (the next step tries again).
     */
    String compare(String url, Path file, String firstUrl) throws IOException {
        browser.status("Page generator: comparing with " + Urls.relativeTo(firstUrl, origin) + " to find data…", "busy");
        Scanner.waitUntilStable(driver);
        List<RecordCompare.Change> changes;
        try {
            changes = RecordCompare.check(driver, file);
        } catch (WebDriverException e) {
            if (!retries.gaveUp("compare:" + Urls.key(url), e)) {
                compared.remove(Urls.key(url));   // the page changed under the check: the next step tries again
                return null;
            }
            String line = "  compare " + Urls.relativeTo(url, origin) + " with " + Urls.relativeTo(firstUrl, origin)
                    + ": failed " + WatchRetries.TRIES + " times (" + Text.brief(e) + ")";
            System.out.println(line);
            return line;
        }
        String fileName = file.getFileName().toString();
        for (RecordCompare.Change c : changes) {
            report.changesPerRecord(file, c);
        }
        String line = "  compared " + Urls.relativeTo(url, origin) + " with " + Urls.relativeTo(firstUrl, origin) + ": "
                + (changes.isEmpty() ? "no data in the element names" : changes.size() + " element(s) named after data fixed in " + fileName);
        System.out.println(line);
        browser.status(changes.isEmpty() ? "Page generator: compared with another record, nothing to fix"
                : "Page generator: " + changes.size() + " element(s) named after data fixed in " + fileName,
                changes.isEmpty() ? "info" : "done");
        return line;
    }
}
