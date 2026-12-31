package com.accelerator.discovery.watch;

import org.openqa.selenium.UnhandledAlertException;
import org.openqa.selenium.WebDriverException;

import java.util.HashMap;
import java.util.Map;

/**
 * Scans that failed in a row, by what was scanned (a page key, "sign-in", "compare:" + key). A failure usually means
 * the page changed under the scan and the next step tries again; one that keeps failing (a script on the page breaks
 * the scanner) is given up after {@link #TRIES} tries, so the watch goes on with the other pages.
 */
final class WatchRetries {

    static final int TRIES = 3;

    private final Map<String, Integer> failures = new HashMap<>();

    /**
     * Counts one more failure of {@code what}; true once it has failed {@link #TRIES} times in a row. A browser dialog
     * that opened during the scan doesn't count: the scan runs again once the person has answered it.
     */
    boolean gaveUp(String what, WebDriverException e) {
        if (e instanceof UnhandledAlertException) {
            return false;
        }
        return failures.merge(what, 1, Integer::sum) >= TRIES;
    }

    /** {@code what} worked: its count starts again. */
    void succeeded(String what) {
        failures.remove(what);
    }
}
