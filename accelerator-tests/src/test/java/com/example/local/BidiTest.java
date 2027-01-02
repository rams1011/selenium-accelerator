package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.driver.Bidi;
import com.accelerator.driver.BrowserErrors;
import com.accelerator.element.Waits;
import io.qameta.allure.Description;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.testng.Assert;
import org.testng.SkipException;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** Phase 3: WebDriver BiDi events, preload scripts and channels (Chrome and Edge here; Firefox the same way). */
@Feature("Framework: WebDriver BiDi")
public class BidiTest extends BaseTest {

    private void go(String path) {
        driver().get(ConfigManager.baseUrl() + path);
        Waits.pageReady();
    }

    @BeforeMethod(alwaysRun = true)
    public void needsBidi() {
        if (!Bidi.active(driver())) {
            throw new SkipException("this browser has no BiDi connection (browser.bidi=false or Safari)");
        }
    }

    @Test
    @Description("The browser reports errors itself: once each, page loads included, and they survive leaving the site")
    public void errorsComeFromTheBrowser() {
        go("/errors.html");
        Waits.until(d -> d.findElement(By.id("done")).getText().equals("done"));
        driver().get(ConfigManager.baseUrl() + "/api/broken");   // a page load, not fetch/XHR: only BiDi sees it
        Waits.until(d -> BrowserErrors.collect().size() >= 5);   // events arrive a moment after what caused them

        List<BrowserErrors.Error> errors = BrowserErrors.collect();
        Assert.assertEquals(errors.stream().map(BrowserErrors.Error::type).sorted().toList(),
                List.of("console", "exception", "http", "http", "rejection"), "once each: " + errors);
        Assert.assertEquals(errors.stream().filter(e -> e.message().contains("GET " + ConfigManager.baseUrl() + "/api/broken -> 500"))
                .count(), 2, "the fetch and the page load: " + errors);
        Assert.assertTrue(errors.stream().anyMatch(e -> e.type().equals("exception")
                && e.message().contains("Uncaught error from the page") && e.source().contains("errors.html:11")), errors.toString());

        // another origin: the page's own record (sessionStorage) is gone, what the browser reported is not
        driver().get("data:text/html,<p>another origin</p>");
        Set<String> kinds = BrowserErrors.collect().stream().map(BrowserErrors.Error::type).collect(Collectors.toSet());
        Assert.assertEquals(kinds, Set.of("console", "exception", "http"));
    }

    @Test
    @Description("The tracker is a preload script: in the page before its own scripts")
    public void theTrackerIsInEveryPageFirst() {
        go("/slow.html");   // its script fetches /api/slow as it loads: only a tracker that was there first sees it
        Object seen = ((JavascriptExecutor) driver()).executeScript(
                "return window.__acc.requests.some(r => r.url.indexOf('/api/slow') >= 0)");
        Assert.assertEquals(seen, Boolean.TRUE);
        Assert.assertFalse(String.valueOf(((JavascriptExecutor) driver()).executeScript("return String(console.error)"))
                .contains("apply"), "console.error is left alone with BiDi");
    }

    @Test
    @Description("waitFor api watches the browser's network: any request, a page load included")
    public void requestsAreSeenOnTheNetwork() {
        go("/home.html");
        long mark = Bidi.requestMark(driver());
        Assert.assertFalse(Bidi.requestDone(driver(), mark, "/slow.html", "GET"));
        go("/slow.html");
        Waits.until(d -> Bidi.requestDone(d, mark, "/slow.html", "GET"));
        Waits.until(d -> Bidi.requestDone(d, mark, "/api/", null));
        Assert.assertFalse(Bidi.requestDone(driver(), mark, "/slow.html", "POST"));
        Assert.assertFalse(Bidi.requestDone(driver(), Bidi.requestMark(driver()), "/slow.html", null), "only after the mark");
    }

    @Test
    @Description("A preload script talks back over a channel, in this page and the next")
    public void aChannelCarriesMessagesToJava() {
        go("/home.html");
        List<Object> got = new CopyOnWriteArrayList<>();
        Assert.assertTrue(Bidi.preload(driver(), "__accSend('at ' + location.pathname);", got::add));
        go("/widgets.html");
        Waits.until(d -> got.contains("at /home.html") && got.contains("at /widgets.html"));
    }
}
