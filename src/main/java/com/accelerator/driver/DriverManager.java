package com.accelerator.driver;

import org.openqa.selenium.WebDriver;

/**
 * Thread-safe holder so tests can run in parallel, each thread with its own browser.
 */
public final class DriverManager {

    private static final ThreadLocal<WebDriver> DRIVER = new ThreadLocal<>();

    private DriverManager() {
    }

    public static void start() {
        start(null);
    }

    /** @param sessionName test or scenario name; shown in the Grid UI when running remotely */
    public static void start(String sessionName) {
        if (DRIVER.get() == null) {
            DRIVER.set(DriverFactory.create(sessionName));
        }
    }

    public static WebDriver getDriver() {
        WebDriver driver = DRIVER.get();
        if (driver == null) {
            throw new IllegalStateException("WebDriver not started for this thread. Call DriverManager.start() first.");
        }
        return driver;
    }

    public static boolean hasDriver() {
        return DRIVER.get() != null;
    }

    public static void quit() {
        WebDriver driver = DRIVER.get();
        if (driver != null) {
            try {
                driver.quit();
            } finally {
                DRIVER.remove();
            }
        }
    }
}
