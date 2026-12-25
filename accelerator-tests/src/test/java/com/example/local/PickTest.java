package com.example.local;

import com.accelerator.generator.Watcher;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * --watch pick mode against the local site (pick.html): the person points at elements and only those are added,
 * even where a scan leaves elements out (inside a table, plain text). With and without WebDriver BiDi.
 */
@Test(singleThreaded = true)
public class PickTest {

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("summary.dir");
        System.clearProperty("browser.bidi");
    }

    @DataProvider
    public Object[][] bidi() {
        return new Object[][]{{true}, {false}};
    }

    @Test(dataProvider = "bidi")
    public void onlyWhatYouPickIsAdded(boolean bidi) throws Exception {
        Path out = Files.createTempDirectory("watch-pick");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-pick-reports").toString());
        System.setProperty("browser.bidi", String.valueOf(bidi));   // false: picks are collected from the page
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/pick.html");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--pick", "/pick.html", "--name", "Pick", "--out", out.toString(), "--no-shots", "-Dhealing.store.update=false");
            Path file = out.resolve("pick.yaml");

            // pick: the page is known, nothing is written until you pick
            String first = String.valueOf(w.step());
            Assert.assertTrue(first.contains("/pick.html -> Pick: ready to pick"), first);
            Assert.assertFalse(Files.exists(file), "nothing written on the first visit");

            // Pick a button (renamed), a row's button inside the table, and plain text; the page gets none of the clicks
            shortcut(d, "p");
            d.findElement(By.id("save")).click();
            d.findElements(By.xpath("//table//button")).get(1).click();
            d.findElement(By.cssSelector(".summary span")).click();
            List<Map<String, Object>> picked = picked(d);
            Assert.assertEquals(picked.size(), 3, "three picks: " + picked);
            Assert.assertEquals(picked.get(0).get("label"), "Save claim button", "named as the scanner names it: " + picked);
            Assert.assertEquals(picked.get(1).get("label"), "Edit row button", "one for every row: " + picked);
            Assert.assertEquals(picked.get(1).get("weak"), Boolean.FALSE, "found by the row's name: " + picked);
            Assert.assertEquals(picked.get(2).get("label"), "Total message", "plain text by the part that stays: " + picked);
            js(d, "window.__accWatchRename(1, 'Save the claim')");
            new Actions(d).sendKeys(Keys.ENTER).perform();
            Assert.assertEquals(js(d, "return window.pageClicks"), 0L, "the page received no clicks while picking");

            w.pause(3000);
            String added = String.valueOf(w.step());
            Assert.assertTrue(added.contains("pick on /pick.html: 3 added to pick.yaml"), added);
            Assert.assertEquals(w.lastStatus(), "Page generator: 3 added to pick.yaml");
            String yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("Save the claim button:") && yaml.contains("id=save"), yaml);
            Assert.assertTrue(yaml.contains("Edit row button:   # ${name}: e.g. Ben") && !yaml.contains("nth-of-type(2)"),
                    "in the row it was picked in, for every row: " + yaml);
            Assert.assertTrue(yaml.contains("Total message:") && yaml.contains("starts-with(normalize-space()"), yaml);
            Assert.assertFalse(yaml.contains("Email") || yaml.contains("Help"), "nothing that wasn't picked: " + yaml);
            Assert.assertEquals(js(d, "return document.querySelectorAll('[data-acc-pick], [data-acc-pick-name]').length"), 0L,
                    "the marks are taken off");

            // The same element again: already there, under the name the file gives it
            shortcut(d, "p");
            d.findElement(By.id("save")).click();
            new Actions(d).sendKeys(Keys.ENTER).perform();
            w.pause(3000);
            String again = String.valueOf(w.step());
            Assert.assertTrue(again.contains("0 added to pick.yaml, 1 already there"), again);

            // Another row's button is the same element; so are two picked together
            shortcut(d, "p");
            d.findElements(By.xpath("//table//button")).get(0).click();
            d.findElements(By.xpath("//table//button")).get(2).click();
            new Actions(d).sendKeys(Keys.ENTER).perform();
            w.pause(3000);
            String rows = String.valueOf(w.step());
            Assert.assertTrue(rows.contains("0 added to pick.yaml, 1 already there"), rows);
            Assert.assertFalse(rows.contains("not added"), rows);

            // Shift+click a container: everything inside the form, nothing outside it
            shortcut(d, "p");
            WebElement form = d.findElement(By.id("claim"));
            int below = form.getSize().getHeight() / 2 - 10;   // the empty bottom of the form, not one of its fields
            new Actions(d).moveToElement(form, 0, below).keyDown(Keys.SHIFT).click().keyUp(Keys.SHIFT).perform();
            Assert.assertEquals(picked(d).get(0).get("all"), Boolean.TRUE, "a container: " + picked(d));
            new Actions(d).sendKeys(Keys.ENTER).perform();
            w.pause(3000);
            String inside = String.valueOf(w.step());
            Assert.assertTrue(inside.contains("2 added to pick.yaml, 1 already there"), "Email and Amount; Save is there: " + inside);
            yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("Email") && yaml.contains("Amount"), yaml);
            Assert.assertFalse(yaml.contains("Help"), "the link outside the form: " + yaml);

            // Custom dropdowns (no <select>): a click on the text inside picks the dropdown's box, named by its group's
            // label and found from it; a typed name that ends with a kind keeps it
            shortcut(d, "p");
            List<WebElement> boxes = d.findElements(By.cssSelector(".oxd-select-text-input"));
            boxes.get(0).click();
            d.findElements(By.cssSelector(".oxd-select-text--after i")).get(1).click();
            Assert.assertEquals(picked(d).get(0).get("label"), "User Role dropdown", "named by its group's label: " + picked(d));
            Assert.assertEquals(picked(d).get(0).get("weak"), Boolean.FALSE, "found from its label: " + picked(d));
            js(d, "window.__accWatchRename(2, 'Account status dropdown')");
            new Actions(d).sendKeys(Keys.ENTER).perform();
            w.pause(3000);
            String dropdowns = String.valueOf(w.step());
            Assert.assertTrue(dropdowns.contains("2 added to pick.yaml"), dropdowns);
            yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("User Role dropdown:") && yaml.contains("Account status dropdown:"), yaml);
            Assert.assertTrue(yaml.contains("//label[normalize-space()='User Role']/following::div"), "found from the label: " + yaml);
            Assert.assertTrue(yaml.contains("oxd-select-text ") && !yaml.contains("oxd-select-text-input"),
                    "the dropdown's box, not the text in it: " + yaml);
            Assert.assertFalse(yaml.contains("dropdown message") || yaml.contains("dropdown dropdown"), yaml);

            // Esc: nothing is sent
            shortcut(d, "p");
            d.findElement(By.id("help")).click();
            new Actions(d).sendKeys(Keys.ESCAPE).perform();
            w.pause(1500);
            Assert.assertNull(w.step(), "cancelled");
            Assert.assertEquals(d.getCurrentUrl(), com.accelerator.config.ConfigManager.baseUrl() + "/pick.html",
                    "the Help link wasn't followed");
            Assert.assertFalse(Files.readString(file).contains("Help"));
            Assert.assertEquals(js(d, "return window.pageClicks"), 0L, "still no clicks reached the page");
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    @Test
    public void nothingChangesByItselfWhenAnotherRecordOpens() throws Exception {
        Path out = Files.createTempDirectory("pick-records");
        System.setProperty("summary.dir", Files.createTempDirectory("pick-records-reports").toString());
        com.accelerator.driver.DriverManager.start();
        try {
            WebDriver d = com.accelerator.driver.DriverManager.getDriver();
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/people/1");
            com.accelerator.core.Waits.pageReady();
            Watcher w = Watcher.start(d, "--pick", "/app/people/1", "--out", out.toString(), "--no-shots", "-Dhealing.store.update=false");
            Assert.assertTrue(String.valueOf(w.step()).endsWith("ready to pick"));
            shortcut(d, "p");
            d.findElement(By.tagName("h1")).click();
            new Actions(d).sendKeys(Keys.ENTER).perform();
            w.pause(3000);
            Assert.assertTrue(String.valueOf(w.step()).contains("1 added to"), w.lastStatus());
            Path file = out.resolve("app-people-details.yaml");
            String picked = Files.readString(file);

            // --watch compares the second record with the file and corrects names in it; pick leaves the file alone
            d.get(com.accelerator.config.ConfigManager.baseUrl() + "/app/people/2");
            com.accelerator.core.Waits.pageReady();
            for (int i = 0; i < 3; i++) {
                Assert.assertNull(w.step());
            }
            Assert.assertEquals(Files.readString(file), picked);
            w.finish();
        } finally {
            com.accelerator.driver.DriverManager.quit();
        }
    }

    private static void shortcut(WebDriver d, String key) {
        new Actions(d).keyDown(Keys.ALT).keyDown(Keys.SHIFT).sendKeys(key).keyUp(Keys.SHIFT).keyUp(Keys.ALT).perform();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> picked(WebDriver d) {
        return (List<Map<String, Object>>) js(d, "return window.__accWatchPicked()");
    }

    private static Object js(WebDriver d, String script) {
        return ((JavascriptExecutor) d).executeScript(script);
    }
}
