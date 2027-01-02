package com.accelerator.bdd.steps;

import com.accelerator.data.Database;
import com.accelerator.element.Verify;
import io.cucumber.datatable.DataTable;
import io.cucumber.java.en.Given;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test data in the database (configured as {@code db.<name>.url}, {@code .user} and the secret {@code .password}).
 * <pre>
 *   Given the database "main" has these rows in "customers":
 *     | id   | name              | city   |
 *     | 9001 | ${fake:fullName}  | Pune   |
 *   ...
 *   Then the database "main" should have 1 row in "orders" where "customer_id" is "9001"
 * </pre>
 * Rows inserted this way are deleted after the scenario, by their first column.
 */
public class DatabaseSteps extends StepSupport {

    @Given("the database {string} has these rows in {string}:")
    public void insertRows(String database, String table, DataTable rows) {
        Database db = Database.of(v(database));
        for (Map<String, String> row : rows.asMaps()) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            row.forEach((k, val) -> resolved.put(k, val == null ? null : v(val)));
            String key = rows.row(0).get(0);
            db.insertAndCleanUp(v(table), resolved, key);
        }
    }

    @Then("the database {string} should have {int} row(s) in {string} where {string} is {string}")
    public void countRows(String database, int expected, String table, String column, String value) {
        Database db = Database.of(v(database));
        String t = v(table);
        String c = v(column);
        if (!t.matches("[A-Za-z_][A-Za-z0-9_.]*") || !c.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("Not a plain table or column name: " + t + " / " + c);
        }
        Verify.equals("Rows in " + t + " where " + c + " = " + v(value),
                () -> ((Number) db.value("select count(*) from " + t + " where " + c + " = ?", v(value))).intValue(), expected);
    }

    /** The first column of the first row of a query, e.g. a status the application wrote. */
    @When("I store the result of {string} on the database {string} as {string}")
    public void storeQuery(String sql, String database, String variable) {
        Object value = Database.of(v(database)).value(v(sql));
        ctx().put(v(variable), value == null ? "" : String.valueOf(value));
    }

    /** For other steps that need the rows. */
    static List<Map<String, Object>> rows(String database, String sql) {
        return Database.of(database).query(sql);
    }
}
