package com.accelerator.base;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.listeners.TestListener;
import org.openqa.selenium.WebDriver;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Listeners;

/**
 * Extend this in every test class: a fresh browser per test method, opened on base.url,
 * closed afterwards. Thread-safe for parallel="methods".
 */
@Listeners(TestListener.class)
public abstract class BaseTest {

    @BeforeMethod(alwaysRun = true)
    public void setUpBrowser(java.lang.reflect.Method method) {
        DriverManager.start(getClass().getSimpleName() + "." + method.getName());
        DriverManager.getDriver().get(ConfigManager.baseUrl());
    }

    @AfterMethod(alwaysRun = true)
    public void tearDownBrowser() {
        try {
            // Undo the data this test created (Cleanup.register), newest first, while the browser is still open.
            com.accelerator.data.Cleanup.runAll();
        } finally {
            DriverManager.quit();
        }
    }

    protected WebDriver driver() {
        return DriverManager.getDriver();
    }
}
