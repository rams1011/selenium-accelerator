package com.accelerator.core;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.reporting.ReportManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Select;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/**
 * Wrapper around a locator that adds, on every action:
 * <ul>
 *   <li>automatic waits (visible / clickable)</li>
 *   <li>retry on stale elements and intercepted clicks</li>
 *   <li>fallback locators (basic self-healing) with a warning when a fallback was used</li>
 *   <li>step logging into the Allure report</li>
 * </ul>
 * Pages declare elements once: {@code SmartElement login = SmartElement.of("Login button", By.id("login"), By.cssSelector("button[type=submit]"));}
 */
public class SmartElement {

    private static final Logger LOG = LoggerFactory.getLogger(SmartElement.class);
    private static final int MAX_ATTEMPTS = 3;

    private final String name;
    private final List<By> locators;
    private By healedBy;
    private String page;
    private List<String> rawLocators;

    private SmartElement(String name, List<By> locators) {
        if (locators.isEmpty()) {
            throw new IllegalArgumentException("At least one locator is required for " + name);
        }
        this.name = name;
        this.locators = locators;
    }

    /** @param primary main locator; @param fallbacks tried in order if the primary is not found */
    public static SmartElement of(String name, By primary, By... fallbacks) {
        List<By> all = new ArrayList<>();
        all.add(primary);
        all.addAll(Arrays.asList(fallbacks));
        return new SmartElement(name, all);
    }

    public String name() {
        return name;
    }

    /** The locator that currently works (primary, or the fallback that healed it). */
    public By by() {
        return healedBy != null ? healedBy : locators.get(0);
    }

    // ---------------------------------------------------------------- actions

    public SmartElement click() {
        step("Click '" + name + "'", () -> retry(el -> {
            try {
                Waits.until(ExpectedConditions.elementToBeClickable(el)).click();
            } catch (ElementClickInterceptedException e) {
                LOG.warn("Click on '{}' intercepted, falling back to JavaScript click", name);
                js().executeScript("arguments[0].click();", el);
            }
            return null;
        }, true));
        return this;
    }

    /**
     * Click, then verify the click had its effect (e.g. URL changed, dialog opened).
     * If the condition is not met within a few seconds the click is repeated, up to 3 clicks.
     * Use it for navigation clicks that are occasionally swallowed on slow pages.
     */
    public SmartElement clickAndWait(ExpectedCondition<?> expectedOutcome) {
        step("Click '" + name + "' and wait for " + expectedOutcome, () -> {
            TimeoutException last = null;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                if (attempt == 1 || isDisplayed(1)) {
                    retry(el -> {
                        Waits.until(ExpectedConditions.elementToBeClickable(el)).click();
                        return null;
                    }, true);
                }
                try {
                    Waits.until(expectedOutcome, 5);
                    return;
                } catch (TimeoutException e) {
                    last = e;
                    LOG.warn("Click on '{}' had no effect (attempt {}/{}), retrying", name, attempt, MAX_ATTEMPTS);
                }
            }
            throw last;
        });
        return this;
    }

    public SmartElement type(String text) {
        return doType(text, "Type '" + text + "' into '" + name + "'");
    }

    /** Type without logging the value (passwords, tokens). */
    public SmartElement typeSecret(String text) {
        com.accelerator.secrets.SecretMasker.register(text);   // masked in reports and logs from now on
        return doType(text, "Type ***** into '" + name + "'");
    }

    private SmartElement doType(String text, String description) {
        step(description, () -> retry(el -> {
            el.clear();
            el.sendKeys(text);
            return null;
        }, true));
        return this;
    }

    public SmartElement clearAndType(String text) {
        step("Clear and type into '" + name + "'", () -> retry(el -> {
            el.sendKeys(Keys.chord(Keys.CONTROL, "a"), Keys.DELETE);
            el.sendKeys(text);
            return null;
        }, true));
        return this;
    }

    public SmartElement pressKey(Keys key) {
        step("Press " + key.name() + " on '" + name + "'", () -> retry(el -> {
            el.sendKeys(key);
            return null;
        }, true));
        return this;
    }

    public SmartElement selectByText(String text) {
        step("Select '" + text + "' in '" + name + "'", () -> retry(el -> {
            new Select(el).selectByVisibleText(text);
            return null;
        }, true));
        return this;
    }

    public SmartElement selectByValue(String value) {
        step("Select value '" + value + "' in '" + name + "'", () -> retry(el -> {
            new Select(el).selectByValue(value);
            return null;
        }, true));
        return this;
    }

    /**
     * Selects the first option whose text contains {@code part}. Waits for the option to exist,
     * for dropdowns whose options load from an API. Returns the full text of the chosen option.
     */
    public String selectContaining(String part) {
        String[] chosen = new String[1];
        Verify.eventually("'" + name + "' should have an option containing '" + part + "'", () -> {
            for (WebElement option : new Select(locate(true)).getOptions()) {
                if (option.getText().contains(part)) {
                    return option.getText();
                }
            }
            return null;
        }, found -> (chosen[0] = found) != null);
        selectByText(chosen[0]);
        return chosen[0];
    }

    /**
     * Sets the value directly and fires input, change and blur, so React, Vue and Angular forms see it.
     * Use it for date, time and range inputs, where typed keys depend on the browser's locale.
     */
    public SmartElement setValue(String value) {
        step("Set '" + name + "' to '" + value + "'", () -> retry(el -> {
            js().executeScript(
                    "const el = arguments[0], value = arguments[1];"
                            + "const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype"
                            + "  : el instanceof HTMLSelectElement ? HTMLSelectElement.prototype : HTMLInputElement.prototype;"
                            + "Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, value);"
                            + "el.dispatchEvent(new Event('input', { bubbles: true }));"
                            + "el.dispatchEvent(new Event('change', { bubbles: true }));"
                            + "el.dispatchEvent(new Event('blur', { bubbles: true }));",
                    el, value);
            return null;
        }, false));
        return this;
    }

    /** Ticks a checkbox or radio; does nothing if it is already ticked. */
    public SmartElement check() {
        if (!isSelected()) {
            click();
        }
        return this;
    }

    /** Unticks a checkbox; does nothing if it is already unticked. */
    public SmartElement uncheck() {
        if (isSelected()) {
            click();
        }
        return this;
    }

    public SmartElement hover() {
        step("Hover over '" + name + "'", () -> retry(el -> {
            new Actions(driver()).moveToElement(el).perform();
            return null;
        }, true));
        return this;
    }

    public SmartElement doubleClick() {
        step("Double-click '" + name + "'", () -> retry(el -> {
            new Actions(driver()).doubleClick(el).perform();
            return null;
        }, true));
        return this;
    }

    public SmartElement scrollIntoView() {
        retry(el -> {
            js().executeScript("arguments[0].scrollIntoView({block:'center'});", el);
            return null;
        }, false);
        return this;
    }

    public SmartElement uploadFile(String absolutePath) {
        step("Upload file to '" + name + "'", () -> retry(el -> {
            el.sendKeys(absolutePath);
            return null;
        }, false));
        return this;
    }

    // ---------------------------------------------------------------- reads

    public String getText() {
        return retry(el -> el.getText().trim(), true);
    }

    public String getAttribute(String attribute) {
        return retry(el -> el.getDomAttribute(attribute), false);
    }

    public String getValue() {
        return retry(el -> el.getDomProperty("value"), false);
    }

    /** The text of the selected option of a dropdown ({@code <select>}), or "" when none is selected. */
    public String selectedText() {
        return retry(el -> {
            List<WebElement> selected = new Select(el).getAllSelectedOptions();
            return selected.isEmpty() ? "" : selected.get(0).getText().trim();
        }, false);
    }

    public boolean isDisplayed() {
        return isDisplayed(2);
    }

    /** Non-throwing visibility check with a short custom timeout. */
    public boolean isDisplayed(int timeoutSeconds) {
        for (By by : locators) {
            try {
                Waits.until(ExpectedConditions.visibilityOfElementLocated(by), timeoutSeconds);
                return true;
            } catch (TimeoutException ignored) {
                // try next locator
            }
        }
        return false;
    }

    public boolean isEnabled() {
        return retry(WebElement::isEnabled, false);
    }

    public boolean isSelected() {
        return retry(WebElement::isSelected, false);
    }

    public void waitUntilInvisible() {
        Waits.invisible(by());
    }

    public List<WebElement> findAll() {
        return driver().findElements(by());
    }

    /** Raw element, for anything the wrapper does not cover. */
    public WebElement element() {
        return locate(true);
    }

    // ---------------------------------------------------------------- internals

    private <T> T retry(Function<WebElement, T> action, boolean requireVisible) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                WebElement el = locate(requireVisible);
                highlight(el);
                return action.apply(el);
            } catch (StaleElementReferenceException | ElementClickInterceptedException e) {
                last = e;
                LOG.debug("Attempt {} on '{}' failed: {}", attempt, name, e.getClass().getSimpleName());
            }
        }
        throw last;
    }

    /**
     * Where this element is defined, for fingerprint healing and the healing report: the page file name
     * ("login", "common") and the locators as written there. Set by the object repository.
     */
    public SmartElement definedIn(String pageFile, List<String> rawLocators) {
        this.page = pageFile;
        this.rawLocators = rawLocators == null ? null : List.copyOf(rawLocators);
        return this;
    }

    private WebElement locate(boolean requireVisible) {
        Waits.appIdle();   // don't act on a page that is still loading data or re-rendering
        if (healedBy != null) {
            return waitFor(healedBy, requireVisible, ConfigManager.explicitTimeout());
        }
        // Primary gets the full timeout; fallbacks get a short one each.
        try {
            WebElement el = waitFor(locators.get(0), requireVisible, ConfigManager.explicitTimeout());
            com.accelerator.healing.Healer.remember(driver(), healPage(), name, el);
            return el;
        } catch (TimeoutException primaryFailure) {
            for (int i = 1; i < locators.size(); i++) {
                By fallback = locators.get(i);
                try {
                    WebElement el = waitFor(fallback, requireVisible, 2);
                    healedBy = fallback;
                    String msg = String.format("SELF-HEAL: '%s' primary locator %s failed; used fallback %s. Update the page object.",
                            name, locators.get(0), fallback);
                    LOG.warn(msg);
                    ReportManager.logWarning(msg);
                    com.accelerator.healing.HealingReport.record(page, name, raw(), raw().subList(0, i),
                            raw().get(i), "fallback", 1.0);
                    com.accelerator.healing.Healer.remember(driver(), healPage(), name, el);
                    return el;
                } catch (TimeoutException ignored) {
                    // try next fallback
                }
            }
            // Every locator failed: look for the element by its fingerprint.
            var healed = com.accelerator.healing.Healer.heal(driver(), healPage(), name);
            if (healed.isPresent()) {
                var h = healed.get();
                healedBy = h.by();
                String msg = String.format("SELF-HEAL: '%s' not found with %s; matched by fingerprint (score %.2f, %s): %s."
                        + " Update the page file (generate-page --heal).", name, raw(), h.score(), h.why(), h.locator());
                LOG.warn(msg);
                ReportManager.logWarning(msg);
                com.accelerator.healing.HealingReport.record(page, name, raw(), raw(), h.locator(), "fingerprint", h.score());
                if (!requireVisible || h.element().isDisplayed()) {
                    return h.element();
                }
            }
            throw new NoSuchElementException("Element '" + name + "' not found with any locator " + locators, primaryFailure);
        }
    }

    /** No fingerprints for elements whose locators depend on data (${requestNo}): another row could match. */
    private String healPage() {
        return rawLocators != null && rawLocators.stream().anyMatch(l -> l.contains("${")) ? null : page;
    }

    private List<String> raw() {
        return rawLocators != null ? rawLocators : locators.stream().map(Object::toString).toList();
    }

    private WebElement waitFor(By by, boolean requireVisible, int timeout) {
        return requireVisible
                ? Waits.until(ExpectedConditions.visibilityOfElementLocated(by), timeout)
                : Waits.until(ExpectedConditions.presenceOfElementLocated(by), timeout);
    }

    private void step(String description, Runnable action) {
        LOG.info(description);
        com.accelerator.driver.Replay.beforeAction();
        long start = System.currentTimeMillis();
        try {
            Allure.step(description, action::run);
        } catch (RuntimeException | Error e) {
            com.accelerator.driver.Replay.action(description, start, System.currentTimeMillis(), e);
            throw e;
        }
        com.accelerator.driver.Replay.action(description, start, System.currentTimeMillis(), null);
        if (ConfigManager.getBoolean("screenshot.each.step", false)) {
            ReportManager.attachScreenshot(description);
        }
    }

    private void highlight(WebElement el) {
        if (ConfigManager.getBoolean("highlight.elements", false)) {
            js().executeScript("arguments[0].style.outline='3px solid red'", el);
        }
    }

    private static WebDriver driver() {
        return DriverManager.getDriver();
    }

    private static JavascriptExecutor js() {
        return (JavascriptExecutor) driver();
    }

    @Override
    public String toString() {
        return name + " " + locators;
    }
}
