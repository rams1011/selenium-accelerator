package com.accelerator.element;

import com.accelerator.model.Kind;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedCondition;

import java.nio.file.Path;
import java.util.List;

/**
 * One element of a page: what steps, components and page objects act on. Two engines implement it, and switching
 * between them needs no code change:
 * <ul>
 *   <li>{@link SmartElement} (default) checks first, then acts: waits until the element is visible, still, in view,
 *       not covered and enabled, the way Playwright does.</li>
 *   <li>{@link StandardElement} acts first, the way plain Selenium does, and tries again when WebDriver refuses
 *       (covered, hidden, replaced, read-only). Cheaper, with fewer guarantees.</li>
 * </ul>
 * Pick the engine with {@code element.engine}, {@code engine:} in a page file or on one element, or in code with
 * {@link #standard()} / {@link #smart()}. Both find the element again on every try, have one deadline per call and
 * fail with the same messages. Builder methods return a new element. See {@code docs/design/standard-element.md}.
 */
public interface PageElement {

    // ---------------------------------------------------------------- building (each returns a new element)

    String name();

    /** What the element is, from {@code kind:} in its page file; null if the file doesn't say. */
    Kind kind();

    /** "smart" or "standard". */
    String engine();

    PageElement kind(Kind k);

    /** The same element inside an iframe ({@code frame:} in the page file). */
    PageElement inFrame(String frameName, By frameBy);

    /** Another element of the same engine in the same frame as this one. */
    PageElement alongside(String otherName, By by, By... more);

    /** The same element, waiting for {@code wait} after each action ({@code waitFor:}). */
    PageElement waitAfter(ActionWait wait);

    /** Where the element is defined, for healing and messages: the page file and its locators as written there. */
    PageElement definedIn(String pageFile, List<String> rawLocators);

    /** The first of several matches, on purpose. */
    PageElement first();

    /** One of several matches, counted from 0 ({@code nth:}). */
    PageElement nth(int index);

    /** Actions don't wait for it to stop moving ({@code stable: false}). */
    PageElement unstable();

    /** Whether actions wait for it to stop moving, whatever actionability.stable says ({@code stable:}). */
    PageElement stable(boolean checkMovement);

    /** Acted on without checks, with JavaScript; marked [forced] in the report. */
    PageElement force();

    /** The same element on the SmartElement engine. */
    SmartElement smart();

    /** The same element on the StandardElement engine. */
    StandardElement standard();

    // ---------------------------------------------------------------- actions

    PageElement click();

    PageElement doubleClick();

    PageElement hover();

    /** Replaces the field's text (date, time, range and colour inputs get the value set directly). */
    PageElement fill(String text);

    /** As {@link #fill}, masked in reports and logs. */
    PageElement fillSecret(String text);

    PageElement clear();

    PageElement press(Keys key);

    /** Selects the option with this text, in a {@code <select>} or a custom dropdown. */
    PageElement select(String optionText);

    /** Selects the first option containing {@code part}; returns the full text of the option chosen. */
    String selectContaining(String part);

    /** Selects the option with this value in a {@code <select>}. */
    PageElement selectValue(String value);

    PageElement check();

    PageElement uncheck();

    PageElement upload(Path file);

    PageElement scrollIntoView();

    /** After the last action, waits until {@code condition} holds (timeout.explicit). */
    PageElement thenWait(ExpectedCondition<?> condition);

    // ---------------------------------------------------------------- reads (wait until found, then read once)

    String text();

    String value();

    String attribute(String attributeName);

    String selectedText();

    boolean isEnabled();

    boolean isChecked();

    /** How many elements the deciding locator matches now; no waiting. */
    int count();

    // ---------------------------------------------------------------- state now, and waits

    /** Visible right now; no waiting. */
    boolean isVisible();

    PageElement waitUntilVisible(int seconds);

    PageElement waitUntilVisible();

    /** Like waitUntilVisible, but answers false instead of failing. */
    boolean becomesVisible(int seconds);

    PageElement waitUntilHidden(int seconds);

    PageElement waitUntilHidden();

    /** The first locator that finds a visible element now, or null. */
    String shownBy();

    // ---------------------------------------------------------------- assertions (retry until true, timeout.explicit)

    PageElement shouldBeVisible();

    PageElement shouldBeHidden();

    PageElement shouldBeEnabled();

    PageElement shouldBeDisabled();

    PageElement shouldBeChecked();

    PageElement shouldNotBeChecked();

    PageElement shouldHaveText(String expected);

    PageElement shouldContainText(String part);

    PageElement shouldHaveValue(String expected);

    PageElement shouldHaveSelected(String expected);

    PageElement shouldHaveCount(int expected);

    PageElement shouldHaveAttribute(String attributeName, String expected);

    // ---------------------------------------------------------------- no checks

    /** The element now (waits until found, not until actionable). */
    WebElement element();

    /** Every match of the deciding locator now. */
    List<WebElement> findAll();
}
