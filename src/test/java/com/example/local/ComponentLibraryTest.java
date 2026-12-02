package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.bdd.repository.ObjectRepository;
import com.accelerator.components.Autocomplete;
import com.accelerator.components.DataGrid;
import com.accelerator.components.DatePicker;
import com.accelerator.components.FileDropZone;
import com.accelerator.components.Modal;
import com.accelerator.components.RichTextEditor;
import com.accelerator.components.Toast;
import com.accelerator.config.ConfigManager;
import com.accelerator.core.SmartElement;
import com.accelerator.core.Verify;
import com.accelerator.core.Waits;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;

/** The component library against widgets.html on the local site. */
@Feature("Framework: components")
public class ComponentLibraryTest extends BaseTest {

    @BeforeMethod(dependsOnMethods = "setUpBrowser")
    public void openWidgets() {
        driver().get(ConfigManager.baseUrl() + "/widgets.html");
        Waits.pageReady();
    }

    private static SmartElement el(String name) {
        return ObjectRepository.element("Local Widgets", name, Map.of());
    }

    @Test
    public void datePickers() {
        new DatePicker(el("Travel date")).set(LocalDate.of(2027, 3, 14));
        Assert.assertEquals(el("Travel date").getValue(), "14/03/2027");

        DatePicker checkIn = new DatePicker(el("Check-in")).pick(LocalDate.of(2027, 3, 14));
        Assert.assertEquals(el("Check-in").getValue(), "14/03/2027");
        Assert.assertEquals(checkIn.get(), LocalDate.of(2027, 3, 14));
        new DatePicker(el("Check-in")).pick(LocalDate.of(2026, 11, 30));   // backwards, and not the "outside" 30
        Assert.assertEquals(el("Check-in").getValue(), "30/11/2026");
    }

    @Test
    public void autocomplete() {
        Autocomplete city = new Autocomplete(el("City"));
        Assert.assertEquals(city.choose("Pu", "Pune"), "Pune", "the exact match wins over Puducherry");
        Assert.assertEquals(el("City").getValue(), "Pune");
        Assert.assertEquals(city.choose("pud", "pudu"), "Puducherry", "contains, any case");
    }

    @Test
    public void dialogAndToast() {
        el("Delete request button").click();
        Modal dialog = Modal.current();
        Assert.assertEquals(dialog.title(), "Delete request?");
        dialog.close();
        Assert.assertFalse(Modal.isOpen());

        el("Delete request button").click();
        Modal.current().click("Delete");
        Modal.waitUntilClosed();
        Assert.assertEquals(Toast.waitFor("deleted"), "Request deleted");
    }

    @Test
    public void virtualisedGrid() {
        DataGrid orders = new DataGrid(el("Orders"));
        Assert.assertEquals(orders.headers(), java.util.List.of("Order", "Status", "Action"));
        Assert.assertEquals(orders.rowCount(), 1000);
        Assert.assertEquals(orders.cell("Order", "TR-1903", "Status"), "Approved", "row 903 is far below the first screen");
        orders.clickInRow("Order", "TR-1777", By.cssSelector("button.edit"));
        Verify.equals("Log", el("Log")::getText, "edit TR-1777");
        Assert.assertTrue(orders.findRow("Order", "TR-9999").isEmpty());
    }

    @Test
    public void richTextEditors() {
        RichTextEditor notes = new RichTextEditor(el("Notes")).setText("Agenda attached");
        Assert.assertEquals(notes.getText(), "Agenda attached");
        RichTextEditor body = new RichTextEditor(el("Body editor")).setText("Hello from the iframe");
        Assert.assertEquals(body.getText(), "Hello from the iframe");
        body.setHtml("<p><b>Bold</b> text</p>");
        Assert.assertTrue(body.getHtml().contains("<b>Bold</b>"));
    }

    @Test
    public void dropZone() throws Exception {
        Path a = Files.createTempFile("agenda", ".txt");
        Files.writeString(a, "agenda");
        Path b = Files.createTempFile("notes", ".txt");
        Files.writeString(b, "some notes");
        new FileDropZone(el("Drop zone")).drop(a, b);
        Verify.contains("Dropped", el("Dropped files")::getText, a.getFileName() + " (6 bytes)");
        Verify.contains("Dropped", el("Dropped files")::getText, b.getFileName() + " (10 bytes)");
    }
}
