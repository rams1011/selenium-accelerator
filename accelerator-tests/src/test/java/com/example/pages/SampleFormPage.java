package com.example.pages;

import com.accelerator.base.BasePage;
import com.accelerator.element.PageElement;

/** A local form page (src/test/resources/html/sample-form.html) for the form-filling tests. */
public class SampleFormPage extends BasePage {

    public final PageElement traveller = element("Traveller");
    public final PageElement project = element("Project dropdown");
    public final PageElement fromCity = element("From city");
    public final PageElement toCity = element("To city");
    public final PageElement departOn = element("Depart on");
    public final PageElement hotelNeeded = element("Hotel needed checkbox");
    public final PageElement cabNeeded = element("Cab needed checkbox");
    public final PageElement business = element("Business radio");
    public final PageElement notes = element("Notes");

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
