package com.accelerator.core;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.reporting.ReportManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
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

    /**
     * True after {@link #element()} returned an element inside an iframe and left the browser there: the next action
     * of any element starts from the page again.
     */
    private static final ThreadLocal<Boolean> LEFT_IN_FRAME = ThreadLocal.withInitial(() -> false);

    private final String name;
    /** Finds the element (primary, fallbacks, fingerprint); this class only acts on it. */
    private final ElementLocator locator;
    /** What it is ({@code kind:} in the page file), or null if the file doesn't say. */
    private com.accelerator.model.Kind kind;
    /** The iframe it is in ({@code frame:}), or null if it is on the page itself. */
    private By frame;
    private String frameName;
    /** What to wait for after each action ({@code waitFor:}), or null. */
    private ActionWait after;

    private SmartElement(String name, List<By> locators) {
        this.locator = new ElementLocator(name, locators);
        this.name = name;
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
        return locator.by();
    }

    /** What the element is, from {@code kind:} in its page file; null if the file doesn't say. */
    public com.accelerator.model.Kind kind() {
        return kind;
    }

    /** Sets what the element is (the object repository does, from {@code kind:}). */
    public SmartElement kind(com.accelerator.model.Kind k) {
        this.kind = k;
        return this;
    }

    /**
     * The element is inside an iframe: every action switches into it first and back to the page after. Set by the
     * object repository from {@code frame:} and the page's {@code frames:}.
     *
     * @param name  the frame's name in the page file, for messages
     * @param frame the iframe's locator, from the page
     */
    public SmartElement inFrame(String name, By frame) {
        this.frameName = name;
        this.frame = frame;
        return this;
    }

    /** Another element in the same frame as this one, e.g. the option list a custom dropdown opens. */
    public SmartElement alongside(String name, By by) {
        return SmartElement.of(name, by).inFrame(frameName, frame);
    }

    /** What to wait for after each action (click, typing, selecting ...), from {@code waitFor:}. */
    public SmartElement waitAfter(ActionWait wait) {
        this.after = wait;
        return this;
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
        Verify.eventually("'" + name + "' should have an option containing '" + part + "'", () -> inContext(() -> {
            for (WebElement option : new Select(locate(true)).getOptions()) {
                if (option.getText().contains(part)) {
                    return option.getText();
                }
            }
            return null;
        }), found -> (chosen[0] = found) != null);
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
        return inContext(() -> {
            for (By by : locator.locators()) {
                try {
                    Waits.until(ExpectedConditions.visibilityOfElementLocated(by), timeoutSeconds);
                    return true;
                } catch (TimeoutException ignored) {
                    // try next locator
                }
            }
            return false;
        });
    }

    /**
     * True if any of the element's locators finds a visible element right now: no waiting, no fallback healing by
     * fingerprint. For checks where "not there" is the expected answer, e.g. that a sign-in form has gone.
     */
    public boolean isDisplayedNow() {
        return visibleNowBy().isPresent();
    }

    /** The first of the element's locators that finds a visible element right now (no waiting, no healing). */
    public java.util.Optional<By> visibleNowBy() {
        return inContext(() -> {
            for (By by : locator.locators()) {
                try {
                    for (WebElement found : driver().findElements(by)) {
                        if (found.isDisplayed()) {
                            return java.util.Optional.of(by);
                        }
                    }
                } catch (StaleElementReferenceException | org.openqa.selenium.InvalidSelectorException ignored) {
                    // gone while looking, or a locator this page can't evaluate: not visible by this locator
                }
            }
            return java.util.Optional.<By>empty();
        });
    }

    public boolean isEnabled() {
        return retry(WebElement::isEnabled, false);
    }

    public boolean isSelected() {
        return retry(WebElement::isSelected, false);
    }

    public void waitUntilInvisible() {
        inContext(() -> Waits.invisible(by()));
    }

    /** Waits until the element is visible (healing it as any action does); fails if it doesn't show. */
    public SmartElement waitUntilVisible() {
        inContext(() -> locate(true));
        return this;
    }

    /** Every element the current locator matches. For an element in an iframe the browser is left in the frame. */
    public List<WebElement> findAll() {
        return raw(() -> driver().findElements(by()));
    }

    /**
     * Raw element, for anything the wrapper does not cover. For an element in an iframe the browser is left in the
     * frame, so the element can be used; the next action of any SmartElement returns to the page.
     */
    public WebElement element() {
        return raw(() -> locate(true));
    }

    private <T> T raw(java.util.function.Supplier<T> body) {
        if (frame == null) {
            return inContext(body);
        }
        enterFrame();
        LEFT_IN_FRAME.set(true);
        return body.get();
    }

    /**
     * Runs {@code body} where the element is: inside its iframe (and back on the page afterwards), or on the page,
     * leaving a frame that {@link #element()} stayed in. An element without a frame doesn't touch a frame the test
     * switched to itself.
     */
    private <T> T inContext(java.util.function.Supplier<T> body) {
        if (frame == null) {
            if (LEFT_IN_FRAME.get()) {
                driver().switchTo().defaultContent();
                LEFT_IN_FRAME.set(false);
            }
            return body.get();
        }
        enterFrame();
        try {
            return body.get();
        } finally {
            driver().switchTo().defaultContent();
            LEFT_IN_FRAME.set(false);
        }
    }

    private void enterFrame() {
        WebDriver d = driver();
        d.switchTo().defaultContent();
        WebElement f;
        try {
            f = Waits.until(ExpectedConditions.presenceOfElementLocated(frame));
        } catch (TimeoutException e) {
            throw new org.openqa.selenium.NoSuchElementException("Frame '" + frameName + "' of '" + name
                    + "' not found with " + frame, e);
        }
        d.switchTo().frame(f);
    }

    // ---------------------------------------------------------------- internals

    private <T> T retry(Function<WebElement, T> action, boolean requireVisible) {
        return inContext(() -> {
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
        });
    }

    /**
     * Where this element is defined, for fingerprint healing and the healing report: the page file name
     * ("login", "common") and the locators as written there. Set by the object repository.
     */
    public SmartElement definedIn(String pageFile, List<String> rawLocators) {
        locator.definedIn(pageFile, rawLocators);
        return this;
    }

    private WebElement locate(boolean requireVisible) {
        return locator.locate(requireVisible);
    }

    private void step(String description, Runnable action) {
        LOG.info(description);
        com.accelerator.driver.Replay.beforeAction();
        long start = System.currentTimeMillis();
        long since = after == null ? 0 : after.before();
        try {
            Allure.step(description, () -> {
                action.run();
                if (after != null) {
                    after.after(since, name);   // the element's waitFor: part of the action's step
                }
            });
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
        return name + " " + locator.locators();
    }
}
