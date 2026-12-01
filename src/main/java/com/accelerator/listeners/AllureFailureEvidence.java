package com.accelerator.listeners;

import com.accelerator.driver.Replay;
import com.accelerator.reporting.ReportManager;
import io.qameta.allure.Allure;
import io.qameta.allure.listener.TestLifecycleListener;
import io.qameta.allure.model.Status;
import io.qameta.allure.model.TestResult;

/**
 * Hooks into Allure just before a test result is closed, so the screenshot, DOM, console log and replay land on
 * the failed test itself (the replay on every test with {@code replay=always}). Registered via META-INF/services.
 */
public class AllureFailureEvidence implements TestLifecycleListener {

    @Override
    public void beforeTestStop(TestResult result) {
        boolean failed = result.getStatus() == Status.FAILED || result.getStatus() == Status.BROKEN;
        if (failed) {
            ReportManager.attachScreenshot("Failure screenshot");
            ReportManager.attachPageSource();
            ReportManager.attachBrowserLogs();
        }
        if ((failed && !"off".equals(Replay.mode())) || "always".equals(Replay.mode())) {
            String html = Replay.html(result.getName(),
                    result.getStatusDetails() == null ? null : result.getStatusDetails().getMessage());
            if (html != null) {
                Allure.addAttachment("Replay", "text/html", html, ".html");
            }
        }
    }
}
