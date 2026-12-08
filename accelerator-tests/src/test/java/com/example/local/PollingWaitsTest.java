package com.example.local;

import com.accelerator.config.ConfigManager;
import com.accelerator.core.SmartElement;
import com.accelerator.driver.DriverManager;
import io.qameta.allure.Feature;
import org.openqa.selenium.By;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

/**
 * Pages that are never idle (polling.html): the wait before each action can be told what to leave out. Each check
 * starts its own browser, since wait.ignore.urls goes into the page script when the browser starts.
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
        System.clearProperty("wait.app.idle.timeout");
    }

    @Test
    public void aLongPollIsLeftOutWithWaitIgnoreUrls() {
        Assert.assertTrue(clickMs("fetch", BUSY_TIMEOUT_S) >= BUSY_TIMEOUT_S * 1000 - 200,
                "the open request keeps the page busy until the timeout");
        System.setProperty("wait.ignore.urls", "/api/poll");
        Assert.assertTrue(clickMs("fetch", IDLE_TIMEOUT_S) < 10_000, "the poll is left out");
    }

    @Test
    public void jQueryPollingIsLeftOutWithWaitIgnoreUrls() {
        Assert.assertTrue(clickMs("jquery", BUSY_TIMEOUT_S) >= BUSY_TIMEOUT_S * 1000 - 200,
                "the open request keeps the page busy until the timeout");
        // jQuery.active stays 1, but the tracker was in the page first and leaves the poll's url out
        System.setProperty("wait.ignore.urls", "/api/poll");
        Assert.assertTrue(clickMs("jquery", IDLE_TIMEOUT_S) < 10_000, "jQuery's own count, which has no urls, is not used");
    }

    @Test
    public void angularThatIsNeverStableIsLeftOutWithWaitAngularFalse() {
        Assert.assertTrue(clickMs("angular", BUSY_TIMEOUT_S) >= BUSY_TIMEOUT_S * 1000 - 200,
                "Angular not stable keeps the page busy until the timeout");
        System.setProperty("wait.angular", "false");
        Assert.assertTrue(clickMs("angular", IDLE_TIMEOUT_S) < 10_000, "Angular's stability is not checked");
    }

    /** Opens polling.html?mode=... in a new browser and returns how long a click on Ping took, in ms. */
    private static long clickMs(String mode, int idleTimeoutSeconds) {
        DriverManager.quit();
        System.setProperty("wait.app.idle.timeout", String.valueOf(idleTimeoutSeconds));
        DriverManager.start();
        DriverManager.getDriver().get(ConfigManager.baseUrl() + "/polling.html?mode=" + mode);
        long start = System.currentTimeMillis();
        SmartElement.of("Ping button", By.id("ping")).click();
        long took = System.currentTimeMillis() - start;
        Assert.assertEquals(DriverManager.getDriver().findElement(By.id("status")).getText(), "Pinged");
        return took;
    }
}
