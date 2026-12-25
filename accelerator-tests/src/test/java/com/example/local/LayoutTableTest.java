package com.example.local;

import com.accelerator.generator.Watcher;
import com.accelerator.model.PageFileReader;
import com.accelerator.model.PageModel;
import org.openqa.selenium.By;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.interactions.Actions;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * JSP and servlet pages lay forms out with tables (site/jsp): their fields are the page's own elements, while the
 * tables that hold data are still left to the table steps. And Pick and Capture work on a sign-in form.
 */
@Test(singleThreaded = true)
public class LayoutTableTest {

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("summary.dir");
    }

    @Test
    public void aSignInFormInATableIsScanned() throws Exception {
        PageModel page = scan("/jsp/login.html", "Login");
        List<String> names = page.elementNames().stream().toList();
        Assert.assertTrue(names.containsAll(List.of("User Name", "Password", "Login button", "Clear button")), names.toString());
        Assert.assertTrue(names.contains("Claims home link"), "outside the inner table, in the page's own: " + names);
        Assert.assertTrue(names.stream().noneMatch(n -> n.contains("table")), "a layout table is no element: " + names);
        Assert.assertEquals(page.locators("User Name").get(0), "name=userName");
    }

    @Test
    public void aFormInATableIsScannedAndADataTableIsNot() throws Exception {
        PageModel page = scan("/jsp/claim.html", "Claim");
        List<String> names = page.elementNames().stream().toList();
        Assert.assertTrue(names.containsAll(List.of("Claim number", "Type dropdown", "Details", "Save claim button")), names.toString());
        Assert.assertEquals(page.locators("Details").get(0),
                "xpath=//th[normalize-space()='Details:']/following-sibling::*[1]//textarea", "no name or id: found by the text before it");
        Assert.assertEquals(names.stream().filter(n -> n.endsWith("table")).count(), 2L, "the two data tables: " + names);
        Assert.assertEquals(names.stream().filter(n -> n.startsWith("Edit")).count(), 1L, "one for every row: " + names);
        Assert.assertTrue(names.stream().noneMatch(n -> n.contains("Alpha") || n.contains("Bolt")), "no data in names: " + names);
    }

    @Test
    public void onASignInFormOnlyWhatYouPickIsAdded() throws Exception {
        Path out = Files.createTempDirectory("watch-login");
        Path file = out.resolve("login.yaml");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-login-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/jsp/login.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--url", "/jsp/login.html", "--name", "Welcome", "--out", out.toString(), "--no-shots",
                    "--no-auto-capture", "--watch-first-scan", "none", "-Dhealing.store.update=false");
            String first = String.valueOf(w.step());
            Assert.assertTrue(first.contains("login.yaml: not scanned (--watch-first-scan=none)"), first);
            Assert.assertFalse(Files.exists(file), "nothing written until you pick");

            new Actions(d).keyDown(Keys.ALT).keyDown(Keys.SHIFT).sendKeys("p").keyUp(Keys.SHIFT).keyUp(Keys.ALT).perform();
            d.findElement(By.name("userName")).click();
            d.findElement(By.name("password")).click();
            new Actions(d).sendKeys(Keys.ENTER).perform();
            w.pause(3000);
            String added = String.valueOf(w.step());
            Assert.assertTrue(added.contains("2 added to login.yaml"), added);
            Assert.assertEquals(List.copyOf(read(file).elementNames()), List.of("User Name", "Password"), Files.readString(file));

            w.capture();
            String captured = String.valueOf(w.step());
            Assert.assertTrue(captured.contains("added to login.yaml"), "Capture works on the form too: " + captured);
            Assert.assertTrue(read(file).elementNames().contains("Login button"), Files.readString(file));

            // signed in: the page behind the form has a file of its own, and is not scanned either
            d.findElement(By.cssSelector("input[type=submit]")).click();
            String page = String.valueOf(w.step());
            Assert.assertTrue(page.contains("Welcome: not scanned (--watch-first-scan=none)"), page);
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    private static PageModel scan(String url, String name) throws Exception {
        Path dir = Files.createTempDirectory("layout-table");
        var run = Class.forName("com.accelerator.generator.PageGenerator").getDeclaredMethod("run", String[].class);
        run.setAccessible(true);
        Assert.assertEquals(run.invoke(null, (Object) new String[]{"--url", url, "--name", name, "--out", dir.toString(),
                "--no-shots", "-Dhealing.store.update=false"}), 0);
        return read(dir.resolve(name.toLowerCase(java.util.Locale.ROOT) + ".yaml"));
    }

    private static PageModel read(Path file) throws Exception {
        return PageFileReader.read(file.getFileName().toString(), Files.readString(file), file.toString());
    }
}
