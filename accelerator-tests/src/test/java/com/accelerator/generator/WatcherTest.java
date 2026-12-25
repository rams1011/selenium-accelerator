package com.accelerator.generator;

import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.UnhandledAlertException;
import org.openqa.selenium.WebDriverException;
import org.testng.Assert;
import org.testng.annotations.Test;

import java.net.ConnectException;

public class WatcherTest {

    @Test
    public void aDialogOrALoadingPageIsNotAClosedBrowser() {
        // Chrome adds "(Session info: ...)" to nearly every message: it must not read as "the browser was closed"
        Assert.assertFalse(WatchPage.browserGone(new UnhandledAlertException(
                "unexpected alert open: {Alert text : Delete this record?}\n  (Session info: chrome=158.0.8127.107)",
                "Delete this record?")));
        Assert.assertFalse(WatchPage.browserGone(new WebDriverException(
                "javascript error: document unloaded while waiting for result\n  (Session info: chrome=158.0.8127.107)")));
    }

    @Test
    public void aClosedBrowserIsRecognised() {
        Assert.assertTrue(WatchPage.browserGone(new NoSuchSessionException("invalid session id: session deleted")));
        Assert.assertTrue(WatchPage.browserGone(new WebDriverException("chrome not reachable\n  (Session info: chrome=158)")));
        Assert.assertTrue(WatchPage.browserGone(new WebDriverException("disconnected: not connected to DevTools")));
        Assert.assertTrue(WatchPage.browserGone(new WebDriverException("Could not start a new session",
                new ConnectException("Connection refused"))));
    }

    @Test
    public void aPickMessageIsRead() {
        WatchPage.Pick p = WatchPage.Pick.parse("{\"url\":\"http://127.0.0.1:8080/claims#top\",\"items\":["
                + "{\"n\":\"1\",\"all\":false,\"label\":\"Save claim button\"},{\"n\":\"2\",\"all\":true,\"label\":\"Filters\"},"
                + "{\"all\":false,\"label\":\"no number\"}]}");
        Assert.assertNotNull(p);
        Assert.assertEquals(p.items(), java.util.List.of(new Capture.PickItem("1", false, "Save claim button"),
                new Capture.PickItem("2", true, "Filters")), "an item without its number is left out");
        Assert.assertNull(WatchPage.Pick.parse("{\"url\":\"x\",\"items\":[]}"), "nothing picked");
        Assert.assertNull(WatchPage.Pick.parse("not json"));
    }

    @Test
    public void pickIsAWatchThatAddsNothingByItself() {
        Options o = Options.parse(new String[]{"--pick"});
        Assert.assertTrue(o.watch && o.noAutoCapture);
        Assert.assertEquals(o.watchFirstScan, "none");
        Assert.assertEquals(o.url, "/", "the application's own address");
        Assert.assertEquals(Options.parse(new String[]{"--pick", "/employees"}).url, "/employees");
        Assert.assertEquals(Options.parse(new String[]{"--pick", "-Denv=qa", "--out", "x", "employees"}).url, "/employees");
        Assert.assertEquals(Options.parse(new String[]{"--pick", "https://qa.acme.example/a"}).url, "https://qa.acme.example/a");
        Assert.assertEquals(Options.parse(new String[]{"--pick", "--url", "/b"}).url, "/b");
        for (String[] wrong : new String[][]{{"--pick", "/a", "/b"}, {"--pick", "--crawl"}, {"--watch", "/a"}, {"--pick", "--nope"}}) {
            Assert.assertThrows(IllegalArgumentException.class, () -> Options.parse(wrong));
        }
    }

    @Test
    public void watchFirstScanIsAllOrNone() {
        Assert.assertEquals(Options.parse(new String[]{"--url", "/", "--watch"}).watchFirstScan, "all");
        Assert.assertEquals(Options.parse(new String[]{"--url", "/", "--watch", "--watch-first-scan", "NONE"}).watchFirstScan, "none");
        Assert.assertThrows(IllegalArgumentException.class,
                () -> Options.parse(new String[]{"--url", "/", "--watch", "--watch-first-scan", "some"}));
    }
}
