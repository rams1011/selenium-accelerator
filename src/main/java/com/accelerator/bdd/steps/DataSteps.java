package com.accelerator.bdd.steps;

import com.accelerator.bdd.context.ScenarioContext;
import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.core.FormFiller;
import com.accelerator.data.DataSource;
import io.cucumber.java.en.Given;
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
        Set<String> names = new LinkedHashSet<>(ctx.page().elementNames());
        names.addAll(ObjectRepository.common().elementNames());
        FormFiller.fill(row, names, this::el);
    }

    private void store(Map<String, Object> row, String prefix) {
        row.forEach((column, value) -> ctx().put(prefix + column, value == null ? "" : String.valueOf(value)));
    }
}
