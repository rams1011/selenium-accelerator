package com.accelerator.listeners;

import com.accelerator.config.ConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;

/** Retries a failed test up to {@code retry.count} times. */
public class RetryAnalyzer implements IRetryAnalyzer {

    private static final Logger LOG = LoggerFactory.getLogger(RetryAnalyzer.class);
    private int attempts = 0;

    @Override
    public boolean retry(ITestResult result) {
        int max = ConfigManager.getInt("retry.count", 0);
        if (attempts < max) {
            attempts++;
            LOG.warn("Retrying {} (attempt {}/{})", result.getMethod().getMethodName(), attempts, max);
            return true;
        }
        return false;
    }
}
