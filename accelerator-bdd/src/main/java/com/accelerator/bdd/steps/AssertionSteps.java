package com.accelerator.bdd.steps;

import com.accelerator.components.WebTable;
import com.accelerator.element.PageElement;
import com.accelerator.element.Verify;
import io.cucumber.datatable.DataTable;
import io.cucumber.java.en.Then;
import org.openqa.selenium.By;
import org.openqa.selenium.support.ui.Select;

import java.util.List;
import java.util.Map;

/**
 * Checks on elements, page text, dropdowns and tables. Every check re-tries until it passes
 * or timeout.explicit runs out, so no extra waits are needed before an assertion.
 */
public class AssertionSteps extends StepSupport {

    // ---------------------------------------------------------------- visibility / state

    @Then("{string} should be visible")
    public void visible(String element) {
        PageElement e = el(element);
        e.shouldBeVisible();
    }

    @Then("{string} should not be visible")
    public void notVisible(String element) {
        PageElement e = el(element);
        e.shouldBeHidden();
    }

    @Then("{string} should be enabled")
    public void enabled(String element) {
        PageElement e = el(element);
        e.shouldBeEnabled();
    }

    @Then("{string} should be disabled")
    public void disabled(String element) {
        PageElement e = el(element);
        e.shouldBeDisabled();
    }

    @Then("{string} should be checked")
    public void checked(String element) {
        PageElement e = el(element);
        e.shouldBeChecked();
    }

    @Then("{string} should not be checked")
    public void notChecked(String element) {
        PageElement e = el(element);
        e.shouldNotBeChecked();
    }

    // ---------------------------------------------------------------- text / value / attributes

    @Then("{string} should have the text {string}")
    public void textIs(String element, String expected) {
        PageElement e = el(element);
        e.shouldHaveText(v(expected));
    }

    @Then("{string} should contain the text {string}")
    public void textContains(String element, String expected) {
        PageElement e = el(element);
        e.shouldContainText(v(expected));
    }

    @Then("{string} should have the value {string}")
    public void valueIs(String element, String expected) {
        PageElement e = el(element);
        e.shouldHaveValue(v(expected));
    }

    @Then("{string} should be empty")
    public void isEmpty(String element) {
        PageElement e = el(element);
        Verify.eventually("'" + e.name() + "' should be empty", () -> {
            String value = e.value();
            return value != null ? value : e.text();
        }, s -> s == null || s.isEmpty());
    }

    /** The field has a value, or the element has text (e.g. filled in from a profile). */
    @Then("{string} should not be empty")
    public void notEmpty(String element) {
        PageElement e = el(element);
        Verify.eventually("'" + e.name() + "' should not be empty", () -> {
            String value = e.value();
            return value != null && !value.isEmpty() ? value : e.text();
        }, s -> s != null && !s.isBlank());
    }

    @Then("{string} should have the attribute {string} with value {string}")
    public void attributeIs(String element, String attribute, String expected) {
        PageElement e = el(element);
        String attr = v(attribute);
        e.shouldHaveAttribute(attr, v(expected));
    }

    @Then("{string} should match the pattern {string}")
    public void textMatches(String element, String regex) {
        PageElement e = el(element);
        String pattern = v(regex);
        Verify.eventually("Text of '" + e.name() + "' should match /" + pattern + "/", e::text,
                t -> t != null && t.matches(pattern));
    }

    @Then("there should be {int} {string}")
    public void count(int expected, String element) {
        PageElement e = el(element);
        e.shouldHaveCount(expected);
    }

    @Then("the page should contain {string}")
    public void pageContains(String text) {
        Verify.contains("Page text", this::bodyText, v(text));
    }

    @Then("the page should not contain {string}")
    public void pageNotContains(String text) {
        String t = v(text);
        Verify.eventually("Page text should not contain '" + t + "'", this::bodyText, s -> !s.contains(t));
    }

    // ---------------------------------------------------------------- dropdowns

    @Then("{string} should have {string} selected")
    public void selected(String element, String option) {
        PageElement e = el(element);
        e.shouldHaveSelected(v(option));
    }

    @Then("{string} should have the options:")
    public void options(String element, List<String> expected) {
        PageElement e = el(element);
        List<String> resolved = expected.stream().map(this::v).toList();
        Verify.equals("Options of '" + e.name() + "'",
                () -> new Select(e.element()).getOptions().stream().map(o -> o.getText().trim()).toList(), resolved);
    }

    // ---------------------------------------------------------------- tables

    @Then("the table {string} should have {int} row(s)")
    public void tableRows(String table, int expected) {
        WebTable t = table(table);
        Verify.equals("Rows in table '" + table + "'", t::rowCount, expected);
    }

    @Then("in the table {string} the row with {string} {string} should have {string} {string}")
    public void tableCell(String table, String matchColumn, String matchValue, String column, String expected) {
        WebTable t = table(table);
        Verify.equals("Table '" + table + "' cell [" + column + "] where [" + matchColumn + "] = '" + v(matchValue) + "'",
                () -> t.cell(v(matchColumn), v(matchValue), v(column)), v(expected));
    }

    /** Header row names the columns to check; every listed row must exist in the table (other columns ignored). */
    @Then("the table {string} should contain the rows:")
    public void tableContains(String table, DataTable expected) {
        WebTable t = table(table);
        for (Map<String, String> want : expected.asMaps()) {
            Verify.isTrue("Table '" + table + "' should contain a row " + want,
                    () -> t.rows().stream().anyMatch(row -> want.entrySet().stream()
                            .allMatch(c -> v(c.getValue() == null ? "" : c.getValue()).equals(row.get(c.getKey())))));
        }
    }

    private WebTable table(String name) {
        return new WebTable(el(name));
    }

    private String bodyText() {
        return driver().findElement(By.tagName("body")).getText();
    }
}
