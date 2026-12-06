package com.accelerator.locator;

import com.accelerator.model.Locator;
import org.openqa.selenium.By;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebElement;

import java.util.List;
import java.util.Objects;

/**
 * A page-file locator as a {@link By}: finds with the compiled CSS/XPath (sent to the browser as is, see
 * {@link By.Remotable}) and prints as written in the page file, e.g. {@code id=username}.
 */
public class LocatorBy extends By {

    private final Locator locator;
    private final By compiled;

    private LocatorBy(Locator locator, By compiled) {
        this.locator = locator;
        this.compiled = compiled;
    }

    /**
     * CSS and XPath forms are {@link By.Remotable}, so the browser finds them in one call; a shadow chain is not,
     * because Selenium would otherwise try to send it as one remote call.
     */
    static LocatorBy of(Locator locator, By compiled) {
        return compiled instanceof Remotable ? new Remote(locator, compiled) : new LocatorBy(locator, compiled);
    }

    /** A locator the browser finds in one call. */
    static final class Remote extends LocatorBy implements By.Remotable {
        private Remote(Locator locator, By compiled) {
            super(locator, compiled);
        }

        @Override
        public Parameters getRemoteParameters() {
            return ((Remotable) compiled()).getRemoteParameters();
        }
    }

    /** The locator as written in the page file. */
    public Locator locator() {
        return locator;
    }

    /** What it finds with: By.cssSelector, By.xpath or a {@link ShadowBy}. */
    public By compiled() {
        return compiled;
    }

    @Override
    public List<WebElement> findElements(SearchContext context) {
        return compiled.findElements(context);
    }

    @Override
    public WebElement findElement(SearchContext context) {
        return compiled.findElement(context);
    }

    @Override
    public String toString() {
        return locator.toString();
    }

    @Override
    public final boolean equals(Object o) {
        return o instanceof LocatorBy other && locator.equals(other.locator);
    }

    @Override
    public final int hashCode() {
        return Objects.hash(locator);
    }
}
