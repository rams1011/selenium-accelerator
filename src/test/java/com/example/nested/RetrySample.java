package com.example.nested;

import com.accelerator.listeners.Quarantined;
import org.testng.annotations.Test;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Run only by ReportingTest in a nested TestNG run (not listed in any suite): a flaky test, a quarantined
 * failure and an expired quarantine.
 */
public class RetrySample {

    public static final AtomicInteger FLAKY_CALLS = new AtomicInteger();

    @Test
    public void flakyOnce() {
        if (FLAKY_CALLS.incrementAndGet() == 1) {
            throw new AssertionError("first attempt fails");
        }
    }

    @Quarantined(reason = "UNIT-1: known broken", until = "2999-12-31")
    @Test
    public void quarantinedFailure() {
        throw new AssertionError("still broken");
    }

    @Quarantined(reason = "UNIT-2: expired", until = "2000-01-01")
    @Test
    public void expiredQuarantine() {
        throw new AssertionError("counts again");
    }
}
