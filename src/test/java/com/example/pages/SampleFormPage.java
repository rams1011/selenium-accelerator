package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.core.SmartElement;

/** A local form page (src/test/resources/html/sample-form.html) for the form-filling tests. */
public class SampleFormPage extends BasePage {

    public final SmartElement traveller = element("Traveller");
    public final SmartElement project = element("Project dropdown");
    public final SmartElement fromCity = element("From city");
    public final SmartElement toCity = element("To city");
    public final SmartElement departOn = element("Depart on");
    public final SmartElement hotelNeeded = element("Hotel needed checkbox");
    public final SmartElement cabNeeded = element("Cab needed checkbox");
    public final SmartElement business = element("Business radio");
    public final SmartElement notes = element("Notes");

    @Override
    protected String pageFile() {
        return "Sample Form";
    }

    /** The page is a file in the test resources, not on base.url. */
    public SampleFormPage openLocal() {
        driver().get(getClass().getClassLoader().getResource("html/sample-form.html").toString());
        return this;
    }
}
