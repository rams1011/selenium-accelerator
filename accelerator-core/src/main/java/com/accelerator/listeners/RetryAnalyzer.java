package com.accelerator.listeners;

import com.accelerator.config.ConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;

/**
 * Retries a failed test up to {@code retry.count} times. A test that then passes is reported as flaky (Allure and
 * the run summary), so retries never hide instability. Quarantined tests are not retried.
 */
public class RetryAnalyzer implements IRetryAnalyzer {

    private static final Logger LOG = LoggerFactory.getLogger(RetryAnalyzer.class);
    private int attempts = 0;

    @Override
    public boolean retry(ITestResult result) {
        if (Quarantine.reasonFor(result).isPresent()) {
            return false;
        }
        int max = ConfigManager.getInt("retry.count", 0);
        if (attempts < max) {
            attempts++;
            LOG.warn("Retrying {} (attempt {}/{})", Quarantine.name(result), attempts + 1, max + 1);
            return true;
        }
        return false;
    }
}
