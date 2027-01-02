package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.By;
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

/**
 * pick against the local site (pick.html): the person points at elements and only those are added, even where a scan
 * leaves elements out (inside a table, plain text). With and without WebDriver BiDi.
 */
@Test(singleThreaded = true)
public class PickTest {

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("browser.bidi");
    }

    @DataProvider
    public Object[][] bidi() {
        return new Object[][]{{true}, {false}};
    }

    @Test(dataProvider = "bidi")
    public void onlyWhatYouPickIsAdded(boolean bidi) throws Exception {
        Path out = Files.createTempDirectory("pick");
        Path file = out.resolve("pick.yaml");
        // an element found by its place only, as older files have them: looked at again when a page is added to
        Files.writeString(file, "url: /pick.html\nelements:\n  Edit button 2: xpath=(//button[normalize-space()='Edit'])[2]\n");
        System.setProperty("browser.bidi", String.valueOf(bidi));
        DriverManager.start();
        try (PanelWindow p = start(out, "/pick.html")) {
            WebDriver d = p.d;

            // a button, a row's button inside the table, and plain text; the page gets none of the clicks
            p.until("the page is read", () -> p.status().startsWith("Pick elements"));
            p.shortcut("p");
            p.until("picking, with the shortcut", p::picking);
            p.click(By.id("save"));
            p.until("the button", () -> p.names().equals("Save claim button"));
            p.click(By.xpath("(//table//button)[2]"));
            p.until("one for every row", () -> p.names().equals("Save claim button|Edit row button"));
            p.click(By.cssSelector(".summary span"));
            p.until("plain text by the part that stays", () -> p.names().endsWith("|Total message"));
            Assert.assertEquals(p.notSaved(), "3");
            p.rename("Save claim button", "Save the claim button");
            p.save("3 added");
            String yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("Save the claim button:") && yaml.contains("id=save"), yaml);
            Assert.assertTrue(yaml.contains("Edit row button:   # ${name}: e.g. Ben") && !yaml.contains("nth-of-type(2)"),
                    "in the row it was picked in, for every row: " + yaml);
            Assert.assertTrue(yaml.contains("Total message:") && yaml.contains("starts-with(normalize-space()"), yaml);
            Assert.assertFalse(yaml.contains("Email") || yaml.contains("Help"), "nothing that wasn't picked: " + yaml);
            Assert.assertEquals(p.notSaved(), "0");
            Assert.assertEquals(p.inApp("return String(document.querySelectorAll('[data-acc-pick], [data-acc-pick-name]').length)"), "0",
                    "the marks are taken off");

            // renaming what is saved renames it in the file; another first locator goes there too
            p.rename("Save the claim button", "Submit claim button");
            Assert.assertEquals(p.notSaved(), "1");
            p.save("1 changed");
            yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("Submit claim button:") && !yaml.contains("Save the claim button"), yaml);
            Assert.assertTrue(yaml.contains("id=save"), yaml);

            // Shift+click a container: everything inside the form, nothing outside it
            if (!p.picking()) {
                p.pick();
            }
            synchronized (p.panel) {
                WebElement form = d.findElement(By.id("claim"));
                int below = form.getSize().getHeight() / 2 - 10;   // the empty bottom of the form, not one of its fields
                new Actions(d).moveToElement(form, 0, below).keyDown(Keys.SHIFT).click().keyUp(Keys.SHIFT).perform();
            }
            p.until("the form's fields", () -> p.names().contains("Email") && p.names().contains("Amount"));
            p.save("2 added");
            Assert.assertFalse(Files.readString(file).contains("Help"), "the link outside the form");

            // Custom dropdowns (no <select>): a click on the text inside picks the dropdown's box, named by its group's label
            if (!p.picking()) {
                p.pick();
            }
            p.click(By.cssSelector(".oxd-select-text-input"));
            p.until("named by its group's label", () -> p.names().contains("User Role dropdown"));
            p.save("1 added");
            yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("//label[normalize-space()='User Role']/following::div"), "found from the label: " + yaml);
            Assert.assertTrue(yaml.contains("oxd-select-text ") && !yaml.contains("oxd-select-text-input"),
                    "the dropdown's box, not the text in it: " + yaml);

            // taken off the list: the file keeps it until you say so
            p.inPanel("document.querySelector('#elements button[aria-label=\"Remove Total message\"]').click(); return ''");
            p.until("off the list", () -> p.status().contains("pick.yaml still has it"));
            Assert.assertTrue(Files.readString(file).contains("Total message:"));
            p.inPanel("document.querySelector('#status button').click(); return ''");
            p.until("out of the file", () -> p.status().contains("is removed from pick.yaml"));
            Assert.assertFalse(Files.readString(file).contains("Total message:"));

            // Esc: picking stops, and the page is itself again
            if (!p.picking()) {
                p.pick();
            }
            synchronized (p.panel) {
                new Actions(d).sendKeys(Keys.ESCAPE).perform();
            }
            p.until("stopped", () -> !p.picking());
            Assert.assertEquals(p.inApp("return String(window.pageClicks)"), "0", "no clicks reached the page while picking");
        } finally {
            DriverManager.quit();
        }
    }

    @Test
    public void whatWasNotSavedIsSavedAtTheEndAndOnlyOnce() throws Exception {
        Path out = Files.createTempDirectory("pick-end");
        DriverManager.start();
        try (PanelWindow p = start(out, "/app/people/1")) {
            p.pick();
            p.click(By.tagName("h1"));
            p.until("the heading", () -> !p.names().isEmpty());
            synchronized (p.panel) {
                p.panel.saveRest();
            }
            String saved = Files.readString(out.resolve("app-people-details.yaml"));
            synchronized (p.panel) {
                p.panel.saveRest();
            }
            Assert.assertEquals(Files.readString(out.resolve("app-people-details.yaml")), saved);
        } finally {
            DriverManager.quit();
        }
    }

    private static PanelWindow start(Path out, String path) throws Exception {
        WebDriver d = DriverManager.getDriver();
        d.get(ConfigManager.baseUrl() + path);
        return PanelWindow.open(d, Options.parse(new String[]{"--pick", path, "--out", out.toString()}));
    }
}
