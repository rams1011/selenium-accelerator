package com.accelerator.bdd.steps;

import com.accelerator.data.DataSource;
import io.cucumber.java.en.Given;

import java.util.Map;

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

    private void store(Map<String, Object> row, String prefix) {
        row.forEach((column, value) -> ctx().put(prefix + column, value == null ? "" : String.valueOf(value)));
    }
}
