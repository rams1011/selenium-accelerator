package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WindowType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The browser(s) of the current test, one set per thread so tests can run in parallel.
 *
 * <p>A test starts with one browser, "main". A test that needs two users at once (a requester and an approver)
 * starts another with {@link #switchTo(String)}: each browser has its own cookies, so each can be signed in as a
 * different user. {@link #getDriver()} and every page object and step use the current browser.
 */
public final class DriverManager {

    public static final String MAIN = "main";
    private static final Logger LOG = LoggerFactory.getLogger(DriverManager.class);

    private static final ThreadLocal<Map<String, WebDriver>> DRIVERS = ThreadLocal.withInitial(LinkedHashMap::new);
    private static final ThreadLocal<String> CURRENT = ThreadLocal.withInitial(() -> MAIN);
    private static final ThreadLocal<String> SESSION_NAME = new ThreadLocal<>();

    private DriverManager() {
    }

    public static void start() {
        start(null);
    }

    /** @param sessionName test or scenario name; shown in the Grid UI when running remotely */
    public static void start(String sessionName) {
        SESSION_NAME.set(sessionName);
        Map<String, WebDriver> drivers = DRIVERS.get();
        if (!drivers.containsKey(MAIN)) {
            drivers.put(MAIN, DriverFactory.create(sessionName));
        }
        CURRENT.set(MAIN);
    }

    public static WebDriver getDriver() {
        WebDriver driver = DRIVERS.get().get(CURRENT.get());
        if (driver == null) {
            throw new IllegalStateException("WebDriver not started for this thread. Call DriverManager.start() first.");
        }
        return driver;
    }

    public static boolean hasDriver() {
        return DRIVERS.get().containsKey(CURRENT.get());
    }

    // ------------------------------------------------------------------ several browsers

    /**
     * Makes the named browser current, starting it (on base.url) the first time. {@code "main"} is the first one.
     * The browsers stay open until the test ends.
     */
    public static WebDriver switchTo(String name) {
        Map<String, WebDriver> drivers = DRIVERS.get();
        if (!drivers.containsKey(name)) {
            String session = SESSION_NAME.get() == null ? name : SESSION_NAME.get() + " / " + name;
            LOG.info("Starting browser '{}'", name);
            WebDriver driver = DriverFactory.create(session);
            drivers.put(name, driver);
            String base = ConfigManager.baseUrl();
            if (base != null && !base.isEmpty()) {
                driver.get(base);
            }
        }
        CURRENT.set(name);
        return drivers.get(name);
    }

    /** Runs {@code action} in the named browser, then switches back to the browser that was current. */
    public static void inBrowser(String name, Runnable action) {
        String previous = CURRENT.get();
        switchTo(name);
        try {
            action.run();
        } finally {
            CURRENT.set(previous);
        }
    }

    /** The name of the current browser ("main" unless {@link #switchTo(String)} was used). */
    public static String current() {
        return CURRENT.get();
    }

    // ------------------------------------------------------------------ tabs

    /** Opens a new tab in the current browser and loads {@code url} (relative urls are added to base.url). */
    public static void openTab(String url) {
        WebDriver driver = getDriver();
        driver.switchTo().newWindow(WindowType.TAB);
        driver.get(url.matches("^[a-z]+:.*") ? url : ConfigManager.baseUrl() + url);
        PageReadiness.pageReady(driver);
    }

    /** Waits for a second tab or window and switches to the most recently opened one. */
    public static void switchToNewWindow() {
        WebDriver driver = getDriver();
        String current = driver.getWindowHandle();
        PageReadiness.fluent(driver, ConfigManager.explicitTimeout()).until(d -> d.getWindowHandles().size() > 1);
        driver.getWindowHandles().stream()
                .filter(h -> !h.equals(current))
                .reduce((first, second) -> second)
                .ifPresent(h -> driver.switchTo().window(h));
    }

    /** Switches to the first tab or window whose title or url contains {@code text}; waits for it to appear. */
    public static void switchToTab(String text) {
        WebDriver driver = getDriver();
        String found = PageReadiness.fluent(driver, ConfigManager.explicitTimeout()).until(d -> {
            String start = d.getWindowHandle();
            for (String handle : d.getWindowHandles()) {
                d.switchTo().window(handle);
                if (d.getTitle().contains(text) || d.getCurrentUrl().contains(text)) {
                    return handle;
                }
            }
            d.switchTo().window(start);
            return null;
        });
        driver.switchTo().window(found);
    }

    // ------------------------------------------------------------------ end

    /** Closes every browser of this thread, with its network stubs and downloads folder. */
    public static void quit() {
        Map<String, WebDriver> drivers = DRIVERS.get();
        List<RuntimeException> errors = new ArrayList<>();
        for (WebDriver driver : drivers.values()) {
            try {
                Network.release(driver);
                Replay.release(driver);
                Bidi.release(driver);
                driver.quit();
            } catch (RuntimeException e) {
                errors.add(e);
            } finally {
                Downloads.release(driver);
            }
        }
        DRIVERS.remove();
        CURRENT.remove();
        SESSION_NAME.remove();
        if (!errors.isEmpty()) {
            LOG.warn("Closing the browser failed: {}", errors.get(0).getMessage());
        }
    }
}
