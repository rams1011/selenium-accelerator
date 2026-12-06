package com.accelerator.listeners;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.ITestListener;
import org.testng.ITestResult;

/** Logs the test lifecycle to console and target/logs/execution.log. */
public class TestListener implements ITestListener {

    private static final Logger LOG = LoggerFactory.getLogger(TestListener.class);

    @Override
    public void onTestStart(ITestResult result) {
        LOG.info("==== START  {} ====", name(result));
    }

    @Override
    public void onTestSuccess(ITestResult result) {
        LOG.info("==== PASS   {} ====", name(result));
    }

    @Override
    public void onTestFailure(ITestResult result) {
        // Evidence (screenshot, DOM, console) is attached by AllureFailureEvidence.
        LOG.error("==== FAIL   {} : {}", name(result),
                result.getThrowable() == null ? "" : result.getThrowable().getMessage());
    }

    @Override
    public void onTestSkipped(ITestResult result) {
        LOG.warn("==== SKIP   {} ====", name(result));
    }

    private static String name(ITestResult r) {
        return r.getTestClass().getRealClass().getSimpleName() + "." + r.getMethod().getMethodName();
    }
}
