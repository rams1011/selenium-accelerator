package com.accelerator.element;

import com.accelerator.config.ConfigManager;
import com.accelerator.element.Actionability.Check;
import com.accelerator.model.Kind;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

import java.util.List;
import java.util.Set;

/**
 * A page element that acts first, the way plain Selenium does, and tries again when WebDriver refuses: the cheaper
 * engine, for suites where {@link SmartElement}'s checks cost too much.
 * <ul>
 *   <li>Before a click or typing only {@code isEnabled()} is asked. Then the native action: WebDriver itself scrolls
 *       the element into view and refuses when it is hidden or covered.</li>
 *   <li>A refusal (covered, not interactable, replaced, read-only) is retried until the deadline and named in the
 *       failure: "can't be clicked: covered by &lt;div class="overlay"&gt; (after 15 s)".</li>
 *   <li>The same as SmartElement otherwise: found again on every try, one deadline per call, two matches are an error
 *       (element.strict), the same reads, waits, assertions, messages and reporting, no JavaScript unless
 *       {@link #force()}.</li>
 * </ul>
 * Not checked: whether the element still moves (a click on a sliding menu can miss), {@code aria-disabled} (the click
 * happens and does nothing), whether a contenteditable field is editable. {@link #isVisible()} is Selenium's
 * {@code isDisplayed()}. Fingerprints are recorded only with {@code healing.fingerprint.standard=true}.
 * See {@code docs/design/standard-element.md}.
 */
public final class StandardElement extends AbstractElement<StandardElement> {

    StandardElement(String name, ElementLocator locator, Kind kind, By frame, String frameName, ActionWait after,
                    Integer nth, Boolean stable, boolean forced) {
        super(name, locator, kind, frame, frameName, after, nth, stable, forced);
    }

    /** @param primary main locator; @param fallbacks asked in order only when the ones before them find nothing */
    public static StandardElement of(String name, By primary, By... fallbacks) {
        return new StandardElement(name, locatorOf(name, primary, fallbacks), null, null, null, null, null, null, false);
    }

    @Override
    StandardElement create(String name, ElementLocator l, Kind k, By f, String fName, ActionWait a, Integer n,
                           Boolean s, boolean force) {
        return new StandardElement(name, l, k, f, fName, a, n, s, force);
    }

    @Override
    public String engine() {
        return "standard";
    }

    /** Enabled for clicks, typing and selecting; displayed for a wait until visible; nothing else. */
    @Override
    String notReady(WebElement el, Set<Check> needs) {
        if (needs.contains(Check.ENABLED)) {
            return el.isEnabled() ? null : "disabled";
        }
        if (needs.equals(Actionability.VISIBLE)) {
            return el.isDisplayed() ? null : "not visible";
        }
        return null;
    }

    @Override
    int firstVisible(List<WebElement> elements) {
        for (int i = 0; i < elements.size(); i++) {
            if (elements.get(i).isDisplayed()) {
                return i;
            }
        }
        return -1;
    }

    @Override
    boolean recordsFingerprint() {
        return ConfigManager.getBoolean("healing.fingerprint.standard", false);
    }
}
