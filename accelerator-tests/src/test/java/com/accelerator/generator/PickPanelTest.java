package com.accelerator.generator;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

/** pick --panel with the panel in a window of its own (generator.panel=window), working in the application's window. */
@Test(singleThreaded = true)
public class PickPanelTest {

    private WebDriver d;
    private PickPanel panel;
    private Path pages;
    private String app;

    @BeforeClass
    public void start() throws Exception {
        pages = Files.createTempDirectory("pick-panel");
        DriverManager.start();
        d = DriverManager.getDriver();
        d.get(ConfigManager.baseUrl() + "/rows/employees.html");
        app = d.getWindowHandle();
        System.setProperty("generator.panel", "window");
        panel = PickPanel.open(d, Options.parse(new String[]{"--pick", "--panel", "--out", pages.toString()}));
    }

    @AfterClass(alwaysRun = true)
    public void stop() {
        System.clearProperty("generator.panel");
        if (panel != null) {
            panel.close();
        }
        DriverManager.quit();
    }

    @Test
    public void picksGoToThePanelAndIntoTheProject() throws Exception {
        until("the page is read", () -> inPanel("return document.getElementById('status').textContent").startsWith("Pick elements"));
        Assert.assertEquals(inPanel("return document.getElementById('download').textContent"), "Save to project");
        press("pick");
        until("picking", () -> inApp("return String(!!window.__accPage && __accPage.picker() && __accPage.picker().on())").equals("true"));
        click(By.xpath("(//button | //a)[1]"));
        until("the pick is listed", () -> names().split("\\|").length == 1 && !names().isEmpty());
        String first = names();
        press("download");
        until("saved", () -> inPanel("return document.getElementById('status').textContent").contains("1 added (new file)"));
        Path file = only(pages);
        Assert.assertTrue(Files.readString(file).contains("  " + first + ":"), Files.readString(file));

        // another page: picked, never saved, and there at the end
        synchronized (panel) {
            d.get(ConfigManager.baseUrl() + "/jsp/login.html");
        }
        until("the new page is shown", () -> names().isEmpty());
        press("pick");
        until("picking", () -> inApp("return String(!!window.__accPage && __accPage.picker() && __accPage.picker().on())").equals("true"));
        click(By.name("userName"));
        until("the field is listed", () -> names().equals("User Name"));
        panel.saveRest();
        Assert.assertTrue(Files.readString(pages.resolve("jsp-login.yaml")).contains("  User Name:\n    - name=userName\n"));
        Assert.assertEquals(Files.readString(file).split(first, -1).length, 2, "what was saved isn't added again");

        // a cell of a table: the table is picked, and the panel has a locator for the cell, which can be added and saved
        synchronized (panel) {
            d.get(ConfigManager.baseUrl() + "/rows/people-cells.html");
        }
        until("the table's page is shown", () -> names().isEmpty());
        press("pick");
        until("picking", () -> inApp("return String(!!window.__accPage && __accPage.picker() && __accPage.picker().on())").equals("true"));
        String code = "return (document.querySelector('#cell code') || document.createElement('p')).textContent";
        click(By.xpath("//td[.='EM-1011']"));
        until("the locator", () -> inPanel(code).startsWith("//table[@id='people']") && inPanel(code).contains("'Asha Verma'"));
        click(By.xpath("//td[.='EM-1013']"));
        until("the next cell's locator", () -> inPanel(code).contains("'Cara Diaz'"));
        Assert.assertEquals(names(), "People table", "still there after a second cell");
        inPanel("document.querySelector('#cell > button').click(); return ''");
        until("the cell in the list", () -> names().contains("Employee ID cell"));
        panel.saveRest();
        String saved = Files.readString(pages.resolve("rows-people-cells.yaml"));
        Assert.assertTrue(saved.contains("Employee ID cell: ") && saved.contains("${name}"), saved);
    }

    @Test(dependsOnMethods = "picksGoToThePanelAndIntoTheProject")
    public void onlyThePanelReachesTheCommand() throws Exception {
        URI address = URI.create(inPanel("return location.href"));
        Assert.assertEquals(address.getHost(), "127.0.0.1");
        HttpURLConnection c = (HttpURLConnection) address.resolve("/call").toURL().openConnection();
        Assert.assertEquals(c.getResponseCode(), 404);
    }

    @Test(dependsOnMethods = "onlyThePanelReachesTheCommand")
    public void closingThePanelEndsIt() {
        synchronized (panel) {
            d.switchTo().window(panel.panelWindow()).close();
            d.switchTo().window(app);
        }
        Assert.assertThrows(PickPanel.Closed.class, () -> panel.step());
    }

    @Test
    public void theOptionsThePanelReplacesAreRefused() {
        Assert.assertThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--url", "/", "--watch", "--panel"}));
        Assert.assertThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--pick", "--panel", "--name", "Home"}));
    }

    private String names() {
        return inPanel("return [...document.querySelectorAll('#elements .top input')].map(i => i.value).join('|')");
    }

    private void press(String id) {
        inPanel("document.getElementById('" + id + "').click(); return ''");
    }

    private String inApp(String script) {
        synchronized (panel) {
            return String.valueOf(((JavascriptExecutor) d).executeScript(script));
        }
    }

    private String inPanel(String script) {
        synchronized (panel) {
            d.switchTo().window(panel.panelWindow());
            try {
                return String.valueOf(((JavascriptExecutor) d).executeScript(script));
            } finally {
                d.switchTo().window(app);
            }
        }
    }

    private void click(By by) {
        synchronized (panel) {
            d.findElement(by).click();
        }
    }

    private void until(String what, Supplier<Boolean> done) {
        long end = System.currentTimeMillis() + 20_000;
        while (!done.get()) {
            Assert.assertTrue(System.currentTimeMillis() < end, "not in time: " + what + "; the panel says: "
                    + inPanel("return document.body.innerText"));
            panel.step();
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static Path only(Path dir) throws Exception {
        try (var files = Files.list(dir)) {
            return files.toList().get(0);
        }
    }
}
