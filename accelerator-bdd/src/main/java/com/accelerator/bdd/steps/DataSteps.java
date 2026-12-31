package com.accelerator.bdd.steps;

import com.accelerator.bdd.context.ScenarioContext;
import com.accelerator.data.DataSource;
import com.accelerator.data.FormData;
import com.accelerator.element.FormFiller;
import com.accelerator.element.FormRules;
import com.accelerator.model.PageModel;
import com.accelerator.repository.ObjectRepository;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Test data from files (CSV, Excel, JSON, YAML; see {@link DataSource}). A row is found by its first column
 * and its columns become scenario variables:
 * <pre>
 *   Given I use the test data "wrong-password" from "testdata/logins.csv"
 *   When I enter "${username}" into "Username"
 *
 *   Given I use the test data "flight" from "testdata/bookings.xlsx#Desk" as "booking"
 *   When I enter "${booking.vendor}" into "Vendor"
 * </pre>
 * For a long form, fill every field from the row in one step; columns are matched to element names
 * (see {@link FormFiller}):
 * <pre>
 *   When I fill in the form with the test data "domestic-with-hotel" from "testdata/requests.yaml"
 * </pre>
 * In a Scenario Outline, list only the row keys in Examples and keep the values in the file.
 */
public class DataSteps extends StepSupport {

    @Given("I use the test data {string} from {string}")
    public void useRow(String key, String file) {
        store(DataSource.row(v(file), v(key)), "");
    }

    @Given("I use the test data {string} from {string} as {string}")
    public void useRowAs(String key, String file, String name) {
        store(DataSource.row(v(file), v(key)), v(name) + ".");
    }

    /**
     * Fills the current page's fields from a row: each column whose name matches an element is filled, empty
     * cells are skipped and other columns (the key, expected results) are ignored. The columns are also stored as
     * variables, as with "I use the test data", for checks later in the scenario.
     */
    @When("I fill in the form with the test data {string} from {string}")
    public void fillFromRow(String key, String file) {
        Map<String, Object> row = DataSource.row(v(file), v(key));
        store(row, "");
        ScenarioContext ctx = ctx();
        if (ctx.page() == null) {
            throw new IllegalStateException("No page is set: start with 'Given I am on the \"<page>\" page'");
        }
        Set<String> names = ObjectRepository.knownNames(ctx.page());
        FormFiller.fill(row, names, ObjectRepository.dataColumns(ctx.page()), this::el);
    }

    /**
     * Fills every field of the current page with a valid value made from its page file's {@code rules:}
     * (see {@link FormData}); the values are also stored as variables named like the elements.
     */
    @When("I fill in the form with valid data")
    public void fillValid() {
        PageModel page = currentPage();
        FormData.Result data = FormData.rows(page);
        Map<String, String> values = data.valid().byElement(data.fields());
        values.forEach((element, value) -> ctx().put(element, value));
        FormFiller.fill(values, ObjectRepository.knownNames(page), this::el);
    }

    /**
     * Each value that breaks one of the page file's rules (empty required field, too short, too long, wrong format,
     * below min, above max) must leave its field invalid, and the valid values must be accepted. The form is not
     * submitted; the fields end with valid values.
     */
    @Then("the form should enforce its rules")
    public void formEnforcesRules() {
        FormRules.assertEnforced(currentPage(), null, this::el);
    }

    @Then("{string} should enforce its rules")
    public void fieldEnforcesRules(String element) {
        FormRules.assertEnforced(currentPage(), v(element), this::el);
    }

    private PageModel currentPage() {
        if (ctx().page() == null) {
            throw new IllegalStateException("No page is set: start with 'Given I am on the \"<page>\" page'");
        }
        return ctx().page();
    }

    private void store(Map<String, Object> row, String prefix) {
        row.forEach((column, value) -> ctx().put(prefix + column, value == null ? "" : String.valueOf(value)));
    }
}
