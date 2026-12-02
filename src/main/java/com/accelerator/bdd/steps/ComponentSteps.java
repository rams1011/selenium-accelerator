package com.accelerator.bdd.steps;

import com.accelerator.components.Autocomplete;
import com.accelerator.components.DataGrid;
import com.accelerator.components.DatePicker;
import com.accelerator.components.FileDropZone;
import com.accelerator.components.Modal;
import com.accelerator.components.RichTextEditor;
import com.accelerator.components.Toast;
import com.accelerator.core.Verify;
import io.cucumber.java.en.Then;
import io.cucumber.java.en.When;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;

/**
 * Steps for common widgets: date pickers, type-ahead fields, dialogs, toasts, data grids, rich-text editors and
 * drop zones. Element names come from the page file, as in the other steps.
 * <pre>
 *   When I pick the date "${today+14}" in "Departure date"
 *   And I type "Pun" into "City" and choose "Pune"
 *   And I click "Save" in the dialog
 *   Then the message "Request saved" should appear
 *   And in the grid "Orders" the row with "Order" "TR-17" should have "Status" "Approved"
 * </pre>
 */
public class ComponentSteps extends StepSupport {

    /** ISO date (2027-03-14, or ${today+14}). Read-only fields are picked in their calendar, others typed or set. */
    @When("I pick the date {string} in {string}")
    public void pickDate(String date, String field) {
        LocalDate d = LocalDate.parse(v(date));
        DatePicker picker = new DatePicker(el(field));
        if (el(field).getAttribute("readonly") != null) {
            picker.pick(d);
        } else {
            picker.set(d);
        }
    }

    @When("I type {string} into {string} and choose {string}")
    public void typeAndChoose(String typed, String field, String option) {
        new Autocomplete(el(field)).choose(v(typed), v(option));
    }

    @Then("a dialog with the title {string} should be open")
    public void dialogOpen(String title) {
        Verify.equals("Dialog title", () -> Modal.current().title(), v(title));
    }

    @When("I click {string} in the dialog")
    public void clickInDialog(String label) {
        Modal.current().click(v(label));
    }

    @When("I close the dialog")
    public void closeDialog() {
        Modal.current().close();
    }

    @Then("no dialog should be open")
    public void noDialog() {
        Modal.waitUntilClosed();
    }

    @Then("the message {string} should appear")
    public void messageAppears(String text) {
        Toast.waitFor(v(text));
    }

    @Then("in the grid {string} the row with {string} {string} should have {string} {string}")
    public void gridCell(String grid, String matchColumn, String matchValue, String column, String expected) {
        Verify.equals(v(column) + " of " + v(matchValue),
                () -> new DataGrid(el(grid)).cell(v(matchColumn), v(matchValue), v(column)), v(expected));
    }

    @Then("the grid {string} should have a row with {string} {string}")
    public void gridHasRow(String grid, String column, String value) {
        Verify.isTrue("a row where " + v(column) + " is " + v(value),
                () -> new DataGrid(el(grid)).findRow(v(column), v(value)).isPresent());
    }

    @When("I set the text of the editor {string} to {string}")
    public void editorText(String editor, String text) {
        new RichTextEditor(el(editor)).setText(v(text));
    }

    /** One or more files (comma-separated), relative to the project folder. */
    @When("I drop the file(s) {string} onto {string}")
    public void dropFiles(String files, String zone) {
        new FileDropZone(el(zone)).drop(Arrays.stream(v(files).split(",")).map(String::trim).map(Path::of).toArray(Path[]::new));
    }
}
