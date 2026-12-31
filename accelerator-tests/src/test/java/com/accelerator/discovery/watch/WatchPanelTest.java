package com.accelerator.discovery.watch;

import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.options.Options;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** watch with its panel: what the watch writes is listed there, and more is picked, renamed and saved from it. */
@Test(singleThreaded = true)
public class WatchPanelTest {

    private String savedUpdate;

    @BeforeMethod(alwaysRun = true)
    public void remember() {
        savedUpdate = System.getProperty("healing.store.update");
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        System.clearProperty("summary.dir");
        if (savedUpdate == null) {
            System.clearProperty("healing.store.update");
        } else {
            System.setProperty("healing.store.update", savedUpdate);
        }
    }

    @Test
    public void whatTheWatchWritesIsListedAndMoreIsPicked() throws Exception {
        Path out = Files.createTempDirectory("watch-panel");
        System.setProperty("summary.dir", Files.createTempDirectory("watch-panel-reports").toString());
        DriverManager.start();
        WebDriver d = DriverManager.getDriver();
        d.get(ConfigManager.baseUrl() + "/pick.html");
        Options o = Options.parse(new String[]{"--url", "/pick.html", "--watch", "--out", out.toString(), "--no-shots",
                "-Dhealing.store.update=false"});
        try (PanelWindow p = PanelWindow.open(d, o)) {
            Watcher w = Watcher.start(d, o);
            w.with(p.panel);
            p.also = () -> step(w);

            Path file = out.resolve("pick.yaml");
            p.until("the page's elements are listed", () -> p.names().contains("Save claim button"));
            Assert.assertEquals(p.notSaved(), "0", "they are in the file");
            Assert.assertEquals(p.inPanel("return document.getElementById('page-name').value"), "Pick");
            Assert.assertFalse(Files.readString(file).contains("Total message:"), "plain text isn't scanned");

            p.pick();
            p.click(By.cssSelector(".summary span"));
            p.until("the pick is listed too", () -> p.names().contains("Total message"));
            Assert.assertEquals(p.notSaved(), "1");
            p.rename("Save claim button", "Send claim button");
            p.save("1 added, 1 changed");
            String yaml = Files.readString(file);
            Assert.assertTrue(yaml.contains("Total message:") && yaml.contains("Send claim button:"), yaml);
            Assert.assertFalse(yaml.contains("Save claim button:"), yaml);

            // the sign-in form and the page behind it have one address: each has its own list
            p.shortcut("p");
            p.until("not picking", () -> !p.picking());
            synchronized (p.panel) {
                d.get(ConfigManager.baseUrl() + "/signin.html");
            }
            p.until("the sign-in form", () -> p.names().contains("Sign in button"));
            Assert.assertEquals(p.inPanel("return document.getElementById('page-name').value"), "Login");
            p.click(By.cssSelector("#login button"));
            p.until("the page behind it", () -> p.names().contains("Sign out button"));
            Assert.assertFalse(p.names().contains("Sign in button"), p.names());
            Assert.assertEquals(p.notSaved(), "0");
            synchronized (p.panel) {
                Assert.assertEquals(d.getWindowHandles().size(), 2);
                p.panel.saveRest();
                w.finish();
            }
            Assert.assertTrue(Files.readString(out.resolve("login.yaml")).contains("Password:"));
            String report = Files.readString(Path.of(System.getProperty("summary.dir")).resolve("crawl-report.md"));
            Assert.assertTrue(report.contains("Panel") && !report.contains("panel.html"), report);
        } finally {
            DriverManager.quit();
        }
    }

    private static void step(Watcher w) {
        try {
            w.step();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
