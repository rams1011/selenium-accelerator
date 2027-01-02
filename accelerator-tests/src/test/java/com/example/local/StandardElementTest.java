package com.example.local;

import com.accelerator.config.ConfigManager;
import com.accelerator.element.AmbiguousElementException;
import com.accelerator.element.ElementTiming;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.accelerator.element.StandardElement;
import com.accelerator.repository.ObjectRepository;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.JavascriptExecutor;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;

/**
 * StandardElement acts first and retries what WebDriver refuses (actionability.html): it waits for enabled, retries a
 * covered click and names what covers it, fails on two matches (element.strict), finds re-rendered elements again,
 * and doesn't check aria-disabled. Also how the engine is chosen (run, page file, element, code) and what the timing
 * log shows. In a test of its own: it sets timeout.action and element.* settings, which every browser test reads.
 */
@Feature("Framework: StandardElement")
@Test(singleThreaded = true)
public class StandardElementTest extends SharedBrowserTest {

    @AfterMethod(alwaysRun = true)
    public void restore() {
        for (String p : List.of("timeout.action", "timeout.explicit", "element.engine", "element.strict", "element.timing")) {
            System.clearProperty(p);
        }
    }

    /** No pageReady: the page re-renders every 300 ms. */
    private void open() {
        driver().get(ConfigManager.baseUrl() + "/actionability.html");
    }

    private static StandardElement el(String name, By by, By... more) {
        return StandardElement.of(name, by, more);
    }

    private Object js(String script) {
        return ((JavascriptExecutor) driver()).executeScript("return " + script);
    }

    @SuppressWarnings("unchecked")
    private List<Object> clicks() {
        return (List<Object>) js("window.clicks");
    }

    @Test
    public void aClickWaitsUntilTheElementIsEnabledAndIsARealClick() {
        open();
        el("Late enabled", By.id("late-enabled")).click();
        Assert.assertEquals(clicks(), List.of("late-enabled"));
        Assert.assertEquals(js("window.trusted"), List.of(true), "a real click, not a JavaScript one");
    }

    @Test
    public void aClickThatWebDriverRefusesAsCoveredIsTriedAgain() {
        open();
        el("Briefly covered", By.id("covered-briefly")).click();
        Assert.assertEquals(clicks(), List.of("covered-briefly"));
    }

    @Test
    public void aClickOnACoveredElementFailsNamingWhatCoversIt() {
        open();
        System.setProperty("timeout.action", "2");
        long start = System.currentTimeMillis();
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class,
                () -> el("Covered", By.id("covered")).click());
        Assert.assertTrue(e.getMessage().startsWith("'Covered' can't be clicked: covered by <div id=\"backdrop\""), e.getMessage());
        Assert.assertTrue(System.currentTimeMillis() - start < 4500, "one deadline");
        Assert.assertTrue(clicks().isEmpty(), "no JavaScript click behind the overlay");
    }

    @Test
    public void ariaDisabledIsNotCheckedByStandardButIsBySmart() {
        open();
        System.setProperty("timeout.action", "1");
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class,
                () -> SmartElement.of("Aria off", By.id("aria-off")).click());
        Assert.assertTrue(e.getMessage().contains("disabled"), e.getMessage());
        el("Aria off", By.id("aria-off")).click();
        Assert.assertEquals(clicks(), List.of("aria-off"), "StandardElement clicks it: only the disabled attribute counts");
    }

    @Test
    public void typingIntoAReadOnlyOrDisabledFieldFailsSayingSo() {
        open();
        System.setProperty("timeout.action", "1");
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class,
                () -> el("Fixed field", By.id("readonly")).fill("x"));
        Assert.assertTrue(e.getMessage().contains("can't be filled: read-only"), e.getMessage());
        e = Assert.expectThrows(ElementNotInteractableException.class, () -> el("Off field", By.id("disabled-field")).fill("x"));
        Assert.assertTrue(e.getMessage().contains("can't be filled: disabled"), e.getMessage());
    }

    @Test
    public void aHiddenElementFailsAsNotInteractable() {
        open();
        System.setProperty("timeout.action", "1");
        StandardElement save = el("Save button", By.id("hidden-save"), By.cssSelector("button.save-lookalike"));
        Assert.assertFalse(save.isVisible(), "the primary decides: its element is hidden");
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class, save::click);
        Assert.assertTrue(e.getMessage().contains("not interactable"), e.getMessage());
        Assert.assertTrue(clicks().isEmpty(), "the look-alike was not clicked");
    }

    @Test
    public void twoMatchesFailUnlessStrictIsOff() {
        open();
        AmbiguousElementException e = Assert.expectThrows(AmbiguousElementException.class,
                () -> el("Dup button", By.cssSelector("button.dup")).click());
        Assert.assertEquals(e.count(), 2);
        System.setProperty("element.strict", "false");
        el("Dup button", By.cssSelector("button.dup")).click();   // the first match, as findElement
        Assert.assertEquals(clicks(), List.of("dup"));
    }

    @Test
    public void reRenderedElementsAreFoundAgain() {
        open();
        el("Later button", By.id("later")).click();
        for (int i = 0; i < 5; i++) {
            el("Re-rendered button", By.id("rerendered")).click();
        }
        Assert.assertEquals(clicks().stream().filter("rerendered"::equals).count(), 5L, "no stale element");
    }

    @Test
    public void assertionsSelectsAndChecksWorkAsInSmartElement() {
        open();
        el("Status", By.id("status")).shouldHaveText("Saved");
        el("Toast", By.id("toast")).shouldBeHidden();
        PageElement city = el("City", By.id("city"));
        city.select("Pune");
        city.shouldHaveSelected("Pune");
        PageElement role = el("User Role", By.id("role"));
        role.select("ESS");
        role.shouldHaveText("ESS");
        PageElement agree = el("Agree", By.id("agree"));
        agree.check();
        agree.shouldBeChecked();
        System.setProperty("timeout.explicit", "1");
        AssertionError a = Assert.expectThrows(AssertionError.class, () -> el("Status", By.id("status")).shouldHaveText("Done"));
        Assert.assertEquals(a.getMessage(), "'Status' should have text 'Done' (after 1 s, actual: 'Saved')");
    }

    @Test
    public void theEngineIsChosenByTheRunThePageFileTheElementOrCode() {
        Assert.assertEquals(ObjectRepository.element("Local Engine", "Late enabled", Map.of()).engine(), "standard",
                "engine: standard at the top of the page file");
        Assert.assertEquals(ObjectRepository.element("Local Engine", "Moving", Map.of()).engine(), "smart",
                "the element's engine: wins over the page's");
        Assert.assertEquals(ObjectRepository.element("Local Runtime", "Late content", Map.of()).engine(), "smart",
                "element.engine is smart by default");
        System.setProperty("element.engine", "standard");
        Assert.assertEquals(ObjectRepository.element("Local Runtime", "Late content", Map.of()).engine(), "standard",
                "element.engine=standard for the run");
        PageElement std = ObjectRepository.element("Local Runtime", "Late content", Map.of());
        Assert.assertEquals(std.smart().engine(), "smart");
        Assert.assertEquals(std.smart().standard().engine(), "standard");
        Assert.assertEquals(std.nth(1).smart().toString(), "Late content [id=late] nth 1", "the copy keeps nth");
    }

    @Test
    public void theTimingLogShowsStandardSpendsLessOnChecksThanSmart() {
        open();
        el("Late enabled", By.id("late-enabled")).click();   // enabled after 1 s: not part of the comparison
        System.setProperty("element.timing", "true");
        long smart = checkNanos(SmartElement.of("Late enabled", By.id("late-enabled")));
        long standard = checkNanos(el("Late enabled", By.id("late-enabled")));
        System.out.printf("checks on 50 clicks: smart %d ms, standard %d ms%n", smart / 1_000_000, standard / 1_000_000);
        Assert.assertTrue(standard < smart, "smart " + smart / 1_000_000 + " ms, standard " + standard / 1_000_000 + " ms");
        Assert.assertTrue(ElementTiming.summary().startsWith("element timing: 50 calls"), ElementTiming.summary());
    }

    /** The checks of 50 clicks, from the median click: a few slow ones on a busy computer don't decide. */
    private static long checkNanos(PageElement e) {
        ElementTiming.reset();
        long[] each = new long[50];
        for (int i = 0; i < each.length; i++) {
            long before = ElementTiming.checkNanos();
            e.click();
            each[i] = ElementTiming.checkNanos() - before;
        }
        Assert.assertEquals(ElementTiming.calls(), 50L);
        java.util.Arrays.sort(each);
        return each[each.length / 2] * each.length;
    }
}
