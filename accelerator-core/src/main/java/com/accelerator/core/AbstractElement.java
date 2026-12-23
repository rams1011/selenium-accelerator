package com.accelerator.core;

import com.accelerator.config.ConfigManager;
import com.accelerator.core.Actionability.Check;
import com.accelerator.core.ElementLocator.Resolution;
import com.accelerator.driver.DriverManager;
import com.accelerator.model.Kind;
import com.accelerator.reporting.ReportManager;
import io.qameta.allure.Allure;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.InvalidElementStateException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.interactions.MoveTargetOutOfBoundsException;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Select;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * What both engines share: finding (the locators in order, found again on every try), frames, the action loop with
 * one deadline, reads, waits, the should... assertions, reporting and the failure messages. The engines differ only
 * in {@link #notReady}, what is checked before acting, and {@link #firstVisible}. See {@code docs/design/smart-element.md}
 * and {@code docs/design/standard-element.md}.
 */
public abstract sealed class AbstractElement<E extends AbstractElement<E>> implements PageElement
        permits SmartElement, StandardElement {

    private static final Logger LOG = LoggerFactory.getLogger(PageElement.class);

    /** Input types whose value is set directly (typed keys depend on the browser's locale), as Playwright's fill. */
    private static final Pattern DIRECT_VALUE_TYPES = Pattern.compile("date|time|datetime-local|month|week|range|color");

    /** Index of the first visible element of arguments[0], or -1. The same rule as actionability.js. */
    private static final String FIRST_VISIBLE_JS = """
            return arguments[0].findIndex(el => {
              if (!el || !el.isConnected) return false;
              const r = el.getBoundingClientRect(), s = getComputedStyle(el);
              if ((r.width <= 0 || r.height <= 0) && s.display !== 'contents') return false;
              return s.visibility !== 'hidden' && s.visibility !== 'collapse';
            });""";

    private static final String SET_VALUE_JS = """
            const el = arguments[0], value = arguments[1];
            const proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype
              : el instanceof HTMLSelectElement ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
            el.focus();
            Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, value);
            el.dispatchEvent(new Event('input', { bubbles: true }));
            el.dispatchEvent(new Event('change', { bubbles: true }));
            el.blur();""";

    /**
     * True after {@link #element()} returned an element inside an iframe and left the browser there: the next call
     * of any element starts from the page again.
     */
    private static final ThreadLocal<Boolean> LEFT_IN_FRAME = ThreadLocal.withInitial(() -> false);

    private final String name;
    private final ElementLocator locator;
    private final Kind kind;
    private final By frame;
    private final String frameName;
    private final ActionWait after;
    private final Integer nth;
    private final Boolean stable;
    private final boolean forced;

    AbstractElement(String name, ElementLocator locator, Kind kind, By frame, String frameName, ActionWait after,
                    Integer nth, Boolean stable, boolean forced) {
        this.name = name;
        this.locator = locator;
        this.kind = kind;
        this.frame = frame;
        this.frameName = frameName;
        this.after = after;
        this.nth = nth;
        this.stable = stable;
        this.forced = forced;
    }

    /** The locator list of {@code of(name, primary, fallbacks...)}: fallbacks are asked only when the ones before find nothing. */
    static ElementLocator locatorOf(String name, By primary, By... fallbacks) {
        List<By> all = new ArrayList<>();
        all.add(Objects.requireNonNull(primary, "primary locator"));
        all.addAll(Arrays.asList(fallbacks));
        return new ElementLocator(name, all);
    }

    /** A new element of this engine. */
    abstract E create(String name, ElementLocator l, Kind k, By f, String fName, ActionWait a, Integer n, Boolean s,
                      boolean force);

    /**
     * Why {@code el} can't take an action that needs {@code needs} yet ("covered by &lt;div&gt;", "disabled"), or null
     * when it can. Where the two engines differ.
     */
    abstract String notReady(WebElement el, Set<Check> needs);

    /** Index of the first visible element, or -1: the engine's visibility rule. */
    abstract int firstVisible(List<WebElement> elements);

    /** Whether a look records the element's fingerprint for healing. */
    abstract boolean recordsFingerprint();

    @SuppressWarnings("unchecked")
    private E self() {
        return (E) this;
    }

    /** stable: from the page file or {@link #stable(boolean)}; null when not set. */
    final Boolean stableSetting() {
        return stable;
    }

    // ---------------------------------------------------------------- building (each returns a new element)

    private E with(ElementLocator l, Kind k, By f, String fName, ActionWait a, Integer n, Boolean s, boolean force) {
        return create(name, l, k, f, fName, a, n, s, force);
    }

    @Override
    public SmartElement smart() {
        return this instanceof SmartElement s ? s
                : new SmartElement(name, locator, kind, frame, frameName, after, nth, stable, forced);
    }

    @Override
    public StandardElement standard() {
        return this instanceof StandardElement s ? s
                : new StandardElement(name, locator, kind, frame, frameName, after, nth, stable, forced);
    }

    public String name() {
        return name;
    }

    /** What the element is, from {@code kind:} in its page file; null if the file doesn't say. */
    public Kind kind() {
        return kind;
    }

    /** The same element, known to be a {@code k} ({@code kind:} in the page file). */
    public E kind(Kind k) {
        return with(locator, k, frame, frameName, after, nth, stable, forced);
    }

    /**
     * The same element inside an iframe: every call enters it first and returns to the page after. Set by the object
     * repository from {@code frame:} and the page's {@code frames:}.
     *
     * @param frameName the frame's name in the page file, for messages
     * @param frameBy   the iframe's locator, from the page
     */
    public E inFrame(String frameName, By frameBy) {
        return with(locator, kind, frameBy, frameName, after, nth, stable, forced);
    }

    /** Another element in the same frame as this one, e.g. the option list a custom dropdown opens. */
    public E alongside(String otherName, By by, By... more) {
        E other = create(otherName, locatorOf(otherName, by, more), null, null, null, null, null, null, false);
        return frame == null ? other : other.inFrame(frameName, frame);
    }

    /** The same element, waiting for {@code wait} after each action ({@code waitFor:} in the page file). */
    public E waitAfter(ActionWait wait) {
        return with(locator, kind, frame, frameName, wait, nth, stable, forced);
    }

    /**
     * Where the element is defined, for fingerprint healing and the healing report: the page file name ("login",
     * "common") and the locators as written there. Set by the object repository.
     */
    public E definedIn(String pageFile, List<String> rawLocators) {
        ElementLocator l = locator.copy();
        l.definedIn(pageFile, rawLocators);
        return with(l, kind, frame, frameName, after, nth, stable, forced);
    }

    /** The first of several matches, on purpose. Same as {@code nth(0)}. */
    public E first() {
        return nth(0);
    }

    /** One of several matches, on purpose, counted from 0 ({@code nth:} in the page file). */
    public E nth(int index) {
        if (index < 0) {
            throw new IllegalArgumentException("nth is counted from 0, not " + index);
        }
        return with(locator, kind, frame, frameName, after, index, stable, forced);
    }

    /**
     * The same element, but actions don't wait for it to stop moving: for elements that never do (spinners,
     * carousels). {@code stable: false} in the page file.
     */
    public E unstable() {
        return stable(false);
    }

    /**
     * Whether actions wait for the element to stop moving, whatever actionability.stable says ({@code stable:} in the
     * page file). Only SmartElement checks movement.
     */
    @Override
    public E stable(boolean checkMovement) {
        return with(locator, kind, frame, frameName, after, nth, checkMovement, forced);
    }

    /**
     * The same element, acted on without the checks: a click is a JavaScript click, typing sets the value. Only for
     * what a user can't do but a test must (a hidden file input, a control under a permanent overlay). Each forced
     * action is marked [forced] in the report.
     */
    public E force() {
        return with(locator, kind, frame, frameName, after, nth, stable, true);
    }

    // ---------------------------------------------------------------- actions

    public E click() {
        step("Click '" + name + "'", () -> act("clicked", Actionability.CLICK, el -> {
            if (forced) {
                js().executeScript("arguments[0].click();", el);
            } else {
                el.click();
            }
            return null;
        }));
        return self();
    }

    public E doubleClick() {
        step("Double-click '" + name + "'", () -> act("double-clicked", Actionability.CLICK, el -> {
            if (forced) {
                js().executeScript("arguments[0].dispatchEvent(new MouseEvent('dblclick', {bubbles: true}));", el);
            } else {
                new Actions(driver()).doubleClick(el).perform();
            }
            return null;
        }));
        return self();
    }

    public E hover() {
        step("Hover over '" + name + "'", () -> act("hovered", Actionability.HOVER, el -> {
            if (forced) {
                js().executeScript("arguments[0].dispatchEvent(new MouseEvent('mouseover', {bubbles: true}));"
                        + "arguments[0].dispatchEvent(new MouseEvent('mouseenter'));", el);
            } else {
                new Actions(driver()).moveToElement(el).perform();
            }
            return null;
        }));
        return self();
    }

    /**
     * Replaces the field's text with {@code text}: waits until it is visible, enabled and editable, clears it and
     * types. Date, time, range and colour inputs get the value set directly (typed keys depend on the browser's
     * locale), with input and change events. A {@code <select>} selects the option with that text.
     */
    public E fill(String text) {
        step("Fill '" + name + "' with '" + text + "'", () -> doFill(text));
        return self();
    }

    /** As {@link #fill}, without showing the value in reports and logs (passwords, tokens). */
    public E fillSecret(String text) {
        com.accelerator.secrets.SecretMasker.register(text);   // masked in reports and logs from now on
        step("Fill '" + name + "' with *****", () -> doFill(text));
        return self();
    }

    private void doFill(String text) {
        act("filled", Actionability.FILL, el -> {
            String tag = el.getTagName().toLowerCase(Locale.ROOT);
            String type = String.valueOf(el.getDomAttribute("type")).toLowerCase(Locale.ROOT);
            if (tag.equals("select")) {
                new Select(el).selectByVisibleText(text);
            } else if (forced || (tag.equals("input") && DIRECT_VALUE_TYPES.matcher(type).matches())) {
                js().executeScript(SET_VALUE_JS, el, text);
            } else {
                clearField(el);
                if (!text.isEmpty()) {
                    el.sendKeys(text);
                }
            }
            return null;
        });
    }

    /** Empties the field. */
    public E clear() {
        step("Clear '" + name + "'", () -> act("cleared", Actionability.FILL, el -> {
            if (forced) {
                js().executeScript(SET_VALUE_JS, el, "");
            } else {
                clearField(el);
            }
            return null;
        }));
        return self();
    }

    /** clear() first; select-all and delete when the page put the text back or the field is contenteditable. */
    private static void clearField(WebElement el) {
        if (!"true".equals(el.getDomProperty("isContentEditable"))) {
            el.clear();
            String left = el.getDomProperty("value");
            if (left == null || left.isEmpty()) {
                return;
            }
        }
        el.sendKeys(Keys.chord(Keys.CONTROL, "a"), Keys.DELETE);
    }

    /** Presses a key with the element focused (Enter in a search box, Escape in a pop-up). */
    public E press(Keys key) {
        step("Press " + key.name() + " on '" + name + "'", () -> act("pressed", Actionability.SELECT, el -> {
            el.sendKeys(key);
            return null;
        }));
        return self();
    }

    /**
     * Selects the option with this text: in a {@code <select>} (waiting for the option to arrive), or in a custom
     * dropdown, which is opened and the option clicked (role=option, a list item, or an element showing just the
     * text, outside the box itself).
     */
    public E select(String optionText) {
        String w = optionText.trim();
        step("Select '" + w + "' in '" + name + "'", () -> {
            if (isNativeSelect()) {
                act("selected", Actionability.SELECT, el -> {
                    Select s = new Select(el);
                    String text = optionMatching(s, o -> o.equals(w));
                    if (text == null) {
                        throw new NotYet("no option '" + w + "' in " + optionsOf(s));
                    }
                    s.selectByVisibleText(text);
                    return null;
                });
            } else {
                pickCustom(w, true, "'" + w + "'");
            }
        });
        return self();
    }

    /**
     * Selects the first option whose text contains {@code part}, e.g. "PRJ-ORBIT" for "PRJ-ORBIT · Orbit mobile app";
     * waits for options loaded from an API. Returns the full text of the option chosen.
     */
    public String selectContaining(String part) {
        String[] chosen = new String[1];
        step("Select the option containing '" + part + "' in '" + name + "'", () -> {
            if (isNativeSelect()) {
                chosen[0] = act("selected", Actionability.SELECT, el -> {
                    Select s = new Select(el);
                    String text = optionMatching(s, o -> o.contains(part));
                    if (text == null) {
                        throw new NotYet("no option containing '" + part + "' in " + optionsOf(s));
                    }
                    s.selectByVisibleText(text);
                    return text;
                });
            } else {
                chosen[0] = pickCustom(part, false, "containing '" + part + "'");
            }
        });
        return chosen[0];
    }

    /** Selects the option with this value in a {@code <select>}. */
    public E selectValue(String value) {
        step("Select value '" + value + "' in '" + name + "'", () -> act("selected", Actionability.SELECT, el -> {
            if (!el.getTagName().equalsIgnoreCase("select")) {
                throw new UnsupportedOperationException("'" + name + "' isn't a <select>: selectValue needs one; use select(text)");
            }
            Select s = new Select(el);
            if (s.getOptions().stream().noneMatch(o -> value.equals(o.getDomAttribute("value")))) {
                throw new NotYet("no option with value '" + value + "'");
            }
            s.selectByValue(value);
            return null;
        }));
        return self();
    }

    private boolean isNativeSelect() {
        return act("found", Actionability.NOTHING, el -> el.getTagName().equalsIgnoreCase("select"), ConfigManager.explicitTimeout());
    }

    private static String optionMatching(Select s, Predicate<String> match) {
        for (WebElement o : s.getOptions()) {
            String text = o.getText().trim();
            if (match.test(text)) {
                return o.getText();
            }
        }
        return null;
    }

    private static List<String> optionsOf(Select s) {
        return s.getOptions().stream().map(o -> o.getText().trim()).limit(10).toList();
    }

    /** Opens a custom dropdown and clicks the option; the option is looked for again until it shows. */
    private String pickCustom(String text, boolean exact, String what) {
        act("opened", Actionability.CLICK, el -> {
            el.click();
            return null;
        });
        String literal = xpathLiteral(text);
        String cond = exact ? "normalize-space()=" + literal : "contains(normalize-space(), " + literal + ")";
        List<By> where = List.of(
                By.xpath("//*[@role='option'][" + cond + "]"),
                By.xpath("//li[" + cond + "] | //option[" + cond + "]"),
                By.xpath("//*[not(*)][" + cond + "]"));
        return inContext(() -> {
            Deadline d = new Deadline(actionTimeout());
            String last = "no option " + what + " shown";
            WebElement box = null;
            while (true) {
                try {
                    if (box == null) {
                        box = look().element();
                    }
                    WebElement option = visibleOption(where, box);
                    if (option != null) {
                        String why = notReady(option, Actionability.CLICK);
                        if (why == null) {
                            String chosen = option.getText().trim();
                            option.click();
                            return chosen;
                        }
                        last = "option " + what + " can't be clicked: " + why;
                    }
                } catch (StaleElementReferenceException | ElementNotInteractableException e) {
                    last = "option " + what + ": " + e.getClass().getSimpleName();
                    box = null;
                }
                if (d.passed()) {
                    throw new NoSuchElementException("'" + name + "': " + last + " (after " + d.seconds() + " s)");
                }
                d.pause();
            }
        });
    }

    /** The one visible option the first locator that shows any finds, outside the dropdown box itself. */
    private WebElement visibleOption(List<By> where, WebElement box) {
        for (By by : where) {
            List<WebElement> visible = new ArrayList<>();
            for (WebElement o : driver().findElements(by)) {
                if (o.isDisplayed() && (box == null || !Boolean.TRUE.equals(js().executeScript(
                        "return arguments[0].contains(arguments[1]);", box, o)))) {
                    visible.add(o);
                }
            }
            if (!visible.isEmpty()) {
                return visible.get(0);
            }
        }
        return null;
    }

    private static String xpathLiteral(String s) {
        if (!s.contains("'")) {
            return "'" + s + "'";
        }
        return "concat('" + s.replace("'", "', \"'\", '") + "')";
    }

    /** Ticks a checkbox or radio (clicking it, or its label); does nothing if it is already ticked. */
    public E check() {
        return setChecked(true);
    }

    /** Unticks a checkbox; does nothing if it is already unticked. */
    public E uncheck() {
        return setChecked(false);
    }

    private E setChecked(boolean wanted) {
        step((wanted ? "Check '" : "Uncheck '") + name + "'", () -> act(wanted ? "checked" : "unchecked", Actionability.CLICK, el -> {
            if (checked(el) == wanted) {
                return null;
            }
            if (forced) {
                js().executeScript("arguments[0].click();", el);
            } else {
                el.click();
            }
            if (checked(el) != wanted) {
                throw new IllegalStateException("'" + name + "' is still " + (wanted ? "unticked" : "ticked") + " after the click");
            }
            return null;
        }));
        return self();
    }

    private static boolean checked(WebElement el) {
        String aria = el.getDomAttribute("aria-checked");
        return aria != null ? "true".equals(aria) : el.isSelected();
    }

    /** Uploads a file through a file input (often hidden: only attached is needed). */
    public E upload(Path file) {
        String path = file.toAbsolutePath().toString();
        step("Upload " + file.getFileName() + " to '" + name + "'", () -> act("given a file", Actionability.NOTHING, el -> {
            el.sendKeys(path);
            return null;
        }));
        return self();
    }

    public E scrollIntoView() {
        act("scrolled to", Actionability.NOTHING, el -> {
            js().executeScript("arguments[0].scrollIntoView({block:'center', inline:'center'});", el);
            return null;
        });
        return self();
    }

    /** After the last action, waits until {@code condition} holds (timeout.explicit), as {@code waitFor:} does. */
    public E thenWait(ExpectedCondition<?> condition) {
        Allure.step("Wait for " + condition, () -> Waits.until(condition));
        return self();
    }

    // ---------------------------------------------------------------- reads (wait until found, then read once)

    /** The visible text, trimmed. */
    public String text() {
        return read(el -> el.getText().trim());
    }

    /** The value property (what is in a field now). */
    public String value() {
        return read(el -> el.getDomProperty("value"));
    }

    public String attribute(String attributeName) {
        return read(el -> el.getDomAttribute(attributeName));
    }

    /** The text of the selected option of a {@code <select>}, or the text a custom dropdown shows; "" when none. */
    public String selectedText() {
        return read(AbstractElement::selectedTextOf);
    }

    private static String selectedTextOf(WebElement el) {
        if (el.getTagName().equalsIgnoreCase("select")) {
            List<WebElement> selected = new Select(el).getAllSelectedOptions();
            return selected.isEmpty() ? "" : selected.get(0).getText().trim();
        }
        return el.getText().trim();
    }

    public boolean isEnabled() {
        return read(AbstractElement::enabled);
    }

    private static boolean enabled(WebElement el) {
        return el.isEnabled() && !"true".equals(el.getDomAttribute("aria-disabled"));
    }

    /** Ticked (a checkbox or radio, or aria-checked=true). */
    public boolean isChecked() {
        return read(AbstractElement::checked);
    }

    /** How many elements the deciding locator (the first that finds any) matches now; 0 if none. No waiting. */
    public int count() {
        return inContext(() -> elementsNow().size());
    }

    private <T> T read(Function<WebElement, T> f) {
        return act("read", Actionability.NOTHING, f, ConfigManager.explicitTimeout());
    }

    // ---------------------------------------------------------------- state now, and waits

    /** Whether the element is visible right now. No waiting and no healing; several matches: whether any is visible. */
    public boolean isVisible() {
        return inContext(this::visibleNow);
    }

    private boolean visibleNow() {
        try {
            Resolution r = look();
            if (r.found()) {
                return firstVisible(List.of(r.element())) >= 0;
            }
            return r.ambiguous() && firstVisible(driver().findElements(r.by())) >= 0;
        } catch (StaleElementReferenceException e) {
            return false;
        }
    }

    /** Waits until the element is visible (healing it as an action does); fails with what was seen. */
    public E waitUntilVisible(int seconds) {
        act("visible", Actionability.VISIBLE, el -> null, seconds, "be visible");
        return self();
    }

    /** {@link #waitUntilVisible(int)} with timeout.explicit. */
    public E waitUntilVisible() {
        return waitUntilVisible(ConfigManager.explicitTimeout());
    }

    /** Like {@link #waitUntilVisible(int)}, but answers false instead of failing. */
    public boolean becomesVisible(int seconds) {
        return inContext(() -> {
            Deadline d = new Deadline(seconds);
            while (true) {
                if (visibleNow()) {
                    return true;
                }
                if (d.passed()) {
                    return false;
                }
                d.pause();
            }
        });
    }

    /** Waits until no locator of the element finds a visible element (gone or hidden); fails naming what still shows. */
    public E waitUntilHidden(int seconds) {
        String shown = inContext(() -> {
            Deadline d = new Deadline(seconds);
            while (true) {
                String s = shownByHere();
                if (s == null || d.passed()) {
                    return s;
                }
                d.pause();
            }
        });
        if (shown != null) {
            throw new TimeoutException("'" + name + "' should be hidden: still shown by " + shown + " (after " + seconds + " s)");
        }
        return self();
    }

    /** {@link #waitUntilHidden(int)} with timeout.explicit. */
    public E waitUntilHidden() {
        return waitUntilHidden(ConfigManager.explicitTimeout());
    }

    /**
     * The first of the element's locators that finds a visible element now, or null. Every locator counts, not only
     * the deciding one: for checks where "not shown" is the answer wanted. No waiting.
     */
    public String shownBy() {
        return inContext(this::shownByHere);
    }

    private String shownByHere() {
        for (By by : locator.locators()) {
            List<WebElement> found;
            try {
                found = driver().findElements(by);
            } catch (org.openqa.selenium.InvalidSelectorException e) {
                continue;
            }
            if (nth != null) {
                found = nth < found.size() ? List.of(found.get(nth)) : List.of();
            }
            try {
                if (!found.isEmpty() && firstVisible(found) >= 0) {
                    return by.toString();
                }
            } catch (StaleElementReferenceException ignored) {
                // gone while looking: not shown by this locator
            }
        }
        return null;
    }

    /** The accelerator's visibility rule (a box with size, not visibility:hidden), in one script. */
    static int firstVisibleByScript(List<WebElement> elements) {
        if (elements.isEmpty()) {
            return -1;
        }
        Object i = js().executeScript(FIRST_VISIBLE_JS, elements);
        return i instanceof Number n ? n.intValue() : -1;
    }

    /** One look, no waiting, as element.strict and the engine's fingerprint setting say. */
    private Resolution look() {
        return locator.resolve(nth, ConfigManager.getBoolean("element.strict", true), recordsFingerprint());
    }

    // ---------------------------------------------------------------- assertions (retry until true)

    public E shouldBeVisible() {
        return should("be visible", this::visibleNow, v -> v, v -> v ? "visible" : "not visible");
    }

    public E shouldBeHidden() {
        return should("be hidden", this::shownByHere, Objects::isNull, s -> "shown by " + s);
    }

    public E shouldBeEnabled() {
        return should("be enabled", () -> now(AbstractElement::enabled), Boolean.TRUE::equals, AbstractElement::enabledText);
    }

    public E shouldBeDisabled() {
        return should("be disabled", () -> now(AbstractElement::enabled), Boolean.FALSE::equals, AbstractElement::enabledText);
    }

    public E shouldBeChecked() {
        return should("be checked", () -> now(AbstractElement::checked), Boolean.TRUE::equals, AbstractElement::checkedText);
    }

    public E shouldNotBeChecked() {
        return should("not be checked", () -> now(AbstractElement::checked), Boolean.FALSE::equals, AbstractElement::checkedText);
    }

    public E shouldHaveText(String expected) {
        return should("have text '" + expected + "'", () -> now(el -> el.getText().trim()), expected::equals, AbstractElement::quoted);
    }

    public E shouldContainText(String part) {
        return should("contain text '" + part + "'", () -> now(el -> el.getText().trim()),
                t -> t != null && t.contains(part), AbstractElement::quoted);
    }

    public E shouldHaveValue(String expected) {
        return should("have value '" + expected + "'", () -> now(el -> el.getDomProperty("value")), expected::equals,
                AbstractElement::quoted);
    }

    public E shouldHaveSelected(String expected) {
        return should("have '" + expected + "' selected", () -> now(AbstractElement::selectedTextOf), expected::equals,
                AbstractElement::quoted);
    }

    public E shouldHaveCount(int expected) {
        return should("have " + expected + " match(es)", () -> elementsNow().size(), c -> c == expected, String::valueOf);
    }

    public E shouldHaveAttribute(String attributeName, String expected) {
        return should("have " + attributeName + "='" + expected + "'", () -> now(el -> el.getDomAttribute(attributeName)),
                expected::equals, AbstractElement::quoted);
    }

    private static String enabledText(Boolean b) {
        return b == null ? "not found" : b ? "enabled" : "disabled";
    }

    private static String checkedText(Boolean b) {
        return b == null ? "not found" : b ? "checked" : "not checked";
    }

    private static String quoted(Object s) {
        return s == null ? "not found" : "'" + s + "'";
    }

    /**
     * Retries {@code actual} until {@code ok} or timeout.explicit; passes the moment it holds. A failure reads
     * "'Status' should have text 'Saved' (after 15 s, actual: 'Saving…')".
     */
    private <T> E should(String what, Supplier<T> actual, Predicate<T> ok, Function<T, String> show) {
        String description = "'" + name + "' should " + what;
        Allure.step(description, () -> inContext(() -> {
            Deadline d = new Deadline(ConfigManager.explicitTimeout());
            while (true) {
                T value;
                try {
                    value = actual.get();
                } catch (StaleElementReferenceException e) {
                    value = null;
                }
                if (safeTest(ok, value)) {
                    return null;
                }
                if (d.passed()) {
                    throw new AssertionError(description + " (after " + d.seconds() + " s, actual: " + show.apply(value) + ")");
                }
                d.pause();
            }
        }));
        return self();
    }

    private static <T> boolean safeTest(Predicate<T> ok, T value) {
        try {
            return ok.test(value);
        } catch (NullPointerException e) {
            return false;
        }
    }

    /** One look, no waiting: f of the deciding element, or null when nothing is found. Several matches fail. */
    private <T> T now(Function<WebElement, T> f) {
        Resolution r = look();
        if (r.ambiguous()) {
            throw ambiguous(r);
        }
        return r.found() ? f.apply(r.element()) : null;
    }

    // ---------------------------------------------------------------- no checks

    /**
     * The element now, for what the API doesn't cover: waits until it is found (not until it is actionable). It may
     * go stale. For an element in an iframe the browser is left in the frame; the next call of any element returns
     * to the page.
     */
    public WebElement element() {
        return raw(() -> act("found", Actionability.NOTHING, el -> el, ConfigManager.explicitTimeout(), null, false));
    }

    /** Every match of the deciding locator now (no waiting). For an element in an iframe the browser is left there. */
    public List<WebElement> findAll() {
        return raw(this::elementsNow);
    }

    private List<WebElement> elementsNow() {
        for (By by : locator.locators()) {
            try {
                List<WebElement> found = driver().findElements(by);
                if (!found.isEmpty()) {
                    return found;
                }
            } catch (org.openqa.selenium.InvalidSelectorException ignored) {
                // a locator this page can't evaluate finds nothing
            }
        }
        return List.of();
    }

    // ---------------------------------------------------------------- the loop

    /** Thrown inside an action when the element is fine but what it needs isn't there yet (an option): try again. */
    private static final class NotYet extends RuntimeException {
        NotYet(String why) {
            super(why, null, false, false);
        }
    }

    private <T> T act(String done, Set<Check> needs, Function<WebElement, T> action) {
        return act(done, needs, action, actionTimeout());
    }

    private <T> T act(String done, Set<Check> needs, Function<WebElement, T> action, int seconds) {
        return act(done, needs, action, seconds, null);
    }

    private <T> T act(String done, Set<Check> needs, Function<WebElement, T> action, int seconds, String should) {
        return inContext(() -> act(done, needs, action, seconds, should, true));
    }

    /**
     * The loop every call runs: look again, check what the action needs, act; otherwise remember why and try again
     * a little later, until the deadline. Fingerprint healing is tried when no locator has found anything for
     * healing.after.ms. Several matches fail at once.
     *
     * @param done   the past tense for messages ("clicked")
     * @param should for waits: "be visible", so the message reads "should be visible"
     */
    private <T> T act(String done, Set<Check> needs, Function<WebElement, T> action, int seconds, String should,
                      boolean highlight) {
        Deadline d = new Deadline(seconds);
        Set<Check> checks = forced ? Actionability.NOTHING : needs;
        long healAfter = ConfigManager.getInt("healing.after.ms", 2000);
        long lastSeen = 0;
        long lastHeal = -1;
        String last = null;
        boolean everFound = false;
        ElementTiming.Clock clock = ElementTiming.start();
        while (true) {
            Resolution r;
            try {
                r = look();
            } catch (StaleElementReferenceException e) {
                r = Resolution.NONE;
            }
            if (r.ambiguous()) {
                throw ambiguous(r);
            }
            if (!r.found() && nth == null) {
                long sinceSeen = d.elapsedMs() - lastSeen;
                if (sinceSeen >= healAfter && (lastHeal < 0 || d.elapsedMs() - lastHeal >= 1000)) {
                    lastHeal = d.elapsedMs();
                    r = locator.heal().orElse(r);
                }
            }
            clock.found();
            if (r.found()) {
                everFound = true;
                lastSeen = d.elapsedMs();
                try {
                    String why = checks.isEmpty() ? null : notReady(r.element(), checks);
                    clock.checked();
                    if (why == null) {
                        if (highlight) {
                            highlight(r.element());
                        }
                        T result = action.apply(r.element());
                        clock.acted(this, done);
                        return result;
                    }
                    last = why;
                } catch (StaleElementReferenceException e) {
                    last = "detached while acting";
                } catch (ElementClickInterceptedException e) {
                    last = covered(e);
                } catch (MoveTargetOutOfBoundsException e) {
                    last = "outside the window";
                } catch (ElementNotInteractableException e) {
                    last = "not interactable (hidden or no size)";
                } catch (InvalidElementStateException e) {
                    last = "read-only or disabled (" + firstLine(e.getMessage()) + ")";
                } catch (NotYet e) {
                    last = e.getMessage();
                }
                clock.acted(null, null);   // a try that didn't act: its time counts as acting
            }
            if (d.passed()) {
                throw failure(done, should, everFound, last, d);
            }
            d.pause();
        }
    }

    /** "covered by &lt;div class="backdrop"&gt;", from WebDriver's message when it names the element. */
    static String covered(ElementClickInterceptedException e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        int at = m.indexOf("Other element would receive the click: ");
        if (at >= 0) {
            String rest = m.substring(at + "Other element would receive the click: ".length());
            int end = rest.indexOf('>');
            return "covered by " + (end >= 0 ? rest.substring(0, end + 1) : firstLine(rest));
        }
        return "covered (the click went to another element)";
    }

    private RuntimeException failure(String done, String should, boolean everFound, String last, Deadline d) {
        String where = locator.page() == null ? "" : "; page file " + locator.page() + ".yaml";
        String after = " (after " + d.seconds() + " s" + where + ")";
        if (!everFound) {
            String msg = "'" + name + "' not found with " + locator.raw() + (nth == null ? "" : " (nth " + nth + ")") + after;
            return should != null ? new TimeoutException("'" + name + "' should " + should + ": not found with "
                    + locator.raw() + after) : new NoSuchElementException(msg);
        }
        if (should != null) {
            return new TimeoutException("'" + name + "' should " + should + ": " + last + after);
        }
        return new ElementNotInteractableException("'" + name + "' can't be " + done + ": " + last + after);
    }

    private AmbiguousElementException ambiguous(Resolution r) {
        String where = locator.page() == null ? "" : " (" + locator.page() + ".yaml)";
        String raw = r.index() >= 0 && r.index() < locator.raw().size() ? locator.raw().get(r.index()) : String.valueOf(r.by());
        return new AmbiguousElementException("'" + name + "': " + r.count() + " elements match " + raw + where
                + "; use nth: or a more exact locator", r.count());
    }

    private static int actionTimeout() {
        return ConfigManager.getInt("timeout.action", ConfigManager.explicitTimeout());
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    // ---------------------------------------------------------------- frames

    private <T> T raw(Supplier<T> body) {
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
    private <T> T inContext(Supplier<T> body) {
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
            throw new NoSuchElementException("Frame '" + frameName + "' of '" + name + "' not found with " + frame, e);
        }
        d.switchTo().frame(f);
    }

    // ---------------------------------------------------------------- reporting

    private void step(String description, Runnable action) {
        String shown = description + (forced ? " [forced]" : "")
                + (engine().equals(ElementEngine.defaultEngine()) ? "" : " [" + engine() + "]");
        LOG.info(shown);
        com.accelerator.driver.Replay.beforeAction();
        long start = System.currentTimeMillis();
        long since = after == null ? 0 : after.before();
        try {
            Allure.step(shown, () -> {
                action.run();
                if (after != null) {
                    after.after(since, name);   // the element's waitFor: part of the action's step
                }
            });
        } catch (RuntimeException | Error e) {
            com.accelerator.driver.Replay.action(shown, start, System.currentTimeMillis(), e);
            throw e;
        }
        com.accelerator.driver.Replay.action(shown, start, System.currentTimeMillis(), null);
        if (ConfigManager.getBoolean("screenshot.each.step", false)) {
            ReportManager.attachScreenshot(shown);
        }
    }

    private static void highlight(WebElement el) {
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
        return name + " " + locator.locators() + (nth == null ? "" : " nth " + nth)
                + (engine().equals("smart") ? "" : " [" + engine() + "]");
    }
}
