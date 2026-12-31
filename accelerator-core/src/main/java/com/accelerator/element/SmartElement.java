package com.accelerator.element;

import com.accelerator.config.ConfigManager;
import com.accelerator.driver.DriverManager;
import com.accelerator.element.Actionability.Check;
import com.accelerator.model.Kind;
import org.openqa.selenium.By;
import org.openqa.selenium.WebElement;

import java.util.List;
import java.util.Set;

/**
 * A page element that checks first, then acts, the way Playwright does (the default engine).
 * <ul>
 *   <li><b>Found again on every try.</b> The locators are tried in order and the first that finds anything decides;
 *       two matches are an error ({@link AmbiguousElementException}) unless {@link #nth(int)} says which.</li>
 *   <li><b>Waits for the element, not the page.</b> An action waits until its element can take it: attached,
 *       visible, not moving, in view, not covered, enabled (and editable, for typing).</li>
 *   <li><b>One deadline per call</b> ({@code timeout.action} for actions, {@code timeout.explicit} for waits and
 *       assertions).</li>
 *   <li><b>No silent JavaScript.</b> {@link #force()} acts with JavaScript and says so in the report.</li>
 *   <li><b>Says why.</b> "covered by &lt;div.backdrop&gt;", "moving", "disabled", "2 elements match".</li>
 * </ul>
 * The movement check costs two animation frames per action; {@code actionability.stable=false} turns it off for the
 * run ({@code stable: true} keeps it for one element). See {@code docs/design/smart-element.md}.
 */
public final class SmartElement extends AbstractElement<SmartElement> {

    SmartElement(String name, ElementLocator locator, Kind kind, By frame, String frameName, ActionWait after,
                 Integer nth, Boolean stable, boolean forced) {
        super(name, locator, kind, frame, frameName, after, nth, stable, forced);
    }

    /** @param primary main locator; @param fallbacks asked in order only when the ones before them find nothing */
    public static SmartElement of(String name, By primary, By... fallbacks) {
        return new SmartElement(name, locatorOf(name, primary, fallbacks), null, null, null, null, null, null, false);
    }

    @Override
    SmartElement create(String name, ElementLocator l, Kind k, By f, String fName, ActionWait a, Integer n, Boolean s,
                        boolean force) {
        return new SmartElement(name, l, k, f, fName, a, n, s, force);
    }

    @Override
    public String engine() {
        return "smart";
    }

    @Override
    String notReady(WebElement el, Set<Check> needs) {
        Boolean s = stableSetting();
        boolean movement = s != null ? s : ConfigManager.getBoolean("actionability.stable", true);
        Actionability.Result r = Actionability.check(DriverManager.getDriver(), el, needs, movement);
        return r.ok() ? null : r.why();
    }

    @Override
    int firstVisible(List<WebElement> elements) {
        return firstVisibleByScript(elements);
    }

    @Override
    boolean recordsFingerprint() {
        return true;
    }
}
