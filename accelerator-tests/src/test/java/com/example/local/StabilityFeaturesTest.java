package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.driver.BrowserErrors;
import com.accelerator.driver.Replay;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.accelerator.element.Waits;
import com.accelerator.healing.HealingReport;
import com.accelerator.repository.ObjectRepository;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.NoSuchElementException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Phase 1: app-aware waits, browser errors, fingerprint self-healing and the replay. */
@Feature("Framework: stability")
public class StabilityFeaturesTest extends BaseTest {

    private void go(String path) {
        driver().get(ConfigManager.baseUrl() + path);
        Waits.pageReady();
    }

    private static PageElement el(String page, String name) {
        return ObjectRepository.element(page, name, Map.of());
    }

    @Test
    @Description("pageReady waits for data requests that start after the page has loaded")
    public void pageReadyWaitsForRequestsInFlight() {
        go("/slow.html");
        // Read without any element wait: the 1.5 s request must already have finished.
        Assert.assertEquals(driver().findElement(By.id("status")).getText(), "Loaded 3 items");
    }

    @Test
    @Description("Actions don't wait for requests; an assertion that retries, or Waits.response, waits for the data")
    public void dataThatArrivesLaterIsWaitedForByAnAssertionOrTheRequest() {
        go("/slow.html");
        PageElement reload = SmartElement.of("Reload button", By.id("reload"));
        PageElement result = SmartElement.of("Result", By.id("result"));
        reload.click();
        Assert.assertEquals(result.text(), "Loading...", "the click doesn't wait for the request it starts");
        result.shouldHaveText("Loaded 3 items");

        long start = System.currentTimeMillis();
        Waits.response("/api/slow", reload::click);
        Assert.assertTrue(System.currentTimeMillis() - start >= 1000, "waited for the request the click started");
        result.shouldHaveText("Loaded 3 items");
    }

    @Test
    @Description("JavaScript errors and failed requests are collected, also after navigating within the site")
    public void browserErrorsAreCollected() {
        go("/errors.html");
        Waits.until(d -> d.findElement(By.id("done")).getText().equals("done"));
        go("/home.html");   // errors survive navigation on the same site

        List<BrowserErrors.Error> errors = BrowserErrors.collect();
        Set<String> kinds = errors.stream().map(BrowserErrors.Error::type).collect(Collectors.toSet());
        Assert.assertTrue(kinds.containsAll(Set.of("exception", "rejection", "http", "console")), "kinds: " + errors);
        Assert.assertTrue(errors.stream().anyMatch(e -> e.message().contains("/api/broken -> 500")), errors.toString());
        Assert.assertEquals(BrowserErrors.failing(errors).stream().map(BrowserErrors.Error::type)
                .collect(Collectors.toSet()), Set.of("exception", "rejection", "http"), "console errors don't fail by default");
    }

    @Test
    @Description("A redesigned button is found by its fingerprint; a missing one is not replaced by a look-alike")
    public void fingerprintHealing() {
        // v1: every locator works; fingerprints are recorded.
        go("/heal.html?v=1");
        el("Local Heal", "Save button").click();
        el("Local Heal", "Cancel button").click();
        Assert.assertEquals(el("Local Heal", "Result").text(), "clicked Cancel");

        // v2: new ids, classes and order. Cancel heals through its fallback, Save through its fingerprint.
        go("/heal.html?v=2");
        el("Local Heal", "Save button").click();
        Assert.assertEquals(el("Local Heal", "Result").text(), "clicked Save changes");
        el("Local Heal", "Cancel button").click();
        Assert.assertEquals(el("Local Heal", "Result").text(), "clicked Cancel");

        Map<String, HealingReport.Event> healed = HealingReport.events().stream()
                .filter(e -> "local-heal".equals(e.page()))
                .collect(Collectors.toMap(HealingReport.Event::element, e -> e));
        Assert.assertEquals(healed.get("Save button").method(), "fingerprint");
        Assert.assertEquals(healed.get("Save button").working(), "id=submit-profile");
        Assert.assertEquals(healed.get("Save button").failed(), List.of("id=save-btn"));
        Assert.assertEquals(healed.get("Cancel button").method(), "fallback");
        Assert.assertEquals(healed.get("Cancel button").working(), "text=Cancel");

        // v3: Save is gone. "Save draft" looks similar, but must not be clicked instead.
        go("/heal.html?v=3");
        Assert.expectThrows(NoSuchElementException.class, () -> el("Local Heal", "Save button").click());
        Assert.assertEquals(el("Local Heal", "Result").text(), "nothing yet");
    }

    @Test
    @Description("A fingerprint holds the text a person sees: no inline script or style, also in a closed menu")
    public void fingerprintsLeaveOutScriptText() {
        go("/scripted.html");
        for (String css : List.of("#creator a", "#open a")) {
            Map<String, Object> fp = com.accelerator.healing.Healer.capture(driver(), driver().findElement(By.cssSelector(css)));
            Assert.assertNotNull(fp, css);
            String text = String.valueOf(fp.get("text"));
            String near = String.valueOf(fp.get("near"));
            Assert.assertTrue(near.contains(text) && !text.isEmpty(), css + ": " + fp);
            for (String code : List.of("CDATA", "Creator", "initialize", "polls-script", "color: teal")) {
                Assert.assertFalse(near.contains(code) || text.contains(code), css + " has script text: " + fp);
            }
        }
    }

    @Test
    @Description("The replay holds frames, every action, the requests and the errors")
    public void replayRecordsTheTest() {
        go("/slow.html");
        SmartElement.of("Reload button", By.id("reload")).click();
        SmartElement.of("Result", By.id("result")).text();

        String html = Replay.html("replay test", "an example failure");
        Assert.assertNotNull(html);
        Assert.assertTrue(html.contains("Click 'Reload button'"), "actions are listed");
        Assert.assertTrue(html.contains("data:image/"), "frames are included");
        Assert.assertTrue(html.contains("/api/slow"), "requests are listed");
        Assert.assertTrue(html.contains("an example failure"));
        try {   // kept for a look in a browser
            java.nio.file.Files.writeString(java.nio.file.Path.of("target", "replay-sample.html"), html);
        } catch (java.io.IOException ignored) {
            // not important
        }
    }
}
