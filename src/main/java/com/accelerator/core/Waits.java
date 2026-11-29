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

    /** Waits for document.readyState == complete and, if jQuery is present, no pending AJAX calls. */
    public static void pageReady() {
        until(d -> {
            JavascriptExecutor js = (JavascriptExecutor) d;
            boolean docReady = "complete".equals(js.executeScript("return document.readyState"));
            Object jq = js.executeScript("return window.jQuery ? jQuery.active : 0");
            boolean ajaxDone = jq == null || ((Number) jq).intValue() == 0;
            return docReady && ajaxDone;
        });
    }
}
