package com.accelerator.listeners;

import com.accelerator.reporting.ReportManager;
import io.qameta.allure.listener.TestLifecycleListener;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.TestResult;

/**
 * Hooks into Allure just before a test result is closed, so the screenshot, DOM and
 * console log land on the failed test itself. Registered via META-INF/services.
 */
public class AllureFailureEvidence implements TestLifecycleListener {

    @Override
    public void beforeTestStop(TestResult result) {
        if (result.getStatus() == Status.FAILED || result.getStatus() == Status.BROKEN) {
            ReportManager.attachScreenshot("Failure screenshot");
            ReportManager.attachPageSource();
            ReportManager.attachBrowserLogs();
        }
    }
}
