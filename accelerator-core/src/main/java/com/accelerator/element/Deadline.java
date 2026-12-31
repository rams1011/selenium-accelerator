package com.accelerator.element;

import com.accelerator.config.ConfigManager;

/**
 * The time one call of a {@link PageElement} has: one deadline for every locator and check together, and the pause
 * between tries, which starts short (50 ms) and grows to {@code wait.polling.ms} so a long wait doesn't flood a
 * remote browser with requests.
 */
final class Deadline {

    private static final long FIRST_TICK_MS = 50;

    private final long start = System.currentTimeMillis();
    private final long end;
    private final long seconds;
    private long tick = FIRST_TICK_MS;

    Deadline(long seconds) {
        this.seconds = Math.max(0, seconds);
        this.end = start + this.seconds * 1000L;
    }

    boolean passed() {
        return System.currentTimeMillis() >= end;
    }

    /** Milliseconds since the call started. */
    long elapsedMs() {
        return System.currentTimeMillis() - start;
    }

    long seconds() {
        return seconds;
    }

    /** Waits before the next try: a little longer each time, never past the deadline. */
    void pause() {
        long left = end - System.currentTimeMillis();
        long wait = Math.min(tick, Math.max(0, left));
        tick = Math.min(tick * 2, Math.max(FIRST_TICK_MS, ConfigManager.pollingMs()));
        if (wait <= 0) {
            return;
        }
        try {
            Thread.sleep(wait);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting", e);
        }
    }
}
