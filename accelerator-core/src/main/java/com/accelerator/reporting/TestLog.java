package com.accelerator.reporting;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.PatternLayout;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.accelerator.secrets.SecretMasker;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Collects the log lines of the running test or scenario, per thread, so each Allure result gets its own log
 * ("Test log" attachment) even when tests run in parallel. The test name is also put in the logging MDC as
 * {@code test}, which the accelerator's log pattern prints. Started by the framework's listeners and hooks.
 */
public final class TestLog {

    private static final int MAX_CHARS = 1_000_000;
    private static final ThreadLocal<StringBuilder> BUFFER = new ThreadLocal<>();
    private static volatile boolean installed;

    private TestLog() {
    }

    /** Starts a fresh log for {@code testName} on this thread. */
    public static void start(String testName) {
        install();
        BUFFER.set(new StringBuilder());
        MDC.put("test", testName);
    }

    /** The log collected so far on this thread (empty if none), secrets masked. */
    public static String text() {
        StringBuilder b = BUFFER.get();
        return b == null ? "" : SecretMasker.mask(b.toString());
    }

    public static void stop() {
        BUFFER.remove();
        MDC.remove("test");
    }

    private static void install() {
        if (installed) {
            return;
        }
        synchronized (TestLog.class) {
            if (installed || !(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
                installed = true;   // not logback: per-test logs are not available
                return;
            }
            PatternLayout layout = new PatternLayout();
            layout.setContext(context);
            layout.setPattern("%d{HH:mm:ss.SSS} %-5level %logger{20} - %msg%n");
            layout.start();
            Capture appender = new Capture(layout);
            appender.setContext(context);
            appender.setName("ACCELERATOR_TEST_LOG");
            appender.start();
            context.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(appender);
            installed = true;
        }
    }

    private static final class Capture extends AppenderBase<ILoggingEvent> {
        private final PatternLayout layout;

        Capture(PatternLayout layout) {
            this.layout = layout;
        }

        @Override
        protected void append(ILoggingEvent event) {
            StringBuilder b = BUFFER.get();
            if (b != null && b.length() < MAX_CHARS) {
                b.append(layout.doLayout(event));
            }
        }
    }
}
