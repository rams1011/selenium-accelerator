package com.accelerator.bdd.steps;

import com.accelerator.bdd.repository.LocatorParser;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Verify;
import com.accelerator.core.Waits;
import org.openqa.selenium.support.ui.Select;
import io.cucumber.datatable.DataTable;
import io.cucumber.java.en.When;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;

import java.nio.file.Path;
import java.util.Map;

/** Clicking, typing, selecting, keyboard, uploads, waits and variables. */
public class ActionSteps extends StepSupport {

    // ---------------------------------------------------------------- mouse

    @When("I click {string}")
    public void click(String element) {
        el(element).click();
    }

    @When("I double click {string}")
    public void doubleClick(String element) {
        el(element).doubleClick();
    }

    @When("I hover over {string}")
    public void hover(String element) {
        el(element).hover();
    }

    @When("I right click {string}")
    public void rightClick(String element) {
        new Actions(driver()).contextClick(el(element).element()).perform();
    }

    @When("I drag {string} to {string}")
    public void drag(String source, String target) {
        new Actions(driver()).dragAndDrop(el(source).element(), el(target).element()).perform();
    }

    @When("I scroll to {string}")
    public void scrollTo(String element) {
        el(element).scrollIntoView();
    }

    // ---------------------------------------------------------------- keyboard / input

    @When("I enter {string} into {string}")
    public void enter(String text, String element) {
        el(element).type(v(text));
    }

    /** Same as "I enter", but the value is masked in logs and the report. */
    @When("I enter the secret {string} into {string}")
    public void enterSecret(String text, String element) {
        el(element).typeSecret(v(text));
    }

    /**
     * Sets an input's value directly and fires input/change events the way a user edit would, so React, Vue
     * and Angular forms see it. Use it for date, time, range and colour inputs, where typed keys depend on the
     * browser's locale. Dates use the HTML format: "2026-12-24", or "${today+14:yyyy-MM-dd}".
     */
    @When("I set the value {string} into {string}")
    public void setValue(String value, String element) {
        el(element).setValue(v(value));
    }

    @When("I append {string} to {string}")
    public void append(String text, String element) {
        el(element).element().sendKeys(v(text));
    }

    @When("I clear {string}")
    public void clear(String element) {
        el(element).clearAndType("");
    }

    /**
     * Fills several fields at once. Two columns: element name | value.
     * Native selects are selected, checkboxes are ticked/unticked with "true"/"false", everything else is typed.
     */
    @When("I fill in the following:")
    public void fillIn(DataTable table) {
        for (Map.Entry<String, String> row : table.asMap(String.class, String.class).entrySet()) {
            SmartElement field = el(row.getKey());
            String value = v(row.getValue() == null ? "" : row.getValue());
            WebElement raw = field.element();
            String tag = raw.getTagName();
            String type = raw.getDomAttribute("type");
            if ("select".equalsIgnoreCase(tag)) {
                field.selectByText(value);
            } else if ("checkbox".equalsIgnoreCase(type) || "radio".equalsIgnoreCase(type)) {
                if (Boolean.parseBoolean(value) != field.isSelected()) {
                    field.click();
                }
            } else {
                field.type(value);
            }
        }
    }

    @When("I press {string}")
    public void pressKey(String key) {
        new Actions(driver()).sendKeys(key(key)).perform();
    }

    @When("I press {string} in {string}")
    public void pressKeyIn(String key, String element) {
        el(element).pressKey(key(key));
    }

    // ---------------------------------------------------------------- selections

    /** Works for native &lt;select&gt; and for custom dropdowns (opens it, then clicks the option by its text). */
    @When("I select {string} from {string}")
    public void select(String option, String element) {
        SmartElement dropdown = el(element);
        String text = v(option);
        if ("select".equalsIgnoreCase(dropdown.element().getTagName())) {
            dropdown.selectByText(text);
        } else {
            dropdown.click();
            By optionBy = LocatorParser.parse("text=" + text);
            Waits.clickable(optionBy).click();
        }
    }

    /**
     * Selects the first option whose text contains the given text, e.g. "PRJ-ORBIT-MOB" matches
     * "PRJ-ORBIT-MOB · Orbit mobile app (Orbit Bank)". Waits for options loaded later (from an API).
     */
    @When("I select the option containing {string} from {string}")
    public void selectContaining(String part, String element) {
        el(element).selectContaining(v(part));
    }

    @When("I check {string}")
    public void check(String element) {
        el(element).check();
    }

    @When("I uncheck {string}")
    public void uncheck(String element) {
        el(element).uncheck();
    }

    /** Path is relative to the project folder, e.g. "src/test/resources/files/sample.pdf". */
    @When("I upload the file {string} to {string}")
    public void upload(String file, String element) {
        el(element).uploadFile(Path.of(v(file)).toAbsolutePath().toString());
    }

    // ---------------------------------------------------------------- waits

    @When("I wait for {string} to be visible")
    public void waitVisible(String element) {
        el(element).element();
    }

    @When("I wait for {string} to disappear")
    public void waitGone(String element) {
        el(element).waitUntilInvisible();
    }

    /**
     * For work the server finishes in the background (queues, events, jobs) on pages that do not update
     * themselves: reloads the page every few seconds until the element shows up (up to 3 x timeout.explicit).
     */
    @When("I refresh the page until {string} is visible")
    public void refreshUntilVisible(String element) {
        SmartElement target = el(element);
        long deadline = System.currentTimeMillis() + 3000L * com.accelerator.config.ConfigManager.explicitTimeout();
        while (!target.isDisplayed(4)) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("'" + target.name() + "' did not appear after refreshing for "
                        + 3 * com.accelerator.config.ConfigManager.explicitTimeout() + "s");
            }
            driver().navigate().refresh();
            Waits.pageReady();
        }
    }

    /** Fixed pause. Prefer the "wait for" steps; use this only for things you cannot observe. */
    @When("I wait {int} second(s)")
    public void pause(int seconds) throws InterruptedException {
        Thread.sleep(seconds * 1000L);
    }

    // ---------------------------------------------------------------- variables

    @When("I store the text of {string} as {string}")
    public void storeText(String element, String variable) {
        ctx().put(v(variable), el(element).getText());
    }

    @When("I store the value of {string} as {string}")
    public void storeValue(String element, String variable) {
        ctx().put(v(variable), el(element).getValue());
    }

    @When("I store the attribute {string} of {string} as {string}")
    public void storeAttribute(String attribute, String element, String variable) {
        ctx().put(v(variable), el(element).getAttribute(v(attribute)));
    }

    @When("I store the current url as {string}")
    public void storeUrl(String variable) {
        ctx().put(v(variable), driver().getCurrentUrl());
    }

    @When("I set the variable {string} to {string}")
    public void setVariable(String variable, String value) {
        ctx().put(v(variable), v(value));
    }

    private static Keys key(String name) {
        String normalized = name.trim().toUpperCase().replace(' ', '_');
        if (normalized.equals("ESC")) {
            normalized = "ESCAPE";
        }
        try {
            return Keys.valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown key '" + name + "'. Use names like Enter, Tab, Escape, Arrow_Down, Page_Up.");
        }
    }
}
