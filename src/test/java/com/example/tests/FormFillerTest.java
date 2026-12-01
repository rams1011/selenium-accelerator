package com.example.tests;

import com.accelerator.base.BaseTest;
import com.accelerator.data.DataProviders;
import com.accelerator.data.DataSource;
import com.accelerator.data.TestData;
import com.example.pages.SampleFormPage;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.time.LocalDate;
import java.util.Map;

/** Filling a whole form from one row of test data (BasePage.fillFrom). Runs on a local page. */
@Feature("Data-driven forms")
public class FormFillerTest extends BaseTest {

    record Itinerary(String fromCity, String toCity) {
    }

    record Booking(String traveller, String project, Itinerary itinerary, LocalDate departOn,
                   boolean hotelNeeded, boolean cabNeeded, String notes) {
    }

    @Test(groups = {"regression"})
    @Description("A record fills every matching field: select, text, date, checkboxes; nested records too")
    public void fillsFromRecord() {
        Booking booking = new Booking("Ravi Kumar", "Orbit", new Itinerary("Chennai", "Pune"),
                LocalDate.of(2026, 12, 14), false, true, "Window seat");

        SampleFormPage page = new SampleFormPage().openLocal().fillFrom(booking);

        Assert.assertEquals(page.traveller.getValue(), "Ravi Kumar");
        Assert.assertEquals(page.project.getValue(), "ORB", "option chosen by text, after it loaded");
        Assert.assertEquals(page.fromCity.getValue(), "Chennai");
        Assert.assertEquals(page.toCity.getValue(), "Pune");
        Assert.assertEquals(page.departOn.getValue(), "2026-12-14");
        Assert.assertFalse(page.hotelNeeded.isSelected(), "hotelNeeded=false unticks");
        Assert.assertTrue(page.cabNeeded.isSelected(), "cabNeeded=true ticks");
        Assert.assertEquals(page.notes.getValue(), "Window seat", "typed over the old text");
    }

    @Test(dataProvider = "testDataInOrder", dataProviderClass = DataProviders.class, groups = {"regression"})
    @TestData("testdata/bookings.yaml")
    @Description("Each YAML row fills the form; empty values are skipped and unknown columns ignored")
    public void fillsFromEachRow(Map<String, Object> row) {
        SampleFormPage page = new SampleFormPage().openLocal().fillFrom(row);

        Assert.assertEquals(page.traveller.getValue(), row.get("traveller"));
        Assert.assertFalse(page.project.getValue().isEmpty(), "a project is chosen");
        Assert.assertFalse(page.fromCity.getValue().isEmpty(), "nested itinerary values are filled");
        if ("business-trip".equals(row.get("key"))) {
            Assert.assertEquals(page.project.getValue(), "NOV", "'Nova' matches 'Nova (NOV-02)'");
            Assert.assertTrue(page.business.isSelected(), "business=true clicks the radio");
            Assert.assertTrue(page.cabNeeded.isSelected(), "cabNeeded=yes ticks");
            Assert.assertFalse(page.hotelNeeded.isSelected());
        } else {
            Assert.assertEquals(page.project.getValue(), "ORB", "'ORB' matches the option value");
            Assert.assertTrue(page.hotelNeeded.isSelected(), "not in the row: left as it was");
            Assert.assertFalse(page.cabNeeded.isSelected(), "empty value: left as it was");
        }
    }

    @Test(groups = {"regression"})
    @Description("A row whose columns match nothing on the page fails, naming the known elements")
    public void wrongPageFails() {
        SampleFormPage page = new SampleFormPage().openLocal();
        Map<String, Object> login = DataSource.row("testdata/logins.csv", "wrong-user");
        IllegalArgumentException e = Assert.expectThrows(IllegalArgumentException.class, () -> page.fillFrom(login));
        Assert.assertTrue(e.getMessage().contains("Known elements"), e.getMessage());
    }
}
