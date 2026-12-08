package com.accelerator.driver;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.openqa.selenium.SessionNotCreatedException;
import org.openqa.selenium.WebDriver;
import org.slf4j.LoggerFactory;
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * A local browser that doesn't start is started again (browser.start.retries, default 1), and each try is logged at
 * DEBUG. No browser: the start is a stand-in that fails as Chrome does on a busy machine.
 */
public class BrowserStartRetryTest {

    private final Logger log = (Logger) LoggerFactory.getLogger(DriverFactory.class);
    private Level level;
    private ListAppender<ILoggingEvent> lines;

    @BeforeMethod
    public void listen() {
        level = log.getLevel();
        lines = new ListAppender<>();
        lines.start();
        log.addAppender(lines);
        log.setLevel(Level.DEBUG);
    }

    @AfterMethod(alwaysRun = true)
    public void restore() {
        log.detachAppender(lines);
        log.setLevel(level);
        System.clearProperty("browser.start.retries");
    }

    /** Fails {@code failures} times, then starts (returns null: no real browser is needed). */
    private static Supplier<WebDriver> failing(int failures, AtomicInteger tries) {
        return () -> {
            if (tries.incrementAndGet() <= failures) {
                throw new SessionNotCreatedException("session not created: DevToolsActivePort file doesn't exist\nHost info: x");
            }
            return null;
        };
    }

    private List<String> debug() {
        return lines.list.stream().filter(e -> e.getLevel() == Level.DEBUG).map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    public void aBrowserThatFailsOnceStartsOnTheSecondTry() {
        AtomicInteger tries = new AtomicInteger();
        DriverFactory.startLocal(failing(1, tries));
        Assert.assertEquals(tries.get(), 2);
        Assert.assertEquals(debug().size(), 1, debug().toString());
        Assert.assertTrue(debug().get(0).startsWith("Browser start failed (attempt 1 of 2), trying again: ")
                && debug().get(0).endsWith("DevToolsActivePort file doesn't exist"), "the first line of the error: " + debug());
    }

    @Test
    public void aBrowserThatKeepsFailingFailsTheTestAfterTheRetries() {
        AtomicInteger tries = new AtomicInteger();
        Assert.expectThrows(SessionNotCreatedException.class, () -> DriverFactory.startLocal(failing(5, tries)));
        Assert.assertEquals(tries.get(), 2);
        Assert.assertTrue(debug().get(1).startsWith("Browser start failed (attempt 2 of 2), giving up"), debug().toString());

        System.setProperty("browser.start.retries", "0");
        tries.set(0);
        Assert.expectThrows(SessionNotCreatedException.class, () -> DriverFactory.startLocal(failing(5, tries)));
        Assert.assertEquals(tries.get(), 1, "0 turns it off");
    }
}
