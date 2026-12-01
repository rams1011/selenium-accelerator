package com.accelerator.core;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.FluentWait;
import org.openqa.selenium.support.ui.Wait;

import java.time.Duration;
import java.util.List;

/**
 * Central place for every wait. Tests and pages never create WebDriverWait themselves.
 */
public final class Waits {

    private Waits() {
    }

    public static Wait<WebDriver> fluent() {
        return fluent(ConfigManager.explicitTimeout());
    }

    public static Wait<WebDriver> fluent(int timeoutSeconds) {
        return new FluentWait<>(DriverManager.getDriver())
                .withTimeout(Duration.ofSeconds(timeoutSeconds))
                .pollingEvery(Duration.ofMillis(ConfigManager.pollingMs()))
                .ignoring(StaleElementReferenceException.class);
    }

    public static <T> T until(ExpectedCondition<T> condition) {
        return fluent().until(condition);
    }

    public static <T> T until(ExpectedCondition<T> condition, int timeoutSeconds) {
        return fluent(timeoutSeconds).until(condition);
    }

    public static WebElement visible(By by) {
        return until(ExpectedConditions.visibilityOfElementLocated(by));
    }

    public static WebElement clickable(By by) {
        return until(ExpectedConditions.elementToBeClickable(by));
    }

    public static WebElement present(By by) {
        return until(ExpectedConditions.presenceOfElementLocated(by));
    }

    public static List<WebElement> allVisible(By by) {
        return until(ExpectedConditions.visibilityOfAllElementsLocatedBy(by));
    }

    public static boolean invisible(By by) {
        return until(ExpectedConditions.invisibilityOfElementLocated(by));
    }

    public static void urlContains(String fragment) {
        until(ExpectedConditions.urlContains(fragment));
    }

    public static void titleContains(String fragment) {
        until(ExpectedConditions.titleContains(fragment));
    }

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

    /**
     * Waits until the page has loaded and the application has settled: document complete, no requests in flight,
     * jQuery/Angular idle, and no DOM changes for {@code wait.dom.quiet.ms} (default 300). Single-page apps keep
     * loading data and rendering after "load"; this waits for that too. Requests to {@code wait.ignore.urls}
     * (long polling, analytics) don't count. If the app never settles, it continues after the explicit timeout.
     */
    public static void pageReady() {
        until(d -> "complete".equals(((JavascriptExecutor) d).executeScript("return document.readyState")));
        com.accelerator.driver.PageTracker.ensure(DriverManager.getDriver());
        settle(ConfigManager.getInt("wait.dom.quiet.ms", 300), ConfigManager.explicitTimeout());
    }

    /**
     * Before every element action: waits while requests are in flight or Angular is busy, so a click doesn't land
     * on a page that is about to re-render. Never fails: after {@code wait.app.idle.timeout} seconds (default 10) the
     * action goes ahead. Off with {@code wait.app.idle=false}.
     */
    public static void appIdle() {
        if (!ConfigManager.getBoolean("wait.app.idle", true)) {
            return;
        }
        settle(0, ConfigManager.getInt("wait.app.idle.timeout", 10));
    }

    @SuppressWarnings("unchecked")
    private static void settle(int quietMs, int timeoutSeconds) {
        WebDriver driver = DriverManager.getDriver();
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        java.util.Map<String, Object> state = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                state = (java.util.Map<String, Object>) ((JavascriptExecutor) driver).executeScript(APP_STATE);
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
        LOG_WAITS.debug("Page did not settle within {}s, continuing: {}", timeoutSeconds, state);
    }

    static boolean isIdle(java.util.Map<String, Object> s, int quietMs) {
        boolean ready = !"loading".equals(s.get("ready"));
        int pending = ((Number) s.getOrDefault("pending", 0)).intValue();
        int jq = ((Number) s.getOrDefault("jq", 0)).intValue();
        boolean ng = !Boolean.FALSE.equals(s.get("ng"));
        long quiet = ((Number) s.getOrDefault("quietMs", 100000)).longValue();
        return ready && pending <= 0 && jq == 0 && ng && quiet >= quietMs;
    }

    private static final org.slf4j.Logger LOG_WAITS = org.slf4j.LoggerFactory.getLogger(Waits.class);
}
