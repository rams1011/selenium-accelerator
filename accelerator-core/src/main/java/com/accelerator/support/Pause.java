package com.accelerator.support;

/** The pause between two tries of a loop that polls. Tests wait for a condition instead. */
public final class Pause {

    private Pause() {
    }

    /** Sleeps; an interrupted thread stays interrupted and gets an IllegalStateException. */
    public static void millis(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
