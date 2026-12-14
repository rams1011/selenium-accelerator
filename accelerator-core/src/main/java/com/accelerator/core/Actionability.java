package com.accelerator.core;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Whether an element can take an action now, as Playwright decides it: attached, visible, not moving, in view, not
 * covered at its centre, enabled, editable. One browser call per check ({@code accelerator/actionability.js}).
 */
public final class Actionability {

    /** What an action can need. */
    enum Check {
        VISIBLE("visible"), STABLE("stable"), IN_VIEW("inView"), RECEIVES_EVENTS("receivesEvents"),
        ENABLED("enabled"), EDITABLE("editable");

        final String js;

        Check(String js) {
            this.js = js;
        }
    }

    static final Set<Check> NOTHING = EnumSet.noneOf(Check.class);
    static final Set<Check> CLICK = EnumSet.of(Check.VISIBLE, Check.STABLE, Check.IN_VIEW, Check.RECEIVES_EVENTS, Check.ENABLED);
    static final Set<Check> HOVER = EnumSet.of(Check.VISIBLE, Check.STABLE, Check.IN_VIEW, Check.RECEIVES_EVENTS);
    static final Set<Check> FILL = EnumSet.of(Check.VISIBLE, Check.ENABLED, Check.EDITABLE);
    static final Set<Check> SELECT = EnumSet.of(Check.VISIBLE, Check.ENABLED);
    static final Set<Check> VISIBLE = EnumSet.of(Check.VISIBLE);

    /** The answer: ok, or why not ("covered", "moving", "disabled" ...) with a detail ("covered by &lt;div.backdrop&gt;"). */
    record Result(boolean ok, String reason, String detail) {

        static final Result OK = new Result(true, "", "");

        /** For messages: the detail when there is one, else the reason. */
        String why() {
            return detail == null || detail.isBlank() ? reason : detail;
        }
    }

    private static volatile String script;

    private Actionability() {
    }

    /**
     * Clicks an element found some other way (an option in a pop-up, a grid cell) as {@link PageElement#click()}
     * does: waits until it is visible, not moving, not covered and enabled (timeout.action), then a real click.
     *
     * @param what for the message, e.g. "option 'Admin'"
     */
    public static void click(WebElement el, String what) {
        WebDriver driver = com.accelerator.driver.DriverManager.getDriver();
        Deadline d = new Deadline(com.accelerator.config.ConfigManager.getInt("timeout.action",
                com.accelerator.config.ConfigManager.explicitTimeout()));
        String last;
        while (true) {
            Result r = check(driver, el, CLICK, true);
            if (r.ok()) {
                try {
                    el.click();
                    return;
                } catch (org.openqa.selenium.ElementClickInterceptedException e) {
                    last = "covered (the click went to another element)";
                }
            } else {
                last = r.why();
            }
            if ("detached".equals(r.reason())) {
                throw new StaleElementReferenceException(what + " is no longer on the page");
            }
            if (d.passed()) {
                throw new org.openqa.selenium.ElementNotInteractableException(what + " can't be clicked: " + last
                        + " (after " + d.seconds() + " s)");
            }
            d.pause();
        }
    }

    /** Checks {@code needs} on {@code el}; nothing to check is always ok. {@code stable} false skips the stable check. */
    static Result check(WebDriver driver, WebElement el, Set<Check> needs, boolean stable) {
        if (needs.isEmpty()) {
            return Result.OK;
        }
        String wanted = needs.stream().filter(c -> stable || c != Check.STABLE).map(c -> c.js)
                .collect(Collectors.joining(" "));
        Object raw;
        try {
            raw = ((JavascriptExecutor) driver).executeAsyncScript(script(), el, wanted);
        } catch (StaleElementReferenceException e) {
            return new Result(false, "detached", "");
        }
        if (raw instanceof Map<?, ?> m) {
            if (Boolean.TRUE.equals(m.get("ok"))) {
                return Result.OK;
            }
            return new Result(false, String.valueOf(m.get("reason")), m.get("detail") == null ? "" : String.valueOf(m.get("detail")));
        }
        return Result.OK;   // the page answered nothing (an odd document): let the action itself tell
    }

    private static String script() {
        String s = script;
        if (s == null) {
            try (InputStream in = Actionability.class.getClassLoader().getResourceAsStream("accelerator/actionability.js")) {
                if (in == null) {
                    throw new IllegalStateException("accelerator/actionability.js missing from the accelerator jar");
                }
                s = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                script = s;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return s;
    }
}
