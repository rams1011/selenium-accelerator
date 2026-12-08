package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.support.ui.FluentWait;
import org.openqa.selenium.support.ui.Wait;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Map;

/**
 * When a browser's page is ready to use: loaded, and the application settled (no requests in flight, jQuery and
 * Angular idle, the DOM quiet). Reads what {@link PageTracker} records in the page. Tests use these through
 * {@code com.accelerator.core.Waits}.
 */
public final class PageReadiness {

    private static final Logger LOG = LoggerFactory.getLogger(PageReadiness.class);

    /**
     * One look at the page: load state, requests in flight (fetch and XHR, from the page tracker), jQuery, Angular
     * and AngularJS stability, and how long ago the DOM last changed. Argument: whether to check Angular's stability.
     * Requests to urls in wait.ignore.urls are left out of every count that has urls; jQuery's own count has none,
     * so it is used only where the tracker came in after the page's scripts and may have missed requests.
     */
    private static final String APP_STATE = """
            const a = window.__acc;
            const ignore = (a && a.ignore) || [];
            const ignored = u => ignore.some(i => String(u).indexOf(i) >= 0);
            let ng = true;
            if (arguments[0]) {
              try { if (window.getAllAngularTestabilities) ng = window.getAllAngularTestabilities().every(t => t.isStable()); } catch (e) {}
            }
            let ngHttp = 0;
            try {
              if (window.angular && angular.element(document).injector()) {
                ngHttp = angular.element(document).injector().get('$http').pendingRequests.filter(r => !ignored(r.url)).length;
              }
            } catch (e) {}
            const open = a ? a.requests.filter(r => r.counted && !r.end && r.start >= a.since)
                                       .map(r => r.method + ' ' + r.url).slice(0, 3) : [];
            return { ready: document.readyState, tracked: !!a, pending: a ? a.pending : 0, open: open,
                     quietMs: a ? Date.now() - a.lastMutation : 100000,
                     jq: window.jQuery && !(a && a.early) ? (jQuery.active || 0) : 0, ng: ng, ngHttp: ngHttp,
                     page: location.host + location.pathname };
            """;

    /** Pages already named in a "did not settle" warning: one warning per page and run. */
    private static final java.util.Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private PageReadiness() {
    }

    /** A wait on {@code driver} for {@code timeoutSeconds}, polling every {@code wait.polling.ms}, ignoring stale elements. */
    public static Wait<WebDriver> fluent(WebDriver driver, int timeoutSeconds) {
        return new FluentWait<>(driver)
                .withTimeout(Duration.ofSeconds(timeoutSeconds))
                .pollingEvery(Duration.ofMillis(ConfigManager.pollingMs()))
                .ignoring(StaleElementReferenceException.class);
    }

    /**
     * Waits until the page has loaded and the application has settled: document complete, no requests in flight,
     * jQuery/Angular idle, and no DOM changes for {@code wait.dom.quiet.ms} (default 300). If the app never settles,
     * it continues after the explicit timeout.
     */
    public static void pageReady(WebDriver driver) {
        fluent(driver, ConfigManager.explicitTimeout())
                .until(d -> "complete".equals(((JavascriptExecutor) d).executeScript("return document.readyState")));
        PageTracker.ensure(driver);
        settle(driver, ConfigManager.getInt("wait.dom.quiet.ms", 300), ConfigManager.explicitTimeout(), "timeout.explicit");
    }

    /**
     * Waits while requests are in flight or Angular is busy. Never fails: after {@code wait.app.idle.timeout} seconds
     * (default 10) it returns, with a warning naming what kept the page busy. Off with {@code wait.app.idle=false};
     * requests that never end are left out with {@code wait.ignore.urls}, Angular's stability with
     * {@code wait.angular=false}.
     */
    public static void appIdle(WebDriver driver) {
        if (!ConfigManager.getBoolean("wait.app.idle", true)) {
            return;
        }
        settle(driver, 0, ConfigManager.getInt("wait.app.idle.timeout", 10), "wait.app.idle.timeout");
    }

    @SuppressWarnings("unchecked")
    private static void settle(WebDriver driver, int quietMs, int timeoutSeconds, String timeoutSetting) {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        boolean angular = ConfigManager.getBoolean("wait.angular", true);
        Map<String, Object> state = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                state = (Map<String, Object>) ((JavascriptExecutor) driver).executeScript(APP_STATE, angular);
            } catch (RuntimeException e) {
                return;   // alert open, page navigating, window closed: let the action handle it
            }
            if (state == null || isIdle(state, quietMs)) {
                return;
            }
            try {
                Thread.sleep(Math.min(100, ConfigManager.pollingMs()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        if (state != null && WARNED.add(String.valueOf(state.get("page")))) {
            LOG.warn("Page {} did not settle within {} s ({}), going on: {}. Later waits on this page are not reported.",
                    state.get("page"), timeoutSeconds, timeoutSetting, busy(state, quietMs));
        } else {
            LOG.debug("Page did not settle within {}s, continuing: {}", timeoutSeconds, state);
        }
    }

    static boolean isIdle(Map<String, Object> s, int quietMs) {
        boolean ready = !"loading".equals(s.get("ready"));
        int pending = number(s, "pending", 0);
        int jq = number(s, "jq", 0);
        boolean ng = !Boolean.FALSE.equals(s.get("ng"));
        int ngHttp = number(s, "ngHttp", 0);
        long quiet = ((Number) s.getOrDefault("quietMs", 100000)).longValue();
        return ready && pending <= 0 && jq == 0 && ng && ngHttp == 0 && quiet >= quietMs;
    }

    /** What kept the page busy, and the setting for it: for the warning when a page doesn't settle. */
    static String busy(Map<String, Object> s, int quietMs) {
        java.util.List<String> why = new java.util.ArrayList<>();
        if ("loading".equals(s.get("ready"))) {
            why.add("the page is still loading");
        }
        int pending = number(s, "pending", 0);
        if (pending > 0) {
            Object open = s.get("open");
            why.add(pending + " request(s) still open" + (open instanceof java.util.List<?> l && !l.isEmpty() ? " " + l : "")
                    + "; if they never end (polling, analytics), put a part of their url in wait.ignore.urls");
        }
        int jq = number(s, "jq", 0);
        if (jq > 0) {
            why.add("jQuery has " + jq + " request(s) open (jQuery.active); the page tracker came in after the page's"
                    + " scripts, so this count, which has no urls, is used");
        }
        if (Boolean.FALSE.equals(s.get("ng"))) {
            why.add("Angular is not stable (a timer or polling in Angular's zone?); wait.angular=false skips this check");
        }
        int ngHttp = number(s, "ngHttp", 0);
        if (ngHttp > 0) {
            why.add("AngularJS $http has " + ngHttp + " request(s) open; if they never end, put a part of their url in"
                    + " wait.ignore.urls");
        }
        long quiet = ((Number) s.getOrDefault("quietMs", 100000)).longValue();
        if (quiet < quietMs) {
            why.add("the page keeps changing (last change " + quiet + " ms ago); a lower wait.dom.quiet.ms helps");
        }
        return why.isEmpty() ? String.valueOf(s) : String.join("; ", why);
    }

    private static int number(Map<String, Object> s, String key, int otherwise) {
        return s.get(key) instanceof Number n ? n.intValue() : otherwise;
    }
}
