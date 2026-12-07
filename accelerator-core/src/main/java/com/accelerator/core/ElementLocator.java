package com.accelerator.core;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.healing.Healer;
import com.accelerator.healing.HealingReport;
import com.accelerator.reporting.ReportManager;
import org.openqa.selenium.By;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

/**
 * Finds one element of a page: its primary locator first, then its fallbacks, then its fingerprint. Remembers the
 * locator that healed it and reports every heal (log, report warning, healing report). Performs no actions: that is
 * {@link SmartElement}'s job.
 */
final class ElementLocator {

    private static final Logger LOG = LoggerFactory.getLogger(ElementLocator.class);
    /** Each fallback gets this many seconds; the primary gets the full explicit timeout. */
    private static final int FALLBACK_TIMEOUT = 2;

    private final String name;
    private final List<By> locators;
    private By healedBy;
    private String page;
    private List<String> rawLocators;

    ElementLocator(String name, List<By> locators) {
        if (locators.isEmpty()) {
            throw new IllegalArgumentException("At least one locator is required for " + name);
        }
        this.name = name;
        this.locators = List.copyOf(locators);
    }

    /** The locator that currently works (primary, or the one that healed it). */
    By by() {
        return healedBy != null ? healedBy : locators.get(0);
    }

    List<By> locators() {
        return locators;
    }

    /** Where the element is defined: the page file name and its locators as written there. */
    void definedIn(String pageFile, List<String> raw) {
        this.page = pageFile;
        this.rawLocators = raw == null ? null : List.copyOf(raw);
    }

    /** The element, visible if {@code requireVisible}, else present; healed if its primary locator fails. */
    WebElement locate(boolean requireVisible) {
        Waits.appIdle();   // don't act on a page that is still loading data or re-rendering
        if (healedBy != null) {
            return waitFor(healedBy, requireVisible, ConfigManager.explicitTimeout());
        }
        try {
            WebElement el = waitFor(locators.get(0), requireVisible, ConfigManager.explicitTimeout());
            Healer.remember(driver(), healPage(), name, el);
            return el;
        } catch (TimeoutException primaryFailure) {
            return byFallback(requireVisible)
                    .or(() -> byFingerprint(requireVisible))
                    .orElseThrow(() -> new NoSuchElementException(
                            "Element '" + name + "' not found with any locator " + locators, primaryFailure));
        }
    }

    private Optional<WebElement> byFallback(boolean requireVisible) {
        for (int i = 1; i < locators.size(); i++) {
            By fallback = locators.get(i);
            try {
                WebElement el = waitFor(fallback, requireVisible, FALLBACK_TIMEOUT);
                healedBy = fallback;
                warn(String.format("SELF-HEAL: '%s' primary locator %s failed; used fallback %s. Update the page object.",
                        name, locators.get(0), fallback));
                HealingReport.record(page, name, raw(), raw().subList(0, i), raw().get(i), "fallback", 1.0);
                Healer.remember(driver(), healPage(), name, el);
                return Optional.of(el);
            } catch (TimeoutException ignored) {
                // try the next fallback
            }
        }
        return Optional.empty();
    }

    /** Every locator failed: look for the element by the fingerprint recorded when it was last found. */
    private Optional<WebElement> byFingerprint(boolean requireVisible) {
        var healed = Healer.heal(driver(), healPage(), name);
        if (healed.isEmpty()) {
            return Optional.empty();
        }
        var h = healed.get();
        healedBy = h.by();
        warn(String.format("SELF-HEAL: '%s' not found with %s; matched by fingerprint (score %.2f, %s): %s."
                + " Update the page file (generate-page --heal).", name, raw(), h.score(), h.why(), h.locator()));
        HealingReport.record(page, name, raw(), raw(), h.locator(), "fingerprint", h.score(), h.matched(), h.compared());
        return !requireVisible || h.element().isDisplayed() ? Optional.of(h.element()) : Optional.empty();
    }

    private static void warn(String msg) {
        LOG.warn(msg);
        ReportManager.logWarning(msg);
    }

    /** No fingerprints for elements whose locators depend on data (${requestNo}): another row could match. */
    private String healPage() {
        return rawLocators != null && rawLocators.stream().anyMatch(l -> l.contains("${")) ? null : page;
    }

    private List<String> raw() {
        return rawLocators != null ? rawLocators : locators.stream().map(Object::toString).toList();
    }

    private static WebElement waitFor(By by, boolean requireVisible, int timeout) {
        return requireVisible
                ? Waits.until(ExpectedConditions.visibilityOfElementLocated(by), timeout)
                : Waits.until(ExpectedConditions.presenceOfElementLocated(by), timeout);
    }

    private static WebDriver driver() {
        return DriverManager.getDriver();
    }
}
