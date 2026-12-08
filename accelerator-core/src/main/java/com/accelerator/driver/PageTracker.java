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
    /** tracker.js as in the jar, read once. */
    private static volatile String template;
    /** The script with the settings filled in, by settings: a changed wait.ignore.urls takes effect. */
    private static final Map<String, String> SCRIPTS = new java.util.concurrent.ConcurrentHashMap<>();

    private PageTracker() {
    }

    /** Called by DriverFactory for every new browser. */
    static void install(WebDriver driver) {
        if (!ConfigManager.getBoolean("page.tracker", true)) {
            return;
        }
        if (Bidi.preload(driver, script(true, true))) {
            LOG.debug("Page tracker installed for every new document (BiDi)");
            return;
        }
        try {
            WebDriver d = driver instanceof HasCdp ? driver : new Augmenter().augment(driver);
            if (d instanceof HasCdp cdp) {
                cdp.executeCdpCommand("Page.addScriptToEvaluateOnNewDocument", Map.of("source", script(false, true)));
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
            ((JavascriptExecutor) driver).executeScript(script(Bidi.active(driver), false));
        } catch (RuntimeException e) {
            LOG.debug("Page tracker not added: {}", e.getMessage());
        }
    }

    /**
     * @param nativeErrors the browser reports errors over BiDi: the tracker keeps only failed resources (images,
     *                     scripts, stylesheets) and unhandled promise rejections, so nothing is counted twice
     * @param early        installed before the page's own scripts, so it sees every request from the start
     */
    static String script(boolean nativeErrors, boolean early) {
        String ignoreSetting = ConfigManager.get("wait.ignore.urls", "");
        String errorsFrom = String.valueOf(ConfigManager.getInt("browser.errors.http.from", 500));
        String key = ignoreSetting + "|" + errorsFrom + "|" + nativeErrors + "|" + early;
        return SCRIPTS.computeIfAbsent(key, k -> {
            try {
                return template()
                        .replace("/*IGNORE*/[]", JSON.writeValueAsString(ignoreList(ignoreSetting)))
                        .replace("/*HTTP_ERROR_FROM*/500", errorsFrom)
                        .replace("/*NATIVE*/false", String.valueOf(nativeErrors))
                        .replace("/*EARLY*/false", String.valueOf(early));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** wait.ignore.urls as a list of url fragments. */
    static List<String> ignoreList(String setting) {
        return Arrays.stream(String.valueOf(setting).split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private static String template() throws IOException {
        String t = template;
        if (t == null) {
            try (InputStream in = PageTracker.class.getClassLoader().getResourceAsStream("accelerator/tracker.js")) {
                if (in == null) {
                    throw new IllegalStateException("accelerator/tracker.js missing from the accelerator jar");
                }
                t = template = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        return t;
    }
}
