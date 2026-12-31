package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/** pick with the panel in a window of its own (generator.panel=window), working in the application's window. */
@Test(singleThreaded = true)
public class PickPanelTest {

    private WebDriver d;
    private PanelWindow p;
    private Path pages;

    @BeforeClass
    public void start() throws Exception {
        pages = Files.createTempDirectory("pick-panel");
        DriverManager.start();
        d = DriverManager.getDriver();
        d.get(ConfigManager.baseUrl() + "/rows/employees.html");
        p = PanelWindow.open(d, Options.parse(new String[]{"--pick", "--out", pages.toString()}));
    }

    @AfterClass(alwaysRun = true)
    public void stop() {
        if (p != null) {
            p.close();
        }
        DriverManager.quit();
    }

    @Test
    public void picksGoToThePanelAndIntoTheProject() throws Exception {
        p.until("the page is read", () -> p.inPanel("return document.getElementById('status').textContent").startsWith("Pick elements"));
        Assert.assertEquals(p.inPanel("return document.getElementById('download').textContent"), "Save to project");
        p.pick();
        p.click(By.xpath("(//button | //a)[1]"));
        p.until("the pick is listed", () -> p.names().split("\\|").length == 1 && !p.names().isEmpty());
        String first = p.names();
        p.press("download");
        p.until("saved", () -> p.inPanel("return document.getElementById('status').textContent").contains("1 added (new file)"));
        Path file = only(pages);
        Assert.assertTrue(Files.readString(file).contains("  " + first + ":"), Files.readString(file));

        // another page: picked, never saved, and there at the end
        synchronized (p.panel) {
            d.get(ConfigManager.baseUrl() + "/jsp/login.html");
        }
        p.until("the new page is shown", () -> p.names().isEmpty());
        p.pick();
        p.click(By.name("userName"));
        p.until("the field is listed", () -> p.names().equals("User Name"));
        p.panel.saveRest();
        Assert.assertTrue(Files.readString(pages.resolve("jsp-login.yaml")).contains("  User Name:\n    - name=userName\n"));
        Assert.assertEquals(Files.readString(file).split(first, -1).length, 2, "what was saved isn't added again");

        // a cell of a table: the table is picked, and the panel has a locator for the cell, which can be added and saved
        synchronized (p.panel) {
            d.get(ConfigManager.baseUrl() + "/rows/people-cells.html");
        }
        p.until("the table's page is shown", () -> p.names().isEmpty());
        p.pick();
        String code = "return (document.querySelector('#cell code') || document.createElement('p')).textContent";
        p.click(By.xpath("//td[.='EM-1011']"));
        p.until("the locator", () -> p.inPanel(code).startsWith("//table[@id='people']") && p.inPanel(code).contains("'Asha Verma'"));
        p.click(By.xpath("//td[.='EM-1013']"));
        p.until("the next cell's locator", () -> p.inPanel(code).contains("'Cara Diaz'"));
        Assert.assertEquals(p.names(), "People table", "still there after a second cell");
        p.inPanel("document.querySelector('#cell > button').click(); return ''");
        p.until("the cell in the list", () -> p.names().contains("Employee ID cell"));
        p.panel.saveRest();
        String saved = Files.readString(pages.resolve("rows-people-cells.yaml"));
        Assert.assertTrue(saved.contains("Employee ID cell: ") && saved.contains("${name}"), saved);
    }

    @Test(dependsOnMethods = "picksGoToThePanelAndIntoTheProject")
    public void onlyThePanelReachesTheCommand() throws Exception {
        URI address = URI.create(p.inPanel("return location.href"));
        Assert.assertEquals(address.getHost(), "127.0.0.1");
        HttpURLConnection c = (HttpURLConnection) address.resolve("/call").toURL().openConnection();
        Assert.assertEquals(c.getResponseCode(), 404);
    }

    @Test(dependsOnMethods = "onlyThePanelReachesTheCommand")
    public void closingThePanelEndsIt() {
        synchronized (p.panel) {
            d.switchTo().window(p.panel.panelWindow()).close();
            d.switchTo().window(p.app);
        }
        Assert.assertThrows(PickPanel.Closed.class, () -> p.panel.step());
    }

    @Test
    public void theOptionsThePanelReplacesAreRefused() {
        Assert.assertThrows(IllegalArgumentException.class, () -> Options.parse(new String[]{"--pick", "--name", "Home"}));
    }

    private static Path only(Path dir) throws Exception {
        try (var files = Files.list(dir)) {
            return files.toList().get(0);
        }
    }
}
