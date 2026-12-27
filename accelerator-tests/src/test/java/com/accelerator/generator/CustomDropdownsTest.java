package com.accelerator.generator;

import com.accelerator.core.PageElement;
import com.accelerator.core.SmartElement;
import com.accelerator.driver.DriverManager;
import com.accelerator.model.PageModel;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Dropdowns that aren't a {@code <select>}, in a page scan (site/dropdowns.html). */
@Test(singleThreaded = true)
public class CustomDropdownsTest {

    private Path dir;

    @BeforeMethod(alwaysRun = true)
    public void folder() throws Exception {
        dir = Files.createTempDirectory("dropdowns");
    }

    @AfterClass(alwaysRun = true)
    public void closeBrowser() {
        ScanBrowser.close();
    }

    /** The page as scanned, for the tests that only read it. */
    private static PageModel page() throws Exception {
        return ScanBrowser.page("/dropdowns.html", "Dropdowns");
    }

    private PageModel scan(String... more) throws Exception {
        return ScanBrowser.scan(dir, "/dropdowns.html", "Dropdowns", more);
    }

    /** Every dropdown once, by its label; no menu, option, wrapper or table cell. */
    @Test
    public void everyDropdownIsFoundOnceByItsLabel() throws Exception {
        PageModel page = page();
        List<String> found = page.elementNames().stream().filter(n -> n.contains("ropdown")).toList();
        Assert.assertEquals(found, List.of("User Role dropdown", "Status dropdown", "Department dropdown", "Shift dropdown",
                "Country dropdown", "Currency dropdown", "Region dropdown", "Skill dropdown", "Grade dropdown", "Dropdown", "Dropdown 2"), page.elementNames().toString());
        Assert.assertTrue(page.elementNames().contains("Number"), "a label shared with a dropdown isn't the field's: " + page.elementNames());
        Assert.assertTrue(page.elementNames().contains("My account button"), page.elementNames().toString());
        String box = "[contains(concat(\" \", normalize-space(@class), \" \"), \" %s \")])[1]";
        Assert.assertEquals(page.locators("User Role dropdown").get(0),
                "xpath=(//label[normalize-space()='User Role']/following::div" + box.formatted("oxd-select-text"));
        Assert.assertEquals(page.locators("Status dropdown").get(0),
                "xpath=(//label[normalize-space()='Status']/following::div" + box.formatted("oxd-select-text-input"));
        for (String readOnly : List.of("Country", "Currency")) {
            Assert.assertEquals(page.locators(readOnly + " dropdown").get(0), "xpath=(//label[normalize-space()='" + readOnly
                    + "']/following::div" + box.formatted("oxd-select-text-input"), "the locator it has once the form can be edited");
        }
        Assert.assertEquals(page.locators("Skill dropdown").get(0), "id=skill");
    }

    /** The option chosen today is in no name and no locator. */
    @Test
    public void theChosenOptionIsNotUsed() throws Exception {
        PageModel page = page();
        for (String name : page.elementNames().stream().filter(n -> n.contains("ropdown")).toList()) {
            for (String value : List.of("Admin", "Enabled", "Finance", "Night", "North", "India", "Rupee", "+44", "Compact")) {
                Assert.assertFalse(name.contains(value) || page.locators(name).toString().contains(value), name + ": " + page.locators(name));
            }
        }
    }

    @Test
    public void withoutFieldsThereAreNoDropdowns() throws Exception {
        PageModel page = scan("--include", "buttons");
        Assert.assertTrue(page.elementNames().stream().noneMatch(n -> n.contains("ropdown")), page.elementNames().toString());
    }

    @Test
    public void aMergeAddsOnlyWhatIsMissing() throws Exception {
        scan();
        Path file = dir.resolve("dropdowns.yaml");
        String all = Files.readString(file);
        scan("--merge");
        Assert.assertEquals(Files.readString(file), all, "nothing is new");
    }

    /** The generated locator works with select(text), which opens the list and clicks the option. */
    @Test
    public void aTestCanChooseAnOption() throws Exception {
        String locator = page().locators("User Role dropdown").get(0);
        ScanBrowser.start();
        DriverManager.getDriver().get(com.accelerator.config.ConfigManager.baseUrl() + "/dropdowns.html");
        PageElement role = SmartElement.of("User Role dropdown", By.xpath(locator.substring("xpath=".length())));
        role.select("ESS");
        Assert.assertEquals(role.selectedText(), "ESS");
    }

    /** A dialog whose only new control is a custom dropdown is a new form; choosing another option isn't. */
    @Test
    public void watchNoticesANewDropdown() throws Exception {
        ScanBrowser.start();
        var driver = DriverManager.getDriver();
        driver.get(com.accelerator.config.ConfigManager.baseUrl() + "/dropdowns.html");
        var js = (org.openqa.selenium.JavascriptExecutor) driver;
        var field = WatchPage.class.getDeclaredField("FIELDS");
        field.setAccessible(true);
        String script = (String) field.get(null);
        List<?> before = (List<?>) js.executeScript(script);
        Assert.assertTrue(before.contains("d:DIV||User Role"), before.toString());
        js.executeScript("document.querySelector('.oxd-select-text-input').textContent = 'ESS';");
        Assert.assertEquals(js.executeScript(script), before, "another option");
        js.executeScript("document.querySelector('main').insertAdjacentHTML('beforeend', '<div><label>Location</label>"
                + "<div class=\"my-select\" tabindex=\"0\">Any</div></div>');");
        Assert.assertTrue(((List<?>) js.executeScript(script)).contains("d:DIV||Location"), "a new one");
    }
}
