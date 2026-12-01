package com.accelerator.data;

import com.accelerator.config.ConfigManager;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicLong;

/**
 * One id for the whole test run, for naming test data so that parallel runs and repeated runs never collide and
 * leftovers can be found and removed: "UI test 2612011432-k7qd: workshop".
 * Set {@code run.id} (e.g. to the CI build number) to choose it; otherwise it is the start time plus 4 letters.
 * In features and data files: {@code ${run.id}}.
 */
public final class RunContext {

    private static final String ID = initialId();
    private static final AtomicLong COUNTER = new AtomicLong();

    private RunContext() {
    }

    public static String id() {
        return ID;
    }

    /** "base-<run id>-<n>", unique within the run and across runs. */
    public static String uniqueName(String base) {
        return base + "-" + ID + "-" + COUNTER.incrementAndGet();
    }

    private static String initialId() {
        String configured = ConfigManager.get("run.id", "");
        if (!configured.isEmpty()) {
            return configured;
        }
        SecureRandom random = new SecureRandom();
        StringBuilder suffix = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            suffix.append((char) ('a' + random.nextInt(26)));
        }
        return LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMddHHmm")) + "-" + suffix;
    }
}
