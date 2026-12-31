package com.accelerator.discovery.crawl;

import org.testng.Assert;
import org.testng.annotations.Test;

/** What an exploring crawl leaves alone, and the names of the states it finds. */
public class ExplorerTest {

    @Test
    public void destructiveWordsAreRecognised() {
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("\\b(" + Explorer.DESTRUCTIVE + ")\\b",
                java.util.regex.Pattern.CASE_INSENSITIVE);
        for (String risky : new String[]{"Delete account", "Sign out", "Log out", "Submit request", "Pay now",
                "Approve", "Save changes", "Cancel trip", "Download report"}) {
            Assert.assertTrue(p.matcher(risky).find(), risky);
        }
        for (String fine : new String[]{"Orders", "Preferences", "Help", "Open order 17", "Next", "Filters"}) {
            Assert.assertFalse(p.matcher(fine).find(), fine);
        }
    }

    @Test
    public void stateNames() {
        Assert.assertEquals(Explorer.stateName("Checkout", "Payment details"), "Checkout Payment details");
        Assert.assertEquals(Explorer.stateName("Checkout", "Checkout: step 2"), "Checkout step 2");
        Assert.assertEquals(Explorer.stateName("Wizard", "Delivery"), "Wizard Delivery");
    }
}
