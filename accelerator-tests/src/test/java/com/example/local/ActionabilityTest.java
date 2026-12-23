package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.AmbiguousElementException;
import com.accelerator.core.PageElement;
import com.accelerator.core.SmartElement;
import com.accelerator.healing.HealingReport;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.TimeoutException;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.util.List;

/**
 * PageElement acts the way Playwright does (actionability.html): it waits for its element to be visible, still,
 * uncovered and enabled, never clicks with JavaScript unless forced, fails on two matches, lets the first locator
 * that finds anything decide, and says why when it gives up. In a test of its own in the suite: it shortens
 * timeout.action, which every browser test reads.
 */
@Feature("Framework: actionability")
@Test(singleThreaded = true)
public class ActionabilityTest extends BaseTest {

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("timeout.action");
        System.clearProperty("timeout.explicit");
        System.clearProperty("healing.fail");
        HealingReport.startTest();
    }

    /** No pageReady: the page re-renders every 300 ms, so it never goes quiet, and actions don't need it. */
    private void open() {
        driver().get(ConfigManager.baseUrl() + "/actionability.html");
    }

    private static PageElement el(String name, By by, By... more) {
        return SmartElement.of(name, by, more);
    }

    private Object js(String script) {
        return ((JavascriptExecutor) driver()).executeScript("return " + script);
    }

    @SuppressWarnings("unchecked")
    private List<Object> clicks() {
        return (List<Object>) js("window.clicks");
    }

    @Test
    public void aClickWaitsUntilNothingCoversTheElementAndIsARealClick() {
        open();
        el("Briefly covered", By.id("covered-briefly")).click();
        Assert.assertEquals(clicks(), List.of("covered-briefly"));
        Assert.assertEquals(js("window.trusted"), List.of(true), "a real click, not a JavaScript one");
    }

    @Test
    public void aClickOnACoveredElementFailsNamingWhatCoversIt() {
        open();
        System.setProperty("timeout.action", "2");
        long start = System.currentTimeMillis();
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class,
                () -> el("Covered", By.id("covered")).click());
        Assert.assertTrue(e.getMessage().startsWith("'Covered' can't be clicked: covered by <div#backdrop.overlay>"), e.getMessage());
        Assert.assertTrue(System.currentTimeMillis() - start < 4000, "one deadline");
        Assert.assertTrue(clicks().isEmpty(), "no JavaScript click behind the overlay");
    }

    @Test
    public void forceClicksWithoutTheChecks() {
        open();
        el("Covered", By.id("covered")).force().click();
        Assert.assertEquals(clicks(), List.of("covered"));
        Assert.assertEquals(js("window.trusted"), List.of(false), "forced: a JavaScript click");
    }

    @Test
    public void aClickWaitsUntilTheElementStopsMoving() {
        open();
        el("Moving", By.id("moving")).click();
        Assert.assertEquals(clicks(), List.of("moving"));
        Assert.assertEquals(js("getComputedStyle(document.getElementById('moving')).transform"), "matrix(1, 0, 0, 1, 300, 0)",
                "clicked after the animation ended");
    }

    @Test
    public void anElementThatNeverStopsIsClickedWhenMarkedUnstable() {
        open();
        System.setProperty("timeout.action", "2");
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class,
                () -> el("Spinner", By.id("spinner")).click());
        Assert.assertTrue(e.getMessage().contains(": moving"), e.getMessage());
        el("Spinner", By.id("spinner")).unstable().click();
        Assert.assertEquals(clicks(), List.of("spinner"));
    }

    @Test
    public void aClickWaitsUntilTheElementIsEnabled() {
        open();
        el("Late enabled", By.id("late-enabled")).click();
        Assert.assertEquals(clicks(), List.of("late-enabled"));
    }

    @Test
    public void typingIntoAReadOnlyFieldFailsSayingSo() {
        open();
        System.setProperty("timeout.action", "1");
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class,
                () -> el("Fixed field", By.id("readonly")).fill("x"));
        Assert.assertTrue(e.getMessage().contains("can't be filled: read-only"), e.getMessage());
        e = Assert.expectThrows(ElementNotInteractableException.class, () -> el("Off field", By.id("disabled-field")).fill("x"));
        Assert.assertTrue(e.getMessage().contains("can't be filled: disabled"), e.getMessage());
    }

    @Test
    public void twoMatchesFailAtOnceUnlessNthSaysWhichIsMeant() {
        open();
        long start = System.currentTimeMillis();
        AmbiguousElementException e = Assert.expectThrows(AmbiguousElementException.class,
                () -> el("Dup button", By.cssSelector("button.dup")).click());
        Assert.assertTrue(System.currentTimeMillis() - start < 2000, "no waiting");
        Assert.assertEquals(e.count(), 2);
        Assert.assertTrue(e.getMessage().contains("2 elements match"), e.getMessage());
        el("Dup button", By.cssSelector("button.dup")).nth(1).click();
        Assert.assertEquals(clicks(), List.of("dup"));
        Assert.assertEquals(el("Dup button", By.cssSelector("button.dup")).count(), 2);
    }

    @Test
    public void aHiddenElementFoundByThePrimaryIsNotReplacedByALookAlike() {
        open();
        System.setProperty("timeout.action", "1");
        PageElement save = el("Save button", By.id("hidden-save"), By.cssSelector("button.save-lookalike"));
        Assert.assertFalse(save.isVisible(), "the primary decides: its element is hidden");
        ElementNotInteractableException e = Assert.expectThrows(ElementNotInteractableException.class, save::click);
        Assert.assertTrue(e.getMessage().contains(": hidden"), e.getMessage());
        Assert.assertTrue(clicks().isEmpty(), "the look-alike was not clicked");
    }

    @Test
    public void anElementAddedLaterOrReRenderedIsFoundAgain() {
        open();
        el("Later button", By.id("later")).click();
        for (int i = 0; i < 5; i++) {
            el("Re-rendered button", By.id("rerendered")).click();
        }
        Assert.assertEquals(clicks().stream().filter("rerendered"::equals).count(), 5L, "no stale element");
    }

    @Test
    public void notFoundIsReportedWithTheLocatorsAfterOneDeadline() {
        open();
        System.setProperty("timeout.action", "1");
        long start = System.currentTimeMillis();
        NoSuchElementException e = Assert.expectThrows(NoSuchElementException.class,
                () -> el("Ghost", By.id("ghost"), By.id("ghost-2"), By.id("ghost-3")).click());
        Assert.assertTrue(System.currentTimeMillis() - start < 2500, "one deadline for all three locators");
        Assert.assertTrue(e.getMessage().startsWith("'Ghost' not found with [By.id: ghost, By.id: ghost-2, By.id: ghost-3]"),
                e.getMessage());
    }

    @Test
    public void assertionsRetryUntilTrue() {
        open();
        PageElement status = el("Status", By.id("status"));
        status.shouldHaveText("Saved");
        el("Toast", By.id("toast")).shouldBeHidden();
        System.setProperty("timeout.explicit", "1");
        AssertionError e = Assert.expectThrows(AssertionError.class, () -> status.shouldHaveText("Done"));
        Assert.assertEquals(e.getMessage(), "'Status' should have text 'Done' (after 1 s, actual: 'Saved')");
    }

    @Test
    public void hiddenChecksUseEveryLocatorWithoutWaitingPerLocator() {
        open();
        System.setProperty("timeout.explicit", "1");
        PageElement absent = el("Absent", By.id("nope-1"), By.id("nope-2"), By.id("nope-3"));
        long start = System.currentTimeMillis();
        absent.waitUntilHidden(5);
        absent.shouldBeHidden();
        Assert.assertFalse(absent.isVisible());
        Assert.assertTrue(System.currentTimeMillis() - start < 1000, "gone is answered at once");
        PageElement lookalike = el("Save", By.id("hidden-save"), By.cssSelector("button.save-lookalike"));
        TimeoutException t = Assert.expectThrows(TimeoutException.class, () -> lookalike.waitUntilHidden(1));
        Assert.assertTrue(t.getMessage().contains("still shown by By.cssSelector: button.save-lookalike"), t.getMessage());
    }

    @Test
    public void selectWaitsForAnOptionAndOpensCustomDropdowns() {
        open();
        PageElement city = el("City", By.id("city"));
        city.select("Pune");
        city.shouldHaveSelected("Pune");
        PageElement role = el("User Role", By.id("role"));
        role.select("ESS");
        role.shouldHaveText("ESS");
        Assert.assertEquals(role.selectedText(), "ESS");
    }

    @Test
    public void aCustomCheckboxIsTickedThroughItsLabel() {
        open();
        PageElement agree = el("Agree", By.id("agree"));
        agree.check();
        agree.shouldBeChecked();
        agree.check();   // already ticked: nothing happens
        agree.shouldBeChecked();
        agree.uncheck();
        agree.shouldNotBeChecked();
    }

    @Test
    public void aTestThatNeededAFallbackFailsWithHealingFail() {
        open();
        HealingReport.startTest();
        System.setProperty("healing.fail", "false");
        el("Status by fallback", By.id("no-status"), By.id("status")).text();
        Assert.assertNull(HealingReport.failureForTest(), "reported, but not failing, with healing.fail=false");

        System.setProperty("healing.fail", "true");
        el("Status by fallback", By.id("no-status"), By.id("status")).text();
        String failure = HealingReport.failureForTest();
        Assert.assertNotNull(failure);
        Assert.assertTrue(failure.contains("Status by fallback: [By.id: no-status] failed, By.id: status worked (fallback)"), failure);
    }
}
