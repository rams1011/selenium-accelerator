package com.accelerator.generator;

import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * What the scanner leaves out of a page file, so nobody has to edit it (site/styles.html): locators that say what an
 * element is but not which one, ids that only count, names in capitals and names that are a symbol.
 */
@Test(singleThreaded = true)
public class NamesAndLocatorsTest {

    private String savedUpdate;

    @BeforeMethod(alwaysRun = true)
    public void remember() {
        savedUpdate = System.getProperty("healing.store.update");   // a scan with -D sets it for the whole JVM
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("generator.generic.classes");
        if (savedUpdate == null) {
            System.clearProperty("healing.store.update");
        } else {
            System.setProperty("healing.store.update", savedUpdate);
        }
    }

    @Test
    public void namesAreWords() throws Exception {
        List<String> names = scan().elementNames().stream().toList();
        for (String name : List.of("Payment options heading", "Continue button", "Forgot password link", "Sign in button",
                "Export API ID button", "Pay now button", "Add button", "Remove coupon button", "Hide notice button",
                "More button", "Next button", "Print button", "Add row link", "Edit row button",
                "Refresh rates button", "LinkedIn link", "Acme help link")) {
            Assert.assertTrue(names.contains(name), name + " in " + names);
        }
    }

    @Test
    public void locatorsSayWhichElement() throws Exception {
        PageModel page = scan();
        Assert.assertEquals(page.locators("Continue button").get(0), "text=CONTINUE", "the page's own capitals");
        Assert.assertEquals(page.locators("Pay now button").get(0), "text=Pay now");
        List<String> all = new ArrayList<>();
        page.elementNames().forEach(n -> all.addAll(page.locators(n)));
        for (String general : List.of("css=button.button", "css=a.link", "css=div[role='button']", "id=offer0", "id=offer1", "id=offer2")) {
            Assert.assertFalse(all.contains(general), general + " in " + all);
        }
        Assert.assertTrue(all.contains("css=button.tile") && all.contains("css=div.chip"), "a class of its own stays: " + all);
        Assert.assertTrue(page.locators("Gift wrap link").contains("text=Gift wrap"), all.toString());
        Assert.assertEquals(page.locators("Refresh rates button").get(0), "css=button[title='Refresh rates']", "a tooltip");
        Assert.assertEquals(page.locators("Second step link").get(0), "id=step2", "a number alone is no counter");
        Assert.assertEquals(page.locators("Town").get(0), "id=address2", "fields with labels of their own");
    }

    @Test
    public void aProjectAddsItsOwnGenericClasses() throws Exception {
        System.setProperty("generator.generic.classes", "tile, chip");
        PageModel page = scan();
        Assert.assertFalse(page.locators("Compare button").contains("css=button.tile"), page.locators("Compare button").toString());
        Assert.assertFalse(page.locators("Apply coupon button").contains("css=div.chip"));
    }

    private static PageModel scan() throws Exception {
        Path dir = Files.createTempDirectory("styles");
        Assert.assertEquals(PageGenerator.run(new String[]{"--url", "/styles.html", "--name", "Styles", "--out", dir.toString(),
                "--no-shots", "-Dhealing.store.update=false"}), 0);
        Path file = dir.resolve("styles.yaml");
        return PageFileReader.read("styles.yaml", Files.readString(file), file.toString());
    }
}
