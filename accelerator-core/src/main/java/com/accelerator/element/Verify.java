package com.accelerator.element;

import com.accelerator.config.ConfigManager;
import com.accelerator.support.Pause;
import com.accelerator.support.Text;
import org.openqa.selenium.WebDriverException;

import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Assertions that keep re-checking until they pass or the explicit timeout runs out.
 * UI state is often asynchronous, so "assert once" is the main source of flaky tests.
 */
public final class Verify {

    private Verify() {
    }

    public static <T> void eventually(String description, Supplier<T> actual, Predicate<T> check) {
        eventually(description, actual, check, ConfigManager.explicitTimeout());
    }

    public static <T> void eventually(String description, Supplier<T> actual, Predicate<T> check, int timeoutSeconds) {
        long deadline = System.currentTimeMillis() + timeoutSeconds * 1000L;
        T last = null;
        RuntimeException lastError = null;
        while (true) {
            try {
                last = actual.get();
                lastError = null;
                if (check.test(last)) {
                    return;
                }
            } catch (WebDriverException | IllegalStateException e) {
                lastError = e;
            }
            if (System.currentTimeMillis() >= deadline) {
                String detail = lastError != null
                        ? "last error: " + lastError.getClass().getSimpleName() + ": " + Text.firstLine(lastError.getMessage())
                        : "actual: " + quote(last);
                AssertionError error = new AssertionError(description + " (after " + timeoutSeconds + "s, " + detail + ")");
                if (lastError != null) {
                    error.initCause(lastError);
                }
                throw error;
            }
            Pause.millis(ConfigManager.pollingMs());
        }
    }

    public static void equals(String description, Supplier<?> actual, Object expected) {
        eventually(description + " should be " + quote(expected), actual, a -> Objects.equals(a, expected));
    }

    public static void contains(String description, Supplier<String> actual, String expected) {
        eventually(description + " should contain " + quote(expected), actual, a -> a != null && a.contains(expected));
    }

    public static void isTrue(String description, Supplier<Boolean> condition) {
        eventually(description, condition, Boolean.TRUE::equals);
    }

    private static String quote(Object o) {
        return o instanceof String ? "'" + o + "'" : String.valueOf(o);
    }
}
