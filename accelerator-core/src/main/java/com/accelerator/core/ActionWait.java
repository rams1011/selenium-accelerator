package com.accelerator.core;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.Bidi;
import com.accelerator.driver.DriverManager;
import com.accelerator.driver.PageTracker;
import com.accelerator.model.UrlPattern;
import com.accelerator.model.WaitFor;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;

import java.util.function.Supplier;

/**
 * What an element waits for after each action on it, from its {@code waitFor:} in the page file ({@link WaitFor}):
 * a request to finish, another element to show or go, or the browser to reach a url. Set on a {@link SmartElement}
 * by the object repository.
 */
public final class ActionWait {

    /** True once a request matching the url text (and method) that started at or after the time has finished. */
    private static final String REQUEST_DONE = """
            const [since, part, method] = arguments;
            const a = window.__acc;
            if (!a) return false;
            return a.requests.some(r => r.end && r.start >= since && String(r.url).indexOf(part) >= 0
              && (!method || r.method === method));
            """;

    private final WaitFor spec;
    private final Supplier<SmartElement> target;

    /**
     * @param spec   what to wait for
     * @param target for {@code visible} and {@code gone}: the element waited on (built when first needed); else null
     */
    public ActionWait(WaitFor spec, Supplier<SmartElement> target) {
        this.spec = spec;
        this.target = target;
    }

    public WaitFor spec() {
        return spec;
    }

    /**
     * Called just before the action: for {@code api}, a mark so only requests the action made count. With WebDriver
     * BiDi the browser's own network events are watched (every request: fetch, XHR, a form post, a page load);
     * without it, what the page tracker saw (fetch and XHR), from the browser's clock.
     */
    long before() {
        if (spec.type() != WaitFor.Type.API) {
            return 0;
        }
        WebDriver driver = DriverManager.getDriver();
        if (Bidi.active(driver)) {
            return Bidi.requestMark(driver);
        }
        PageTracker.ensure(driver);
        Object now = ((JavascriptExecutor) driver).executeScript("return Date.now();");
        return now instanceof Number n ? n.longValue() : 0;
    }

    /** Called after the action on {@code elementName}: waits, or fails saying what didn't happen. */
    void after(long since, String elementName) {
        int timeout = ConfigManager.explicitTimeout();
        String what = "'" + elementName + "' waitFor: " + spec;
        try {
            switch (spec.type()) {
                case API -> Waits.fluent(timeout).until(d -> Bidi.active(d)
                        ? Bidi.requestDone(d, since, spec.target(), spec.method())
                        : Boolean.TRUE.equals(((JavascriptExecutor) d).executeScript(REQUEST_DONE, since, spec.target(), spec.method())));
                case VISIBLE -> target.get().waitUntilVisible();
                case GONE -> target.get().waitUntilInvisible();
                case URL -> Waits.fluent(timeout).until(d -> UrlPattern.isPattern(spec.target())
                        ? UrlPattern.matches(spec.target(), d.getCurrentUrl())
                        : d.getCurrentUrl().contains(spec.target()));
            }
        } catch (TimeoutException e) {
            throw new TimeoutException(what + ": not done within " + timeout + "s"
                    + (spec.type() == WaitFor.Type.API ? " (no matching request finished after the action)" : ""), e);
        }
    }
}
