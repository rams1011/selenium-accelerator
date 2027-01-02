package com.accelerator.discovery.watch;

import com.accelerator.discovery.scan.ScanBrowser;
import com.accelerator.driver.DriverManager;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.Test;

import java.util.List;

/** What the watch reads on the page. */
@Test(singleThreaded = true)
public class WatchPageTest {

    @AfterClass(alwaysRun = true)
    public void closeBrowser() {
        ScanBrowser.close();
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
