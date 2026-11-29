package com.accelerator.bdd.steps;

import com.accelerator.components.WebTable;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Verify;
import io.cucumber.datatable.DataTable;
import io.cucumber.java.en.Then;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;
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
        SmartElement e = el(element);
        Verify.isTrue("'" + e.name() + "' should be visible", () -> e.isDisplayed(1));
    }

    @Then("{string} should not be visible")
    public void notVisible(String element) {
        SmartElement e = el(element);
        Verify.isTrue("'" + e.name() + "' should not be visible", () -> !e.isDisplayed(0));
    }

    @Then("{string} should be enabled")
    public void enabled(String element) {
        SmartElement e = el(element);
        Verify.isTrue("'" + e.name() + "' should be enabled", e::isEnabled);
    }

    @Then("{string} should be disabled")
    public void disabled(String element) {
        SmartElement e = el(element);
        Verify.isTrue("'" + e.name() + "' should be disabled", () -> !e.isEnabled());
    }

    @Then("{string} should be checked")
    public void checked(String element) {
        SmartElement e = el(element);
        Verify.isTrue("'" + e.name() + "' should be checked", e::isSelected);
    }

    @Then("{string} should not be checked")
    public void notChecked(String element) {
        SmartElement e = el(element);
        Verify.isTrue("'" + e.name() + "' should not be checked", () -> !e.isSelected());
    }

    // ---------------------------------------------------------------- text / value / attributes

    @Then("{string} should have the text {string}")
    public void textIs(String element, String expected) {
        SmartElement e = el(element);
        Verify.equals("Text of '" + e.name() + "'", e::getText, v(expected));
    }

    @Then("{string} should contain the text {string}")
    public void textContains(String element, String expected) {
        SmartElement e = el(element);
        Verify.contains("Text of '" + e.name() + "'", e::getText, v(expected));
    }

    @Then("{string} should have the value {string}")
    public void valueIs(String element, String expected) {
        SmartElement e = el(element);
        Verify.equals("Value of '" + e.name() + "'", e::getValue, v(expected));
    }

    @Then("{string} should be empty")
    public void isEmpty(String element) {
        SmartElement e = el(element);
        Verify.eventually("'" + e.name() + "' should be empty", () -> {
            String value = e.getValue();
            return value != null ? value : e.getText();
        }, s -> s == null || s.isEmpty());
    }

    /** The field has a value, or the element has text (e.g. filled in from a profile). */
    @Then("{string} should not be empty")
    public void notEmpty(String element) {
        SmartElement e = el(element);
        Verify.eventually("'" + e.name() + "' should not be empty", () -> {
            String value = e.getValue();
            return value != null && !value.isEmpty() ? value : e.getText();
        }, s -> s != null && !s.isBlank());
    }

    @Then("{string} should have the attribute {string} with value {string}")
    public void attributeIs(String element, String attribute, String expected) {
        SmartElement e = el(element);
        String attr = v(attribute);
        Verify.equals("Attribute '" + attr + "' of '" + e.name() + "'", () -> e.getAttribute(attr), v(expected));
    }

    @Then("{string} should match the pattern {string}")
    public void textMatches(String element, String regex) {
        SmartElement e = el(element);
        String pattern = v(regex);
        Verify.eventually("Text of '" + e.name() + "' should match /" + pattern + "/", e::getText,
                t -> t != null && t.matches(pattern));
    }

    @Then("there should be {int} {string}")
    public void count(int expected, String element) {
        SmartElement e = el(element);
        Verify.equals("Number of '" + e.name() + "'", () -> e.findAll().size(), expected);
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
        SmartElement e = el(element);
        Verify.equals("Selected option of '" + e.name() + "'", () -> {
            WebElement raw = e.element();
            return "select".equalsIgnoreCase(raw.getTagName())
                    ? new Select(raw).getFirstSelectedOption().getText().trim()
                    : raw.getText().trim();
        }, v(option));
    }

    @Then("{string} should have the options:")
    public void options(String element, List<String> expected) {
        SmartElement e = el(element);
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
        By by = el(name).by();
        return new WebTable(by);
    }

    private String bodyText() {
        return driver().findElement(By.tagName("body")).getText();
    }
}
