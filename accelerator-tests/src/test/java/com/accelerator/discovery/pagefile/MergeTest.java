package com.accelerator.discovery.pagefile;

import com.accelerator.discovery.scan.ScannedElement;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** --merge: which scanned elements are already in the page file. */
public class MergeTest {

    private static ScannedElement el(String name, String... locators) {
        return new ScannedElement(name, "button", new ArrayList<>(List.of(locators)), "good");
    }

    @Test
    public void aSharedFallbackDoesNotHideANewElement() throws Exception {
        Path file = Files.createTempFile("claim", ".yaml");
        Files.writeString(file, """
                url: /claims
                elements:
                  Add expense heading:
                    - xpath=//h2[normalize-space()='Add expense']
                    - css=main > form > h2
                  Add expense button 2:
                    - css=button[type='submit']
                    - css=main > form > div > button
                  Amount:
                    - id=l-amount
                """);
        List<ScannedElement> scanned = new ArrayList<>(List.of(
                // the edit form: same form, other heading and submit button
                el("Edit expense heading", "xpath=//h2[normalize-space()='Edit expense']", "css=main > form > h2"),
                el("Save expense button", "text=Save expense", "css=button[type='submit']"),
                // the same field again, and an element whose best locator is new but whose name and fallback are known
                el("Amount", "id=l-amount"),
                el("Add expense button 2", "id=add-submit", "css=button[type='submit']")));

        String merged = PageFiles.merge(file, scanned);

        Assert.assertNotNull(merged);
        Assert.assertEquals(scanned.stream().map(e -> e.name).toList(), List.of("Edit expense heading", "Save expense button"));
        Assert.assertTrue(merged.contains("Save expense button:"), merged);
        Assert.assertFalse(merged.contains("Amount 2"), merged);
    }

    @Test
    public void theSamePageAgainIsNothingNew() throws Exception {
        Path file = Files.createTempFile("page", ".yaml");
        Files.writeString(file, """
                elements:
                  Save button:
                    - text=Save
                    - css=button.primary
                """);
        List<ScannedElement> scanned = new ArrayList<>(List.of(el("Save button", "text=Save", "css=button.primary")));
        Assert.assertNull(PageFiles.merge(file, scanned));
    }
}
