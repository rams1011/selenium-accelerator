package com.example.local;

import com.accelerator.base.BaseTest;
import com.accelerator.config.ConfigManager;
import com.accelerator.data.Cleanup;
import com.accelerator.driver.DriverManager;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.testng.ITestResult;
import org.testng.annotations.AfterClass;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;

import java.lang.reflect.Method;

/**
 * One browser for all the tests of a class: starting and closing Chrome takes longer than most of them. Between tests
 * the site's cookies and storage are cleared; after a failure the next test gets a new browser. For classes that use
 * one tab of one browser with the run's own settings, marked {@code @Test(singleThreaded = true)}: the browser
 * belongs to its thread.
 */
public abstract class SharedBrowserTest extends BaseTest {

    @Override
    @BeforeMethod(alwaysRun = true)
    public void setUpBrowser(Method method) {
        super.setUpBrowser(method);   // starts a browser only when there is none
    }

    @AfterMethod(alwaysRun = true)
    public void cleanBrowser(ITestResult result) {
        try {
            Cleanup.runAll();
        } finally {
            if (!result.isSuccess() || !cleaned()) {
                DriverManager.quit();
            }
        }
    }

    /** Replaced by {@link #cleanBrowser}: the browser stays open. */
    @Override
    public void tearDownBrowser() {
        // not after each test
    }

    @AfterClass(alwaysRun = true)
    public void closeBrowser() {
        DriverManager.quit();
    }

    private static boolean cleaned() {
        if (!DriverManager.hasDriver()) {
            return false;
        }
        try {
            WebDriver d = DriverManager.getDriver();
            d.get(ConfigManager.baseUrl());
            ((JavascriptExecutor) d).executeScript("localStorage.clear(); sessionStorage.clear();");
            d.manage().deleteAllCookies();
            return d.getWindowHandles().size() == 1;
        } catch (WebDriverException e) {
            return false;   // a dialog left open, or the browser is gone
        }
    }
}
