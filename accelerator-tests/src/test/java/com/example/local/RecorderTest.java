package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.discovery.record.Recorder;
import com.accelerator.element.Waits;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.nio.file.Files;
import java.nio.file.Path;

/** The recorder, driven by Selenium instead of a person: real DOM events, real feature and page files. */
public class RecorderTest extends BaseTest {

    @Test
    public void recordsAFeatureAndNewElements() throws Exception {
        Path pages = Files.createTempDirectory("rec-pages");
        Path features = Files.createTempDirectory("rec-features");
        for (String f : new String[]{"local-login.yaml", "local-widgets.yaml"}) {
            Files.copy(Path.of("src/test/resources/pages", f), pages.resolve(f));
        }
        driver().get(ConfigManager.baseUrl() + "/login.html");
        Waits.pageReady();
        Recorder recorder = Recorder.start(driver());
        Assert.assertTrue(recorder.live(), "events come over the BiDi channel, not by polling");

        driver().findElement(By.id("username")).sendKeys(LocalSite.USER);
        driver().findElement(By.id("password")).sendKeys(LocalSite.PASSWORD);
        driver().findElement(By.id("sign-in")).click();
        Waits.until(d -> d.getCurrentUrl().contains("/home.html"));
        recorder.poll();

        driver().get(ConfigManager.baseUrl() + "/widgets.html");
        Waits.pageReady();
        driver().findElement(By.id("city")).sendKeys("Pune");
        driver().findElement(By.id("open-dialog")).click();   // also moves focus: the City change is recorded
        driver().findElement(By.id("dialog-delete")).click();

        Path testdata = Files.createTempDirectory("rec-data");
        Recorder.Result r = recorder.finish("Delete a request", pages, features, testdata);
        String feature = r.text();

        Assert.assertTrue(feature.contains("Given I am on the \"Local Login\" page"), feature);
        Assert.assertTrue(feature.contains("When I enter \"ada\" into \"Username\""), "existing names are reused: " + feature);
        Assert.assertTrue(feature.contains("I enter the secret \"${secret:recorded.password}\" into \"Password\""), feature);
        Assert.assertFalse(feature.contains(LocalSite.PASSWORD), "the password is never written");
        Assert.assertTrue(feature.contains("I click \"Sign in button\""), feature);
        Assert.assertTrue(feature.contains("Then I should be on the \"Local Widgets\" page"), feature);
        Assert.assertTrue(feature.contains("I enter \"Pune\" into \"City\""), feature);
        Assert.assertTrue(feature.contains("I click \"Delete request button\""), feature);
        Assert.assertTrue(feature.contains("I click \"Delete button\""), "the dialog button is new: " + feature);

        Assert.assertEquals(r.newElements(), java.util.List.of("Local Widgets > Delete button"));
        String widgets = Files.readString(pages.resolve("local-widgets.yaml"));
        Assert.assertTrue(widgets.contains("# Added by the recorder"), widgets);
        Assert.assertTrue(widgets.contains("Delete button"), widgets);
        Assert.assertTrue(Files.exists(features.resolve("delete-a-request.feature")));

        Assert.assertEquals(r.data(), testdata.resolve("delete-a-request.csv"));
        java.util.List<String> csv = Files.readAllLines(r.data()).stream().filter(l -> !l.startsWith("#")).toList();
        Assert.assertEquals(csv, java.util.List.of("key,Username,City", "recorded,ada,Pune"), "no password: " + csv);
        Assert.assertTrue(feature.contains("testdata/delete-a-request.csv (row \"recorded\")"), feature);
    }
}
