package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import com.accelerator.secrets.SecretMasker;
import io.qameta.allure.Allure;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JavaScript errors and failed requests during a test: reported by the browser over WebDriver BiDi ({@link Bidi}),
 * or seen by the page tracker in the page without it (failed resources always come from the tracker). A broken page often still looks
 * fine: these catch it.
 * <pre>
 *   browser.errors.fail=true                       fail the test when one of these happens (default: report only)
 *   browser.errors.fail.on=exception,rejection,http   which kinds fail it; also: console, resource
 *   browser.errors.http.from=500                   status from which a response counts as an error (e.g. 400)
 *   browser.errors.ignore=ResizeObserver,/analytics   errors containing any of these texts are ignored
 * </pre>
 * Kinds: {@code exception} (uncaught error), {@code rejection} (unhandled promise rejection), {@code http} (failed
 * fetch/XHR), {@code console} (console.error) and {@code resource} (an image, script or stylesheet that didn't load).
 * Errors are always attached to the report as "Browser errors". The framework checks them after each test
 * (TestNG) and scenario (Cucumber).
 */
public final class BrowserErrors {

    public record Error(String type, String message, String source) {
        @Override
        public String toString() {
            return "[" + type + "] " + message + (source == null || source.isBlank() ? "" : " (" + source + ")");
        }
    }

    private BrowserErrors() {
    }

    /** The errors the page tracker recorded in the current browser, minus ignored ones. */
    @SuppressWarnings("unchecked")
    public static List<Error> collect() {
        if (!DriverManager.hasDriver()) {
            return List.of();
        }
        WebDriver driver = DriverManager.getDriver();
        List<String> ignore = list("browser.errors.ignore", "");
        List<Error> out = new ArrayList<>();
        for (Error e : Bidi.errors(driver)) {   // what the browser reported over BiDi
            if (ignore.stream().noneMatch(i -> e.message().contains(i) || e.source().contains(i))) {
                out.add(e);
            }
        }
        Object raw;
        try {
            raw = ((JavascriptExecutor) driver).executeScript(
                    "return window.__acc ? window.__acc.errors : JSON.parse(sessionStorage.getItem('__acc_errors') || '[]')");
        } catch (RuntimeException e) {
            return out;   // alert open, browser gone, page without storage access
        }
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Error e = new Error(String.valueOf(m.get("type")), SecretMasker.mask(String.valueOf(m.get("message"))),
                            SecretMasker.mask(String.valueOf(m.get("source"))));
                    if (ignore.stream().noneMatch(i -> e.message().contains(i) || e.source().contains(i))) {
                        out.add(e);
                    }
                }
            }
        }
        return out;
    }

    /** The collected errors of the kinds in {@code browser.errors.fail.on}. */
    public static List<Error> failing(List<Error> errors) {
        Set<String> kinds = Set.copyOf(list("browser.errors.fail.on", "exception,rejection,http"));
        return errors.stream().filter(e -> kinds.contains(e.type())).toList();
    }

    /**
     * Attaches the errors to the report and returns the message to fail with, or null if the test shouldn't fail.
     */
    public static String check() {
        List<Error> errors = collect();
        if (errors.isEmpty()) {
            return null;
        }
        String text = errors.stream().map(Error::toString).collect(Collectors.joining("\n"));
        try {
            Allure.addAttachment("Browser errors (" + errors.size() + ")", "text/plain", text);
        } catch (RuntimeException ignored) {
            // no Allure test case running
        }
        List<Error> failing = failing(errors);
        if (failing.isEmpty() || !ConfigManager.getBoolean("browser.errors.fail", false)) {
            return null;
        }
        return failing.size() + " browser error(s) during the test (browser.errors.fail=true):\n"
                + failing.stream().limit(10).map(Error::toString).collect(Collectors.joining("\n"));
    }

    private static List<String> list(String key, String def) {
        return Arrays.stream(ConfigManager.get(key, def).split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
