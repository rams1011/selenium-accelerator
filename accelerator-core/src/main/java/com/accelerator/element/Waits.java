package com.accelerator.element;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.driver.PageReadiness;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Wait;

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
        return PageReadiness.fluent(DriverManager.getDriver(), timeoutSeconds);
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
     * Waits until the page has loaded and the application has settled: document complete, no requests in flight,
     * jQuery/Angular idle, and no DOM changes for {@code wait.dom.quiet.ms} (default 300). Single-page apps keep
     * loading data and rendering after "load"; this waits for that too. Requests to {@code wait.ignore.urls}
     * (long polling, analytics) don't count. If the app never settles, it continues after the explicit timeout.
     */
    public static void pageReady() {
        PageReadiness.pageReady(DriverManager.getDriver());
    }

    /**
     * Runs {@code action}, then waits until a request it started, whose url contains {@code urlPart}, has finished
     * (timeout.explicit): {@code Waits.response("/api/claims", save::click)}. The code form of
     * {@code waitFor: api /api/claims} in a page file. A method can be given first: {@code "POST /api/claims"}.
     */
    public static void response(String urlPart, Runnable action) {
        ActionWait wait = new ActionWait(com.accelerator.model.WaitFor.parse("api " + urlPart), () -> null);
        long since = wait.before();
        action.run();
        wait.after(since, "request " + urlPart);
    }
}
