package com.accelerator.model;

import org.testng.Assert;
import org.testng.annotations.Test;

public class WaitForTest {

    @Test
    public void eachFormIsRead() {
        Assert.assertEquals(WaitFor.parse("api /api/orders"), new WaitFor(WaitFor.Type.API, null, "/api/orders"));
        Assert.assertEquals(WaitFor.parse("api post /api/orders"), new WaitFor(WaitFor.Type.API, "POST", "/api/orders"));
        Assert.assertEquals(WaitFor.parse("visible Saved message"), new WaitFor(WaitFor.Type.VISIBLE, null, "Saved message"));
        Assert.assertEquals(WaitFor.parse("gone css=.spinner"), new WaitFor(WaitFor.Type.GONE, null, "css=.spinner"));
        Assert.assertEquals(WaitFor.parse("url /orders/{id}"), new WaitFor(WaitFor.Type.URL, null, "/orders/{id}"));
        Assert.assertEquals(WaitFor.parse("  Saved message "), new WaitFor(WaitFor.Type.VISIBLE, null, "Saved message"));
        Assert.assertEquals(WaitFor.parse("Visible  Panel").target(), "Panel");
    }

    @Test
    public void writtenBackAsInTheFile() {
        Assert.assertEquals(WaitFor.parse("api POST /api/orders").toString(), "api POST /api/orders");
        Assert.assertEquals(WaitFor.parse("Panel").toString(), "visible Panel");
    }

    @Test
    public void missingPartsAreExplained() {
        Assert.assertTrue(Assert.expectThrows(IllegalArgumentException.class, () -> WaitFor.parse("api"))
                .getMessage().contains("api needs part of the request's url"));
        Assert.assertTrue(Assert.expectThrows(IllegalArgumentException.class, () -> WaitFor.parse("api GET"))
                .getMessage().contains("api needs part of the request's url"));
        Assert.assertTrue(Assert.expectThrows(IllegalArgumentException.class, () -> WaitFor.parse("gone"))
                .getMessage().contains("gone needs an element name or a locator"));
        Assert.assertTrue(Assert.expectThrows(IllegalArgumentException.class, () -> WaitFor.parse("url "))
                .getMessage().contains("url needs the url"));
        Assert.expectThrows(IllegalArgumentException.class, () -> WaitFor.parse(" "));
    }
}
