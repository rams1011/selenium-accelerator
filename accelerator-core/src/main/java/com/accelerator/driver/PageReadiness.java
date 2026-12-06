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
     * and AngularJS stability, and how long ago the DOM last changed.
     */
    private static final String APP_STATE = """
            const a = window.__acc;
            let ng = true;
            try { if (window.getAllAngularTestabilities) ng = window.getAllAngularTestabilities().every(t => t.isStable()); } catch (e) {}
            try {
              if (window.angular && angular.element(document).injector()) {
                ng = ng && angular.element(document).injector().get('$http').pendingRequests.length === 0;
              }
            } catch (e) {}
            return { ready: document.readyState, tracked: !!a, pending: a ? a.pending : 0,
                     quietMs: a ? Date.now() - a.lastMutation : 100000, jq: window.jQuery ? jQuery.active : 0, ng: ng };
            """;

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
        settle(driver, ConfigManager.getInt("wait.dom.quiet.ms", 300), ConfigManager.explicitTimeout());
    }

    /**
     * Waits while requests are in flight or Angular is busy. Never fails: after {@code wait.app.idle.timeout} seconds
     * (default 10) it returns. Off with {@code wait.app.idle=false}.
     */
    public static void appIdle(WebDriver driver) {
        if (!ConfigManager.getBoolean("wait.app.idle", true)) {
            return;
        }
        settle(driver, 0, ConfigManager.getInt("wait.app.idle.timeout", 10));
    }

    @SuppressWarnings("unchecked")
    private static void settle(WebDriver driver, int quietMs, int timeoutSeconds) {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        Map<String, Object> state = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                state = (Map<String, Object>) ((JavascriptExecutor) driver).executeScript(APP_STATE);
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
        LOG.debug("Page did not settle within {}s, continuing: {}", timeoutSeconds, state);
    }

    static boolean isIdle(Map<String, Object> s, int quietMs) {
        boolean ready = !"loading".equals(s.get("ready"));
        int pending = ((Number) s.getOrDefault("pending", 0)).intValue();
        int jq = ((Number) s.getOrDefault("jq", 0)).intValue();
        boolean ng = !Boolean.FALSE.equals(s.get("ng"));
        long quiet = ((Number) s.getOrDefault("quietMs", 100000)).longValue();
        return ready && pending <= 0 && jq == 0 && ng && quiet >= quietMs;
    }
}
