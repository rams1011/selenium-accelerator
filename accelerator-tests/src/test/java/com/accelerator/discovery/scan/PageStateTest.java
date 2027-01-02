package com.accelerator.discovery.scan;

import org.testng.Assert;
import org.testng.annotations.Test;

/** When a page that changed in place counts as another page. */
public class PageStateTest {

    @Test
    public void aStateIsAnotherPageWhenItsHeadingAndMostFieldsChange() {
        PageState details = new PageState("Your details", java.util.Set.of("name", "email"), "a");
        Assert.assertTrue(details.replacedBy(new PageState("Delivery", java.util.Set.of("address", "city"), "b")));
        Assert.assertFalse(details.replacedBy(new PageState("Delivery", java.util.Set.of("name", "email", "city"), "c")),
                "the fields are still there: a panel opened");
        Assert.assertFalse(details.replacedBy(new PageState("Your details", java.util.Set.of("address"), "d")),
                "same heading");
        Assert.assertFalse(details.replacedBy(new PageState("", java.util.Set.of(), "e")), "no heading");
    }
}
