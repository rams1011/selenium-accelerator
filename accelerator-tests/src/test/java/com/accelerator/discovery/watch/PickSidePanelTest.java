package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * pick at the side of the browser's window. WebDriver can't look into a side panel, so this checks what it does:
 * it takes the picks, names them on the page, and its list ends up in the page file. PickPanelTest presses its buttons.
 */
@Test(singleThreaded = true)
public class PickSidePanelTest {

    private static final String PICKING = "return !!(window.__accPage && __accPage.picker() && __accPage.picker().on())";

    private WebDriver d;
    private PickPanel panel;
    private Path pages;

    @BeforeClass
    public void start() throws Exception {
        pages = Files.createTempDirectory("pick-side");
        DriverManager.start();
        d = DriverManager.getDriver();
        panel = PickPanel.open(d, Options.parse(new String[]{"--pick", "--out", pages.toString()}));
    }

    @AfterClass(alwaysRun = true)
    public void stop() {
        if (panel != null) {
            panel.close();
        }
        DriverManager.quit();
    }

    @Test
    public void thePanelIsInTheBrowsersWindowAndTakesThePicks() throws Exception {
        Assert.assertNull(panel.panelWindow(), "no window of its own");
        Assert.assertEquals(d.getWindowHandles().size(), 1);
        go("/jsp/login.html");
        until("the panel has read the page", () -> yes("return !!window.__accPage"));
        yes("return __accPage.pick(true)");
        click(By.name("userName"));
        until("the pick is in the panel's list", () -> panel.listed().equals(List.of("User Name")));

        go("/forms.html");   // the panel stays, on another page
        until("the panel has read the next page", () -> yes("return !!window.__accPage"));
        Assert.assertTrue(panel.panelAsks());
        yes("return __accPage.pick(true)");
        click(By.id("email"));
        until("the pick is in the panel's list", () -> panel.listed().equals(List.of("User Name", "Email")));
        until("no button while the panel is open", () -> !yes("return document.querySelector('acc-side').getBoundingClientRect().width > 0"));
        panel.saveRest();
        Assert.assertTrue(Files.readString(pages.resolve("jsp-login.yaml")).contains("- name=userName"));
        Assert.assertTrue(Files.readString(pages.resolve("forms.yaml")).contains("- id=email"));
        Assert.assertTrue(yes(PICKING));
    }

    @Test
    public void aBrowserThatTakesNoExtensionGetsThePanelInItsOwnWindow() throws Exception {
        System.setProperty("browser.bidi", "false");   // the connection an extension is added over
        WebDriver plain = com.accelerator.driver.DriverFactory.create();
        try (PickPanel p = PickPanel.open(plain, Options.parse(new String[]{"--pick", "--out", pages.toString()}))) {
            Assert.assertNotNull(p.panelWindow());
            Assert.assertEquals(plain.getWindowHandles().size(), 2);
        } finally {
            System.clearProperty("browser.bidi");
            plain.quit();
        }
    }

    private void go(String path) {
        synchronized (panel) {
            d.get(ConfigManager.baseUrl() + path);
        }
    }

    private void click(By by) {
        synchronized (panel) {
            d.findElement(by).click();
        }
    }

    private boolean yes(String script) {
        synchronized (panel) {
            return Boolean.TRUE.equals(((JavascriptExecutor) d).executeScript(script));
        }
    }

    private void until(String what, BooleanSupplier done) {
        long end = System.currentTimeMillis() + 20_000;
        while (!done.getAsBoolean()) {
            Assert.assertTrue(System.currentTimeMillis() < end, "not in time: " + what);
            panel.step();
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
