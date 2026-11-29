package com.accelerator.reporting;

import com.accelerator.driver.DriverManager;
import io.qameta.allure.Allure;
import io.qameta.allure.model.Status;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.logging.LogEntries;
import org.openqa.selenium.logging.LogType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;

/** Attachments and log entries for the Allure report. */
public final class ReportManager {

    private static final Logger LOG = LoggerFactory.getLogger(ReportManager.class);

    private ReportManager() {
    }

    public static void attachScreenshot(String name) {
        if (!DriverManager.hasDriver()) {
            return;
        }
        try {
            byte[] png = ((TakesScreenshot) DriverManager.getDriver()).getScreenshotAs(OutputType.BYTES);
            Allure.addAttachment(name, "image/png", new ByteArrayInputStream(png), ".png");
        } catch (Exception e) {
            LOG.warn("Could not capture screenshot: {}", e.getMessage());
        }
    }

    public static void attachPageSource() {
        if (!DriverManager.hasDriver()) {
            return;
        }
        try {
            String html = DriverManager.getDriver().getPageSource();
            Allure.addAttachment("Page source", "text/html",
                    new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)), ".html");
        } catch (Exception e) {
            LOG.warn("Could not capture page source: {}", e.getMessage());
        }
    }

    /** Browser console logs (Chrome/Edge only; ignored elsewhere). */
    public static void attachBrowserLogs() {
        if (!DriverManager.hasDriver()) {
            return;
        }
        try {
            LogEntries entries = DriverManager.getDriver().manage().logs().get(LogType.BROWSER);
            String text = entries.getAll().stream().map(Object::toString).collect(Collectors.joining("\n"));
            if (!text.isBlank()) {
                Allure.addAttachment("Browser console", "text/plain", text);
            }
        } catch (Exception ignored) {
            // not supported by this browser/driver
        }
    }

    public static void logInfo(String message) {
        LOG.info(message);
        Allure.step(message);
    }

    public static void logWarning(String message) {
        Allure.step(message, Status.BROKEN);
    }
}
