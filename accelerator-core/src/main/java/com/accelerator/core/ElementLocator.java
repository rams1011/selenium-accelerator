package com.accelerator.core;

import com.accelerator.driver.DriverManager;
import com.accelerator.healing.Healer;
import com.accelerator.healing.HealingReport;
import com.accelerator.reporting.ReportManager;
import org.openqa.selenium.By;
import org.openqa.selenium.InvalidSelectorException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds one element of a page by taking one look, with no waiting ({@link #resolve}): the locators in order, and the
 * first that finds anything decides which element is meant, even a hidden one. A later locator (a fallback) is only
 * asked when the ones before it find nothing, so it can't stand in for an element that is there but hidden or still
 * loading. When every locator finds nothing, {@link #heal} looks for the element by its fingerprint. Nothing is kept
 * between looks: every action starts from the primary locator again. Performs no actions: that is
 * the job of a {@link PageElement}.
 */
final class ElementLocator {

    private static final Logger LOG = LoggerFactory.getLogger(ElementLocator.class);
    /** page|element|locator already warned about in this run: the log says it once, the report has every test. */
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    /** What one look found. */
    record Resolution(WebElement element, By by, int index, int count) {

        static final Resolution NONE = new Resolution(null, null, -1, 0);

        boolean found() {
            return element != null;
        }

        /** A locator matched several elements and no nth says which one is meant. */
        boolean ambiguous() {
            return element == null && count > 1;
        }
    }

    private final String name;
    private final List<By> locators;
    private String page;
    private List<String> rawLocators;

    ElementLocator(String name, List<By> locators) {
        if (locators.isEmpty()) {
            throw new IllegalArgumentException("At least one locator is required for " + name);
        }
        this.name = name;
        this.locators = List.copyOf(locators);
    }

    private ElementLocator(ElementLocator other) {
        this.name = other.name;
        this.locators = other.locators;
        this.page = other.page;
        this.rawLocators = other.rawLocators;
    }

    ElementLocator copy() {
        return new ElementLocator(this);
    }

    List<By> locators() {
        return locators;
    }

    /** Where the element is defined: the page file name and its locators as written there. */
    void definedIn(String pageFile, List<String> raw) {
        this.page = pageFile;
        this.rawLocators = raw == null ? null : List.copyOf(raw);
    }

    /** The page file it comes from, or null. */
    String page() {
        return page;
    }

    /**
     * One look with every locator in order, no waiting. The first locator that finds anything decides: one match is
     * the element (visible or not), several are ambiguous unless {@code nth} says which. A locator this page can't
     * evaluate counts as finding nothing. A fallback that decides is reported as a heal.
     */
    Resolution resolve(Integer nth) {
        return resolve(nth, true, true);
    }

    /**
     * As {@link #resolve(Integer)}. {@code strict} false: several matches without nth give the first, as
     * {@code findElement} does. {@code remember} false: no fingerprint is recorded (StandardElement by default).
     */
    Resolution resolve(Integer nth, boolean strict, boolean remember) {
        WebDriver driver = DriverManager.getDriver();
        for (int i = 0; i < locators.size(); i++) {
            By by = locators.get(i);
            List<WebElement> found;
            try {
                found = driver.findElements(by);
            } catch (InvalidSelectorException e) {
                if (WARNED.add("invalid|" + page + "|" + name + "|" + by)) {
                    LOG.warn("'{}': locator {} can't be used on this page ({}); trying the next", name, by, firstLine(e.getMessage()));
                }
                continue;
            }
            if (found.isEmpty()) {
                continue;
            }
            WebElement el;
            if (nth != null) {
                if (nth >= found.size()) {
                    return new Resolution(null, by, i, 0);   // not that many matches (yet): not found
                }
                el = found.get(nth);
            } else if (found.size() > 1 && strict) {
                return new Resolution(null, by, i, found.size());
            } else {
                el = found.get(0);
            }
            if (i == 0) {
                if (remember) {
                    Healer.remember(driver, healPage(), name, el);
                }
            } else {
                fallbackUsed(i);
            }
            return new Resolution(el, by, i, found.size());
        }
        return Resolution.NONE;
    }

    /** Every locator found nothing: the element by the fingerprint recorded when it was last found, if any. */
    Optional<Resolution> heal() {
        var healed = Healer.heal(DriverManager.getDriver(), healPage(), name);
        if (healed.isEmpty()) {
            return Optional.empty();
        }
        var h = healed.get();
        warnOnce("fingerprint|" + page + "|" + name + "|" + h.locator(), String.format(
                "SELF-HEAL: '%s' not found with %s; matched by fingerprint (score %.2f, %s): %s."
                        + " Update the page file (generate-page --heal).", name, raw(), h.score(), h.why(), h.locator()));
        HealingReport.record(page, name, raw(), raw(), h.locator(), "fingerprint", h.score(), h.matched(), h.compared());
        return Optional.of(new Resolution(h.element(), h.by(), locators.size(), 1));
    }

    private void fallbackUsed(int i) {
        warnOnce("fallback|" + page + "|" + name + "|" + i, String.format(
                "SELF-HEAL: '%s' not found with %s; found with fallback %s. Update the page file.", name,
                raw().subList(0, i), raw().get(i)));
        HealingReport.record(page, name, raw(), raw().subList(0, i), raw().get(i), "fallback", 1.0);
    }

    private static void warnOnce(String key, String msg) {
        if (WARNED.add(key)) {
            LOG.warn(msg);
            ReportManager.logWarning(msg);
        }
    }

    /** No fingerprints for elements whose locators depend on data (${requestNo}): another row could match. */
    private String healPage() {
        return rawLocators != null && rawLocators.stream().anyMatch(l -> l.contains("${")) ? null : page;
    }

    /** The locators as written in the page file, or as By strings. */
    List<String> raw() {
        return rawLocators != null ? rawLocators : locators.stream().map(Object::toString).toList();
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }
}
