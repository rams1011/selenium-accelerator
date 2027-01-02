package com.accelerator.element;

import com.accelerator.config.ConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;

/**
 * With {@code element.timing=true}: how long each element call spent finding, checking and acting, logged per call,
 * and a summary for the run ({@link #summary()}, logged when the run ends):
 * {@code element timing: 1240 calls; find 4.1 s, checks 41.8 s, act 6.0 s}. Measure before switching engines.
 */
public final class ElementTiming {

    private static final Logger LOG = LoggerFactory.getLogger(ElementTiming.class);

    private static final LongAdder CALLS = new LongAdder();
    private static final LongAdder FIND = new LongAdder();
    private static final LongAdder CHECK = new LongAdder();
    private static final LongAdder ACT = new LongAdder();
    private static final AtomicBoolean HOOKED = new AtomicBoolean();
    private static final AtomicBoolean REPORTED = new AtomicBoolean();

    private static final Clock OFF = new Clock(false);

    private ElementTiming() {
    }

    static boolean enabled() {
        return ConfigManager.getBoolean("element.timing", false);
    }

    /** A clock for one call; does nothing when element.timing is off. */
    static Clock start() {
        if (!enabled()) {
            return OFF;
        }
        if (HOOKED.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(ElementTiming::report, "element-timing"));
        }
        return new Clock(true);
    }

    /** The run so far, e.g. "element timing: 1240 calls; find 4.1 s, checks 41.8 s, act 6.0 s". */
    public static String summary() {
        return String.format("element timing: %d calls; find %.1f s, checks %.1f s, act %.1f s",
                CALLS.sum(), FIND.sum() / 1e9, CHECK.sum() / 1e9, ACT.sum() / 1e9);
    }

    /** Total nanoseconds spent checking (SmartElement's actionability script, StandardElement's isEnabled). */
    public static long checkNanos() {
        return CHECK.sum();
    }

    /** Number of calls timed. */
    public static long calls() {
        return CALLS.sum();
    }

    /** Starts counting again (for tests that compare). */
    public static void reset() {
        CALLS.reset();
        FIND.reset();
        CHECK.reset();
        ACT.reset();
    }

    /** Logs the summary once, at the end of the run; nothing when no call was timed. */
    public static void report() {
        if (CALLS.sum() > 0 && REPORTED.compareAndSet(false, true)) {
            String s = summary();
            LOG.info(s);
            System.out.println(s);
        }
    }

    /** Time of one call: find, then check, then act; each lap is added to its total. */
    static final class Clock {
        private final boolean on;
        private long mark;
        private long find;
        private long check;
        private long act;

        private Clock(boolean on) {
            this.on = on;
            this.mark = on ? System.nanoTime() : 0;
        }

        private long lap() {
            long now = System.nanoTime();
            long l = now - mark;
            mark = now;
            return l;
        }

        void found() {
            if (on) {
                find += lap();
            }
        }

        void checked() {
            if (on) {
                check += lap();
            }
        }

        /** The action ran (element non-null: the call is done and logged) or a try failed. */
        void acted(PageElement element, String done) {
            if (!on) {
                return;
            }
            act += lap();
            if (element != null) {
                CALLS.increment();
                FIND.add(find);
                CHECK.add(check);
                ACT.add(act);
                LOG.info("timing '{}' {} [{}]: find {} ms, check {} ms, act {} ms", element.name(), done,
                        element.engine(), find / 1_000_000, check / 1_000_000, act / 1_000_000);
            }
        }
    }
}
