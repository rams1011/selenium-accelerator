package com.accelerator.listeners;

import com.accelerator.config.ConfigManager;
import io.cucumber.testng.PickleWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.ITestResult;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Optional;

/** Decides whether a test is quarantined: {@link Quarantined}, {@code quarantine.tests}, or the tag {@code @quarantine}. */
public final class Quarantine {

    private static final Logger LOG = LoggerFactory.getLogger(Quarantine.class);

    private Quarantine() {
    }

    /** The reason, if this test is quarantined today. */
    public static Optional<String> reasonFor(ITestResult result) {
        Method method = result.getMethod().getConstructorOrMethod().getMethod();
        Class<?> type = result.getTestClass().getRealClass();
        Quarantined q = method == null ? null : method.getAnnotation(Quarantined.class);
        if (q == null) {
            q = type.getAnnotation(Quarantined.class);
        }
        if (q != null) {
            if (expired(q.until())) {
                LOG.warn("Quarantine of {} ended on {}: its failures count again. Fix it or extend the date.",
                        name(result), q.until());
                return Optional.empty();
            }
            return Optional.of(q.reason() + (q.until().isEmpty() ? "" : " (until " + q.until() + ")"));
        }
        String listed = ConfigManager.get("quarantine.tests", "");
        if (!listed.isEmpty()) {
            String simple = type.getSimpleName();
            String full = type.getName();
            String m = result.getMethod().getMethodName();
            boolean hit = Arrays.stream(listed.split(",")).map(String::trim).anyMatch(e ->
                    e.equals(simple) || e.equals(full) || e.equals(simple + "#" + m) || e.equals(full + "#" + m));
            if (hit) {
                return Optional.of("listed in quarantine.tests");
            }
        }
        Object[] params = result.getParameters();
        if (params != null && params.length > 0 && params[0] instanceof PickleWrapper pickle
                && pickle.getPickle().getTags().stream().anyMatch(t -> t.equalsIgnoreCase("@quarantine"))) {
            return Optional.of("tagged @quarantine");
        }
        return Optional.empty();
    }

    static String name(ITestResult r) {
        Object[] params = r.getParameters();
        if (params != null && params.length > 0 && params[0] instanceof PickleWrapper pickle) {
            return pickle.getPickle().getName();
        }
        return r.getTestClass().getRealClass().getSimpleName() + "." + r.getMethod().getMethodName()
                + (params == null || params.length == 0 ? "" : Arrays.deepToString(params));
    }

    private static boolean expired(String until) {
        if (until == null || until.isBlank()) {
            return false;
        }
        try {
            return LocalDate.now().isAfter(LocalDate.parse(until.trim()));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("@Quarantined until must be yyyy-MM-dd, not '" + until + "'", e);
        }
    }
}
