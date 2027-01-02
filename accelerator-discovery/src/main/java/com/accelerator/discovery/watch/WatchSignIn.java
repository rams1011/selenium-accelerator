package com.accelerator.discovery.watch;

import com.accelerator.discovery.crawl.CrawlReport;
import com.accelerator.discovery.options.Options;
import com.accelerator.discovery.pagefile.Capture;
import com.accelerator.discovery.pagefile.PageFiles;
import com.accelerator.discovery.pagefile.WritePolicy;
import com.accelerator.discovery.scan.ScanRequest;
import com.accelerator.discovery.scan.Scanner;
import com.accelerator.discovery.support.Urls;
import com.accelerator.element.Waits;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The application's sign-in form, shown in place of a page (same address): written to login.yaml once per watch,
 * from the whole page (the form is rarely inside the scope chosen for the pages). The page itself is scanned once
 * the person has signed in.
 */
final class WatchSignIn {

    private final WebDriver driver;
    private final Options o;
    private final String origin;
    private final WatchPage browser;
    private final CrawlReport report;
    private final WatchRetries retries;
    /** Writes the project's auth.* settings from this sign-in. */
    private final SignInSetup setup;
    /** What was written, until {@link #takeWritten()} takes it. */
    private Capture.Result written;
    /** The form has been written (or given up on) in this run. */
    private boolean done;

    WatchSignIn(WebDriver driver, Options o, String origin, WatchPage browser, CrawlReport report, WatchRetries retries) {
        this.driver = driver;
        this.o = o;
        this.origin = origin;
        this.browser = browser;
        this.report = report;
        this.retries = retries;
        this.setup = new SignInSetup(driver, o, browser, report);
    }

    /** The page file of the sign-in form: what the person picks or captures while it is shown goes there. */
    Path file() {
        return o.outDir.resolve("login.yaml");
    }

    /** What the last {@link #capture()} wrote, once; null for nothing. */
    Capture.Result takeWritten() {
        Capture.Result out = written;
        written = null;
        return out;
    }

    SignInSetup setup() {
        return setup;
    }

    /** One look at the form while it is shown: {@link #write}, and what the auth.* settings need to know of it. */
    String capture() throws IOException {
        String line = write();
        setup.formShown(file());
        return line;
    }

    /**
     * Writes the sign-in form to login.yaml the first time it shows; null after that and while it is still shown.
     * With {@code --watch-first-scan none} only says that it is there: the person picks or captures what they want.
     */
    private String write() throws IOException {
        if (done) {
            return null;
        }
        if ("none".equals(o.watchFirstScan)) {
            done = true;
            String now = Urls.clean(driver.getCurrentUrl());
            String state = Options.NOT_SCANNED;
            report.found(now, "sign-in form");
            report.page(now, "Login", file(), state);
            String line = "  sign-in form at " + Urls.relativeTo(now, origin) + " -> login.yaml: " + state;
            System.out.println(line);
            browser.status(Options.HOW_TO_ADD + "sign-in form to login.yaml", "info");
            return line;
        }
        browser.status("Page generator: sign-in form, saving it in login.yaml…", "busy");
        Waits.pageReady();
        Scanner.waitUntilStable(driver);
        if (!browser.signInShown()) {
            return null;   // signed in meanwhile: the next step scans the page
        }
        String now = Urls.clean(driver.getCurrentUrl());
        Path file = file();
        boolean merged = Files.exists(file) && !PageFiles.placeholder(file) && !o.force;
        try {
            written = Capture.capture(driver, "Login", file, ScanRequest.of(o).within(null),
                    WritePolicy.of(o).merging(!o.force));
        } catch (WebDriverException e) {
            if (!retries.gaveUp("sign-in", e)) {
                return null;         // the page changed under the scan: the next step tries again
            }
            done = true;             // not tried again: the pages behind it are still scanned
            String line = "  sign-in form at " + Urls.relativeTo(now, origin) + ": not saved, the scan failed "
                    + WatchRetries.TRIES + " times (" + Text.brief(e) + ")";
            System.out.println(line);
            browser.status("Page generator: the sign-in form could not be scanned, see the console", "warn");
            return line;
        }
        done = true;
        int count = written.elements().size();
        String outcome = o.print ? "printed, " + count + " element(s)"
                : merged ? (count == 0 ? "merged: nothing new" : "merged: " + count + " new element(s)")
                : "written: " + count + " element(s)";
        report.found(now, "sign-in form");
        report.page(now, "Login", file, outcome);
        String line = "  sign-in form at " + Urls.relativeTo(now, origin) + " -> " + file.getFileName() + ": " + outcome
                + "; the page behind it is scanned once you have signed in";
        System.out.println(line);
        System.out.println("    " + setup.hint());
        browser.status("Page generator: sign-in form saved in " + file.getFileName() + "; sign in to go on", "done");
        return line;
    }
}
