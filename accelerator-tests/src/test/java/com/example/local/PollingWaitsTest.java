package com.example.local;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.PageElement;
import com.accelerator.element.SmartElement;
import com.accelerator.element.Waits;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

/**
 * Pages that are never idle (polling.html). Actions don't wait for the page's requests, so a click is quick even on
 * a busy page; pageReady (after opening a page) does wait, and can be told what to leave out. Each check starts its
 * own browser, since wait.ignore.urls goes into the page script when the browser starts.
 * In a test of its own in the suite: these change wait.* settings that every browser test reads.
 */
@Feature("Framework: stability")
@Test(singleThreaded = true)
public class PollingWaitsTest {

    /** Long enough that a page still counted as busy can't be mistaken for one that isn't. */
    private static final int BUSY_TIMEOUT_S = 3;
    private static final int IDLE_TIMEOUT_S = 30;

    @AfterMethod(alwaysRun = true)
    public void restore() {
        DriverManager.quit();
        System.clearProperty("wait.ignore.urls");
        System.clearProperty("wait.angular");
        System.clearProperty("timeout.explicit");
    }

    @Test
    public void anActionDoesNotWaitForTheRequestsOfABusyPage() {
        open("fetch", IDLE_TIMEOUT_S, false);
        long start = System.currentTimeMillis();
        SmartElement.of("Ping button", By.id("ping")).click();
        Assert.assertTrue(System.currentTimeMillis() - start < 3000, "the click doesn't wait for the open request");
        Assert.assertEquals(DriverManager.getDriver().findElement(By.id("status")).getText(), "Pinged");
    }

    @Test
    public void aLongPollIsLeftOutWithWaitIgnoreUrls() {
        Assert.assertTrue(readyMs("fetch", BUSY_TIMEOUT_S) >= BUSY_TIMEOUT_S * 1000 - 200,
                "the open request keeps the page busy until the timeout");
        System.setProperty("wait.ignore.urls", "/api/poll");
        Assert.assertTrue(readyMs("fetch", IDLE_TIMEOUT_S) < 10_000, "the poll is left out");
    }

    @Test
    public void jQueryPollingIsLeftOutWithWaitIgnoreUrls() {
        Assert.assertTrue(readyMs("jquery", BUSY_TIMEOUT_S) >= BUSY_TIMEOUT_S * 1000 - 200,
                "the open request keeps the page busy until the timeout");
        // jQuery.active stays 1, but the tracker was in the page first and leaves the poll's url out
        System.setProperty("wait.ignore.urls", "/api/poll");
        Assert.assertTrue(readyMs("jquery", IDLE_TIMEOUT_S) < 10_000, "jQuery's own count, which has no urls, is not used");
    }

    @Test
    public void angularThatIsNeverStableIsLeftOutWithWaitAngularFalse() {
        Assert.assertTrue(readyMs("angular", BUSY_TIMEOUT_S) >= BUSY_TIMEOUT_S * 1000 - 200,
                "Angular not stable keeps the page busy until the timeout");
        System.setProperty("wait.angular", "false");
        Assert.assertTrue(readyMs("angular", IDLE_TIMEOUT_S) < 10_000, "Angular's stability is not checked");
    }

    /** Opens polling.html?mode=... in a new browser and returns how long pageReady took, in ms. */
    private static long readyMs(String mode, int timeoutSeconds) {
        return open(mode, timeoutSeconds, true);
    }

    private static long open(String mode, int timeoutSeconds, boolean waitReady) {
        DriverManager.quit();
        System.setProperty("timeout.explicit", String.valueOf(timeoutSeconds));
        DriverManager.start();
        DriverManager.getDriver().get(ConfigManager.baseUrl() + "/polling.html?mode=" + mode);
        long start = System.currentTimeMillis();
        if (waitReady) {
            Waits.pageReady();
        }
        return System.currentTimeMillis() - start;
    }
}
