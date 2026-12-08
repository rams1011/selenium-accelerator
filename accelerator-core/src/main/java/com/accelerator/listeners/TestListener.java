package com.accelerator.listeners;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.IConfigurationListener;
import org.testng.ITestListener;
import org.testng.ITestResult;

/**
 * Logs the test lifecycle to console and target/logs/execution.log. Why a test was skipped, and a setup or teardown
 * method that failed (a browser that didn't start, a sign-in), go to DEBUG: turn on with
 * {@code <logger name="com.accelerator.listeners" level="DEBUG"/>} in logback-test.xml.
 */
public class TestListener implements ITestListener, IConfigurationListener {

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
        if (LOG.isDebugEnabled()) {
            LOG.debug("Skipped {}: {}", name(result), reason(result.getThrowable()));
        }
    }

    @Override
    public void onConfigurationFailure(ITestResult result) {
        if (LOG.isDebugEnabled()) {
            LOG.debug("{} failed (the tests it prepares are skipped): {}", name(result), reason(result.getThrowable()));
        }
    }

    /** The exception's class and first message line, e.g. "SessionNotCreatedException: Could not start a new session". */
    static String reason(Throwable t) {
        if (t == null) {
            return "no reason given (a test it depends on failed, or a setup method of another test)";
        }
        String m = t.getMessage() == null ? "" : t.getMessage().lines().map(String::trim).filter(l -> !l.isEmpty())
                .findFirst().orElse("");
        return t.getClass().getSimpleName() + (m.isEmpty() ? "" : ": " + m);
    }

    private static String name(ITestResult r) {
        return r.getTestClass().getRealClass().getSimpleName() + "." + r.getMethod().getMethodName();
    }
}
