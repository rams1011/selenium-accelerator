package com.accelerator.driver;

import com.accelerator.config.ConfigManager;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chromium.HasCdp;
import org.openqa.selenium.remote.Augmenter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * The accelerator's script inside the page ({@code accelerator/tracker.js}): requests in flight and DOM changes
 * for {@link com.accelerator.core.Waits}, and JavaScript errors and failed requests for {@link BrowserErrors} and the
 * replay. With WebDriver BiDi (Chrome, Edge, Firefox; {@link Bidi}) it is a preload script, before the page's own
 * scripts, and the browser itself reports JavaScript errors and failed requests; without it, Chrome and Edge get it
 * through the DevTools Protocol, and other browsers when the framework first waits on a page.
 */
public final class PageTracker {

    private static final Logger LOG = LoggerFactory.getLogger(PageTracker.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static volatile String source;
    private static volatile String nativeSource;

    private PageTracker() {
    }

    /** Called by DriverFactory for every new browser. */
    static void install(WebDriver driver) {
        if (!ConfigManager.getBoolean("page.tracker", true)) {
            return;
        }
        if (Bidi.preload(driver, script(true))) {
            LOG.debug("Page tracker installed for every new document (BiDi)");
            return;
        }
        try {
            WebDriver d = driver instanceof HasCdp ? driver : new Augmenter().augment(driver);
            if (d instanceof HasCdp cdp) {
                cdp.executeCdpCommand("Page.addScriptToEvaluateOnNewDocument", Map.of("source", script(false)));
                LOG.debug("Page tracker installed for every new document");
            }
        } catch (RuntimeException e) {
            LOG.debug("Page tracker not pre-installed ({}); it is added on demand", e.getMessage());
        }
    }

    /** Adds the tracker to the current document if it isn't there (browsers without DevTools, or a fresh page). */
    public static void ensure(WebDriver driver) {
        if (!ConfigManager.getBoolean("page.tracker", true)) {
            return;
        }
        try {
            ((JavascriptExecutor) driver).executeScript(script(Bidi.active(driver)));
        } catch (RuntimeException e) {
            LOG.debug("Page tracker not added: {}", e.getMessage());
        }
    }

    /**
     * @param nativeErrors the browser reports errors over BiDi: the tracker keeps only failed resources (images,
     *                     scripts, stylesheets) and unhandled promise rejections, so nothing is counted twice
     */
    static String script(boolean nativeErrors) {
        String s = source;
        if (s == null) {
            try (InputStream in = PageTracker.class.getClassLoader().getResourceAsStream("accelerator/tracker.js")) {
                if (in == null) {
                    throw new IllegalStateException("accelerator/tracker.js missing from the accelerator jar");
                }
                List<String> ignore = Arrays.stream(ConfigManager.get("wait.ignore.urls", "").split(","))
                        .map(String::trim).filter(x -> !x.isEmpty()).toList();
                s = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                        .replace("/*IGNORE*/[]", JSON.writeValueAsString(ignore))
                        .replace("/*HTTP_ERROR_FROM*/500", String.valueOf(ConfigManager.getInt("browser.errors.http.from", 500)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            source = s;
        }
        if (!nativeErrors) {
            return s;
        }
        String n = nativeSource;
        if (n == null) {
            n = nativeSource = s.replace("/*NATIVE*/false", "true");
        }
        return n;
    }
}
