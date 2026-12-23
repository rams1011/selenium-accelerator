package com.accelerator.healing;

import com.accelerator.locator.LocatorParser;
import com.accelerator.config.ConfigManager;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fingerprint-based self-healing. While a locator works, the element's fingerprint (attributes, text, label,
 * surroundings, position) is recorded once per run. When every locator of an element fails, the page is searched
 * for the element that matches the fingerprint best; if the match is good enough and clearly better than the
 * runner-up, the test continues with it and the healing is reported with a new locator for the page file.
 * <pre>
 *   healing.fingerprint=true     record fingerprints and heal with them (default true)
 *   healing.threshold=0.6        minimum match score, 0..1
 *   healing.margin=0.1           minimum lead over the second-best candidate, so an ambiguous match isn't used
 *   healing.learn=true           weigh the fingerprint's parts by what this project's heals showed ({@link HealingHistory})
 * </pre>
 */
public final class Healer {

    private static final Logger LOG = LoggerFactory.getLogger(Healer.class);
    private static final Set<String> REMEMBERED = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> SCRIPTS = new ConcurrentHashMap<>();

    /**
     * A successful heal: the element, a verified unique locator for it, and how good the match was.
     *
     * @param why      the fingerprint parts that matched, comma-separated
     * @param compared every part that was compared (for {@link HealingHistory})
     */
    public record Healed(WebElement element, By by, String locator, double score, double second, String why,
                         List<String> compared) {

        /** The fingerprint parts that matched. */
        public List<String> matched() {
            return why == null || why.isBlank() ? List.of() : List.of(why.split(",\\s*"));
        }
    }

    private Healer() {
    }

    public static boolean enabled() {
        return ConfigManager.getBoolean("healing.fingerprint", true);
    }

    /** Records the element's fingerprint, once per element per run. */
    public static void remember(WebDriver driver, String page, String element, WebElement el) {
        if (page == null || !enabled() || !REMEMBERED.add(page + "|" + element)) {
            return;
        }
        try {
            Object fp = ((JavascriptExecutor) driver).executeScript(script("fingerprint.js"), el);
            if (fp instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) map;
                Fingerprints.put(page, element, m);
            }
        } catch (RuntimeException e) {
            LOG.debug("No fingerprint for '{}': {}", element, e.getMessage());
        }
    }

    /** The fingerprint of an element, or null if it can't be read. Used by the page generator. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> capture(WebDriver driver, WebElement el) {
        try {
            Object fp = ((JavascriptExecutor) driver).executeScript(script("fingerprint.js"), el);
            return fp instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Looks for the element by its fingerprint. Empty if there is none, or no candidate is good and clear enough. */
    @SuppressWarnings("unchecked")
    public static Optional<Healed> heal(WebDriver driver, String page, String element) {
        if (page == null || !enabled()) {
            return Optional.empty();
        }
        Map<String, Object> fp = Fingerprints.get(page, element);
        if (fp == null) {
            LOG.debug("No fingerprint for '{}' on {}: can't heal it", element, page);
            return Optional.empty();
        }
        Object raw;
        try {
            raw = ((JavascriptExecutor) driver).executeScript(script("heal.js"), fp, HealingHistory.current().weights());
        } catch (RuntimeException e) {
            LOG.debug("Healing '{}' failed: {}", element, e.getMessage());
            return Optional.empty();
        }
        if (!(raw instanceof Map<?, ?>)) {
            return Optional.empty();
        }
        Map<String, Object> r = (Map<String, Object>) raw;
        double score = ((Number) r.get("score")).doubleValue();
        double second = ((Number) r.get("second")).doubleValue();
        double threshold = Double.parseDouble(ConfigManager.get("healing.threshold", "0.6"));
        double margin = Double.parseDouble(ConfigManager.get("healing.margin", "0.1"));
        String locator = String.valueOf(r.get("locator"));
        if (score < threshold || score - second < margin) {
            LOG.warn("No confident match for '{}' (best {} via {}, runner-up {}; needs {} and a lead of {})",
                    element, score, locator, second, threshold, margin);
            return Optional.empty();
        }
        WebElement el = (WebElement) r.get("element");
        By by = LocatorParser.parse(locator);
        List<WebElement> found = driver.findElements(by);
        if (found.size() != 1 || !found.get(0).equals(el)) {
            LOG.debug("Locator {} built for '{}' is not unique ({} matches); healing with the element only", locator,
                    element, found.size());
            return Optional.empty();
        }
        List<String> compared = r.get("compared") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of();
        return Optional.of(new Healed(el, by, locator, score, second, String.valueOf(r.get("why")), compared));
    }

    static String script(String name) {
        return SCRIPTS.computeIfAbsent(name, n -> {
            try (InputStream in = Healer.class.getClassLoader().getResourceAsStream("accelerator/" + n)) {
                if (in == null) {
                    throw new IllegalStateException("accelerator/" + n + " missing from the accelerator jar");
                }
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** For tests of the framework itself. */
    static void forget() {
        REMEMBERED.clear();
    }
}
