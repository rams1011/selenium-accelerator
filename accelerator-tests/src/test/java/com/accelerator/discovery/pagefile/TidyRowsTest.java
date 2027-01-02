package com.accelerator.discovery.pagefile;

import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Path;

/** What tidy-rows keeps because a test uses it. */
public class TidyRowsTest {

    @Test
    public void tidyKeepsAnEntryATestUses() {
        var sources = java.util.Map.of(Path.of("StaffTest.java"), "new StaffPage().open().clickButton2();",
                Path.of("other.feature"), "Given I am on the \"Other\" page\n When I click \"Button 3\"");
        Assert.assertEquals(TidyRows.usedIn("Button 2", "staff", sources), "StaffTest.java");
        Assert.assertNull(TidyRows.usedIn("Button 3", "staff", sources), "another page's button");
        Assert.assertEquals(TidyRows.usedIn("Button 3", "other", sources), "other.feature");
    }
}
