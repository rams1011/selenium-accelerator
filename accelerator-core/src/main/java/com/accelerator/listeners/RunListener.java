package com.accelerator.listeners;

import com.accelerator.reporting.Notifier;
import com.accelerator.reporting.RunSummary;
import com.accelerator.reporting.TestLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.IExecutionListener;
import org.testng.IInvokedMethod;
import org.testng.IInvokedMethodListener;
import org.testng.ITestListener;
import org.testng.ITestResult;
import org.testng.SkipException;

import java.util.Arrays;
import java.util.Optional;

/**
 * Framework bookkeeping for every TestNG and Cucumber run, registered through
 * {@code META-INF/services/org.testng.ITestNGListener} so test projects get it without configuration:
 * <ul>
 *   <li>a per-test log ({@link TestLog}) for the Allure result;</li>
 *   <li>quarantine: a failing {@link Quarantined} test is reported as skipped with its reason;</li>
 *   <li>flaky tests: a test that passes only after a retry is marked flaky in Allure and listed in the summary;</li>
 *   <li>the run summary and chat notification ({@link Notifier}) at the end.</li>
 * </ul>
 */
public class RunListener implements ITestListener, IInvokedMethodListener, IExecutionListener {

    private static final Logger LOG = LoggerFactory.getLogger(RunListener.class);
    /** Set while the running attempt is a retry; read by AllureTestExtras to mark a pass as flaky. */
    static final ThreadLocal<Integer> ATTEMPT = ThreadLocal.withInitial(() -> 1);

    @Override
    public void onTestStart(ITestResult result) {
        TestLog.start(Quarantine.name(result));
        com.accelerator.healing.HealingReport.startTest();
        ATTEMPT.set(RunSummary.get().retriesOf(key(result)) + 1);
    }

    /** Turns the failure of a quarantined test into a skip, before TestNG reports it. */
    @Override
    public void afterInvocation(IInvokedMethod method, ITestResult result) {
        if (!method.isTestMethod()) {
            return;
        }
        // JavaScript errors and failed requests during the test: attached always, fail the test if configured.
        String browserErrors = com.accelerator.driver.BrowserErrors.check();
        if (browserErrors != null && result.getStatus() == ITestResult.SUCCESS) {
            result.setStatus(ITestResult.FAILURE);
            result.setThrowable(new AssertionError(browserErrors));
        }
        // An element found only by a fallback or its fingerprint fails the test with healing.fail (default on CI).
        String healed = com.accelerator.healing.HealingReport.failureForTest();
        if (healed != null && result.getStatus() == ITestResult.SUCCESS) {
            result.setStatus(ITestResult.FAILURE);
            result.setThrowable(new AssertionError(healed));
        }
        if (result.getStatus() != ITestResult.FAILURE) {
            return;
        }
        Optional<String> reason = Quarantine.reasonFor(result);
        if (reason.isPresent()) {
            Throwable original = result.getThrowable();
            String message = original == null ? "" : String.valueOf(original.getMessage());
            RunSummary.get().quarantined(Quarantine.name(result), reason.get(), message);
            LOG.warn("Quarantined test failed (not counted): {} - {}", Quarantine.name(result), reason.get());
            SkipException skip = new SkipException("Quarantined (" + reason.get() + "). Failure: " + message);
            if (original != null) {
                skip.initCause(original);
            }
            result.setThrowable(skip);
            result.setStatus(ITestResult.SKIP);
        }
    }

    /** The MDC label goes with the test; the log buffer stays until the next test, for the Allure attachment. */
    private static void endLabel() {
        org.slf4j.MDC.remove("test");
    }

    @Override
    public void onTestSuccess(ITestResult result) {
        endLabel();
        RunSummary.get().passed();
        int attempt = ATTEMPT.get();
        if (attempt > 1) {
            RunSummary.get().flaky(Quarantine.name(result), attempt);
            LOG.warn("FLAKY: {} passed on attempt {}", Quarantine.name(result), attempt);
        }
    }

    @Override
    public void onTestFailure(ITestResult result) {
        endLabel();
        RunSummary.get().failed(Quarantine.name(result),
                result.getThrowable() == null ? "" : result.getThrowable().toString());
    }

    @Override
    public void onTestSkipped(ITestResult result) {
        endLabel();
        if (result.wasRetried()) {
            RunSummary.get().retried(key(result));   // a failed attempt that will be run again
        } else {
            RunSummary.get().skipped();
        }
    }

    @Override
    public void onExecutionFinish() {
        com.accelerator.healing.Fingerprints.save();
        com.accelerator.healing.HealingReport.write();
        com.accelerator.element.ElementTiming.report();
        Notifier.finish(RunSummary.get());
    }

    /** Identifies a test across retries: class, method and data row. */
    static String key(ITestResult r) {
        return r.getTestClass().getRealClass().getName() + "#" + r.getMethod().getMethodName()
                + Arrays.deepToString(r.getParameters());
    }
}
