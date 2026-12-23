package com.accelerator.listeners;

import com.accelerator.config.ConfigManager;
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
        if (params != null && params.length > 0 && pickle(params[0]) != null
                && tags(pickle(params[0])).stream().anyMatch(t -> t.equalsIgnoreCase("@quarantine"))) {
            return Optional.of("tagged @quarantine");
        }
        return Optional.empty();
    }

    static String name(ITestResult r) {
        Object[] params = r.getParameters();
        if (params != null && params.length > 0 && pickle(params[0]) != null) {
            return String.valueOf(call(pickle(params[0]).getClass(), pickle(params[0]), "getName"));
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

    /**
     * The Cucumber scenario (io.cucumber.testng.PickleWrapper -> Pickle) a TestNG parameter stands for, or null.
     * Read by reflection, so TestNG-only projects need no Cucumber on the classpath.
     */
    static Object pickle(Object param) {
        for (Class<?> c = param == null ? null : param.getClass(); c != null; c = c.getSuperclass()) {
            for (Class<?> i : c.getInterfaces()) {
                if (i.getName().equals("io.cucumber.testng.PickleWrapper")) {
                    return call(i, param, "getPickle");
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static java.util.List<String> tags(Object pickle) {
        Object tags = call(pickle.getClass(), pickle, "getTags");
        return tags instanceof java.util.List<?> l ? (java.util.List<String>) l : java.util.List.of();
    }

    static Object call(Class<?> type, Object target, String method) {
        try {
            return type.getMethod(method).invoke(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unexpected Cucumber version: " + target.getClass().getName() + "." + method, e);
        }
    }
}
